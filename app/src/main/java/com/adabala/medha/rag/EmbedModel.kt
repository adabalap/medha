package com.adabala.medha.rag

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The one model Medha makes embeddings with, and how its file gets here.
 *
 * ## Why one, and why by fingerprint
 *
 * A vector only means something next to vectors from the same model. An app
 * that indexed its notes yesterday and searches today must find the same model
 * here, down to the byte. So this is a named file with a known size and
 * SHA-256, fetched from a fixed revision, not "whatever .litertlm is lying
 * about". Google has re-exported models in place under the same name before; a
 * fixed revision and a fingerprint are what make that somebody else's problem.
 *
 * It also makes choosing a file safe: the wrong one is refused in words,
 * instead of being opened and producing confident nonsense.
 */
data class EmbedModel(
    val name: String,
    val dimensions: Int,
    val bytes: Long,
    val sha256: String,
    val url: String
) {
    val fileName: String get() = "$name.litertlm"

    /** The embedding space: stored beside every vector, by Medha and by its clients. */
    val id: String get() = "$name@$dimensions"

    val megabytes: Long get() = (bytes + 500_000) / 1_000_000

    companion object {
        /** EmbeddingGemma 2, text only, 270M: 100+ languages, Apache-2.0, no sign-in to download. */
        val GEMMA2_TEXT = EmbedModel(
            name = "embeddinggemma-2-text-270m",
            dimensions = 768,
            bytes = 164_626_432L,
            sha256 = "2d079ee2f6f066b1f368e8d7c819f55214eaef1d0513b312321901f30ab286fb",
            url = "https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/resolve/" +
                "8c9f652b5233a80313d5c848f3656e492cf0397f/embeddinggemma-2-text-270m.litertlm"
        )
    }
}

/**
 * Keeps that file: downloads it, takes it from a file the user picked, removes it.
 *
 * What it promises:
 *  - [file] is either complete and checked, or absent. Bytes arrive under
 *    another name and take the real one only after size and SHA-256 agree.
 *  - A download that is stopped, or loses its connection, carries on from where
 *    it was: over mobile data 165 MB is not something to start twice.
 *  - Nothing throws. What went wrong is a sentence in [state].
 *
 * Pure JVM on purpose: tools/tests/EmbedModelTest.kt runs it against a server
 * that drops connections, ignores ranges and sends the wrong bytes.
 */
class EmbedModelStore(
    private val dir: File,
    val model: EmbedModel = EmbedModel.GEMMA2_TEXT,
    private val freeBytes: () -> Long = { dir.usableSpace },
    private val pauseMs: Long = 1_500
) {
    sealed interface State {
        object Absent : State
        /** [done] of [total] bytes; [checking] once they are all here and being verified. */
        data class Working(val done: Long, val total: Long, val checking: Boolean = false) : State {
            val percent: Int get() = if (total <= 0) 0 else (done * 100 / total).toInt().coerceIn(0, 100)
        }
        object Ready : State
        data class Failed(val why: String) : State
    }

    val file = File(dir, model.fileName)
    private val part = File(dir, model.fileName + ".part")

    @Volatile var state: State = if (complete()) State.Ready else State.Absent
        private set

    @Volatile private var stop = false
    @Volatile private var connection: HttpURLConnection? = null
    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Checked in full when it arrived, so its presence at the right size is enough now. */
    private fun complete() = file.length() == model.bytes

    val installed: Boolean get() = state is State.Ready && complete()

    /** Bytes already here from a download that didn't finish. */
    val resumable: Long get() = if (state is State.Ready) 0 else part.length()

    /** Blocking: call it off the main thread. Does nothing while another one runs. */
    fun download() = work {
        for (attempt in 1..ATTEMPTS) {
            val before = part.length()
            try {
                pull(); break
            } catch (e: Refused) {
                throw e
            } catch (e: IOException) {
                if (stop) return@work State.Absent
                // Only a connection that brings nothing counts against it.
                if (attempt == ATTEMPTS || (attempt > 1 && part.length() == before)) {
                    val pct = part.length() * 100 / model.bytes
                    throw Refused(
                        if (part.length() > 0) "The connection was lost at $pct%. Download again to carry on from there."
                        else "Couldn't reach huggingface.co. Check the connection and try again."
                    )
                }
                Thread.sleep(pauseMs)
            }
        }
        if (stop) State.Absent else settle()
    }

    /** Takes the model from a file the user picked. Blocking. */
    fun take(size: Long, open: () -> InputStream?) = work {
        if (size > 0 && size != model.bytes) throw Refused(notIt())
        room(model.bytes)
        part.delete()
        try {
            open()?.use { pour(it, append = false) } ?: throw Refused("That file couldn't be opened.")
        } catch (e: IOException) {
            part.delete(); throw Refused("That file couldn't be read.")
        }
        if (stop) { part.delete(); return@work State.Absent }
        if (part.length() != model.bytes) { part.delete(); throw Refused(notIt()) }
        settle(wrong = notIt())
    }

    /** Stops a download or a copy. What has arrived stays, for the next time. */
    fun cancel() {
        stop = true
        runCatching { connection?.disconnect() }
    }

    fun remove() {
        cancel()
        file.delete(); part.delete()
        if (!busy.get()) state = State.Absent
    }

    // ------------------------------------------------------------------

    private class Refused(message: String) : Exception(message)

    private fun notIt() = "That isn't ${model.fileName} as Medha knows it. Download it here instead."

    private fun work(body: () -> State) {
        if (!busy.compareAndSet(false, true)) return
        stop = false
        try {
            dir.mkdirs()
            state = if (complete()) State.Ready else {
                state = State.Working(part.length(), model.bytes)
                body()
            }
        } catch (e: Refused) {
            state = State.Failed(e.message!!)
        } catch (e: Exception) {
            state = State.Failed("It didn't work: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            connection = null
            busy.set(false)
        }
    }

    private fun room(needed: Long) {
        val free = freeBytes()
        if (free in 1 until needed + MARGIN) {
            throw Refused("Not enough space: it needs ${(needed + MARGIN) / 1_000_000} MB, and ${free / 1_000_000} MB are free.")
        }
    }

    private fun pull() {
        if (part.length() > model.bytes) part.delete()
        val have = part.length()
        if (have == model.bytes) return
        room(model.bytes - have)

        val c = URL(model.url).openConnection() as HttpURLConnection
        connection = c
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("Accept-Encoding", "identity")
            if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
            when (val code = c.responseCode) {
                // The server may ignore the range and send everything again.
                200, 206 -> {
                    val append = code == 206
                    val coming = c.contentLengthLong
                    val total = if (append) have + coming else coming
                    // A sign-in page of a hotel network is also a 200.
                    if (coming >= 0 && total != model.bytes) {
                        throw Refused("The server sent something else ($total bytes, not ${model.bytes}). Is this network asking you to sign in?")
                    }
                    c.inputStream.use { pour(it, append) }
                    if (!stop && part.length() < model.bytes) throw IOException("ended early")
                }
                416 -> { part.delete(); throw IOException("range refused") }
                401, 403, 404, 410 -> throw Refused("huggingface.co no longer offers this file (HTTP $code).")
                else -> throw IOException("HTTP $code")
            }
        } finally {
            c.disconnect()
        }
    }

    private fun pour(from: InputStream, append: Boolean) {
        FileOutputStream(part, append).use { out ->
            var done = if (append) part.length() else 0L
            val buf = ByteArray(1 shl 17)
            while (!stop) {
                val n = from.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                done += n
                if (done > model.bytes) throw IOException("more bytes than the file has")
                state = State.Working(done, model.bytes)
            }
            out.fd.sync()
        }
    }

    private fun settle(wrong: String = "The file arrived damaged and was thrown away. Try again."): State {
        state = State.Working(model.bytes, model.bytes, checking = true)
        val md = MessageDigest.getInstance("SHA-256")
        part.inputStream().use { i ->
            val buf = ByteArray(1 shl 17)
            while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        val got = md.digest().joinToString("") { "%02x".format(it) }
        if (got != model.sha256) { part.delete(); throw Refused(wrong) }
        file.delete()
        if (!part.renameTo(file)) throw Refused("The file couldn't be put in place.")
        return State.Ready
    }

    companion object {
        const val DIR = "models/embed"
        private const val ATTEMPTS = 6
        private const val MARGIN = 64_000_000L

        @Volatile private var shared: EmbedModelStore? = null

        /** One per process: the settings screen and the server look at the same one. */
        fun shared(filesDir: File): EmbedModelStore =
            shared ?: synchronized(this) {
                shared ?: EmbedModelStore(File(filesDir, DIR)).also { shared = it }
            }
    }
}

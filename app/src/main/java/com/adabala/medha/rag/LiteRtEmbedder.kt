package com.adabala.medha.rag

import com.adabala.medha.diag.Diagnostics
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.InputData
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Embeddings from the same LiteRT-LM library that runs the chat model.
 *
 * Until v0.34.0 this was AiEdgeEmbedder: a second SDK, reached by reflection,
 * with its own copies of the native libraries and so never switched on. The
 * library Medha already ships has had an embedding engine since 0.17.0.
 *
 * ## What it owes the rest of Medha
 *
 *  - It is a second model in memory (about 330 MB on a flagship phone). So it
 *    opens on the first request, not at start, and closes after [idleMs]
 *    without one, or at once when Android asks for memory. The next request
 *    opens it again; nobody has to restart anything.
 *  - It can fail without taking anything along. A model that won't open is
 *    remembered for [RETRY_MS], [isReady] says no, and chat never notices.
 *  - It runs on the CPU. The GPU belongs to the chat model, and for a model
 *    this small the two are equally fast.
 *
 * ## Text that is too long
 *
 * The engine refuses it (its overflow strategy is "error", and Kotlin can't
 * change that). A long note must still be findable, so the text is shortened to
 * what fits and tried again. The refusal says how many tokens there were and
 * how many are allowed, which gives the proportion to keep; guessing from
 * characters would be wrong by a factor of two or more between English and
 * Telugu.
 */
class LiteRtEmbedder(
    private val store: EmbedModelStore,
    private val cacheDir: File,
    private val idleMs: Long = 5 * 60_000L,
    private val retryMs: Long = RETRY_MS
) : Embedder {

    override val id: String get() = store.model.id
    override val dimensions: Int get() = store.model.dimensions
    override val maxTokens: Int = MAX_TOKENS

    /** Why the model on the phone can't be used, in words; null when nothing is wrong. */
    @Volatile override var trouble: String? = null
        private set
    @Volatile private var troubleAt = 0L
    @Volatile private var troubleWith = 0L

    /** True while the model is in memory. */
    val isOpen: Boolean get() = engine != null

    /** A model is here and nothing says it can't be used. It need not be in memory yet. */
    override val isReady: Boolean
        get() = store.installed && (
            trouble == null || now() - troubleAt > retryMs ||
                troubleWith != store.file.lastModified()      // another copy came in since
            )

    // The engine takes one text at a time anyway; this also covers opening and closing it.
    private val lock = ReentrantLock()
    @Volatile private var engine: EmbeddingEngine? = null
    @Volatile private var letGo = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var idle: Job? = null

    override suspend fun embedQuery(text: String): FloatArray? = embed(Embedder.QUERY_PREFIX, text)

    override suspend fun embedDocument(text: String, title: String?): FloatArray? =
        embed(Embedder.documentPrefix(title), text)

    private suspend fun embed(prefix: String, text: String): FloatArray? = withContext(Dispatchers.IO) {
        if (!isReady) return@withContext null
        lock.withLock {
            try {
                val e = open() ?: return@withLock null
                compute(e, prefix, text.trim())
            } catch (t: Throwable) {
                Diagnostics.w(TAG, "embedding failed", t)
                null
            } finally {
                if (letGo) shut()
                rest()
            }
        }
    }

    private fun compute(e: EmbeddingEngine, prefix: String, text: String): FloatArray? {
        // Nothing this long fits in any script; it spares the tokenizer a book.
        var body = cut(text, MAX_CHARS)
        for (attempt in 1..MAX_TRIES) {
            val v = try {
                e.computeEmbedding(listOf(InputData.Text(prefix + body)), EmbeddingOptions(normalize = true)).embedding
            } catch (t: Throwable) {
                val keep = keepAfter(t.message, body.length) ?: throw t
                if (attempt == MAX_TRIES) throw t
                body = cut(body, keep)
                continue
            }
            if (v.size != dimensions) {
                fail("The model gave ${v.size} numbers instead of $dimensions.")
                return null
            }
            // The contract promises unit vectors; it is cheap to be sure.
            return Embedder.normalize(v)
        }
        return null
    }

    private fun open(): EmbeddingEngine? {
        engine?.let { return it }
        val t0 = System.nanoTime()
        var e: EmbeddingEngine? = null
        return try {
            cacheDir.mkdirs()
            e = EmbeddingEngine(
                EmbeddingEngineConfig(
                    modelPath = store.file.absolutePath,
                    backend = Backend.CPU(),
                    cacheDir = cacheDir.absolutePath,
                    maxInputLength = MAX_TOKENS
                )
            )
            e.initialize()
            Diagnostics.i(TAG, "${store.model.name} opened in ${(System.nanoTime() - t0) / 1_000_000} ms")
            trouble = null
            engine = e
            e
        } catch (t: Throwable) {
            // Includes UnsatisfiedLinkError: a missing native part must not reach a route.
            Diagnostics.w(TAG, "could not open ${store.model.name}", t)
            runCatching { e?.close() }
            fail("It couldn't be opened: ${t.message?.lineSequence()?.firstOrNull()?.take(160) ?: t.javaClass.simpleName}")
            null
        }
    }

    private fun fail(why: String) {
        troubleAt = now()
        troubleWith = store.file.lastModified()
        trouble = why
    }

    private fun now() = System.nanoTime() / 1_000_000

    private fun shut() {
        letGo = false
        val e = engine ?: return
        engine = null
        runCatching { e.close() }.onFailure { Diagnostics.w(TAG, "closing", it) }
        Diagnostics.i(TAG, "${store.model.name} closed")
    }

    private fun rest() {
        idle?.cancel()
        idle = if (engine == null) null else scope.launch {
            delay(idleMs)
            lock.withLock { if (idle === coroutineContext[Job]) shut() }
        }
    }

    /**
     * Gives the memory back. Not the end: the next request opens the model
     * again. Never waits for a request that is running (this is called on the
     * main thread); that request closes the model when it is done.
     */
    override fun close() {
        if (lock.tryLock()) {
            try { shut() } finally { lock.unlock() }
        } else {
            letGo = true
        }
    }

    companion object {
        private const val TAG = "LiteRtEmbedder"

        /** What the previous on-device models read as well, so results stay comparable. */
        const val MAX_TOKENS = 512
        private const val MAX_CHARS = 6_000
        private const val MAX_TRIES = 6
        private const val RETRY_MS = 10 * 60_000L

        private val TOO_LONG = Regex("""length \((\d+)\) exceeds[^(]*\((\d+)\)""")

        /**
         * How many characters to keep after the engine refused [length] of them,
         * or null when the refusal was about something else.
         */
        internal fun keepAfter(message: String?, length: Int): Int? {
            val m = TOO_LONG.find(message ?: return null) ?: return null
            val had = m.groupValues[1].toDoubleOrNull() ?: return null
            val max = m.groupValues[2].toDoubleOrNull() ?: return null
            if (had <= max || length < 2) return null
            // A little under the proportion: the start may be denser than the rest.
            return (length * (max / had) * 0.95).toInt().coerceIn(1, length - 1)
        }

        /** The first [max] characters, ending at a word when one ends nearby. */
        internal fun cut(s: String, max: Int): String {
            if (s.length <= max) return s
            val head = s.substring(0, max)
            val space = head.indexOfLast { it.isWhitespace() }
            if (space > max - 40 && space > 0) return head.substring(0, space).trimEnd()
            // Never half a character: an emoji, or a consonant without its vowel sign.
            var end = max
            while (end > 1 && (s[end].isLowSurrogate() || Character.getType(s[end]).toByte() in MARKS)) end--
            return s.substring(0, end)
        }

        private val MARKS = setOf(
            Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK
        )
    }
}

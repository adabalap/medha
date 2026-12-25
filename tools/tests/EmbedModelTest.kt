@file:JvmName("EmbedModelTestKt")
/**
 * The real rag/EmbedModel.kt against a server that behaves the way networks do:
 * it drops the line, ignores ranges, sends a sign-in page, sends wrong bytes.
 * And the real rag/LiteRtEmbedder.kt against a stand-in library that refuses
 * long text in the library's own words (stubs/engine/LiteRtLm.kt).
 */
import com.adabala.medha.rag.EmbedModel
import com.adabala.medha.rag.EmbedModelStore
import com.adabala.medha.rag.EmbedModelStore.State
import com.adabala.medha.rag.LiteRtEmbedder
import com.google.ai.edge.litertlm.FakeEmbed
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking

private var bad = 0
private fun check(what: String, ok: Boolean, more: Any? = "") { if (!ok) bad++; println((if (ok) "  ok    " else "  FAIL  ") + what + if (ok) "" else "   -> $more") }

private val body = ByteArray(3_000_000) { (it * 31 + it / 977).toByte() }
private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

private enum class Mood { GOOD, DROPS, IGNORES_RANGE, SIGN_IN, DAMAGED, GONE, SLOW }
private var mood = Mood.GOOD
private val asked = CopyOnWriteArrayList<String?>()

private fun serve(): HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
    executor = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
    createContext("/m") { x ->
        val range = x.requestHeaders.getFirst("Range"); asked += range
        val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
        runCatching {
            when (mood) {
                Mood.SIGN_IN -> { val page = "<html>Welcome to Hotel WiFi".toByteArray(); x.sendResponseHeaders(200, page.size.toLong()); x.responseBody.write(page) }
                Mood.GONE -> x.sendResponseHeaders(404, -1)
                Mood.IGNORES_RANGE -> { x.sendResponseHeaders(200, body.size.toLong()); x.responseBody.write(body) }
                else -> {
                    x.sendResponseHeaders(if (from > 0) 206 else 200, (body.size - from).toLong())
                    val b = if (mood == Mood.DAMAGED) body.copyOf().also { it[body.size - 5]++ } else body
                    if (mood == Mood.DROPS) { x.responseBody.write(b, from, minOf(900_000, b.size - from)); x.responseBody.flush() }
                    else if (mood == Mood.SLOW) { var at = from; while (at < b.size) { val n = minOf(60_000, b.size - at); x.responseBody.write(b, at, n); x.responseBody.flush(); at += n; Thread.sleep(25) } }
                    else x.responseBody.write(b, from, b.size - from)
                }
            }
        }
        x.close()
    }
    start()
}

fun main() {
    val server = serve()
    val model = EmbedModel("tiny", 768, body.size.toLong(), sha(body), "http://127.0.0.1:${server.address.port}/m")
    var free = 10_000_000_000L
    fun fresh() = EmbedModelStore(Files.createTempDirectory("emb").toFile(), model, { free }, pauseMs = 10).also { asked.clear() }
    fun part(s: EmbedModelStore) = File(s.file.path + ".part")

    println("The model comes in")
    mood = Mood.GOOD
    fresh().let { s ->
        check("nothing is claimed before", s.state is State.Absent && !s.installed)
        s.download()
        check("a good download is installed", s.state is State.Ready && s.installed && s.file.readBytes().contentEquals(body), s.state)
        check("and leaves nothing half behind", !part(s).exists())
        s.download(); check("asking again downloads nothing", asked.size == 1, asked)
        check("a new start finds it", EmbedModelStore(s.file.parentFile, model).installed)
        s.remove(); check("remove removes", s.state is State.Absent && !s.file.exists() && !s.installed)
    }
    mood = Mood.DROPS
    fresh().let { s ->
        s.download()
        check("a line that keeps dropping still gets there", s.installed, s.state)
        check("each try carries on from where the last one stopped", asked.toList() == listOf(null, "bytes=900000-", "bytes=1800000-", "bytes=2700000-"), asked)
    }
    mood = Mood.IGNORES_RANGE
    fresh().let { s ->
        s.file.parentFile.mkdirs(); part(s).writeBytes(body.copyOf(1_000_000)); s.download()
        check("a server that ignores the range doesn't spoil the file", s.installed && asked.toList() == listOf("bytes=1000000-"), s.state)
    }
    mood = Mood.SIGN_IN
    fresh().let { s ->
        s.download()
        check("a network's sign-in page isn't taken for a model", (s.state as? State.Failed)?.why?.contains("sign in") == true && !s.installed, s.state)
        check("nor asked for six times", asked.size == 1, asked.size)
    }
    mood = Mood.DAMAGED
    fresh().let { s ->
        s.download()
        check("one wrong byte is noticed", (s.state as? State.Failed)?.why?.contains("damaged") == true && !s.installed, s.state)
        check("and not kept", !part(s).exists() && !s.file.exists())
    }
    mood = Mood.GONE
    fresh().let { s -> s.download(); check("a file that is gone says so", (s.state as? State.Failed)?.why?.contains("404") == true, s.state) }
    mood = Mood.GOOD
    fresh().let { s ->
        free = 40_000_000; s.download(); free = 10_000_000_000L
        check("a full phone is told how much is needed, before anything is sent", (s.state as? State.Failed)?.why?.startsWith("Not enough space") == true && asked.isEmpty(), s.state)
        s.download(); check("and it works once there is room", s.installed)
    }
    EmbedModelStore(Files.createTempDirectory("emb").toFile(), model.copy(url = "http://127.0.0.1:1/m"), { free }, pauseMs = 10).let { s ->
        s.download(); check("no connection is said plainly", (s.state as? State.Failed)?.why?.startsWith("Couldn't reach") == true, s.state)
    }
    mood = Mood.SLOW
    fresh().let { s ->
        val t = thread { s.download() }
        while ((s.state as? State.Working)?.done ?: 0 < 400_000) Thread.sleep(5)
        s.download()
        check("a second tap doesn't start a second download", asked.size == 1, asked)
        s.cancel(); t.join(3000)
        val kept = part(s).length()
        check("stopping stops, and keeps what came", !t.isAlive && s.state is State.Absent && kept in 400_000 until body.size.toLong() && s.resumable == kept, "${s.state} $kept")
        mood = Mood.GOOD; asked.clear(); s.download()
        check("continuing fetches only the rest", s.installed && asked.toList() == listOf("bytes=$kept-"), asked)
    }

    println("The model comes from a file")
    fresh().let { s ->
        s.take(body.size.toLong()) { body.inputStream() }
        check("the right file is taken", s.installed && asked.isEmpty(), s.state)
    }
    fresh().let { s ->
        s.take(2_600_000_000L) { error("must not even be opened") }
        check("a chat model is refused by its size alone", (s.state as? State.Failed)?.why?.contains("isn't tiny.litertlm") == true, s.state)
        s.take(-1) { body.copyOf().also { it[7]++ }.inputStream() }
        check("a look-alike by its fingerprint", s.state is State.Failed && !s.installed && !part(s).exists(), s.state)
        s.take(-1) { body.copyOf(5000).inputStream() }
        check("half a file by its length", s.state is State.Failed && !part(s).exists(), s.state)
        val slow = object : java.io.InputStream() { override fun read() = 0; override fun read(b: ByteArray, o: Int, n: Int): Int { Thread.sleep(5); return 1000 } }
        val t = thread { s.take(-1) { slow } }
        Thread.sleep(150); s.cancel(); t.join(1000)
        check("stopping a copy stops it, and half a copy is of no use", !t.isAlive && s.state is State.Absent && !part(s).exists(), s.state)
        s.take(-1) { null }; check("a file that can't be opened is said so", s.state is State.Failed, s.state)
    }

    println("Embeddings")
    mood = Mood.GOOD
    val store = fresh()
    val tmp = Files.createTempDirectory("cache").toFile()
    val e = LiteRtEmbedder(store, tmp, idleMs = 250, retryMs = 300)
    val telugu = "కారు ఇన్సూరెన్స్ రెన్యూవల్ మార్చి లోపు చేయాలి "
    runBlocking {
        FakeEmbed.reset()
        check("without a model: not ready, null, no crash", !e.isReady && e.embedQuery("x") == null && FakeEmbed.opened.get() == 0)
        store.download()
        check("ready the moment the model is here, without opening it", e.isReady && FakeEmbed.opened.get() == 0)
        val v = e.embedQuery(" car insurance ")!!
        check("a query gets the query prefix", FakeEmbed.lastText == "task: search result | query: car insurance", FakeEmbed.lastText)
        check("768 numbers of length one", v.size == 768 && abs(v[0] - .6f) < 1e-6 && abs(v[1] - .8f) < 1e-6)
        e.embedDocument("Renew by March", null)
        check("a note gets the document prefix", FakeEmbed.lastText == "title: none | text: Renew by March", FakeEmbed.lastText)
        check("opened once, from the file, on the CPU, at 512 tokens", FakeEmbed.opened.get() == 1 && FakeEmbed.config!!.modelPath == store.file.absolutePath &&
            FakeEmbed.config!!.backend!!.name == "CPU" && FakeEmbed.config!!.maxInputLength == 512)
        check("the space is named after model and size", e.id == "tiny@768" && EmbedModel.GEMMA2_TEXT.id == "embeddinggemma-2-text-270m@768")

        for ((name, long) in listOf("English" to "the quick brown fox jumps over it. ".repeat(400), "Telugu" to telugu.repeat(200), "Telugu, then English" to telugu.repeat(20) + "and then a great deal of English. ".repeat(300))) {
            FakeEmbed.calls.set(0)
            val got = e.embedDocument(long, null)
            val used = FakeEmbed.tokens(FakeEmbed.lastText); val text = FakeEmbed.lastText.removePrefix("title: none | text: ")
            check("a long note in $name is embedded by its beginning", got != null && long.startsWith(text) && used in 380..512, "$used tokens, ${FakeEmbed.calls.get()} calls")
            check("  cut at a word, in at most 4 tries", long[text.length].isWhitespace() && FakeEmbed.calls.get() <= 4, "${FakeEmbed.calls.get()} calls")
        }
        val one = "కి".repeat(2000)
        e.embedDocument(one, null)
        check("one endless word is not cut through a vowel sign", FakeEmbed.lastText.endsWith("కి"), FakeEmbed.lastText.takeLast(3))

        FakeEmbed.stepMs = 15; FakeEmbed.mostTogether.set(0)
        val all = (1..12).map { async { e.embedDocument("note $it", null) } }.awaitAll()
        check("twelve at once are all answered, one at a time", all.all { it != null } && FakeEmbed.mostTogether.get() == 1, FakeEmbed.mostTogether.get())
        FakeEmbed.stepMs = 0

        FakeEmbed.failWith = IllegalStateException("native trouble")
        check("a failure is null, not an exception, and doesn't switch it off", e.embedDocument("x", null) == null && e.isReady)
        FakeEmbed.failWith = null

        Thread.sleep(600)
        check("left alone, it gives its memory back", FakeEmbed.live.get() == 0 && !e.isOpen && e.isReady, FakeEmbed.live.get())
        check("and comes back when asked", e.embedQuery("x") != null && e.isOpen && FakeEmbed.opened.get() == 2, FakeEmbed.opened.get())
        for (i in 1..6) { Thread.sleep(90); e.embedQuery("x") }
        check("while it is in use it stays", FakeEmbed.opened.get() == 2, FakeEmbed.opened.get())
        e.close(); e.close()
        check("Android asks for memory: gone at once, twice is fine", FakeEmbed.live.get() == 0 && e.isReady)
        FakeEmbed.stepMs = 200
        val busy = async(kotlinx.coroutines.Dispatchers.IO) { e.embedQuery("x") }
        Thread.sleep(80); val t0 = System.nanoTime(); e.close(); val waited = (System.nanoTime() - t0) / 1_000_000
        check("asked while busy: the main thread doesn't wait", waited < 40, "$waited ms")
        check("  the answer still comes, and then it closes", busy.await() != null && FakeEmbed.live.get() == 0, FakeEmbed.live.get())
        FakeEmbed.stepMs = 0

        FakeEmbed.refuseToOpen = UnsatisfiedLinkError("no litertlm_jni")
        check("a library that won't load is null too", e.embedQuery("x") == null)
        check("  then it says why, and isn't tried at every request", !e.isReady && e.trouble!!.contains("no litertlm_jni"), e.trouble)
        FakeEmbed.refuseToOpen = null
        check("  not even when it would work", e.embedQuery("x") == null)
        Thread.sleep(350)
        check("  but after a while it is", e.isReady && e.embedQuery("x") != null && e.trouble == null, e.trouble)
        e.close(); FakeEmbed.size = 256
        check("a vector of another size is never handed out", e.embedQuery("x") == null && !e.isReady && e.trouble!!.contains("256"), e.trouble)
        FakeEmbed.size = 768
        store.remove(); check("removed: not ready", !e.isReady && e.embedQuery("x") == null)
        store.download(); store.file.setLastModified(1_000_000_000_000)
        check("a new copy is given a new chance", e.isReady && e.embedQuery("x") != null)
        e.close()
        check("nothing stays open", FakeEmbed.live.get() == 0 && FakeEmbed.opened.get() == FakeEmbed.closed.get(), "${FakeEmbed.opened} ${FakeEmbed.closed}")
    }
    server.stop(0)
    println(if (bad == 0) "All passed" else "$bad FAILED")
    if (bad > 0) kotlin.system.exitProcess(1)
    kotlin.system.exitProcess(0)
}

// LlmEngine's text paths against a stand-in library that delivers words one at
// a time: does a stream stream, does a cap stop the model, is anything lost?
//
// Up to v0.33 none of it did. The engine looked for a method no version of the
// library has, fell back to waiting for the whole answer, and nothing said so.
//
// Run with: tools/tests/run.sh
import com.adabala.medha.LlmEngine
import com.google.ai.edge.litertlm.Fake
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

var failures = 0; var checks = 0
fun check(what: String, ok: Boolean, detail: Any? = "") { checks++; if (ok) println("  ok    $what") else { println("  FAIL  $what   $detail"); failures++ } }

fun main(): Unit = runBlocking {
    val f = java.io.File.createTempFile("model", ".litertlm").apply { writeText("x"); deleteOnExit() }
    val e = LlmEngine(android.content.Context()); e.load(f.path, LlmEngine.ConfiguredBackend.CPU)
    val words = (1..60).map { "word$it " }

    println("A stream streams")
    Fake.reset(words, 10); val t0 = System.currentTimeMillis(); val at = ArrayList<Long>(); val got = StringBuilder()
    e.generateStream("hello", "be brief").collect { at += System.currentTimeMillis() - t0; got.append(it) }
    check("the first words arrive long before the last", at.first() < at.last() / 3, "first ${at.first()} ms, last ${at.last()} ms")
    check("piece by piece", at.size == 60, at.size)
    check("nothing added, nothing lost", got.toString() == words.joinToString(""), got.takeLast(60))
    check("the message that ends a stream is not text", "scaffolding" !in got && "Message" !in got)
    check("the system instruction goes along", Fake.lastPrompt.contains("be brief") && Fake.lastPrompt.contains("hello"))
    Fake.reset(listOf("ha", "ha", "ha", " no", " no")); check("a word said twice is there twice", e.generateStream("x").toList().joinToString("") == "hahaha no no")
    Fake.reset((1..400).map { "$it," }, 0); val slow = StringBuilder(); e.generateStream("x").collect { slow.append(it); if (slow.length < 200) delay(20) }
    check("a slow reader loses no words", slow.toString() == (1..400).joinToString("") { "$it," }, "${slow.length} characters")

    println("A cap stops the model")
    Fake.reset(words, 5); val c = e.generateCapped("x", null, 10)
    check("ten tokens asked, ten computed", Fake.generated.get() == 10 && Fake.lastCap == 10, "${Fake.generated.get()} computed, cap ${Fake.lastCap}")
    check("…and it says the cap ended it", c.hitCap && !c.truncated && c.text == words.take(10).joinToString(""), c)
    Fake.reset(words.take(4), 1); check("an answer shorter than the cap ended by itself", !e.generateCapped("x", null, 50).hitCap)
    for (none in listOf(null, 0, -1)) { Fake.reset(words, 0); val r = e.generateCapped("x", null, none); check("no cap ($none): the whole answer", r.text == words.joinToString("") && !r.hitCap) }

    println("Leaving stops it too, and the next request is served")
    Fake.reset(words, 10); e.generateStream("x").first(); delay(150)
    check("the model stops soon after the reader has gone", Fake.generated.get() < 15 && Fake.cancels.get() >= 1, "${Fake.generated.get()} computed")
    Fake.reset(words, 10); val job = async { e.generateStream("x").collect { } }; delay(60); job.cancel(); job.join(); delay(80)
    check("also when the request is cancelled", Fake.generated.get() < 20, Fake.generated.get())
    Fake.reset(listOf("fine"), 0); check("the next one gets through", withTimeout(2000) { e.generate("x").text } == "fine")
    Fake.reset(words, 1); Fake.failAfter = 5; val err = runCatching { e.generateStream("x").toList() }.exceptionOrNull()
    check("an error in the middle is an error, not a short answer", err?.message == "native trouble", err)
    check("every conversation was closed, once", Fake.open.get() == 0, Fake.open.get())
    check("and the engine is free", !e.isBusy && e.queueDepth == 0L)
    Fake.reset(listOf("a picture of a car"), 0); check("a plain answer is its text", e.generate("x").text == "a picture of a car")

    println("\n$checks checks, $failures failures"); if (failures > 0) kotlin.system.exitProcess(1)
}

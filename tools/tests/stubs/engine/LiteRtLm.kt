// A stand-in for litertlm-android: the calls LlmEngine makes, with the shapes
// 0.21.0 really has (the Gradle build compiles LlmEngine against the library
// itself, so a drift between the two shows there). It "generates" the words in
// Fake.script, one every Fake.stepMs, on its own thread, like the native one.
package com.google.ai.edge.litertlm

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

object Fake {
    @Volatile var script: List<String> = emptyList()
    @Volatile var stepMs = 5L
    @Volatile var failAfter = -1
    val generated = AtomicInteger(); val cancels = AtomicInteger(); val open = AtomicInteger()
    @Volatile var lastCap: Int? = null
    @Volatile var lastPrompt = ""
    fun reset(words: List<String>, step: Long = 5) { script = words; stepMs = step; failAfter = -1; generated.set(0); cancels.set(0); lastCap = null }
}

sealed class Backend(val name: String) {
    class CPU(val threadCount: Int? = null) : Backend("CPU"); class GPU : Backend("GPU"); class NPU(val nativeLibraryDir: String = "") : Backend("NPU")
}
class EngineConfig(val modelPath: String, val backend: Backend? = null, val visionBackend: Backend? = null, val audioBackend: Backend? = null, val maxNumTokens: Int? = null, val maxNumImages: Int? = null, val cacheDir: String? = null)
class Engine(val engineConfig: EngineConfig) : AutoCloseable { fun initialize() {}; fun createConversation() = Conversation(); override fun close() {} }

sealed class Content { data class Text(val text: String) : Content(); class ImageBytes(val bytes: ByteArray) : Content(); class AudioBytes(val bytes: ByteArray) : Content() }
class Contents private constructor(val contents: List<Content>) { companion object { fun of(t: String) = Contents(listOf(Content.Text(t))); fun of(l: List<Content>) = Contents(l) } }
class Message(val contents: Contents, val finishReason: String? = null) { override fun toString() = "Message(scaffolding)" }
interface MessageCallback { fun onMessage(message: Message); fun onDone(); fun onError(throwable: Throwable) }

class Conversation : AutoCloseable {
    @Volatile private var cancelled = false
    @Volatile private var alive = true
    init { Fake.open.incrementAndGet() }
    private fun words(cap: Int?) = Fake.script.take(cap ?: Int.MAX_VALUE)
    fun sendMessage(text: String, extraContext: Map<String, Any> = emptyMap(), maxOutputToken: Int? = null): Message {
        Fake.lastPrompt = text; val w = words(maxOutputToken); w.forEach { _ -> Thread.sleep(Fake.stepMs); Fake.generated.incrementAndGet() }
        return Message(Contents.of(w.joinToString("")), "stop")
    }
    fun sendMessage(contents: Contents, extraContext: Map<String, Any> = emptyMap(), maxOutputToken: Int? = null) = sendMessage(contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }, extraContext, maxOutputToken)
    fun sendMessageStream(text: String, callback: MessageCallback, extraContext: Map<String, Any> = emptyMap(), maxOutputToken: Int? = null) {
        Fake.lastCap = maxOutputToken; Fake.lastPrompt = text
        Thread {
            for ((i, w) in words(maxOutputToken).withIndex()) {
                if (cancelled) return@Thread callback.onError(RuntimeException("cancelled"))
                if (i == Fake.failAfter) return@Thread callback.onError(IllegalStateException("native trouble"))
                Thread.sleep(Fake.stepMs); Fake.generated.incrementAndGet(); callback.onMessage(Message(Contents.of(w)))
            }
            callback.onMessage(Message(Contents.of(emptyList()), "stop")); callback.onDone()      // the message that ends a stream has no text
        }.start()
    }
    // The library's own Flow version, with its 64-piece buffer and nothing on leaving.
    fun sendMessageStream(text: String, extraContext: Map<String, Any> = emptyMap(), maxOutputToken: Int? = null): Flow<Message> = callbackFlow {
        sendMessageStream(text, object : MessageCallback { override fun onMessage(message: Message) { trySend(message) }; override fun onDone() { close() }; override fun onError(throwable: Throwable) { close(throwable) } }, extraContext, maxOutputToken)
        awaitClose {}
    }
    fun sendMessageAsync(text: String, extraContext: Map<String, Any>): Flow<Message> = sendMessageStream(text, extraContext)   // no one-argument form, as in every version
    fun cancelProcess() { check(alive); cancelled = true; Fake.cancels.incrementAndGet() }
    override fun close() { check(alive) { "closed already" }; alive = false; Fake.open.decrementAndGet() }
}

// ---- embeddings ------------------------------------------------------------
// The vector says what was embedded: [chars, tokens, first letter's code, ...].
object FakeEmbed {
    val opened = AtomicInteger(); val closed = AtomicInteger(); val live = AtomicInteger(); val calls = AtomicInteger()
    val together = AtomicInteger(); val mostTogether = AtomicInteger()
    @Volatile var refuseToOpen: Throwable? = null
    @Volatile var failWith: Throwable? = null
    @Volatile var size = 768
    @Volatile var stepMs = 0L
    @Volatile var lastText = ""
    @Volatile var config: EmbeddingEngineConfig? = null
    fun reset() { opened.set(0); closed.set(0); live.set(0); calls.set(0); together.set(0); mostTogether.set(0); refuseToOpen = null; failWith = null; size = 768; stepMs = 0; lastText = ""; config = null }
    /** Roughly Gemma's: four Latin letters a token, but hardly more than one Telugu one. */
    fun tokens(s: String) = 2 + (s.count { it.code < 128 } / 4.0 + s.count { it.code >= 128 } / 1.3).toInt()
}
class LiteRtLmJniException(m: String) : RuntimeException(m)
sealed class InputData { data class Text(val text: String) : InputData() }
class EmbeddingEngineConfig(val modelPath: String? = null, val backend: Backend? = null, val cacheDir: String? = null, val maxInputLength: Int? = null)
class EmbeddingOptions(val normalize: Boolean? = null, val outputSize: Int? = null)
class EmbeddingResponse(val embedding: FloatArray)
class EmbeddingEngine(val config: EmbeddingEngineConfig) : AutoCloseable {
    private var up = false
    fun initialize() { FakeEmbed.refuseToOpen?.let { throw it }; check(!up); up = true; FakeEmbed.config = config; FakeEmbed.opened.incrementAndGet(); FakeEmbed.live.incrementAndGet() }
    fun computeEmbedding(contents: List<InputData>, options: EmbeddingOptions = EmbeddingOptions()): EmbeddingResponse {
        check(up) { "EmbeddingEngine is not initialized." }
        FakeEmbed.calls.incrementAndGet()
        val now = FakeEmbed.together.incrementAndGet(); FakeEmbed.mostTogether.accumulateAndGet(now, Math::max)
        try {
            if (FakeEmbed.stepMs > 0) Thread.sleep(FakeEmbed.stepMs)
            FakeEmbed.failWith?.let { throw it }
            val t = (contents.single() as InputData.Text).text; val n = FakeEmbed.tokens(t); val max = config.maxInputLength ?: 8192
            // The words of runtime/executor/embedding_litert_compiled_model_executor.cc, through the JNI's own prefix.
            if (n > max) throw LiteRtLmJniException("ComputeEmbedding failed: INVALID_ARGUMENT: Input sequence length ($n) exceeds maximum supported signature length ($max).")
            FakeEmbed.lastText = t
            return EmbeddingResponse(FloatArray(FakeEmbed.size) { if (it == 0) 3f else if (it == 1) 4f else 0f })
        } finally { FakeEmbed.together.decrementAndGet() }
    }
    override fun close() { check(up) { "EmbeddingEngine is not initialized." }; up = false; FakeEmbed.closed.incrementAndGet(); FakeEmbed.live.decrementAndGet() }
}

package com.adabala.medha

import android.content.Context
import com.adabala.medha.diag.Diagnostics
import com.adabala.medha.data.MedhaDatabase
import com.adabala.medha.auth.ClientRegistry
import com.adabala.medha.auth.PairingManager
import com.adabala.medha.net.CorsPolicy
import com.adabala.medha.net.PortProbe
import com.adabala.medha.net.RateLimiter
import com.adabala.medha.net.WebOrigin
import com.adabala.medha.connect.CapturePolicy
import com.adabala.medha.connect.MedhaNotificationListener
import com.adabala.medha.connect.SavePolicy
import com.adabala.medha.notify.BriefJson
import com.adabala.medha.audio.Wav
import com.adabala.medha.oai.ChatRequestParser
import com.adabala.medha.oai.EngineFailure
import com.adabala.medha.oai.MultimodalProbe
import com.adabala.medha.oai.TokenCap
import com.adabala.medha.oai.TranscriptionRequest
import com.adabala.medha.notify.BriefIntake
import com.adabala.medha.notify.BriefPolicy
import com.adabala.medha.notify.BriefTriage
import com.adabala.medha.notify.NotificationHub
import com.adabala.medha.notify.NotifyLedger
import com.adabala.medha.notify.BriefLiveness
import com.adabala.medha.notify.BriefLife
import com.adabala.medha.notify.AlertPlan
import com.adabala.medha.notify.BriefWidgets
import com.adabala.medha.sched.InferenceScheduler
import com.adabala.medha.rag.Embedder
import com.adabala.medha.rag.NoEmbedder
import com.adabala.medha.rag.Retriever
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.contentLength
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receive
import io.ktor.server.request.receiveMultipart
import io.ktor.server.request.receiveText
// Input.readBytes(), for reading a multipart FileItem's provider().
// ktor-io comes in transitively with ktor-server-core.
import io.ktor.utils.io.core.readBytes
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

// ------------------------------ request DTOs ------------------------------

@Serializable
data class GenerateRequest(
    val prompt: String,
    val system: String? = null,
    /**
     * Hard cap on output tokens. Previously absent, which made every
     * client's output limit advisory. Enforced by stopping generation
     * early rather than truncating after the fact, so the tokens past the
     * cap are never produced — see LlmEngine.generateCapped.
     */
    @kotlinx.serialization.SerialName("max_tokens") val maxTokens: Int? = null
)

@Serializable
data class GenerateResponse(
    val text: String,
    val model: String?,
    val promptTokens: Int,
    val tokens: Int,
    val ms: Long,
    val tokensPerSec: Double,
    val sessionId: String? = null,
    /** "stop" normally, "length" when max_tokens ended it. */
    @kotlinx.serialization.SerialName("finish_reason") val finishReason: String = "stop"
)

@Serializable
data class ChatTurnRequest(
    val sessionId: String,
    val message: String,
    val system: String? = null,
    val collection: String? = null,
    val ragTopK: Int = 3
)

@Serializable
data class OAChatMessage(val role: String, val content: String)

@Serializable
data class OAChatRequest(
    val model: String? = null,
    val messages: List<OAChatMessage>,
    val stream: Boolean = false,
    // Non-standard Medha extension, absent from the OpenAI spec: when set,
    // retrieval-augments the prompt from this RAG collection before
    // generating, the same as POST /chat's collection/ragTopK fields. Any
    // standard OpenAI client that never sets this sees no difference from
    // before it existed — ignoreUnknownKeys means an unrelated client's own
    // extra fields are similarly harmless here. Requires the RAG capability
    // in addition to GENERATE; see the /v1/chat/completions handler.
    val collection: String? = null,
    val ragTopK: Int = 3
)

@Serializable
data class RagIngestRequest(
    val collection: String,
    val text: String,
    val title: String? = null,
    val source: String? = null
)

@Serializable
data class RagQueryRequest(val collection: String, val query: String, val topK: Int = 3)

@Serializable
data class EmbeddingsRequest(
    val input: List<String>,
    val model: String? = null,
    /** Medha extension: "query" or "document" (default). */
    @kotlinx.serialization.SerialName("input_type") val inputType: String = "document"
)

@Serializable
data class ReindexRequest(val collection: String? = null)

@Serializable
data class StoreItem(val key: String, val value: String)

@Serializable
data class BulkStoreRequest(val items: List<StoreItem>)

@Serializable
data class PairRequest(val code: String)

@Serializable
data class NotifyRequest(
    val id: String = "default",
    val title: String,
    val text: String = "",
    val ongoing: Boolean = false,
    val progressCurrent: Int = -1,
    val progressMax: Int = -1,
    val silent: Boolean = true,
    /**
     * Optional http(s) URL opened when the notification is tapped.
     *
     * Without it the tap opens Medha, which was the only behaviour before
     * v0.12.1 — so a client that wanted the user taken somewhere put a URL
     * in [text], where Android does not linkify it and it was simply dead
     * characters.
     *
     * Validated exactly like a brief item's link: http(s) only, no
     * whitespace or control characters. An unsafe link is **dropped and
     * the notification still posts** — losing the tap target is a smaller
     * failure than losing the alert. The response says which happened.
     */
    val link: String? = null,
    /**
     * v0.28.0: when to show it, epoch ms. Absent or within a minute: now.
     * Later: Medha keeps it and shows it then, even if the client is asleep.
     */
    val at: Long? = null,
    /** v0.28.0: the brief item this is about; adds Done / Snooze buttons. */
    val itemId: String? = null,
    /** v0.28.0: the item's due time, so Snooze can choose "an hour". */
    val dueAt: Long? = null
)

/** v0.28.0: POST /widget/heartbeat. */
@Serializable
data class HeartbeatRequest(val everySeconds: Long? = null)

@Serializable
data class WidgetItem(
    val title: String,
    val text: String = "",
    /**
     * Optional http(s) URL for the item. Tapping the line in Medha's brief
     * opens it. Anything that is not http(s) is dropped rather than
     * rejected, so one bad item does not fail a whole post -- see
     * BriefJson.isSafeLink for why the scheme list is deliberately boring.
     */
    val link: String? = null,
    /**
     * When this comes due, epoch ms. Optional, and the reason the redesign
     * is possible: Medha derives the urgency band and the "10d over" chip
     * from it at draw time.
     *
     * Before this, a client sent that distance as prose in [text], which is
     * wrong as soon as the clock passes midnight — a real device was
     * observed showing a five-hour-old string still claiming "10 days".
     */
    val dueAt: Long? = null,
    /**
     * Glyph hint: bill, date, event, alert, done or note. Anything else is
     * dropped to null rather than refused.
     */
    val kind: String? = null
)

/**
 * When something comes due, and who says so.
 *
 * The second field is the whole reason this is an object rather than a bare
 * `dueAt`. v0.19.1 put four emails on the user's agenda with dates Medha had
 * scraped out of their own prose — "Re: Delayed employees for 11:30 on
 * 17/11/2026" became an obligation due tomorrow — because a date was a date
 * and nothing recorded where it came from.
 *
 * Now that the agent does the reading, it is the one that knows. A calendar
 * entry's start time is `declared`; a time it found in a sentence is
 * `inferred`, and an inferred date sorts and persists but may not promote to
 * the home screen. See [com.adabala.medha.notify.BriefTriage].
 */
@Serializable
data class ObligationDue(
    /** Epoch ms. A non-positive value is dropped: 0 is a real instant. */
    val at: Long? = null,
    /**
     * `declared` or `inferred`. Anything else, including absent, is taken as
     * declared — a client that put a date in a structured field is asserting
     * it, and the failure this guards against is a guess passing as a
     * commitment, not the reverse.
     */
    val provenance: String? = null
)

/**
 * An obligation, as the side with the memory understands it.
 *
 * The v1 shape ([WidgetItem]) is a rendered row: a title, a body, and
 * whatever Medha could derive from them. That turned out to be the wrong
 * boundary. By the time a row exists the thing has been flattened into
 * display text with no identity, so Medha could not tell a reschedule from a
 * new meeting, a dismissal did not survive a reword, and the only way to
 * learn that something was cancelled was to read the word off the front of a
 * subject line.
 *
 * This shape says what the thing IS and lets Medha decide how to draw it.
 * Medha is sensors, model and surface; the client is memory and judgement.
 */
@Serializable
data class Obligation(
    val title: String,
    val text: String = "",
    /**
     * The client's own stable identity for this obligation, opaque to Medha.
     *
     * Optional, and worth sending: it is what makes a dismissal survive a
     * reword and a reschedule recognisable as the same commitment. Capped at
     * [com.adabala.medha.notify.BriefJson.MAX_ID_LENGTH].
     */
    val id: String? = null,
    val due: ObligationDue? = null,
    /** Glyph hint, one of [com.adabala.medha.notify.BriefPolicy.KINDS]. */
    val kind: String? = null,
    /**
     * `open`, `done` or `cancelled`. Absent means the client did not say,
     * and Medha falls back to reading the title.
     *
     * Only demotes. `done` and `cancelled` take an item off the agenda;
     * `open` does not override a title that announces a cancellation, because
     * a wrongly demoted item is one tap away on the full brief and a wrongly
     * promoted one is a cancelled meeting on the home screen at its old hour.
     * `GET /widget/content` echoes the lane Medha concluded.
     */
    val state: String? = null,
    /**
     * Where a tap goes, in preference order.
     *
     * A list because an obligation genuinely has several — the thread, the
     * app, the payment page — and v1 had room for one. Today Medha uses the
     * FIRST http(s) entry and drops the rest; the widget row and the detail
     * sheet each have exactly one tap target, and inventing UI for the others
     * is not something to do speculatively. The response reports how many
     * survived, so a client can see what happened rather than assume.
     */
    val links: List<String> = emptyList(),
    /**
     * Whether a person committed to this, or an app merely mentioned it.
     *
     * Defaults true, because posting to someone's brief IS the assertion
     * that it needs them. Send `false` for anything you are relaying rather
     * than vouching for — an obligation you inferred from a notification,
     * say — and it will reach the home screen only if it also carries a
     * declared date.
     *
     * This is now the primary test for the agenda, replacing "has a date".
     * The date rule kept "pick up the dry cleaning" off the home screen
     * forever while admitting any app that happened to mention a time. See
     * [com.adabala.medha.notify.BriefTriage].
     */
    val committed: Boolean = true,
    /**
     * When this obligation began, epoch milliseconds: a task's creation, the
     * first nudge of a follow-up. Optional.
     *
     * An undated row's right-hand mark shows how long it has been waiting
     * when this is sent, and how long since your last post when it is not —
     * which is the same for every row you send, and so says nothing. A value
     * more than a few minutes in the future is ignored.
     */
    val since: Long? = null,
    /**
     * v0.28.0: who or what this waits on ("Ravi", "the bank"), if anyone.
     * The brief screen groups these under Waiting on others. Clipped to 60.
     */
    val waitingOn: String? = null
)

@Serializable
data class WidgetRequest(
    /**
     * The v1 shape: rendered rows. Still supported and still what hg_agent
     * posted before v0.20.0, so it cannot become required-by-absence.
     *
     * Nullable as of v0.20.0 so a v2 client can send [obligations] instead.
     * An explicit empty list is still a withdrawal; omitting BOTH fields is a
     * 400 rather than a silent clear, because "I sent you nothing" and "take
     * my section down" should not be the same request.
     */
    val items: List<WidgetItem>? = null,
    /**
     * The v2 shape. Exactly one of this and [items] may be present: sending
     * both is a 400 rather than a merge, because a client that disagrees with
     * itself about which protocol it speaks is not something to guess at.
     */
    val obligations: List<Obligation>? = null,
    /**
     * How long this section should live, in seconds. Clamped server-side to
     * [com.adabala.medha.notify.BriefPolicy.MIN_TTL_MS]..`MAX_TTL_MS`, so a
     * client cannot pin content to the home screen indefinitely. Omitted
     * means the 24-hour default.
     */
    val ttlSeconds: Long? = null
)

@Serializable
data class ErrorResponse(val error: String, val code: String? = null)

/**
 * Medha's loopback HTTP surface.
 *
 * Security model
 * --------------
 * The server binds to 127.0.0.1, so nothing off-device can reach it. That is
 * NOT sufficient on its own: any page the user opens in a browser can issue
 * `fetch("http://127.0.0.1:8080/generate", {method:"POST"})`, and the browser
 * will send it. CORS does not prevent the request, only the reading of the
 * reply — so a permissive `anyHost()` policy (what v0.1 shipped) additionally
 * let that page read the model's output.
 *
 * Two changes close this:
 *   1. A bearer token is required on every endpoint that generates, reads, or
 *      mutates data. A drive-by request has no way to learn it.
 *   2. CORS is restricted to the loopback origins Medha itself serves.
 *
 * The bundled demo UI is served unauthenticated and has the token substituted
 * into it, so same-origin PWAs work with no setup. A web app served from any
 * other origin pairs first (see PairingManager) and then sends
 * `Authorization: Bearer <token>` like any other client.
 */
class LocalServer(
    private val appContext: Context,
    private val engine: LlmEngine,
    private val port: Int,
    private val db: MedhaDatabase,
    private val requireAuth: Boolean = true,
    private val embedder: Embedder = NoEmbedder,
    private val registry: ClientRegistry,
    private val scheduler: InferenceScheduler,
    private val notifier: NotificationHub,
    /**
     * Shared with MainActivity: the user generates a code in the UI and a web
     * app redeems it here, so both sides must see the same instance. Held by
     * InferenceService and handed to both.
     */
    private val pairing: PairingManager
) {
    private var server: ApplicationEngine? = null

    /**
     * Per-client budget for POST /notify: a burst of [NOTIFY_BURST] then
     * [NOTIFY_PER_MINUTE] a minute sustained. Sized for an app that posts a
     * handful of cards when it syncs and then goes quiet, and far below what
     * a runaway setInterval would want.
     */
    private val notifyLimiter = RateLimiter(
        capacity = NOTIFY_BURST,
        refillPerMinute = NOTIFY_PER_MINUTE
    )
    private val memory = MemoryRepository(db)
    private val retriever = Retriever(db, embedder)
    private val jsonFormat = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun start() {
        if (server != null) return

        // Ask before Ktor does.
        //
        // CIO binds inside its accept job, on another coroutine, after
        // start(wait = false) has returned -- so a BindException from it
        // reaches the default uncaught handler instead of this function's
        // caller, and the process dies. Probing here makes the common case
        // (something else is already on this port) a synchronous throw that
        // InferenceService's runCatching can report like any other failure.
        // See PortProbe for the trace this came from.
        if (!PortProbe.isFree(LOOPBACK, port)) {
            throw java.net.BindException(PortProbe.explain(LOOPBACK, port))
        }

        // Revoking the capture capability has to delete the captures, not
        // just stop new ones -- otherwise turning it off leaves a fortnight
        // of notification history on the device for whatever is granted the
        // capability next.
        //
        // Here rather than in the capability editor because this is the one
        // choke point every path shares: granting, revoking, rotating and
        // deleting a client all call restartServiceIfLive(), and the log can
        // only ever be read through a server that has passed this line. A
        // capability change made while the server is down still takes
        // effect, because the listener's own gate stops writing the moment
        // the grant goes and nothing can read the table until a server comes
        // back up and clears it.
        if (!registry.anyoneHas(ClientRegistry.Cap.CAPTURES)) {
            val dropped = runCatching { db.capturesClear() }.getOrDefault(0)
            if (dropped > 0) Diagnostics.i(TAG, "cleared $dropped captures: nothing may read them")
        }

        server = embeddedServer(CIO, port = port, host = LOOPBACK) {

            install(ContentNegotiation) { json(jsonFormat) }

            install(StatusPages) {
                exception<Throwable> { call, cause ->
                    // A limit the engine reports is not a server fault. Hand
                    // back the 4xx the client can act on instead of a 500 it
                    // can only retry -- see EngineFailure for the trace.
                    EngineFailure.map(cause)?.let { m ->
                        Diagnostics.w(TAG, "${call.request.path()}: ${m.code} — ${m.message}")
                        call.respond(
                            HttpStatusCode.fromValue(m.status),
                            ErrorResponse(error = m.message, code = m.code)
                        )
                        return@exception
                    }
                    SystemInfo.recordFailure()
                    Diagnostics.e(TAG, "Unhandled server error on ${call.request.path()}", cause)
                    // Return structured JSON, not a bare string: clients were
                    // getting a text/plain body where they expected an object.
                    call.respond(
                        HttpStatusCode.InternalServerError,
                        ErrorResponse(
                            error = cause.message ?: cause::class.simpleName ?: "unknown error",
                            code = "internal_error"
                        )
                    )
                }
            }

            // NOTE: no install(CORS). Cross-origin handling is done by hand in
            // the interceptor below, because the allowed set changes as web
            // apps pair and because Ktor 2.3's CORS plugin cannot emit the
            // Private Network Access header Chrome requires. See CorsPolicy.

            intercept(ApplicationCallPipeline.Plugins) {
                val path = call.request.path()

                // ---------------------------- CORS ----------------------------
                // First, before auth: a preflight carries no Authorization
                // header by definition, so answering it after the auth check
                // would 401 every cross-origin request before the browser ever
                // sent the real one.
                val decision = CorsPolicy.decide(
                    originHeader = call.request.headers[HttpHeaders.Origin],
                    method = call.request.httpMethod.value,
                    // Plain == on a nullable rather than String?.equals(…,
                    // ignoreCase): the extension-on-nullable form reads as a
                    // call on a possibly-null receiver and is easy to
                    // misread when skimming a security check.
                    requestsPrivateNetwork =
                        call.request.headers[CorsPolicy.REQUEST_PRIVATE_NETWORK]
                            ?.trim()?.lowercase() == "true",
                    allowedOrigins = allowedOrigins()
                )
                decision.headers.forEach { (k, v) -> call.response.header(k, v) }
                decision.shortCircuitStatus?.let { status ->
                    call.respond(HttpStatusCode.fromValue(status))
                    return@intercept finish()
                }

                val len = call.request.contentLength() ?: 0L
                if (len > MAX_BODY_BYTES) {
                    call.respond(
                        HttpStatusCode.PayloadTooLarge,
                        ErrorResponse("body exceeds ${MAX_BODY_BYTES / (1024 * 1024)} MB", "too_large")
                    )
                    return@intercept finish()
                }

                val client = resolveClient(call)
                if (client != null) {
                    // ---------------------- origin binding ----------------------
                    // A token issued to a web app only works from that web
                    // app's origin. Without this, a token copied out of one
                    // site's localStorage and pasted into another page would
                    // work perfectly: CORS alone governs who may *read* the
                    // reply, and says nothing about who may hold a token.
                    //
                    // An absent Origin is allowed through deliberately. curl,
                    // a native client and the hello-medha sample all send
                    // none, and the user may legitimately copy a token into
                    // one of those from the client list.
                    val presentedOrigin = WebOrigin.canonical(call.request.headers[HttpHeaders.Origin])
                    val bound = client.webOrigin
                    if (bound != null && presentedOrigin != null && presentedOrigin != bound) {
                        Diagnostics.w(
                            TAG,
                            "token for '${client.id}' presented from $presentedOrigin, bound to $bound"
                        )
                        call.respond(
                            HttpStatusCode.Forbidden,
                            ErrorResponse(
                                "this token is bound to $bound and cannot be used from $presentedOrigin",
                                "origin_mismatch"
                            )
                        )
                        return@intercept finish()
                    }

                    call.attributes.put(CLIENT_KEY, client)
                    // Throttled internally to at most one write per hour per
                    // client, so this costs a map lookup on the vast majority
                    // of requests. See ClientRegistry.touch.
                    registry.touch(client.token)
                }

                if (requireAuth && !isPublic(path) && client == null) {
                    call.response.header(HttpHeaders.WWWAuthenticate, "Bearer realm=\"medha\"")
                    call.respond(
                        HttpStatusCode.Unauthorized,
                        ErrorResponse(
                            "missing or invalid API token; send 'Authorization: Bearer <token>'",
                            "unauthorized"
                        )
                    )
                    return@intercept finish()
                }
            }

            routing {

                // ------------------- health & introspection -------------------

                // Public by design so the launcher UI and a PWA splash screen can
                // tell whether the service is up before they hold a token.
                get("/health") {
                    val mm = multimodal()
                    call.respondJson(buildJsonObject {
                        put("status", "ok")
                        put("modelLoaded", engine.isLoaded)
                        put("backend", engine.configuredBackend.name)
                        put("busy", engine.isBusy)
                        put("authRequired", requireAuth)
                        put("error", engine.lastError ?: "")
                        // Capability block so a client can switch multimodal
                        // on by itself instead of being configured by hand.
                        //
                        // These are RUNTIME facts, not AAR facts. Until
                        // v0.11.0 they came from the probe alone and were
                        // wrong in both directions at once: the probe matched
                        // method names while the SDK expresses media as types,
                        // so it reported false on an AAR that supports both —
                        // and had it reported true, the engine was still being
                        // constructed with no visionBackend or audioBackend,
                        // so every multimodal request would have failed
                        // anyway. A capability is advertised here only when
                        // the AAR can express it AND this engine actually
                        // initialized with it, which additionally proves the
                        // loaded weights carry the encoder.
                        putJsonObject("capabilities") {
                            put("text", true)
                            put("vision", visionLive())
                            put("audio", audioLive())
                        }
                        // What the AAR could do, kept separate so a client
                        // can tell "this build cannot" from "this model
                        // cannot" without reading /system.
                        putJsonObject("aar_supports") {
                            put("vision", mm.vision)
                            put("audio", mm.audio)
                        }
                        put("multimodal_mode", engine.multimodalMode)
                        // An error is only an error if something is
                        // actually unavailable.
                        //
                        // The first device to run v0.11.x reported
                        // audio: true alongside a multimodal_error reading
                        // "Model requires one of [cpu] but Audio backend is
                        // GPU". Both were true — the GPU rung was refused
                        // and the CPU rung succeeded — but a client reading
                        // them together would conclude the server was
                        // broken while audio worked perfectly. So a
                        // recorded failure that the ladder recovered from
                        // is a NOTE, and only an unmet capability is an
                        // error.
                        val visionMissing = mm.vision && !visionLive()
                        val audioMissing = mm.audio && !audioLive()
                        when {
                            visionMissing || audioMissing -> put(
                                "multimodal_error",
                                listOfNotNull(
                                    if (visionMissing) engine.visionUnavailableReason() else null,
                                    if (audioMissing) engine.audioUnavailableReason() else null
                                ).distinct().joinToString("; ")
                            )

                            // The model declared a requirement. Not a
                            // fallback, not a fault, and nothing anyone can
                            // change from here — so it is stated as a fact
                            // about the weights rather than as a warning
                            // about a more capable configuration we failed
                            // to reach. There was none.
                            engine.multimodalConstrained -> put(
                                "multimodal_note",
                                engine.multimodalConstraint!!.explain()
                            )

                            engine.multimodalDegraded -> put(
                                "multimodal_note",
                                "running on '${engine.multimodalMode}' rather than the " +
                                    "configured backend; everything advertised above works. " +
                                    "The more capable configuration was refused: " +
                                    (engine.multimodalError ?: "reason not recorded")
                            )
                        }
                        put("max_context", MAX_CONTEXT_TOKENS)
                        put("max_audio_seconds", ChatRequestParser.MAX_AUDIO_SECONDS.toInt())
                        put("max_image_bytes", ChatRequestParser.MAX_IMAGE_BYTES)
                        put("max_images", LlmEngine.MAX_IMAGES_PER_REQUEST)
                        put("queue_depth", engine.queueDepth)
                    })
                }

                get("/system") {
                    val mem = SystemInfo.memory(appContext)
                    call.respondJson(buildJsonObject {
                        put("name", "Medha")
                        put("version", BuildInfo.VERSION)
                        put("modelLoaded", engine.isLoaded)
                        put("model", engine.loadedModelPath ?: "")
                        put("backendConfigured", engine.configuredBackend.name)
                        put("backendVerified", engine.isLoaded) // best we can honestly say
                        put("loadMs", engine.loadMs)
                        put("uptimeMs", SystemInfo.uptimeMs())
                        put("thermal", SystemInfo.thermalStatus(appContext))
                        put("thermalHeadroom", SystemInfo.thermalHeadroom(appContext))
                        SystemInfo.cpuInfo().forEach { (k, v) -> put(k, v) }
                        put("freeStorageMb", SystemInfo.freeStorageMb(appContext))
                        put("dbSizeBytes", db.sizeBytes(appContext))
                        put("fullTextIndex", db.hasFullTextIndex)
                        put("embeddingModel", retriever.embeddingId)
                        // The probe's own findings, so a build that does
                        // support multimodal can be identified from one call
                        // rather than from guesswork. imageMethods /
                        // audioMethods carry real signatures.
                        putJsonObject("multimodal") {
                            val mm = multimodal()
                            // Live first: what a client can actually use.
                            put("vision", visionLive())
                            put("audio", audioLive())
                            put("mode", engine.multimodalMode)
                            engine.multimodalError?.let { put("error", it) }
                            // Then what the AAR itself supports, with the
                            // evidence behind the verdict. Until v0.11.0
                            // this reported two booleans and a method
                            // COUNT, which made a wrong answer impossible
                            // to diagnose without a rebuild — and the
                            // answer was wrong. The evidence and class
                            // lists are the point.
                            put("aarVision", mm.vision)
                            put("aarAudio", mm.audio)
                            put("summary", MultimodalProbe.summary(mm))
                            putJsonArray("visionEvidence") { mm.visionEvidence.forEach { add(it) } }
                            putJsonArray("audioEvidence") { mm.audioEvidence.forEach { add(it) } }
                            putJsonArray("classesFound") { mm.classesFound.forEach { add(it) } }
                            putJsonArray("classesMissing") { mm.classesMissing.forEach { add(it) } }
                            put("hasSessionPath", mm.hasSessionPath)
                            put("hasConversationPath", mm.hasConversationPath)
                            put("sdkMethodCount", mm.allMethods.size)
                            // The Message accessors specifically. 225 methods
                            // were already being collected and only their
                            // COUNT reported, so three diagnostics in a row
                            // said "no known text accessor on Message" while
                            // carrying the answer in a field nobody printed.
                            // Entries read "Message.getX(): Type" —
                            // MultimodalProbe keys them by simple name.
                            putJsonArray("messageMethods") {
                                mm.allMethods
                                    .filter { it.startsWith("Message.") }
                                    .forEach { add(it) }
                            }
                        }
                        put("vectorSearch", retriever.vectorEnabled)
                        embedder.trouble?.let { put("vectorSearchTrouble", it) }
                        put("embeddedChunks", db.countEmbedded(retriever.embeddingId))
                        SystemInfo.deviceInfo().forEach { (k, v) -> put(k, v) }
                        put("memTotalMb", mem.totalMb)
                        put("memAvailMb", mem.availMb)
                        put("memUsedMb", mem.usedMb)
                        put("appHeapMb", mem.appUsedMb)
                        put("appHeapMaxMb", mem.appMaxMb)
                        put("lowMemory", mem.lowMemory)
                    })
                }

                get("/metrics") {
                    call.respondJson(buildJsonObject {
                        SystemInfo.metrics().forEach { (k, v) ->
                            when (v) {
                                is Long -> put(k, v)
                                is Double -> put(k, v)
                                is Int -> put(k, v)
                                is Boolean -> put(k, v)
                                else -> put(k, v.toString())
                            }
                        }
                        memory.stats().forEach { (k, v) -> put("db_$k", v) }
                        put("inFlight", engine.queueDepth)
                    })
                }

                // -------------------- simple generation --------------------

                post("/generate") {
                    if (!engine.isLoaded) return@post call.notReady()
                    call.requireCap(ClientRegistry.Cap.GENERATE) ?: return@post
                    val req = call.receive<GenerateRequest>()
                    if (req.prompt.isBlank()) return@post call.badRequest("prompt must not be blank")
                    val r = try {
                        scheduler.submit(priorityOf(call)) {
                            engine.generateCapped(req.prompt, req.system, req.maxTokens)
                        }
                    } catch (e: InferenceScheduler.Rejected) {
                        return@post call.rejected(e)
                    } catch (e: InferenceScheduler.TimedOut) {
                        return@post call.timedOut(e)
                    }
                    call.respond(
                        GenerateResponse(
                            text = r.text,
                            model = engine.loadedModelPath,
                            promptTokens = r.promptTokens,
                            tokens = r.tokens,
                            ms = r.ms,
                            tokensPerSec = r.tokensPerSec,
                            finishReason = if (r.hitCap) "length" else "stop"
                        )
                    )
                }

                post("/generate/stream") {
                    if (!engine.isLoaded) return@post call.notReady()
                    // Was missing entirely: any authenticated client, even one
                    // granted zero capabilities, could still generate text
                    // through this endpoint while /generate correctly required
                    // GENERATE. Streaming and non-streaming must enforce the
                    // same authorization, not just the same admission control.
                    call.requireCap(ClientRegistry.Cap.GENERATE) ?: return@post
                    val req = call.receive<GenerateRequest>()
                    if (req.prompt.isBlank()) return@post call.badRequest("prompt must not be blank")
                    // Admission happens BEFORE the SSE response starts, via
                    // acquire() rather than submit(): once respondTextWriter
                    // sends headers, a Rejected/TimedOut caught afterwards
                    // could no longer send a clean 429/504 on top of it. See
                    // InferenceScheduler.acquire for the full reasoning.
                    val permit = try {
                        scheduler.acquire(priorityOf(call))
                    } catch (e: InferenceScheduler.Rejected) {
                        return@post call.rejected(e)
                    } catch (e: InferenceScheduler.TimedOut) {
                        return@post call.timedOut(e)
                    }
                    permit.use {
                        call.prepareSse()
                        call.respondTextWriter(ContentType.Text.EventStream) {
                            engine.generateStream(req.prompt, req.system, req.maxTokens).collect { delta ->
                                // Payload is JSON-encoded so newlines survive SSE
                                // framing. The old code emitted a raw string with
                                // "\n" escaped by hand, which broke any consumer
                                // that took the spec literally.
                                write("data: ${jsonStr(delta)}\n\n")
                                flush()
                            }
                            write("data: [DONE]\n\n")
                            flush()
                        }
                    }
                }

                // ------------- multi-turn chat with SQLite memory -------------

                post("/chat") {
                    if (!engine.isLoaded) return@post call.notReady()
                    val client = call.requireCap(ClientRegistry.Cap.MEMORY) ?: return@post
                    val req = call.receive<ChatTurnRequest>()
                    if (req.sessionId.isBlank()) return@post call.badRequest("sessionId is required")
                    if (req.message.isBlank()) return@post call.badRequest("message must not be blank")

                    // Namespaced from the token, so two PWAs cannot collide on
                    // a session id or read each other's threads.
                    val conv = memory.getOrCreate(client.scope(req.sessionId), req.system)
                    val history = memory.history(conv.id)
                    val collection = req.collection?.takeIf { it.isNotBlank() }
                    val context = if (collection != null) {
                        // Separate from the MEMORY capability this endpoint
                        // already requires: MEMORY lets a client hold a
                        // conversation, RAG lets it read back a collection's
                        // contents. /rag/query and /v1/chat/completions both
                        // draw this same distinction; this closes the one
                        // place that didn't.
                        val ragClient = call.requireCap(ClientRegistry.Cap.RAG) ?: return@post
                        retriever.retrieve(ragClient.scope(collection), req.message, req.ragTopK)
                            .map { it.text }
                    } else {
                        emptyList()
                    }

                    val prompt = memory.buildPrompt(
                        conv.systemInstruction ?: req.system, history, req.message, context
                    )
                    val r = try {
                        scheduler.submit(priorityOf(call)) { engine.generate(prompt) }
                    } catch (e: InferenceScheduler.Rejected) {
                        return@post call.rejected(e)
                    } catch (e: InferenceScheduler.TimedOut) {
                        return@post call.timedOut(e)
                    }
                    // Atomic: the user turn is no longer written separately from
                    // the assistant turn, so a failure cannot half-persist.
                    memory.appendTurn(conv.id, req.message, r.text)

                    call.respond(
                        GenerateResponse(
                            text = r.text,
                            model = engine.loadedModelPath,
                            promptTokens = r.promptTokens,
                            tokens = r.tokens,
                            ms = r.ms,
                            tokensPerSec = r.tokensPerSec,
                            sessionId = req.sessionId
                        )
                    )
                }

                // ---------------------- session management ----------------------

                get("/sessions") {
                    val client = call.requireCap(ClientRegistry.Cap.MEMORY) ?: return@get
                    val limit = call.intParam("limit", 100).coerceIn(1, 500)
                    val offset = call.intParam("offset", 0).coerceAtLeast(0)
                    call.respondJson(buildJsonObject {
                        putJsonArray("sessions") {
                            memory.listSessions(500, 0)
                                .filter { client.owns(it.sessionId) }
                                .drop(offset).take(limit).forEach { s ->
                                addJsonObject {
                                    put("sessionId", client.unscope(s.sessionId))
                                    put("title", s.title ?: "")
                                    put("messages", s.messageCount)
                                    put("updatedAt", s.updatedAt)
                                }
                            }
                        }
                    })
                }

                get("/sessions/{id}/messages") {
                    val client = call.requireCap(ClientRegistry.Cap.MEMORY) ?: return@get
                    val id = client.scope(call.parameters["id"].orEmpty())
                    if (id.isBlank()) return@get call.badRequest("session id is required")
                    val limit = call.intParam("limit", 50).coerceIn(1, 500)
                    call.respondJson(buildJsonObject {
                        put("sessionId", id)
                        putJsonArray("messages") {
                            memory.messages(id, limit).forEach { m ->
                                addJsonObject {
                                    put("role", m.role)
                                    put("content", m.content)
                                    put("createdAt", m.createdAt)
                                }
                            }
                        }
                    })
                }

                delete("/sessions/{id}") {
                    val client = call.requireCap(ClientRegistry.Cap.MEMORY) ?: return@delete
                    val id = client.scope(call.parameters["id"].orEmpty())
                    if (id.isBlank()) return@delete call.badRequest("session id is required")
                    val deleted = memory.delete(id)
                    call.respondJson(buildJsonObject {
                        put("deleted", deleted)
                        put("sessionId", id)
                    })
                }

                // ---------------------- OpenAI-compatible ----------------------

                get("/v1/models") {
                    call.respondJson(buildJsonObject {
                        put("object", "list")
                        putJsonArray("data") {
                            addJsonObject {
                                put("id", modelId())
                                put("object", "model")
                                put("created", nowSeconds())
                                put("owned_by", "medha")
                            }
                        }
                    })
                }

                /**
                 * OpenAI-compatible speech-to-text.
                 *
                 * This is the endpoint that lets a client stop shipping its
                 * own ASR stack. It takes the same multipart form as
                 * OpenAI's, so an existing client changes a base URL and
                 * nothing else.
                 *
                 * Accepts WAV, and raw 16-bit PCM for anything recording
                 * straight off Android's AudioRecord — which produces no
                 * header at all, and is what every on-device client
                 * actually has. Compressed formats are refused rather than
                 * decoded: shipping an mp3 decoder to save a caller one
                 * ffmpeg call is not a trade worth making on a phone.
                 */
                post("/v1/audio/transcriptions") {
                    if (!engine.isLoaded) return@post call.notReady()
                    call.requireCap(ClientRegistry.Cap.GENERATE) ?: return@post

                    if (!audioLive()) {
                        val why = engine.audioUnavailableReason()
                        Diagnostics.i(TAG, "rejected transcription: $why")
                        return@post call.respond(
                            HttpStatusCode.NotImplemented,
                            ErrorResponse(
                                "this build cannot transcribe audio: $why. " +
                                    "GET /health reports capabilities ahead of time.",
                                "audio_unsupported"
                            )
                        )
                    }

                    // Refuse on the declared length before reading a byte,
                    // so an oversized upload costs no memory on a phone
                    // that already has the model resident.
                    val declared = call.request.contentLength() ?: -1L
                    if (declared > TranscriptionRequest.MAX_UPLOAD_BYTES * 2L) {
                        return@post call.respond(
                            HttpStatusCode.PayloadTooLarge,
                            ErrorResponse(
                                "request is ${declared / 1024} KB; the audio limit is " +
                                    "${TranscriptionRequest.MAX_UPLOAD_BYTES / 1024} KB",
                                "file_too_large"
                            )
                        )
                    }

                    var fileBytes: ByteArray? = null
                    var fileName: String? = null
                    val fields = mutableMapOf<String, String>()
                    try {
                        call.receiveMultipart().forEachPart { part ->
                            try {
                                when (part) {
                                    // provider(), not streamProvider().
                                    //
                                    // `streamProvider` is a Ktor 1.x name.
                                    // It does still exist at 2.3.12, but
                                    // only as a JVM-only EXTENSION PROPERTY
                                    // in ktor-http/jvm's MultipartJvm.kt,
                                    // so it needs its own import and
                                    // otherwise fails to resolve with a
                                    // message that reads like a missing
                                    // API. `provider(): Input` is the
                                    // member, and provider().readBytes() is
                                    // the idiom Ktor's own server code uses
                                    // (see TestApplicationRequest.kt).
                                    //
                                    // No close() here: PartData.dispose is
                                    // a lambda invoked in the finally
                                    // below, and CIO's implementation of it
                                    // releases the part's buffers. Ktor's
                                    // own call sites close nothing either.
                                    is PartData.FileItem ->
                                        if (fileBytes == null) {
                                            fileName = part.originalFileName
                                            fileBytes = part.provider().readBytes()
                                        }
                                    is PartData.FormItem -> fields[part.name.orEmpty()] = part.value
                                    else -> Unit
                                }
                            } finally {
                                part.dispose()
                            }
                        }
                    } catch (e: Exception) {
                        return@post call.respond(
                            HttpStatusCode.BadRequest,
                            ErrorResponse(
                                "could not read the multipart body: ${e.message}",
                                "bad_request"
                            )
                        )
                    }

                    val raw = fileBytes ?: return@post call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorResponse(
                            "a 'file' part is required (multipart/form-data)",
                            "bad_request"
                        )
                    )

                    val opts: TranscriptionRequest.Parsed
                    val wav: ByteArray
                    val seconds: Double
                    try {
                        opts = TranscriptionRequest.parseFields(fields)
                        // Wrap before validating: a headerless PCM upload is
                        // legitimate and must not be rejected as unreadable.
                        wav = Wav.ensureWav(raw)
                        seconds = TranscriptionRequest.validateAudio(
                            wav, ChatRequestParser.MAX_AUDIO_SECONDS
                        )
                    } catch (e: TranscriptionRequest.Invalid) {
                        return@post call.respond(
                            HttpStatusCode.fromValue(e.status),
                            ErrorResponse(e.message, e.code)
                        )
                    }

                    val instruction = TranscriptionRequest.instruction(opts.language, opts.prompt)
                    val result = try {
                        scheduler.submit(priorityOf(call)) {
                            engine.generateMultimodal(
                                text = instruction,
                                audio = listOf(wav)
                            )
                        }
                    } catch (e: InferenceScheduler.Rejected) {
                        return@post call.rejected(e)
                    } catch (e: InferenceScheduler.TimedOut) {
                        return@post call.timedOut(e)
                    } catch (e: LlmEngine.MultimodalUnavailable) {
                        return@post call.respond(
                            HttpStatusCode.NotImplemented,
                            ErrorResponse(e.message ?: "audio unavailable", "audio_unsupported")
                        )
                    }

                    val text = TranscriptionRequest.cleanTranscript(result.text)
                    Diagnostics.i(
                        TAG,
                        "transcribed ${"%.1f".format(seconds)}s " +
                            "(${fileName ?: "unnamed"}) in ${result.ms}ms"
                    )

                    when (opts.responseFormat) {
                        "text" -> call.respondText(text, ContentType.Text.Plain)

                        "verbose_json" -> call.respondJson(buildJsonObject {
                            put("task", "transcribe")
                            // Echoes the hint when one was given. Medha does
                            // not detect the language, so reporting a guess
                            // here would be inventing a fact: null means
                            // "not determined", not "unknown language".
                            put("language", opts.language)
                            put("duration", seconds)
                            put("text", text)
                            // OpenAI's verbose_json carries per-segment
                            // timings. The engine exposes none, so the array
                            // is empty rather than fabricated with a single
                            // whole-clip segment that would read as real
                            // alignment data.
                            putJsonArray("segments") {}
                            put("segments_supported", false)
                            put("model", modelId())
                            put("ms", result.ms)
                        })

                        else -> call.respondJson(buildJsonObject { put("text", text) })
                    }
                }

                post("/v1/chat/completions") {
                    if (!engine.isLoaded) return@post call.notReady()
                    // Same gap as /generate/stream: this is the endpoint most
                    // third-party OpenAI clients actually hit, so it cannot be
                    // the one that skips authorization.
                    call.requireCap(ClientRegistry.Cap.GENERATE) ?: return@post
                    // Parsed from the raw body, not via OAChatRequest.
                    //
                    // OpenAI allows `content` to be a string OR an array of
                    // typed parts, and multimodal clients send the array.
                    // Against the String-typed field this used to throw, and
                    // StatusPages turned that into a 500 -- the worst answer
                    // available, because a client whose documented fallback
                    // is "4xx means no vision/audio here" reads a 500 as a
                    // broken server and cannot degrade. See ChatRequestParser.
                    val req = try {
                        ChatRequestParser.parse(call.receiveText())
                    } catch (e: ChatRequestParser.Invalid) {
                        return@post call.respond(
                            HttpStatusCode.fromValue(e.status),
                            ErrorResponse(e.message, e.code)
                        )
                    }

                    // Multimodal: serve it, or answer truthfully about why
                    // this build cannot.
                    //
                    // 501 and not 500: the request was understood and is
                    // well-formed, this build just cannot serve it. The
                    // capability block in /health says the same thing ahead
                    // of time, so a client should not get here at all --
                    // but one that ignores /health still gets an answer it
                    // can act on rather than a crash.
                    if (req.isMultimodal) {
                        val needVision = req.hasImages && !visionLive()
                        val needAudio = req.hasAudio && !audioLive()
                        if (needVision || needAudio) {
                            val missing = listOfNotNull(
                                if (needVision) "images" else null,
                                if (needAudio) "audio" else null
                            ).joinToString(" and ")
                            val why = listOfNotNull(
                                if (needVision) engine.visionUnavailableReason() else null,
                                if (needAudio) engine.audioUnavailableReason() else null
                            ).distinct().joinToString("; ")
                            Diagnostics.i(TAG, "rejected multimodal request ($missing): $why")
                            return@post call.respond(
                                HttpStatusCode.NotImplemented,
                                ErrorResponse(
                                    "this build cannot process $missing: $why. " +
                                        "GET /health reports capabilities ahead of time.",
                                    "multimodal_unsupported"
                                )
                            )
                        }

                        if (req.images.size > LlmEngine.MAX_IMAGES_PER_REQUEST) {
                            return@post call.respond(
                                HttpStatusCode.PayloadTooLarge,
                                ErrorResponse(
                                    "${req.images.size} images; this engine was " +
                                        "initialized for at most " +
                                        "${LlmEngine.MAX_IMAGES_PER_REQUEST} per request",
                                    "too_many_images"
                                )
                            )
                        }

                        val images = try {
                            req.images.map { decodeBase64(it.base64) }
                        } catch (e: IllegalArgumentException) {
                            return@post call.respond(
                                HttpStatusCode.BadRequest,
                                ErrorResponse("image payload is not valid base64", "bad_request")
                            )
                        }
                        // ensureWav, not a raw pass-through: InputData.Audio
                        // documents WAV only, and a client recording through
                        // AudioRecord has headerless PCM. Sniffed rather than
                        // trusted, so a caller that mislabels a WAV as pcm16
                        // does not get a second header stapled on.
                        val audio = try {
                            req.audio.map { part ->
                                val wav = Wav.ensureWav(decodeBase64(part.base64))
                                // The same validation the transcription
                                // endpoint runs: sample rate and channel
                                // count are checked against what the
                                // model's encoder is built for. Skipping it
                                // here would mean a 44.1k stereo clip sails
                                // past and fails natively with a bare
                                // INTERNAL.
                                TranscriptionRequest.validateAudio(
                                    wav, ChatRequestParser.MAX_AUDIO_SECONDS
                                )
                                wav
                            }
                        } catch (e: IllegalArgumentException) {
                            return@post call.respond(
                                HttpStatusCode.BadRequest,
                                ErrorResponse("audio payload is not valid base64", "bad_request")
                            )
                        } catch (e: TranscriptionRequest.Invalid) {
                            return@post call.respond(
                                HttpStatusCode.fromValue(e.status),
                                ErrorResponse(e.message, e.code)
                            )
                        }

                        return@post respondMultimodal(
                            call = call,
                            req = req,
                            images = images,
                            audio = audio
                        )
                    }

                    val system = ChatRequestParser.systemText(req)

                    // Non-standard RAG extension (see OAChatRequest). A second,
                    // separate capability check: GENERATE lets a client run the
                    // model, RAG lets it read back a collection's contents —
                    // the same distinction /rag/query and /chat already draw.
                    val collection = req.collection?.takeIf { it.isNotBlank() }
                    val ragContext: List<String> = if (collection != null) {
                        val ragClient = call.requireCap(ClientRegistry.Cap.RAG) ?: return@post
                        val lastUser = req.messages.lastOrNull { it.role == "user" }?.text.orEmpty()
                        retriever.retrieve(ragClient.scope(collection), lastUser, req.ragTopK)
                            .map { it.text }
                    } else {
                        emptyList()
                    }

                    val prompt = buildString {
                        // Same "Relevant context:\n[1] ...\n[2] ..." shape as
                        // MemoryRepository.buildPrompt, so a caller who has
                        // learned this format from /chat sees the same thing
                        // here rather than a second format to account for.
                        if (ragContext.isNotEmpty()) {
                            append("Relevant context:\n")
                            ragContext.forEachIndexed { i, c ->
                                append("[").append(i + 1).append("] ").append(c.trim()).append("\n")
                            }
                            append("\n")
                        }
                        append(ChatRequestParser.promptText(req))
                    }

                    // 413 rather than letting the model silently drop the
                    // front of the prompt, which looks like the model
                    // ignoring instructions.
                    val promptTokens = SystemInfo.estimateTokens(prompt)
                    if (promptTokens > MAX_CONTEXT_TOKENS) {
                        return@post call.respond(
                            HttpStatusCode.PayloadTooLarge,
                            ErrorResponse(
                                "prompt is about $promptTokens tokens; the context is " +
                                    "$MAX_CONTEXT_TOKENS",
                                "context_overflow"
                            )
                        )
                    }

                    val id = "chatcmpl-" + java.util.UUID.randomUUID().toString().take(24)
                    val created = nowSeconds()

                    if (req.stream) {
                        // Same admission control as /generate/stream: the OpenAI
                        // -compat surface is the one most third-party clients
                        // actually hit, so it cannot be the endpoint that skips
                        // queue/thermal gating. acquire(), not submit() — see
                        // InferenceScheduler.acquire for why.
                        val permit = try {
                            scheduler.acquire(priorityOf(call))
                        } catch (e: InferenceScheduler.Rejected) {
                            return@post call.rejected(e)
                        } catch (e: InferenceScheduler.TimedOut) {
                            return@post call.timedOut(e)
                        }
                        permit.use {
                            call.prepareSse()
                            call.respondTextWriter(ContentType.Text.EventStream) {
                                // Spec-shaped chunks. v0.1 emitted only
                                // {"choices":[{"delta":...}]} with no id/object/
                                // created/model, which strict OpenAI clients reject
                                // outright — exactly the interop you need for
                                // pointing hf_agent at this.
                                write("data: ${chunk(id, created, roleDelta = true)}\n\n")
                                flush()
                                var pieces = 0
                                engine.generateStream(prompt, system, req.maxTokens).collect { delta ->
                                    pieces++
                                    write("data: ${chunk(id, created, content = delta)}\n\n")
                                    flush()
                                }
                                val cut = (req.maxTokens ?: 0).let { it > 0 && pieces >= it }
                                write("data: ${chunk(id, created, finish = if (cut) "length" else "stop")}\n\n")
                                flush()
                                write("data: [DONE]\n\n")
                                flush()
                            }
                        }
                    } else {
                        // generateCapped, not generate: max_tokens used
                        // to be advisory, so a client asking for 300 could
                        // get a thousand. The cap stops generation rather
                        // than truncating after the fact, so the phone never
                        // spends the compute -- which matters most for
                        // Telugu, roughly 2.2x the tokens for the same text.
                        val r = try {
                            scheduler.submit(priorityOf(call)) {
                                engine.generateCapped(prompt, system, req.maxTokens)
                            }
                        } catch (e: InferenceScheduler.Rejected) {
                            return@post call.rejected(e)
                        } catch (e: InferenceScheduler.TimedOut) {
                            return@post call.timedOut(e)
                        }
                        call.respondJson(buildJsonObject {
                            put("id", id)
                            put("object", "chat.completion")
                            put("created", created)
                            put("model", modelId())
                            putJsonArray("choices") {
                                addJsonObject {
                                    put("index", 0)
                                    // Reported from what actually happened,
                                    // not assumed: "length" only when the
                                    // cap is what ended it.
                                    put("finish_reason", if (r.hitCap) "length" else "stop")
                                    put("message", buildJsonObject {
                                        put("role", "assistant")
                                        put("content", r.text)
                                    })
                                }
                            }
                            put("usage", buildJsonObject {
                                put("prompt_tokens", r.promptTokens)
                                put("completion_tokens", r.tokens)
                                put("total_tokens", r.promptTokens + r.tokens)
                            })
                        })
                    }
                }

                post("/v1/embeddings") {
                    call.requireCap(ClientRegistry.Cap.RAG) ?: return@post
                    if (!embedder.isReady) return@post call.noEmbeddings()
                    val req = call.receive<EmbeddingsRequest>()
                    val inputs = req.input
                    if (inputs.isEmpty()) return@post call.badRequest("input must not be empty")
                    if (inputs.size > MAX_EMBED_BATCH) {
                        return@post call.badRequest("at most $MAX_EMBED_BATCH inputs per request")
                    }

                    // Asymmetric by design: a caller embedding a search query
                    // needs the query prefix, one indexing a passage needs the
                    // document prefix. OpenAI's schema has no field for this,
                    // so Medha adds "input_type" and defaults to "document",
                    // which is the safe choice for an indexing pipeline.
                    val asQuery = req.inputType.equals("query", ignoreCase = true)
                    val vectors = inputs.map { t ->
                        if (asQuery) embedder.embedQuery(t) else embedder.embedDocument(t, null)
                    }
                    if (vectors.any { it == null }) {
                        if (!embedder.isReady) return@post call.noEmbeddings()
                        return@post call.respond(
                            HttpStatusCode.InternalServerError,
                            ErrorResponse("embedding failed for one or more inputs", "embed_failed")
                        )
                    }

                    call.respondJson(buildJsonObject {
                        put("object", "list")
                        put("model", embedder.id)
                        putJsonArray("data") {
                            vectors.forEachIndexed { i, v ->
                                addJsonObject {
                                    put("object", "embedding")
                                    put("index", i)
                                    putJsonArray("embedding") { v!!.forEach { add(it) } }
                                }
                            }
                        }
                        put("usage", buildJsonObject {
                            val toks = inputs.sumOf { SystemInfo.estimateTokens(it) }
                            put("prompt_tokens", toks)
                            put("total_tokens", toks)
                        })
                    })
                }

                // ------------------------------ RAG ------------------------------

                post("/rag/ingest") {
                    val client = call.requireCap(ClientRegistry.Cap.RAG) ?: return@post
                    val req = call.receive<RagIngestRequest>()
                    if (req.collection.isBlank()) return@post call.badRequest("collection is required")
                    if (req.text.isBlank()) return@post call.badRequest("text must not be blank")
                    val r = retriever.ingest(client.scope(req.collection), req.title, req.source, req.text)
                    call.respondJson(buildJsonObject {
                        put("status", "ingested")
                        put("collection", req.collection)
                        put("chunks", r.chunks)
                        put("embedded", r.embedded)
                        put("mode", if (retriever.vectorEnabled) "hybrid" else "lexical")
                    })
                }

                post("/rag/query") {
                    val client = call.requireCap(ClientRegistry.Cap.RAG) ?: return@post
                    val req = call.receive<RagQueryRequest>()
                    if (req.collection.isBlank()) return@post call.badRequest("collection is required")
                    val hits = retriever.retrieve(client.scope(req.collection), req.query, req.topK)
                    call.respondJson(buildJsonObject {
                        put("collection", req.collection)
                        put("mode", hits.firstOrNull()?.mode ?: "none")
                        putJsonArray("hits") {
                            hits.forEach { h ->
                                addJsonObject {
                                    put("text", h.text)
                                    put("score", h.score)
                                }
                            }
                        }
                    })
                }

                post("/rag/reindex") {
                    // Added in v0.11.0, found by tools/check_route_auth.py.
                    //
                    // This was the one RAG endpoint with no capability check
                    // and no scoping, while /rag/collections and
                    // DELETE /rag/collections/{name} have both. Any
                    // authenticated client -- including a web app paired
                    // only for notifications -- could name ANOTHER client's
                    // collection in the body and get back its chunk counts,
                    // and spend the phone's battery embedding them. The
                    // namespace isolation every other path enforces was
                    // simply absent here.
                    val client = call.requireCap(ClientRegistry.Cap.RAG) ?: return@post
                    if (!embedder.isReady) return@post call.noEmbeddings()
                    val req = call.receive<ReindexRequest>()
                    val asked = req.collection?.takeIf { it.isNotBlank() }
                    // A null collection means "everything", which for a
                    // scoped client would mean everyone's. Admins may do
                    // that; everyone else must name their own collection.
                    if (asked == null && !client.isAdmin) {
                        return@post call.respond(
                            HttpStatusCode.BadRequest,
                            ErrorResponse(
                                "name a collection; only an admin client may reindex everything",
                                "collection_required"
                            )
                        )
                    }
                    // Scoped through the client, exactly as /rag/query and
                    // /rag/collections do. Passing the raw body value is
                    // what let one client reindex another's collection.
                    val scoped = if (asked == null) null else client.scope(asked)
                    val r = retriever.reindex(scoped)
                    call.respondJson(buildJsonObject {
                        put("embedded", r.embedded)
                        put("remaining", r.remaining)
                        put("status", r.status)
                        put("model", embedder.id)
                    })
                }

                get("/rag/collections") {
                    val client = call.requireCap(ClientRegistry.Cap.RAG) ?: return@get
                    call.respondJson(buildJsonObject {
                        putJsonArray("collections") {
                            db.listCollections().filter { client.owns(it.collection) }.forEach { c ->
                                addJsonObject {
                                    put("collection", client.unscope(c.collection))
                                    put("documents", c.documents)
                                    put("chunks", c.chunks)
                                    put("embedded", c.embedded)
                                }
                            }
                        }
                    })
                }

                delete("/rag/collections/{name}") {
                    val client = call.requireCap(ClientRegistry.Cap.RAG) ?: return@delete
                    val name = client.scope(call.parameters["name"].orEmpty())
                    if (name.isBlank()) return@delete call.badRequest("collection name is required")
                    val n = db.deleteCollection(name)
                    call.respondJson(buildJsonObject {
                        put("deleted", n)
                        put("collection", name)
                    })
                }


                // ------------------------- key-value store -------------------------

                put("/store/{key...}") {
                    val client = call.requireCap(ClientRegistry.Cap.STORE) ?: return@put
                    val key = (call.parameters.getAll("key") ?: emptyList()).joinToString("/")
                    if (key.isBlank()) return@put call.badRequest("key is required")
                    val body = call.receiveText()
                    if (body.length > MAX_VALUE_BYTES) {
                        return@put call.badRequest("value exceeds ${MAX_VALUE_BYTES / 1024} KB")
                    }
                    db.kvPut(client.scope(key), client.id, body)
                    call.respondJson(buildJsonObject { put("key", key); put("ok", true) })
                }

                get("/store/{key...}") {
                    val client = call.requireCap(ClientRegistry.Cap.STORE) ?: return@get
                    val key = (call.parameters.getAll("key") ?: emptyList()).joinToString("/")
                    val v = db.kvGet(client.scope(key))
                        ?: return@get call.respond(
                            HttpStatusCode.NotFound, ErrorResponse("no such key", "not_found")
                        )
                    call.respondText(v, ContentType.Application.Json)
                }

                delete("/store/{key...}") {
                    val client = call.requireCap(ClientRegistry.Cap.STORE) ?: return@delete
                    val key = (call.parameters.getAll("key") ?: emptyList()).joinToString("/")
                    call.respondJson(buildJsonObject {
                        put("deleted", db.kvDelete(client.scope(key)))
                    })
                }

                get("/store") {
                    val client = call.requireCap(ClientRegistry.Cap.STORE) ?: return@get
                    val prefix = call.request.queryParameters["prefix"].orEmpty()
                    val limit = call.intParam("limit", 100).coerceIn(1, 1000)
                    val offset = call.intParam("offset", 0).coerceAtLeast(0)
                    val scoped = client.scope(prefix)
                    call.respondJson(buildJsonObject {
                        put("prefix", prefix)
                        put("total", db.kvCount(scoped))
                        putJsonArray("items") {
                            db.kvList(scoped, limit, offset).forEach { (k, v, at) ->
                                addJsonObject {
                                    put("key", client.unscope(k))
                                    put("updatedAt", at)
                                    put("value", v)
                                }
                            }
                        }
                    })
                }

                post("/store/bulk") {
                    val client = call.requireCap(ClientRegistry.Cap.STORE) ?: return@post
                    val req = call.receive<BulkStoreRequest>()
                    if (req.items.isEmpty()) return@post call.badRequest("items must not be empty")
                    if (req.items.size > MAX_BULK) {
                        return@post call.badRequest("at most $MAX_BULK items per request")
                    }
                    // One transaction: a 500-message classification pass is one
                    // commit rather than 500 fsyncs.
                    val n = db.kvPutAll(client.id, req.items.map { client.scope(it.key) to it.value })
                    call.respondJson(buildJsonObject { put("written", n) })
                }

                // ------------------------------ pairing ------------------------------
                //
                // The one unauthenticated write endpoint. A web app cannot use
                // the intent handshake -- it has no package for Medha to
                // identify -- so the user vouches for it instead, by reading a
                // code off Medha's screen and typing it into the web app.
                //
                // Three things keep this from being an open door:
                //   - a code only exists for five minutes after the user taps
                //     "Pair a web app", and only one is ever live;
                //   - five wrong guesses destroy it;
                //   - a request with no usable Origin is refused outright,
                //     since there would be nothing to bind the token to.

                post(PAIR_PATH) {
                    val origin = WebOrigin.canonical(call.request.headers[HttpHeaders.Origin])
                    val req = runCatching { call.receive<PairRequest>() }.getOrNull()
                        ?: return@post call.badRequest("expected {\"code\":\"123456\"}")

                    when (val r = pairing.redeem(req.code, origin)) {
                        is PairingManager.Result.Ok -> {
                            // origin is non-null here: redeem() returns
                            // NoOrigin before reaching Ok otherwise.
                            val client = registry.createForWeb(origin!!, r.capabilities)
                            Diagnostics.i(TAG, "paired web app '${client.id}' at $origin")
                            // Rebuild nothing: allowedOrigins() reads the
                            // registry live, so the new origin works on the
                            // very next request.
                            call.respondJson(buildJsonObject {
                                put("token", client.token)
                                put("clientId", client.id)
                                put("namespace", client.namespace)
                                put("origin", origin)
                                putJsonArray("capabilities") {
                                    client.capabilities.sorted().forEach { add(it) }
                                }
                            })
                        }

                        is PairingManager.Result.NoOrigin -> call.respond(
                            HttpStatusCode.BadRequest,
                            ErrorResponse(
                                "pairing requires a browser Origin; a sandboxed frame or " +
                                    "file:// page cannot pair",
                                "no_origin"
                            )
                        )

                        is PairingManager.Result.WrongCode -> call.respond(
                            HttpStatusCode.Forbidden,
                            ErrorResponse(
                                "wrong code; ${r.attemptsLeft} attempt(s) left",
                                "wrong_code"
                            )
                        )

                        is PairingManager.Result.Burned -> call.respond(
                            HttpStatusCode.Forbidden,
                            ErrorResponse(
                                "too many wrong attempts; generate a new code in Medha",
                                "code_burned"
                            )
                        )

                        is PairingManager.Result.Expired -> call.respond(
                            HttpStatusCode.Forbidden,
                            ErrorResponse("code expired; generate a new one in Medha", "code_expired")
                        )

                        is PairingManager.Result.NoPendingCode -> call.respond(
                            HttpStatusCode.Forbidden,
                            ErrorResponse(
                                "no pairing code is active; open Medha and tap 'Pair a web app'",
                                "no_pending_code"
                            )
                        )
                    }
                }

                // --------------------------- notifications ---------------------------

                get("/notify/capabilities") {
                    call.requireCap(ClientRegistry.Cap.NOTIFY) ?: return@get
                    call.respondJson(buildJsonObject {
                        notifier.capabilities().forEach { (k, v) ->
                            when (v) {
                                is Boolean -> put(k, v)
                                is Int -> put(k, v)
                                else -> put(k, v.toString())
                            }
                        }
                        // The highest brief protocol this Medha understands,
                        // so a client branches once at startup instead of on
                        // every post. 1 is the rendered-row shape, 2 the
                        // obligations shape -- see WidgetRequest.
                        //
                        // Reported here rather than left to be discovered by
                        // trying: a v2 request against a Medha that predates
                        // it is refused for a missing `items` field, which is
                        // a confusing way to learn a version number.
                        put("briefProtocol", BRIEF_PROTOCOL)
                        putJsonArray("briefStates") {
                            BriefPolicy.STATES.forEach { s -> add(s) }
                        }
                    })
                }

                post("/notify") {
                    val client = call.requireCap(ClientRegistry.Cap.NOTIFY) ?: return@post
                    // Rate limited because this is the one endpoint where a
                    // client makes the *device* do something, and it is cheap
                    // to call. Everything else is gated by how slowly the
                    // model runs. See RateLimiter.
                    if (!notifyLimiter.allow(client.id)) {
                        val retry = notifyLimiter.retryAfterSeconds(client.id)
                        call.response.header(HttpHeaders.RetryAfter, retry.toString())
                        return@post call.respond(
                            HttpStatusCode.TooManyRequests,
                            ErrorResponse(
                                "notification rate limit reached; retry in ${retry}s",
                                "rate_limited"
                            )
                        )
                    }
                    val req = call.receive<NotifyRequest>()
                    if (req.title.isBlank()) return@post call.badRequest("title is required")
                    if (req.title.length > MAX_NOTIFY_TITLE) {
                        return@post call.badRequest("title exceeds $MAX_NOTIFY_TITLE characters")
                    }
                    if (req.text.length > MAX_NOTIFY_TEXT) {
                        return@post call.badRequest("text exceeds $MAX_NOTIFY_TEXT characters")
                    }
                    val link = BriefJson.safeLinkOrNull(req.link)
                    val hubReq = NotificationHub.Request(
                        id = req.id, title = req.title, text = req.text,
                        ongoing = req.ongoing,
                        progressCurrent = req.progressCurrent, progressMax = req.progressMax,
                        silent = req.silent, clientId = client.id,
                        link = link,
                        itemId = BriefIntake.idOrNull(req.itemId),
                        dueAt = BriefIntake.dueAtOrNull(req.dueAt)
                    )
                    val nowMs = System.currentTimeMillis()
                    val decision = if (req.ongoing) AlertPlan.Decision.NOW else AlertPlan.decide(req.at, nowMs)
                    if (decision == AlertPlan.Decision.TOO_FAR) {
                        return@post call.badRequest("'at' is more than 8 days ahead; post it nearer the time")
                    }
                    // A post for an id supersedes whatever was scheduled under it.
                    runCatching { db.alertDelete(client.id, req.id) }
                    val ok = if (decision == AlertPlan.Decision.LATER) {
                        runCatching { db.alertPut(client.id, req.id, req.at!!, BriefLife.payloadOf(hubReq)) }
                        BriefLife.reschedule(appContext)
                        false
                    } else notifier.post(hubReq)
                    call.respondJson(buildJsonObject {
                        put("posted", ok)
                        if (decision == AlertPlan.Decision.LATER) {
                            put("scheduled", true)
                            put("at", req.at!!)
                        }
                        put("id", req.id)
                        // Which tap target the notification actually got.
                        // A client cannot see this from the shade, and a
                        // silently dropped link is the kind of thing that
                        // gets blamed on the wrong layer for an afternoon.
                        put("tapOpens", if (link != null) "link" else "medha")
                        if (link != null) put("link", link)
                        if (req.link != null && link == null) {
                            put(
                                "linkDropped",
                                "link must be an http(s) URL with no whitespace; " +
                                    "custom schemes are not accepted"
                            )
                        }
                        // False means the post was refused by the platform,
                        // which on Android 13+ almost always means the user
                        // has not granted Medha POST_NOTIFICATIONS. Say so,
                        // because a bare "posted: false" sends integrators
                        // hunting through their own code.
                        if (!ok) put("reason", "notifications are disabled for Medha on this device")
                    })
                }

                // Which of THIS client's ids are on the phone, which the user
                // swiped away, and which Android dropped (reboot, force-stop,
                // update) -- so a client can re-post the dropped ones without
                // bringing back what was swiped. See NotifyLedger.
                get("/notify/active") {
                    val client = call.requireCap(ClientRegistry.Cap.NOTIFY) ?: return@get
                    val r = notifier.active(client.id, NotifyLedger.parseIds(call.request.queryParameters["ids"]))
                    call.respondJson(buildJsonObject {
                        putJsonArray("showing") { r.showing.forEach { add(it) } }
                        putJsonArray("swiped") { r.swiped.forEach { add(it) } }
                        putJsonArray("gone") { r.gone.forEach { add(it) } }
                        putJsonArray("scheduled") { r.scheduled.forEach { add(it) } }
                    })
                }

                delete("/notify/{id}") {
                    val client = call.requireCap(ClientRegistry.Cap.NOTIFY) ?: return@delete
                    val nid = call.parameters["id"].orEmpty()
                    notifier.cancel(client.id, nid)
                    if (runCatching { db.alertDelete(client.id, nid) }.getOrDefault(false)) BriefLife.reschedule(appContext)
                    call.respondJson(buildJsonObject { put("cancelled", true) })
                }

                // ------------------------- brief lifecycle (v0.28.0) -------------------------
                //
                // Heartbeat: "I am alive, and here is how often I will say so".
                // A client that beats is judged on it -- silent for three
                // intervals and the brief shows as stale instead of "all
                // clear". See notify/BriefLiveness.kt.
                post("/widget/heartbeat") {
                    val client = call.requireCap(ClientRegistry.Cap.NOTIFY) ?: return@post
                    val body = runCatching { call.receive<HeartbeatRequest>() }.getOrDefault(HeartbeatRequest())
                    val every = BriefLiveness.everyMs(body.everySeconds)
                    BriefLife.beat(appContext, client.id, every)
                    call.respondJson(buildJsonObject {
                        put("ok", true)
                        put("everySeconds", every / 1000)
                        put("staleAfterSeconds", (BriefLiveness.staleAt(BriefLiveness.Beat(client.id, 0, every))) / 1000)
                    })
                }

                // The person's verbs on THIS client's items, oldest first.
                // Apply them where the item lives, post the new brief, then
                // ack: until the ack Medha hides the item, after it the
                // client's brief is the only word. See notify/BriefVerbs.kt.
                get("/brief/actions") {
                    val client = call.requireCap(ClientRegistry.Cap.NOTIFY) ?: return@get
                    val q = call.request.queryParameters
                    val since = (q["since"]?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    val limit = (q["limit"]?.toIntOrNull() ?: 100).coerceIn(1, 200)
                    val rows = db.actionsSince(client.id, since, limit)
                    val head = db.actionsHead(client.id)
                    call.respondJson(buildJsonObject {
                        putJsonArray("items") {
                            rows.forEach { a ->
                                addJsonObject {
                                    put("seq", a.id)
                                    put("at", a.at)
                                    put("id", a.itemId)
                                    put("verb", a.verb)
                                    a.until?.let { put("until", it) }
                                    put("origin", a.origin)
                                }
                            }
                        }
                        put("cursor", rows.lastOrNull()?.id ?: since)
                        put("head", head)
                    })
                }

                post("/brief/actions/ack") {
                    val client = call.requireCap(ClientRegistry.Cap.NOTIFY) ?: return@post
                    val through = call.request.queryParameters["through"]?.toLongOrNull()
                    if (through == null || through < 0) {
                        return@post call.badRequest("'through' must be a non-negative seq")
                    }
                    val n = db.actionsAck(client.id, through)
                    if (n > 0) BriefWidgets.refresh(appContext)
                    call.respondJson(buildJsonObject { put("acked", n) })
                }

                // ------------------------------- the brief -------------------------------
                //
                // Medha's own digest surface, on the home screen, writable by
                // every paired client at once.
                //
                // This is what the Now Brief request resolves to. Samsung's
                // Now Brief has no third-party API -- the One UI 9 custom
                // cards are authored by the user in Settings and generated by
                // Samsung's AI, with no field an app can write -- so there is
                // nothing to integrate with. These endpoints are the writable
                // equivalent. See docs/NOTIFICATIONS.md.
                //
                // Each client owns a section. Writing replaces only your own.

                put("/widget/content") {
                    val client = call.requireCap(ClientRegistry.Cap.NOTIFY) ?: return@put
                    val req = call.receive<WidgetRequest>()
                    // Which protocol this is, decided by BriefIntake so the
                    // branching is executable by the harness rather than only
                    // by a device.
                    val shape = BriefIntake.shapeOf(req.items != null, req.obligations != null)
                    if (shape == BriefIntake.Shape.BOTH) {
                        return@put call.badRequest(
                            "send either 'items' (v1) or 'obligations' (v2), not both"
                        )
                    }
                    if (shape == BriefIntake.Shape.NEITHER) {
                        // Not treated as a withdrawal. See BriefIntake.Shape:
                        // a lost payload and "take my section down" must not
                        // be the same request.
                        return@put call.badRequest(
                            "'items' (v1) or 'obligations' (v2) is required; " +
                                "send an empty list to withdraw your section"
                        )
                    }
                    val v2 = shape == BriefIntake.Shape.V2
                    val count = if (v2) req.obligations!!.size else req.items!!.size
                    if (count > BriefPolicy.MAX_ITEMS_PER_SECTION) {
                        return@put call.badRequest(
                            "at most ${BriefPolicy.MAX_ITEMS_PER_SECTION} items per client"
                        )
                    }
                    // One pass over both shapes, reduced to the pairs the
                    // length rule actually looks at. BriefIntake.tooLong
                    // returns the FIELD NAME rather than a boolean, because
                    // the 400 has to say which one -- "a title exceeds 80
                    // characters" is actionable and "bad request" is not.
                    val titles = if (v2) req.obligations!!.map { it.title to it.text }
                        else req.items!!.map { it.title to it.text }
                    val over = titles.firstNotNullOfOrNull { (t, x) ->
                        BriefIntake.tooLong(t, x, MAX_BRIEF_TITLE, MAX_BRIEF_TEXT)
                    }
                    // Plain `if` at the lambda's top level, not `?.let { return@put }`:
                    // a non-local return out of a nested lambda is rejected by
                    // the compiler here, and the rest of this file uses this
                    // shape anyway.
                    if (over != null) {
                        val cap = if (over == "title") MAX_BRIEF_TITLE else MAX_BRIEF_TEXT
                        return@put call.badRequest("a $over exceeds $cap characters")
                    }
                    // Reported back so a client can see a tap target it did
                    // not get. Summed across the post rather than per item,
                    // because the response is already a summary and the
                    // actionable fact is "some of my links were refused".
                    var linksDropped = 0
                    val mapped: List<BriefPolicy.Item> = if (v2) {
                        req.obligations!!.map { o ->
                            val links = BriefIntake.chooseLink(o.links)
                            linksDropped += links.dropped
                            BriefPolicy.Item(
                                title = o.title,
                                text = o.text,
                                link = links.chosen,
                                dueAt = BriefIntake.dueAtOrNull(o.due?.at),
                                kind = BriefPolicy.kindOrNull(o.kind),
                                // `source` stays absent on both protocols. A
                                // client that could set it could label itself
                                // "Outlook" and borrow the trust of an app it
                                // is not; attribution comes from the client's
                                // own registration, which Medha controls.
                                dueInferred = BriefPolicy.inferredFrom(o.due?.provenance),
                                id = BriefIntake.idOrNull(o.id),
                                state = BriefPolicy.stateOrNull(o.state),
                                committed = o.committed,
                                since = BriefIntake.sinceOrNull(o.since, System.currentTimeMillis()),
                                waitingOn = o.waitingOn?.trim()?.take(60)?.ifBlank { null }
                            )
                        }
                    } else {
                        req.items!!.map {
                            BriefPolicy.Item(
                                title = it.title,
                                text = it.text,
                                link = BriefJson.safeLinkOrNull(it.link),
                                // A non-positive dueAt is dropped rather
                                // than stored: 0 is a real instant and
                                // would render as 56 years overdue.
                                dueAt = BriefIntake.dueAtOrNull(it.dueAt),
                                kind = BriefPolicy.kindOrNull(it.kind)
                            )
                        }
                    }
                    BriefLife.touch(appContext, client.id)
                    val stored = notifier.setBrief(
                        clientId = client.id,
                        items = mapped,
                        ttlMs = req.ttlSeconds?.let { it * 1000 } ?: BriefPolicy.DEFAULT_TTL_MS
                    )
                    call.respondJson(buildJsonObject {
                        put("ok", true)
                        // Which shape Medha read the request as. A v2 client
                        // that fat-fingers the field name gets `items` back
                        // and knows immediately, rather than wondering why
                        // its states are being ignored.
                        put("protocol", if (v2) 2 else 1)
                        if (v2) put("linksDropped", linksDropped)
                        // How many of the posted items will actually reach the
                        // home screen, as opposed to the full brief. This is
                        // the number a client most needs and had no way to
                        // get: it could post five dated obligations and see
                        // none of them promoted, with nothing to say why.
                        if (v2) {
                            put(
                                "onAgenda",
                                mapped.count { BriefTriage.laneOf(it) == BriefTriage.Lane.AGENDA }
                            )
                        }
                        // What was actually kept, not what was sent. v0.9.0
                        // echoed the request size while silently rendering
                        // three of five items, so a client had no way to see
                        // the loss.
                        put("items", stored)
                        // Two different numbers, and conflating them was a
                        // bug: `rows` used to mean "drawn at once" when the
                        // widget had no paging, then silently became
                        // "capacity" when MAX_ROWS was raised to 12 for
                        // rotation. Both are reported, named for what they
                        // are, so a client can say "3 of your 7 showing"
                        // rather than guessing.
                        put("pageRows", BriefPolicy.PAGE_ROWS)
                        put("maxRows", BriefPolicy.MAX_ROWS)
                    })
                }

                get("/widget/content") {
                    val client = call.requireCap(ClientRegistry.Cap.NOTIFY) ?: return@get
                    // Namespace discipline, same as everywhere else: a client
                    // reads back its own section. Admin sees the whole brief,
                    // which is what the bundled UI uses to show the user what
                    // is on their home screen.
                    val all = notifier.brief()
                    val visible = if (client.isAdmin) all else all.filter { it.clientId == client.id }
                    val now = System.currentTimeMillis()
                    call.respondJson(buildJsonObject {
                        put("pageRows", BriefPolicy.PAGE_ROWS)
                        put("maxRows", BriefPolicy.MAX_ROWS)
                        put("contributors", all.size)
                        // Across every section, not just the caller's: the
                        // header badge counts the whole widget.
                        put("overdue", BriefPolicy.overdueCount(all, now, tzOffset(now)))
                        putJsonArray("kinds") { BriefPolicy.KINDS.forEach { k -> add(k) } }
                        putJsonArray("sections") {
                            visible.forEach { s ->
                                addJsonObject {
                                    put("clientId", s.clientId)
                                    put("updatedAt", s.updatedAt)
                                    put("expiresAt", s.expiresAt)
                                    put("age", BriefPolicy.age(s.updatedAt, now))
                                    putJsonArray("items") {
                                        s.items.forEach { i ->
                                            addJsonObject {
                                                put("title", i.title)
                                                put("text", i.text)
                                                // Echoed back so a client can
                                                // tell a dropped link from a
                                                // kept one.
                                                if (i.link != null) put("link", i.link)
                                                if (i.dueAt != null) put("dueAt", i.dueAt)
                                                if (i.kind != null) put("kind", i.kind)
                                                if (i.id != null) put("id", i.id)
                                                if (i.state != null) put("state", i.state)
                                                // The LANE, which is the one
                                                // thing a client could not
                                                // previously find out: whether
                                                // this reaches the home screen
                                                // or only the full brief. A
                                                // client that sent
                                                // `state: "open"` on something
                                                // whose title begins
                                                // "Cancelled:" sees `open`
                                                // here and knows Medha
                                                // disagreed, instead of
                                                // wondering why its row never
                                                // appeared.
                                                put(
                                                    "lane",
                                                    BriefTriage.laneOf(i).name.lowercase()
                                                )
                                                if (i.dueInferred) put("dueInferred", true)
                                                // Echoed only when false, to
                                                // match the wire default and
                                                // keep the common reply small.
                                                if (!i.committed) put("committed", false)
                                                // What Medha DERIVED, so a
                                                // client can see the band it
                                                // will be drawn in without
                                                // reimplementing the rule —
                                                // and spot a dueAt it got
                                                // wrong by a timezone.
                                                BriefPolicy.bandOf(i.dueAt, now, tzOffset(now))
                                                    ?.let { b -> put("band", b.name.lowercase()) }
                                                BriefPolicy.relative(i.dueAt, now, tzOffset(now))
                                                    ?.let { r -> put("due", r) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    })
                }

                delete("/widget/content") {
                    val client = call.requireCap(ClientRegistry.Cap.NOTIFY) ?: return@delete
                    call.respondJson(buildJsonObject {
                        put("cleared", notifier.clearBrief(client.id))
                    })
                }

                // ----------------------------- captures -----------------------------
                //
                // The notification stream, as observations rather than as a
                // rendered brief.
                //
                // WHY THIS EXISTS. Medha can see the notification stream and
                // has no memory to reason about it; the agent has a corpus,
                // embeddings and correlation and cannot see the stream at
                // all. Until now the only thing passing between them was the
                // brief, and a brief row is a *rendered sentence* -- by the
                // time it exists the observation has been flattened into
                // display text with no identity, so the side with the brain
                // received three unrelated strings where there had been one
                // event. Worse, it put the guessing on the wrong side:
                // v0.19.1 shipped a home screen where four of five agenda
                // rows were emails with dates scraped out of prose, because
                // Medha was the one inferring.
                //
                // So Medha reports and stops interpreting. Division of
                // labour, stated once: Medha is sensors, model and surface;
                // the agent is memory and judgement.
                //
                // Cursor semantics: `since` is a row id, ids are assigned by
                // AUTOINCREMENT and never reused, so `?since=<last id you
                // saw>` cannot skip a row even across pruning. `cursor` in
                // the response is the head of the log, which is what to
                // resume from when `items` comes back empty -- the last row
                // of an empty page cannot supply one.
                get("/captures") {
                    // Its own capability, deliberately not NOTIFY: that one
                    // writes to the shade and this one reads the stream. See
                    // ClientRegistry.Cap.CAPTURES.
                    call.requireCap(ClientRegistry.Cap.CAPTURES) ?: return@get
                    // Not namespaced per client, and that is not an
                    // oversight: there is one notification stream on the
                    // phone and it belongs to the user, not to whichever
                    // client is asking. The capability is the whole boundary,
                    // which is why it is granted from Medha's own screens and
                    // confirmed out loud.
                    val q = call.request.queryParameters
                    val since = CapturePolicy.cursor(q["since"]?.toLongOrNull())
                    val limit = CapturePolicy.pageSize(q["limit"]?.toIntOrNull())
                    val rows = db.capturesSince(since, limit)
                    val head = db.capturesHead()
                    call.respondJson(buildJsonObject {
                        putJsonArray("items") {
                            rows.forEach { r ->
                                addJsonObject {
                                    put("id", r.id)
                                    put("at", r.at)
                                    put("source_pkg", r.pkg)
                                    put("source_label", r.label)
                                    if (r.category != null) put("category", r.category)
                                    put("title", r.title)
                                    put("text", r.text)
                                }
                            }
                        }
                        // Both derived by CapturePolicy rather than worked out
                        // here: a cursor off by one loses a notification with
                        // no error anywhere, and this file is not compilable
                        // by anything the test harness can run.
                        val lastId = rows.lastOrNull()?.id
                        put("cursor", CapturePolicy.nextCursor(lastId, head))
                        put("more", CapturePolicy.hasMore(rows.size, limit, lastId, head))
                        put("head", head)
                        // So a client can tell "nothing new" from "the
                        // listener is not running", which are the same empty
                        // array otherwise.
                        put("listening", MedhaNotificationListener.isEnabled(appContext))
                        put("retainDays", CapturePolicy.RETAIN_DAYS)
                        put("maxRows", CapturePolicy.MAX_ROWS)
                    })
                }

                // ------------------------------- saved ------------------------------
                //
                // Things a person pressed Save on in the brief, waiting for
                // Quicksilver to turn them into whatever they choose there.
                //
                // Same capability as /captures, for the reason that one
                // exists: this is notification text, and CAPTURES is the
                // grant that governs who reads notification text. A save is
                // a strict subset of what that client could already see, so
                // this widens nothing, and the agent already holds it -- no
                // new grant for the person to understand.
                //
                // VERBATIM. Nothing here strips, re-titles or splits. The
                // decision about what this becomes is made in Quicksilver by
                // a person, and a decision made on a rewritten copy is made
                // on evidence somebody already edited.
                //
                // Delivery is at-least-once: rows stay until POST /saved/ack.
                // The consumer keys its insert on `fp`, so a crash between
                // "made the note" and "acked" re-reads the row and lands on
                // the note it already made.
                get("/saved") {
                    call.requireCap(ClientRegistry.Cap.CAPTURES) ?: return@get
                    val q = call.request.queryParameters
                    val since = SavePolicy.cursor(q["since"]?.toLongOrNull())
                    val limit = SavePolicy.pageSize(q["limit"]?.toIntOrNull())
                    val rows = db.savesSince(since, limit)
                    val head = db.savesHead()
                    call.respondJson(buildJsonObject {
                        putJsonArray("items") {
                            rows.forEach { r ->
                                addJsonObject {
                                    put("id", r.id)
                                    put("saved_at", r.at)
                                    put("posted_at", r.postedAt)
                                    put("origin", r.origin)
                                    put("title", r.title)
                                    put("text", r.text)
                                    put("truncated", r.truncated)
                                    // Recomputed rather than stored-and-read so
                                    // the consumer gets exactly the key the
                                    // UNIQUE index was built on.
                                    put("fp", SavePolicy.fingerprint(r.origin, r.title, r.text, r.postedAt))
                                    // What Medha knew beyond the words (SavePolicy.linksIn).
                                    // Additive: an older agent ignores them.
                                    r.kind?.let { put("kind", it) }
                                    r.link?.let { put("link", it) }
                                    putJsonArray("links") { SavePolicy.linksIn(r.text).forEach { add(it) } }
                                    put("lines", SavePolicy.lineCount(r.text))
                                }
                            }
                        }
                        val lastId = rows.lastOrNull()?.id
                        put("cursor", SavePolicy.nextCursor(lastId, head))
                        put("more", SavePolicy.hasMore(rows.size, limit, lastId, head))
                        put("head", head)
                        put("retainDays", SavePolicy.RETAIN_DAYS)
                    })
                }

                // Acknowledges every save up to and including `through`.
                // A query parameter rather than a JSON body: there is one
                // number to send and nothing to gain from a parser in a file
                // the harness cannot compile.
                post("/saved/ack") {
                    call.requireCap(ClientRegistry.Cap.CAPTURES) ?: return@post
                    val through = call.request.queryParameters["through"]?.toLongOrNull()
                    if (through == null || through < 0) {
                        return@post call.badRequest("'through' must be a non-negative row id")
                    }
                    val dropped = db.savesAck(through)
                    call.respondJson(buildJsonObject {
                        put("acked", dropped)
                        put("pending", db.savesPending())
                    })
                }

                // ---------------------------- scheduler ----------------------------

                get("/scheduler") {
                    call.respondJson(buildJsonObject {
                        scheduler.status().forEach { (k, v) ->
                            when (v) {
                                is Boolean -> put(k, v)
                                is Int -> put(k, v)
                                is Float -> put(k, v)
                                is Long -> put(k, v)
                                else -> put(k, v.toString())
                            }
                        }
                    })
                }

                // -------------------------- bundled PWA --------------------------


                get("/") { serveAsset(call, "index.html") }
                get("/{path...}") {
                    val parts = call.parameters.getAll("path") ?: emptyList()
                    serveAsset(call, parts.joinToString("/").ifEmpty { "index.html" })
                }
            }
        }.also { it.start(wait = false) }

        Diagnostics.i(TAG, "Medha server on http://$LOOPBACK:$port (auth=${if (requireAuth) "on" else "OFF"})")
    }

    fun stop() {
        runCatching { server?.stop(500, 1500) }
        server = null
    }

    // ------------------------------ helpers ------------------------------

    /**
     * Batch callers set X-Medha-Priority: batch. Everything else is treated as
     * interactive, because the safe default when a client says nothing is to
     * assume a human is waiting.
     */
    /**
     * Decodes a base64 payload, tolerating the line wrapping some clients
     * apply to long strings and the URL-safe alphabet others use.
     *
     * @throws IllegalArgumentException on anything that is not base64.
     */
    private fun decodeBase64(s: String): ByteArray {
        val cleaned = s.filterNot { it.isWhitespace() }
        return runCatching { java.util.Base64.getDecoder().decode(cleaned) }
            .recoverCatching { java.util.Base64.getUrlDecoder().decode(cleaned) }
            .getOrElse { throw IllegalArgumentException("not base64", it) }
    }

    /**
     * Runs a parsed multimodal chat request and writes the OpenAI-shaped
     * response.
     *
     * ## Streaming, and why it is not token-by-token here
     *
     * `Session` does expose `generateContentStream`, but it is a callback
     * API, and bridging a native callback into a Flow correctly — covering
     * cancellation, backpressure and the error path — is a second concurrency
     * design that cannot be executed or tested anywhere outside a device.
     * The text path's Flow bridge took three attempts to get right.
     *
     * So a streaming multimodal request generates fully and is then emitted
     * as valid SSE: the wire format is exactly what an OpenAI client expects
     * and no client breaks, it simply sees the whole answer in one content
     * chunk. For the request this path mostly serves — a transcription of a
     * clip of at most 30s — the answer is a sentence or two and arrives in
     * one piece anyway. Documented in docs/MULTIMODAL.md rather than left
     * to be discovered.
     *
     * ## max_tokens is a truncation here, not a cap
     *
     * The text path uses generateCapped, which stops the model rather than
     * cutting its output, so the phone never spends the compute. That needs
     * the streaming bridge above. Until then this truncates and says
     * `finish_reason: "length"` honestly when it does.
     */
    private suspend fun respondMultimodal(
        call: ApplicationCall,
        req: ChatRequestParser.Request,
        images: List<ByteArray>,
        audio: List<ByteArray>
    ) {
        val system = ChatRequestParser.systemText(req)
        val prompt = ChatRequestParser.promptText(req)
        val id = "chatcmpl-" + java.util.UUID.randomUUID().toString().take(24)
        val created = nowSeconds()

        val r = try {
            scheduler.submit(priorityOf(call)) {
                engine.generateMultimodal(prompt, images, audio, system)
            }
        } catch (e: InferenceScheduler.Rejected) {
            return call.rejected(e)
        } catch (e: InferenceScheduler.TimedOut) {
            return call.timedOut(e)
        } catch (e: LlmEngine.MultimodalUnavailable) {
            // Reachable despite the check at the call site: the engine can
            // be reloaded between the capability test and the submission.
            return call.respond(
                HttpStatusCode.NotImplemented,
                ErrorResponse(e.message ?: "multimodal unavailable", "multimodal_unsupported")
            )
        }

        // A truncation, not a cap: the model already did the work. See
        // TokenCap's header for why the multimodal path cannot stop the
        // model mid-stream the way generateCapped does.
        val capped = TokenCap.apply(r.text, req.maxTokens) { SystemInfo.estimateTokens(it) }
        val text = capped.text
        val truncated = capped.truncated

        if (req.stream) {
            call.prepareSse()
            call.respondTextWriter(ContentType.Text.EventStream) {
                write("data: ${chunk(id, created, roleDelta = true)}\n\n")
                flush()
                if (text.isNotEmpty()) {
                    write("data: ${chunk(id, created, content = text)}\n\n")
                    flush()
                }
                write("data: ${chunk(id, created, finish = if (truncated) "length" else "stop")}\n\n")
                flush()
                write("data: [DONE]\n\n")
                flush()
            }
            return
        }

        call.respondJson(buildJsonObject {
            put("id", id)
            put("object", "chat.completion")
            put("created", created)
            put("model", modelId())
            putJsonArray("choices") {
                addJsonObject {
                    put("index", 0)
                    put("finish_reason", if (truncated) "length" else "stop")
                    putJsonObject("message") {
                        put("role", "assistant")
                        put("content", text)
                    }
                }
            }
            putJsonObject("usage") {
                // Text tokens only. Image and audio tokens are counted by
                // the native encoder and not surfaced to the Kotlin layer,
                // and inventing a number here would corrupt every cost and
                // throughput figure downstream of it.
                put("prompt_tokens", r.promptTokens)
                put("completion_tokens", r.tokens)
                put("total_tokens", r.promptTokens + r.tokens)
                put("media_tokens_counted", false)
            }
        })
    }

    private fun priorityOf(call: ApplicationCall): InferenceScheduler.Priority =
        if (call.request.headers[HEADER_PRIORITY]?.equals("batch", true) == true) {
            InferenceScheduler.Priority.BATCH
        } else {
            InferenceScheduler.Priority.INTERACTIVE
        }

    private fun modelId(): String =
        engine.loadedModelPath?.substringAfterLast('/') ?: "medha"

    private fun nowSeconds(): Long = System.currentTimeMillis() / 1000

    /**
     * The device's UTC offset at [at], in ms.
     *
     * "Today" is a local idea. At 02:00 in Hyderabad it is still the
     * previous day in UTC, so a due date compared in UTC reads one day
     * short for the five and a half hours that matter most — overnight,
     * which is exactly when a daily brief is regenerated.
     *
     * Read per call rather than cached: the offset changes under DST, and
     * a server that has been up since before the change would otherwise be
     * an hour out until it restarts.
     */
    // Delegates rather than duplicating: three surfaces now need the device
    // offset (this, the widget, the rotator) and three copies of a DST
    // lookup is three chances to drift.
    private fun tzOffset(at: Long): Long = BriefPolicy.deviceOffset(at)

    /** One OpenAI `chat.completion.chunk`. */
    private fun chunk(
        id: String,
        created: Long,
        content: String? = null,
        roleDelta: Boolean = false,
        finish: String? = null
    ): String = buildJsonObject {
        put("id", id)
        put("object", "chat.completion.chunk")
        put("created", created)
        put("model", modelId())
        putJsonArray("choices") {
            addJsonObject {
                put("index", 0)
                put("delta", buildJsonObject {
                    if (roleDelta) put("role", "assistant")
                    if (content != null) put("content", content)
                })
                if (finish != null) put("finish_reason", finish) else put("finish_reason", null as String?)
            }
        }
    }.toString()

    private fun isPublic(path: String): Boolean {
        if (path == "/health") return true
        if (path == "/") return true
        // Pairing has to be reachable without a token: obtaining one is the
        // entire point. It is not unprotected — it requires a six-digit code
        // that only exists while the user is looking at Medha's screen, and
        // burns after five wrong guesses. See PairingManager.
        if (path == PAIR_PATH) return true
        val lower = path.lowercase()
        return STATIC_SUFFIXES.any { lower.endsWith(it) }
    }

    /**
     * Origins permitted to read Medha's replies, recomputed per request.
     *
     * Not cached: a pairing has to take effect immediately, and more
     * importantly a revocation has to. A cached set would leave a revoked web
     * app able to read replies until the next service restart.
     */
    /**
     * What the installed AAR can do. Owned by [LlmEngine] so the engine and
     * the server cannot disagree, and so the reflection runs once per
     * process rather than once per component.
     */
    private fun multimodal() = engine.aarCapabilities

    /**
     * What this *running engine* can do, which is what clients are told.
     *
     * The distinction is the whole reason the capability block was wrong
     * before: the AAR supporting audio and the loaded model having an audio
     * encoder are separate facts, and only their conjunction is a capability
     * a client can rely on. A model with no audio tower fails at
     * Engine.initialize() with audioBackend set, LlmEngine's ladder drops to
     * text-only, and this reports false — correctly — on a build whose AAR
     * reports true.
     */
    private fun visionLive() = engine.isLoaded && engine.visionActive

    private fun audioLive() = engine.isLoaded && engine.audioActive

    private fun allowedOrigins(): Set<String> =
        CorsPolicy.loopbackOrigins(port) + registry.pairedWebOrigins()

    /**
     * Resolves the bearer token to a client. Returns null when absent or
     * unknown. The namespace comes from THIS lookup and never from the request
     * body, so a client cannot ask for another client's prefix.
     */
    private fun resolveClient(call: ApplicationCall): ClientRegistry.Client? {
        val header = call.request.headers[HttpHeaders.Authorization]
            ?: call.request.headers[HEADER_TOKEN]
            ?: return null
        val presented = header.removePrefix("Bearer ").removePrefix("bearer ").trim()
        if (presented.isEmpty()) return null
        // Constant-time compare against each known token: a plain map lookup
        // would leak validity through timing on the hash comparison.
        //
        // unordered(), not all(): this runs on every authenticated request
        // and all() sorts by createdAt, which nothing here needs.
        return registry.unordered().firstOrNull { constantTimeEquals(presented, it.token) }
    }

    private fun ApplicationCall.client(): ClientRegistry.Client? =
        attributes.getOrNull(CLIENT_KEY)

    private suspend fun ApplicationCall.requireCap(cap: String): ClientRegistry.Client? {
        val c = client()
        if (c == null) {
            respond(HttpStatusCode.Unauthorized, ErrorResponse("no client", "unauthorized"))
            return null
        }
        if (!c.can(cap)) {
            respond(
                HttpStatusCode.Forbidden,
                ErrorResponse("client '${c.id}' lacks capability '$cap'", "forbidden")
            )
            return null
        }
        return c
    }

    /** 501 with what to do about it: this is the state every phone starts in. */
    private suspend fun ApplicationCall.noEmbeddings() = respond(
        HttpStatusCode.NotImplemented,
        ErrorResponse(
            embedder.trouble?.let { "the embedding model can't be used: $it" }
                ?: "no embedding model on this phone: open Medha, Settings, Meaning search",
            "not_implemented"
        )
    )

    private suspend fun ApplicationCall.rejected(e: InferenceScheduler.Rejected) {
        response.header(HttpHeaders.RetryAfter, e.retryAfterSeconds.toString())
        respond(HttpStatusCode.TooManyRequests, ErrorResponse(e.reason, "rejected"))
    }

    /**
     * 504, not 429: this request was admitted and genuinely waited too long,
     * as opposed to being turned away at the door. See
     * [InferenceScheduler.TimedOut] for what this guarantees and what it does
     * not.
     */
    private suspend fun ApplicationCall.timedOut(e: InferenceScheduler.TimedOut) {
        respond(HttpStatusCode.GatewayTimeout, ErrorResponse(e.message ?: "timed out", "timeout"))
    }

    /** Avoids leaking token length/prefix through response-time differences. */
    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }

    private suspend fun serveAsset(call: ApplicationCall, name: String) {
        // Reject traversal outright instead of trying to strip it. The old
        // `replace("..","")` is a filter, and filters get bypassed; a whitelist
        // on path segments does not.
        val clean = name.trim('/')
        val safe = clean.split('/').all { seg ->
            seg.isNotEmpty() && seg != "." && seg != ".." && !seg.contains('\\')
        }
        if (!safe || clean.isEmpty()) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not found", "not_found"))
            return
        }
        try {
            val bytes = appContext.assets.open("$ASSET_ROOT/$clean").readBytes()
            if (clean.endsWith(".html")) {
                // Same-origin convenience: the bundled UI gets the token baked in
                // so it works with zero setup. Third-party PWAs supply their own.
                val html = String(bytes, Charsets.UTF_8)
                    .replace(TOKEN_PLACEHOLDER, if (requireAuth) (registry.admin()?.token ?: "") else "")
                    .replace(PORT_PLACEHOLDER, port.toString())
                call.respondText(html, ContentType.Text.Html)
            } else {
                call.respondBytes(bytes, contentTypeFor(clean))
            }
        } catch (e: Exception) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not found: $clean", "not_found"))
        }
    }

    private fun contentTypeFor(name: String): ContentType = when {
        name.endsWith(".html") -> ContentType.Text.Html
        name.endsWith(".js") -> ContentType.Application.JavaScript
        name.endsWith(".css") -> ContentType.Text.CSS
        name.endsWith(".json") || name.endsWith(".webmanifest") -> ContentType.Application.Json
        name.endsWith(".svg") -> ContentType.Image.SVG
        name.endsWith(".png") -> ContentType.Image.PNG
        name.endsWith(".ico") -> ContentType.Image.XIcon
        else -> ContentType.Application.OctetStream
    }

    private fun jsonStr(s: String): String =
        kotlinx.serialization.json.JsonPrimitive(s).toString()

    private suspend fun ApplicationCall.respondJson(obj: kotlinx.serialization.json.JsonObject) =
        respondText(obj.toString(), ContentType.Application.Json)

    private suspend fun ApplicationCall.notReady() = respond(
        HttpStatusCode.ServiceUnavailable,
        ErrorResponse("no model loaded", "model_not_loaded")
    )

    private suspend fun ApplicationCall.badRequest(msg: String) =
        respond(HttpStatusCode.BadRequest, ErrorResponse(msg, "bad_request"))

    private fun ApplicationCall.intParam(name: String, default: Int): Int =
        request.queryParameters[name]?.toIntOrNull() ?: default

    /** SSE needs these or a proxy/webview will buffer the whole stream. */
    private fun ApplicationCall.prepareSse() {
        response.header(HttpHeaders.CacheControl, "no-cache")
        response.header(HttpHeaders.Connection, "keep-alive")
        response.header("X-Accel-Buffering", "no")
    }

    companion object {
        private const val TAG = "LocalServer"
        private const val LOOPBACK = "127.0.0.1"
        private const val ASSET_ROOT = "webapp"
        private const val HEADER_TOKEN = "X-Medha-Token"
        private const val HEADER_PRIORITY = "X-Medha-Priority"
        private val CLIENT_KEY = io.ktor.util.AttributeKey<ClientRegistry.Client>("medhaClient")
        private const val MAX_BODY_BYTES = 16L * 1024 * 1024
        private const val MAX_EMBED_BATCH = 64
        private const val MAX_VALUE_BYTES = 512 * 1024
        private const val MAX_BULK = 1000

        const val PAIR_PATH = "/pair"

        /** Android truncates well before these; they exist to bound memory. */
        private const val MAX_NOTIFY_TITLE = 200
        private const val MAX_NOTIFY_TEXT = 2000

        private const val NOTIFY_BURST = 10
        private const val NOTIFY_PER_MINUTE = 30

        /** Brief rows are one or two lines on a home screen, not prose. */
        /**
         * Advertised in /health as max_context. An estimate, because the
         * LiteRT-LM surface exposes no context length and the real figure
         * depends on the model file. Stated so a client can size prompts
         * and so the 413 below has a threshold; not a value to trust to the
         * token.
         */
        const val MAX_CONTEXT_TOKENS = 4096

        private const val MAX_BRIEF_TITLE = 80
        private const val MAX_BRIEF_TEXT = 200

        /**
         * The highest brief protocol this build understands.
         *
         * 1: `items`, rendered rows — title, text, link, dueAt, kind.
         * 2: `obligations` — identity, provenance, state, links[]; v0.20.0.
         *
         * Reported by `GET /notify/capabilities`. Both shapes stay accepted:
         * v1 is what hg_agent posted for eleven releases and the brief is
         * live on a home screen, so a flag day is not available.
         */
        const val BRIEF_PROTOCOL = 2

        const val TOKEN_PLACEHOLDER = "__MEDHA_TOKEN__"
        const val PORT_PLACEHOLDER = "__MEDHA_PORT__"

        private val STATIC_SUFFIXES = listOf(
            ".html", ".js", ".css", ".png", ".svg", ".ico", ".webmanifest", ".woff2"
        )
    }
}

/**
 * Single place for the version string surfaced over HTTP and in the About
 * dialog.
 *
 * Sourced from [BuildConfig.VERSION_NAME], which Gradle generates from
 * `versionName` in app/build.gradle.kts — not hand-duplicated here. This used
 * to be a separately hand-maintained string literal, and it drifted: bumping
 * the Gradle version silently left this constant behind, so both `/system`'s
 * `"version"` field and the About screen kept reporting the old release after
 * a real version bump. A client polling `/system` to decide whether it needs
 * a newer server was being lied to, not just the UI.
 */
object BuildInfo {
    val VERSION: String = BuildConfig.VERSION_NAME
}

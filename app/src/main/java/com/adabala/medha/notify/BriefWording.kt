package com.adabala.medha.notify

import android.content.Context
import com.adabala.medha.LlmEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Medha's own model saying the brief's headline in warmer words, when it is
 * otherwise idle. The rule-built story stays the truth: a reworded version is
 * kept only if WordingGuard finds every fact intact, and it is used only
 * while the rules still say the same thing (keyed by their exact text).
 *
 * Cost is bounded on purpose: one generation at a time, only when the model
 * is loaded and nothing else is waiting for it, at most one every
 * [MIN_GAP_MS], capped at [WordingGuard.MAX_TOKENS] tokens. Headlines that
 * count minutes are never sent (BriefStory.Story.rewordable).
 */
object BriefWording {
    /** Set by InferenceService while its engine exists. */
    @Volatile var engine: LlmEngine? = null

    private const val PREFS = "medha_brief_wording"
    private const val MIN_GAP_MS = 10 * 60_000L
    /** Let a burst of brief posts settle before spending compute. */
    private const val SETTLE_MS = 20_000L
    private val running = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun key(s: BriefStory.Story) = s.kind.name + "\u0000" + s.headline + "\u0000" + s.sub

    /**
     * What to draw: the model's wording if it was made for exactly this
     * story, else the rules' -- and, if there is none yet, ask for one.
     */
    fun shown(context: Context, story: BriefStory.Story): Pair<String, String> {
        if (!story.rewordable) return story.headline to story.sub
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getString("key", null) == key(story)) {
            val h = p.getString("head", null)
            val s = p.getString("sub", null)
            if (!h.isNullOrBlank() && !s.isNullOrBlank()) return h to s
        }
        request(context.applicationContext, story)
        return story.headline to story.sub
    }

    private fun request(context: Context, story: BriefStory.Story) {
        val e = engine ?: return
        if (!e.isLoaded || e.queueDepth > 0) return
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - p.getLong("at", 0L) < MIN_GAP_MS) return
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            try {
                delay(SETTLE_MS)
                if (!e.isLoaded || e.queueDepth > 0) return@launch
                p.edit().putLong("at", System.currentTimeMillis()).apply()
                val r = e.generateCapped(WordingGuard.prompt(story.headline, story.sub), null, WordingGuard.MAX_TOKENS)
                val (h, s) = WordingGuard.parse(r.text) ?: return@launch
                if (!WordingGuard.keeps(story.headline, story.sub, h, s, story.kind == BriefStory.Kind.OVERDUE,
                        clear = story.kind == BriefStory.Kind.CLEAR || story.kind == BriefStory.Kind.TOMORROW)) return@launch
                p.edit().putString("key", key(story)).putString("head", h).putString("sub", s).apply()
                BriefWidgets.refresh(context)
            } catch (_: Throwable) {
                // The rules' wording is already showing; nothing to undo.
            } finally {
                running.set(false)
            }
        }
    }
}

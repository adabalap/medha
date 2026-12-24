package com.adabala.medha.notify

/**
 * Whether Medha's model may say the brief's headline in its own words.
 *
 * The rule-built story (BriefStory) is always the truth. The model is asked
 * to say the same thing more warmly, and its version is shown ONLY if it
 * kept every fact: every number, time and amount, every name, and added
 * none. A warmer sentence with the wrong time is worse than a plain one, so
 * any doubt falls back to the rules.
 *
 * Pure Kotlin; tools/tests/WordingGuardTest.kt.
 */
object WordingGuard {
    const val MAX_HEADLINE = 34
    const val MAX_TOKENS = 80

    fun prompt(headline: String, sub: String): String =
        "You write the headline of a to-do widget on a phone. Rewrite the two lines below in a warm, " +
            "natural, concise voice, like a thoughtful assistant. Rules: keep every time, date, number, " +
            "amount and name exactly as written; add nothing that is not there; the headline is at most " +
            "5 words; the sentence at most 20 words; English. Reply with exactly two lines: the headline, " +
            "then the sentence. No labels, no quotes.\n\n" +
            "Headline: $headline\nSentence: $sub"

    /** The model's two lines, cleaned of labels, quotes and markdown; null if it did not give two. */
    fun parse(reply: String): Pair<String, String>? {
        val lines = reply.lines()
            .map { it.replace("**", "").replace("__", "").trim() }
            .map { it.replace(Regex("^(headline|sentence|line ?[12])\\s*[:：-]\\s*", RegexOption.IGNORE_CASE), "") }
            .map { it.trim().trim('"', '“', '”', '\'', '`').trim() }
            .filter { it.isNotEmpty() }
        if (lines.size < 2) return null
        return lines[0] to lines[1]
    }

    private val NUMBER = Regex("\\d[\\d,.:]*")
    private val WORD = Regex("[\\p{L}\\p{M}][\\p{L}\\p{M}'’]*")

    /** Numbers, times and amounts, normalised ("4:00" and "4" are the same hour only if written so). */
    private fun numbers(s: String): Set<String> = NUMBER.findAll(s).map { it.value.trimEnd('.', ',', ':') }.toSet()

    /**
     * Names: capitalised words that do not start a sentence ("Ravi", "Dr
     * Rao", "Vi", "SIM"), and any word not in the Latin script (a Telugu
     * title stays as written).
     */
    private fun names(s: String): Set<String> {
        val out = HashSet<String>()
        for (sentence in s.split(Regex("(?<=[.!?:])\\s+"))) {
            WORD.findAll(sentence).drop(1).forEach { m ->
                val w = m.value
                if (w.first().isUpperCase() && w !in setOf("AM", "PM", "Then", "Next", "Plus", "Tomorrow", "Nothing")) out += w.lowercase()
            }
            WORD.findAll(sentence).forEach { m -> if (m.value.any { it.code > 0x24F }) out += m.value.lowercase() }
        }
        return out
    }

    /** True when the model's version may be shown in place of the rules'. */
    fun keeps(headline: String, sub: String, newHead: String, newSub: String, overdue: Boolean, clear: Boolean = false): Boolean {
        if (newHead.isBlank() || newSub.isBlank()) return false
        if (newHead.length > MAX_HEADLINE || newSub.length > maxOf(140, sub.length + 40)) return false
        if ('\n' in newHead || '\n' in newSub) return false
        val was = "$headline $sub"
        val now = "$newHead $newSub"
        // Every number kept, and none invented.
        if (numbers(was) != numbers(now)) return false
        // AM/PM must survive with its number: "4 PM" must not become "4 AM".
        val ampm = Regex("\\b(\\d[\\d:]*)\\s*(AM|PM)\\b", RegexOption.IGNORE_CASE)
        val wasTimes = ampm.findAll(was).map { it.groupValues[1] + it.groupValues[2].uppercase() }.toSet()
        val nowTimes = ampm.findAll(now).map { it.groupValues[1] + it.groupValues[2].uppercase() }.toSet()
        if (wasTimes != nowTimes) return false
        // Every name kept, in any case.
        val low = now.lowercase()
        if (!names(was).all { it in low }) return false
        // A count stays a phrase of its own. "Review your records and avail 6
        // things whenever you have a minute" kept the 6 and every name, and
        // fused a task's title into the count (v0.31.3). The word before
        // "N thing(s)" must be a boundary or a joining word, never a title's
        // last word.
        val countRe = Regex("(\\S+)?\\s*\\b(\\d+)\\s+things?\\b", RegexOption.IGNORE_CASE)
        val joiners = setOf("plus", "and", "with", "also", "have", "has", "are", "just", "only", "still", "got",
            "you've", "there", "there's", "be", "is", "of", "for", "all", "your", "about")
        for (m in countRe.findAll("$newHead. $newSub")) {
            val before = m.groupValues[1].trimEnd(',', ';', ':', '.', '!', '?', '—', '-').lowercase()
            val bounded = m.groupValues[1].isEmpty() || m.groupValues[1].last() in ",;:.!?—-" || before in joiners
            if (!bounded) return false
        }
        // A clear day stays clear: the headline must not turn "Clear evening"
        // into "Evening Tasks". Kinds that say nothing is due keep a word that
        // says so, and gain none that says otherwise.
        if (clear) {
            val h = newHead.lowercase()
            if (listOf("clear", "free", "nothing", "done", "quiet", "calm", "easy", "light", "open").none { it in h }) return false
            if (listOf("task", "due", "overdue", "late", "busy").any { Regex("\\b$it").containsMatchIn(h) }) return false
        }
        // Overdue must still read as late.
        if (overdue && listOf("overdue", "late", "due", "missed", "past").none { it in low }) return false
        return true
    }
}

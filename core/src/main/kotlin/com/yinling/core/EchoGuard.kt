package com.yinling.core

/**
 * Recognises the assistant's own voice coming back through the microphone.
 *
 * The voice session keeps the microphone open while the assistant speaks, on purpose: that is what
 * lets the person interrupt with a word. On phones whose echo cancellation is poor, the recogniser
 * returns the assistant's own line as if the person had said it. Handing that to the loop is not
 * harmless: a task is already running, so "the person talked over it" is read as "do this instead",
 * the real task is stopped and a nonsense task built from the assistant's own words is started.
 *
 * The guard is deliberately conservative:
 *  - very short lines are never dropped (they are far more likely to be a real command);
 *  - a transcript only counts as echo when it is contained in what was just spoken, or when most of
 *    its character trigrams also occur there (recognisers return fragments and concatenations).
 */
object EchoGuard {

    /** Below this a line is too short to be a reused sentence: "停", "对", "打开" stay commands. */
    private const val MIN_CHARS = 6

    /** A spoken line shorter than this is too generic to match on its own. */
    private const val MIN_SPOKEN_CHARS = 4

    /** Share of the transcript's trigrams that must appear in the recent speech to call it echo. */
    private const val TRIGRAM_COVERAGE = 0.6

    fun looksLikeEcho(heard: String, recentlySpoken: Collection<String>): Boolean {
        val heardNormalized = normalize(heard)
        if (heardNormalized.length < MIN_CHARS) return false
        val spoken = recentlySpoken.map(::normalize).filter { it.length >= MIN_SPOKEN_CHARS }
        if (spoken.isEmpty()) return false

        // The recogniser often returns the sentence whole, sometimes with a short prefix ("嗯……").
        if (spoken.any { line ->
                line.length >= MIN_CHARS &&
                    (heardNormalized.contains(line) || line.contains(heardNormalized))
            }
        ) {
            return true
        }

        // Concatenated echo (the assistant said several short lines, the recogniser merged them).
        val heardTrigrams = trigrams(heardNormalized)
        if (heardTrigrams.isEmpty()) return false
        val spokenTrigrams = spoken.flatMap { trigrams(it) }.toSet()
        val covered = heardTrigrams.count { it in spokenTrigrams }
        return covered.toDouble() / heardTrigrams.size >= TRIGRAM_COVERAGE
    }

    private fun normalize(text: String): String = text.filter { it.isLetterOrDigit() }.lowercase()

    private fun trigrams(text: String): Set<String> =
        if (text.length < 3) emptySet() else text.windowed(3).toSet()
}

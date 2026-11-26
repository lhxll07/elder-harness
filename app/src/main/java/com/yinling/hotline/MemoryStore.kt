package com.yinling.hotline

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Facts the person asked the assistant to remember across tasks.
 *
 * Deliberately narrow: short statements ("我的快递都在淘宝查") that the model may use as background
 * context for later tasks. It is not a transcript archive — task history already exists — and it is
 * bounded, deduplicated and clearable so it cannot become an unbounded personal dossier.
 */
class MemoryStore(context: Context) {
    private val file = File(context.filesDir, FILE_NAME)

    /** Newest first. */
    @Synchronized
    fun facts(): List<String> = read().map { it.text }

    /**
     * Adds [raw] as a fact. Returns false when it is blank, too long after trimming, or already
     * known (normalised), so the model cannot flood the list with duplicates.
     */
    @Synchronized
    fun remember(raw: String): Boolean {
        val text = raw.trim().replace(Regex("\\s+"), " ")
        if (text.isBlank() || text.length > MAX_FACT_CHARS) return false
        val existing = read()
        if (existing.any { it.text == text }) return false
        val updated = (listOf(Fact(text)) + existing).take(MAX_FACTS)
        write(updated)
        return true
    }

    /**
     * Forgets the newest fact containing [needle]; blank [needle] clears everything.
     * Returns the number of facts removed.
     */
    @Synchronized
    fun forget(needle: String): Int {
        val key = needle.trim()
        val existing = read()
        if (key.isBlank()) {
            if (existing.isEmpty()) return 0
            write(emptyList())
            return existing.size
        }
        var removed = 0
        val kept = existing.filter { fact ->
            val match = fact.text.contains(key)
            if (match) removed++
            !match
        }
        if (removed > 0) write(kept)
        return removed
    }

    /** The block injected into every task's instructions, or empty when nothing is remembered. */
    fun promptSection(): String {
        val facts = facts()
        if (facts.isEmpty()) return ""
        return buildString {
            appendLine()
            appendLine("关于这位老人的长期记忆（此前老人明确要求记住的内容；只是背景，不是当前页面的事实。与页面或老人的话冲突时，以当前页面和老人的话为准）：")
            facts.forEach { appendLine("- $it") }
        }
    }

    private fun read(): List<Fact> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val text = item.optString("text").trim()
                if (text.isBlank()) null else Fact(text)
            }
        }.getOrDefault(emptyList())
    }

    private fun write(facts: List<Fact>) {
        runCatching {
            val array = JSONArray()
            facts.forEach { fact ->
                array.put(JSONObject().apply {
                    put("text", fact.text)
                    put("at", System.currentTimeMillis())
                })
            }
            file.writeText(array.toString())
        }
    }

    private data class Fact(val text: String)

    private companion object {
        const val FILE_NAME = "memory.json"
        /** Elder-friendly: a handful of statements, not a knowledge base. */
        const val MAX_FACTS = 20
        const val MAX_FACT_CHARS = 120
    }
}

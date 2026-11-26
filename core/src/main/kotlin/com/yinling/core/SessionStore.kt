package com.yinling.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A task the person asked for, saved so it survives being interrupted or the app being closed.
 *
 * Restoring a session restores the exact message list the provider already saw. That keeps the
 * request prefix identical, which is what makes the provider's prefix cache keep hitting instead
 * of re-billing the whole conversation. It also restores each tool call's outcome, so the completion
 * audit can still tell what the run actually did after a restart.
 */
data class SavedSession(
    val id: String,
    val goal: String,
    val updatedAt: Long,
    val status: String,
    val steps: Int,
    val messages: List<AgentMessage>,
    /** When the task first began. Restoring it keeps the completion audit's time window honest. */
    val startedAt: Long = 0,
    /**
     * What the run had observed when it was saved.
     *
     * Persisted because the evidence ledger — not the transcript — is what proves a completion:
     * transcript folding drops old page renders, so replaying the conversation cannot rebuild the
     * facts. Without this, a resumed task re-audits as "nothing was ever seen".
     */
    val observations: List<Observation> = emptyList(),
) {
    val unfinished: Boolean get() = status != STATUS_DONE && status != "closed"

    /** The local check could not confirm the result; the person decides what to do with it. */
    val awaitingReview: Boolean get() = status == STATUS_REVIEW || status == "unverified"
}

private const val STATUS_DONE = "done"
private const val STATUS_REVIEW = "review"

class SessionStore(
    private val filesDirectory: File,
    private val onFailure: () -> Unit = {},
    private val write: (File, String) -> Unit = AtomicTextFile::write,
) {
    private val dir get() = File(filesDirectory, "sessions").apply { mkdirs() }

    @Synchronized
    fun list(): List<SavedSession> = dir.listFiles { file -> file.name.endsWith(".json") }
        .orEmpty()
        .mapNotNull { runCatching { read(it) }.getOrNull() }
        .sortedByDescending { it.updatedAt }

    @Synchronized
    fun load(id: String): SavedSession? = if (validId(id)) runCatching { read(File(dir, "$id.json")) }.getOrNull() else null

    @Synchronized
    fun save(session: SavedSession): Boolean = runCatching {
        require(validId(session.id)) { "会话标识无效" }
        val file = File(dir, "${session.id}.json")
        write(file, JSONObject().apply {
                put("id", session.id)
                put("goal", session.goal)
                put("updated_at", session.updatedAt)
                put("status", session.status)
                put("steps", session.steps)
                put("started_at", session.startedAt)
                put("messages", JSONArray(session.messages.map(::encodeMessage)))
                put("observations", JSONArray(session.observations.map(::encodeObservation)))
            }.toString())
        prune()
        true
    }.onFailure { onFailure() }.getOrDefault(false)

    @Synchronized
    fun delete(id: String) {
        if (validId(id)) runCatching { File(dir, "$id.json").delete() }
    }

    @Synchronized
    fun markDone(id: String) {
        load(id)?.let { save(it.copy(status = STATUS_DONE, updatedAt = System.currentTimeMillis())) }
    }

    @Synchronized
    fun markClosed(id: String) {
        load(id)?.let { save(it.copy(status = "closed", updatedAt = System.currentTimeMillis())) }
    }

    /** Keeps the newest sessions only; old ones are noise for a person who wants "last time". */
    private fun prune() {
        list().drop(MAX_SESSIONS).forEach { delete(it.id) }
    }

    private fun encodeObservation(observation: Observation): JSONObject = JSONObject().apply {
        put("app", observation.app ?: JSONObject.NULL)
        put("revision", observation.revision)
        put("step", observation.step)
        put("sensitive", observation.sensitive)
        put("tool", observation.tool ?: JSONObject.NULL)
        put("source", observation.source?.name ?: JSONObject.NULL)
        put("texts", JSONArray(observation.texts))
    }

    private fun decodeObservation(json: JSONObject): Observation = Observation(
        app = if (json.isNull("app")) null else json.optString("app"),
        revision = json.optString("revision"),
        step = json.optInt("step"),
        sensitive = json.optBoolean("sensitive"),
        tool = if (json.isNull("tool")) null else json.optString("tool"),
        source = if (json.isNull("source")) null else runCatching {
            EvidenceSource.valueOf(json.optString("source"))
        }.getOrNull(),
        texts = json.optJSONArray("texts")?.let { array ->
            (0 until array.length()).map { array.optString(it) }
        }.orEmpty(),
    )

    private fun encodeMessage(message: AgentMessage): JSONObject = JSONObject().apply {
        put("role", message.role.name)
        put("content", message.content)
        message.toolCallId?.let { put("tool_call_id", it) }
        if (message.toolCalls.isNotEmpty()) {
            put("tool_calls", JSONArray(message.toolCalls.map { call ->
                JSONObject().apply {
                    put("id", call.id)
                    put("tool", call.tool)
                    put("arguments", JSONObject(call.arguments))
                }
            }))
        }
        message.outcome?.let { outcome ->
            put("outcome", JSONObject().apply {
                put("success", outcome.success)
                outcome.screenChanged?.let { put("screen_changed", it) }
            })
        }
        // Images are intentionally dropped: base64 screenshots would bloat the file, and the next
        // planning step observes the page again anyway.
    }

    private fun read(file: File): SavedSession {
        val json = JSONObject(file.readText())
        val messages = json.getJSONArray("messages").let { array ->
            (0 until array.length()).map { index -> decodeMessage(array.getJSONObject(index)) }
        }
        return SavedSession(
            id = json.getString("id"),
            goal = json.getString("goal"),
            updatedAt = json.optLong("updated_at"),
            status = json.optString("status", "paused"),
            steps = json.optInt("steps"),
            messages = messages,
            startedAt = json.optLong("started_at"),
            observations = json.optJSONArray("observations")?.let { array ->
                (0 until array.length()).mapNotNull { index ->
                    runCatching { decodeObservation(array.getJSONObject(index)) }.getOrNull()
                }
            }.orEmpty(),
        )
    }

    private fun decodeMessage(json: JSONObject): AgentMessage {
        val calls = json.optJSONArray("tool_calls")?.let { array ->
            (0 until array.length()).map { index ->
                val call = array.getJSONObject(index)
                val arguments = call.optJSONObject("arguments")?.let { args ->
                    args.keys().asSequence().associateWith { key -> args.optString(key) }
                }.orEmpty()
                ToolInvocation(
                    id = call.optString("id"),
                    tool = call.optString("tool"),
                    arguments = arguments,
                )
            }
        }.orEmpty()
        return AgentMessage(
            role = runCatching { AgentMessage.Role.valueOf(json.getString("role")) }
                .getOrDefault(AgentMessage.Role.USER),
            content = json.optString("content"),
            toolCalls = calls,
            toolCallId = json.optString("tool_call_id").ifBlank { null },
            outcome = json.optJSONObject("outcome")?.let { outcome ->
                ToolOutcome(
                    success = outcome.optBoolean("success"),
                    screenChanged = if (outcome.has("screen_changed")) outcome.optBoolean("screen_changed") else null,
                )
            },
        )
    }

    private companion object {
        const val MAX_SESSIONS = 5
        fun validId(id: String): Boolean = Regex("[A-Za-z0-9_-]{1,96}").matches(id)
    }
}

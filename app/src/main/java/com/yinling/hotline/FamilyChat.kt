package com.yinling.hotline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** One line in 家人模式; [fromUser] false means the assistant. */
data class FamilyTurn(
    val fromUser: Boolean,
    val text: String,
    /** Chinese labels of the plug-ins this answer used, for the "查了…" line. */
    val tools: List<String> = emptyList(),
)

/** What one assistant answer produced: the text plus the plug-ins it called. */
data class FamilyAnswer(val text: String, val calls: List<FamilyToolCall>)

/** One executed plug-in call, kept for the transcript. */
data class FamilyToolCall(val name: String, val title: String)

/**
 * The family chat: an OpenAI-compatible completion with the plug-in tools from
 * [FamilyToolRegistry].
 *
 * Deliberately separate from the task loop. The family is asking about the phone, not handing it a
 * job; the tools are read-only queries, and every tool call is executed locally and its result sent
 * back to the model so the answer is grounded in facts.
 */
class FamilyChat(private val session: SessionController) {

    suspend fun answer(
        system: String,
        turns: List<FamilyTurn>,
        registry: FamilyToolRegistry,
    ): FamilyAnswer = withContext(Dispatchers.IO) {
        val messages = JSONArray().apply {
            put(JSONObject().apply { put("role", "system"); put("content", system) })
            turns.forEach { turn ->
                put(
                    JSONObject().apply {
                        put("role", if (turn.fromUser) "user" else "assistant")
                        put("content", turn.text)
                    },
                )
            }
        }
        val calls = mutableListOf<FamilyToolCall>()
        repeat(MAX_TOOL_ROUNDS) {
            val message = post(messages, registry)
            val toolCalls = message.optJSONArray("tool_calls")
            if (toolCalls == null || toolCalls.length() == 0) {
                val text = message.optString("content").trim()
                return@withContext FamilyAnswer(
                    text.ifBlank { "模型这次没有给出内容，请再问一次。" },
                    calls,
                )
            }
            messages.put(
                JSONObject().apply {
                    put("role", "assistant")
                    put("content", message.optString("content").ifBlank { JSONObject.NULL })
                    put("tool_calls", toolCalls)
                },
            )
            for (index in 0 until toolCalls.length()) {
                val call = toolCalls.optJSONObject(index) ?: continue
                val id = call.optString("id")
                val function = call.optJSONObject("function")
                val name = function?.optString("name").orEmpty()
                val arguments = function?.optString("arguments").orEmpty()
                val tool = registry.byName(name)
                val result = if (tool == null) {
                    "未知工具：$name"
                } else {
                    runCatching { tool.execute(JSONObject(arguments.ifBlank { "{}" })) }
                        .getOrElse { "工具执行失败：${it.message}" }
                }
                if (tool != null) calls += FamilyToolCall(tool.name, tool.title)
                messages.put(
                    JSONObject().apply {
                        put("role", "tool")
                        put("tool_call_id", id)
                        put("content", result)
                    },
                )
            }
        }
        FamilyAnswer("这次查得有点多，我先说到这儿；您可以再问得具体一点。", calls)
    }

    private fun post(messages: JSONArray, registry: FamilyToolRegistry): JSONObject {
        val endpoint = session.endpoint.trimEnd('/')
        val key = session.apiKey
        require(endpoint.isNotBlank()) { "还没配置模型地址，请先在设置里填好。" }
        require(key.isNotBlank()) { "还没配置模型访问密钥，请先在设置里填好。" }
        val payload = JSONObject().apply {
            put("model", session.model)
            put("messages", messages)
            put("tools", registry.specs())
            put("tool_choice", "auto")
            put("max_tokens", 1200)
            // Same provider parameters as the task loop.
            putThinkingParams(session.thinkingLevel)
        }
        val connection = (URL("$endpoint/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer $key")
        }
        try {
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { reader -> reader.readText() }.orEmpty()
            if (code !in 200..299) error("模型返回 $code：${body.take(160)}")
            return JSONObject(body)
                .optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")
                ?: error("模型没有返回消息。")
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        /** A question should need at most a couple of lookups; more means the model is looping. */
        const val MAX_TOOL_ROUNDS = 4
    }
}

package com.yinling.hotline

import android.content.Context
import android.provider.Settings
import com.yinling.core.AgentMessage
import com.yinling.core.SkillStore
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One family-mode capability.
 *
 * "一切皆插件": a new capability is one object in [FamilyToolRegistry.plugins]. It brings its own
 * OpenAI tool schema and its own execution; the chat loop only knows how to discover and run them.
 */
interface FamilyTool {
    /** Wire name the model calls. */
    val name: String

    /** Chinese label shown to the family when this tool was used. */
    val title: String

    /** What it does, for the model. */
    val description: String

    /**
     * Whether the plugin only reads. Write plugins will need a confirmation step before they run;
     * family mode is read-only today, so every plugin declares it explicitly.
     */
    val readOnly: Boolean get() = true

    /** JSON-schema object for the arguments. Read-only tools usually take none. */
    fun parameters(): JSONObject = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject())
    }

    /** Read-only by contract. Write tools will be added later behind a confirmation step. */
    fun execute(args: JSONObject): String
}

/** The plug-in point: built-ins live here, and the chat discovers tools from this list only. */
class FamilyToolRegistry(
    context: Context,
    session: SessionController,
    memories: MemoryStore,
    skills: SkillStore,
) {
    /**
     * 一切皆插件: this list is the whole capability surface of 家人模式. The chat discovers tools
     * from here, the prompt is generated from here, and the settings page lists it. A new ability is
     * one entry.
     */
    val plugins: List<FamilyTool> = listOf(
        ReadSettingsTool(context, session),
        RecentTasksTool(session),
        ListSkillsTool(skills),
        ReadMemoriesTool(memories),
        CurrentTaskTool(session),
        LastResultTool(session),
    )

    fun byName(name: String): FamilyTool? = plugins.firstOrNull { it.name == name }

    fun specs(): JSONArray = JSONArray().apply {
        plugins.forEach { tool ->
            put(
                JSONObject().apply {
                    put("type", "function")
                    put(
                        "function",
                        JSONObject().apply {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("parameters", tool.parameters())
                        },
                    )
                },
            )
        }
    }
}

/** "我现在是什么设置？" — the facts the family used to dig through the settings list for. */
private class ReadSettingsTool(
    private val context: Context,
    private val session: SessionController,
) : FamilyTool {
    override val name = "read_settings"
    override val title = "读取当前设置"
    override val description =
        "读取老人手机现在的设置与权限：语音播报、连续对话、思考强度、模型、家人联系方式、无障碍、悬浮窗。"

    override fun execute(args: JSONObject): String = JSONObject().apply {
        put("语音播报", if (session.speakerEnabled) "开启" else "关闭")
        put(
            "连续对话",
            if (session.autoListen) "开启（说完一句会自动重新开麦）" else "关闭（每句话都要老人自己点话筒）",
        )
        put("模型思考强度", session.thinkingLevel.label)
        put("模型", session.model)
        put("家人联系方式", if (session.hasHelpChannel()) "已设置" else "未设置")
        put("无障碍服务", if (ScreenAccessService.isEnabled(context)) "已开启" else "没开启")
        put("悬浮窗权限", if (Settings.canDrawOverlays(context)) "已授权" else "没授权")
    }.toString()
}

/** "她今天办了什么？" — the last few sessions as facts, never guesses. */
private class RecentTasksTool(private val session: SessionController) : FamilyTool {
    override val name = "list_recent_tasks"
    override val title = "查询最近办过的事"
    override val description = "列出最近的任务：时间、要办的事、结果、步数。limit 指定条数，默认 8，最多 20。"

    override fun parameters(): JSONObject = JSONObject().apply {
        put("type", "object")
        put(
            "properties",
            JSONObject().put(
                "limit",
                JSONObject().apply {
                    put("type", "integer")
                    put("description", "返回条数，默认 8")
                },
            ),
        )
    }

    override fun execute(args: JSONObject): String {
        val limit = args.optInt("limit", 8).coerceIn(1, 20)
        val items = session.history().sortedByDescending { it.updatedAt }.take(limit)
        if (items.isEmpty()) return "还没有办过事。"
        val format = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)
        return JSONArray().apply {
            items.forEach { item ->
                put(
                    JSONObject().apply {
                        put("时间", format.format(Date(item.updatedAt)))
                        put("要办的事", item.goal)
                        put(
                            "结果",
                            when {
                                item.awaitingReview -> "待核对"
                                item.status == "closed" -> "已结束"
                                item.unfinished -> "没办完"
                                else -> "办好了"
                            },
                        )
                        put("步数", item.steps)
                    },
                )
            }
        }.toString(2)
    }
}

/** "她现在会些什么？" — the active skills, as the family sees them. */
private class ListSkillsTool(private val skills: SkillStore) : FamilyTool {
    override val name = "list_skills"
    override val title = "查询已学会的技巧"
    override val description = "列出当前已启用的技巧：名称、说明、适用应用、版本。"

    override fun execute(args: JSONObject): String {
        val active = skills.activeSkills()
        if (active.isEmpty()) return "现在还没有已启用的技巧。"
        return JSONArray().apply {
            active.forEach { skill ->
                put(
                    JSONObject().apply {
                        put("名称", skill.name)
                        put("说明", skill.description)
                        put("版本", skill.version)
                        if (skill.apps.isNotEmpty()) put("应用", skill.apps.joinToString("、"))
                    },
                )
            }
        }.toString(2)
    }
}

/** "她记住了什么？" — the facts the elder asked the assistant to keep across tasks. */
private class ReadMemoriesTool(private val memories: MemoryStore) : FamilyTool {
    override val name = "read_memories"
    override val title = "查询长期记忆"
    override val description = "列出老人要求助手长期记住的内容（常用平台、偏好等）。"

    override fun execute(args: JSONObject): String {
        val facts = memories.facts()
        if (facts.isEmpty()) return "还没有记住任何事。"
        return JSONArray(facts).toString(2)
    }
}

/** "她现在在干嘛？" — the live task state, not a guess from history. */
private class CurrentTaskTool(private val session: SessionController) : FamilyTool {
    override val name = "read_current_task"
    override val title = "查询当前任务"
    override val description = "老人手机上现在在做什么、停在哪一步，或者当前空闲。"

    override fun execute(args: JSONObject): String {
        val state = session.state.value
        return JSONObject().apply {
            put("状态", phaseLabel(state.phase))
            if (state.goal.isNotBlank()) put("要办的事", state.goal)
            if (state.message.isNotBlank()) put("最近一句", state.message.take(200))
            if (state.step > 0) put("已走步数", state.step)
        }.toString(2)
    }

    private fun phaseLabel(phase: TaskPhase): String = when (phase) {
        TaskPhase.IDLE -> "空闲"
        TaskPhase.WORKING -> "正在办"
        TaskPhase.CONFIRMING -> "等老人确认一步"
        TaskPhase.PAUSED -> "已暂停"
        TaskPhase.NEEDS_FAMILY -> "需要家人"
        TaskPhase.NEEDS_PERSON -> "需要老人本人操作"
        TaskPhase.ASKING -> "等老人回答"
        TaskPhase.COMPLETED -> "刚办完"
        TaskPhase.CANNOT -> "办不了"
    }
}

/** "上次办得怎么样？" — the last settled task and its result line. */
private class LastResultTool(private val session: SessionController) : FamilyTool {
    override val name = "read_last_result"
    override val title = "查询上次结果"
    override val description = "最近一次任务的时间、要办的事、结果和最后一句结论。"

    override fun execute(args: JSONObject): String {
        val last = session.history().firstOrNull { it.goal.isNotBlank() } ?: return "还没有办过事。"
        val time = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(last.updatedAt))
        val result = when {
            last.awaitingReview -> "待核对"
            last.status == "closed" -> "已结束"
            last.unfinished -> "没办完"
            else -> "办好了"
        }
        val conclusion = last.messages.lastOrNull { it.role == AgentMessage.Role.ASSISTANT }
            ?.content
            ?.take(300)
            .orEmpty()
        return JSONObject().apply {
            put("时间", time)
            put("要办的事", last.goal)
            put("结果", result)
            if (conclusion.isNotBlank()) put("最后一句", conclusion)
        }.toString(2)
    }
}

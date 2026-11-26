package com.yinling.core

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Restoring a saved task must restore the evidence it had already observed.
 *
 * The audit runs on the evidence ledger, not on the transcript. Before this was persisted, resuming
 * a task cleared the ledger, so every fact the run had seen before the restart became invisible and
 * the completion check reported "结果请您看一眼" for work that had in fact been verified.
 */
class AgentLoopRestoreEvidenceTest {

    private val allow = object : ActionApproval {
        override suspend fun needed(invocation: ToolInvocation) = false
        override suspend fun confirm(invocation: ToolInvocation) = true
    }

    private fun loop() = AgentLoop(
        object : AgentPlanner {
            override suspend fun decide(
                instructions: String,
                tools: List<AgentToolSpec>,
                transcript: List<AgentMessage>,
            ): AgentStep = AgentStep.Final("不应该被调用")
        },
        object : AgentTools {
            override val catalog = PhoneToolCatalog.available(false)
            override suspend fun observe(): ScreenSnapshot = ScreenSnapshot("x", emptyList(), revision = "r")
            override suspend fun execute(call: ToolCall): ToolResult = ToolResult(true, "ok")
        },
        allow,
        "",
    )

    @Test
    fun `restore keeps the observations the run had already made`(): Unit = runBlocking {
        val saved = EvidenceLedger(
            listOf(
                Observation(app = "com.taobao.taobao", revision = "r1", step = 1, texts = listOf("已发货")),
                Observation(tool = "current_time", step = 2, texts = listOf("2026-11-16 21:04")),
            ),
        )
        val target = loop()
        val conversation = listOf(
            AgentMessage(AgentMessage.Role.USER, "帮我查快递"),
            AgentMessage(AgentMessage.Role.ASSISTANT, "我看看"),
        )
        assertTrue(target.restore(conversation, atStep = 2, startedAt = 123L, evidence = saved))
        assertEquals(saved, target.evidence)
    }
}

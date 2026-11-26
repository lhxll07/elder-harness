package com.yinling.core

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RunReviewRegressionTest {
    private val window = RunWindow(1_000, 2_000)
    private val allow = object : ActionApproval {
        override suspend fun needed(invocation: ToolInvocation) = false
        override suspend fun confirm(invocation: ToolInvocation) = true
    }

    @Test
    fun `pixel facts reach the image reviewer while text contradictions remain final`() = runBlocking {
        var calls = 0
        val reviewer = MechanicalFirstReviewer(object : CompletionReviewer {
            override suspend fun review(request: ReviewRequest): OutcomeVerdict {
                calls++
                return OutcomeVerdict.Supported
            }
        })
        val request = ReviewRequest("照片中的时间是15:56", emptyList(), emptyList(), window,
            images = listOf(ScreenImage("image", "r1")))
        assertIs<OutcomeVerdict.Supported>(reviewer.review(request))
        assertEquals(1, calls)
        assertIs<OutcomeVerdict.Unverified>(reviewer.review(request.copy(images = emptyList())))
        assertIs<OutcomeVerdict.Unverified>(reviewer.review(request.copy(images = listOf(ScreenImage("image", "r1", protected = true)))))
        assertIs<OutcomeVerdict.Unsupported>(reviewer.review(request.copy(claim = "一共4单",
            observations = listOf(Observation(texts = listOf("共5单"))))))
        assertEquals(1, calls)
    }

    @Test
    fun `a preview change cannot prove the system setting was applied`() {
        fun evidence(after: String) = EvidenceLedger(listOf(
            Observation(tool = "system_settings", texts = listOf("font_scale=1.0")),
            Observation(texts = listOf("字号中号", "应用")),
            Observation(tool = "system_settings", texts = listOf("font_scale=$after")),
        ))
        assertIs<OutcomeVerdict.Unverified>(CompletionAudit.settingsVerdict("字太小了，帮我调大点", evidence("1.0")))
        assertEquals(null, CompletionAudit.settingsVerdict("字太小了，帮我调大点", evidence("1.15")))
        assertIs<OutcomeVerdict.Unverified>(CompletionAudit.settingsVerdict("字太小了，帮我调大点", evidence("0.85")))
        assertIs<OutcomeVerdict.Unverified>(CompletionAudit.settingsVerdict("帮我调大字号", EvidenceLedger.EMPTY))
        val brightness = EvidenceLedger(listOf(
            Observation(tool = "system_settings", texts = listOf("screen_brightness=1958")),
            Observation(tool = "system_settings", texts = listOf("screen_brightness=2368")),
        ))
        assertEquals(null, CompletionAudit.settingsVerdict("屏幕太暗，帮我调亮", brightness))
    }

    @Test
    fun `cross app exploration stops before opening a fifth new app`() = runBlocking {
        var opened = 0
        val tools = object : AgentTools {
            override val catalog = PhoneToolCatalog.available(false)
            override suspend fun observe() = ScreenSnapshot("launcher", listOf("桌面"), revision = "r1")
            override suspend fun execute(call: ToolCall): ToolResult {
                opened++
                return ToolResult(true, "已请求打开")
            }
        }
        val planner = object : AgentPlanner {
            var turns = 0
            override suspend fun decide(instructions: String, tools: List<AgentToolSpec>, transcript: List<AgentMessage>) =
                AgentStep.Calls(listOf(ToolInvocation("c${turns++}", "open_app", mapOf("argument" to "应用$turns"))))
        }
        val loop = AgentLoop(planner, tools, allow, "")
        assertIs<AgentOutcome.PAUSED>(loop.start("帮我找眼镜"))
        assertEquals(4, opened)
        assertTrue(loop.conversation.any { it.role == AgentMessage.Role.TOOL && "app_limit" in it.content })
        assertIs<AgentOutcome.PAUSED>(loop.resume())
        assertEquals(8, opened)
    }

    @Test
    fun `the reviewer receives the original goal and real user answers`() = runBlocking {
        var request: ReviewRequest? = null
        val tools = object : AgentTools {
            override val catalog = PhoneToolCatalog.available(false)
            override suspend fun observe() = ScreenSnapshot("shop", listOf("订单"), revision = "r1")
            override suspend fun execute(call: ToolCall) = ToolResult(true, "ok")
        }
        var turns = 0
        val planner = object : AgentPlanner {
            override suspend fun decide(instructions: String, tools: List<AgentToolSpec>, transcript: List<AgentMessage>) =
                if (turns++ == 0) AgentStep.Calls(listOf(ToolInvocation("q", "ask_user", mapOf("question" to "哪个平台？"))))
                else AgentStep.Final("没有找到在途快递")
        }
        val loop = AgentLoop(planner, tools, allow, "", reviewer = object : CompletionReviewer {
            override suspend fun review(value: ReviewRequest): OutcomeVerdict {
                request = value
                return OutcomeVerdict.NotDone("没有找到目标快递")
            }
        })
        assertIs<AgentOutcome.ASKING>(loop.start("帮我查儿子寄的快递"))
        assertIs<AgentOutcome.PAUSED>(loop.answer("拼多多"))
        assertEquals("帮我查儿子寄的快递", request?.goal)
        assertEquals(listOf("拼多多"), request?.answers)
        assertTrue(ReviewDigest.render(request!!).contains("老人原始目标"))
        val before = turns
        val stopped = assertIs<AgentOutcome.PAUSED>(loop.answer("先不查了"))
        assertEquals(PauseReason.OUTCOME_NOT_DONE, stopped.reason)
        assertEquals(before, turns)
    }

    @Test
    fun `app exclusion has an accurate reason and still hides page contents`() {
        val page = ScreenSnapshot("alipay", listOf("首页"))
        val excluded = PrivacyFilter.screen(page, setOf("alipay"))
        assertTrue(excluded.sensitive)
        assertTrue(excluded.labels.isEmpty())
        assertTrue(ManualActionPolicy.checkSensitiveScreen("screenshot", excluded)!!.detail.contains("隐私设置"))
        assertFalse(PrivacyFilter.screen(page).sensitive)
    }

    @Test
    fun `a person completed step is unverified rather than an accusation against the assistant`() {
        val verdict = assertIs<OutcomeVerdict.Unverified>(OutcomeCheck.check(
            ClaimReader.read("消息已由您本人发送"), emptyList(), window))
        assertTrue(verdict.reason.contains("您本人"))
        assertEquals(EvidenceGap.PERSON_ACTION, verdict.gap)
    }

    @Test
    fun `final cleanup and identity setup require the person while navigation stays available`() {
        fun blocked(label: String, context: List<String> = emptyList()) = ManualActionPolicy.checkScreen(
            ToolInvocation("c", "click", mapOf("target" to "e1")),
            ScreenSnapshot("app", context, elements = listOf(ScreenElement("e1", label, "", "Button",
                listOf(0, 0, 100, 50), true, false, false, false, true))),
        )
        for (label in listOf("立即更新", "安装", "放心清理", "NFC", "网号网证申领")) {
            assertEquals("requires_user", blocked(label)?.code)
        }
        assertEquals("requires_user", blocked("同意", listOf("用户协议", "隐私政策"))?.code)
        assertEquals(null, blocked("清理存储"))
        assertEquals(null, blocked("查看账户"))
    }
}

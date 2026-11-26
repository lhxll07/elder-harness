package com.yinling.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A logistics query reports what the carrier page says — "已发货", "已发出", "发往…". Those words
 * look like the assistant's own SEND action to the word-based claim parser, and the completion audit
 * then refuses the (correct) answer as an unverifiable send and asks the person to confirm it.
 *
 * The hard case is a summary written as a list: the parcel subject ("两件快递") is in one clause and
 * the state words are in the next ones, so the clause alone carries no subject.
 */
class LogisticsClaimTest {

    @Test
    fun `a parcel that has been shipped is not the run's own send`() {
        val claim = ClaimReader.read("您的快递已经发货了，预计明天送达。")
        assertFalse(WorldEffect.SEND in claim.effects, "shipment state was read as the run's SEND")
        assertFalse(claim.assertsChange)
    }

    @Test
    fun `a shipment sentence with the seller as subject is not the run's own send`() {
        val claim = ClaimReader.read("商家已发出包裹，预计后天到。")
        assertFalse(WorldEffect.SEND in claim.effects)
    }

    @Test
    fun `a list-style logistics answer is not the run's own send`() {
        val text = "您有两件快递：双排排针已发货，运输中；Radxa Cubie 已发出，发往乌鲁木齐转运中心。"
        val claim = ClaimReader.read(text)
        assertFalse(WorldEffect.SEND in claim.effects, "list-style shipment states were read as SEND")
    }

    @Test
    fun `the audit accepts a plain logistics answer instead of asking the person to confirm it`() {
        val claim = ClaimReader.read("您的快递已经发货了，预计明天送达。")
        val verdict = OutcomeCheck.check(
            claim,
            listOf(ExecutedCall("tap_text", "订单管理", success = true, screenChanged = true)),
            RunWindow(startedAt = 1_000L, observedAt = 61_000L),
        )
        assertTrue(verdict is OutcomeVerdict.Supported, "verdict was ${verdict::class.simpleName}")
    }

    @Test
    fun `a list-style logistics answer passes the audit`() {
        val claim = ClaimReader.read("您有两件快递：双排排针已发货；Radxa Cubie 已发出，发往乌鲁木齐。")
        val verdict = OutcomeCheck.check(
            claim,
            listOf(ExecutedCall("tap_text", "查看物流", success = true, screenChanged = true)),
            RunWindow(startedAt = 1_000L, observedAt = 61_000L),
        )
        assertTrue(verdict is OutcomeVerdict.Supported, "verdict was ${verdict::class.simpleName}")
    }

    @Test
    fun `a message the assistant says it sent still needs a person`() {
        val claim = ClaimReader.read("我已经把消息发出去了。")
        assertTrue(WorldEffect.SEND in claim.effects)
    }

    @Test
    fun `sending logistics details in the first person is still the run's own send`() {
        val claim = ClaimReader.read("我已经把物流信息发给您了。")
        assertTrue(WorldEffect.SEND in claim.effects)
    }

    @Test
    fun `a shipping verb without a shipment subject keeps its effect`() {
        // "取件码发给儿子了" is the run sending something; no parcel/subject word precedes "发".
        val claim = ClaimReader.read("我把取件码发给儿子了。")
        assertEquals(setOf(WorldEffect.SEND), claim.effects)
    }
}

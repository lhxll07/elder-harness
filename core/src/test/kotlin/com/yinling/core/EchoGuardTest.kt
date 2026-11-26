package com.yinling.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EchoGuardTest {

    @Test
    fun `the assistant's own line heard back through the speaker is dropped`() {
        assertTrue(
            EchoGuard.looksLikeEcho(
                "我先打开淘宝查一下快递。",
                listOf("我先打开淘宝查一下快递"),
            ),
        )
    }

    @Test
    fun `a sentence assembled from several lines the assistant just spoke is dropped`() {
        assertTrue(
            EchoGuard.looksLikeEcho(
                "您这个快递是在哪？正在打开淘宝，正在等待",
                listOf("您这个快递是在哪？", "正在打开淘宝", "正在等待"),
            ),
        )
    }

    @Test
    fun `a new instruction is not mistaken for echo`() {
        assertFalse(
            EchoGuard.looksLikeEcho(
                "帮我给儿子打个电话",
                listOf("正在打开淘宝", "我先查一下快递"),
            ),
        )
    }

    @Test
    fun `a short command is never dropped`() {
        assertFalse(EchoGuard.looksLikeEcho("停", listOf("停")))
        assertFalse(EchoGuard.looksLikeEcho("打开淘宝", listOf("打开淘宝")))
    }

    @Test
    fun `an empty or punctuation-only transcript is not echo`() {
        assertFalse(EchoGuard.looksLikeEcho("", listOf("正在打开淘宝")))
        assertFalse(EchoGuard.looksLikeEcho("。。。", listOf("正在打开淘宝")))
    }

    @Test
    fun `echo loses its punctuation and spaces from the recogniser`() {
        assertTrue(
            EchoGuard.looksLikeEcho(
                "先给儿子发个微信，说我今天不去他家吃饭了",
                listOf("先给儿子发个微信 说我今天不去他家吃饭了"),
            ),
        )
    }
}

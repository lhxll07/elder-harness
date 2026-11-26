package com.yinling.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScreenActionGuardTest {
    @Test
    fun `a distant rotating banner does not invalidate a labelled entry and its recorded receiver`() {
        val parent = ScreenElement("p", "", "", "FrameLayout", listOf(0, 0, 100, 200),
            true, false, false, false, true)
        val label = parent.copy(id = "label", text = "我的账户", role = "TextView", clickable = false,
            bounds = listOf(0, 10, 50, 40), parentId = "p")
        val banner = label.copy(id = "ad", text = "广告一", bounds = listOf(0, 100, 100, 180))
        val before = ScreenSnapshot("bank", emptyList(), revision = "one", elements = listOf(parent, label, banner))
        val after = before.copy(revision = "two", elements = listOf(parent, label, banner.copy(text = "广告二")))
        val call = ToolCall("tap_text", argument = "我的账户", revision = "one", observedScreen = before)
        assertEquals("label", ScreenActionGuard.rebind(call, after)?.target)
        assertNull(ScreenActionGuard.rebind(call, after.copy(elements = listOf(parent.copy(enabled = false), label, banner))))
    }

    private val target = ScreenElement("e1", "查看订单", "", "Button", listOf(0, 10, 100, 50),
        true, false, false, false, true)
    private val original = ScreenSnapshot("shop", listOf("查看订单"), revision = "r1",
        elements = listOf(target), width = 100, height = 200, windowId = 7)
    private val call = ToolCall("click", target = "e1", revision = "r1", observedScreen = original)

    @Test
    fun `animation elsewhere permits uniquely unchanged target with a new id`() {
        val current = original.copy(revision = "r2", elements = listOf(
            target.copy(id = "e9"), target.copy(id = "e1", text = "轮播广告", bounds = listOf(0, 70, 100, 90)),
        ))
        val rebound = ScreenActionGuard.rebind(call, current)
        assertEquals("e9", rebound?.target)
        assertEquals("r2", rebound?.revision)
        assertEquals(current, rebound?.observedScreen)
    }

    @Test
    fun `recycled id changed label disabled target and ambiguous identity are refused`() {
        for (elements in listOf(
            listOf(target.copy(text = "立即支付")),
            listOf(target.copy(enabled = false)),
            listOf(target, target.copy(id = "e2")),
        )) assertNull(ScreenActionGuard.rebind(call, original.copy(revision = "r2", elements = elements)))
    }

    @Test
    fun `a reflowed page rebinds a uniquely labelled control at its new position`() {
        // A live font-size preview moves every bound without changing any control. Refusing that was
        // what made an honest font change look like "the target changed" on every step.
        val moved = original.copy(revision = "r2", elements = listOf(
            target.copy(id = "e9", bounds = listOf(0, 120, 100, 160)),
        ))
        val rebound = ScreenActionGuard.rebind(call, moved)
        assertEquals("e9", rebound?.target)
        assertEquals("r2", rebound?.revision)
    }

    @Test
    fun `an anonymous control cannot be recognised by geometry alone`() {
        val anonymous = target.copy(text = "", description = "", viewId = "")
        val before = original.copy(elements = listOf(anonymous))
        val after = before.copy(revision = "r2", elements = listOf(anonymous.copy(bounds = listOf(0, 60, 100, 100))))
        assertNull(ScreenActionGuard.rebind(call.copy(observedScreen = before), after))
    }

    @Test
    fun `app geometry and sensitive state cannot inherit an action`() {
        for (current in listOf(original.copy(app = "bank"),
            original.copy(width = 200), original.copy(sensitive = true))) {
            assertNull(ScreenActionGuard.rebind(call, current))
        }
    }

    @Test
    fun `a targeted call may follow the same app into a new window when the control is unique`() {
        // A keyboard or search overlay is a new window in the same app; the control identity, not
        // the window id, binds the action. A control that is gone from the new window is refused.
        val rebound = ScreenActionGuard.rebind(call, original.copy(revision = "r2", windowId = 8))
        assertEquals("e1", rebound?.target)
        assertNull(
            ScreenActionGuard.rebind(call, original.copy(revision = "r2", windowId = 8, elements = emptyList())),
        )
    }

    @Test
    fun `coordinate gestures survive animation but text injection does not`() {
        // A carousel changes the revision between observation and dispatch. A coordinate gesture
        // has no control identity to lose, so it is dispatched on the same app/window/geometry;
        // text injection still needs the focused field from the exact revision it observed.
        for (tool in setOf("tap_xy", "swipe")) {
            val rebound = ScreenActionGuard.rebind(call.copy(name = tool), original.copy(revision = "r2"))
            assertEquals("r2", rebound?.revision)
            assertEquals(original.copy(revision = "r2"), rebound?.observedScreen)
        }
        for (tool in setOf("type_text", "paste_text")) {
            assertNull(ScreenActionGuard.rebind(call.copy(name = tool), original.copy(revision = "r2")))
        }
    }

    @Test
    fun `a coordinate gesture still refuses a sensitive page`() {
        for (tool in setOf("tap_xy", "swipe")) {
            assertNull(
                ScreenActionGuard.rebind(call.copy(name = tool), original.copy(revision = "r2", sensitive = true)),
            )
        }
    }

    @Test
    fun `a coordinate gesture is temporarily exempt from the stale-page rebind`() {
        // Animating pages and keyboard/search overlays change the revision between observation and
        // dispatch; refusing them made every coordinate tap fail. The sensitive-page refusal is
        // still enforced above.
        for (tool in setOf("tap_xy", "swipe")) {
            for (current in listOf(
                original.copy(revision = "r2", app = "bank"),
                original.copy(revision = "r2", width = 200),
                original.copy(revision = "r2", windowId = 8),
            )) {
                val rebound = ScreenActionGuard.rebind(call.copy(name = tool), current)
                assertEquals("r2", rebound?.revision)
            }
        }
    }

    @Test
    fun `a tool the guard does not know is passed through untouched`() {
        // The guard classifies; it does not validate. An unknown name is the catalogue's problem and
        // the loop rejects it before dispatch, so rewriting the call here would be worse than
        // leaving it alone.
        val unknown = call.copy(name = "no_such_tool")
        assertEquals(unknown, ScreenActionGuard.rebind(unknown, original))
    }

    @Test
    fun `container labels are part of target identity`() {
        val child = target.copy(id = "e2", parentId = target.id, clickable = false)
        val before = original.copy(elements = listOf(target.copy(text = ""), child))
        val after = before.copy(revision = "r2", elements = listOf(target.copy(text = ""), child.copy(text = "购买")))
        assertNull(ScreenActionGuard.rebind(call.copy(observedScreen = before), after))
    }

    @Test
    fun `legacy calls without provenance still require exact revision`() {
        assertNull(ScreenActionGuard.rebind(call.copy(observedScreen = null), original.copy(revision = "r2")))
        assertEquals(call.copy(observedScreen = null), ScreenActionGuard.rebind(call.copy(observedScreen = null), original))
    }

    @Test
    fun `missing revisions and mismatched provenance are refused`() {
        assertNull(ScreenActionGuard.rebind(call.copy(revision = ""), original.copy(revision = "")))
        assertNull(ScreenActionGuard.rebind(call.copy(revision = "r2"), original))
    }

    @Test
    fun `implicit clickable ancestors cannot be rebound from incomplete observations`() {
        val label = target.copy(clickable = false, parentId = "hidden-parent")
        val before = original.copy(elements = listOf(label))
        val after = before.copy(revision = "r2")
        assertNull(ScreenActionGuard.rebind(call.copy(observedScreen = before), after))
        assertNull(ScreenActionGuard.rebind(call.copy(name = "tap_text", argument = label.text,
            observedScreen = before), after))
    }

    @Test
    fun `slider value changes invalidate a previously planned adjustment`() {
        val slider = target.copy(role = "SeekBar", rangeCurrent = 2, rangeMin = 0, rangeMax = 5)
        val before = original.copy(elements = listOf(slider))
        val after = before.copy(revision = "r2", elements = listOf(slider.copy(rangeCurrent = 3)))
        assertNull(ScreenActionGuard.rebind(call.copy(name = "scroll", observedScreen = before), after))
    }

    @Test
    fun `a uniquely labelled control follows a changed parent banner`() {
        val parent = ScreenElement("p", "", "", "FrameLayout", listOf(0, 0, 100, 100),
            true, false, false, false, true)
        val label = ScreenElement("label", "搜索", "", "TextView", listOf(0, 10, 100, 40),
            false, false, false, false, true, parentId = "p")
        val banner = ScreenElement("ad", "广告一", "", "TextView", listOf(0, 50, 100, 90),
            false, false, false, false, true, parentId = "p")
        val before = ScreenSnapshot("shop", listOf("搜索"), revision = "r1",
            elements = listOf(parent, label, banner), width = 100, height = 200, windowId = 7)
        val after = before.copy(revision = "r2",
            elements = listOf(parent, label, banner.copy(text = "广告二")))
        val call = ToolCall("click", target = "label", revision = "r1", observedScreen = before)
        assertEquals("label", ScreenActionGuard.rebind(call, after)?.target)
    }

    @Test
    fun `a repeated button cannot move to a different item with changed sibling text`() {
        val button = target.copy(parentId = "row", text = "查看")
        val label = target.copy(id = "label", parentId = "row", text = "包裹甲", clickable = false)
        val before = original.copy(elements = listOf(button, label))
        val after = before.copy(revision = "r2", elements = listOf(button, label.copy(text = "包裹乙")))
        assertNull(ScreenActionGuard.rebind(call.copy(observedScreen = before), after))
    }
}

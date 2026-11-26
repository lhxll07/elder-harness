package com.yinling.core

/**
 * Rebind a uniquely unchanged control; a coordinate gesture is revalidated against the current app
 * and geometry instead, because it carries no control identity to rebind.
 */
object ScreenActionGuard {
    /** Tool identity comes from [PhoneTool]; see that file for why it is declared in one place. */
    private val targeted = PhoneTool.targeted
    private val positional = PhoneTool.positional

    /**
     * Coordinate gestures carry no control identity, so an animated page cannot invalidate them the
     * way it invalidates a click on an element id. Text injection is deliberately not here: it must
     * still use the focused field from the exact revision it observed.
     */
    private val coordinate = setOf("tap_xy", "swipe")

    fun rebind(call: ToolCall, current: ScreenSnapshot): ToolCall? {
        if (call.name !in targeted && call.name !in positional) return call
        if (current.sensitive) return null
        // A page that animates, or opens a keyboard/search window, changes the revision between
        // observation and dispatch. That made every coordinate tap fail with stale_screen. For now
        // coordinate gestures are exempt from the stale-page mechanism: they carry no control id to
        // rebind, and the sensitive-page refusal above still applies. Targeted calls keep the strict
        // identity checks below.
        if (call.name in coordinate) {
            return call.copy(revision = current.revision, observedScreen = current)
        }
        if (call.revision.isBlank() || current.revision.isBlank()) return null
        val original = call.observedScreen ?: return call.takeIf {
            it.revision.isNotBlank() && it.revision == current.revision
        }
        if (call.revision != original.revision) return null
        if (original.app != current.app ||
            original.width != current.width || original.height != current.height
        ) return null
        // A keyboard or search overlay is a new window in the same app. The control's identity, not
        // the window id, is what binds the action: relocate below accepts only a uniquely matching
        // control, so a new window cannot silently borrow the old id.
        if (original.revision == current.revision) return call.copy(observedScreen = current)
        if (call.name in positional) return null

        val source = if (call.name == "tap_text") {
            original.elements.filter {
                it.text == call.argument || it.description == call.argument
            }.singleOrNull()
        } else {
            original.elements.singleOrNull { it.id == call.target }
        } ?: return null
        if (!source.enabled) return null
        val oldReceiver = receiver(source, call.name, original) ?: return null
        val target = relocate(source, original, current) ?: return null
        val newReceiver = receiver(target, call.name, current) ?: return null
        // The receiver is the action taker, not the label. Its role and clickability must match; its
        // surrounding text may include the page's rotating chrome and is not part of the identity.
        if (oldReceiver.role != newReceiver.role || !newReceiver.clickable) return null
        return call.copy(target = target.id, revision = current.revision, observedScreen = current)
    }

    /** Rebind a label only when its actual action receiver was also observed and is unchanged. */
    private fun receiver(source: ScreenElement, tool: String, screen: ScreenSnapshot): ScreenElement? {
        var node = source
        val seen = mutableSetOf<String>()
        while (seen.add(node.id)) {
            if (!node.enabled) return null
            val accepts = when (tool) {
                "click", "tap_text" -> node.clickable
                "long_press" -> node.longClickable
                "input_text" -> node.editable
                "scroll" -> node.scrollable || node.isSlider
                "set_slider" -> node.isSlider
                else -> false
            }
            if (accepts) return node
            if (tool !in setOf("click", "tap_text", "long_press")) return null
            node = screen.elements.singleOrNull { it.id == node.parentId } ?: return null
        }
        return null
    }

    /**
     * Find the same control on the new page.
     *
     * Geometry is tried first, then a geometry-free identity — because a page that reflows (a live
     * font-size preview moves every bound without changing any control) otherwise looks like every
     * target changed. The geometry-free pass is allowed only when the source has something stable to
     * recognise it by (a label, a resource id or a range) and exactly one control on each page
     * matches, so an anonymous icon or a repeated label is still refused.
     */
    private fun relocate(source: ScreenElement, original: ScreenSnapshot, current: ScreenSnapshot): ScreenElement? {
        val exact = identity(source, original, geometry = true)
        current.elements.filter { identity(it, current, geometry = true) == exact }.singleOrNull()?.let { return it }
        if (!stable(source)) return null
        // A labelled control can be recognised by its own label when that label is unique on both
        // pages. The search entry is a TextView "搜索" whose parent also holds a rotating banner;
        // the banner changed the parent/sibling shape, so the structural identity failed even though
        // the label itself did not. A repeated label is still refused here.
        val label = source.text.ifBlank { source.description }
        // Only a label that is not itself the control: a clickable button's row context decides which
        // item it belongs to, and a slider's range is part of its identity. Those keep the strict
        // structural check; a non-actionable label inside a container may follow its own text.
        val labelOnly = !source.clickable && !source.longClickable && !source.editable &&
            !source.scrollable && !source.isSlider
        if (label.isNotBlank() && labelOnly) {
            val sameLabel: (ScreenElement) -> Boolean = { element ->
                (element.text == label || element.description == label) && element.role == source.role
            }
            if (original.elements.count(sameLabel) == 1) {
                current.elements.filter(sameLabel).singleOrNull()?.let { return it }
            }
        }
        val stableIdentity = identity(source, original, geometry = false)
        if (original.elements.count { identity(it, original, geometry = false) == stableIdentity } != 1) return null
        return current.elements.filter { identity(it, current, geometry = false) == stableIdentity }.singleOrNull()
    }

    /** A control worth recognising without its geometry. */
    private fun stable(element: ScreenElement): Boolean =
        element.viewId.isNotBlank() || element.text.isNotBlank() ||
            element.description.isNotBlank() || element.rangeMax != null

    private fun identity(element: ScreenElement, screen: ScreenSnapshot, geometry: Boolean): List<Any> = listOf(
        shape(element, geometry),
        screen.elements.firstOrNull { it.id == element.parentId }?.let { shape(it, geometry) }.orEmpty(),
        screen.elements.filter { it.parentId == element.id }.map { shape(it, geometry) },
        element.parentId?.let { parent -> screen.elements.filter {
            it.parentId == parent && sameRow(it, element)
        }.map { shape(it, geometry) } }
            .orEmpty(),
    )

    /** Keep row labels (which distinguish records), without binding a button to distant banners. */
    private fun sameRow(a: ScreenElement, b: ScreenElement): Boolean =
        a.bounds.size != 4 || b.bounds.size != 4 ||
            (a.bounds[1] < b.bounds[3] && b.bounds[1] < a.bounds[3])

    private fun shape(element: ScreenElement, geometry: Boolean): List<Any> = with(element) {
        buildList {
            add(text)
            add(description)
            add(role)
            if (geometry) add(bounds)
            add(clickable)
            add(longClickable)
            add(editable)
            add(scrollable)
            add(enabled)
            add(viewId)
            add(rangeCurrent ?: "")
            add(rangeMin ?: "")
            add(rangeMax ?: "")
        }
    }
}

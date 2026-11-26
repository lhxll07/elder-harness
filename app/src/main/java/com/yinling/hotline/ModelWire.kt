package com.yinling.hotline

import org.json.JSONObject

/**
 * Provider parameters for the configured thinking level.
 *
 * One implementation on purpose: the task loop and 家人模式 talk to the same provider, and a request
 * that forgets the field silently reverts to the (slow) provider default.
 */
internal fun JSONObject.putThinkingParams(level: ThinkingLevel) {
    if (level == ThinkingLevel.OFF) {
        put("thinking", JSONObject().put("type", "disabled"))
    } else {
        put("thinking", JSONObject().put("type", "enabled"))
        put("reasoning_effort", level.wire)
    }
}

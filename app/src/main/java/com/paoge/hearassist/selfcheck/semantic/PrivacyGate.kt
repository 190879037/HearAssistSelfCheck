package com.paoge.hearassist.selfcheck.semantic

/**
 * v0.3 脱敏门控（红军红线 2 前置段）。
 *
 * 规矩只有一条：**没确认脱敏，就不许跑**。
 *
 * 为什么放在推理入口而不是放在渲染层：录音转写里有客户名、报价、人名，
 * 一旦进了引擎就会出现在图元、facts、前端 JSON 的各个角落，事后擦不干净。
 * 所以在入口处一刀切——拿不到 `privacy_sanitized: true` 就抛异常，
 * 连一个块都不产出，调用方拿不到任何半成品。
 */
object PrivacyGate {

    /** 不是 IllegalArgumentException：这不是参数写错，是安全策略拦下来了 */
    class Blocked(message: String) : IllegalStateException(message)

    fun require(sanitized: Boolean?) {
        if (sanitized != true) {
            val shown = when (sanitized) {
                null -> "缺失"
                false -> "false"
                true -> "true"
            }
            throw Blocked(
                "输入未通过脱敏门控（privacy_sanitized=$shown），已阻断推理，未产出任何结果。" +
                    "请先经本地脱敏脚本生成 v02_inputs_safe.jsonl 再送入。"
            )
        }
    }
}

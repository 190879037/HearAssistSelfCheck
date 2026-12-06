package com.paoge.hearassist.selfcheck

/**
 * ==================== 字幕两条硬规则，抽成纯函数以便单测 ====================
 *
 * 为什么单独抽出来：起音折叠和 200 字封顶原本埋在 decodeLoop / finalizeSegment 里，
 * 两个函数都依赖 sherpa 的 recognizer 与 stream，JVM 单测根本进不去，
 * 于是"写了但没被测过"成了常态。规则本身是纯判断，抽出来就是可测的。
 * CaptionEngine 只负责调用，判定口径以本文件为准。
 */

/** 起音折叠门控：第一个有效段出现前，≤3 字的碎片一律按起音噪声折叠（只标 filtered，不删原文） */
object CaptionFoldGate {

    const val MAX_HEAD_CHARS = 3

    /**
     * @param priorFiltered 已经落库的段落各自的 filtered 标记（新段在前）
     * @param norm 当前待判定的文本
     * @return true = 标 filtered，UI 默认收起、纪要不引用，rawText 与锚点保留
     */
    fun shouldFold(priorFiltered: List<Boolean>, norm: String): Boolean {
        // 只要出现过任何一条未折叠的段，就不算"起音"了
        if (priorFiltered.any { !it }) return false
        return norm.length <= MAX_HEAD_CHARS
    }
}

/** 长段软封顶：满 200 字、且这一块已经明显安静下来，才强制落段，不硬切话 */
object SegmentCapGate {

    /** 单段字数上限 */
    const val MAX_SEG_CHARS = 200

    /** 判定"已安静"的峰值阈值（0..1 归一化幅度） */
    const val QUIET_PEAK = 0.02f

    fun shouldForceSplit(len: Int, chunkPeak: Float): Boolean =
        len >= MAX_SEG_CHARS && chunkPeak < QUIET_PEAK
}

package com.paoge.hearassist.selfcheck.semantic

/**
 * 语义线索引：把 engine 的三条语义线与块区间对上号。
 *
 * 为什么单独抽出来：FrontendPayload 里已经有一份 [区间归属] 的局部实现（linesInBlock），
 * 如果 UI 再抄一遍，两边迟早会漂——用户在某张卡上看到三条待办，导出的纪要里却是两条。
 * 归属规则只允许有一份，UI 与导出都从这里取。
 *
 * 归属依据是 segRange 的首尾闭区间（v0.3 的 seg_aligned 表示法），不是"块内 seg 列表"——
 * 那个列表只有首尾两个 id，中间是隐含覆盖的。
 */
object SemanticIndex {

    fun segNum(id: String): Int = id.filter { it.isDigit() }.toIntOrNull() ?: 0

    /** UI 与导出共用的统一视图：三类线长得不一样，但渲染/序列化的骨架一致 */
    sealed interface SemLine {
        val segId: String
        val text: String

        data class Act(
            override val segId: String,
            override val text: String,
            val owner: String,
            val deadline: String
        ) : SemLine

        data class Iss(override val segId: String, override val text: String) : SemLine

        data class Dec(override val segId: String, override val text: String) : SemLine
    }

    /** 落在某个块区间内的全部语义线，顺序固定：待办 → 问题 → 决议 */
    fun linesIn(out: SemanticEngine.Out, range: List<String>): List<SemLine> {
        if (range.isEmpty()) return emptyList()
        val from = segNum(range.first())
        val to = segNum(range.last())
        fun hit(id: String): Boolean = segNum(id) in from..to
        return buildList {
            out.actionItems.filter { hit(it.segId) }
                .forEach { add(SemLine.Act(it.segId, it.action, it.owner, it.deadline)) }
            out.issues.filter { hit(it.segId) }
                .forEach { add(SemLine.Iss(it.segId, it.statement)) }
            out.decisionItems.filter { hit(it.segId) }
                .forEach { add(SemLine.Dec(it.segId, it.conclusion)) }
        }
    }

    /** 块的 segRange。引擎只在 Block 上存首尾两 id，锁定块同理 */
    fun rangeOf(blockId: String, segRange: List<String>): List<String> = segRange.distinct()
}

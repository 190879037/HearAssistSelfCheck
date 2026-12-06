package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.semantic.FrontendPayload
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Seg
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 真实会议实录端到端（可多份）。
 *
 * 素材来源：《关于唐剑成长.docx》《你和全国的业务嘛…永康.docx》——
 * 一加 15 现场录的两场真会议，人工/ASR 转出的纯文字实录。
 *
 * 为什么要跑两份而不是一份：
 * 单份结果可能是"这份素材长得怪"。两场完全不同的会如果给出同一个形状的结论，
 * 那就不是素材问题，是引擎结构问题。
 *
 * 三条铁律：
 *   1. 素材没有时间轴，ts 一律 -1 → 前端层落 null（"时间未知"），不是 00:00
 *   2. 文本未脱敏，只在本地跑；导出后由 deid 脚本替换人名再出门
 *   3. 不参与 seek_maxdiff 断言——没有时间戳就没有 seek 可言
 */
class RealMeetingExportTest {

    private val seriesDir = File("P:/_zz_v03")
    private val outDir = File("build/real")

    /** 每份语料切出的 seg 与引擎产出，用于最后跨场对比 */
    private val summary = LinkedHashMap<String, String>()

    @Test
    fun `真实会议实录端到端提取`() {
        val tsvs = seriesDir.listFiles { f -> f.name.endsWith("_segs.tsv") }?.sorted()
        if (tsvs.isNullOrEmpty()) {
            println("[跳过] 找不到真实语料 $seriesDir")
            return
        }
        outDir.mkdirs()

        tsvs.forEach { tsv ->
            val name = tsv.name.removeSuffix("_segs.tsv")
            val segs = tsv.readLines()
                .filter { it.isNotBlank() }
                .map { line ->
                    val p = line.split("\t")
                    Seg(
                        id = p[0],
                        text = p[1],
                        conf = p[2].toDouble(),
                        startMs = p[3].toLong(),
                        endMs = p[4].toLong(),
                        acousticTag = null
                    )
                }
            assertTrue("$name 应当切出足够多的 seg", segs.size > 100)

            val out = SemanticEngine.run(segs)
            val json = FrontendPayload.build(name, out, segs, true)
            File(outDir, "$name.json").writeText(json)

            var pointCount = 0
            out.blocks.forEach { pointCount += it.points.size }
            out.lockedBlocks.forEach { pointCount += it.points.size }
            val maxBlock = out.blocks.maxOfOrNull { it.points.size } ?: 0

            summary[name] = "segs=${segs.size} blocks=${out.blocks.size} points=$pointCount " +
                "maxBlockPoints=$maxBlock pending=${out.pending.size} facts=${out.facts.size} " +
                "decisions=${out.decisions.size}"

            println(
                "[real-meeting:$name] segs=${segs.size} blocks=${out.blocks.size} " +
                    "points=$pointCount (最大块 $maxBlock 点) pending=${out.pending.size} " +
                    "subItems=${out.pending.sumOf { it.subItems.size }} " +
                    "facts=${out.facts.size} | v0.4 双轨: " +
                    "action=${out.actionItems.size} issue=${out.issues.size} decision=${out.decisionItems.size} " +
                    "unclear=${out.unclearItems.size}"
            )

            // 无时间轴素材：所有区间必须是 null，而不是 0
            assertTrue("$name 无时间锚点时 ts 必须是 null", json.contains("\"ts_start_ms\":null"))
            assertTrue("$name 绝不允许把未知时间写成 0", !json.contains("\"ts_start_ms\":0"))
            // 聚块塌缩回归：真实语料不许再塌成一块
            assertTrue("$name 坍缩成 ${out.blocks.size} 块，聚块逻辑又退化了", out.blocks.size >= 5)
        }

        println("[跨场合计] $summary")
    }
}

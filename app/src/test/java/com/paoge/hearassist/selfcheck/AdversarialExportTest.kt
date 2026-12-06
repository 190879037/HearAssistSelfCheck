package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Seg
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 把第 9 场反例喂给引擎，导出成红军权威校验器（verify_adversarial.py）能吃的样子。
 *
 * 反例语料先由 Python 转成 TSV（derived/adv_segs.tsv），Kotlin 只读，不在正则上纠缠。
 * 输出：build/adversarial_out/all.json = {"sessions":[...]}
 */
class AdversarialExportTest {

    private val tsv = File("../baseline/grey_army_v1/derived/adv_segs.tsv")
    private val outDir = File("build/adversarial_out")

    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    @Test
    fun `导出反例的引擎输出`() {
        assertTrue("缺反例对照表: ${tsv.absolutePath}", tsv.exists())
        outDir.mkdirs()

        val rows = tsv.readLines().filter { it.isNotBlank() }.map { it.split("\t") }
        val sessions = rows.map { it[0] }.distinct()

        val sb = StringBuilder("{\"sessions\":[")
        var count = 0

        sessions.forEach { sid ->
            val group = rows.filter { it[0] == sid }
            val segs = group.map {
                Seg(
                    id = it[1], text = it[5], conf = it[4].toDouble(),
                    startMs = it[2].toLong(), endMs = it[3].toLong()
                )
            }
            val out = SemanticEngine.run(segs)

            val segJson = segs.joinToString(",") { s ->
                val terms = SemanticEngine.WHITELIST.filter { s.text.contains(it) }.joinToString(",") { q(it) }
                "{\"seg_id\":${q(s.id)},\"raw\":${q(s.text)},\"confidence\":${s.conf}," +
                    "\"ts_start_ms\":${s.startMs},\"ts_end_ms\":${s.endMs}," +
                    "\"protected_terms\":[$terms]}"
            }

            // 一章对一块。若该块涉及跨语义 seg，则按章节语义展开成多章，各章都声明 overlap
            // 前提句双挂：条件句引用的前一句要被两章共同声明（契约要求显式）
            val prem = SemanticEngine.premiseOverlaps(out.blocks) { id ->
                segs.firstOrNull { it.id == id }?.text ?: ""
            }
            var chIdx = 0
            val chapList = ArrayList<String>()
            out.blocks.forEach { b ->
                val overlapHere = (b.segRange.filter { it in out.overlapSegs } + (prem[b.id] ?: emptyList())).distinct()
                val tags = SemanticEngine.chapterTagsOf(b.tags).ifEmpty { listOf("misc") }
                tags.forEach { tg ->
                    chIdx++
                    chapList.add(
                        "{\"chapter_id\":\"ch_${chIdx.toString().padStart(2, '0')}\"," +
                            "\"semantic_tag\":${q(tg)}," +
                            "\"seg_range\":[${b.segRange.first().let { q(it) }},${b.segRange.last().let { q(it) }}]," +
                            "\"boundary_policy\":\"seg_aligned\"," +
                            "\"overlap_segs\":[${overlapHere.joinToString(",") { q(it) }}]}"
                    )
                }
            }
            val chapJson = chapList.joinToString(",")

            val blkJson = out.blocks.joinToString(",") { b ->
                val text = segs.filter { it.id in b.segRange }.joinToString("；") { it.text }
                "{\"block_id\":${q(b.id)},\"primitive_type\":${q(b.figure)}," +
                    "\"source_seg\":[${b.segRange.distinct().joinToString(",") { q(it) }}]," +
                    "\"valid_points\":${b.validPoints},\"data\":{\"text\":${q(text)}}}"
            }

            val uncObj = out.unclearPool.joinToString(",") { "{\"seg_id\":${q(it)}}" }
            val uncIds = out.unclearPool.joinToString(",") { q(it) }

            if (count > 0) sb.append(',')
            sb.append("{\"session_id\":${q(sid)},\"schema_version\":\"0.1\",")
            sb.append("\"segments\":[$segJson],\"chapters\":[$chapJson],\"blocks\":[$blkJson],")
            sb.append("\"unclear_pool\":[$uncObj],\"unclear_pool_seg_ids\":[$uncIds]}")
            count++
        }
        sb.append("]}")

        val f = File(outDir, "all.json")
        f.writeText(sb.toString())
        println("[ADV-EXPORT] sessions=$count -> ${f.absolutePath}")
        assertTrue("应导出 3 条有语料的反例，实际 $count", count == 3)
    }
}





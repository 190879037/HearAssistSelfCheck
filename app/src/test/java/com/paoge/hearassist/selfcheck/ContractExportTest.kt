package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Seg
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 把引擎输出导成契约 v0.1 的 JSON，落盘给红军脚本用。
 *
 * 为什么需要这一层：我方引擎是 Kotlin，红军巡检是 Python。跨语言对接不能靠贴代码，
 * 只能靠一份双方都认的文件。这份文件就是接口。
 *
 * 输出：app/build/semantic_out/{session_id}.json
 * 结构严格对齐 golden：segments / blocks 都是 **数组**，unclear 用 unclear_pool_seg_ids。
 */
class ContractExportTest {

    private val base = File("../baseline/grey_army_v1/derived")
    private val outDir = File("build/semantic_out")

    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    @Test
    fun `导出8场v0_1契约JSON`() {
        val rows = File(base, "corpus_segs.tsv").readLines().filter { it.isNotBlank() }.map { it.split("\t") }
        outDir.mkdirs()

        val sessions = rows.map { it[0] }.distinct().sorted()
        sessions.forEach { sid ->
            val raw = rows.filter { it[0] == sid }
            val segs = raw.map {
                Seg(
                    id = it[1], text = it[3], conf = it[2].toDouble(),
                    startMs = it.getOrNull(4)?.toLongOrNull() ?: 0L,
                    endMs = it.getOrNull(5)?.toLongOrNull() ?: 0L
                )
            }
            val out = SemanticEngine.run(segs)

            val segJson = segs.joinToString(",") { s ->
                val terms = SemanticEngine.WHITELIST.filter { s.text.contains(it) }.joinToString(",") { q(it) }
                "{\"seg_id\":${q(s.id)},\"raw\":${q(s.text)},\"confidence\":${s.conf}," +
                    "\"ts_start_ms\":${s.startMs},\"ts_end_ms\":${s.endMs}," +
                    "\"protected_terms\":[$terms]}"
            }

            // 一章对一块；单句跨语义时按章节语义展开成多章，各章都声明 overlap（契约 v0.1 口径）
            // 前提句双挂：条件句引用的前一句要被两章共同声明（契约要求显式）
            val prem = SemanticEngine.premiseOverlaps(out.blocks) { id ->
                segs.firstOrNull { it.id == id }?.text ?: ""
            }
            var chIdx = 0
            val chapList = ArrayList<String>()
            out.blocks.forEach { b ->
                val range = b.segRange.distinct()
                val overlapHere = (range.filter { it in out.overlapSegs } + (prem[b.id] ?: emptyList())).distinct()
                val tags = SemanticEngine.chapterTagsOf(b.tags).ifEmpty { listOf("misc") }
                tags.forEach { tg ->
                    chIdx++
                    chapList.add(
                        "{\"chapter_id\":\"ch_${chIdx.toString().padStart(2, '0')}\"," +
                            "\"semantic_tag\":${q(tg)}," +
                            "\"seg_range\":[${q(range.first())},${q(range.last())}]," +
                            "\"boundary_policy\":\"seg_aligned\"," +
                            "\"overlap_segs\":[${overlapHere.joinToString(",") { q(it) }}]}"
                    )
                }
            }
            val chapJson = chapList.joinToString(",")

            val blkJson = out.blocks.joinToString(",") { b ->
                "{\"block_id\":${q(b.id)},\"primitive_type\":${q(b.figure)}," +
                    "\"source_seg\":[${b.segRange.distinct().joinToString(",") { q(it) }}]," +
                    "\"valid_points\":${b.validPoints}," +
                    "\"tags\":[${b.tags.joinToString(",") { q(it) }}]}"
            }

            val uncJson = out.unclearPool.joinToString(",") { q(it) }
            val uncObj = out.unclearPool.joinToString(",") { "{\"seg_id\":${q(it)}}" }
            val tvJson = out.termViolations.joinToString(",") {
                "{\"seg\":${q(it.segId)},\"expected\":${q(it.expected)},\"found\":${q(it.found)}}"
            }

            val json = "{\"session_id\":${q(sid)},\"schema_version\":\"0.1\"," +
                "\"segments\":[$segJson],\"chapters\":[$chapJson],\"blocks\":[$blkJson]," +
                "\"unclear_pool\":[$uncObj],\"unclear_pool_seg_ids\":[$uncJson]," +
                "\"term_violations\":[$tvJson]}"

            File(outDir, "$sid.json").writeText(json)
        }

        val files = outDir.listFiles { f -> f.name.endsWith(".json") }?.size ?: 0
        println("[EXPORT] sessions=$files dir=${outDir.absolutePath}")
        assertTrue("导出数量应为 8，实际 $files", files == 8)
    }
}




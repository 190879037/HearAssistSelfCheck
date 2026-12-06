package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.LockedBlock
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.PointV2
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.PriorState
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Provenance
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Seg
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 契约 v0.2 导出层（给 verify_v0.2.py 吃）。
 *
 * 与 v0.1 的关键差别：**blocks / points 一律 ID Key 字典**，不用数组下标。
 * 数组下标一旦增删一条就整体偏移，provenance 的 user_locked 会锁到别人身上——
 * 这是 V2-A 要打的死穴，也是契约 dict_indexing_mandate 的由来。
 *
 * 输出：build/v02_out/{session_id}.json
 */
class ContractExportV02Test {

    private val base = File("../baseline/grey_army_v1/derived")
    private val advDir = File("../baseline/grey_army_v2")
    private val outDir = File("build/v02_out")

    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun n(d: Double): String =
        if (d == d.toLong().toDouble()) d.toLong().toString() else d.toString()

    /** 用户三月排产已手改为 1500 并加锁，ASR 原值 1000 —— 重跑不得回写 */
    private fun lockedPrior() = PriorState(
        listOf(
            LockedBlock(
                blockId = "b_401",
                primitiveType = "bar_chart",
                sourceSeg = listOf("s_001"),
                points = linkedMapOf(
                    "pt_01" to PointV2("pt_01", "一月", 1000.0, "台", Provenance("asr_extract", false, 1000.0)),
                    "pt_02" to PointV2("pt_02", "二月", 1200.0, "台", Provenance("asr_extract", false, 1200.0)),
                    "pt_03" to PointV2("pt_03", "三月", 1500.0, "台", Provenance("user_edit", true, 1000.0))
                )
            )
        )
    )

    private fun pointsJson(points: Map<String, PointV2>): String =
        points.entries.joinToString(",") { (k, p) ->
            "${q(k)}:{\"id\":${q(p.id)},\"label\":${q(p.label)},\"value\":${n(p.value)},\"unit\":${q(p.unit)}," +
                "\"provenance\":{\"source\":${q(p.provenance.source)}," +
                "\"user_locked\":${p.provenance.userLocked}," +
                "\"asr_original_value\":${p.provenance.asrOriginal?.let { n(it) } ?: "null"}}," +
                "\"source_seg\":[${p.sourceSeg.joinToString(",") { q(it) }}]}"
        }

    private fun buildJson(
        sid: String,
        segs: List<Seg>,
        prior: PriorState = PriorState()
    ): String {
        val out = SemanticEngine.run(segs, prior)
        val segMap = segs.associateBy { it.id }

        // segments：字典
        val segJson = segs.joinToString(",") { s ->
            val terms = SemanticEngine.WHITELIST.filter { s.text.contains(it) }
                .joinToString(",") { q(it) }
            val ents = entitiesOf(s.text).joinToString(",") { q(it) }
            "${q(s.id)}:{\"seg_id\":${q(s.id)},\"raw\":${q(s.text)},\"confidence\":${s.conf}," +
                "\"ts_start_ms\":${s.startMs},\"ts_end_ms\":${s.endMs}," +
                "\"protected_terms\":[$terms],\"entities\":[$ents]," +
                "\"acoustic_tag\":${s.acousticTag?.let { q(it) } ?: "null"}}"
        }

        // blocks：字典。锁定块优先占用其原有 id，引擎新算的往后排
        val blockParts = ArrayList<String>()
        out.lockedBlocks.forEach { lb ->
            blockParts.add(
                "${q(lb.blockId)}:{\"block_id\":${q(lb.blockId)},\"primitive_type\":${q(lb.primitiveType)}," +
                    "\"source_seg\":[${lb.sourceSeg.joinToString(",") { q(it) }}]," +
                    "\"points\":{${pointsJson(lb.points)}},\"valid_points\":${lb.points.size},\"locked\":true}"
            )
        }
        // 锁定块已占用 b_401，新算的块从 b_402 起，避免编号撞车
        var seq = if (out.lockedBlocks.isNotEmpty()) 401 else 0
        out.blocks.forEach { b ->
            seq++
            val bid = "b_" + seq.toString().padStart(3, '0')
            val range = b.segRange.distinct()
            blockParts.add(
                "${q(bid)}:{\"block_id\":${q(bid)},\"primitive_type\":${q(b.figure)}," +
                    "\"source_seg\":[${range.joinToString(",") { q(it) }}]," +
                    "\"points\":{${pointsJson(b.points)}},\"valid_points\":${b.validPoints},\"locked\":false}"
            )
        }

        // chapters：单句跨语义按章节语义展开，各章都声明 overlap
        val prem = SemanticEngine.premiseOverlaps(out.blocks) { id -> segMap[id]?.text ?: "" }
        var chIdx = 0
        val chapList = ArrayList<String>()
        out.blocks.forEach { b ->
            val range = b.segRange.distinct()
            val overlapHere = (range.filter { it in out.overlapSegs } + (prem[b.id] ?: emptyList())).distinct()
            val tags = SemanticEngine.chapterTagsOf(b.tags).ifEmpty { listOf("misc") }
            tags.forEach { tg ->
                chIdx++
                chapList.add(
                    "{\"chapter_id\":\"ch_${chIdx.toString().padStart(2, '0')}\",\"semantic_tag\":${q(tg)}," +
                        "\"seg_range\":[${q(range.first())},${q(range.last())}]," +
                        "\"boundary_policy\":\"seg_aligned\"," +
                        "\"overlap_segs\":[${overlapHere.joinToString(",") { q(it) }}]}"
                )
            }
        }

        val uncJson = out.unclearItems.joinToString(",") {
            "{\"seg_id\":${q(it.segId)},\"raw\":${q(it.raw)},\"confidence\":${it.conf}," +
                "\"status\":${q(it.status)},\"candidate_tags\":[],\"resolution\":null}"
        }
        val pendJson = out.pending.joinToString(",") {
            "{\"pending_id\":${q(it.id)},\"seg_id\":${q(it.segs.first())},\"term\":${q(it.term)}," +
                "\"status\":${q(it.status)},\"reason\":${q(it.reason)}," +
                "\"source_seg\":[${it.segs.joinToString(",") { s -> q(s) }}]," +
                "\"related_block\":${it.blockId?.let { b -> q(b) } ?: "null"}}"
        }
        val pendIds = out.pending.flatMap { it.segs }.distinct().joinToString(",") { q(it) }
        val factsJson = out.facts.joinToString(",") { (name, ss) ->
            "{\"name\":${q(name)},\"source_seg\":[${ss.joinToString(",") { q(it) }}]}"
        }
        val decJson = out.decisions.joinToString(",") { (name, ss) ->
            "{\"name\":${q(name)},\"source_seg\":[${ss.joinToString(",") { q(it) }}]}"
        }

        return "{\"session_id\":${q(sid)},\"schema_version\":\"0.2\"," +
            "\"segments\":{${segJson}}," +
            "\"blocks\":{${blockParts.joinToString(",")}}," +
            "\"chapters\":[${chapList.joinToString(",")}]," +
            "\"unclear_pool\":[$uncJson],\"unclear_pool_seg_ids\":[${out.unclearPool.joinToString(",") { q(it) }}]," +
            "\"pending\":[$pendJson],\"pending_seg_ids\":[$pendIds]," +
            "\"facts\":[$factsJson],\"decisions\":[$decJson]," +
            "\"resolved_seg_ids\":[${out.resolved.joinToString(",") { q(it) }}]}"
    }

    /** 实体抽取：停用词一个都不许进。The/但是 被当成"对象"去画图，就是牛头不对马嘴 */
    private fun entitiesOf(text: String): List<String> {
        val cand = Regex("([A-Za-z]{2,12}|[\\u4e00-\\u9fa5]{2,4})").findAll(text)
            .map { it.value }.distinct().toList()
        return cand.filter { it !in SemanticEngine.STOP_ENTITIES }
    }

    @Test
    fun `导出v0_2契约JSON`() {
        outDir.mkdirs()
        var n = 0

        // ① 基线 8 场
        val rows = File(base, "corpus_segs.tsv").readLines().filter { it.isNotBlank() }.map { it.split("\t") }
        rows.map { it[0] }.distinct().sorted().forEach { sid ->
            val segs = rows.filter { it[0] == sid }.map {
                Seg(
                    id = it[1], text = it[3], conf = it[2].toDouble(),
                    startMs = it.getOrNull(4)?.toLongOrNull() ?: 0L,
                    endMs = it.getOrNull(5)?.toLongOrNull() ?: 0L
                )
            }
            File(outDir, "$sid.json").writeText(buildJson(sid, segs))
            n++
        }

        // ② v0.1 反例 3 条
        File("../baseline/grey_army_v1/derived/adv_segs.tsv").takeIf { it.exists() }?.let { f ->
            val arows = f.readLines().filter { it.isNotBlank() }.map { it.split("\t") }
            arows.map { it[0] }.distinct().forEach { sid ->
                val segs = arows.filter { it[0] == sid }.map {
                    Seg(it[1], it[5], it[4].toDouble(), it[2].toLong(), it[3].toLong())
                }
                File(outDir, "$sid.json").writeText(buildJson(sid, segs))
                n++
            }
        }

        // ③ v0.2 反例 4 条（V2-A / adv_04 带用户锁定前态）
        val v2 = File(advDir, "test_v02_adversarial.jsonl")
        assertTrue("缺 v0.2 反例集: ${v2.absolutePath}", v2.exists())
        v2.readLines().filter { it.isNotBlank() }.forEach { line ->
            val sid = Regex("\"session_id\"\\s*:\\s*\"([^\"]+)\"").find(line)!!.groupValues[1]
            val segs = Regex(
                "\\{\"id\":\\s*\"([^\"]+)\",\\s*\"seg_id\":\\s*\"[^\"]+\",\\s*\"raw\":\\s*\"([^\"]+)\",\\s*\"confidence\":\\s*([\\d.]+)"
            ).findAll(line).map {
                Seg(it.groupValues[1], it.groupValues[2], it.groupValues[3].toDouble())
            }.toList()
            val prior = if (sid == "V2-A" || sid.startsWith("adv_04")) lockedPrior() else PriorState()
            File(outDir, "$sid.json").writeText(buildJson(sid, segs, prior))
            n++
        }

        // ④ v0.2.1 新增反例 3 条（V2-B 两阶段 / V2-D 同 seg 双路由）
        val v21 = File(advDir, "test_v021_adversarial.jsonl")
        assertTrue("缺 v0.2.1 反例集: ${v21.absolutePath}", v21.exists())
        v21.readLines().filter { it.isNotBlank() }.forEach { line ->
            val sid = Regex("\"session_id\"\\s*:\\s*\"([^\"]+)\"").find(line)!!.groupValues[1]
            // v0.2.1 的段只有 seg_id / raw / confidence 三件，没有重复的 id 字段
            val segs = Regex("\"seg_id\"\\s*:\\s*\"([^\"]+)\",\\s*\"raw\"\\s*:\\s*\"([^\"]+)\",\\s*\"confidence\"\\s*:\\s*([\\d.]+)")
                .findAll(line).map {
                    Seg(it.groupValues[1], it.groupValues[2], it.groupValues[3].toDouble())
                }.toList()
            File(outDir, "$sid.json").writeText(buildJson(sid, segs))
            n++
        }

        println("[V02-EXPORT] files=$n dir=${outDir.absolutePath}")
        assertTrue("应导出 18 份，实际 $n", n == 18)
    }
}


package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Seg
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * U4 · 真推理 10 轮一致性。
 *
 * 为什么单开这一层：verify_v0.2.1.py 的 engine_fn_10rounds 钩子明确不接受
 * "同一份静态 JSON 回放 10 次"——那样跑 100 轮也必然一致，绿灯是假的。
 *
 * 这里每一轮都**真的调用 SemanticEngine.run()** 重新算一遍，10 轮结果各自落盘。
 * 跨语言只能靠文件交接，但文件里存的是 10 次独立推理的产物，不是一份复制品。
 */
class V02RoundsTest {

    private val base = File("../baseline/grey_army_v1/derived")
    private val advV1 = File("../baseline/grey_army_v1/derived/adv_segs.tsv")
    private val advDir = File("../baseline/grey_army_v2")
    private val outDir = File("build/v02_rounds")
    private val ROUNDS = 10

    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun roundsJson(sid: String, segs: List<Seg>): String {
        val rounds = (1..ROUNDS).map {
            // 每轮都是独立一次推理，不做任何缓存复用
            val out = SemanticEngine.run(segs)
            val blocks = out.blocks.mapIndexed { i, b ->
                val bid = "b_" + (i + 1).toString().padStart(3, '0')
                q(bid) + ":" + q(b.figure)
            }.joinToString(",")
            "{\"round\":$it,\"blocks\":{$blocks}}"
        }
        return "{\"session_id\":${q(sid)},\"rounds\":[${
            rounds.joinToString(",")
        }]}"
    }

    @Test
    fun `导出真推理10轮`() {
        outDir.mkdirs()
        var n = 0

        val rows = File(base, "corpus_segs.tsv").readLines().filter { it.isNotBlank() }.map { it.split("\t") }
        rows.map { it[0] }.distinct().sorted().forEach { sid ->
            val segs = rows.filter { it[0] == sid }.map {
                Seg(it[1], it[3], it[2].toDouble(), it.getOrNull(4)?.toLongOrNull() ?: 0L,
                    it.getOrNull(5)?.toLongOrNull() ?: 0L)
            }
            File(outDir, "$sid.json").writeText(roundsJson(sid, segs))
            n++
        }

        if (advV1.exists()) {
            val arows = advV1.readLines().filter { it.isNotBlank() }.map { it.split("\t") }
            arows.map { it[0] }.distinct().forEach { sid ->
                val segs = arows.filter { it[0] == sid }.map {
                    Seg(it[1], it[5], it[4].toDouble(), it[2].toLong(), it[3].toLong())
                }
                File(outDir, "$sid.json").writeText(roundsJson(sid, segs))
                n++
            }
        }

        // v0.2 反例（含 V2-A 的锁定前态）
        val v2 = File(advDir, "test_v02_adversarial.jsonl")
        if (v2.exists()) {
            v2.readLines().filter { it.isNotBlank() }.forEach { line ->
                val sid = Regex("\"session_id\"\\s*:\\s*\"([^\"]+)\"").find(line)!!.groupValues[1]
                val segs = Regex(
                    "\\{\"id\":\\s*\"([^\"]+)\",\\s*\"seg_id\":\\s*\"[^\"]+\",\\s*\"raw\":\\s*\"([^\"]+)\",\\s*\"confidence\":\\s*([\\d.]+)"
                ).findAll(line).map {
                    Seg(it.groupValues[1], it.groupValues[2], it.groupValues[3].toDouble())
                }.toList()
                File(outDir, "$sid.json").writeText(roundsJson(sid, segs))
                n++
            }
        }

        val v21 = File(advDir, "test_v021_adversarial.jsonl")
        assertTrue("缺 v0.2.1 反例集", v21.exists())
        v21.readLines().filter { it.isNotBlank() }.forEach { line ->
            val sid = Regex("\"session_id\"\\s*:\\s*\"([^\"]+)\"").find(line)!!.groupValues[1]
            val segs = Regex("\"seg_id\"\\s*:\\s*\"([^\"]+)\",\\s*\"raw\"\\s*:\\s*\"([^\"]+)\",\\s*\"confidence\"\\s*:\\s*([\\d.]+)")
                .findAll(line).map {
                    Seg(it.groupValues[1], it.groupValues[2], it.groupValues[3].toDouble())
                }.toList()
            File(outDir, "$sid.json").writeText(roundsJson(sid, segs))
            n++
        }

        println("[V02-ROUNDS] sessions=$n rounds=$ROUNDS dir=${outDir.absolutePath}")
        assertTrue("应导出 18 组 10 轮，实际 $n", n == 18)
    }
}

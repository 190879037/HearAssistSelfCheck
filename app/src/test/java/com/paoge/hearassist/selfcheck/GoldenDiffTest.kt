package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Seg
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 在蓝军冻结的 grey_army_v1 上做全量回归 Diff。
 *
 * 只读基线，不修改；派生对照表在 baseline/grey_army_v1/derived/（由 golden 转出）。
 * 输出报告：app/build/diff_report.txt
 */
class GoldenDiffTest {

    private val base = File("../baseline/grey_army_v1/derived")

    private fun rows(f: File): List<List<String>> =
        f.readLines().filter { it.isNotBlank() }.map { it.split("\t") }

    @Test
    fun `8场对照 输出Diff报告`() {
        assertTrue("缺少派生对照表: ${base.absolutePath}", base.exists())

        val segRows = rows(File(base, "corpus_segs.tsv"))
        val expRows = rows(File(base, "corpus_expect.tsv"))
        val uncRows = rows(File(base, "corpus_unclear.tsv"))

        val sessions = segRows.map { it[0] }.distinct().sorted()
        val report = StringBuilder()
        var totalBlocks = 0
        var hit = 0

        report.appendLine("grey_army_v1 回归 Diff —— SemanticEngine v0.1")
        report.appendLine("=".repeat(72))

        for (sid in sessions) {
            val segs = segRows.filter { it[0] == sid }.map {
                Seg(id = it[1], text = it[3], conf = it[2].toDouble())
            }
            val expected = expRows.filter { it[0] == sid }.map { it[2] }
            val expectUnclear = uncRows.filter { it[0] == sid }.map { it[1] }

            val out = SemanticEngine.run(segs)
            val actual = out.blocks.map { it.figure }
            val actualUnclear = out.unclearPool

            report.appendLine()
            report.appendLine("[$sid]  seg=${segs.size}  期望块=${expected.size}  实出块=${actual.size}")
            report.appendLine("  期望 : ${expected.joinToString(" | ")}")
            report.appendLine("  实际 : ${actual.joinToString(" | ")}")

            expected.forEachIndexed { i, e ->
                totalBlocks++
                val a = actual.getOrNull(i)
                if (a == e) hit++
                val flag = if (a == e) "✓" else "✗"
                val why = when {
                    a == null -> "块数不足（实出 ${actual.size}）"
                    a != e -> "图元不符：$e → $a"
                    else -> "一致"
                }
                report.appendLine("    $flag b_${(i + 1).toString().padStart(3, '0')}  $why")
            }
            if (actual.size > expected.size) {
                report.appendLine("    ! 多出 ${actual.size - expected.size} 块：${actual.drop(expected.size).joinToString(" | ")}")
            }

            val uncOk = actualUnclear.toSet() == expectUnclear.toSet()
            report.appendLine("  ${if (uncOk) "✓" else "✗"} unclear_pool  期望=$expectUnclear  实际=$actualUnclear")
            if (out.termViolations.isNotEmpty()) {
                report.appendLine("  ! 术语违约：${out.termViolations.joinToString { "${it.expected}←${it.found}" }}")
            }
        }

        val rate = if (totalBlocks == 0) 0.0 else hit * 100.0 / totalBlocks
        report.appendLine()
        report.appendLine("=".repeat(72))
        report.appendLine("图元命中：$hit / $totalBlocks = ${"%.1f".format(rate)}%")

        val outFile = File("build/diff_report.txt")
        outFile.parentFile.mkdirs()
        outFile.writeText(report.toString())
        println(report)
        assertTrue("报告未生成", outFile.exists())
    }
}

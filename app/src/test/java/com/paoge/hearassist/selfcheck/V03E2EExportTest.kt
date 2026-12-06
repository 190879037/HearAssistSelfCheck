package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.semantic.FrontendPayload
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.LockedBlock
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.PointV2
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.PriorState
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Provenance
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Seg
import org.junit.Test
import java.io.File

/**
 * v0.3 端到端场景导出。
 *
 * verify_v0.3.py 的 SUITE 是**一次性全量断言**：喂进去的那份输出必须同时满足
 * point_uid / mixed / sub_items / privacy / seek / U1 / U2 / U3。
 * 所以这里把四段互不干扰的场景各导一份，由 run_v03.py 合并成一个对象送检。
 *
 * 为什么不硬凑成一个大 session：s_401 的"三月一千"和 s_701 的"四月一千八"凑一起，
 * 图元会重新聚块，b_401 的 uid 就不稳了。分开导、事后并，才是可控的。
 */
class V03E2EExportTest {

    private val outDir = File("build/v03_e2e")

    /** A · U1 字段级逐点合并：用户锁了三月 1500，四月 1800 必须还能并进来 */
    @Test
    fun `A_u1逐点合并`() {
        val prior = PriorState(
            lockedBlocks = listOf(
                LockedBlock(
                    blockId = "b_401",
                    primitiveType = "bar_chart",
                    sourceSeg = listOf("s_401"),
                    points = linkedMapOf(
                        "pt_01" to PointV2("pt_01", "一月", 1000.0, "台", Provenance("asr_extract", false, 1000.0), listOf("s_401"), "b_401#pt_01"),
                        "pt_02" to PointV2("pt_02", "二月", 1200.0, "台", Provenance("asr_extract", false, 1200.0), listOf("s_401"), "b_401#pt_02"),
                        "pt_03" to PointV2("pt_03", "三月", 1500.0, "台", Provenance("user_edit", true, 1000.0), listOf("s_401"), "b_401#pt_03")
                    )
                )
            )
        )
        val segs = listOf(
            Seg("s_401", "一月一千台，二月一千二，三月一千台的量。", 0.95, 0, 6_000, "near_field_left"),
            Seg("s_402", "四月加到一千八百台。", 0.95, 6_000, 9_000, "near_field_right")
        )
        val out = SemanticEngine.run(segs, prior)
        write("u1", FrontendPayload.build("u1", out, segs, true))
    }

    /** B · U2 两阶段出池：MOQ 已定 → 出池、落 facts 且带值 */
    @Test
    fun `B_u2出池落facts`() {
        val segs = listOf(
            Seg("s_501", "MOQ 定了，两千起。", 0.95, 0, 3_000, "near_field_left"),
            Seg("s_502", "交期可能延到五十天，待确认。", 0.88, 3_000, 7_000, "near_field_left")
        )
        val out = SemanticEngine.run(segs)
        write("u2", FrontendPayload.build("u2", out, segs, true))
    }

    /** C · U3 同 seg 双路由：s_701 一句话里既有确定值又有悬案 */
    @Test
    fun `C_u3双路由`() {
        val segs = listOf(
            Seg("s_701", "四月我们按一千八百台备料，MOQ 还没定。", 0.92, 0, 12_000, "near_field_left")
        )
        val out = SemanticEngine.run(segs)
        write("u3", FrontendPayload.build("u3", out, segs, true))
    }

    /** D · 声场聚合：跨左右两路 → mixed；单路 → 该值 */
    @Test
    fun `D_声场mixed`() {
        val segs = listOf(
            Seg("s_801", "力神报五十八块。", 0.95, 0, 2_000, "near_field_left"),
            Seg("s_802", "天鹏报五十二块。", 0.94, 2_000, 4_000, "near_field_right")
        )
        val out = SemanticEngine.run(segs)
        write("mixed", FrontendPayload.build("mixed", out, segs, true))
    }

    private fun write(name: String, json: String) {
        outDir.mkdirs()
        File(outDir, "$name.json").writeText(json)
        println("[v0.3-e2e] $name.json ${json.length} 字符")
    }
}

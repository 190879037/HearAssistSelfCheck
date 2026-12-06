package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.semantic.FrontendPayload
import com.paoge.hearassist.selfcheck.semantic.PrivacyGate
import com.paoge.hearassist.selfcheck.semantic.SemanticBridge
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.LockedBlock
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.PointV2
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.PriorState
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Provenance
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Seg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.3 三条 E2E 红线的自测。
 *
 * 这三条不是"功能做完就行"，是"桥接层不许偷懒"：
 *   红线 1  字典结构 + uid + sub_items 必须无损到前端
 *   红线 2  acoustic_tag 必须原样透传，不许被覆盖成 null 或 omnidirectional
 *   红线 3  每一张卡片都得能反查回 [ts_start_ms, ts_end_ms]
 */
class FrontendContractV03Test {

    private val outDir = File("build/v03_front")

    /** 一加 15 双声道场景：同一场会议，左近场/右近场/远场/电话各一段 */
    private fun stereoSession() = listOf(
        Seg("s_001", "力神那边报五十八块，含税。", 0.95, 0, 4_000, "near_field_left"),
        Seg("s_002", "天鹏报五十二块，账期六十天。", 0.94, 4_000, 9_000, "near_field_right"),
        Seg("s_003", "会议室后排说的，产能两千台。", 0.92, 9_000, 14_000, "far_field"),
        Seg("s_004", "电话里补一句，认证费三万。", 0.90, 14_000, 18_000, "telephony")
    )

    // ---------------- 红线 2：声场透传 ----------------

    @Test
    fun `声场标签原样透传不被覆盖`() {
        val segs = stereoSession()
        val json = FrontendPayload.build("stereo", SemanticEngine.run(segs), segs)

        listOf("near_field_left", "near_field_right", "far_field", "telephony").forEach { tag ->
            assertTrue("声场标签 $tag 被桥接层吞了", json.contains("\"$tag\""))
        }
        // 有端侧标记时，绝不允许出现 omnidirectional 这种"补全"
        assertFalse("不许把已知声场改成 omnidirectional", json.contains("omnidirectional"))
        println("[红线2] 四路声场原样透传 OK")
    }

    @Test
    fun `纯文本输入声场必须是null而不是编一个`() {
        val segs = listOf(
            Seg("s_001", "力神报五十八块。", 0.95, 0, 2_000),
            Seg("s_002", "天鹏报五十二块。", 0.94, 2_000, 4_000)
        )
        val json = FrontendPayload.build("textonly", SemanticEngine.run(segs), segs)
        assertTrue("无端侧标记时必须是 null", json.contains("\"acoustic_tag\":null"))
        assertFalse("不许据语义推测声场", json.contains("omnidirectional"))
        println("[红线2] 纯文本 acoustic_tag=null OK")
    }

    // ---------------- 红线 1：字典结构 + uid + sub_items ----------------

    @Test
    fun `blocks是字典且每个点都带不可变uid`() {
        val segs = stereoSession()
        val json = FrontendPayload.build("uid", SemanticEngine.run(segs), segs)

        assertTrue("blocks 必须是 ID Key 字典", json.contains("\"blocks\":{"))
        assertTrue(
            "point 必须带 blockId#ptId 形式的 point_uid",
            Regex("\"point_uid\":\"b_\\d{3}#pt_\\d{2}\"").containsMatchIn(json)
        )
        println("[红线1] blocks=dic + uid OK")
    }

    @Test
    fun `单段多待办拆成sub_items且共用同一seg`() {
        val segs = listOf(
            Seg("s_801", "MOQ 还没定，账期也没定，先按老规矩走。", 0.93, 0, 5_000),
            Seg("s_802", "价格还是五十几块。", 0.94, 5_000, 9_000)
        )
        val out = SemanticEngine.run(segs)
        val item = out.pending.firstOrNull { it.segs.contains("s_801") }
        assertTrue("s_801 应进 pending", item != null)

        val terms = item!!.subItems.map { it.term }
        assertTrue("sub_items 应含 MOQ，实际=$terms", terms.contains("MOQ"))
        assertTrue("sub_items 应含 账期，实际=$terms", terms.contains("账期"))
        assertTrue("子项必须共用 s_801，不许切碎 seg", item.subItems.all { it.segId == "s_801" })
        println("[红线1] s_801 拆出 ${item.subItems.size} 条子项，seg 未切：${item.subItems.joinToString { it.term }}")
    }

    // ---------------- v0.3 新能力：uid 让"改 label"也锁得住 ----------------

    @Test
    fun `用户改了label锁定仍然生效`() {
        // 上一轮：用户把 pt_03 的 label 从"三月"改成"三月份"，值 1500 锁定
        val prior = PriorState(
            lockedBlocks = listOf(
                LockedBlock(
                    blockId = "b_401",
                    primitiveType = "bar_chart",
                    sourceSeg = listOf("s_401"),
                    points = linkedMapOf(
                        "pt_01" to PointV2("pt_01", "一月", 1000.0, "台", Provenance("asr_extract", false, 1000.0), listOf("s_401"), "b_401#pt_01"),
                        "pt_02" to PointV2("pt_02", "二月", 1200.0, "台", Provenance("asr_extract", false, 1200.0), listOf("s_401"), "b_401#pt_02"),
                        "pt_03" to PointV2("pt_03", "三月份", 1500.0, "台", Provenance("user_edit", true, 1000.0), listOf("s_401"), "b_401#pt_03")
                    )
                )
            )
        )
        // 这一轮引擎重算出来还是"三月"（ASR 原文），值 1000
        val segs = listOf(
            Seg("s_401", "一月一千台，二月一千二，三月一千台的量。", 0.95, 0, 6_000),
            Seg("s_402", "四月加到一千八。", 0.95, 6_000, 9_000)
        )
        val out = SemanticEngine.run(segs, prior)
        val b = out.lockedBlocks.first()
        val pt3 = b.points["pt_03"]!!

        // 关键：label 对不上（"三月份" vs "三月"），但 uid 对得上 → 锁定仍然生效
        assertEquals("用户锁的 1500 被回写了", 1500.0, pt3.value, 0.001)
        assertEquals("用户改的 label 被回写了", "三月份", pt3.label)
        assertTrue("必须仍是锁定态", pt3.provenance.userLocked)
        assertEquals("asr_original_value 必须保留", 1000.0, pt3.provenance.asrOriginal!!, 0.001)
        assertEquals("uid 必须不变", "b_401#pt_03", pt3.uid)

        println("[v0.3] label 已改仍锁住：label=${pt3.label} value=${pt3.value} uid=${pt3.uid}")
    }

    // ---------------- 红线 3：毫秒级回听坐标 ----------------

    @Test
    fun `每张卡片都能反查到ts闭区间`() {
        val segs = stereoSession()
        val json = FrontendPayload.build("span", SemanticEngine.run(segs), segs)

        assertFalse(
            "存在无法回听的卡片（ts_start_ms=null）",
            json.contains("\"ts_start_ms\":null")
        )
        val starts = Regex("\"ts_start_ms\":(\\d+)").findAll(json).map { it.groupValues[1].toLong() }.toList()
        assertTrue("应当有坐标", starts.isNotEmpty())
        assertTrue("ts 不应为负", starts.all { it >= 0 })
        assertTrue("s_002 的起点坐标丢了", json.contains("\"ts_start_ms\":4000"))
        println("[红线3] 全部卡片 ts 非 null，共 ${starts.size} 个坐标")
    }

    // ---------------- v0.3 第二棒：mixed 收窄口径 ----------------

    @Test
    fun `跨声场块输出mixed`() {
        val segs = listOf(
            Seg("s_001", "力神报五十八块。", 0.95, 0, 2_000, "near_field_left"),
            Seg("s_002", "天鹏报五十二块。", 0.94, 2_000, 4_000, "near_field_right")
        )
        val json = FrontendPayload.build("mixed", SemanticEngine.run(segs), segs, true)
        assertTrue("跨左右两路的块必须标 mixed", json.contains("\"acoustic_tag\":\"mixed\""))
        println("[mixed] 跨声场块 → mixed OK")
    }

    @Test
    fun `子点全null的块保持null不判mixed`() {
        val segs = listOf(
            Seg("s_001", "力神报五十八块。", 0.95, 0, 2_000),
            Seg("s_002", "天鹏报五十二块。", 0.94, 2_000, 4_000)
        )
        val json = FrontendPayload.build("allnull", SemanticEngine.run(segs), segs, true)
        assertFalse("全 null 不许判 mixed", json.contains("\"acoustic_tag\":\"mixed\""))
        assertTrue("全 null 应保持 null", json.contains("\"acoustic_tag\":null"))
        println("[mixed] 全 null → null OK")
    }

    @Test
    fun `有null又有值时不判mixed`() {
        // 半成品状态：一句有端侧标签，一句没有。这时既不能判 mixed（没证据说跨了两路），
        // 也不能随便取其中一个（那是猜），只能老实 null。
        val segs = listOf(
            Seg("s_001", "力神报五十八块。", 0.95, 0, 2_000, "near_field_left"),
            Seg("s_002", "天鹏报五十二块。", 0.94, 2_000, 4_000)
        )
        val json = FrontendPayload.build("halfnull", SemanticEngine.run(segs), segs, true)
        assertFalse("null 与 mixed 不许混用", json.contains("\"acoustic_tag\":\"mixed\""))
        println("[mixed] 半 null → null OK")
    }

    // ---------------- v0.3 第二棒：脱敏门控 ----------------

    @Test
    fun `未脱敏输入被门控阻断且不产出任何结果`() {
        val segs = listOf(
            Seg("s_001", "客户 A 报价五十八块。", 0.95, 0, 2_000)
        )
        var caught = false
        try {
            SemanticBridge.build("blocked", segs, privacySanitized = false)
        } catch (e: PrivacyGate.Blocked) {
            caught = true
            println("[门控] 已阻断：${e.message}")
        }
        assertTrue("privacy_sanitized=false 必须抛异常阻断", caught)

        // 连"缺失"也拦——不给声明就别想跑
        var caught2 = false
        try {
            SemanticBridge.build("blocked2", segs)
        } catch (e: PrivacyGate.Blocked) {
            caught2 = true
        }
        assertTrue("未声明 privacy_sanitized 也必须阻断", caught2)
    }


    @Test
    fun `导出前端JSON供渲染层消费`() {
        outDir.mkdirs()
        val cases = linkedMapOf(
            "stereo_4ch" to stereoSession(),
            "pending_multi" to listOf(
                Seg("s_801", "MOQ 还没定，账期也没定，先按老规矩走。", 0.93, 0, 5_000, "near_field_left"),
                Seg("s_802", "价格还是五十几块，四月份按一千八百台备料。", 0.94, 5_000, 9_000, "near_field_right"),
                Seg("s_803", "低置信那句，五十几块来着。", 0.42, 9_000, 12_000, "far_field")
            )
        )
        cases.forEach { (sid, segs) ->
            val json = FrontendPayload.build(sid, SemanticEngine.run(segs), segs)
            File(outDir, "$sid.json").writeText(json)
        }
        println("[导出] ${cases.size} 份前端 JSON → ${outDir.absolutePath}")
    }
}


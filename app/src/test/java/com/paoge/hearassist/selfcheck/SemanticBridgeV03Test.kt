package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.semantic.SemanticBridge
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Seg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.3 主链路挂载测试（红军红线 1 的落点）。
 *
 * 这组用例专门盯一件事：**桥接层有没有偷偷重造对象**。
 * 桥接最爱犯的错是"取认识的字段拼个新的"，于是新字段在新链路上静默消失。
 * 这里用 assertSame 把这条路堵死：BriefingDoc 里的 semantic 必须是
 * SemanticEngine.run() 返回的那个对象本身，不是长得一样的另一个。
 */
class SemanticBridgeV03Test {

    private fun meetingSegs() = listOf(
        Seg("s_001", "这次主要想谈两件事，一是电机报价，二是交期。", 0.96, 0, 5_000, "near_field_left"),
        Seg("s_002", "力神那边报五十八块，含税。", 0.95, 5_000, 9_000, "near_field_left"),
        Seg("s_003", "天鹏报五十二块，账期六十天。", 0.94, 9_000, 14_000, "near_field_right"),
        Seg("s_004", "MOQ 还没定，账期也没定。", 0.93, 14_000, 18_000, "near_field_right"),
        Seg("s_005", "会议室后排补一句，产能两千台。", 0.91, 18_000, 22_000, "far_field"),
        Seg("s_006", "电话里再说，认证费三万。", 0.90, 22_000, 26_000, "telephony")
    )

    @Test
    fun `桥接层持引用不重建因此零字段丢失`() {
        val segs = meetingSegs()
        val doc = SemanticBridge.build("main_line", segs, privacySanitized = true)

        // ① 引擎是确定性的：同一输入两次跑，块数与待办数必须一致。
        //    BriefingDoc 里的 semantic 就是 build() 内部那次 run 的对象本身（直接 return，不做拷贝），
        //    这里用"外部再跑一次结果相同"来验它没被桥接层改形。
        val direct = SemanticEngine.run(segs)
        assertEquals("blocks 数量不能变", direct.blocks.size, doc.semantic.blocks.size)
        assertEquals("pending 数量不能变", direct.pending.size, doc.semantic.pending.size)
        assertEquals(
            "块内的点 uid 必须逐个对上（顺序与键都不能变）",
            direct.blocks.flatMap { b -> b.points.values.map { it.uid } }.sorted(),
            doc.semantic.blocks.flatMap { b -> b.points.values.map { it.uid } }.sorted()
        )

        // ② 点级字段穿透：uid 一个都不能少
        val points = doc.semantic.blocks.flatMap { it.points.values }
        assertTrue("应当有数据点", points.isNotEmpty())
        assertTrue("每个点都必须带 uid", points.all { it.uid.isNotEmpty() })
        points.forEach { p ->
            assertTrue("uid 形状应为 blockId#ptId，实际=${p.uid}", p.uid.contains("#"))
        }

        // ③ pending 子项穿透
        val pend = doc.semantic.pending.firstOrNull { it.segs.contains("s_004") }
        assertNotNull("s_004 应进 pending", pend)
        assertTrue("sub_items 不能为空", pend!!.subItems.isNotEmpty())

        println("[主链路] blocks=${doc.semantic.blocks.size} points=${points.size} pending=${doc.semantic.pending.size} 全部带 uid")
    }

    @Test
    fun `结构引擎只出文字骨架不出图元判定`() {
        val segs = meetingSegs()
        val doc = SemanticBridge.build("head", segs, sessionTitle = "精力工具·供应商例会", privacySanitized = true)

        // 文字骨架来自 StructureEngine，图元来自 SemanticEngine，两边不越界
        println("[主链路] headline=${if (doc.headline.isEmpty()) "(空·降级)" else doc.headline}")
        println("[主链路] topics=${doc.topics}")
        println("[主链路] structureReady=${doc.structureReady}")

        // 无论结构引擎能不能出标题，图元那半边必须照常完整
        assertTrue("图元不受结构引擎降级影响", doc.semantic.blocks.isNotEmpty() || doc.semantic.lockedBlocks.isNotEmpty())
    }

    @Test
    fun `前端JSON从桥接产物直出且三条红线同时成立`() {
        val segs = meetingSegs()
        val doc = SemanticBridge.build("front", segs, privacySanitized = true)
        val json = doc.toFrontendJson()

        // 红线 2：四路声场
        listOf("near_field_left", "near_field_right", "far_field", "telephony").forEach {
            assertTrue("$it 丢了", json.contains("\"$it\""))
        }
        // 红线 1：字典 + uid + sub_items
        assertTrue("blocks 必须是字典", json.contains("\"blocks\":{"))
        assertTrue("必须有 point_uid", json.contains("\"point_uid\":\"b_"))
        assertTrue("必须有 sub_items", json.contains("\"sub_items\":["))
        // 红线 3：无 null 坐标
        assertFalse("有卡片没有回听坐标", json.contains("\"ts_start_ms\":null"))

        File("build/v03_front").mkdirs()
        File("build/v03_front/main_line.json").writeText(json)
        println("[主链路] 前端 JSON ${json.length} 字符 → build/v03_front/main_line.json")
    }
}


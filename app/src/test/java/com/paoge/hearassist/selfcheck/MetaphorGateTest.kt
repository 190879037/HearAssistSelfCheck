package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.summary.FigureMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.4.1 封板补测：四大图元的出图/空壳门控 + 起音折叠边界 + 软封顶阈值。
 *
 * 为什么到现在才补：这四项此前只有设备上的截图和数据库记录，没有任何单测。
 * 门控与阈值本身是纯判断，抽成 CaptionFoldGate / SegmentCapGate 之后就该有回归，
 * 否则以后任何人调一个数字，只有等真机跑一场才知道坏了。
 *
 * 断言口径以源码常量为准（不写死魔法数），源码改了测试跟着改，不会假绿。
 */
class MetaphorGateTest {

    // ---------- 1 / 2 杠铃 ----------

    @Test
    fun `杠铃 左右各抽到实体则出图`() {
        val fig = FigureMatcher.matchMetaphor(
            "这次分工像一个杠铃，左端是红军，右端是蓝军，互为支撑。"
        )
        assertNotNull("左右都有实体，必须出杠铃图", fig)
        assertEquals("dumbbell", fig!!.kind)
        assertTrue("左配重端应落到红军", fig.html.contains("红军"))
        assertTrue("右配重端应落到蓝军", fig.html.contains("蓝军"))
    }

    @Test
    fun `杠铃 只有两端比喻词无实体则退回纯文本`() {
        val fig = FigureMatcher.matchMetaphor(
            "这两头都要兼顾，互为支撑很重要，不能只顾一边。"
        )
        assertNull("只有比喻词没有任何实体，属于空壳意象，必须不出图", fig)
    }

    // ---------- 3 天平 ----------

    @Test
    fun `天平 左右各落到实体则出图且托盘整句不拆`() {
        val fig = FigureMatcher.matchMetaphor(
            "其实就像一个天平，一边是降价保住订单量，另一边是守住价格。"
        )
        assertNotNull("左右托盘都落到实体，必须出天平图", fig)
        assertEquals("balance", fig!!.kind)
        // 托盘是横条，容得下整句；一旦被拆成「降价保 / 住订单量」就是坏的
        assertTrue("左托盘必须保留整句", fig.html.contains("降价保住订单量"))
        assertTrue("右托盘必须保留整句", fig.html.contains("守住价格"))
        assertFalse("不得出现拆词残留", fig.html.contains("降价保<"))
    }

    // ---------- 4 漏斗 ----------

    @Test
    fun `漏斗 只有筛一遍没有两级阶段则退回纯文本`() {
        val fig = FigureMatcher.matchMetaphor("这个先用漏斗筛一遍再说。")
        assertNull("只说了一次筛选动作，没有多级收敛，必须不出图", fig)
    }

    // ---------- 5 阶梯 ----------

    @Test
    fun `阶梯 只有分步走没有批次阶段则退回纯文本`() {
        val fig = FigureMatcher.matchMetaphor("我们分步走就行。")
        assertNull("只有「分步走」却没有任何批/阶段标记，必须不出图", fig)
    }

    // ---------- 6 起音折叠边界 ----------

    @Test
    fun `起音折叠 有效段在前时同样长度的短句不得被折叠`() {
        // 前置条件：已经有一条长度 > 3 的正常语句落库（filtered = false）
        // 此时后面出现的「好。」「行。」虽然 ≤3 字，但已不在起音位置，必须保持 filtered = false
        val hasRealSegment = listOf(false)
        assertFalse(
            "有效段之后出现的短句不是起音噪声，不得折叠",
            CaptionFoldGate.shouldFold(hasRealSegment, "好。")
        )
        assertFalse(
            "有效段之后出现的短句不是起音噪声，不得折叠",
            CaptionFoldGate.shouldFold(hasRealSegment, "行。")
        )

        // 反面对照：还没有任何有效段时，同样的碎片就是要折叠
        assertTrue(
            "有效段出现之前的起音碎片必须折叠",
            CaptionFoldGate.shouldFold(emptyList(), "稳")
        )
        assertTrue(
            "连续多个起音碎片都要折叠",
            CaptionFoldGate.shouldFold(listOf(true, true), "那个。")
        )
        // 边界：4 字已经超出起音碎片范围，不折叠
        assertFalse(
            "超过 3 字不算起音碎片",
            CaptionFoldGate.shouldFold(emptyList(), "我们今天")
        )
    }

    // ---------- 7 软封顶阈值 ----------

    @Test
    fun `软封顶 阈值与源码一致且只在满额遇静音时切`() {
        // 常量对齐：数字以源码为唯一真值，这里只做守卫，防止被顺手改成别的值
        assertEquals("单段字数上限必须仍是 200", 200, SegmentCapGate.MAX_SEG_CHARS)
        assertEquals("静音峰值阈值必须仍是 0.02", 0.02f, SegmentCapGate.QUIET_PEAK, 0.0f)

        // 未满 200 字：即便完全安静也不切，保证不把话切碎
        assertFalse("199 字安静也不得切", SegmentCapGate.shouldForceSplit(199, 0.0001f))
        // 满 200 且已安静：切
        assertTrue("满 200 且安静必须切", SegmentCapGate.shouldForceSplit(200, 0.019f))
        // 实测量级：session 59 的 464 条为 232 字、气口处峰值达标
        assertTrue("232 字遇气口必须切", SegmentCapGate.shouldForceSplit(232, 0.01f))
        // 仍在说话（峰值未降）：不切，否则等于硬断句
        assertFalse("峰值未降说明还在说，不得硬切", SegmentCapGate.shouldForceSplit(232, 0.03f))
    }
}

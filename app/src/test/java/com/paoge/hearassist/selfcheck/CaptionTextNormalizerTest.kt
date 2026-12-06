package com.paoge.hearassist.selfcheck

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 四层文本管道回归测试（纯 JVM，无 Android 依赖）。
 *
 * 重点盯三类历史事故：
 *  ① ITN 把专有名词里的数字改坏（iPhone 15 → iPhone 十五）
 *  ② 叠字折叠误伤正常叠词（看看 / 谢谢）
 *  ③ ITN 破坏结构引擎赖以出时间轴的词（两年前 / 去年）
 */
class CaptionTextNormalizerTest {

    // ==================== Stage 1 · 叠字折叠 ====================

    @Test
    fun `叠字折叠 只折紧邻重复 不碰正常叠词`() {
        assertEquals("测试一下", CaptionTextNormalizer.foldRepeats("测试测试一下"))
        assertEquals("我觉得", CaptionTextNormalizer.foldRepeats("我我我觉得"))
        // 单字两连是正常词，必须放行
        assertEquals("看看这个", CaptionTextNormalizer.foldRepeats("看看这个"))
        assertEquals("谢谢", CaptionTextNormalizer.foldRepeats("谢谢"))
        assertEquals("慢慢说", CaptionTextNormalizer.foldRepeats("慢慢说"))
        // 多层重复必须一次折干净（单轮替换只会吃掉一层）
        assertEquals("暂停", CaptionTextNormalizer.foldRepeats("暂停暂停暂停暂停"))
        assertEquals("那个潮潮莲", CaptionTextNormalizer.foldRepeats("那个那个那个那个那个那个那个潮潮莲"))
    }

    // ==================== Stage 3 · ITN ====================

    @Test
    fun `ITN 百分比`() {
        assertEquals("成本降了15%", CaptionTextNormalizer.itn("成本降了百分之十五"))
        assertEquals("毛利30%", CaptionTextNormalizer.itn("毛利百分之三十"))
    }

    @Test
    fun `ITN 小数`() {
        assertEquals("厚度3.5毫米", CaptionTextNormalizer.itn("厚度三点五毫米"))
        assertEquals("差0.05", CaptionTextNormalizer.itn("差零点零五"))
    }

    @Test
    fun `ITN 单位`() {
        assertEquals("1毫米", CaptionTextNormalizer.itn("一毫米"))
        assertEquals("30个孔", CaptionTextNormalizer.itn("三十个孔"))
        assertEquals("15个孔", CaptionTextNormalizer.itn("十五个孔"))
        // 「一个」是冠词，不是数量，不能转成 1个
        assertEquals("一个什么样的东西", CaptionTextNormalizer.itn("一个什么样的东西"))
    }

    @Test
    fun `ITN 万级大数保留万字`() {
        assertEquals("230万", CaptionTextNormalizer.itn("两百三十万"))
    }

    @Test
    fun `ITN 不碰序数`() {
        assertEquals("第一步", CaptionTextNormalizer.itn("第一步"))
        assertEquals("第一批量", CaptionTextNormalizer.itn("第一批量"))
    }

    @Test
    fun `ITN 不碰时间跨度词`() {
        // 结构引擎靠这些词出时间轴，改成「2年前」会让节点消失
        assertEquals("两年前开始做", CaptionTextNormalizer.itn("两年前开始做"))
        assertEquals("三天后交货", CaptionTextNormalizer.itn("三天后交货"))
        assertEquals("一年多", CaptionTextNormalizer.itn("一年多"))
        // 年份简写：二零年 = 2020 年，转成「20年」会把语义从 2020 塌成 20 年
        assertEquals("二零年到底干了多少", CaptionTextNormalizer.itn("二零年到底干了多少"))
        assertEquals("30年", CaptionTextNormalizer.itn("三十年"))
    }

    @Test
    fun `ITN 不碰时间点`() {
        assertEquals("三点开会", CaptionTextNormalizer.itn("三点开会"))
        assertEquals("十一点", CaptionTextNormalizer.itn("十一点"))
    }

    // ==================== Stage 2 + 3 · 占位符保护 ====================

    @Test
    fun `含数字的专有名词不被 ITN 改写`() {
        val out = CaptionTextNormalizer.normalizeFinal("我们用的是iPhone 15和5G模块")
        assertEquals("我们用的是 iPhone 15 和 5G 模块", out)
    }

    @Test
    fun `型号编号保持原样`() {
        val out = CaptionTextNormalizer.normalizeFinal("CNC-02这台机器打三十个孔")
        assertEquals(true, out.contains("CNC-02"))
        assertEquals(true, out.contains("30"))
    }

    @Test
    fun `实体大小写不被 smartCase 改写`() {
        val out = CaptionTextNormalizer.normalizeFinal("这是iPhone和CNC")
        assertEquals(true, out.contains("iPhone"))
        assertEquals(true, out.contains("CNC"))
    }

    @Test
    fun `全大写英文句仍会被规整为正常大小写`() {
        val out = CaptionTextNormalizer.normalizeFinal("THINK AS FOR READS，YOU NEED。")
        assertEquals("Think as for reads, you need.", out)
    }

    @Test
    fun `行业缩写保持大写`() {
        val out = CaptionTextNormalizer.normalizeFinal("这个CNC的报价按MOQ算")
        assertEquals(true, out.contains("CNC"))
        assertEquals(true, out.contains("MOQ"))
    }

    // ==================== Stage 4 · 盘古之白 ====================

    @Test
    fun `中英之间补半角空格`() {
        val out = CaptionTextNormalizer.normalizeFinal("用CNC加工")
        assertEquals("用 CNC 加工", out)
    }

    @Test
    fun `百分比与中文之间补空格`() {
        val out = CaptionTextNormalizer.normalizeFinal("成本降了百分之十五左右")
        assertEquals("成本降了 15% 左右", out)
    }

    // ==================== Stage 2 · 热词替换 ====================

    @Test
    fun `热词精确替换且不需要改动的词不被动`() {
        val rules = listOf(CaptionTextNormalizer.Rule("巨齿刀", "锯齿刀"))
        val out = CaptionTextNormalizer.normalizeFinal("这个是巨齿刀做的", rules)
        assertEquals("这个是锯齿刀做的", out)
    }

    @Test
    fun `热词长词优先`() {
        val rules = listOf(
            CaptionTextNormalizer.Rule("模", "模具"),
            CaptionTextNormalizer.Rule("投模", "投模费")
        )
        val out = CaptionTextNormalizer.normalizeFinal("这次要谈投模", rules)
        assertEquals("这次要谈投模费", out)
    }

    // ==================== 端到端 ====================

    @Test
    fun `真实口语句端到端`() {
        val out = CaptionTextNormalizer.normalizeFinal("厚度一毫米然后间距两点五毫米锯齿刀的问题")
        assertEquals("厚度 1毫米然后间距 2.5毫米锯齿刀的问题", out)
    }
}

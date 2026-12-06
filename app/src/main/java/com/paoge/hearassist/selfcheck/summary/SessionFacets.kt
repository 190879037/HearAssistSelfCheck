package com.paoge.hearassist.selfcheck.summary

import com.paoge.hearassist.selfcheck.semantic.DomainLexicon

/**
 * ==================== 会话级「皮肤 + 领域 + 预览」一次性结算 ====================
 *
 * 为什么单独抽出来：同一场会的皮肤、领域、摘要预览要分别被三个地方用 ——
 *   ① 会话收尾时落盘（Room sessions.primaryDomain / previewLine）；
 *   ② 详情页装载时决定默认皮肤（autoStyleIdx）；
 *   ③ 列表页渲染色带与角标（只读落盘值，不重算）。
 * 三处必须同源，否则「列表说商务、详情说制造」这种自相矛盾迟早出现。
 *
 * v0.4.1 修订（红军令）：
 *   - 撞色改安全取模 `(sessionId.hashCode() and 0x7fffffff) % 10`，
 *     原来的 `(id / 7) % 10` 会让相邻 id 频繁撞同一格（实测 13:04 与 13:15 都落版42）。
 *   - 领域/预览在会话侧算完落盘，列表滚动时零聚合。
 */
object SkinPick {

    /** 骨架判定：只看体量与是否出现具体数值，不改内容结构 */
    fun skeleton(texts: List<String>): Int {
        if (texts.isEmpty()) return 3
        val all = texts.joinToString("")
        val hasNum = Regex("\\d+(\\.\\d+)?\\s*(%|个|块|元|万|天|套|台|件|号|月|日)").containsMatchIn(all)
        return when {
            all.length > 700 && hasNum -> 4   // E 数据：长会谈且出现具体数值
            all.length > 700 -> 0             // A 刊头：长会谈
            hasNum -> 5                       // F 章号：短会但带数值
            else -> 3                         // D 素文：纯口语短会
        }
    }

    /**
     * 皮肤索引：索引语义与 TemplateRenderer.styleAt 一致
     * （skel = i % 6、col = (i / 6) % 10、den = (i / 60) % 5）。
     */
    fun styleIdx(sessionId: Long, texts: List<String>): Int {
        val skel = skeleton(texts)
        val h = sessionId.hashCode() and 0x7fffffff
        val col = h % 10
        val den = (h / 10) % 5
        return den * 60 + col * 6 + skel
    }
}

object SessionFacets {

    data class Facet(
        val domain: String,
        val preview: String,
        val styleIdx: Int
    )

    /**
     * 算一场会的领域标签与一行预览。
     *
     * 领域：四域词表各自统计命中词次数，取最高分；一个都不中落 default。
     * 预览：取第一条 ≥8 字的句子（跳过起音脏字这类碎片），截 38 字。
     */
    fun of(sessionId: Long, texts: List<String>): Facet {
        val joined = texts.joinToString("｜")
        val scored = DomainLexicon.ALL
            .map { d -> d.id to d.terms.count { joined.contains(it) } }
            .sortedByDescending { it.second }
        val domain = scored.firstOrNull { it.second > 0 }?.first ?: "default"
        val preview = texts.firstOrNull { it.length >= 8 }?.take(38)
            ?: texts.firstOrNull()?.take(38).orEmpty()
        return Facet(domain, preview, SkinPick.styleIdx(sessionId, texts))
    }

    fun domainLabel(id: String): String = when (id) {
        "business" -> "商务"
        "management" -> "管理"
        "manufacturing" -> "制造"
        "legal" -> "法务"
        else -> "记录"
    }
}

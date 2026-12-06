package com.paoge.hearassist.selfcheck.semantic

/**
 * v0.4-P4：分领域触发器。
 *
 * 病根是 v0.3 只有一张商务词表（MOQ / 交期 / 单价 / 报价…）。
 * 管理会里一个商务词都没有，于是待办 0 条、问题 0 条、决议 0 条——三通道全零。
 * 反过来，制造会里 "4002 块" 这种工装编号又会被商务词表当成金额。
 *
 * 两件事一起解：
 *   ① 一张词表拆成四域，按 [activeDomains] 只启用对应域；
 *   ② manufacturing 域带 [Domain.modelPattern]，四位以上数字+量词判为工装编号，
 *      在抽点阶段就被挡住，不让它进报价表。
 *
 * 阈值的用法：[Domain.threshold] 不是"命中几个词才算"，而是给上游调参留的旋钮——
 * 0.5 表示该域要命中不少于半句分句才认为"这场会在谈这个域"。
 * 当前引擎按句级命中即可，阈值保留在契约里不失真。
 */
object DomainLexicon {

    data class Domain(
        val id: String,
        val terms: List<String>,
        val threshold: Double = 0.5,
        /** 域内实体消歧：命中即判"这是编号不是钱" */
        val modelPattern: Regex? = null
    )

    /** 商务：报价、账期、认证这一路 */
    val BUSINESS = Domain(
        id = "business",
        terms = listOf(
            "MOQ", "交期", "单价", "价格", "报价", "账期", "认证",
            "产能", "折扣", "年降", "打样", "样品费", "运费"
        )
    )

    /** 管理：目标、考核、复盘这一路。这一域就是治"管理会零产出"的 */
    val MANAGEMENT = Domain(
        id = "management",
        terms = listOf(
            "目标", "落实", "考核", "复盘", "指标", "汇报", "责任",
            "计划", "节点", "流程", "效率", "团队", "培训", "晋升",
            "绩效", "分工", "跟进", "执行", "闭环"
        )
    )

    /** 制造：试模、排产、工装这一路。modelPattern 是 4002 的克星 */
    val MANUFACTURING = Domain(
        id = "manufacturing",
        terms = listOf(
            "试模", "模具", "排产", "工装", "夹具", "钢料", "产线",
            "良率", "稼动", "换型", "冲压", "注塑", "节拍", "首件",
            "来料", "巡检", "返工"
        ),
        // "4002 块 / 4002块 / 4002 台" —— 四位以上纯数字带块台套件，
        // 在制造语境里是图号/工装号，不是四万零二块钱。
        modelPattern = Regex("\\d{4,}\\s*(?:块|台|套|件)")
    )

    /** 法务：合同、条款、违约这一路 */
    val LEGAL = Domain(
        id = "legal",
        terms = listOf(
            "合同", "条款", "违约", "赔偿", "仲裁", "诉讼", "保密",
            "知识产权", "授权", "代理", "竞业", "合规"
        )
    )

    val ALL: List<Domain> = listOf(BUSINESS, MANAGEMENT, MANUFACTURING, LEGAL)

    /** 会前默认只开商务 + 管理：洽谈会和内部会都覆盖，制造/法务按需切 */
    val DEFAULT_ACTIVE: List<String> = listOf("business", "management")

    fun active(domains: List<String>): List<Domain> {
        val picked = ALL.filter { it.id in domains }
        // 一个都不认识就退回商务，不能让引擎在零词表下静默跑完
        return picked.ifEmpty { listOf(BUSINESS) }
    }

    /** 当前启用的全部触发词 */
    fun terms(domains: List<String>): List<String> =
        active(domains).flatMap { it.terms }.distinct()

    /** 这句话命中了哪几个域（用于预算"这场会在谈什么"） */
    fun hits(text: String, domains: List<String>): Set<String> =
        active(domains).filter { d -> d.terms.any { text.contains(it) } }
            .map { it.id }.toSet()

    /** 域内实体消歧：命中 modelPattern 即判为工装/图号，不是金额 */
    fun isModelId(text: String, domains: List<String>): Boolean =
        active(domains).any { d -> d.modelPattern?.containsMatchIn(text) == true }
}

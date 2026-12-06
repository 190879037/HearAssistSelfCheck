package com.paoge.hearassist.selfcheck.semantic

import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Seg

/**
 * v0.4 双轨中的第二条轨：非数值语义线（action / issue / decision）。
 *
 * 为什么必须有这一条：
 * 两场真实会议（318 句 / 232 句）跑下来，待办、事实、决策全部为 0。
 * 根因是整条流水线只认 PENDING_TERMS 那十来个商务词（MOQ / 交期 / 单价…），
 * 管理型会议根本不会出现这些词，于是什么都产不出来，只能堆成一堆空块。
 *
 * ---- 2026-12-06 第一版的血教训 ----
 * 最初按「整句」判定，得到 318 句 → 40 条待办。人不可能在一场谈话里记 40 件事，
 * 一看样例就露馅：
 *   ・"我的第3个点就是我的项目跟进，没有做到位" —— 这是问题，被判成了待办
 *   ・"那自己去看书自己学" —— 这是旁白，被判成了待办
 *   ・"ok" —— 口语应答，被判成了决议
 * 根因有两个：一是整句里只要有一个动词就命中，上下文全被忽略；
 * 二是把 ok / 行吧 / 同意 这类应答词当成了拍板。
 *
 * 改成两条纪律：
 *   ① 按「分句」判定，输出的也是命中的那个分句，不截整句（整句常五十字，读不成句）
 *   ② 动作必须有人称 / 期限 / 要得必须 之一作依托；决议只认明确的结论词
 *
 * 依旧零脑补：抽不到 owner、抽不到 deadline 就留空串，绝不猜一个人名填上去。
 */
object SemanticLine {

    data class Action(val owner: String, val action: String, val deadline: String, val segId: String)
    data class Issue(val statement: String, val segId: String)
    data class Decision(val conclusion: String, val segId: String)

    private fun clauses(t: String): List<String> =
        t.split('，', ',', '。', '；', ';', '？', '?', '！', '!', '、')
            .map { it.trim() }
            .filter { it.length >= 5 }

    private fun clamp(s: String, n: Int = 40): String =
        if (s.length <= n) s else s.substring(0, n) + "…"

    // ---------------- action ----------------

    /**
     * 强指令词。刻意**不收**「要 / 得 / 需要」——这三个在口语里九成是情态动词
     * （"要好一点""得看情况"），收进来整场会都变成待办清单。
     */
    private val ACTION_CUE = Regex(
        "(记得|别忘了|别忘|必须|一定要|赶紧|抓紧|尽快|马上|立刻|" +
            "安排一下|安排好|安排下去|落实|跟进|盯着|负责起来|" +
            "提交|上报|发给|抄送|回复一下|回一下|" +
            "告诉|通知|汇报|对接|" +
            "写给我|写一下|写日志|整理一下|整理好|做一下|弄一下|处理一下|核对一下|确认一下|" +
            // 2026-12-06 真实语料补：这些块原来被判成空壳，其实句子里全是明确指令
            "整理完|核对|核对一遍|拍个照|拍照|发我|发给我|改一下|改完|" +
            "不要.*回|不要去|别去|别动|别看)"
    )

    private val DEADLINE = Regex(
        "(今天|今晚|今早|明天|明早|后天|下周[一二三四五六日]?|本周|这周|周末|" +
            "月底|月初|下个月|这个月|节前|年前|\\d{1,2}\\s*[号日]|\\d{1,2}\\s*点前|之前|以前)"
    )

    /** 只认明确人称指代，不认任意两字 */
    private val OWNER = Regex(
        "(你们|你|您|他们|(?<!其)(他|她)|大家|咱们|" +
            // 小X 是老厂里最常见的称呼，但"什么时候""小心""小部分"不是人。
            // 负向前瞻把这几类拦掉，否则 owner 会抽出"小时"这种鬼东西。
            "小(?![时候心部声事期半条伙])[\\u4e00-\\u9fa5]|" +
            "老(?![是实样想])[\\u4e00-\\u9fa5]|" +
            "[\\u4e00-\\u9fa5]{2}(?:姐|哥|总|经理))"
    )

    /** 义务助动词：有它才说明"这是个要求"而不是"这是个描述" */
    private val OBLIGE = Regex("(要|得|必须|应该|该)")

    fun actions(seg: Seg): List<Action> {
        val t = seg.text
        val globalDeadline = DEADLINE.find(t)?.value ?: ""
        val globalOwner = OWNER.find(t.take(12))?.value ?: ""
        return clauses(t).mapNotNull { c ->
            if (!ACTION_CUE.containsMatchIn(c)) return@mapNotNull null
            if (c.length < 8) return@mapNotNull null
            // 必须有人称 / 期限 / 义务助动词之一托底，否则只是"提到了某个动词"
            val hasAnchor = OWNER.containsMatchIn(c) || DEADLINE.containsMatchIn(c) ||
                OBLIGE.containsMatchIn(c)
            if (!hasAnchor) return@mapNotNull null
            // 顺手排除自我反省式陈述："我自己去看书自己学" 不是派给别人的活
            if (Regex("^(我|我自己|我们自己)").containsMatchIn(c) &&
                !c.contains("我来") && !c.contains("我去")
            ) return@mapNotNull null

            val owner = OWNER.find(c)?.value ?: globalOwner
            val dl = DEADLINE.find(c)?.value ?: globalDeadline
            Action(owner, clamp(c), dl, seg.id)
        }.take(2) // 一句最多两条，再多说明这段在念清单，不是派活
    }

    // ---------------- issue ----------------

    /**
     * 问题陈述。收的都是负面判据词；刻意不收裸的"问题"——
     * 口语里"这个问题""没问题"占绝大多数。
     */
    private val ISSUE_CUE = Regex(
        "(没有做到位|没做到位|没做到|做不到|没有做好|没做好|做不好|" +
            "不行|搞不定|做不来|跟不上|跟不住|跟丢|断掉|断线|空白期|" +
            "不懂|不清楚|搞不清|不了解|不熟悉|" +
            "有冲突|冲突了|顾不上|平衡不了|" +
            "遗忘|忘记|忘掉|记不住|" +
            "抵触|阻力|卡住|卡在|推不动|推动不了|" +
            "头痛|头疼|麻烦|顾虑|担心|隐患|风险|" +
            "太慢|比较慢|很慢|效率低|速度慢|墨迹|一塌糊涂|" +
            // 真实语料补：这些是说话人明确在表达"哪儿不对劲"
            "痛苦|纠结|吃不准|不对劲|拿不住|没底|" +
            "做不到|接受不了|配合有点问题|有问题|" +
            // 交期类是典型的问题陈述：一句话里可能一个数字都没有，但"延了""才到"就是卡点
            "延了|延期|延迟|推迟|拖了|才到|还没到|没到货|来不及|赶不上)"
    )

    /** 元话语：在复述题目，不是在陈述问题 */
    private val META = Regex("(第[一二三四五六七八九十\\d]+点|我今天要讲|我要说的是|总结一下)")

    /** 否定式：不是问题陈述 */
    private val NOT_ISSUE = Regex("(没有问题|没问题|不是问题|不成问题|没什么问题)")

    fun issues(seg: Seg): List<Issue> {
        val t = seg.text
        if (NOT_ISSUE.containsMatchIn(t)) return emptyList()
        return clauses(t).mapNotNull { c ->
            if (!ISSUE_CUE.containsMatchIn(c)) return@mapNotNull null
            if (c.length < 8) return@mapNotNull null
            if (META.containsMatchIn(c) && c.length < 20) return@mapNotNull null
            Issue(clamp(c, 45), seg.id)
        }.take(2)
    }

    // ---------------- decision ----------------

    /**
     * 决议只认**明确的结论词**。
     * 第一版把 ok / 行吧 / 可以吧 / 同意 都算了进来，结果 3 条决议全是
     * "…对哦，ok继续。""…ok好第3点"这种口头应答。口语里这些词 99% 是搭话，不是拍板。
     *
     * 2026-12-06 第二版补：**否定式不是拍板**。
     * 真机卡片上出现过「决定：这个不定下来」——语义正好反了。根因是 `定下来` 命中，
     * 前面的「不」被无视。所有以「定」为核心的结论词都加负向后顾，不/没/未开头一律不算。
     */
    private val DECISION_CUE = Regex(
        "(就这么|就按这个|就按你|那就这样|那就这么|就这[一二三四五六七八九十\\d]+[点条项]吧|" +
            "(?<![不没未])定了|(?<![不没未])定下来|(?<![不没未])定在|(?<![不没未])定为|" +
            "(?<![不没未])说定了|(?<![不没未])谈定了|(?<![不没未])拍板|" +
            "规定|统一按|以后都|从今往后|一律)"
    )

    private val DECISION_NOISE = Regex("(是不是|对不对|好不好|行不行|可不可以|怎么)")

    fun decisions(seg: Seg): List<Decision> {
        val t = seg.text
        return clauses(t).mapNotNull { c ->
            if (!DECISION_CUE.containsMatchIn(c)) return@mapNotNull null
            if (DECISION_NOISE.containsMatchIn(c)) return@mapNotNull null
            if (c.length < 6) return@mapNotNull null
            Decision(clamp(c, 45), seg.id)
        }.take(1)
    }

    // ---------------- 汇总 ----------------

    data class Bundle(
        val actions: List<Action>,
        val issues: List<Issue>,
        val decisions: List<Decision>
    ) {
        val total: Int get() = actions.size + issues.size + decisions.size
    }

    fun extract(segs: List<Seg>): Bundle {
        val a = ArrayList<Action>()
        val i = ArrayList<Issue>()
        val d = ArrayList<Decision>()
        segs.forEach { s ->
            a.addAll(actions(s))
            i.addAll(issues(s))
            d.addAll(decisions(s))
        }
        return Bundle(a, i, d)
    }
}

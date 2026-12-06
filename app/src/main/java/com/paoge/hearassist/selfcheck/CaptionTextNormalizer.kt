package com.paoge.hearassist.selfcheck

/**
 * CaptionTextNormalizer —— 字幕显示层统一归一管线（纯 Kotlin，无 Android 依赖，可 JVM 自测）。
 *
 * ==================== Phase 4 四层商业文本管道 ====================
 *
 * 数据铁律：模型原始识别输出 rawText 一行不改、永不回写；本管线为纯函数，只产出 displayText。
 *
 * Final 阶段严格按以下顺序执行（顺序写死，不可调换）：
 *   Stage 0  ct-transformer 补标点（调用方完成，本类不碰）
 *   Stage 1  口吃/回放叠字折叠（"测试测试" → "测试"）
 *   Stage 2  热词替换（hotword_rules）+ 实体大小写保护
 *   Stage 3  轻量确定性 ITN（口语数字 → 阿拉伯数字），带占位符保护
 *   Stage 4  盘古之白（中英/中数之间补半角空格）+ 标点语种归一
 *
 * 为什么 Stage 2 要先保护、再 smartCase：规格要求 iPhone / CNC / Jamie 这类实体
 * 大小写必须原样保留。做法是把所有 ASCII 实体整体换成一个不含字母的占位符
 * （\uE000序号\uE001），smartCase 与 ITN 都看不见它们，最后原样还原。
 * 占位符刻意不含 ASCII 字母 —— 否则会被 smartCase 的 wordRegex 当成单词改写。
 *
 * Partial 阶段只做「已闭合词缩读还原 + 标点语种归一」，严禁 ITN / 热词 / smartCase：
 * 边识别边改会造成句尾反复跳动（闪烁）。
 */
object CaptionTextNormalizer {

    // ==================== 外部可注入规则（与 Room 实体解耦） ====================

    /**
     * 一条热词规则。normalizer 不引入 Room 依赖，由调用方（HotwordStore）从
     * hotword_rules 表映射过来。
     *
     * @param wrong 错词原文（精确匹配，确定性替换，不做模糊）
     * @param right 正确词
     * @param caseMode AS_IS / LOWER / UPPER / CAPITALIZE
     */
    data class Rule(val wrong: String, val right: String, val caseMode: String = "AS_IS")

    /** 无歧义缩读词典（canonical 形式，首字母大写交由 smartCase 或保持 canonical） */
    private val CONTRACTIONS: Map<String, String> = mapOf(
        "im" to "I'm",
        "dont" to "don't",
        "cant" to "can't",
        "wont" to "won't",
        "youre" to "you're",
        "ive" to "I've",
        "lets" to "let's",
        "whats" to "what's",
        "thats" to "that's",
        "didnt" to "didn't",
        "doesnt" to "doesn't",
        "isnt" to "isn't",
        "arent" to "aren't",
        "havent" to "haven't"
    )

    /** 严格全词边界（含缩读词内部不应命中：time/import/simple 等被 \b 天然排除） */
    private val contractionRegex: Regex =
        Regex("\\b(" + CONTRACTIONS.keys.joinToString("|") + ")\\b", RegexOption.IGNORE_CASE)

    /** 大小写白名单：无论 raw 如何都保留原样 */
    private val KEEP_WORDS = setOf("I", "AI", "OK", "APP", "SOS", "USB", "VIP", "CEO", "ID", "PM", "AM")

    /** 英文词 token（含内部撇号：I'm / don't 整体看待） */
    private val wordRegex = Regex("[A-Za-z]+(?:'[A-Za-z]+)?")

    // ==================== Stage 1 · 口吃/回放叠字折叠 ====================

    /** 2~4 字的片段连续重复（"测试测试"、"这个这个这个"）→ 折叠为一次 */
    private val repeatPhrase = Regex("([\\u4e00-\\u9fff]{2,4})\\1+")

    /** 单字连续 3 次以上（"我我我"）→ 折叠为一次；两次保留（"看看/谢谢/慢慢"是正常词） */
    private val repeatChar = Regex("([\\u4e00-\\u9fff])\\1{2,}")

    /**
     * 折叠口吃与 ASR 回放产生的叠字。
     * 只折「同一片段紧邻重复」这一种，不碰正常叠词：单字重复两次一律放行
     * （看看、谢谢、慢慢、刚刚都是词），三连才折。
     */
    fun foldRepeats(s: String): String {
        if (s.length < 4) return s
        // 必须迭代到稳定：正则一次替换只吃掉一层，
        // 「暂停暂停暂停暂停」单轮只折成「暂停暂停」（真实语料实测）。
        var cur = s
        var round = 0
        while (round < 6) {
            val next = repeatChar.replace(repeatPhrase.replace(cur) { m -> m.groupValues[1] }) { m -> m.groupValues[1] }
            if (next == cur) break
            cur = next
            round++
        }
        return cur
    }

    // ==================== Stage 2 · 热词替换 + 实体保护 ====================

    /** 占位符：私有使用区包裹序号。刻意不含 ASCII 字母，避免被 smartCase/ITN 误处理 */
    private const val P_START = '\uE000'
    private const val P_END = '\uE001'
    private val placeholderRegex = Regex("\\uE000(\\d+)\\uE001")

    /**
     * 任意 ASCII 实体词：字母或数字开头（含 iPhone / CNC-02 / 5G / 3D / 15 等）。
     * 必须以数字开头也匹配 —— "5G" 若只按字母开头匹配会被漏掉，
     * 然后 smartCase 把 G 单独抓去小写成 "5g"（真实测试抓到的回归）。
     */
    private val asciiEntity = Regex("[A-Za-z0-9][A-Za-z0-9'’\\-]*")

    /**
     * 必须原样保留的全大写实体（行业缩写 + 通用白名单）。
     * 不在此列的全大写词交给 smartCase 规整 —— 否则 "THINK AS FOR READS" 这种
     * ASR 全大写输出会原样怼到屏幕上，这是真实语料回归里抓到的回归点。
     */
    private val UPPER_ENTITIES: Set<String> =
        KEEP_WORDS + IndustryLexicon.words.filter { w ->
            w.length >= 2 && w.all { it in 'A'..'Z' }
        }

    /**
     * 判定某个 ASCII 词是否需要原样保护。
     * 三类：含数字（5G / CNC-02 / 15）、大小写混合（iPhone / Jamie）、已知缩写（CNC / BOM）。
     * 纯全大写长单词（THINK / SAWS）不保护，交给 smartCase。
     */
    private fun isEntityLike(w: String): Boolean {
        if (w.any { it.isDigit() }) return true
        if (w.any { it.isUpperCase() } && w.any { it.isLowerCase() }) return true
        return w in UPPER_ENTITIES
    }

    private fun applyCaseMode(word: String, mode: String): String = when (mode) {
        "LOWER" -> word.lowercase()
        "UPPER" -> word.uppercase()
        "CAPITALIZE" -> word.replaceFirstChar { it.uppercaseChar() }
        else -> word
    }

    /**
     * 热词精确替换（长词优先，避免「模」先于「投模」被吃掉）。
     * 命中后把正确词登记为受保护实体，后续 smartCase / ITN 一律不碰。
     */
    private fun applyHotwords(s: String, rules: List<Rule>): String {
        if (rules.isEmpty()) return s
        val usable = rules
            .filter { it.wrong.isNotBlank() && it.wrong != it.right }
            .sortedByDescending { it.wrong.length }
        if (usable.isEmpty()) return s
        val byWrong = usable.associateBy { it.wrong }
        // 单次扫描替换：逐条 replace 会级联（A→B 的产物又被 B→C 命中，
        // 实测「投模→投模费」+「模→模具」会产出「投模具费」这种怪物）
        val pattern = Regex(usable.joinToString("|") { Regex.escape(it.wrong) })
        return pattern.replace(s) { m ->
            val r = byWrong[m.value] ?: return@replace m.value
            applyCaseMode(r.right, r.caseMode)
        }
    }

    /**
     * 把文本里所有 ASCII 实体替换为占位符，返回 (保护后文本, 还原表)。
     * 覆盖三类必须原样保留的东西：
     *   ① 热词替换结果（用户明确纠正过的写法）
     *   ② iPhone / CNC / Jamie 等专有名词
     *   ③ 5G / CNC-02 / iPhone 15 里的数字段（避免 ITN 把 15 写成「十五」）
     */
    private fun protectEntities(s: String, extraProtected: List<String>): Pair<String, List<String>> {
        val store = mutableListOf<String>()

        fun put(text: String): String {
            val idx = store.size
            store += text
            return "$P_START$idx$P_END"
        }

        var out = s
        for (word in extraProtected.sortedByDescending { it.length }) {
            if (word.isBlank() || !asciiEntity.containsMatchIn(word)) continue
            if (out.contains(word)) out = out.replace(word, put(word))
        }
        out = asciiEntity.replace(out) { m ->
            if (isEntityLike(m.value)) put(m.value) else m.value
        }
        return out to store
    }

    private fun restoreEntities(s: String, store: List<String>): String =
        placeholderRegex.replace(s) { m ->
            store.getOrNull(m.groupValues[1].toIntOrNull() ?: -1) ?: m.value
        }

    // ==================== Stage 3 · 轻量确定性 ITN ====================

    /** 中文数字字符集（含「两」的口语用法） */
    private const val CN = "零一二三四五六七八九十百千万两"

    /** 纯中文位数字（不含位值词），用于小数位 */
    private const val CN_DIGIT = "零一二三四五六七八九"

    private val cnDigitValue = mapOf(
        '零' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
        '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9
    )

    /**
     * 中文数字 → Long。只支持 0~9999 万以内的常规写法：
     *   十五 → 15｜二十 → 20｜一百零八 → 108｜两百三十 → 230
     * 无法确定的一律返回 null（调用方保留原文），绝不猜。
     */
    fun cnToLong(s: String): Long? {
        if (s.isEmpty() || s.length > 8) return null
        var total = 0L          // 已结算的「万」以上部分
        var section = 0L        // 当前段（万以下）
        var num = -1            // 待结算的个位数
        for (ch in s) {
            when {
                ch in cnDigitValue -> {
                    val d = cnDigitValue.getValue(ch)
                    num = if (num >= 0) num * 10 + d else d
                }
                ch == '十' -> {
                    section += (if (num >= 0) num else 1) * 10L
                    num = -1
                }
                ch == '百' -> {
                    if (num < 0) return null
                    section += num * 100L
                    num = -1
                }
                ch == '千' -> {
                    if (num < 0) return null
                    section += num * 1000L
                    num = -1
                }
                ch == '万' -> {
                    section += if (num >= 0) num.toLong() else 0
                    if (section == 0L) return null
                    total += section * 10000L
                    section = 0
                    num = -1
                }
                else -> return null
            }
        }
        if (num >= 0) section += num
        return total + section
    }

    /** 小数位逐位读（三点五 → "5"；三点零五 → "05"） */
    private fun digitsOf(s: String): String? {
        val sb = StringBuilder()
        for (ch in s) sb.append(cnDigitValue[ch] ?: return null)
        return sb.toString()
    }

    /**
     * 确定性 ITN。激进程度刻意压到最低：只处理有明确语义模板的三类，
     * 无法确定的一律原样放行（例如「三点」既可能是 3 点也可能是 3 点钟，不转）。
     */
    fun itn(s: String): String {
        var out = s

        // ① 百分比：百分之十五 → 15%
        out = Regex("百分之([$CN]{1,6})").replace(out) { m ->
            cnToLong(m.groupValues[1])?.let { "$it%" } ?: m.value
        }

        // ② 小数：三点五 → 3.5（后面紧跟 钟/分/半/儿 时是时间词或固定搭配，放行）
        out = Regex("([$CN]{1,4})点([$CN_DIGIT]{1,3})(?![钟分半儿])").replace(out) { m ->
            val intPart = cnToLong(m.groupValues[1])
            val frac = digitsOf(m.groupValues[2])
            if (intPart == null || frac == null) m.value else "$intPart.$frac"
        }

        // ③ 万级大数：两百三十万 → 230万（写成 2300000 反而不像人话）
        out = Regex("([$CN]{1,6})万(?!元)").replace(out) { m ->
            cnToLong(m.groupValues[1])?.let { "${it}万" } ?: m.value
        }

        // ④ 数字 + 计量单位：一毫米 → 1毫米、三十个孔 → 30个孔
        //    两个刻意保留：序数「第一」不转；「两年前/三天后/一年多」这类时间跨度不转
        //    （结构引擎的时间轴靠这些词，改成「2年前」会让它抓不到节点）
        out = Regex("(?<!第)([$CN]{1,6})(毫米|厘米|公分|公里|公斤|米|套|件|台|天|周|月|孔|刀|人|次|倍|度|寸|元|块)(?!\\s*(?:前|后|多|半))")
            .replace(out) { m ->
                val v = cnToLong(m.groupValues[1]) ?: return@replace m.value
                "$v${m.groupValues[2]}"
            }

        // ④c 「年」单独处理：真实语料里「二零年」指的是 2020 年，
        //     转成 "20年" 会从 2020 年塌成 20 年，语义直接错掉。
        //     规则：纯位数字简写（二零/一九/二五）一律不转；含十百千万的照常转。
        out = Regex("(?<!第)([$CN]{1,6})年(?!\\s*(?:前|后|多|半|底|初))")
            .replace(out) { m ->
                val digits = m.groupValues[1]
                val v = cnToLong(digits) ?: return@replace m.value
                val pureDigits = digits.all { it in CN_DIGIT }
                if (pureDigits && digits.length <= 4) m.value else "${v}年"
            }

        // ④b 「个」单独处理：「一个」在口语里是冠词（"一个什么样的东西"），写成 "1个" 是病句；
        //     所以只在数字 ≥ 2 时转换（"三十个孔" → "30个孔"）。
        out = Regex("(?<!第)([二三四五六七八九十百千万两][$CN]{0,5})个")
            .replace(out) { m ->
                val v = cnToLong(m.groupValues[1]) ?: return@replace m.value
                "${v}个"
            }

        return out
    }

    // ==================== Stage 4 · 盘古之白 ====================

    /** 汉字紧邻 ASCII 字母/数字/百分号 → 补一个半角空格（两个方向各一条，避免重叠） */
    private val panguLeft = Regex("([\\u4e00-\\u9fff])([A-Za-z0-9%])")
    private val panguRight = Regex("([A-Za-z0-9%])([\\u4e00-\\u9fff])")

    /**
     * 数值 + 中文单位不拆（"1 毫米" 是错写法，必须还原成 "1毫米"）。
     * 盘古之白的通用规则会把数字与汉字之间一律加空格，落到计量单位上就成了病句。
     */
    private val numUnitSpace = Regex(
        "([0-9])\\s+(毫米|厘米|公分|公里|公斤|米|个|套|件|台|周|天|年|月|孔|刀|人|次|倍|度|寸|元|块|万)"
    )

    fun pangu(s: String): String {
        if (s.none { it.code in 0x4E00..0x9FFF }) return s
        var out = panguLeft.replace(s, "$1 $2")
        out = panguRight.replace(out, "$1 $2")
        out = out.replace(Regex(" {2,}"), " ")
        return numUnitSpace.replace(out, "$1$2")
    }

    // ==================== ② 无歧义缩读还原 ====================

    /**
     * @param closedOnly true = Partial 模式：恰好结束于串尾的未闭合词暂不还原
     *                   （等下个 Partial 出现空格或进入 Final 后再处理）
     */
    fun restoreContractions(s: String, closedOnly: Boolean): String {
        if (CONTRACTIONS.keys.none { s.contains(it, ignoreCase = true) }) return s
        val sb = StringBuilder(s.length)
        var last = 0
        for (m in contractionRegex.findAll(s)) {
            if (closedOnly && m.range.last == s.length - 1) continue  // 句尾未闭合词，跳过
            sb.append(s, last, m.range.first)
            sb.append(CONTRACTIONS.getValue(m.value.lowercase()))
            last = m.range.last + 1
        }
        if (last < s.length) sb.append(s, last, s.length)
        return sb.toString()
    }

    // ==================== ③ 大小写规整（仅 Final） ====================

    private fun Char.isAsciiLetter(): Boolean = this in 'A'..'Z' || this in 'a'..'z'

    /**
     * 规则：白名单词保留；已含小写的词（缩读产物 I'm/don't、专有名词 Bluetooth）视为已规整保留；
     * 全大写词 → 小写，句首（起点或 。！？.!? 之后）首字母大写。
     * 调用前 ASCII 实体已被占位符替换，因此本函数只会处理漏网的纯英文片段。
     */
    fun smartCase(s: String): String {
        if (s.none { it in 'A'..'Z' }) return s
        val sb = StringBuilder(s.length)
        var last = 0
        // 句首标志仅当字符串以 ASCII 字母开头时置位（"杰米，WE…" 的 WE 属中文句中段，不大写）
        var capNext = s.firstOrNull()?.isAsciiLetter() == true
        for (m in wordRegex.findAll(s)) {
            val word = m.value
            sb.append(s, last, m.range.first)
            sb.append(
                when {
                    word in KEEP_WORDS -> word
                    word.any { it.isLowerCase() } -> word          // 混合/全小写：保留
                    else -> {                                       // 全大写 → 规整
                        val low = word.lowercase()
                        if (capNext) low.replaceFirstChar { it.uppercaseChar() } else low
                    }
                }
            )
            // 本词已消费，看后续到下一词之间是否有句末标点
            capNext = false
            for (k in m.range.last + 1 until s.length) {
                val ch = s[k]
                if (ch.isAsciiLetter()) break
                if (ch == '。' || ch == '！' || ch == '？' || ch == '.' || ch == '!' || ch == '?') {
                    capNext = true
                    break
                }
            }
            last = m.range.last + 1
        }
        if (last < s.length) sb.append(s, last, s.length)
        return sb.toString()
    }

    // ==================== ④ 标点与空格归一化 ====================

    private val punctMap = mapOf(
        '，' to ", ", '、' to ", ", '。' to ". ",
        '？' to "? ", '！' to "! ", '；' to "; ",
        '：' to ": ", '（' to " (", '）' to ")"
    )

    fun normPunct(s: String): String {
        var hanzi = 0
        for (c in s) if (c.code in 0x4E00..0x9FFF) hanzi++
        if (hanzi >= 2) return s                                    // 中文句：保持中文标点
        if (punctMap.keys.none { s.contains(it) } && !Regex("[,;:.?!][A-Za-z]").containsMatchIn(s)) return s
        val sb = StringBuilder(s.length + 8)
        for (c in s) sb.append(punctMap[c] ?: c.toString())
        var out = sb.toString()
        // ASCII 标点防黏连：逗号/分号/冒号后跟字母 → 补空格；句号/问号/感叹号后跟字母 → 补空格
        // （后跟数字不补，保护小数 3.5；句尾不补，由 trimEnd 清理）
        out = Regex("([,;:])(?=[A-Za-z])").replace(out, "$1 ")
        out = Regex("([.?!])(?=[A-Za-z])").replace(out, "$1 ")
        return out.replace(Regex(" {2,}"), " ").trimEnd()
    }

    // ==================== 对外入口 ====================

    /** Partial 阶段入口：已闭合词缩读还原 + 标点语种归一（无 smartCase/ITN/热词，防闪烁） */
    fun normalizePartial(rawText: String): String =
        normPunct(restoreContractions(rawText, closedOnly = true))

    /**
     * Final 阶段入口。入参为 Stage 0（ct-transformer 补标点）之后的文本。
     * 顺序严格 Stage1 → 4，中间不插任何其它变换。
     */
    fun normalizeFinal(punctuatedText: String, rules: List<Rule> = emptyList()): String {
        // Stage 1：叠字折叠
        var s = foldRepeats(punctuatedText)

        // Stage 2：热词替换 → 缩读还原 → 实体保护 → smartCase
        s = applyHotwords(s, rules)
        s = restoreContractions(s, closedOnly = false)
        val protectedWords = rules.map { it.right }.filter { it.isNotBlank() }
        val (protectedText, store) = protectEntities(s, protectedWords)
        s = smartCase(protectedText)

        // Stage 3：ITN（占位符保护下，看不见任何 ASCII 实体）
        s = itn(s)

        // Stage 4：还原实体 → 盘古之白 → 标点归一
        s = restoreEntities(s, store)
        s = pangu(s)
        s = normPunct(s)
        return s.trim()
    }
}

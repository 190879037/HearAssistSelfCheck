# SemanticEngine v0.1 交付自评

交付：主角（豆包 + DeepSeek-V4.1 Flash，high 档）
日期：2026-12-05　　基线：grey_army_v1（蓝军签字版）

---

## 一、改了什么

| 文件 | 作用 |
|---|---|
| `app/.../semantic/SemanticEngine.kt` | 新增。先打标签再切章；术语字符级校验；置信度前置隔离；按语义标签定候选集后仲裁图元 |
| `app/src/test/.../SemanticEngineTest.kt` | 新增。14 条，覆盖红军三条预警 + 冻结优先级 |
| `app/src/test/.../GoldenDiffTest.kt` | 新增。在 grey_army_v1 上跑 8 场，输出 `build/diff_report.txt` |
| `baseline/grey_army_v1/` | 合入蓝军四件（golden / verify / report / signoff），并生成 `derived/` 三张派生对照表 |

未改任何冻结字段；未新增 schema 字段。

---

## 二、证据

**全量回归**：10 个测试类，64 条，62 绿。

| 测试类 | 条数 | 失败 |
|---|---|---|
| SemanticEngineTest | 14 | 0 |
| GoldenDiffTest | 1 | 0 |
| FigureMatcherTest | 19 | 0 |
| StereoAnalyzerTest | 10 | 0 |
| CaptionTextNormalizer / MarkdownLite / MicOwner / OfflinePreview / SummaryContract | 30 | 0 |
| StructureBlockAdapterTest | 5 | **2（既有失败，与本次无关）** |

**在 grey_army_v1 上的 8 场 Diff**：

```
图元命中：7 / 9 = 77.8%
unclear_pool 命中：3 / 3 = 100%
```

首轮跑出来是 **44.4%**，修完 5 个 bug 后到 77.8%。

---

## 三、修掉的 5 个 bug（其中 2 个只有跑真基线才暴露）

1. **实体提取全塌成「未指名」**。`who` 取的是「数字之前整段文本」，子句一变体就空，所有点归为同一主体，仲裁必然退 `fallback_card`。改为从子句开头取实体、再剥量纲词。
2. **仲裁理解错**。我原以为是「按优先级全局短路，谁先满足谁赢」，结果 `电芯62%/结构件18%` 被 `compare_table` 抢走。实际是**先由语义标签定候选集，再在候选集内排序**。这是我读错了蓝军口径，不是口径有问题。
3. `cnToInt("两千二")` 返回 2002，正确是 2200。口语省略低位单位，末尾数字要升一档。
4. **口语省略单位**：「报五十八」「打分八十五」数字后面没有「块/分」，被当成没数字，整场退成卡片。这是中文会议里极常见的形态，影响面比想象大。
5. **时间刻度承前省略**：「产能两千，四月两千二」——量纲词只在第一句出现，后续子句沿用。

第 3、4、5 条是同一类病：**规则只认「数字+单位」的标准形态，不认口语**。这一类如果不修，路演时会被真实录音打穿。

---

## 四、与基线不一致的两处，逐条判定

### ① sess_01：**基线违反自己定的红线，我坚持判 fallback**

基线 `b_001` 判 `compare_table`，rows 两行：

```
{"term":"OEM lead time","value":45,"unit":"day"}
{"term":"MOQ","raw_text":"待确认","value":null,"unit":""}
```

第二行 `value: null` —— 这不是数据点，是**缺失值占位**。该场有效数据点只有 1 个（45 天）。

按红军本轮预警的红线：「抽走低置信度点后若有效数据点 < 2，必须触发硬熔断降级为 fallback_card」，这里应当熔断。**我不打算为对齐基线而放弃熔断。**

### ② sess_08：切章粒度差异，提案不擅改

基线允许多章 `overlap_segs: ["s_001"]`（同一句同时属 schedule 与 price_compare），但只为 ch_02 出图元块。
我按主标签切，切出 2 块（lead 一块、quote 一块），首块落地为 fallback。

这是策略差异不是错误：我的做法保证「一章一图、不重复计点」，基线的做法保证「不丢重叠语义」。**建议交蓝军裁定统一口径**，我不擅自改。

---

## 五、基线与脚本的 5 个问题（上报蓝军）

1. **`verify_golden.py` 缺第 5 项硬指标**：只校验了「枚举合法 + 优先级」，没校验「**有效数据点 ≥ 2 才允许非 fallback**」。所以 sess_01 这种 1 点画对比表能通过四项全绿。这是本轮最有价值的发现。
2. **枚举一名两写**：顶层 `primitive_priority` 用 `time_series`，block 里 `primitive_type` 用 `bar_chart`。同一概念两个名字，比对时必然踩。
3. **`06_signoff.json` 自哈希不可能成立**：manifest 里记录了它自己的 sha256，写入后就变了。实测 `b857030b…` vs 清单 `393febc6…`。这是清单设计缺陷，不是篡改。
4. **zip 被重打过**：签字声明 6045 字节 / sha `499b35e5…`，实际 6427 字节 / `e2aa89ce…`。内容三件 sha 与清单**完全一致**，说明 golden 未被改动，只是包壳变了。
5. **脚本硬编码路径** `/data/workspace/baseline/...`，换机器直接 `FileNotFoundError`。所谓"可重复跑"目前只在作者那台环境成立。我本地是复制一份改路径跑的，原文件未动以保 sha。

---

## 六、契约影响

- **未触碰**：schema 版本、字段增删、术语白名单内容、置信度阈值、5 枚举名称。
- **新增（内部）**：`SemanticEngine.Fig` 常量，值与基线枚举完全一致。
- **待裁定三项**：sess_01 是否修正基线；overlap 切章策略统一；脚本补第 5 项校验。

---

## 七、下一步（≤3 条）

1. 等蓝军裁定上面三项，我按裁定改，不抢跑。
2. `SemanticEngine` 接进 `StructureEngine` 主链路（当前是并行新实现，未替换旧路径）。
3. 真实录音灌 8 场之外的新语料，验证"第 9 场不崩"。

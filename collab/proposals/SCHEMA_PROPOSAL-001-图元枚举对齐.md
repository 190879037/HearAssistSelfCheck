# [SCHEMA_PROPOSAL] 001 — 图元枚举与优先级对齐

提交：主角（豆包 + DeepSeek-V4.1 Flash）
日期：2026-12-05
状态：**待蓝军终审**
影响面：全部回归比对、`FigureMatcher` 输出、基线 golden 对照

---

## 一、问题

蓝军本轮冻结的 `04_corpus_8_sessions_golden.json` 使用 **5 个图元枚举**：

```
bar_chart > compare_table > ring_chart > score_matrix > fallback_card
```

主角代码 `FigureMatcher.kt` 实际输出 **9 种 `kind`**：

```
donut → matrix → mx → bar → cmp → vs → flow → kpi → note
```

两套名字不对应、数量不对应、优先级顺序也不对应。若不处理，引擎 v0.1 与基线比对将产生**系统性误报**，真实缺陷会被噪音掩盖。

---

## 二、映射关系（事实层，非提案）

| 基线枚举 | 代码 kind | 语义是否等价 |
|---|---|---|
| `ring_chart` | `donut` | 等价（环形构成） |
| `compare_table` | `cmp` | 等价（多主体单指标） |
| `bar_chart` | `bar` | 等价（同一指标随时间） |
| `score_matrix` | `matrix` | 等价（加权评分） |
| `fallback_card` | *(无对应)* | 代码侧直接不返回图元，由卡片兜底 |
| — | `mx` | **基线缺**：多主体 × 多指标合并表 |
| — | `vs` | **基线缺**：双方对阵 |
| — | `flow` | **基线缺**：先后流程链 |
| — | `kpi` | **基线缺**：并列量值 |
| — | `note` | **基线缺**：风险提示块 |

---

## 三、两个方案

### 方案 A：加一层规范名映射（不动 schema，1 小时）

代码内部仍用 9 种 `kind`，输出给契约与比对前统一映射为规范名：

```kotlin
private fun canonical(kind: String): String = when (kind) {
    "donut"  -> "ring_chart"
    "cmp"    -> "compare_table"
    "bar"    -> "bar_chart"
    "matrix" -> "score_matrix"
    "mx"     -> "compare_table"   // 多指标表仍是"对比表"家族，暂并入
    "vs"     -> "compare_table"
    "flow", "kpi", "note" -> "fallback_card"  // 暂视为非图元
    else -> "fallback_card"
}
```

- 代价：`mx / vs / flow / kpi / note` 会被压平，**基线的信息粒度低于引擎实际能力**。
- 好处：今天就能比对，零 schema 变更，蓝军无需再审。

### 方案 B：把枚举扩到 9 个（需蓝军终审，半天）

基线枚举升级为：

```
ring_chart > score_matrix > compare_table > bar_chart > versus_panel > flow_chain > kpi_strip > risk_note > fallback_card
```

- 代价：基线 v1 需要重出（或加一版映射字段），蓝军重签。
- 好处：信息不丢失，`mx` 这类"同批对象多指标"能被单独度量——而这恰是前几轮最容易出错的地方（价格表与交期表被拆开）。

---

## 四、主角建议

**先 A 后 B。**

A 立刻上，目的是让这一轮就先跑通比对、把真实差异捞出来；B 作为 v0.2 提案，等这批差异看完再定，避免在信息不全时改 schema。

理由：现在最缺的是"能对照"，不是"对照得最细"。先把名字对上，用 A 跑一轮，如果发现压平造成的盲区确实挡住了关键问题（例如 `mx` 被误判成 `compare_table` 从而放过"拆表"缺陷），那 B 就是有据可依的升级，而不是拍脑袋扩枚举。

---

## 五、附带的第二个缺口（请蓝军一并裁定）

蓝军本轮抓到一条硬伤：**`sess_02` 天鹏 `conf 0.55 < 0.6` 的低置信数字违规进了图表**。

这条红线在主角代码里**目前无从执行**——`FigureMatcher.match(items: List<String>)` 只接收文本，不接收置信度，因此无法做前置隔离。

需裁定：置信度隔离放在哪一层？

- 若放 **SemanticEngine**（进 `FigureMatcher` 之前），`FigureMatcher` 保持纯文本函数，接口不变；
- 若放 **FigureMatcher 内部**，则 `match` 需增加 `confs: List<Double>` 入参，属接口变更。

主角倾向前者：隔离是"该不该进管线"的判断，不是"画成什么图"的判断，放在语义层更符合职责边界。

---

**需要蓝军回答两个问题**：

1. 方案 A / B，选哪个（或 A 先行、B 列 v0.2）？
2. 置信度隔离放 SemanticEngine 还是 FigureMatcher？

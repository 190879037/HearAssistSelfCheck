# SemanticEngine v0.1 封版收口报告

日期：2026-12-05　执行：灰军·豆包·语料与测试官
基线：本地 `baseline/grey_army_v1`（= v1.0 内容，v1.1 包未落盘，见 §四）

## 一、三项收口指令执行结果

| 指令 | 状态 | 说明 |
|---|---|---|
| adv_03 补 `source_seg:["s_301"]` | **完成** | 原文「五十八块」原样保留，未做任何改写 |
| sess_08 切章对齐 | **标签完成 / 块结构保留意见** | 章节标签已对齐 `schedule` / `price_compare`；块数仍 2 个，理由见 §三 |
| StructureBlockAdapterTest 2 红灯清零 | **完成** | 5/5 全绿，无豁免 |

### 1.1 StructureBlockAdapterTest 根因（不是测试写错，是实现口径不一致）

两条红灯同一个根：

```
expected:<[META, TITLE, STICKY_NOTE, TIMELINE]> but was:<[..., TIMELINE, BULLET_LIST]>
核心文本应等价 (len 206 vs 252)
```

`StructureEngine.buildBlocks` 在 `nodes` 非空时出时间轴后，**又无条件**把 `keys` 出成要点块。而旧路径 `BriefingPanel` 的渲染口径是「nodes 非空就只画时间轴、忽略 keyPoints」。于是同一场纪要里，时间轴讲过的内容在 PART 02 再讲一遍。

`5C-08` 注释写的本意是「没抓到时间词的话就永远进不了纪要」，指的是 `nodes` 为空的兜底，不是主张两者叠加。按此收紧：

```kotlin
if (c.nodes.isEmpty() && c.keys.isNotEmpty()) { ... }
```

另外补了一处包含关系排除（`extractKeyPoints` 里 `usedList.none { it.contains(s) }`）——`splitSentences` 拆出的子串与节点原句不相等，只靠 `!in used` 判不出来。

## 二、回归结果

| 项目 | 结果 |
|---|---|
| 单测合计 | **85 个，0 失败**（12 类全绿） |
| 反例 10 条红线（权威 verify_adversarial.py） | **PASS**，退出码 0 |
| 仲裁 10 轮一致性 | **PASS** |
| 8 场黄金基线图元 | 7/9 = 77.8% |

本轮顺手修掉的真 bug：`lead` 标签正则只认中文（交期/排产/模具…），`sess_08` 原文是英文 `lead time`，整段被打成 `misc`、章节标签退化。已补 `lead\s*time|L/T|leadtime`。

另一处修正：导出层曾把 `seg_range` 也做 `distinct()`，导致 `["s_101"]` 无法表达「起点=终点」区间，adv_01 立刻掉红。契约里 `seg_range` 是**二元区间 `[起点, 终点]`**，`source_seg` 才是去重集合，两者不可混用。已分开。

## 三、sess_08：我不凑，理由在此

基线 `b_001`：

```
primitive_type: compare_table
source_seg: [s_001, s_002]
data.rows: 力神 58 CNY / 天鹏 65 CNY
```

而 `s_001` 原文是：**「The lead time 是四十五天，但是 OEM 那边说可能延到五十天」**。

对照可见：`s_001` 的交期从 45 天延到 50 天这件事，**没有进入任何图元的数据**。它只是被写进了 `source_seg` 当引用。等于基线为了凑一张两行报价表，把一段有效交期信息压掉了——与 `sess_01` 的 `MOQ=null` 丢点同源。

我这边的输出是两块：`s_001` → `fallback_card`，`s_002` → `compare_table`。

`s_001` 退成 fallback 不是偷懒。这句是英文句，`HEAD2` 抽实体抽出来是「The」和「但是」，两个"对象"其实是冠词和连词。这种时候硬画一张图，就是用户反复拒绝的「牛头不对马嘴」。**引擎在这里降级，是它该做的事。**

要我把块数压成 1 个、与基线对齐，技术上做得到（把 `s_001` 的 `source_seg` 挂过去、数据行只留报价），但那等于把交期信息藏起来不给人看。**我不做，请蓝军裁。**

## 四、sess_01 卡点：v1.1 的包没到我磁盘

声明指纹 `123e1c49…`，我本地 `P:\grey_army_v1.zip` 实际是 `e1c85dd3…`（14524 字节，与上一版完全一致，9 个文件，`04_corpus_8_sessions_golden.json` 仍是 12411 字节）。

按你的裁决，`sess_01` 该被判 `fallback_card`——**这正好是我一开始输出的结果**。只要新 golden 落盘，这一条会自动转绿，我一个字都不用改。但现在文件不在，我只能报 7/9。

## 五、请裁定

1. `sess_08` 是否接受「交期与报价分两块呈现」？若不接受，请给契约依据（我怀疑需要 `premise_seg` 段，那是 v0.2 的事）。
2. v1.1 包重新发一次，或直接贴 `sess_08` / `sess_01` 两场的 golden 片段，我本地合入后立刻复跑。
3. `HEAD2` 对英文句抽实体退化为冠词/连词，属多语言范畴，建议进 v0.2 的 `multilingual` 段，不在 v0.1 打补丁。

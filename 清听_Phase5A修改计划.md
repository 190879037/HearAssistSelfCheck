# 「清听」Phase 5-A 修改计划（内容与版式三层解耦 · 契约落地与灰度双轨）

> 状态：**待红军（Gemini）书面批准**，批准前不写任何实现代码。
> 编制：宝弟（WB） ｜ 日期：2026-12-05 ｜ 基线：versionCode 11 / 0.4.0-phase4
> 核对方式：全部基于 `P:\APP\HearAssistSelfCheck` 真实源码 grep/read，未凭记忆编造。

---

## 0. 熔断项（需在批准本计划前一并裁决）

按 SOP「遇需求歧义 / 技术死胡同 / 与现有规范冲突，立即停机提交问题 + 现场证据 + 两个候选方案」。以下 4 项均已核实到代码行。

### 熔断 1 · 胶带颜色：派单令 `#F4B8B4` 与当前基线 `#F4CCC3` 冲突（最高优先级）

- **现场证据**：`BriefingPanel.kt:42-45` —— `Tape = Color(0xFFF4CCC3)`（实测标杆图的淡暖米粉/鹅黄），`Coral = Color(0xFFF4B8B4)` 现仅用于「01 徽章虚线环」。这是 2026-12-04 泡哥亲自怒斥"抄作业抄的一塌糊涂"后按托马斯成稿图逐像素实测校准的结果，实测值 RGB(244,204,195)。
- **冲突**：派单令「视觉表现……`#F4B8B4` 胶带」用的是校准前的过期值。若照此实现，新 Block 路径 = `#F4B8B4`、旧路径 = `#F4CCC3`，**出口验收第一条「双态同源对比人眼无差异」必然失败**，且违背泡哥已拍板的像素结论。
- **候选 A（推荐）**：新 Block 渲染层严格复用当前基线 `#F4CCC3`；`#F4B8B4` 继续只作徽章环色。派单令该处文字记为过期措辞。
- **候选 B**：按派单令字面改 `#F4B8B4`。后果：双态对比直接不一致，需回滚 12-04 校准。**不建议**。

### 熔断 2 · ViewModel：派单令要求 ViewModel，但依赖红线要求"依赖变化为空"

- **现场证据**：全仓 grep 无 `ViewModel` 类；当前架构为 `SelfCheckRepository.kt:139-140` 单例持有 `MutableStateFlow<SelfCheckUiState>`，`FlagshipScreen.kt:287-295` 用 `remember { mutableStateOf }` + `LaunchedEffect(delay 300) + withContext(Dispatchers.Default)` 计算 briefing。`build.gradle.kts` 只有 `lifecycle-runtime-ktx:2.8.7`，**没有** `lifecycle-viewmodel-compose` / `lifecycle-viewmodel-ktx`。
- **冲突**：引入真正的 `ViewModel` 必须新增依赖，与「依赖变化声明必须为空」直接矛盾；不引入则与「ViewModel 持有 SummaryUiState」字面不符。
- **候选 A（推荐）**：不新增依赖。把 `SummaryUiState`（含 `blocks: List<SummaryBlock>` 与 `useBlockPipeline: Boolean = true`）作为字段并入现有 `SelfCheckUiState`，继续走 Repository 的 `MutableStateFlow` 单向原子发射；Compose 用 `collectAsState` 读取，`≥300ms` 防抖与 `Dispatchers.Default` 后台计算保持现状。满足「StateFlow 单向原子发射 / 300ms 防抖 / 子组件不私持 mutableStateOf」全部实质要求，依赖零变化。
- **候选 B**：新增 `lifecycle-viewmodel-compose:2.8.7` 建独立 `SummaryViewModel`。后果：**违反依赖红线**，且与现有 Repository 单例 StateFlow 形成双数据源，需红军明确豁免。

### 熔断 3 · Room 版本：派单令写 `version = 1`，真实代码是 `version = 2`

- **现场证据**：`AppDatabase.kt:23` `version = 2`，`:40-43` `MIGRATION_1_2` 为 `sessions` 加 `summaryOverride`（纪要人工修订覆盖层）。`Entities.kt:32` 已有该字段。
- **冲突**：派单令两处写「保持 Room version = 1 零改动」。5-A 确实不碰 DB，这一精神可遵守；但"version = 1"是过期事实。
- **候选 A（推荐）**：以真实 `version = 2` 为准，5-A 对数据库**零改动、不加 migration**，计划中标注派单令该处为过期措辞。
- **候选 B**：回滚 v2 / `summaryOverride` 以回到 v1。后果：破坏上一棒已交付的"纪要人工修订"功能，属倒退。**不建议**。

### 熔断 4 · `PROJECT_RULES.md` 不存在

- **现场证据**：项目根目录仅有 `HANDOFF.md`、`HANDOFF_TO_HOME.md`、`HANDOFF_TO_OFFICE.md`、`README.md`，无 `PROJECT_RULES.md`。
- **候选 A（推荐）**：按派单令原文「或现有通用规范文件」，以 `HANDOFF.md`（750 行工程宪法）为准，不新建文件。
- **候选 B**：新建 `PROJECT_RULES.md`。属独立文档任务，与 5-A 代码棒无关，建议获批后单独立项。

### 附：两处软确认（不阻塞，计划内已给推荐，红军可一并裁决）

- **S1 `TimelineNode` 三字段映射**：契约要求 `TimelineNode(time, label, content)`，当前 `StructureEngine.TimelineNode(timeLabel, text)` 只有两字段。为满足「核心文本语义等价」，推荐 `time ← 原 timeLabel`、`content ← 原 text 原样`、`label ← 留空串`（不编造新文本）；若要求 label 非空，则从 content 前 6 字截取，但需红军确认这不算"编话"。
- **S2 `iconKeys: List<String>` 命名**：当前是 `BriefIcon` enum（DRILL/BATTERY/MOLD/GEAR/RULER/PRICE/HANDSHAKE/TIME）。推荐 `iconKeys` 直接用 enum 的 `name` 字符串，渲染层复用现有 `drawBriefIcon` 的 `when(BriefIcon.valueOf(key))` 映射，零视觉变化。

---

## 1. 真实源码核对基线（批准依据）

| 核对项 | 真实状态 | 来源 |
|---|---|---|
| 规则引擎入口 | `build(segments: List<CaptionSegment>, sessionTitle, theirCompany): Briefing` | `StructureEngine.kt:97-100` |
| 规则引擎模型 | `Briefing` data class（11 字段）+ `TimelineNode(timeLabel,text)` + `BriefIcon` enum(8) | `StructureEngine.kt:21-46` |
| 归一化流水线 | `normalizeFinal(punctuatedText, rules): String`，4 层已落地、18 单测全绿 | `CaptionTextNormalizer.kt:427` |
| 字幕段模型 | `CaptionSegment(id, text, rawText, atMs)`；`addCaptionSegment` 存 displayText | `SelfCheckRepository.kt:59,222-224` |
| 纪要状态 | `briefing = remember{mutableStateOf(Briefing())}`，`LaunchedEffect(size,title,company)` | `FlagshipScreen.kt:287-295` |
| 渲染层 | `BriefingPanel(briefing, listening, modifier)`，428 行，5 个私有 Composable | `BriefingPanel.kt:51-428` |
| 胶带/斜角/图标 | `Tape #F4CCC3`、`-1.2°`、8 个 Canvas 自绘图标、图标下虚线、珊瑚粉徽章环 | `BriefingPanel.kt:42-45,170-211,226,323,390` |
| Room | `version = 2`，3 张表，`MIGRATION_1_2` | `AppDatabase.kt:23,40-54` |
| ViewModel | **不存在**；Repository 单例持 `MutableStateFlow<SelfCheckUiState>` | `SelfCheckRepository.kt:139-140` |
| 依赖 | Compose BOM 2025.01 / Room 2.6.1 / lifecycle-runtime-ktx 2.8.7 / junit 4.13.2；无 ViewModel 依赖 | `build.gradle.kts` |
| APK 基线 | **94,003,958 字节**（出口验收 ≤ +200KB） | 实测 |
| 测试基线 | 18 cases / 0 failures | `testDebugUnitTest` 实测 |

---

## 2. 拟新增 / 修改文件清单

### 新增（3 个 Kotlin + 1 个测试）

| 文件 | 职责 | 依赖变化 |
|---|---|---|
| `SummaryContract.kt` | `BlockType` enum(11 项) + `sealed interface SummaryBlock(val id, val type)` + 5 个实体：`MetaBlock(id,categoryTag)` / `TitleBlock(id,title,summary)` / `StickyNoteBlock(id,topics,iconKeys)` / `TimelineBlock(id,partIndex,partTitle,nodes)` / `BulletListBlock(id,partIndex,partTitle,items)` + `TimelineNode(time,label,content)` + `SummaryUiState(blocks,useBlockPipeline=true)`。**纯数据、零样式字段（无 Color/Dp/Angle/Modifier）、零第三方依赖** | 无 |
| `BlockSummaryView.kt` | `@Composable BlockSummaryView(blocks, listening, modifier)` + 5 类 Block 的私有渲染 Composable；**视觉参数逐项复用 `BriefingPanel.kt` 现值**（含 `#F4CCC3` 胶带、`-1.2°`、`drawBriefIcon`、虚线、徽章环） | 无 |
| `StructureBlockAdapter.kt` | `fun buildBlocks(displayTexts: List<String>): List<SummaryBlock>`；复用 `StructureEngine` 内部提取函数，**不改任何提取规则**；提取不到有效结构返回 `emptyList()` | 无 |
| `app/src/test/.../SummaryContractTest.kt` | 5 类 Block 契约（id/type 不可变）、`buildBlocks` 输出结构与代表语料语义等价回归 | 无（junit 已存在） |

### 修改（2 个）

| 文件 | 改动范围（最小） |
|---|---|
| `StructureEngine.kt` | 仅**新增一个入口** `buildBlocks(texts: List<String>)`，内部复用现有 `splitSentences / extractIntentTopics / domainTop / extractTimeline / extractKeyPoints / detectScene / buildHeadline / buildSummary / matchIcons`；现有 `build(segments)` 与全部提取规则**一行不改**（旧路径依赖它） |
| `FlagshipScreen.kt` | ① 渲染分支加 `if (useBlockPipeline) BlockSummaryView(blocks) else BriefingPanel(briefing)`；② `LaunchedEffect` 内在同一后台协程同时产出旧 `briefing` 与新 `blocks`，同帧原子更新；③ 灰度开关 `useBlockPipeline` 初值 `true`（放 `SummaryUiState`）。`BriefingPanel.kt` **完全不动**（旧分支完整保留） |

### 明确不动（红线）

- `CaptionTextNormalizer.kt` / `CaptionEngine.kt`：`rawText → normalizeFinal → displayText` 流水线**零改动**。
- `AudioPlaybackService.kt` / `MicrophoneCaptureService.kt` / 任何 `AudioTrack` / `AudioDeviceCallback`：**一行不碰**（音频红线）。
- `data/db/*`：**零改动**（Room 保持 v2，不加 migration）。
- `build.gradle.kts`：**零改动**（依赖变化为空）。
- 5-B（assets JSON 加载）、5-C（多模板打分）：**不写一行代码**（并行禁令）。

---

## 3. 核心数据流转图

```
                    ┌─────────────────────────────────────────┐
                    │ 音频采集（本棒冻结，不碰）                │
                    │ MicrophoneCaptureService → CaptionEngine │
                    └──────────────────┬──────────────────────┘
                                       │ rawText（永久不可变）
                                       ▼
                    ┌─────────────────────────────────────────┐
                    │ CaptionTextNormalizer（本棒冻结，不碰）   │
                    │ S1 叠字 → S2 热词 → S3 ITN → S4 盘古之白 │
                    └──────────────────┬──────────────────────┘
                                       │ displayText（List<String>，已归一化）
                    ┌──────────────────┴──────────────────────┐
                    │                                         │
          【旧路径 useBlockPipeline=false】        【新路径 useBlockPipeline=true】
                    │                                         │
       StructureEngine.build(segments)          StructureBlockAdapter.buildBlocks(texts)
          → Briefing（11 字段）                     → List<SummaryBlock>（5 类实体）
                    │                                         │
          StructureEngine.BriefIcon              iconKeys = BriefIcon.name
                    │                                         │
                    └──────────────────┬──────────────────────┘
                                       │ 同一后台协程（Dispatchers.Default, delay 300ms）
                                       ▼
                    ┌─────────────────────────────────────────┐
                    │ SummaryUiState（不可变 data class）      │
                    │   blocks: List<SummaryBlock>             │
                    │   useBlockPipeline: Boolean = true       │
                    │ → Repository MutableStateFlow 原子发射   │
                    └──────────────────┬──────────────────────┘
                                       │ collectAsState
                                       ▼
                    ┌─────────────────────────────────────────┐
                    │ FlagshipScreen 渲染分叉                  │
                    │  false → BriefingPanel（原样保留）        │
                    │  true  → BlockSummaryView（视觉等价）      │
                    └─────────────────────────────────────────┘
```

**关键不变式**：两条路径消费的是**同一份 displayText**；规则提取函数**共用同一套**；只有"输出数据形状"与"渲染组件入口"不同。这是双态视觉无差异的结构性保证。

---

## 4. 依赖变化声明

**空。** `build.gradle.kts` 一行不改；新增 3 个类仅用现有 Kotlin stdlib + Compose（已在依赖中）。新增测试复用已有 `junit:junit:4.13.2`。

---

## 5. 获批后分段编码顺序（每段独立可验）

1. **段 1 · 契约层**：`SummaryContract.kt`（11 enum + sealed interface + 5 实体 + SummaryUiState）。 validates：纯 JVM 单测构造 5 类实体，字段全 val。
2. **段 2 · 适配层**：`StructureBlockAdapter.kt` + `StructureEngine.buildBlocks` 入口。validates：拿真实语料跑 `buildBlocks`，输出 Block 日志，与旧 `Briefing` 逐字段比对核心文本。
3. **段 3 · 渲染层**：`BlockSummaryView.kt`，视觉参数逐项对齐 `BriefingPanel`，先做静态预览对比。
4. **段 4 · 接入与灰度**：`FlagshipScreen` 双轨分支 + `useBlockPipeline` 开关，同帧原子更新。
5. **段 5 · 出口验收**：双态截屏、456 条语料语义等价、APK 字节对比、assembleDebug + testDebugUnitTest 全绿。

---

## 6. 出口验收执行方案（针对派单令三条标准）

| 标准 | 执行方式 |
|---|---|
| ① 双态同源对比截屏（人眼无差异） | `useBlockPipeline` 提供真机可切换入口（开发者层连点标题，避免污染用户层）；同一场录音分别截图。渲染参数复用保证无差异；**发现差异先改数据映射，严禁改渲染代码凑像素** |
| ② 456 条语料语义等价 | `PipeSelfTest` 已能拉全量 `displayText`；新增 Block 日志输出，逐条对 `block 文本拼接` 与旧 `Briefing` 字段做「去首尾空白 + 全半角标点归一」后比对，期望核心文本 100% 一致（允许排版空白差异） |
| ③ 包体与编译门禁 | 记录改造前 `94,003,958` 字节；改造后 `assembleDebug` 产出精确字节，增量须 ≤ 200,400 字节；`assembleDebug` + `testDebugUnitTest` 全绿（当前 18 cases / 0 failures 为基线，须不回退） |

---

## 7. 纪律遵守声明

- ✅ 规划先行：本文件即《Phase 5-A 修改计划》，批准前不写任何实现代码。
- ✅ 并行禁令：5-B / 5-C 未动。
- ✅ 音频红线：`AudioTrack` / 音频前台服务 / `AudioDeviceCallback` 未碰。
- ✅ 熔断机制：4 项冲突均已提交「问题 + 现场证据 + 两个候选方案」。
- ✅ 依赖红线：依赖变化声明为空。
- ✅ 不造假数据：提取不到有效结构返回 `emptyList()`，UI 平滑降级占位。

**请红军裁决熔断 1–4 及软确认 S1–S2；书面批准后，按第 5 节分段推进。**

# 清听 · Phase 5-B 修改计划（规划先行产物，待红军书面批准）

> 依据《红蓝军联合签发 · Phase 5-B 正式派单令》纪律 1「先归档后规划」，本轮**只做两件事、未写一行业务实现代码**：
> ① 已在 `HANDOFF.md` 补全 Phase 5-A 封板记录、`StickyNoteBlock.label` 扩展批准记录、Phase 5-B 三项永久需求锚点（新增板块七）；
> ② 本文是基于真实源码核对后的修改计划。
>
> 已封板文件 `SummaryContract.kt`、`BriefingPanel.kt` 本棒一律不动；Room 保持 `version = 2`、零 migration；`build.gradle.kts` 零依赖变化。

---

## 一、源码核对结论（事实清单，均带路径 + 行号）

### 1.1 派单令假设 vs 真实代码

| 派单令/需求措辞 | 真实代码 | 判定 |
|---|---|---|
| 修订时标记 `isCorrected = true` | `transcript_segments.isCorrected` **已存在**（`Entities.kt:47`） | ✅ 无需改 schema |
| 更新 displayText、rawText 不可变 | `TranscriptSegmentDao.correctDisplayText(id, displayText)` **已存在**（`Daos.kt:70-71`，`SET displayText=:displayText, isCorrected=1`），但全项目**零调用** | ✅ 底座就绪，缺 UI 调用方 |
| 级联删除 | `SessionDao.deleteCascade()` **已存在**（`Daos.kt:54-58`，@Transaction 先删 segments 再删 session） | ✅ 可用 |
| 自动命名回写 title | `SessionDao.rename(id, title)` **已存在**（`Daos.kt:39-40`），当前唯一调用点是手动重命名 | ✅ 可复用，缺自动触发 |
| summaryOverride 读写 | 字段（`Entities.kt:32`）+ `updateSummaryOverride()`（`Daos.kt:43-44`）都有，**零读零写** | ✅ 底座就绪，缺 UI |
| 首页列表页 | `HomeScreen.kt` 完整可编译（394 行），已有左滑删除 + 三点「修改标题」菜单，但 **MainActivity 未接线**（`MainActivity.kt:94` 只 `setContent { FlagshipScreen() }`） | ⚠️ 需接线 + 改造左滑双按钮 |
| 详情页编辑入口 | `SessionDetail` **不存在** | ⚠️ 修订工作台需新建承载页 |
| 零新增依赖做 Markdown | 全仓无 Markdown 代码；`build.gradle.kts` 依赖清单无 rich-text 库 | ✅ 纯 Compose 自写子集可行 |

### 1.2 三个必须在计划中处理的技术真相

1. **`captionSegments` 是内存态，不是 DB Flow**（`SelfCheckRepository.kt:116, 228`，`take(50)`）。落库在 `FlagshipScreen.kt:245-258` 的增量协程，DB 用 autoGenerate id；**内存 CaptionSegment.id 与 DB segment id 不是一一对应**。
   → 修订工作台必须**独立从 DB 读** `displayTextsOfSession(sessionId)`（`Daos.kt:77-78`），改完写 `correctDisplayText`，再从 DB 重拉 displayTexts 走 `StructureBlockAdapter.buildBlocks()` 重算 blocks。**不能用内存 captionSegments 当修订数据源**。

2. **`CaptionEngine` 是单例、非重入**（`CaptionEngine.kt:34`，单一 recognizer/stream/FIFO），唯一 final 出口写死 `SelfCheckRepository.addCaptionSegment`（`:373`）。它没有"单句识别"模式，端点断句靠 VAD（`minTrailingSilence = 1.0f`，`:201`）。
   → 单句语音修订若要复用 ASR，必须启动 microphone 型前台服务 + 单例引擎，与主录音会话**不可并发**，且 final 出口需从"新增 segment"改成"回填 segment"。这触发熔断 1。

3. **APK 基线以当前实测为准**：`94,028,316` 字节（2026-12-05 11:16 构建）。5-A 验收报告里的 `94,022,344` 是 `label` 字段补丁**之前**的产物，已过时。本棒增量门禁按 94,028,316 计算。

---

## 二、熔断项（按 SOP：问题 + 现场证据 + 两个候选方案）

### 🔴 熔断 1（P0，最致命）：单句语音修订 vs 音频红线直接冲突

**问题**：派单令纪律 3 明令「严禁触碰任何 `AudioTrack`、音频前台服务或 `AudioDeviceCallback` 代码」；但核心需求 3 模式 A 要求「点击该句右侧麦克风按钮触发单句『语音修订』，复用现有离线 ASR 识别一句后替换」。二者字面冲突。

**现场证据**：
- `CaptionEngine`（`CaptionEngine.kt:34`）是单例、非重入，唯一音频数据源来自 `MicrophoneCaptureService` —— 一个 **microphone 型前台服务**（`MicrophoneCaptureService.kt:77-81`，`AndroidManifest.xml:49-52`）。
- 要让 ASR 认一句，必须启动该麦克风前台服务并 `feed48k`；没有第二条不碰服务的数据通道。
- 播放侧才是 `mediaPlayback` 服务 + `AudioTrack`（`AudioPlaybackService.kt`）；项目里**根本没有 `AudioDeviceCallback`**（grep 零命中，用的是 `AudioRecord.setPreferredDevice` 输入绑定）。

**候选方案**：
- **候选 A（推荐）**：将红线**严格解释为"含 microphone 型前台服务"**，本棒语音修订**只做键盘改字**；麦克风按钮先渲染为**禁用态 + "下一棒开放"标注**，不新增/不修改任何音频代码。单句语音修订拆到 5-B' 单独棒，待红军明确豁免后再做。
  - 优点：零音频风险，符合并行禁令与音频红线；键盘改字已满足"原稿可改"的核心诉求。
  - 缺点：模式 A 的"语音改"本棒不可用。
- **候选 B**：将红线**限定解释为"仅禁播放侧（AudioTrack / mediaPlayback 服务 / AudioDeviceCallback）"**，允许复用 microphone 输入服务。实现单句采集 → `CaptionEngine` → 等一条 final → 写 `correctDisplayText` → `shutdown()`。
  - 优点：完整交付语音改字。
  - 缺点：触碰麦克风前台服务（红线灰区）；单例不可重入，修订时主会话必须停；final 出口要从"新增"改"回填"，回归面大；与"音频红线"精神相悖。

**请红军裁决 A 或 B。未裁决前，段 6（语音改字）不施工。**

---

### 🟠 熔断 2（P1）：修订后"重算 blocks"的数据源与 id 映射

**问题**：需求要求"任一字幕句修订后自动重算 `List<SummaryBlock>`"，但 `correctDisplayText` 用的是 **DB segment id**，而内存 `captionSegments.id` 是独立自增 id，两者不对等；且 `captionSegments` 是内存态、`take(50)` 截断。

**现场证据**：`FlagshipScreen.kt:245-258` 落库用 `insertAll` 未指定 id（DB autoGenerate）；`SelfCheckRepository.kt:228` 内存段 `take(50)`；`Daos.kt:70-71` correctDisplayText 按 DB id 更新。

**候选方案**：
- **候选 A（推荐）**：修订工作台从 DB 读 segments（`displayTextsOfSession`），改完写 `correctDisplayText`，再**从 DB 重拉** displayTexts → `StructureBlockAdapter.buildBlocks()` → `setSummary()` 原子替换。修订针对历史会话，天然不碰内存态。
- **候选 B**：给内存 `CaptionSegment` 增加 DB id 字段、落库后回填，统一用一套 id。改动大、触及 Repository 状态模型与封板契约边界，不推荐。

---

### 🟠 熔断 3（P1）：自动命名的"一次性"语义与手动改名判定

**问题**：蓝军提示「进程内 `Set<Long>` 记手动改名 + 重启后依 `title != "未命名会谈"` 判定」。但自动命名一旦把默认名改成语义标题，重启后也满足 `title != 默认名`，会被判为"已改名"——这与"自动命名一次性"其实自洽，但需明确语义，否则实现时会纠结"内容变了要不要再自动命名"。

**现场证据**：`sessions` 无 `isManuallyRenamed` 字段（`Entities.kt:18-33`），Room v2 禁加列；`buildHeadline()`（`StructureEngine.kt:390-411`）把"未命名会谈"视为未命名。

**候选方案**：
- **候选 A（推荐）**：**自动命名一次性**——仅当 `title == "未命名会谈"` 且存在有效 `TitleBlock` 时回写一次；进程内 `Set<Long>` 记手动改名，重启后靠 `title != 默认名` 兜底防止覆盖手动改名。与蓝军提示一致，逻辑自洽。
- **候选 B**：每次标题变化都覆写（除非在手动改名 Set 内）——重启后无法区分自动/手动改名，会覆盖用户手动改名，违背铁律。不推荐。

---

## 三、软确认（不阻塞，采纳即在计划执行）

- **S1 · summaryOverride 内容格式**：`Entities.kt:28-31` 注释写"JSON 覆盖层"，但派单令要求存 Markdown。建议：实际存 **Markdown 纯文本**（更贴合"直接编辑纪要"），仅更新注释措辞（注释非封板文件，字段本身不动）。
- **S2 · Markdown 子集**：采纳蓝军边界——`#`/`##`/`###` 标题、`>` 引用、`-` 无序列表、`**` 加粗、换行，其余原样渲染；纯 Compose，零第三方库。
- **S3 · 左滑「修改」的语义**：现有三点菜单「修改标题」只改名；新左滑「修改」进**双模修订工作台**。建议：左滑修改进工作台，工作台内保留"改标题"小入口，两者不冲突。
- **S4 · 状态托管**：页面切换用 `MainActivity` 层 `mutableStateOf<Route>`（Home ↔ Flagship），沿用单 Activity 状态驱动，**不引入 navigation-compose**。

---

## 四、拟新增 / 修改文件清单

### 新增（4 个）
| 文件 | 职责 |
|---|---|
| `summary/MarkdownLite.kt` | 纯 Compose Markdown 子集渲染组件 + `blocksToMarkdown(List<SummaryBlock>)` 格式化函数（blocks → `# 标题` / `> 📌 核心议题` / `- 时间·要点`） |
| `SessionRevisionSheet.kt` | 双模修订工作台 `ModalBottomSheet`：Tab A 原稿逐段修订（键盘改字 + 麦克风按钮占位）、Tab B Markdown 编辑与保存 |
| `SessionDetail.kt`（可选） | 会话详情/回看承载页；若采用"列表直接进修订工作台"可省略，改由 HomeScreen 回调直开 Sheet |
| `清听_Phase5B出口验收记录.md` | 出口验收三条标准的实测记录（图片/日志/字节数） |

### 修改（4 个）
| 文件 | 改动点 | 红线检查 |
|---|---|---|
| `MainActivity.kt` | `setContent` 加 `Route` 页面状态，接通 `HomeScreen` ↔ `FlagshipScreen`；底部胶囊"开始录音"进工作台 | 不碰音频；零依赖 |
| `HomeScreen.kt` | `SwipeSessionRow` 加青绿圆形「修改」按钮（与红删除并排）、加 `onRevise(id)` 回调；删除保留二次确认 + `deleteCascade` | 不碰封板文件 |
| `FlagshipScreen.kt` | ① 自动命名回写（buildBlocks 后取首个非空 TitleBlock，条件回写 rename）；② `summaryOverride` 非空时优先渲染 Markdown 分支；③ 接入修订工作台入口 | 不改文本管道；不碰音频 |
| `HANDOFF.md` | 已更新（本轮第一步）；出口验收后补一条 5-B 封板记录 | — |

### 明确不动（封板 / 红线）
`SummaryContract.kt`、`BriefingPanel.kt`、`StructureBlockAdapter.kt`、`BlockSummaryView.kt`、`build.gradle.kts`、`data/db/*`（v2 零 migration）、所有音频服务（`AudioPlaybackService` / `MicrophoneCaptureService` / `CaptionEngine`）。

---

## 五、状态流转图

```
App 启动
   │
   ▼
MainActivity.setContent { Route 状态 } ── 初始 ──▶ HomeScreen（会话列表）
   │                                                  │
   │                                                  ├─ 底部「开始录音」──▶ FlagshipScreen（工作台）
   │                                                  │       │
   │                                                  │       ├─ 录音中：captionSegments 累积 → 增量落库(DB)
   │                                                  │       ├─ 防抖重算：buildBlocks → setSummary(blocks)
   │                                                  │       ├─ 【自动命名】首个有效 TitleBlock 且
   │                                                  │       │    title=="未命名会谈" → rename() 一次
   │                                                  │       └─ 【渲染优先】summaryOverride 非空？
   │                                                  │            ├─ 是 → MarkdownLite 渲染人工修订版（跳过 blocks）
   │                                                  │            └─ 否 → BlockSummaryView / BriefingPanel（灰度）
   │                                                  │
   │                                                  ├─ 左滑会话 ──▶ [青绿修改] [红删除]
   │                                                  │       ├─ 删除 → 二次确认 → deleteCascade()（事务级联）
   │                                                  │       └─ 修改 → SessionRevisionSheet（双模工作台）
   │                                                  │              ├─ Tab A 原稿：
   │                                                  │              │    DB 读 displayTexts → 改字 →
   │                                                  │              │    correctDisplayText(isCorrected=1)
   │                                                  │              │    → 从 DB 重拉 → buildBlocks → setSummary
   │                                                  │              │    ⚠️ rawText 全程不可变
   │                                                  │              └─ Tab B 纪要：
   │                                                  │                   summaryOverride 空？
   │                                                  │                   空 → blocksToMarkdown(blocks) 作初值
   │                                                  │                   非空 → 直接加载 Markdown
   │                                                  │                   保存 → updateSummaryOverride()
   │                                                  │                   → 返回后详情页优先渲染人工版
   │                                                  └─ 点会话项 → （可选）SessionDetail 回看
   │
   └─ 返回首页 ◀────────────────────────────────────── FlagshipScreen 顶部返回
```

---

## 六、依赖变化声明

**空。** `build.gradle.kts` 一行不改，无 `navigation-compose`、无 Markdown 库、无 Lottie/图表库、无新增多密度 PNG。零新增第三方依赖满足派单令红线。

---

## 七、分段施工顺序（待批准后逐段执行，每段独立可验）

| 段 | 内容 | 独立验证 |
|---|---|---|
| 1 | MainActivity 页面状态 + HomeScreen 接线 + 左滑双按钮（修改回调先空实现） | 真机：首页可见、左滑露双按钮、删除可用、底部胶囊进工作台 |
| 2 | 自动命名回写（FlagshipScreen + Set/判定） | 真机：新录音生成标题后列表显示语义标题；手动改名后不被覆盖 |
| 3 | 双模工作台骨架（SessionRevisionSheet + Tab 切换 + 改标题入口） | 真机：左滑修改打开工作台，两 Tab 可切 |
| 4 | 模式 A 原稿修订（DB 读 + correctDisplayText + 从 DB 重算 blocks） | 真机：键盘改字生效、rawText 不变、blocks 同步更新 |
| 5 | 模式 B Markdown（MarkdownLite + blocksToMarkdown + summaryOverride 读写 + 优先渲染） | 真机：Markdown 保存后详情页优先显示人工版、不被重算覆盖 |
| 6 | 语音改字（**仅在熔断 1 裁决为候选 B 时施工**） | 真机：单句识别回填、主会话不并发 |
| 7 | 出口验收（三条标准全跑） | 见第八节 |

---

## 八、出口验收方案（派单令第三节三条标准）

1. **真机全链路截图/录屏实证**（4 项）：
   - ① 新录音生成有效纪要 → 列表显示语义标题（非"未命名会谈"）；
   - ② 左滑露 `[青绿修改][红删除]` 双圆形按钮，级联删除可用；
   - ③ 原稿键盘改字生效且 `rawText` 保持原始识别值（DB 比对）；
   - ④ Markdown 保存后详情页优先显示人工版、规则引擎重算不覆盖。
2. **包体与编译门禁**：
   - APK 基线 **94,028,316 字节**（当前实测，非 5-A 旧值），增量 ≤ 200KB；
   - `assembleDebug` + `lintDebug` + `testDebugUnitTest` 全绿，单测基线 **28 cases / 0 fail** 不回退（新增 Markdown/自动命名单测另计）。
3. **回归**：`PipeSelfTest` 双态语义等价（16 会话等价 16）不回退。

---

## 九、交给红军的裁决清单（请逐条批复）

1. **熔断 1**：选 **A（推荐，语音改字推迟到 5-B'）** 还是 **B（本棒做，红线限定为播放侧）**？
2. **熔断 2**：选 **A（推荐，从 DB 重拉重算）** 还是 **B（统一 id 模型）**？
3. **熔断 3**：选 **A（推荐，自动命名一次性）** 还是 **B（每次覆写）**？
4. **软确认 S1–S4**：是否全部采纳推荐方案？
5. 文件清单、分段顺序、验收方案是否有增删？

红军书面批准后，宝弟按第七节分段施工，每段独立回传验证，不一把梭。

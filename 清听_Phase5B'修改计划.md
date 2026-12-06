# 「清听」Phase 5-B' 修改计划（防误触精修 + 单句语音修订）

> 编制：宝弟（WB）｜2026-12-05
> 依据：《Phase 5-B' 正式派单令》（红军签发，主副双驾防打圈纪律首次启用）
> 性质：**规划先行产物，未写一行业务实现代码**。待红军书面批准后分段施工。

---

## 一、真实源码核对事实表（全部为当日实测行号）

### 1.1 基线
| 项 | 实测值 |
|---|---|
| APK | **94,207,524 字节**（构建 2026-12-05 15:17:09，versionCode 11 / 0.4.0-phase4）|
| 单测 | **33 cases / 0 failures** |
| 封板文件 | `summary/SummaryContract.kt`、`summary/StructureBlockAdapter.kt`、`summary/BlockSummaryView.kt`、`BriefingPanel.kt`（本棒零改动）|
| SDK | compileSdk/targetSdk = 36，minSdk = 29（`app/build.gradle.kts:10-16`）|

### 1.2 任务①：管理态隐藏主 FAB
- 底部悬浮「开始录音 / 录音进行中」胶囊：`HomeScreen.kt:206-228`（`liveSessionId > 0L` 时显示「录音进行中」）。
- 当前**无** `manageMode` 判断 → 勾选底部记录时会误触。
- `manageMode` 状态已存在于 `HomeScreen.kt`（5-B.1 引入），改造点单一。

### 1.3 任务②：顶栏「删除 / 完成」热区
- **【熔断 0 · 测量漂移】**：派单令写「当前净距 14dp（41px）」，实测 `HomeScreen.kt:154` 是 **`Spacer(Modifier.width(20.dp))`**。以真实源码为准：从 20dp 拉开至目标值，不是从 14dp。

### 1.4 任务③：单句语音修订（音频侧关键事实）
| 事实 | 位置 | 结论 |
|---|---|---|
| `CaptionEngine` 是 object 单例、非重入；`@Volatile running`（:74）、`feed48k()`（:236）唯一入口、`resetSession()`（:297）、`running=false`（:308）、`recognizer=null`（:315）| `CaptionEngine.kt` | **不可与主会话共用实例**（状态污染风险）|
| 模型路径 `fun modelDir(ctx)`（:82）/ `hotwordsFile(ctx)`（:86）/ `punctDir(ctx)`（:89）均为 **public** | 同上 | ✅ 可直接复用，模型文件零拷贝 |
| OnlineRecognizer config（modified_beam_search / 热词钩子 / EndpointConfig rule1=1.0s rule2=2.0s rule3=20s）内联在 `start()` 里（:190-214），**private** | 同上 | 新识别器需自建同构 config（少量复制，见熔断 2）|
| AudioRecord：VOICE_RECOGNITION / 48kHz / 16-bit / 单声道 / FRAME_SIZE=256≈5.3ms | `MicrophoneCaptureService.kt:46-50` | 单句采集沿用同源配置 |
| `Resampler48kTo16k` **无参构造可独立实例化**，类注释明确「每轮 start 时新建实例，杜绝历史样本泄入」| `Resampler48kTo16k.kt` | ✅ 每次点击新建、结束即弃 |
| 主会话运行状态：`ServiceStatus { NOT_STARTED, STARTING, RUNNING, START_FAILED, CRASHED }`，`st.micStatus`（StateFlow :95）+ `setMicStatus()`（:261）| `SelfCheckRepository.kt` | ✅ 并发互斥的现成判据 |
| 采集服务：microphone 型前台服务，`onDestroy`（:296）| `MicrophoneCaptureService.kt` | 只读其状态，**不改其代码** |
| 修订 DAO：`correctDisplayText(id, text)`（Daos.kt:71）、`displayTextsOfSession(sessionId)`（:78）| `data/db/Daos.kt` | ✅ 全部现成，零 schema 改动 |
| 麦克风按钮现状：禁用态占位「🎙 语音改字 · 下阶段接入」（:257-263）| `SessionRevisionSheet.kt` | 本棒解锁的起点 |

---

## 二、三大任务设计方案

### 任务 1：管理态隐藏主 FAB（低风险，纯 UI 条件）
- 改 `HomeScreen.kt` 底部胶囊外层：`if (!manageMode) { …现有胶囊… }`。
- 管理态下列表视野完整、无误触面。退出（完成/删除清空）自动恢复。
- 录音中进入管理态：胶囊一并隐藏，但**录音不中断**（会话仍在跑，`liveSessionId` 不变）；完成退出后胶囊恢复显示「录音进行中」。

### 任务 2：顶栏「删除 / 完成」防误触（推荐候选 B：左右分置）
- **候选 A（最小改）**：`Spacer(20.dp)` → `28.dp`（≥24dp 达标）。
- **候选 B（推荐）**：左右分置——「删除」移到**左上角**（标题左侧），「完成」留在右上角。物理距离拉满，单手误触在几何上不可能；京东管理态也是类似分置。
- 两案均只动 `HomeScreen.kt` 顶栏区，红军二选一（默认按 B 施工）。

### 任务 3：单句语音修订（新增 `SingleShotRecognizer.kt`，独立实例方案）

**状态机**：
```
IDLE ──点🎙且主会话空闲──▶ RECORDING ──VAD rule1(尾静音1.0s)或6s超时──▶ FINALIZING
 ▲                                                                    │
 └────────释放全部资源（record.stop/release、stream.release、rec.release）◀──┘
```
- **进入前置校验（安全隔离铁律）**：`st.micStatus != RUNNING`，否则 Toast「请先停止主会话录音」并拒启。
- **互斥反向锁**：`SelfCheckRepository` 新增 `singleShotActive: Boolean`（StateFlow 字段 + setter）；`FlagshipScreen.startQingTing()` 启动前校验，单句进行中禁止主会话启动。
- **采集**：前台 Activity 内新建独立 `AudioRecord`（VOICE_RECOGNITION/48k/单声道/256帧，同源配置）；专用 IO 线程阻塞 read → 新建 `Resampler48kTo16k()` 实例 → `acceptWaveform(16000)`。
- **收口**：复用同构 EndpointConfig（rule1 尾静音 1.0s 即一句说完）；兜底 6s 硬超时；两者任一命中即停。
- **落库**：`isInputFinished` 取 final 文本 → 非空则 `correctDisplayText(id, text)`（`isCorrected=1`，`rawText` 永不触碰）→ 从 DB `displayTextsOfSession` 重拉 → `StructureBlockAdapter.buildBlocks()` → `onRevised` 原子刷新。
- **资源释放时序（防残余帧泄露）**：`record.stop()` → `record.release()` → `stream.release()` → `rec.release()` → 线程 join → `singleShotActive=false`，全部在 finally 中保证。
- **播放侧零触碰**：不 import、不调用 `AudioTrack` / `AudioPlaybackService` / 啸叫熔断任何符号。
- **前台服务说明**：单句采集发生在前台 Activity 内（修订 Sheet 是 App 内 ModalBottomSheet），Android 11+ 仅限制**后台**麦克风访问，短时前台采集无需再起 microphone 前台服务。【推断，真机验收①验证】

### 熔断项（需红军裁决）
| # | 冲突 | 候选方案 |
|---|---|---|
| 0（软）| 派单令写间距 14dp，实测 20dp | 按「≥24dp」目标从 20dp 调整即可，措辞漂移不影响方案 |
| 1 | 派单令写「复用现有 CaptionEngine」，但它是非重入单例，共用实例有状态污染风险 | **A（推荐）**：独立 `SingleShotRecognizer` 实例，复用 `modelDir()/hotwordsFile()` 公开路径与同一 sherpa-onnx 引擎，不复用单例状态；**B**：强行共用单例（需主会话停止后 reset 复用，风险高）|
| 2（软）| OnlineRecognizer config 内联在 `CaptionEngine.start()` 私有段 | 复制一份同构 config（~25 行）到新文件，不改 CaptionEngine；5-B'' 可再收敛，本棒不动它 |

---

## 三、文件修改清单

| 类型 | 文件 | 改动 |
|---|---|---|
| 新增 | `SingleShotRecognizer.kt` | 单句识别器（状态机 + 采集 + 收口 + 资源释放）|
| 修改 | `SessionRevisionSheet.kt` | 解锁麦克风按钮，接入 SingleShotRecognizer，识别结果走既有保存链 |
| 修改 | `HomeScreen.kt` | ① manageMode 隐藏 FAB；② 顶栏删除/完成分置（候选 B）|
| 修改 | `SelfCheckRepository.kt` | `singleShotActive` 字段 + setter（并发互斥）|
| 修改 | `FlagshipScreen.kt` | `startQingTing()` 前校验 `singleShotActive` |
| 新增 | `app/src/test/.../SingleShotStateTest.kt` | 状态机/收口条件单测（纯 JVM 可测部分）|
| **零改动** | 封板 4 文件、`MicrophoneCaptureService.kt`、`AudioPlaybackService.kt`、`CaptionEngine.kt`、`build.gradle.kts`、Room schema | — |

**依赖变化声明：空。** `build.gradle.kts` 零改动。

---

## 四、分段施工（批准后执行）

1. **段 1**：任务① FAB 隐藏 + 任务② 顶栏分置（纯 UI，独立可验：真机进管理态截图）
2. **段 2**：`SelfCheckRepository.singleShotActive` + `FlagshipScreen` 互斥校验
3. **段 3**：`SingleShotRecognizer.kt` + 状态机单测
4. **段 4**：`SessionRevisionSheet` 解锁麦克风按钮，接通识别→落库→重算链
5. **段 5**：出口验收（见下）

**2 次失败熔断（本棒启用）**：同一编译报错/单测失败连续 2 轮未过 → 停手，输出 `【熔断触发：请求豆包只读会诊】` + 报错堆栈 + 改动片段。

## 五、出口验收方案

1. 真机截图（`screencap -p` 二进制安全 + 同包同环境 + 7 项元数据）：
   - ① 管理态下底部**无**「开始录音」胶囊（隐藏生效）；
   - ② 管理态顶栏「删除」左置/「完成」右置（或 ≥24dp 间距），标注实测像素；
   - ③ 单句语音修订：点🎙→说话→自动收口→该句 displayText 更新（展示改前/改后），并验证：主会话录音中点🎙被拒、识别结束后无残余采集（protect.log 可查启停边界）；
2. 门禁：APK ≤ 94,407,524（+200KB）；`assembleDebug`+`lintDebug`+`testDebugUnitTest` 全绿，33 项零回退（新增单测另计）；
3. `HANDOFF.md` 板块七补 7.6（5-B'）记录。

---
*宝弟（WB）待红军书面批准（含熔断 1 的 A/B 裁决）后分段编码。*

---

## 八、预审 8 项补充澄清（2026-12-05，回应灰军找茬预审 + 红军《规划补充澄清令》）

> 以下 8 条为书面定案，红军批准后与本计划正文同等生效；与正文冲突之处以本节为准。

### 1. 顶栏热区与删除确认（回应阻断 1）
- **采纳灰军洞察，放弃「删除移左上角」**：左上角是用户心理上的"返回"热区，放破坏性按钮反增误触。定案为**候选 A**：保持右上角双按钮布局，间距从现状 `20.dp`（HomeScreen.kt:154）扩大至 **`28.dp`**（≥ 24dp / 72px 门禁），左上角管理态下保持空白、不放任何按钮。
- **删除二次确认弹窗已存在且继续生效**：列表「删除」与左滑「删除」均走 `pendingDelete` + `AlertDialog`（HomeScreen.kt:238-257，实测已落盘）；管理态顶栏「删除」**同样复用该弹窗**——勾选多选时弹窗文案列出所选条数，确认后才执行级联删除。三入口一个确认闸，无一漏网。

### 2. 完整状态机与 FINALIZING 兜底超时（回应阻断 2）
- 状态机定案：`IDLE → RECORDING → FINALIZING → IDLE`，独立异常出口 **`ABORTED`**（取消 / 硬超时 / 异常 / 主会话抢占），`ABORTED` 处理完资源后一律回 `IDLE`。
- **代际令牌（generation token）**：`SingleShotRecognizer` 内持 `AtomicLong token`，每次 `start()` 递增；识别 worker 启动时快照当时令牌，凡回调（VAD 收口 / 超时收口 / `finalize()` 出结果）提交结果前先比对令牌——**令牌不一致直接丢弃**，绝不写入 `correctDisplayText`。用户连点两次🎙或快速取消时，旧线程迟到的结果不会污染任何句子。
- **FINALIZING 硬超时 3000ms**：进入 FINALIZING 即起超时计时，`finalize()` 出结果或超时先到者胜；超时走 `ABORTED`（Toast「识别未完成，请重试」），**无论成败都释放互斥锁并复位 `singleShotActive`**——单句推理卡死不可能锁死主会话录音。

### 3. 长句截断提示与噪声收口策略（回应阻断 3）
- 硬上限从 6s 放宽至 **`10s`**；触发硬上限属"强制收口"（非 VAD 正常断句），**必显 Toast**：「单句已达时长上限，已自动收口，请核对末尾」，杜绝静默丢字。
- **车间/展会底噪下的统一行为**：VAD 尾静音阈值（rule1 ≈1.0s）在持续底噪下可能始终不触发，此时唯一收口路径就是 10s 硬上限 → 强制收口 + 提示。即：**任何情况下采集都有界（≤10s）、任何收口都有用户可见反馈**——正常 VAD 收口不提示（避免打扰），强制收口必提示。识别质量因截断受损的部分，由既有「点击改字」通道兜底（修订工作台本来就为改字而设）。

### 4. 线程停机与资源释放严格时序（回应阻断 4，致命级修正，全文采纳）
修正后的 `finally` 顺序（与原计划相比，`rec.release` 移到 `join` 之后）：
```
1. record.stop()                // 先唤醒阻塞中的 read()，让 worker 自然退出循环
2. stopped = true（volatile 标志）
3. workerThread.join(1500)      // 带超时，防 UI ANR；超时则放弃等待（隔离而非卡死）
4. record.release()             // 确认 worker 已退出（或超时隔离）后才释放底层资源
5. stream.release()             // （同一时序约束）
6. rec.release()
7. singleShotActive = false     // 最后复位互斥锁
```
原理：AudioRecord.read 阻塞在工作线程时释放 native 资源 = use-after-free 随机崩溃；`stop()` 先行 + `join` 确认退出后，释放动作不再有并发读者。

### 5. 录音中进管理态的提示与停止路径（回应高危 1）
- 现状事实：底部胶囊文案本就区分 `liveSessionId > 0L`（「录音进行中」）与否则（「开始录音」）。
- **定案**：管理态下胶囊整体隐藏（防误触铁律不变），但在**原胶囊位置替换为一条非可点击的浅青绿底提示条**：「后台录音进行中 · 退出管理后可停止」——位置不变所以用户肌肉记忆不丢失，但整条不可点、勾选底部记录零误触风险。退出管理态后提示条还原为可点胶囊。
- 措辞采用「后台会话/录音进行中」而非声称"已暂停"——录音**从未停止**，提示绝不让用户误以为停了。主会话的启停仍只能通过工作台操作，管理态内不提供停止入口（保持单一停止路径，防管理态里误停长会话）。

### 6. 管理态 contentPadding 防跳动（回应高危 2）
- 现状事实：`LazyColumn contentPadding bottom = 120.dp` 已配置（HomeScreen.kt:173，为胶囊预留）。
- **定案：管理态下该值保持 `120.dp` 不变**——胶囊隐藏虽让底部出现空区，但列表位移恒为 0px（满足灰军 FAB-1.7 零跳动门禁），且底部多出的留白正好成为管理态的安全触控缓冲（防手掌误触最后一行勾选圈）。不做"管理态动态收窄 padding"的优化，稳定优先。

### 7. 单一麦克风原子仲裁点（回应高危 3）
- **定案：`SelfCheckRepository` 新增 `AtomicReference<MicOwner>` 仲裁器**，`MicOwner` 枚举 `NONE / MAIN_SESSION / SINGLE_SHOT`：
  - `startQingTing()`：`compareAndSet(NONE, MAIN_SESSION)` 失败即拒启（说明单句持有中）；
  - 单句 `start()`：`compareAndSet(NONE, SINGLE_SHOT)` 失败即拒启（说明主会话持有中，UI Toast 提示）;
  - 双方释放时一律 `set(NONE)`。
  - CAS 单点仲裁，从根上消灭原方案"双向布尔 check-then-act"的竞态窗口。仓库既有 AtomicLong/AtomicBoolean 惯例（SelfCheckRepository.kt:163-167），风格一致。
- **后台自动拉起排查声明**：全仓 `startForegroundService`/`startService` 对采集服务的调用点仅 `startQingTing()` 一处（FlagshipScreen），修订工作台期间不存在任何后台拉起主采集的路径；BootReceiver 等开机拉起机制本工程没有。

### 8. 目标句 ID 快照锁定与入口范围声明（回应高危 4 + 建议 3）
- **快照锁定**：点击🎙瞬间即捕获 `targetSegmentId` 与 `targetSessionId` 存入本次单句会话（不可变 val，非读 UI 态）；结果落库前**二次校验**：`db.transcriptSegmentDao()` 按 id 重查该行且 `sessionId` 匹配，行已不存在或归属不符则丢弃结果（Toast「原句已变化，本次识别未写入」）。配合澄清 2 的令牌机制，构成"身份令牌 + 落库前复核"双保险。
- **入口范围写死**：单句语音修订唯一 UI 入口 = `SessionRevisionSheet` Tab A 原稿逐段列表内每句右侧🎙按钮。Tab B（Markdown）、详情页、首页、工作台一律无此入口；不做全局浮窗、不做长按菜单扩展。范围即安全边界，后续若要扩入口须走新派单令。

---
*八项澄清补齐，宝弟（WB）待红军书面批准后按正文第五节 5 段顺序开工。*

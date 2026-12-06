# 「清听」App 工程交接与全景复盘（HANDOFF.md）

> **文档性质**：工程宪法 / 交接基线 / 事故档案。不是邀功报告，也不是产品宣传页。  
> **文档生成时间**：2026-12-05 10:30（GMT+8）  
> **工程根目录**：`P:\APP\HearAssistSelfCheck`  
> **真实源码基线**：`versionCode = 11`，`versionName = 0.4.0-phase4`  
> **事实优先级**：当前源码 > 真机取证 > 工作日志 > 旧 README / 旧 HANDOFF / 口述转述。  
> **状态标记**：【已实测】有真机或自动测试证据；【已实现】源码存在且调用链完整；【推断】基于代码逻辑判断，未在目标设备复验；【待验证】需要真机或用户实测；【未完成】源码中不存在或只有半成品。

---

## 0. 十分钟速览：新接手者先读这里

### 0.1 一句话定位

「清听」是一个**100% 纯离线**的 Android 听障沟通辅助 App：用单麦采集 + 骨传导/蓝牙耳机耳返帮助听障商务人士「听见」，同时用离线 ASR 实时出字幕，并把会谈内容增量渲染成图文结构化纪要。

### 0.2 当前入口与运行骨架

```text
MainActivity.kt
  └─ setContent { FlagshipScreen() }        ← 当前唯一真正接入的页面
       ├─ 双档切换：纪要 / 字幕
       ├─ 启动/停止清听：双前台服务 + ASR + 字幕 + 纪要
       └─ 调音面板：用户层 + 连点标题 5 次的开发者层

MicrophoneCaptureService.kt  （foregroundServiceType=microphone，通知 1001）
AudioPlaybackService.kt      （foregroundServiceType=mediaPlayback，通知 1002）
CaptionEngine.kt              （48k→16k、VAD、sherpa-onnx 流式识别、标点）
CaptionTextNormalizer.kt      （四层显示文本管道）
StructureEngine.kt            （离线规则引擎，生成 Briefing）
BriefingPanel.kt              （头图 / 胶带便利贴 / PART 时间轴等 Compose 模板）
```

`HomeScreen.kt` 已经写了首页纪要清单、左滑删除、重命名和开始录音按钮，但**没有被 `MainActivity` 调用**；`SessionDetail` 不存在。因此当前 App 启动后直接进录音主屏，而不是纪要列表页。

### 0.3 当前最关键的五条红线

1. **产品名只能是「清听」**，不得回退到「辅听」；`applicationId` 仍为 `com.paoge.hearassist.selfcheck`，这是工程标识，不是产品名。
2. **100% 纯离线**：源码、模型、规则、纪要、热词都在本机；禁止把字幕/录音/会议内容发往任何外部服务。
3. **`rawText` 永久不可变**：ASR 原文只增不改；任何纠错只能改 `displayText`，并写入热词/修订层。
4. **音频安全优先于功能完整**：外放、通话、路由偏离、无耳机、静音耳返等状态必须物理断流，不允许把环回声音灌进扬声器形成啸叫。
5. **用户看得见的 UI，必须先找参照物再动手**；模板必须按截图实测颜色、位置、角度，不接受“看起来差不多”。

### 0.4 当前版本状态（2026-12-05 实测）

| 项 | 当前状态 |
|---|---|
| 构建 | `assembleDebug` + `lintDebug` + `testDebugUnitTest` 于 2026-12-05 复核通过，`BUILD SUCCESSFUL` |
| 单元测试 | **28 项**，`0 failures`（文本管道 18 + 契约 5 + 适配 5） |
| 已装机 | debug APK 装在一加 15；手机内模型与取证文件齐全 |
| 数据库 | Room **version = 2**，不是旧文档里的 version = 1；本棒禁止再加 migration |
| ASR | 只有 sherpa-onnx 中英流式槽位；**Whisper 多语种槽位尚未在源码中出现** |
| Phase 4 上半程 | 已经实现并装机 |
| Phase 4 下半程 | 四层文本管道 + 热词预设已完成；**`SummaryUiState` 原子联动重绘已由 Phase 5-A 完成**；纠错 UI、HTML 导出、双色对比条仍未完成 |
| **Phase 5-A（三层解耦底座）** | **已双签封板并装机**：`SummaryContract` / `StructureBlockAdapter` / `BlockSummaryView` + 灰度双轨，双态内容区逐像素 0 差异、16 会话语义等价、APK 仅增 18KB |
| 首页清单/左滑删除/纪要可编辑 | `HomeScreen` 完整实现但未接线；字段/DAO 全就绪（`isCorrected` / `correctDisplayText` / `summaryOverride` / `deleteCascade` 均有），**Phase 5-B 待接通 UI 层** |

### 0.5 接手后首先不要相信的旧说法

- `README.md` 与 `HANDOFF_TO_*.md` 中“当前 versionName 0.3.0-phase3”的说法已过时。
- `Entities.kt`、`FlagshipScreen.kt`、旧交接文档中“Room version = 1 一步到位”的注释已过时；真实代码是 **version = 2 + MIGRATION_1_2**。
- `mipmap-anydpi-v26/ic_launcher.xml` 的注释仍写“深翡翠绿背景 / 主体 69.4%”，但当前实际资源是**白底 + 描边版**，主体按真机可见框 0.72 缩放校准。
- 任何声称“Whisper 已部署”“HTML 导出已完成”“首页已接线”的旧描述都不能采信；以本文件的状态表为准。

---

# 板块一：产品定位与终极目标

## 1.1 解决的核心场景

目标用户是**听障商务人士**，典型场景：

- 面对面商务洽谈：如供应商来访、模具/报价/交期/质量协调；
- 办公会议：多人发言、需要实时字幕与会后纪要；
- 电话/临时通话：听障用户尤其需要字幕，但耳返必须立刻让路，避免啸叫；
- 外贸/制造现场：行业词（投模、锯齿刀、MOQ、FOB、CNC）识别错误代价高，必须支持事后纠错与词库沉淀。

产品不是“录音笔”，也不是单纯“助听器”。它同时解决三件事：

1. **Listen**：把对方声音安全送进耳朵；
2. **Look**：把语音实时变成可读字幕；
3. **Learn**：把会谈沉淀成可检索、可修订、可导出的结构化纪要。

## 1.2 交互目标

### 底部：极简操作，拇指黄金热区

用户在会中只应该做最少的动作：

- 开始/停止清听；
- 切换增强耳返 / 静音耳返；
- 调整“耳机里听到自己说话有多大声”；
- 查看一行人话状态：通话中已自动暂停 / 当前是外放已静音 / 耳机播放中 / 未接耳机。

工程师诊断信息（路由枚举、引擎日志、蓝牙输出细节、英文状态常量）不得出现在用户层；现在已收进“连点标题 5 次”的开发者层。

### 上半屏：内容极丰富，向微信 AI 录音笔对齐

目标是“实时生长、图文并茂的结构化商务工作台”：

- 头图区：分类小标签、大字标题、两行摘要；
- 核心议题：手账胶带便利贴 + 多个议题词；
- 行业线框图标：按关键词匹配的青绿色 2dp 自绘图标；
- 章节卡：`PART 01` 虚线环徽章 + 纵向时间轴 / 关键要点卡；
- 后续目标：双色比例对比条、待办清单、问答卡、会后长卷与 HTML 导出。

关键认知：**微信录音笔的版式是“内容路由”，不是随机模板**。同样内容必须永远得到同样版式；随机会让用户怀疑数据被改、导出内容前后不一致、错误无法复现。

## 1.3 不可动摇的三大底线

| 底线 | 工程含义 | 违反后果 |
|---|---|---|
| 100% 纯离线 | 模型、ASR、标点、规则引擎、热词、纪要都在本机；不引入网络请求或云端摘要 | 商业机密出网，产品定位失效 |
| 商业机密绝不出网 | 字幕、录音、会话标题、公司名、客户词库不得上传；导出 HTML 也必须内联 CSS/SVG | 客户信任崩塌 |
| 单麦 + 骨传导物理天花板 | 近场空气直达声与蓝牙 A2DP/LE Audio 延迟无法用软件完全消除；双路声音会重影 | 强行“既听到环境又耳返”会失败；必须接受静音耳返 + 纯字幕高频模式 |

产品层面还必须承认一个事实：**微信云端大模型能写出“托马斯到访：借投模把锂电工具做起来”这类标题，纯离线规则引擎写不出同等质量的漂亮话**。当前系统的标题策略是“诚实优先”，没有证据时写“加工细节确认：厚度 · 双线”，不编造。

---

# 板块二：核心技术架构与已锁死红线

## 2.1 源码地图

```text
P:\APP\HearAssistSelfCheck\
├─ app\build.gradle.kts                     # 构建版本、依赖、ABI
├─ app\src\main\AndroidManifest.xml         # 权限、Activity、双前台服务
├─ app\src\main\java\com\paoge\hearassist\selfcheck\
│  ├─ MainActivity.kt                       # 单 Activity 入口、权限、启动链、setContent
│  ├─ FlagshipScreen.kt                     # 当前真正的主屏：录音/字幕/纪要双档/调音面板
│  ├─ HomeScreen.kt                         # 首页纪要清单（已写，未接线）
│  ├─ QingTheme.kt                          # 共享设计令牌
│  ├─ SelfCheckRepository.kt                # UI 状态、LoopbackBus、AudioWorkerBus、指标节流
│  ├─ MicrophoneCaptureService.kt           # 48k 采集、通话自判、DSP/ASR 旁路
│  ├─ AudioPlaybackService.kt               # AudioTrack 播放、路由/通话/啸叫保护
│  ├─ Resampler48kTo16k.kt                  # 96-tap windowed-sinc 重采样
│  ├─ DspChain.kt                           # HPF/PEQ/噪声门/Ducking/增益/限幅
│  ├─ CaptionEngine.kt                      # sherpa-onnx 流式 ASR、VAD、标点、final 定格
│  ├─ CaptionOverlay.kt                     # 悬浮字幕窗
│  ├─ CaptionTextNormalizer.kt              # 四层显示文本管道
│  ├─ HotwordStore.kt                       # 热词库内存快照与 Room 读写
│  ├─ IndustryLexicon.kt                    # 行业预设与候选词
│  ├─ StructureEngine.kt                    # 离线规则引擎，生成 Briefing
│  ├─ BriefingPanel.kt                      # 结构化纪要模板渲染
│  ├─ ProtectLog.kt                         # 音频保护事件落盘取证
│  ├─ PipeSelfTest.kt                       # debug 包真实语料管道自测
│  ├─ PreviewInject.kt                      # debug 视觉预览语料注入
│  ├─ PermissionHelper.kt                   # 权限与设置页跳转
│  └─ data\db\
│     ├─ AppDatabase.kt                     # Room version=2 + MIGRATION_1_2
│     ├─ Entities.kt                        # 三张表实体
│     └─ Daos.kt                            # 会话/字幕/热词 DAO
├─ app\src\test\...\CaptionTextNormalizerTest.kt   # 18 项 JVM 单测
├─ app\src\main\res\mipmap-*\                # 1A 白底描边版 Launcher 图标
└─ tools\                                   # 图标生成、模型部署、证据图等脚本/资产
```

## 2.2 双前台服务与保活设计

Manifest 明确拆成两个 service，禁止合并 `microphone|mediaPlayback` 组合类型：

| 服务 | 类型 | 通知 ID | 职责 |
|---|---|---:|---|
| `MicrophoneCaptureService` | `foregroundServiceType="microphone"` | 1001 | 采集 48k PCM、内置麦绑定、DSP/ASR 旁路、采集侧通话自判 |
| `AudioPlaybackService` | `foregroundServiceType="mediaPlayback"` | 1002 | AudioTrack 播放、环回队列消费、路由/设备/通话/啸叫保护 |

权限：`RECORD_AUDIO`、`BLUETOOTH_CONNECT`、`POST_NOTIFICATIONS`、`SYSTEM_ALERT_WINDOW`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MICROPHONE`、`FOREGROUND_SERVICE_MEDIA_PLAYBACK`。

启动链由 `MainActivity` 串行执行：先确认采集服务 RUNNING，再启动播放服务；启动失败独立归类 `SERVICE_START_FAILED`，不能混入路由四态。两服务均为 `START_NOT_STICKY`，未声明独立进程，也没有 WAKE_LOCK。所谓“保活”是**双前台服务 + 系统通知 + 用户电池白名单引导**，不是绝对保活；进程级 oom 边界内任一服务丢失都会导致链路失效。`SelfCheckRepository.consumeExpectedMicStop()` / `consumeExpectedPlayStop()` 用于区分主动停止与异常回收。

## 2.3 采集、DSP、重采样与播放链路

### 采集

文件：`MicrophoneCaptureService.kt`

- 音源：`MediaRecorder.AudioSource.VOICE_RECOGNITION`。
- **严禁改成 `VOICE_COMMUNICATION`**：那会触发系统 VoIP/AEC/降噪链路，毁掉面对面人声细节。
- 格式：48kHz / 16-bit / mono。
- 帧长：`FRAME_SIZE = 256`，约 5.33ms；严禁以 `minBufferSize` 当帧单位。
- 缓冲：约 1.5x `minBuf`，并显式绑定内置麦 `setPreferredDevice(BUILTIN_MIC)`，阻断 SCO 上行底噪。
- 线程：专用 `hearassist-capture-io`。
- 无音频检测：连续 2 秒全零 PCM 触发麦克风静默警报。
- 采集侧独立通话判定：每约 90 帧（约 0.48 秒）读一次 `AudioManager.mode`，不依赖播放服务是否活着。

### DSP 环回

文件：`DspChain.kt`

级联顺序：

1. 二阶高通 HPF，150Hz，Q=0.707；
2. Peaking EQ，2500Hz，Q=1.2，三档 3/6/9dB；
3. 噪声门，软拐点，attack 约 5ms、release 约 100ms，默认关；
4. Own-Voice Ducking，默认开，-12dB，350ms 恢复；
5. 主增益 0~+24dB + tanh 软限幅。

环回队列 `LoopbackBus` 位于 `SelfCheckRepository.kt`：固定 2 帧、DROP_OLDEST，约 10.6ms 上限。`AudioPlaybackService.startTrackSafely()` 每次 `play()` 前强制 `LoopbackBus.clear()`，防止旧帧复活。

### ASR 旁路重采样

文件：`Resampler48kTo16k.kt`

- 48k → 16k 精确整数 3 倍抽取；
- 96-tap windowed-sinc FIR，Hamming 窗，截止 7.2kHz；
- 输出 float 供 sherpa-onnx `acceptWaveform(16000, ...)`；
- 会话边界 `reset()`，杜绝上一轮样本泄入新一轮；
- 只吃 DSP 之前的原始 PCM，不与环回/DSP 链互相阻塞。

### 播放

文件：`AudioPlaybackService.kt`

- `AudioTrack`：`USAGE_MEDIA + CONTENT_TYPE_SPEECH`，低延迟模式，MODE_STREAM；
- `setPreferredDevice` 成功仅表示 `PREFERRED_BOUND`，真实路由必须由 `routedDevices` 核验；
- 专用 writer 线程；无帧超过 300ms 即 `releaseTrack()`；
- 啸叫熔断：连续 75 帧约 1.5 秒满量程触发静音/熔断窗口；
- `safeWrite` 捕获 `IllegalStateException` 并触发重建，避免后台线程异常杀进程；
- 禁止 `MODE_IN_COMMUNICATION` 与 `setCommunicationDevice`。

## 2.4 物理断流、路由解耦与安全闸门

### 需求原文与当前代码的重要差异

接力令写“静音耳返必须使用 `track.pause() + flush()` 物理挂起 A2DP 流”。这是**早期方案**，真机实证已推翻：不同 OEM/蓝牙栈下，仅 `pause()+flush()` 不足以让 A2DP suspend，功放仍通电，底噪仍在。当前 `releaseTrack()` 的实际顺序是：

```text
removeOnRoutingChangedListener
→ pause()
→ flush()
→ stop()
→ release()
```

结论：**只有释放 AudioTrack，才能真正让静音耳返安静**。`releaseTrack()` 幂等，所有关闭路径统一走这里。

### 关于 PLAYSTATE_PLAYING

旧巡检依赖 `PLAYSTATE_PLAYING` 判断设备是否还在，静音耳返期间 track 已释放，巡检会直接空转，因此“只靠 PLAYSTATE”已被废弃。

当前代码仍然读取 `PLAYSTATE_PLAYING`，但只用于原因 A 的门禁计数（`skippedNotPlayingCount`），不再作为路由是否安全的唯一依据。真正的连接判定来自：

1. `AudioManager.registerAudioDeviceCallback`：设备 added/removed 时立即刷新蓝牙在线状态、清理绑定设备 id、重算安全状态并触发一轮 `patrolOnce()`；
2. `patrolOnce()`：无 track 时改用 `AudioManager.getDevices()` 快照，不再因 `track == null` 直接返回；
3. `routedDevices`（API 36 列表接口）互斥判定：`ACTIVE_ROUTED` / `ROUTING_UNCERTAIN` / `ROUTING_DEVIATED`；
4. `ACTION_AUDIO_BECOMING_NOISY` 只作为“立即核验”触发，不直接宣判断开。

### 三道安全闸门

| 闸门 | 位置 | 作用 |
|---|---|---|
| 输出安全闸门 | `AudioPlaybackService.updateLoopbackSafety()` | 仅蓝牙耳机/助听器/有线/USB 耳机视为安全；扬声器/听筒一律 `loopbackSafe=false`，不建流 |
| 通话让路闸门 | `OnModeChangedListener` + 200ms `safetyLoop()` + 采集侧 0.48s 自判 | 系统 `mode != MODE_NORMAL` 即 `callActive=true`，环回停止、字幕继续 |
| 啸叫熔断 | writer / `safetyLoop()` / `patrolOnce()` | 满量程连续帧、实际路由偏离、通话接管均触发 `releaseTrack()` + 800ms 熔断 |

`ProtectLog.kt` 把保护事件写到 `filesDir/protect.log`，约 400 行 / 200KB 折半滚动，不依赖 logcat 存活时间；这是 13:42 事故后补上的取证仪器。

## 2.5 ASR、标点与 VAD

### 当前真实实现

只有**一个**识别槽位已落地：

- `sherpa-onnx 2.0.1` 官方 AAR：`app/libs/sherpa-onnx-2.0.1.aar`；
- `OnlineRecognizer` + `OnlineStream`；
- 中英双语 zipformer int8 流式模型；
- 配置：16kHz / 80 维特征、dither=0、`modified_beam_search`、`maxActivePaths=4`、2 线程、端点规则 1.0s/2.0s/20s；
- 标点：`OfflinePunctuation`，ct-transformer zh-en，异步懒加载，只作用于 final 句；
- 热词：存在 `files/sherpa/hotwords.txt` 时注入 `hotwordsScore = 1.5f`；
- VAD：能量迟滞门控，`GATE_OPEN_RMS=300`、`GATE_CLOSE_RMS=150`、连续静默 700ms 关门、250ms 回看防吞首字。

### “双槽位识别”的真实状态

接力令中的“中英流式 + Whisper 多语种双槽位”在当前源码中**未实现**。全仓 grep 没有 Whisper / OfflineRecognizer 调用，模型目录也没有 Whisper 模型。当前不能把它写成已完成能力；它是架构愿景或后续槽位。

### 模型“自愈”的准确含义

`CaptionEngine.shutdown()` 释放 native 资源后可再次 `prepareAsync()`，这是**可重启**，不是运行中模型损坏后的守护式自动重载。缺失模型会置 `AsrStatus.MODEL_MISSING` 并打印目录取证；标点缺失仅降级为无标点，不阻塞字幕。

## 2.6 Room 数据层：当前 version = 2

文件：`data/db/AppDatabase.kt`、`Entities.kt`、`Daos.kt`。

数据库名：`qingting.db`。当前 `@Database(version = 2, exportSchema = false)`，迁移：`MIGRATION_1_2` 执行 `ALTER TABLE sessions ADD COLUMN summaryOverride TEXT NOT NULL DEFAULT ''`。

### 三张表

#### `sessions`

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | Long PK autoGenerate | 会话 id |
| `title` | String | 标题，默认“未命名会谈” |
| `myCompany` | String | 我方公司 |
| `theirCompany` | String | 对方公司 |
| `createdAt` | Long | 创建时间 ms |
| `durationMs` | Long | 时长 ms |
| `audioFilePath` | String | 录音文件路径，可选 |
| `summaryOverride` | String | v2 新增，人工修订 JSON 覆盖层；字段/DAO 已有，UI 尚未使用 |

#### `transcript_segments`

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | Long PK autoGenerate | 字幕 id |
| `sessionId` | Long | 所属会话 |
| `rawText` | String | ASR 原始输出，永久不可变 |
| `displayText` | String | 四层管道后的展示文本，纠正只改这里 |
| `startTimeMs` / `endTimeMs` | Long | 相对会话起点偏移 |
| `isCorrected` | Boolean | 用户纠错标志 |

#### `hotword_rules`

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | Long PK autoGenerate | 规则 id |
| `wrongPinyin` | String | 预留：口语拆字拼音锚点；当前全工程无读写 |
| `wrongText` / `correctText` | String | 错词 / 正确词 |
| `formatType` | String | TEXT/NUMBER/DATE 预留 |
| `caseMode` | String | AS_IS / LOWER / UPPER / CAPITALIZE |
| `scope` | String | SESSION / GLOBAL；当前热词快照实际按 GLOBAL 生效 |
| `source` | String | SPOKEN_REPAIR / CLICK_EDIT / INDUSTRY_PRESET |
| `hitCount` | Int | 预留统计字段，DAO 有 `recordHit()` 但无调用 |
| `updatedAt` | Long | 更新时间 |

表上没有外键级联；删除会话必须走 `SessionDao.deleteCascade()` 事务，先删 `transcript_segments` 再删 `sessions`，否则会留下孤儿字幕。

## 2.7 当前 UI 架构与未完成接线

- `MainActivity.onCreate()`：`ProtectLog.init` → `HotwordStore.init` → `PipeSelfTest.runIfDebuggable` → `PreviewInject.runIfFlagged` → `setContent { FlagshipScreen() }`。
- 没有 Navigation / NavHost / 路由状态机。
- `FlagshipScreen` 内 `viewTab` 切换“纪要 / 字幕”；`briefing` 是当前唯一的结构化视图状态。
- 重算逻辑：`LaunchedEffect(st.captionSegments.size, sessionTitle, theirCompany)` + `delay(300)` + `Dispatchers.Default` 调 `StructureEngine.build()`。这满足“后台计算 + 300ms 防抖”，但**不是**接力令要求的 `SummaryUiState` 原子发射。
- `HomeScreen.kt` 已实现白卡列表、右三点、左滑露出删除、删除确认、重命名、底部开始录音胶囊，但没有任何调用方。
- `MainActivity.AssistApp()` 及约 700 行 Phase 2 深色 UI 是死代码，不再被 `setContent` 引用，但仍在文件中编译。新接手者不要误以为那是当前界面。

---

# 板块三：踩坑与绕弯血泪复盘

> 本节按“错误判断 → 真机证据 → 修复 → 固化纪律”写。目的不是追责，而是阻止重复踩坑。

## 3.1 方向性误判：试图从系统内部/无障碍拿音频

早期方案曾考虑系统内部接口或无障碍能力来捕获对方音频。商业 Android 上这类路径不可靠、权限不可控且随时被系统版本切断。当前源码已经彻底收敛到公开 API：`AudioRecord` 采集 + `AudioTrack` 播放。

**教训**：核心链路必须建立在公开、可控、可验证的 API 上；不要用“看起来能拿到”的非正式通道做产品生死线。

## 3.2 物理常识与软件硬刚：空气直达声 vs 蓝牙延迟

面对面沟通时，对方声音通过空气直达耳朵，而手机采集后再经蓝牙耳返会有延迟。两路声音叠加会产生双声道重影。Phase 2 实测还出现骨传导异质信号混判：两人同时说话时“两个音混在一起不知道听谁的”，这是 Run Plus 骨传导整合的物理上限，不是 DSP 参数失败。

最终妥协：**静音耳返 + 纯字幕**成为高频模式（CAPTION_ONLY），不是因为做不到增强耳返，而是因为近场物理条件不允许同时获得干净双路声音。

## 3.3 UI 重构丢失状态：440Hz 底噪与静音帧假象

这是项目最严重的一次流程事故。

### 事故链

1. 新旗舰屏 `FlagshipScreen` 替代旧屏时没有盘点旧状态清单；
2. `loopbackEnabled` 从未被新屏调用，恒为 false；
3. 采集侧因此不入环回队；
4. 播放侧 writer 走 Phase 1 遗留 `else` 分支，持续写入 440Hz 正弦调试音（约 -20.7dB）；
5. 用户听到“电流声”，切换静音耳返无效，因为播放服务根本不读 `assistMode`；
6. 第二轮改为“写零值静音帧保活”，但 A2DP 流常开、功放持续供电，底噪依旧；
7. 第三轮才改成 CAPTION_ONLY 下 `track.pause()+flush()+stop()+release()` 物理断流，最终安静。

### 固化结论

- UI 替代必须先列旧屏全部状态/开关清单，逐项标注“迁移 or 废弃”；废弃项连底层残留一起删。
- 调试音、测试帧、假数据必须带构建开关或定稿即删；发版前 grep `sine` / `tone` / `test` / `dummy`。
- “写静音帧”不等于“静音”：只要音频流还在，功放和蓝牙链路就还在供电。
- 判定标准必须是“用户感知到了什么”，不是“代码逻辑看起来对”。

## 3.4 阅读习惯倒置：字幕新句在上

早期 `addCaptionSegment` 用 `listOf(seg) + segments`，导致新句在上、旧句下移。真机阅读时视线不断跳动，不符合微信 AI 录音笔的自然阅读流。

已改回：partial 顶部带省略号，final 旧句在上、新句向下追加，partial 沉底；浮窗固定 4 行高度，避免行数变化引起整块跳动。后续又修了三次跟滚 bug：

1. `reviewing` 被程序自身滚动误触发；
2. `captionSegments.take(50)` 满 50 后 `LaunchedEffect` key 不变，跟滚永久停摆；
3. `fillMaxSize()` 与 DragHandle 叠加导致最新一行被裁。

最终修复：key 改为最新段 id，`reviewing` 只由用户拖拽交互驱动，布局改 `weight(1f)` + contentPadding。真机 51 条后跟滚仍触发，已实证。

## 3.5 沙箱与路径绕弯：ColorOS 17 FUSE

`adb push` 到 `/sdcard/Android/data/<pkg>/files/...` 后，shell 能看到文件，但 App 进程内 `File.isFile() = false`。这是 ColorOS 17 FUSE 沙箱对 shell 属主文件的限制。

最终方案：

- 所有模型与运行时资产放在内部 `filesDir/sherpa/`；
- 部署走两段式：`adb push /data/local/tmp` → `run-as cp` → 立即删中转；
- 禁止在手机上堆临时文件；
- 下载大文件必须国内镜像 + 超时四件套 + 断点续传 + Content-Length 精确校验。

## 3.6 对“极简”的认知偏差：工程师面板当成产品界面

早期把主界面做成空白工程自检屏：设备列表、音频源、RMS、字节数、延迟、路由四态、日志框全铺给用户。泡哥质问“这个面板跳出来干什么，要不要我设置”后定性：把开发者仪表盘摆进了产品界面。

现在用户层只保留“清听音量 + 一句人话状态 + 完成”；诊断层收进“连点标题 5 次”。产品要做的是**操作极简 + 内容极其丰富**，不是界面空白。

## 3.7 13:42 外卖来电啸叫：没有日志就只能算命

真机证据来自 `dumpsys audio` 的 setMode 历史：

```text
13:42:42 setMode(MODE_RINGTONE)
13:42:45 setMode(MODE_IN_CALL)
13:43:30 setMode(MODE_NORMAL)
```

45 秒通话期间，数据库新增的 3 条字幕全是外卖员核对尾号内容，说明耳返和字幕均未停。当时 logcat 已滚掉、App 无状态落盘，无法判断 `OnModeChangedListener` 到底有没有触发。

修复：

- `ProtectLog.kt` 持久化保护事件；
- 播放侧 200ms `safetyLoop()` 轮询全局 `AudioManager.mode`，不依赖厂商回调；
- 采集侧每约 0.48s 自判通话；
- 路由偏离从“只报警”改成“报警 + 物理断流 + 800ms 熔断”。

**仍未取证的细节**：回调到底是否投递。12-04 后续断连实测中，device removed 回调未看到日志，最终是巡检兜底生效。因此不能声称所有厂商回调都可靠。

## 3.8 图标：按文档算安全区，被真机裁切

第一版按 Android 通用规范估 ColorOS 露出 86% 画布，主体做到 69.4%，本地模拟完美；真机截图显示左右只剩 2~3px、顶部 1px，四边被切。

真机反推：ColorOS 可见框只有 108dp 画布的约 69.2%（约 74.7dp）。最终把主体缩到 0.72，并按主体几何中心重新居中；模拟器改为按 69.2% 可见框裁切，不再用“遮罩盖满画布”的假模拟。

附加坑：

- RGBA 透明区域的 RGB 是 `(0,0,0,0)`，羽化时会把背景压暗出方框；羽化区 RGB 必须填背景同源色；
- 源图自带暗角，手写纯色渐变必然露边；背景用源图边缘镜像/延展位图；
- ColorOS 桌面图标缓存跟 `versionCode` 走，同版本覆盖安装不刷新；
- 白底版银白耳机糊进背景，必须在主体外缘加四级渐隐浅青灰描边（`#A2B0A9`），主体原色不动。

## 3.9 模板像素级抄错：胶带在“框内”

泡哥原话定性：“模板比较垃圾，没有仔细像素级核对……典型抄作业抄的一塌糊涂”。批评成立。

标杆图实测：

| 项 | 真值 | 原实现 |
|---|---|---|
| 胶带颜色 | `#F4CCC3`（244,204,195，淡暖米粉/鹅黄） | `#F4B8B4`，深了一档 |
| 位置 | 胶带 y632~679，卡片上沿约 y655，一半在卡外、一半压卡内 | 完全塞在卡片内 |
| 角度 | 左低右高，约 -3.3° | 反向抵消成水平 |
| 图标下方 | 有横向浅灰虚线 | 完全没画 |

技术根因不是 offset 数值，而是布局层级：`align(Alignment.TopCenter)` 的锚点是 Box 内容区；原卡片 Box 自带 18dp padding，胶带 offset 再负也跳不出卡片外框。修复方式是把 padding 下移到内层 Column，让胶带成为无 padding 卡片 Box 的直接子项。

## 3.10 文本管道与规则引擎的真实语料回归

### 规则引擎

纯词频 n-gram 在口语 ASR 上必然翻车，Top 词是“东西 / 自己 / 然后 / 因为 / 如果 / 问题 / 时候”。改为制造/模具/外贸领域词优先后，同一段对话输出“加工细节确认：厚度 · 双线”，与人工判断一致。

时间词也必须收窄：`先 / 然后 / 最后 / 之前 / 后来` 当节点标签毫无信息量；只保留真实时间点（去年 / 今年 / 2027年 / 上一批）。抓不到时间点时降级为“关键要点”列表，**不硬造时间轴**。

### 四层文本管道

712 条真实语料回归抓到四个会改变语义的错误：

| 误伤 | 错误输出 | 当前规则 |
|---|---|---|
| `THINK AS FOR READS` 原样全大写 | 全大写直接上台 | 仅保护含数字/大小写混合/已知缩写，其他交 `smartCase` |
| `5G` → `5g` | 数字开头实体漏保护 | 实体正则允许字母或数字开头 |
| `一个` → `1个` | 冠词被当数量 | `个` 只在数字 ≥2 时转换 |
| `二零年` → `20年` | 2020 年语义塌成 20 年 | 纯数字年份简写不转，含十百千万才转 |

另修：叠字折叠必须迭代到稳定；热词逐条 replace 会级联出“投模具费”怪物，改为单次扫描。

---

# 板块四：当前数据基建与模型部署现状

## 4.1 模型真实路径与设备实测

源码路径（`CaptionEngine.kt`）：

```text
filesDir/sherpa/model/
  encoder-epoch-99-avg-1.int8.onnx
  decoder-epoch-99-avg-1.onnx
  joiner-epoch-99-avg-1.int8.onnx
  tokens.txt

filesDir/sherpa/punct/model.onnx
filesDir/sherpa/hotwords.txt        # 可选，当前不存在
```

2026-12-05 通过 `run-as ls` 只读核对手机：

| 文件 | 字节数 |
|---|---:|
| `encoder-epoch-99-avg-1.int8.onnx` | 181,895,032 |
| `decoder-epoch-99-avg-1.onnx` | 13,876,452 |
| `joiner-epoch-99-avg-1.int8.onnx` | 3,228,404 |
| `tokens.txt` | 56,317 |
| `punct/model.onnx` | 294,372,519 |

合计约 493MB，全部在 App 内部存储。模型不进 APK；APK 只含 49MB 的 sherpa-onnx 2.0.1 AAR。

部署流程：

```text
tools/fetch_models.ps1
  → hf-mirror 下载
  → 按远端 Content-Length 精确校验
  → adb push /data/local/tmp 中转
  → run-as cp 进 filesDir/sherpa/
  → 立即删除中转
```

注意：`encoder` 文件名中的 joiner 实际是 `joiner-epoch-99-avg-1.int8.onnx`，不要写成 `joiner-epoch-epoch-...`；部署脚本和源码一致。

## 4.2 取证与自测资产

| 文件 | 用途 |
|---|---|
| `filesDir/protect.log` | 防啸叫/路由/通话事件跨会话落盘；2026-12-05 实测存在，约 2.7KB |
| `filesDir/pipe_selftest.txt` | debug 包启动后延迟 1200ms，拿历史字幕重跑四层管道；2026-12-05 实测存在，约 137KB |
| `filesDir/preview_mode.txt` | debug 视觉注入标记；用完必须删，当前已删 |

`PipeSelfTest` 是“没有耳朵先造仪器”的范例：新规则不靠肉眼猜，先拿真实语料跑一遍 OLD/NEW 对照。

## 4.3 456 条与 712 条：两个不同口径

- **456 条**：用于 `StructureEngine` 规则校准，结论是口水词淹没词频、领域词优先有效、时间词必须收窄。
- **712 条**：用于 `CaptionTextNormalizer` 四层管道回归，结论是抓到并处理四类语义误伤。

两个数字来自不同查询/不同阶段，**不要把它们当成同一份数据集的两次统计**。

## 4.4 行业词库

`IndustryLexicon.kt` 当前包含：

- 19 条高置信“错写 → 正确”预设（`巨齿刀→锯齿刀`、`同模投模→投模`、`离岸价→FOB`、`最小起订量→MOQ`、`物料清单→BOM` 等）；
- 121 条行业正确词/候选词；
- `isKnown()` / `candidates()` 已定义，但 UI 未调用。

`HotwordStore.init()` 只在表为空时灌入预设，之后不覆盖用户纠正。解码线程读 `@Volatile` 内存快照，不做 IO。当前 `observeActive()` / `allOnce()` 都只取 `scope='GLOBAL'`；`SESSION` 粒度尚未真正生效。

---

# 板块五：工程验证与防坑纪律

> 以下纪律已固化进项目长期记忆，接手者必须遵守。

## 5.1 UI 替代铁律

**新屏替代旧屏，必须先列出旧屏全部状态/开关清单，逐项标注“迁移”或“废弃”；废弃项连底层残留一起删。**

来源：440Hz 底噪事故，`loopbackEnabled` 在旧屏存在、新屏未调用，底层调试音分支残留。

## 5.2 调试物红线

调试音、测试帧、假数据、预览注入必须有构建开关，或定稿即删。发版前 grep：

```text
sine / tone / 440 / test / dummy / preview_mode
```

`PreviewInject` 当前靠标记文件控制，用完必须删标记；不得长期留在设备里。

## 5.3 音频验收 = 链路断言

“服务 RUNNING”不等于“声音正确”。音频功能验收至少断言：

- AudioTrack 是否创建/释放；
- `playState` 与路由设备列表；
- `LoopbackBus` 入队/出队/丢帧计数；
- `assistMode` / `loopbackSafe` / `callActive` 状态变迁；
- `protect.log` 是否有对应事件；
- 用户实际听到的结果（若用户能反馈）。

没有耳朵就先造仪器；不要靠“看代码应该没问题”。

## 5.4 用户报障处理纪律

用户报障 = 立即全链路排查：采集 → DSP → 队列 → 播放 → 路由 → UI。禁止先怀疑用户操作，禁止只验证自己刚改的那一段。

## 5.5 看得见的 UI 必须先找参照物

动手前先找参照物（默认微信 AI 录音笔/微信听记），量颜色、位置、角度、间距，再施工。禁止自造最简样式让用户纠偏。标杆图存在时，必须做像素级实测，不能凭印象。

## 5.6 不可变数据与人工修订优先

- `rawText` 永久不可变；
- 纠错只改 `displayText`；
- 纪要人工修订要写 `sessions.summaryOverride`，规则引擎只能填空，不能覆盖人工结果。

目前 `summaryOverride` 字段和 DAO 已有，但业务层尚未使用。

## 5.7 构建与测试门禁

每次改动至少跑：

```bash
./gradlew assembleDebug lintDebug testDebugUnitTest
```

当前基线：三项全绿，18 项 JVM 单测通过。没有 androidTest / Robolectric；新增依赖优先纯 JVM 可测。

## 5.8 下载与手机资源纪律

- 国内镜像优先；HuggingFace → hf-mirror，GitHub → ghproxy，pip/npm 用国内源；
- curl 必带 `--connect-timeout 15 --max-time N --speed-limit 10240 --speed-time 15`；
- 大文件 `-C -` 断点续传，先核对远端 Content-Length；
- 中转文件用完立刻删；废弃模型/调试 apk/ui dump 不留在手机过夜；
- 手机 deployed 模型 `filesDir/sherpa/` 属正式资产，禁止随手清理。

## 5.9 技术结论三态标注

所有结论必须标注：【已实测】/【推断】/【待验证】。跨设备结论必须在目标设备真测；本机可解析 ≠ 手机可用，Windows 能 ping ≠ App 能访问。推断不得据此动手改系统配置。

## 5.10 高危操作先提案后审批

改本机系统配置（IP/DNS/网关/防火墙、开机自启、注册表、批量删除）必须先出方案 + 影响 + 回滚方案，等用户明确批准。模糊指令“安排一下 / 继续 / 你定”不等于授权。

---

# 板块六：当前进度与 Phase 4 下半程待办

## 6.1 已完成并装机

| 模块 | 状态 | 证据/说明 |
|---|---|---|
| Phase 1 自检工程 | 已收官 | 12 项真机验收，11 绿 + 1 已知限制；双前台服务、路由四态、延迟/字节/静默警报 |
| Phase 2 辅听 DSP | 已收官 | HPF/PEQ/噪声门/Ducking/增益/限幅；30–50cm Ducking -12dB 实证；骨传导混音为物理上限 |
| Phase 3 字幕闭环 | 已实测 | 48k 旁路重采样、中英流式 ASR、标点恢复、录音笔式滚动、悬浮字幕；VAD 60 秒静默零幻觉验收 |
| 第二章旗舰 UI | 已装机 | 浅暖灰 + 白卡 + 青绿主色；三档字幕卡；用户层调音面板 + 开发者层 |
| 防啸叫加固 | 已装机 | 200ms 安全巡检、采集侧通话自判、路由偏离物理断流、ProtectLog |
| 桌面图标 1A | 已装机多轮 | 当前实际为 1A 主体 + 白底 + 浅青灰描边；主体按 ColorOS 可见框 69.2% 校准；源码目录有 20 个 mipmap 资源 |
| Phase 4 上半程 | 已实现 | 纪要/字幕双档、`StructureEngine` 领域词规则、`BriefingPanel` 头图/便利贴/PART 时间轴、8 个 Canvas 自绘图标、300ms 防抖 |
| Phase 4 下半程 · 四层文本管道 | 已实现 | `CaptionTextNormalizer` 四层、`HotwordStore`、19 条预设、121 词行业库、18 项单测、712 条真实语料回归 |
| **Phase 5-A · 三层解耦底座** | **已双签封板并装机** | `summary/SummaryContract.kt` + `StructureBlockAdapter.kt` + `BlockSummaryView.kt`；旧 `build()` 与新 `buildBlocks()` 共用 `compute()`；灰度开关 `useBlockPipeline` 在开发者层（连点「清听音量」5 次）。验收：双态内容区 0/2,900,160 像素差异、16 会话语义全等价、APK 94,003,958→94,022,344（+18KB）、28 单测全绿 |
| 构建门禁 | 已复核 | 2026-12-05 `assembleDebug lintDebug testDebugUnitTest` 全绿（28 cases / 0 failures） |

## 6.2 半成品 / 死代码 / 文档漂移

| 对象 | 真实状态 | 风险 |
|---|---|---|
| `HomeScreen.kt` | 完整实现但未接线；`onOpenSession` 无调用方 | 用户看不到纪要清单，无法左滑删除 |
| `SessionDetail` | 不存在 | 点历史会话无内容可看 |
| `sessions.summaryOverride` | 字段 + DAO 有，UI/业务零调用 | 纪要改字无法持久保留 |
| `correctDisplayText()` | DAO 有，UI 零调用 | 点击纠错无法用 |
| `IndustryLexicon.candidates()/isKnown()` | 函数有，UI 零调用 | 候选条/白名单门禁未生效 |
| `recordHit()` / `wrongPinyin` | 字段/DAO 有，零调用 | 命中统计与口语拼音定位未实现 |
| `MainActivity.AssistApp()` | 约 700 行 Phase 2 深色 UI 死代码 | 误导接手者，增加编译/维护负担 |
| 图标 XML 注释 | 仍写绿底/69.4% | 与实际白底/0.72 不一致 |
| 旧 README/HANDOFF | 版本号与路径过期 | 不得当权威基线 |
| 600ms 蓝牙缓冲 | ColorOS 蓝牙 AudioTrack minBuf 约 400ms、1.5x 后约 600ms | 与 Phase 2 的 20–35ms 目标冲突，未治理 |

## 6.3 Phase 4 下半程待办清单（按真实代码状态重写）

### ① 双向纠错闭环 —— 未完成

**通道 A：口语拆字回溯纠错（`SPOKEN_REPAIR`）**

- 需要实现：识别纠错前缀；拼音编辑距离定位最近 1–3 条 `rawText`；同音字组词字典解析；行业高频词白名单门禁；`distance ≤ 1` + 置信度 `> 0.85`；不足则只 Toast 不改词；纠错语句严格隔离，不写字幕、不进纪要引擎。
- 当前仅有：`hotword_rules.wrongPinyin` 字段、`IndustryLexicon` 词库、`ProtectLog`/Toast 基础设施。
- 明确未完成：没有拼音距离实现，没有置信度计算，没有口语纠错入口。

**通道 B：1 秒点击热词替换（`CLICK_EDIT`）**

- 需要实现：点字幕错词 → 底部候选条（同音字 + 行业词 + 手动输入）→ `imePadding()` 软键盘避让 → 替换当前与历史同类错词 → 写 `hotword_rules`。
- 当前仅有：`correctDisplayText()` DAO、`candidates()` 函数。
- 明确未完成：没有 UI 调用链，没有批量回溯替换。

### ② `SummaryUiState` 原子联动重绘 —— 已由 Phase 5-A 完成

接力令要求：大标题、便利贴关键词、时间轴/要点卡全部打包进不可变 `SummaryUiState`，经 `StateFlow` 同一帧发射，防状态撕裂。

2026-12-05 由 Phase 5-A 落地：`SummaryUiState`并入 `SelfCheckRepository` 的 `MutableStateFlow<SelfCheckUiState>`（零新增 ViewModel 依赖），`setSummary()` 原子替换、300ms 防抖、后台协程。详见板块七 7.1。**注意：改词（纠错）触发全图重绘的 UI 调用链仍未接，5-A 只铺好数据底座。**

### ③ 四层显示文本管道 —— 已完成主体

已完成：`foldRepeats` → 热词替换 + 实体保护 + `smartCase` → `itn` → 还原占位符 + `pangu` + `normPunct`。专有名词占位符保护已用 `iPhone 15` / `5G` / `CNC-02` 单测覆盖。

仍需补：纠错入口接入后，热词命中要调用 `recordHit()`；`scope=SESSION` 生效；行业白名单接入口语纠错门禁。

### ④ 双色对比条 + 离线 HTML 导出 —— 未完成

- 双色比例横条图：`StructureEngine` / `BriefingPanel` 中没有任何对比条组件；只有 `compareBy` 排序函数，不是 UI。
- HTML 导出：全仓无 `FileProvider`、无 `content://`、无 `FLAG_GRANT_READ_URI_PERMISSION`、无 `.html` 生成代码。
- 必须按接力令实现：`cacheDir/filesDir` 私有目录生成内联 CSS/SVG 的单文件 HTML；Manifest 配 FileProvider；`getUriForFile()` + `FLAG_GRANT_READ_URI_PERMISSION` 调系统分享；严禁 `file://` 与外写。

## 6.4 建议推进顺序

1. **先收尾半成品**：接 `HomeScreen` → 建 `SessionDetail` → 接通 `summaryOverride` 编辑与保存 → 左滑删除验证。否则用户连历史纪要都打不开，后续纠错没有承载页面。
2. **点击纠错**：把 `correctDisplayText()` 与 `IndustryLexicon.candidates()` 接成 UI，先做确定性替换；接入 `recordHit()`。
3. **`SummaryUiState` 原子重绘**：抽出不可变状态 + ViewModel StateFlow，确保改词后头图/便利贴/时间轴同帧刷新。
4. **口语拆字纠错**：在 3 完成后接入拼音定位与置信度门禁，避免把不确定纠错做成状态撕裂源。
5. **双色对比条 + HTML 导出**：补组件与 FileProvider；导出前必须验证无外部资源引用。
6. **清理死代码与文档**：删除/隔离 `AssistApp()` 死 UI；更新图标 XML 注释；同步旧 README/HANDOFF 状态。

## 6.5 仍待验证的关键事项

| 项 | 状态 | 说明 |
|---|---|---|
| 真机桌面图标最终外观 | 待验证 | 手机常锁屏/通知栏卡住，未能取到可靠桌面截图；当前交付靠 APK 资源合成预览 |
| 胶带跨边视觉 | 待验证 | v11 已按实测参数改，但真机截图未取；需解锁切纪要页确认 |
| 厂商 `AudioDeviceCallback` 可靠性 | 部分实测 | 12-04 断连测试中未见 removed 回调日志，实际由巡检兜底；不能声称毫秒级回调必达 |
| 通话 mode 回调是否投递 | 待验证 | 13:42 事故当时无日志；现在有 ProtectLog，需真实接电话复验 |
| 通话中字幕打标与一键剔除 | 未完成 | 产品判断是字幕应继续，但需会话内打标记；外卖/私人电话不应混进商务纪要 |
| 背景媒体/旁白串音过滤 | 未完成 | 曾出现整段隐私条款英文，是环境媒体串音，不是 ASR 幻觉 |
| 蓝牙音频缓冲 600ms | 待治理 | ColorOS minBuf 约 400ms，1.5x 后约 600ms，违背低延迟目标 |

---

# 板块七：Phase 5 封板记录与永久需求锚点

> 本板块由 Phase 5-B 派单令「先归档后规划」纪律要求建立。任何接手者读到这里即应视为**红蓝军已双签的权威结论**，不得凭旧文档或记忆推翻。

## 7.1 Phase 5-A 三层解耦底座 —— 已双签封板（2026-12-05）

**定位**：内容与版式三层解耦（契约 / 适配 / 渲染），为后续所有纪要功能提供稳定的数据底座。红军（Gemini）书面批准候选 A 后分段施工，蓝军（QW）放行。

**封板文件（严禁再改既有字段 / 旧渲染逻辑）**：
- `summary/SummaryContract.kt`：`BlockType` 11 项枚举、`sealed interface SummaryBlock`、5 个语义实体、`SummaryUiState(blocks, useBlockPipeline=true)`。独立 `summary` 子包，避免与主包 `StructureEngine.TimelineNode` 同名冲突。
- `summary/StructureBlockAdapter.kt`：门面 + 核心文本拍平 + 全半角归一。
- `summary/BlockSummaryView.kt`：新渲染层，视觉参数逐项复用旧 `BriefingPanel`（`#F4CCC3` 胶带 / `-1.2°` / 跨边 / 8 自绘图标 / 虚线 / 珊瑚粉徽章环）。
- `BriefingPanel.kt`：**旧渲染逻辑完整保留、本棒未动**，作为灰度 `false` 分支。

**结构性等价保证**：`StructureEngine.kt` 抽出共享 `compute()`，旧 `build()` 与新 `buildBlocks()` 都走它、消费同一份 displayText —— 语义等价由代码结构保证，不靠测试碰运气。

**出口验收实测（2026-12-05）**：
| 标准 | 实测值 |
|---|---|
| 双态人眼无差异 | 同场录音两路径截图，内容区差异 **0 / 2,900,160 像素（0.00000%）** |
| 456 条语料语义等价 | 真机 PipeSelfTest：**16 个有效会话，等价 16，不等 0**（456 条分布 20 session，4 个不足 3 句诚实跳过） |
| 包体与编译 | APK 94,003,958 → 94,022,344（**+18KB ≤ 200KB**）；`assembleDebug lintDebug testDebugUnitTest` 全绿，28 单测 / 0 fail |

## 7.2 `StickyNoteBlock.label` 向后兼容扩展 —— 蓝军已批准（2026-12-05）

- 事实：封板契约 `StickyNoteBlock(id, topics, iconKeys)` 原无 `label` 字段。旧路径便利贴小标题按意图词显示「这次要谈」，新路径无处取该文案，硬编码「本场关键词」，造成 0.1% 人眼可见差异，会让 5-A 验收①「人眼无差异」挂掉。
- 决定：给 `StickyNoteBlock` 补**带默认值的可选字段 `label: String = ""`**（`SummaryContract.kt` 行 71），由共享 `compute()` 的 `topicLabel` 原样填入；渲染层读它。
- 性质：**向后兼容扩展，未删改任何原批准字段**；非破坏性。此决定已在 5-A 验收报告报备蓝军并获放行。今后任何"契约一字不改"的复述都需以此为准。

## 7.3 永久需求锚点：Phase 5-B 产品闭环三件套（待实现，不得删改需求语义）

> 以下三项为红蓝军联合签发的**永久产品需求**，写入宪法锚定。实现方案可变，但需求语义与验收口径不得缩水。

**锚点 1 · 自动命名，告别「未命名会谈」**
- 首页接通为 App 主入口（单 Activity 状态驱动，**严禁引入 `navigation-compose` 依赖**），底部「开始录音」进入工作台。
- 当 `StructureEngine` 产出首个有效 `TitleBlock` 且 `title` 非空、且当前 `sessions.title == "未命名会谈"` 时，自动把标题回写 `sessions.title`。
- **永久铁律**：用户一旦手动改名，永不被自动命名覆盖。零迁移实现——进程内 `Set<Long>` 记手动改名 ID + 重启后依据 `title != "未命名会谈"` 判定。

**锚点 2 · 列表左滑双按钮 `[修改]` + `[删除]`**
- 左滑露出青绿色圆形「修改」+ 红色圆形「删除垃圾桶」（紧邻），点空白/滑其他项平滑收起。
- 删除：二次确认 → `SessionDao.deleteCascade()` 事务级联。
- 修改：打开该会话的双模修订工作台。

**锚点 3 · 双模修订工作台（人工修订最高优先级）**
- 模式 A 原稿逐段修订：展示 `displayText`（`rawText` 永久不可变），键盘改字 + 单句语音改字（复用离线 ASR 识别一句自动收口）；保存写 `correctDisplayText`（自动置 `isCorrected=true`）并重算 blocks。
- 模式 B Markdown 纪要直接修改：`summaryOverride` 非空则加载之，否则把 blocks 格式化为 Markdown 作初值；保存写 `sessions.summaryOverride`。
- **永久铁律**：纪要/详情页渲染时，只要 `summaryOverride` 非空，**必须优先渲染人工修订版**（纯 Compose 轻量排版，`#`/`##`/`###`/`>`/`-`/`**`/换行子集，其余原样；**严禁第三方 Markdown 库**），规则引擎重算永不覆盖。

## 7.4 Phase 5-B 封板记录（2026-12-05，已装机实测）

> 红军书面批复：三熔断全采纳候选 A、四软确认全项批准、基线订正为 94,028,316 字节。已按 7 段顺序施工（段 6 语音改字按熔断 1 候选 A 跳过）。

**新增文件**：`summary/MarkdownLite.kt`（纯 Compose Markdown 子集渲染 + `blocksToMarkdown`）、`SessionRevisionSheet.kt`（双模工作台）。
**修改文件**：`MainActivity.kt`（单 Activity 首页/工作台状态驱动）、`FlagshipScreen.kt`（返回首页 + 自动命名 + 人工版优先渲染）、`HomeScreen.kt`（左滑双按钮 + onRevise）、`SelfCheckRepository.kt`（进程内手动改名 Set）、`PreviewInject.kt`（debug 注入时机修正）、`PipeSelfTest.kt`（5-A 已加）。
**零改动**：Room version=2 零迁移、零新增 Gradle 依赖、`SummaryContract.kt`/`BriefingPanel.kt` 封板文件、全部音频服务代码。

**出口验收实测（一加 15 / ColorOS 17 / 1272×2772 / 浅色 / 字体 1.15 / 亮度固定 / 密度 476）**：
1. 自动命名：新会话 id=24 由「未命名会谈」自动回写为「模具方案洽谈：2027年锂电工具投模 · 价格支持」；历史会话保持默认名不被覆盖。
2. 左滑双按钮：青绿「修改」（✎）+ 红色「删除」（🗑）实测露出正确、级联删除可用、其他行收起。
3. 原稿修订：键盘改字后 id=739 `rawText` 保持原值、`displayText` 改变、`isCorrected=1`；语音改字按钮置灰「下阶段接入」（熔断 1 候选 A）。
4. Markdown 修订：会话 id=23 `summaryOverride` 由 0→148 字符（`#`/`##`/`-`/`>` 结构），重开加载人工版；`FlagshipScreen` 中 `summaryOverride` 非空优先 `MarkdownLiteView`、规则引擎重算不覆盖。
5. 门禁：APK 94,028,316→94,135,088 字节（增量 106KB ≤ 200KB）；`assembleDebug`+`lintDebug`+`testDebugUnitTest` 全绿，**33 单测 / 0 失败**（原 28 + Markdown 5）。

**验收中发现并修复的两处真实问题（工程纪律：判定标准是用户感知）**：
- **Sheet 保存按钮不可达**：`ModalBottomSheet` 外层 Column 不可滚动、内容总高超过半屏，模式 B「保存纪要」被挤出屏幕底（真机 dump 按钮 bounds y 超出 2772）。修法：外层加 `verticalScroll`、模式 A `LazyColumn` 改 `Column` 遍历（修订场景句子数可控），修复后按钮回到 y2547 可视可达。
- **空 displayText 被写入**：验收中「全删后保存」把 `displayText` 写成空串。修法：`draft.trim().ifBlank { seg.displayText }` 回退原值 + 无变化不写库。
- **PreviewInject 注入时机**：原在 MainActivity onCreate 注入，语料落在 `sessionId=0`，自动命名条件 `sessionId>0` 永不满足。修法：改为会话落库后注入，自动命名实测触发。

---

## 7.5 追加棒记录（主理人直接指挥，红军已发《补充裁决》追认流程中，2026-12-05）

> 5-B 封板后，主理人真机目测直接指挥三轮 UI 迭代 + 成稿详情页 + 管理勾选模式。未走派单令流程，WB 已向红军如实上报并请追认为 5-B.1；红军以《补充裁决》回应（视觉验收 7 项参数标准化 + 同包同安装同源重截铁律），视为知悉。

**改动清单**：
1. **左滑双按钮视觉三轮返工**（参照物纪律第三次触发）：圆角色块+文字（否）→ 44dp 圆形线框钮（否「红绿底不要」）→ 白底圆钮+语义色线框（否「参考京东的」）→ **终稿：京东式「实心图标在上 + 同色小字在下」**，无圆钮底/阴影/彩色块，仅浅灰 QingBg 槽底；图标纯 Canvas Path 实心（铅笔笔身+闭合笔尖、垃圾桶提手+盖+实心梯形桶身+槽底色镂空竖线），零图片零 emoji。
2. **成稿态详情页**（`SessionDetailScreen.kt` 新增）：点条目 → 成稿纪要（自动命名标题+日期+人工版 Markdown 优先/否则 Block 渲染，右上✎才进编辑）；左滑「修改」→ 编辑工作台；底部胶囊 → 录音工作台。三路由单 Activity 状态驱动，零 navigation 依赖。
3. **首页三处改造**（参照京东管理交互）：抬头「会议纪要」→「**记录**」；右上角稍偏下「**管理**」→ 勾选模式（条目前空心圈，点变青绿底白勾 `CheckboxCircle`）；管理态顶部「**删除**(红，无勾选置灰)/「**完成**(青绿)」，删除级联清理勾选项。管理态禁左滑、点行=切换勾选。
4. **共用 API 变更**：`QingTheme.clickableClean` 加 `enabled` 参数（向后兼容默认 true）；全仓 6 处位置传参调用统一改尾 lambda（改 API 签名必须 grep 全部调用点）。

**视觉验收包（红军《补充裁决》四点要求，已执行）**：
- 同包：三张截图与 APK 94,207,524 字节（构建 2026-12-05 15:17:09，versionCode 11 / 0.4.0-phase4）同一次安装。
- 三张图：`tools/va_record.png`（记录态）/ `va_manage.png`（管理勾选态：已选 1 项、删除/完成、青绿底白勾）/ `va_swipe.png`（左滑终稿），screencap -p 二进制安全导出，PNG 头校验合法。
- 7 项元数据 + 同源证明：`tools/va_report.md`（机型 OnePlus PLK110 / 1272×2772 / ColorOS 17.0.1 / 密度 override 476 / 浅色 / font_scale 1.15 / 亮度 1896 固定档）。
- 与标杆原图偏差对比：【待标杆原图补齐后补充】，严禁脑补对比。

**工程教训（累计）**：参照物纪律前置到每一次 UI 改动（胶带、圆角方块、红绿实色底、京东造型四次同类错误）；Python 写 Kotlin 模板时 `${'$'}{...}` 转义会渲染成字面量，必须真插值。

---

## 附录 A：验收命令速查

```bash
# 构建门禁
cd /p/APP/HearAssistSelfCheck
export JAVA_HOME='P:\SOFTWARE\JDK\jdk-17.0.21.1+2'
./gradlew --project-dir /p/APP/HearAssistSelfCheck assembleDebug lintDebug testDebugUnitTest

# WiFi adb
ADB=/p/SOFTWARE/AndroidSdk/platform-tools/adb.exe
$ADB connect 192.168.200.41:5555

# 取证日志
$ADB -s 192.168.200.41:5555 exec-out \
  "run-as com.paoge.hearassist.selfcheck cat /data/data/com.paoge.hearassist.selfcheck/files/protect.log"

# 管道自测结果
$ADB -s 192.168.200.41:5555 exec-out \
  "run-as com.paoge.hearassist.selfcheck cat /data/data/com.paoge.hearassist.selfcheck/files/pipe_selftest.txt"

# 模型目录核对
$ADB -s 192.168.200.41:5555 exec-out \
  "run-as com.paoge.hearassist.selfcheck ls -l /data/data/com.paoge.hearassist.selfcheck/files/sherpa/model"
```

## 附录 B：接手者第一天的判断标准

如果一个新助手/工程师能在 10 分钟内说清以下六件事，交接就算成功：

1. 这是纯离线听障沟通工具，不是云摘要产品；
2. 当前入口是 `FlagshipScreen`，`HomeScreen` 未接线；
3. 双前台服务、48k 采集、16k ASR 旁路、物理断流是核心链路；
4. Room 是 version 2，`rawText` 不可变，纠错只改 `displayText`；
5. Phase 4 下半程真正只完成了四层文本管道，其余是待办；
6. 音频和用户可见 UI 的验收必须靠真机/日志/截图证据，不能靠“代码看起来对”。

**最后一句工程宪法：宁可诚实降级，不可编造数据；宁可少做一个功能，不可把一个半成品说成完成。**

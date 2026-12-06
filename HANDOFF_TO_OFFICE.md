# HANDOFF_TO_OFFICE.md — LLL 项目办公室交接基线

> 生成时间：2026-12-01 00:50（家里华为笔记本 LTHWFB 生成，随盘交接）
> 项目全称：**LLL（听得清 · 看得见 · 记得住 / Listen / Look / Learn）**
> 本文档与 `README.md`、工程代码共同构成办公室接手的唯一基线，所有结论均如实记录、附证据。

---

## 一、项目定位与当前状态

- **定位**：听障辅听工具 Phase 1 自检 Demo（v1.8.1），目标真机一加 15（ColorOS 17 / Android 16 / API 36），验证单手机模式下双前台服务并发、蓝牙路由四态、防静默劫持、进程内延迟基线。
- **工程位置**：`P:\APP\HearAssistSelfCheck\`（移动硬盘 `D2@SOFT`，经 `Align-DriveLetters.cmd` 校准盘符）。
- **基线快照**：`P:\APP\HearAssistSelfCheck_v1.8.1_20261201.zip`（与 v1.8 初始快照 `HearAssistSelfCheck_v1.8_20261130.zip` 并存可回退）。

### 本轮已合入的代码修复（共 7 处 + README）

| # | 文件 | 修复内容 |
|---|---|---|
| 1 | `SelfCheckRepository.kt` | 计时单位修复：`KEEPALIVE_OBSERVE_MS = 180_000L`（毫秒，与 `System.nanoTime()` 纳秒比较错位）→ `KEEPALIVE_OBSERVE_NANOS = 180_000_000_000L`，比较逻辑同步对齐。满 180 秒才升级 `KEEPALIVE_PENDING` |
| 2 | `AudioPlaybackService.kt` | 销毁竞态修复：`onDestroy()` 置 `running=false` 后立即 `AudioWorkerBus.callbackHandler.removeCallbacksAndMessages(null)` 清队列；`patrolOnce()` 头部加 `if (!running) return` 守卫；顺手清理未使用 import（`HandlerCompat`、`kotlin.math.min`） |
| 3 | `AudioPlaybackService.kt` | API 36 签名修复：`onRoutingChanged(AudioTrack, Int)` 双参签名在 API 36 不存在（javap 实证只有 `onRoutingChanged(AudioTrack)` 与 `onRoutingChanged(AudioRouting)`）→ 改单参，监听器仍绑定 `AudioWorkerBus.callbackHandler`（后台 HandlerThread），回调仍触发 `patrolOnce()` |
| 4 | `AudioPlaybackService.kt` | `patrolLoop()` 的 `isActive` 无 receiver（普通 suspend 函数）→ `coroutineContext.isActive` + `import kotlin.coroutines.coroutineContext` |
| 5 | `AudioPlaybackService.kt` | API 36 签名修复：`AudioTrack` 无 `getPlaybackState()`（javap 实证只有 `getPlayState()`）→ `track.playbackState` 改 `track.playState`，原因 A 门禁语义不变 |
| 6 | `MicrophoneCaptureService.kt` | 运行时权限门禁：`runCapture()` 构造 `AudioRecord` 前显式 `ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)` 检查；未授权 → `[START-FAIL] 缺少 RECORD_AUDIO 运行时权限` 日志 + `ServiceStatus.START_FAILED` + `running=false` + `stopSelf()` 安全退出。**非** `@SuppressLint("MissingPermission")` 绕过 |
| 7 | `README.md` | 真机验收清单 10 → 12 项：第 11 项保活观察计时（约 180 秒升级 `KEEPALIVE_PENDING`）、第 12 项反复启停稳定性（5 次启停无 `IllegalStateException`、无旧路由残留、`skippedNotPlayingCount` 不异常累积） |

### 代码验证状态（如实）

- 修复 #3~#5（API 36 签名）**已编译验证**：2026-11-30 23:02 于本机 Gradle 9.1.0 下 `assembleDebug` **BUILD SUCCESSFUL（0 errors，33s）**。
- 修复 #6（权限门禁）**未经编译验证**：该代码合入后，所有构建均在到达 `compileDebugKotlin` 任务前被环境卡点阻断（见下节），代码本身简单低风险（标准 checkSelfPermission 分支 + 2 个 import），但办公室侧**必须以实际构建结果为准**。

---

## 二、构建门禁与 Gradle Wrapper 现状（如实，含精确卡点）

### Gradle Wrapper（本轮补全）

- 原 v1.8 快照**缺失** `gradlew` / `gradlew.bat` / `gradle-wrapper.jar`（仅有 properties）。已用本机 Gradle 生成三件套。
- `gradle-wrapper.properties` 当前内容（关键行）：
  - `distributionUrl=https\://mirrors.cloud.tencent.com/gradle/gradle-8.11.1-bin.zip`（腾讯云国内镜像；版本 **8.11.1** 按 AGP **8.10.1** 官方配对推导，非写死）
  - `networkTimeout=120000`（原 10000，防慢网下载中断）
- `gradle.properties` 新增一行：`org.gradle.vfs.watch=false`（根因见下）。

### 双门禁当前状态：**未全绿，卡点如下**

| 项 | 状态 |
|---|---|
| `assembleDebug`（Kotlin 编译层） | 修复 #3~#5 已验证 0 错误（9.1.0，23:02，BUILD SUCCESSFUL）；修复 #6 未到达编译任务 |
| `assembleDebug` / `lintDebug`（资源链接层） | ❌ 卡点：`processDebugResources` 报 `AAPT2 aapt2-8.10.1-12782657-windows Daemon #0: Link timed out`，8.11.1 与 9.1.0 下各复现 2 次 |
| 三条全局 grep | ✅ 实际 API 调用 0 违规：`AudioSource.VOICE_COMMUNICATION` 0 处（字面命中 2 处均为「严禁…」防御性注释）；Manifest 无 `microphone|mediaPlayback` 合并声明（两个独立 `<service>`，49/54 行）；单数 `getRoutedDevice(` 调用 0 处（字面命中 3 处均为「严禁单数…」注释，实际用 `track.routedDevices`） |

### 卡点根因定性：**家里机环境问题，与工程代码无关**

证据链：

1. 同一 `processDebugResources` 任务在 23:02 于 9.1.0 下 33 秒通过；23:16 之后跨 Gradle 8.11.1 / 9.1.0 两个版本全部 AAPT2 超时（各 2 次）——排除 Gradle 版本与 AGP 因素。
2. `jstack` 实证 Gradle daemon 卡死在 `PosixFileSystemFunctions.listFileSystems`（VFS watch 卷枚举）——本机挂载的 WinFSP / AList / 夸克网盘等虚拟卷中出现了**无响应卷**；后续连 `df` 列挂载表都会挂起超时，实锤环境级故障。
3. AAPT2 超时与 VFS 假死同源（均依赖正常的卷枚举/文件元数据 I/O），开始时间均为 23:10 前后。

**推论**：办公室机器 JLFBAI 若无异常虚拟卷挂载，首次 `./gradlew assembleDebug && ./gradlew lintDebug` 预计可直接全绿（腾讯镜像为国内高速，8.11.1 与 AGP 8.10.1 配对无需改版本号）。若办公室也复现 AAPT2 超时，先排查是否有无响应的网络盘/网盘挂载卷（`df` 或资源管理器能否枚举全部卷），再谈工程。

### 环境备注

- 本机已下载缓存：Gradle 8.11.1 完整发行版（腾讯镜像 zip 已校验）与 Gradle 9.1.0 发行版均在 `C:\Users\Administrator\.gradle\wrapper\dists\`（家里机缓存，办公室机首次构建会经 wrapper 自动从腾讯镜像拉取，约 15 秒）。
- 本快照已清理 `build/`、`.gradle/` 编译临时目录；`local.properties` 原本不存在（SDK 路径走 `ANDROID_HOME` 环境变量），无需处理。

---

## 三、不可破坏的核心架构红线（接手后严禁破坏）

1. **代码即唯一真相源与离线底线**：工程代码与 `README.md` 为唯一真相源（云端方案页验收后再对齐）。全程本地运行，严禁引入网络请求库或云端语音/大模型 SDK；不得假设可用系统级 AI 字幕、HAL 层人声分离私有 API，或系统内录捕获视频会议/VoIP 音频（`USAGE_VOICE_COMMUNICATION` 不可捕获）。
2. **双前台服务拆分**：`MicrophoneCaptureService`（`microphone`，通知 1001）与 `AudioPlaybackService`（`mediaPlayback`，通知 1002）保持两个独立 `<service>` 声明，由 `MainActivity` 确定性串行启动；启动异常独立归类 `SERVICE_START_FAILED`。
3. **音频采集锁定**：采集源死锁 `MediaRecorder.AudioSource.VOICE_RECOGNITION`（16kHz/16bit/单声道），严禁 `VOICE_COMMUNICATION`，UI 固定标注「系统预处理已关闭」，严禁出现"降噪：开/关"字样。
4. **播放端锁定**：`AudioTrack`（`USAGE_MEDIA` + `CONTENT_TYPE_SPEECH`）显式 `setPreferredDevice` 绑定蓝牙，严禁 `MODE_IN_COMMUNICATION` 或 `setCommunicationDevice()`。
5. **路由巡检与可观测性防说谎**：必须使用 API 36 复数列表 `track.routedDevices`（保留 `SDK_INT < 36` 门禁，严禁单数 `getRoutedDevice()`）执行四态互斥判定（`PREFERRED_BOUND` / `ACTIVE_ROUTED` / `ROUTING_UNCERTAIN` / `ROUTING_DEVIATED`）；监听器绑定后台 `HandlerThread`（`AudioWorkerBus.callbackHandler`）；保留 `skippedNotPlayingCount`（原因 A）与 `skippedEmptyDevicesCount`（原因 B）原因拆分计数，以及 `LoopbackBus` 帧级时间戳算出的 `inProcessLoopbackLatencyMs` 延迟基线。

---

## 四、办公室首步任务清单

1. **门禁收口（若未全绿先做这步）**：运行 `./gradlew assembleDebug` 与 `./gradlew lintDebug`，确认 0 errors；随后执行三条全局 grep（`VOICE_COMMUNICATION` 实际调用、`microphone|mediaPlayback` 合并声明、单数 `getRoutedDevice(` 调用均应为 0）。
2. **真机验收**：连接一加 15，`adb devices` 确认在线，逐项跑通 `README.md` 的 **12 项验收清单**（重点：第 11 项约 180 秒升级 `KEEPALIVE_PENDING`；第 12 项连续启停 5 次无 `IllegalStateException`）。
3. **验收后**：严格对照工程实际代码重写更新云端方案页（`https://www.workbuddy.cn/space/d/cAdEexNNc8dpvYUvrLCjib`），随后开启 Phase 2：
   - **Listen 听得清**：48kHz 辅听 DSP + 16kHz 重采样送 Sherpa-ONNX 本地实时识别；
   - **Look 看得见**：实时双语/高对比悬浮字幕（非侵入式）；
   - **Learn 记得住**：本地 SQLite 纪要存储与可选用户显式开启的摘要能力。

---

## 五、办公室侧门禁收口记录（2026-12-01 09:35，宝弟于 JLFBAI 执行）

| 门禁项 | 结果 |
|---|---|
| `./gradlew assembleDebug` | ✅ **BUILD SUCCESSFUL in 2m 44s**（35 任务全执行；家里机卡死的 `processDebugResources`/AAPT2 层一次通过，证实卡点确为家里机虚拟卷环境问题） |
| `./gradlew lintDebug` | ✅ **BUILD SUCCESSFUL，0 errors**（14 warnings，均为 `OnRoutingChangedListener` 弃用等 API 演进提示，非缺陷） |
| grep① `VOICE_COMMUNICATION` 实际调用 | ✅ 0 处（仅 1 处防御性注释） |
| grep② Manifest `microphone\|mediaPlayback` 合并声明 | ✅ 0 处（49/54 行两个独立 service） |
| grep③ 单数 `getRoutedDevice()` 实际调用 | ✅ 0 处（实际调用为 280 行 `track.routedDevices`） |
| 修复 #1~#6 代码落实抽查 | ✅ 全部实证在代码（KEEPALIVE_OBSERVE_NANOS / removeCallbacksAndMessages+守卫 / onRoutingChanged 单参 / coroutineContext.isActive / playState / checkSelfPermission 门禁） |
| 产物 | ✅ `app/build/outputs/apk/debug/app-debug.apk`（24.3MB） |

办公室工具链（全部落移动盘，非破坏）：`P:/SOFTWARE/JDK/jdk-17.0.21.1+2`（Temurin 17，清华镜像）+ `P:/SOFTWARE/AndroidSdk/`（build-tools 35.0.0/36.0.0 + platforms;android-36 + platform-tools + cmdline-tools，dl.google.com curl 重试直取）；`settings.gradle.kts` 阿里云 Maven 镜像前置（google/mavenCentral 保留兜底）；`local.properties` 指向 P 盘 SDK。

**下一步**：一加 15 连接真机（开启 USB 调试），`adb devices` 确认后逐项跑 README 12 项验收。

---

## 六、Phase 1 真机验收归档（2026-12-01 15:51，办公室宝弟补录）

12 项验收 **11 项全绿 + 1 项已知限制**（逐项证据与判读详见 `README.md`「Phase 1 真机验收结论」章节，此处只记结论与关键事实）：

- **全绿 11 项**：权限/双服务/环回/路由四态/主观可闻/锁屏保活（180s 窗口严格生效）/断蓝牙 5s 窗口判定（跳过 0/0/0）/麦克风抢占（警报② 2s 内触发）/5 次启停零污染/强杀冷启动恢复（crash 空、无 FATAL）。
- **已知限制 1 项**：跨冷启动「识别上次异常终止」未实现——run-as 实证 App 零持久化状态（无 shared_prefs/databases），架构上不可能；Phase 2 backlog 已列 lifecycle marker 方案。
- **硬件实证修正家里机预期**：Run Plus 在一加 15 上实测 `type=8 = TYPE_BLE_HEADSET（LE Audio）`，**非** A2DP/SBC；LE Audio 全链路（枚举/绑定/列表判定）成立。BLE 重连 id 漂移（1760→1825）——绑定必须按名称重解析。
- **ColorOS 情报**：调试包权限弹窗可能被吞 + shell 无 GRANT_RUNTIME_PERMISSIONS；权限引导保留设置页直达兜底。
- **现场观察**：环回偶发呲呲声（自行消失未复现）；Phase 2 DSP 的 AGC/反馈抑制覆盖此场景。

**Phase 2 基准锁定：墨觉 Run Plus 单设备（办公室实测证据优先于家里机 A2DP 预期，设备类型/编码如实探测显示）。**

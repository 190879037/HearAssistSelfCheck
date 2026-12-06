# HearAssistSelfCheck · Phase 1 最小自检 Demo（v1.8 定稿）

> **Phase 2 / Phase 3 已叠加**：当前 versionName `0.3.0-phase3`。
> Phase 2：办公场景单回调级联 DSP + M3 深色声学 UI（已真机收官，见文末验收结论）。
> Phase 3：纯离线实时字幕（Look·清听）——48kHz 旁路多相重采样 + sherpa-onnx 中英流式 ASR + 录音笔式悬浮字幕 + CAPTION_ONLY 静音耳返。**已真机收口（2026-12-03，见文末 Phase 3 验证结论）**。
> 产品名：「清听」（LLL·Listen）；「辅听」旧称已全面更名。

## Phase 3 字幕模型布防（模型不进 APK，run-as 注入内部存储）

```powershell
.\tools\fetch_models.ps1          # 下载 4 个 ASR 文件到 third_party\model_files（hf-mirror 优先）
.\tools\fetch_models.ps1 -PushOnly # push /data/local/tmp 中转 → run-as cp 注入内部 filesDir
```

**⚠️ 注入路径红线（2026-12-02 一加 15 实证）**：adb push 到 external
`/sdcard/Android/data/<pkg>/files/` 后 shell 视图可见，但 App 进程内
`File.isFile()=false`——ColorOS 17 FUSE 沙箱对 shell 属主文件不可见。
**必须**经 `/data/local/tmp` 中转 + `run-as cp` 注入内部 `filesDir/sherpa/`（脚本已固化此流程）。

App 读取目录（内部存储，`CaptionEngine.modelDir/punctDir`）：
- ASR（必需）：`filesDir/sherpa/model/` — `encoder-epoch-99-avg-1.int8.onnx` / `decoder-epoch-99-avg-1.onnx` / `joiner-epoch-99-avg-1.int8.onnx` / `tokens.txt`
- 标点（可选）：`filesDir/sherpa/punct/model.onnx`（294,372,519 字节）— ct-transformer zh-en，final 定格句自动补标点；未部署则字幕照常出字仅无标点（优雅降级）

来源：`csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20`（Apache-2.0）
AAR：`app/libs/sherpa-onnx-2.0.1.aar`（官方 Release，SHA-256 `a8d09d1d…`，见 third_party/）

## 构建基线（严格锁定）

| 项 | 值 |
|---|---|
| compileSdk / targetSdk | 36 |
| minSdk | 29 |
| ABI | arm64-v8a + x86_64（保留模拟器验证能力） |
| 工具链 | AGP 8.10.1 · Kotlin 2.1.0 · Gradle 8.11.1 |
| UI | Kotlin + Jetpack Compose（单 Activity） |
| 第三方音频依赖 | 无（Phase 1 不引入 Sherpa-ONNX，保持轻量纯净） |

## 打开方式

1. 用 Android Studio（Ladybug 及以上，需支持 AGP 8.10）打开本目录；
2. 首次打开若提示缺失 Gradle Wrapper JAR，选择使用 Gradle 8.11.1（可让 AS 自动生成 wrapper）；
3. Sync 后直接 Run 到真机（一加 15 / API 36）或模拟器。

## v1.8 约束落实对照表

| 定稿约束 | 落实位置 |
|---|---|
| AudioRecord.read / AudioTrack.write 必须在专用后台音频 worker 线程 | 各服务内部专用 IO 线程（`hearassist-capture-io` / `hearassist-playback-writer`），严禁主线程调用 |
| RMS/字节/跳过/延迟经 `SelfCheckRepository` StateFlow 100ms 节流 | Repository 内 `AtomicLong` 暂存 + 常驻 100ms ticker 发布，UI 仅消费节流流 |
| VOICE_RECOGNITION 16kHz/16bit/单声道，严禁 VOICE_COMMUNICATION | `MicrophoneCaptureService.runCapture()` |
| UI 固定标注「音频源：VOICE_RECOGNITION（系统预处理已关闭）」，不出现"降噪：开/关" | `audioSourceLabel` 固定字段 + 通知文案 |
| `totalBytesWritten` 绝对字节索引（实际读取帧数×2，防短读偏移） | `addBytes()`，采集循环内逐帧累计 |
| AudioTrack = USAGE_MEDIA + CONTENT_TYPE_SPEECH；禁 MODE_IN_COMMUNICATION / setCommunicationDevice | `AudioPlaybackService.setupTrack()`（全工程无违禁调用） |
| `setPreferredDevice` true 仅 → PREFERRED_BOUND；实际生效以 `routedDevices` 列表核验 | `setupTrack()` + `patrolOnce()` |
| `addOnRoutingChangedListener(listener, workerHandler)` 强制后台 Handler，回调不直接判定断开、立即核验 | `AudioWorkerBus.callbackHandler`（专用 HandlerThread）+ 回调 → `patrolOnce()` |
| 前置门禁：`playbackState != PLAYING` → 跳过但递增 `skippedNotPlayingCount`（原因 A） | `patrolOnce()` 门禁 1 |
| PLAYING 但 `routedDevices` 空列表 → 递增 `skippedEmptyDevicesCount`（原因 B） | `patrolOnce()` 门禁 2 |
| API 36 互斥列表判定（严禁单数 `getRoutedDevice()`） | `patrolOnce()`：目标在列表→ACTIVE_ROUTED；无目标但有其他蓝牙→ROUTING_UNCERTAIN（不报警）；无蓝牙→ROUTING_DEVIATED（报警） |
| BECOMING_NOISY 是「即将切扬声器」预警而非「已断开」，不覆盖多 A2DP 并发静默切换 | `AudioPlaybackService` 注释 + 接收器仅触发立即核验 |
| 进程内环回延迟测量（每帧 `elapsedRealtimeNanos` 时间戳，write 消费时算差） | `LoopbackBus` + 播放 writer 循环 → `inProcessLoopbackLatencyMs`；注释写明 >100–150ms 实时性不可接受 |
| **严禁单 `<service>` 声明 microphone|mediaPlayback**（Android 14+ 冲突类型） | Manifest 拆分为两个独立 service |
| 双前台服务：`MicrophoneCaptureService`（microphone，通知 1001）/ `AudioPlaybackService`（mediaPlayback，通知 1002） | 两个独立服务文件 |
| 确定性串行启动（先 mic 确认 RUNNING 再 playback） | `MainActivity.startSelfCheck()`：StateFlow first{} + 6s 超时 |
| 启动异常 → 独立分类 SERVICE_START_FAILED，严禁混入路由四态 | 服务内 `startForeground` try-catch + UI 侧 try-catch，双端归类 |
| 进程级存活边界注释（同进程 / oom_score_adj 按进程 / 不代表保活通过） | `SelfCheckRepository` 类注释首段 |
| 运行中被回收 → 聚合报警「服务异常中断，建议切换笔记本协同模式」 | `prepareStop/consumeExpected*Stop` 协议区分主动停止 vs 系统回收 → CRASHED + 警报④ |
| ColorOS 悬浮窗/电池白名单引导 + ActivityNotFoundException 兜底 | `PermissionHelper` |
| UI 四大面板（设备列表 / 音频源+RMS+字节+延迟 / 四态指示器+跳过分因 / 四类诊断卡片） | `MainActivity.kt` |

## Phase 1 验收清单（真机：一加 15 + FreeClip 2 / RunPlus）

- [ ] 权限三件套申请成功；蓝牙设备列表出现目标耳机（名称 + id）
- [ ] 启动自检 → 通知栏出现**两条**前台通知（1001 采集 / 1002 输出）
- [ ] 戴耳机，正弦音模式耳机内听到 440Hz 提示音；路由状态 → ACTIVE_ROUTED（绿色）
- [ ] 切环回 → 耳机内听到低音量人声；延迟读数出现并稳定（关注是否 >100ms）
- [ ] RMS 波动、`totalBytesWritten` 持续增长（100ms 节流刷新）
- [ ] 拔耳机 → 日志出现「预警广播触发 + 立即核验」，路由态转 ROUTING_DEVIATED，诊断卡「路由冲突/偏离」
- [ ] 蓝牙切至车机/第二台设备（如有条件）→ ROUTING_UNCERTAIN（不误报断开）
- [ ] 从桌面点击图标（模拟后台启动受限场景）→ 诊断卡明确显示「服务启动失败（后台限制）」而非路由误报
- [ ] 挂机 ≥3 分钟无警报 → 诊断卡升级「长时间保活待验证」
- [ ] 锁屏 10 分钟后回看 → 若服务被回收，诊断卡「服务异常中断」+ 警报④
- [ ] 保活观察计时：诊断卡从 `PASS_SHORT_TERM`（短时路由并发通过）升级至 `KEEPALIVE_PENDING`（长时间保活待验证）严格发生在持续稳定运行约 180 秒（3 分钟）后，而非启动瞬间跳变（校验 `KEEPALIVE_OBSERVE_NANOS` 纳秒计时修复）
- [ ] 反复启停稳定性：连续点击启动/停止自检 5 次，确认无 `IllegalStateException` 崩溃、无旧路由状态残留（每次启动后路由态回到 IDLE）、`skippedNotPlayingCount` 不因正常启停而异常累积（校验 `onDestroy` 清队列 + `patrolOnce` 运行守卫修复）

## 已知边界

- **模拟器**：无蓝牙设备属正常；且模拟器系统需 API 36 才支持 `routedDevices` 列表接口，低版本巡检降级并明确提示。
- **啸叫**：环回模式必须戴耳机。
- **routedDevices 为 API 36 新增列表接口**：这正是 v1.8「严禁单数 getRoutedDevice()」的原因——单数接口无法做互斥多设备判定。
- Phase 2 展望：字节级回听定位（复用 totalBytesWritten 索引）、自研 DSP 降噪增益链路、LE Audio 延迟实测、Sherpa-ONNX 离线识别接入。

## Phase 1 真机验收结论（2026-12-01 办公室定稿归档）

真机：一加 15（PLK110，ColorOS 17 / Android 16 / API 36）+ 墨觉 Run Plus。12 项验收 **11 项全绿 + 1 项已知限制**：

| 组 | 项目 | 结论 |
|---|---|---|
| 1 | 权限三件套 / 双前台服务 1001+1002 / 采集环回 / 路由四态 / 主观可闻 | ✅ 全绿（RMS 259 波动、延迟 0.1ms、诊断卡「短时路由并发通过」） |
| 2 | 锁屏 ≈5 分钟保活 | ✅ PASS_SHORT_TERM → KEEPALIVE_PENDING 跳变严格发生在 180s 观察窗后；ColorOS 未冻结进程 |
| 3A | 断蓝牙 1–3s 窗口 | ✅ 警报① becoming-noisy → RoutingChanged → 警报③ ROUTING_DEVIATED，跳过 0/0/0（5s 内直接判定）；偏离期间延迟飙 143.7ms 橙警（如实反映劣化） |
| 3B | 麦克风抢占（分屏录音机） | ✅ 警报② 触发（连续 2000ms PCM 全零）；ColorOS 把 mic 优先级给前台录音机，App 2s 内逮住报警，无静默失败 |
| 4A | 连续 5 次启停 | ✅ 末轮状态零污染（字节归零重计 / 跳过 0/0/0 / 无残留警报） |
| 4B | am force-stop 强杀冷启动 | ✅ 恢复侧全过：crash 缓冲区空、无 FATAL、冷启动无僵尸状态、新会话完整可用。⚠️ 已知限制：「识别上次被强杀」未实现（run-as 实证零持久化状态）——跨冷启动检测需 lifecycle marker（Phase 2 backlog：运行时落盘 PID+时间戳、优雅停止清除、冷启动检测残留） |

### 关键硬件实证（Phase 2 基准）

- **Run Plus 实测 type=8 = TYPE_BLE_HEADSET（LE Audio）**，非家里机预想的 TYPE_BLUETOOTH_A2DP——LE Audio 设备可枚举/可绑定/可列表判定全链路成立，P1 低延迟辅听路线实证可行。
- **BLE 设备每次重连 id 漂移**（1760→1825）：Phase 2 绑定目标必须按名称重解析，严禁缓存 id。
- **ColorOS 17 情报**：调试包权限弹窗可能被系统吞（按钮无响应）+ shell 无 GRANT_RUNTIME_PERMISSIONS——权限引导需保留设置页直达兜底。
- 现场观察：环回期间耳机偶发呲呲声（自行消失，未复现未定罪；嫌疑：耳道漏音→mic 反馈环 / LE Audio 链路噪声；Phase 2 DSP 的 AGC+反馈抑制覆盖）。

## Phase 3 真机验证结论（2026-12-03 收口）

真机：一加 15 + 墨觉 Run Plus（LE Audio）。字幕链路**全绿**：

| 验证项 | 结论 |
|---|---|
| ASR 流式出字 | ✅ 冷启动 6s 引擎就绪，说话即出字（zipformer 中英双语） |
| 离线标点恢复 | ✅ final 定格句自动补句号/问号（ct-transformer 真机实时推理） |
| 录音笔式排版 | ✅ partial 顶部常亮 + final 句新→旧向下滚出（窗内 partial+3 行），主屏内嵌区与悬浮窗同步 |
| 悬浮字幕 overlay | ✅ 大字全屏可读、show/hide 幂等、未授权时主动拉起系统授权页 |
| 模型注入 | ✅ run-as 内部存储方案 100% 可靠（12-02 FUSE 坑已根治） |

### Phase 3 观察项（backlog，不挡验收）

- ~~静默幻觉~~ **已修复 + 60 秒硬核闭环验收通过（2026-12-03 深夜）**：CaptionEngine 输入侧能量迟滞门控（开门 300 / 关门 150 RMS、连续 700ms 静默关门、250ms 回看缓冲防丢首字、关门后悬挂 partial 立即定格）。真机实证：①约 54 秒纯静默段字幕零新增、丢弃计数 5497→12857 持续增长（门控阻断在工作）；②门控日志落 logcat `HearAssist.VAD` tag（`logGate` 双写：logcat + UI 日志环）；③开口唤醒「测试一下开门的识别」首字完整无吞、句号自动补全。证据归档：`tools/vad_60s_evidence/`（0s/30s/60s/唤醒四帧截图）+ 工程根 `vad_60s_verify.log`（76729 行含 21 条门控记录）。
- **录音笔式排版定稿（2026-12-03 22:40 泡哥拍板，参考微信 AI 录音笔）**：旧句在上、新句向下追加、partial 沉底持续增长；悬浮窗固定 4 行高度（fontSpacing 运行时计算，跨设备可移植）杜绝行数增减的整块跳动；首次实现方向反了（新句在上）已当场纠正。
- Run Plus 设备卡延迟读数偶发跳变（13.2ms→0.0ms）——巡检瞬值显示问题。
- 12-02/03 迭代记录：`CaptionTextNormalizer`（字幕文本规整）、产品名「辅听」→「清听」全面更名（红线文案「系统预处理已关闭」完好未动）。
- **换机重装注意（2026-12-03 实证）**：跨构建环境 debug keystore 不一致 → `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，卸载重装会清空 filesDir 模型——先 `run-as cat` 模型到 `/data/local/tmp` 中转，装完再 `run-as cp` 注回（模型 493MB 全程不掉机）；重装后 RECORD_AUDIO 等运行时权限全部清空，ColorOS `pm grant` 静默失败，**必须手动**设置→应用→清听→权限逐项允许（服务循环重启 = 权限门禁按设计拦截）。

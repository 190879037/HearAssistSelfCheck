# HANDOFF_TO_HOME · 交接家里华为笔记本（LTHWFB）

> 交接时间：2026-12-01 18:10，宝弟于办公室 JLFBAI 收口。
> 接手前必读：本文档 + `HANDOFF_TO_OFFICE.md`（红线与完整历史都在里面）+ `README.md`（唯一真相源）。

---

## 一、项目当前状态（一句话版）

**Phase 1 自检验收收官（11 绿 + 1 已知限制）→ Phase 2 DSP+UI 真机收官 → Phase 3 纯离线字幕（Look）代码已叠加，门禁全绿，待真机验收。** versionName `0.3.0-phase3`。

## 二、办公室今日成果（2026-12-01 白天，JLFBAI）

| 事项 | 结果 |
|---|---|
| 双门禁（最新 Phase 3 代码） | ✅ `assembleDebug` 通过（APK 17:38）+ `lintDebug` **0 errors**（16 warnings，全部既存：`OnRoutingChangedListener` 弃用提示等，非缺陷） |
| 三条全局 grep | ✅ 0 违规（命中均为"严禁…"防御性注释） |
| Phase 1 真机验收 12 项 | ✅ 11 项全绿 + 1 项已知限制（跨冷启动异常记忆，架构上不可能，Phase 2 backlog 已列 lifecycle marker 方案），证据截图 `screen_group*.png` + `hearassist_logcat.txt` 在工程根目录 |
| 工具链随盘化 | ✅ JDK17（Temurin）+ Android SDK（platform 36 / build-tools 35+36 / platform-tools）落在 `P:\SOFTWARE\`，非破坏性 |
| Phase 3 依赖 | ✅ `third_party/sherpa-onnx-2.0.1.aar` + 4 个模型文件（zipformer 中英流式 bilingual，Apache-2.0）已就位，**模型不进 APK，adb push 注入** |

关键实证修正（家里机旧预期作废）：一加 15 上墨觉 Run Plus 实测 **TYPE_BLE_HEADSET（LE Audio）**，非 A2DP/SBC；BLE 重连会 id 漂移（1760→1825），绑定必须按名称重解析。

## 三、家里机环境差异与开机注意（重点）

### 1. local.properties 的两个选择
办公室留存的 `local.properties` 指向随盘工具链：`sdk.dir=P:\SOFTWARE\AndroidSdk`。
- **选择 A（推荐，零改动）**：接盘后先跑 `Align-DriveLetters.cmd` 确认盘符仍为 `P:`，直接沿用随盘 SDK 构建；
- **选择 B**：用家里机自有 SDK（`D:\Android\Sdk`），把 `local.properties` 改成 `sdk.dir=D\:\\Android\\Sdk`。
两条路都已验证可构建，任选其一，**不要两个混用**。

### 2. Gradle 缓存现状（家里机）
- Gradle **8.11.1**（腾讯镜像下载已校验）与 **9.1.0** 发行版均在家 `C:\Users\Administrator\.gradle\wrapper\dists\`——首构建**无需联网下载**发行版；
- Wrapper 三件套齐全，`distributionUrl` 指向腾讯云镜像 `gradle-8.11.1-bin.zip`（与 AGP 8.10.1 官方配对，勿改版本号）。

### 3. ⚠️ 家里机环境病（11-30 深夜实锤，jstack + df 双证据）
家里机挂载的虚拟卷（WinFSP / AList / 夸克网盘嫌疑最大）一旦无响应：
- Gradle VFS 卷枚举假死（daemon 起来后分钟级零输出）——**已根治**：`gradle.properties` 已固化 `org.gradle.vfs.watch=false`，勿删；
- AAPT2 daemon Link timeout（`processDebugResources` 卡死，跨 8.11.1/9.1.0 复现）。

**回家首构建若再卡死，先做这个诊断再谈别的**：
```bash
timeout 15 df -h   # 15 秒内出不全 = 有卷挂了，先恢复/断开网盘卷，再跑构建
```
- 依赖解析需联网时走阿里云 Maven 前置（`settings.gradle.kts` 已配，google/mavenCentral 兜底保留）。

## 四、Phase 3 续推待办（按序）

1. **门禁复核**（预计直接绿）：`./gradlew assembleDebug` + `./gradlew lintDebug` → 0 errors；三条 grep 复核。
2. **模型注入**：`.\tools\fetch_models.ps1 -PushOnly`（模型已在 third_party，仅推送）→ `/sdcard/Android/data/com.paoge.hearassist.selfcheck/files/sherpa/model/`（4 个文件）。
3. **Phase 3 真机验收**（一加 15，注意 USB 调试 + ColorOS 权限弹窗可能被吞，兜底走设置页直达）：
   - 48kHz 旁路多相重采样（`Resampler48kTo16k.kt`）→ sherpa-onnx 流式 ASR（`CaptionEngine.kt`）出字稳定性；
   - 悬浮字幕（`CaptionOverlay.kt`）：双语/高对比、非侵入；
   - `CAPTION_ONLY` 静音耳返模式；
   - 回归 Phase 1/2 关键项：路由四态、双服务通知、5 次启停、KEEPALIVE 180s 计时。
4. **验收通过后**：对照实际代码重写云端方案页，推进 Learn（本地 SQLite 纪要）。

## 五、红线（详见 HANDOFF_TO_OFFICE.md 第三节，此处只列索引）

① 离线纯本地，严禁网络 SDK；② 双前台服务独立声明（1001/1002）；③ `VOICE_RECOGNITION` 采集源死锁；④ AudioTrack + `setPreferredDevice`，严禁 `MODE_IN_COMMUNICATION`；⑤ `routedDevices` 复数列表四态判定 + 双跳过计数防说谎。Phase 3 补充：**模型文件不进 APK**，adb push 注入（控制包体与合规）。

## 六、快照与回退

| 快照 | 说明 |
|---|---|
| `HearAssistSelfCheck_v1.8_20261130.zip` | Phase 1 v1.8 初始定稿 |
| `HearAssistSelfCheck_v1.8.1_20261201.zip` | 6 处修复收口（凌晨） |
| `HearAssistSelfCheck_v1.8.2_phase3_20261201.zip` | **本次交接点**：Phase 3 代码 + 模型 + AAR 全量（含 185M third_party） |

# cvpro-build-audit（Clash Verge Pro 构建、生成与全过程复核）

- 日期：2026-12-26
- 第一阶段任务（09:37–10:26）：只读复核构建/生成链、自启动判定、环境影响与全过程问题。
- 第二阶段任务（10:27 起）：修复严重 CORS/XSS 与其他可选高危项，并用源码自建 core 替换原来对原 Clash Verge 配置/9097 的依赖。
- 状态提示：第一阶段主报告是**修改前的只读快照**，其中“没有修改工作副本”等描述只适用于第一阶段。当前生效的修改、备份、验证与限制请看第二阶段报告。
- 输入：交接材料 `..\cvp-closeout-handoff\`、CVPro 当前源码/脚本/文档、原始交接手册与桌宠/Mini 更新说明、现网只读探测。

## 产物

| 文件/目录 | 说明 |
|---|---|
| [CVPro安全修复与源码自建核心实现_20261226.md](CVPro安全修复与源码自建核心实现_20261226.md) | **第二阶段/当前**：C-01/C-02 方案与验收、其他高危修复、自建 core 连接方式、已改文件、备份、仍余限制。 |
| [CVPro构建与全过程复核报告_20261226.md](CVPro构建与全过程复核报告_20261226.md) | 第一阶段只读复核快照：启动/不启动判定表、环境影响、C/H/M/L 问题、全过程回顾。 |
| [evidence/hashes.txt](evidence/hashes.txt) | 关键文件 SHA-256、大小、mtime；三处主 ICO 同哈希。 |
| [evidence/baseline.json](evidence/baseline.json) | 接手时 CVPro/原 Clash 服务进程、8788 监听、服务、HKCU Run。 |
| [evidence/shadow-build.txt](evidence/shadow-build.txt) | 两次隔离影子构建的退出码、大小、哈希与警告数。 |
| [evidence/live-probes.txt](evidence/live-probes.txt) | 修复前现网 CORS 头、缺失路由的只读/无状态响应（历史）。 |
| [evidence/syntax-check.txt](evidence/syntax-check.txt) | pwsh 7 / PS 5.1 解析检查、HTML 内联 JS 语法检查。 |
| [evidence/security-probes.json](evidence/security-probes.json) | 修复后对桥的 13 组 Host/Origin/CSRF/OPTIONS/缺失路由负向与正向探测。 |
| [evidence/xss-browser-result.json](evidence/xss-browser-result.json) | 真实 Chrome 无头加载补丁桥页面后的 12 项 XSS/CSP/CSRF 测试结果（pass=true）。 |
| [evidence/state-sanitization.txt](evidence/state-sanitization.txt) | 账本不再持久化 host、无 LOCALAPPDATA 回退、token 不入 stdout 的验证。 |
| [evidence/owned-core-e2e.txt](evidence/owned-core-e2e.txt) | 源码自建 core 启动、桥连接、托盘在线状态、退出回收记录。 |
| [evidence/fixed-hashes.txt](evidence/fixed-hashes.txt) | 第二阶段修改/新增关键产物哈希。 |
| `scripts/security-probes.ps1`、`scripts/xss-browser-test.js` | 可复跑的安全/浏览器回归脚本。 |
| `work/shadow-a/`、`work/shadow-b/` | 影子编译 exe 与日志；仅用于验证，**不是发行包**。 |

## 第一阶段验证结论（历史；第二阶段修复后以新报告为准）

- **构建动作本身**：`Shell\build.ps1` 只调用 csc，不启动任何成品/原版程序；两次影子构建退出 0，构建前后进程基线不变，未打开浏览器。
- **运行全链路**：壳路径传 `-NoBrowse` 不打开系统浏览器；但独立运行 Pro 桥不带该开关会 `Start-Process $ListenUrl` 自动开默认浏览器；WebView2 失败回退 Edge 的对话框默认按钮为「是」。所以目前不能宣称「任何时候都不自动打开网页版」。
- **原 Clash Verge**：项目代码未发现启动 `clash-verge.exe`/`verge-mihomo.exe` 的调用；但现有 HKCU Run `ClashVerge` 登录自启仍在，属存量系统设置，未来登录可能独立启动原版。
- **不是正式版**：确认桥的通配 CORS 在未被浏览器本地网络策略拦截（或用户授权本地访问）时可让外部网页调用本机 mihomo 控制面、多个 innerHTML 拼接存在存储型 XSS 面、`/api/_meta` 与 `/api/_ws` 未实现、`/api/_core/start` 不存在且与「不自动启动原版」目标冲突，另有隐私数据无界、`%LOCALAPPDATA%` 回退、托盘离线仍绿、构建不可复现等问题。详见主报告。
- **未验证**：完整 GUI/真鼠标手势、内核在线时各接口、DWM/双屏/全屏、24h 稳定性、跨机部署。本次只做了源码核对、影子编译、语法和现网只读探测，未运行任何成品。

## 第一阶段对环境的影响

本次只新增本目录内的报告、证据、影子构建 exe/日志（仅数百 KB 磁盘占用）。未写 CVPro 工程目录、注册表、服务、自启、junction、原 Clash 数据；未启停 CVPro/原 Clash/内核。主报告 §4 另列现有迁移造成的 4 个 junction、C 盘服务目录、原版 Run 值和 CVP 运行期写入/隐私影响。

## 第二阶段对环境与工程的改动

已修改工作副本内的 HTML、桥、启动脚本、Shell.cs 并重编译 exe；新增 `Start-CVProCore.ps1`、`core/`（源码编译的 mihomo 核心、来源/许可/构建说明）、`vendor/mihomo-1.19.35/` 与根 `README.md`。旧文件和旧账本备份在 `M:\AITools\DSHPortable\backup\cvpro-security-fix-20261226-102932`。验证用临时 core、CVProShell、桥已停止，最终 8788/自建 core 端口无残留；没有启动或修改原 Clash 程序/服务/自启/junction。新报告 §5 有完整影响说明。

# CVPRO 严重问题修复与源码自建核心实现

日期：2026-12-26（Asia/Shanghai）  
对象：`M:\AITools\ClashVergePro`  
备份：`M:\AITools\DSHPortable\backup\cvpro-security-fix-20261226-102932`（修改前 HTML、桥、Shell.cs、exe、旧状态账本）

## 0. 完成范围

本次不是只给建议，已经落地以下修改并做了运行验证：

1. **C-01**：删除通配 CORS，桥 API 只接受自同源浏览器请求与带每启动随机 CSRF 的写请求；不再将带 secret 的控制面暴露给第三方网页。
2. **C-02**：修复节点/组/规则/连接/模板/进程/主机等数据的输出转义，并加逐启动 nonce 的 CSP；用真实 Chrome 无头加载验证 XSS 载荷未执行、DOM 未注入恶意元素。
3. **其他高危**：默认不自动打开浏览器、移除假的 `_core/start` 自动拉起、移除 `%LOCALAPPDATA%` 账本回退、持久化不再保存 host 明细并设上限、离线托盘不再亮绿、Edge 回退默认选“否”。
4. **不再连接原 Clash Verge**：桥只读取 / 连接 CVPRO 自己的 core 配置；不再读取原 `%APPDATA%` 配置，不再默认连 9097。
5. **源码自建 core**：从 mihomo v1.19.35 源代码编译出 `core\cvpro-core.exe`（vendor 源码在 `vendor\mihomo-1.19.35`），由本项目启动器在用户启动时拉起一个独立用户态侧车（专用回环端口、自动生成的 secret、最小 `MATCH,DIRECT` profile），桥通过该自建 core 的 HTTP 控制口连接。

没有做到、也没有冒充完成的事项见 §7：`_meta`/`_ws` 的完整实现、订阅导入、TUN/系统代理接管、代码签名、以及对 Clash Verge **Rust/Tauri 客户端源码**的完整 fork。当前自建 core 是“已从源码编译、能独立通信”的最小侧车；它不使用原客户端，但也还不能替代原客户端做真实代理。

---

## 1. C-01 通配 CORS/控制面暴露：方案与验证

### 1.1 设计

修改文件：`启动控制台_Pro.ps1`

- **删除所有** `Access-Control-Allow-Origin` / `Allow-Methods` / `Allow-Headers` 输出；跨站预检不再回 204，回 403 或 405。
- **Host 校验**：所有请求必须为 `127.0.0.1:<桥实际端口>`，否则 403；阻止 DNS rebinding 把外部域名解析到回环后绕过。
- **浏览器来源校验（所有 `/api/*`）**：
  - 有 `Origin` 时必须精确等于 `http://127.0.0.1:<实际端口>`；
  - 有 `Sec-Fetch-Site` 时只允许 `same-origin` 或 `none`，`cross-site`、`same-site` 拒绝；
  - 有 `Referer` 时必须属于自身 origin，否则拒绝。
  手工 CLI 请求通常没有这些头，仍可用于本机排障；浏览器跨站请求会带这些现代头，旧浏览器不带时还有下一层 CSRF。
- **写操作 CSRF**：桥启动时用加密 RNG 生成 32 字节十六进制 `CsrfToken`（128 bit 以上随机，实际存 64 hex 字符）。所有非 `GET/HEAD/OPTIONS` 的 `/api/*` 请求必须带 `X-CVPro-CSRF` 且匹配；`/api/_shutdown` 继续走原有 `X-Pro-Token`，不混用。
- **同源页面注入**：`/` 和 `/index.html` 响应把静态占位符 `__CVPRO_CSRF__` 替换为本次桥的令牌；不落盘、不发日志、不进入命令行。前端统一在 `api()` 的写方法、直接 `proSwitch` 的 `fetch` 中加该头。
- **响应加固**：`X-Content-Type-Options: nosniff`、`Referrer-Policy: no-referrer`、`X-Frame-Options: DENY`；HTML 响应加逐启动 nonce 的 CSP 和 `Cache-Control: no-store`。
- **失败关闭**：HTML 若缺安全占位符，不返回缺 CSP 的页面，直接 500 JSON。

### 1.2 验收标准与结果

测试脚本：`scripts\security-probes.ps1`；原始结果：`evidence\security-probes.json`（对实际 8788 桥、补丁后运行）。

| 验收项 | 预期 | 实测 |
|---|---|---|
| HTML 无 Origin GET | 200；含 CSP；含 64 位十六进制 CSRF meta；nonce 与 CSP 完全一致；占位符消失 | 200；`tokenLength=64`、`cspExact=True`、`placeholderGone=True` |
| 正常本机 `/api/_health` GET | 200 | 200 `{"ok":false,...}`（离线时）或 `ok:true`（自建 core 在线时） |
| 伪造 `Origin: https://evil.example` 的 GET | 403；不得有 ACAO | 403 `cross-origin request blocked`；所有探测响应 ACAO 为空 |
| 第三方 `OPTIONS` 预检（请求 POST + content-type） | 不返回允许跨源的头；403 | 403，无 ACAO/ACAM/ACAH |
| `Sec-Fetch-Site: cross-site` 的 GET | 403 | 403 `cross-site request blocked` |
| 第三方 `Referer` 的 GET | 403 | 403 `foreign referer blocked` |
| 自同源 Origin + Sec-Fetch-Site + Referer 的 GET | 200 | 200 |
| 写请求无 CSRF / 错 CSRF | 403；不得到路由或 mihomo | 均 403 `csrf token required` |
| 写请求带正确 CSRF | 可到路由；未实现路由回明确 501 | POST `_meta` 带正确 token = 501（证明不是被 CSRF 拦） |
| 伪造 `Host: evil.example` | 403 | curl 实测 403 |
| 原 `_core/start` 类自动启动 | 不允许 | 无 token 403；正确 CSRF 时为 501 `automatic core launch is disabled by design` |
| token 是否泄露到 stdout/日志 | 不出现 | fixture stdout 扫描：shutdown token 未出现、64-hex CSRF 未出现 |

**残余边界**：这层设计防的是“外部网页借浏览器调用本机控制面”。同用户权限的恶意本机进程仍可读项目脚本/配置和进程内存，纯回环桥无法防这种本地攻击；代码签名/ACL 属于后续发布安全。CSRF 比较使用普通字符串比较，没有做常量时间处理，但在本机回环模型下优先级低；高安全需求应再换成恒定时间校验。

---

## 2. C-02 存储型 XSS：方案与验证

### 2.1 设计

修改文件：`Clash Verge Pro.html`

1. **输出编码修复**：加强 `esc()`（增加单引号）；对受订阅/内核控制的字符串做上下文转义：
   - `paintCountryPick` 的地区 `<option>` 值与文字；
   - `openRegionMenu` 的组名、地区名与 `data-r`；
   - `paintFlow` 的进程/主机列表；
   - `paintNodes` 的节点名；`buildGroups` 的组名/角色标签；
   - `paintRules` 的 rule type、payload、proxy；`paintConns` 的 id、host、process、chains 和 `data-close`；
   - `paintMatches` 的 host/rule/ts；`paintTemplates` 的 file/type/uid；
   - `paintSysRows` 的 meta 名称与日志级别；`offerChainSwitch` 的 group/node/payload/当前节点。
   原本已正确转义的 `paintTop`、`paintSankey`、`paintFlow` 部分等保留。
2. **CSP 第二道防线**：桥为每次启动生成独立的随机 nonce（18 字节 Base64），响应头：
   `default-src 'none'; script-src 'nonce-<random>'; style-src 'unsafe-inline'; img-src 'self' data:; font-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'; object-src 'none'`
   页面唯一的内联主脚本带 `nonce="__CVPRO_NONCE__"`，加载时替换。没有内联 `onclick` 属性；所有交互均由主脚本 `addEventListener` 绑定。CSP 即使遇到遗漏的 `innerHTML` 注入也会阻止内联事件处理器（`script-src-attr`）或外部脚本、iframe、object 等。
3. **不再保留自动拉起逻辑**：`ensureCore` 删除；`putNode` 在核心离线时只提示“请手动打开 Clash Verge 后再试”，不重试假接口；`proSwitch` 错误里的固定 8788 改为实际 `BRIDGE_PORT`。

### 2.2 验收标准与结果

真实浏览器测试：Chrome 无头（`--headless=new`），加载由**打过补丁的桥**伺服的测试 HTML；测试脚本 `scripts\xss-browser-test.js` 把恶意字符串放入所有高风险数据入口并调用对应渲染函数。结果在 `evidence\xss-browser-result.json`。

载荷：`<img id="xss-injected" src="data:image/gif;base64,..." onerror="window.__xssFired=(window.__xssFired||0)+1">`

| 测试项 | 结果 |
|---|---|
| `escape-helper`（`esc()` 后不出现 `<img`） | PASS |
| `paintNodes-escaped`：`#nodeList` 无 img，文本保留原字符串 | PASS |
| `buildGroups-escaped`：`#groupList` 无 img | PASS |
| `openRegionMenu-escaped`：`#regionMenu` 无 img | PASS |
| `paintRules-escaped`：`#ruleBody` 无 img | PASS |
| `paintConns-escaped`：`#connBody` 无 img，dataset 保持原值 | PASS |
| `paintMatches-escaped`：`#recentRows` 无 img | PASS |
| `paintTemplates-escaped`：`#tplRows` 无 img | PASS |
| `paintFlow-escaped`：`#flowBody` 无 img | PASS |
| `paintSysRows-escaped`：`#sysMeta` 无 img | PASS |
| `paintCountryPick-escaped`：`#countryPick` 无 img | PASS |
| `csp-blocks-inline-event-handler`：直接 innerHTML 塞带内联 handler 的 img 不执行 | PASS；`xssFired=0`；CSP violation 为 `script-src-attr` |

同一次浏览器测试还验证了前端凭证联动：

- 页面内 `GET /api/_health` → 200；
- 页面内 `POST /api/_meta` 不带 `X-CVPro-CSRF` → 403；
- 带页面注入的 `CSRF_TOKEN` → 501（令牌有效、路由未实现，而不是被拦截）。

12 项全过，`finalXssFired=0`。测试只作用于 `work\fixture-runtime` 副本；真实 HTML 的 CSP 头、nonce、token 注入通过同一桥代码路径。

**残余边界**：`style-src` 仍为 `'unsafe-inline'`（页面大量内联样式），未做纯 CSS 注入的全域证明；未来新增把不可信数据直接放入 `style`/URL 的代码仍须审查。`el(tag,cls,html)` 仍接受 HTML 片段，约定调用方不得传未转义外部字符串。**不要回退这些转义或 CSP。**

---

## 3. 同轮修复的其他高危问题

### H-01 自动打开浏览器 / Edge 回退默认值

- 改 `启动控制台_Pro.ps1`：`-NoBrowse` 保留兼容；新增显式 `-Browse`。条件从“没有 `-NoBrowse` 就打开”改为“仅 `-Browse` 且未 `-NoBrowse` 才打开”。默认不打开浏览器。
- 改 `Shell.cs`：WebView2 失败时的 Yes/No 对话框默认按钮由 Button1（是）改为 Button2（否），文案注明“不推荐，默认不会打开浏览器”。
- 实测：用补丁桥启动 fixture，健康就绪后查询 `chrome.exe`/`msedge.exe` 带 `127.0.0.1:18888` 的命令行为 **0**；正式壳运行日志没有外部浏览器启动，只有内嵌 WebView2。

### C-03 / 假自愈

- 前端删除 `ensureCore()` 与 POST `/api/_core/start`；离线只显示“请手动打开 Clash Verge”。
- 桥对所有 `/api/_core/*` 先于通用透传返回 501 的明确 JSON（正确 CSRF 时也是 501），不会落到 mihomo，更不会启动任何客户端/内核。
- 实测：无 CSRF 403；有 CSRF 501；原版 `clash-verge.exe`/`verge-mihomo.exe` 进程始终为 0。

### H-04 账本隐私与无界增长

- 加载旧账本不再载入 `hosts` 内容；
- 运行中内存里仍可给当前会话 UI 展示 host 排行，但单进程最多 32 个 host、最多 128 个进程；
- `Save-ProState` 写盘前生成投影：只含 date/switch quota、lastRoute、totalDown/Up、capturedBytes、routeBuckets、按聚合流量前 128 的 processMap（仅 d/u/proxy，**无 hosts**）；
- 已备份并清理当前工作副本 `Shell\data\state_JLFBAI_1f43f341.json`：从 38,231 B 降到 12,982 B，128 个进程聚合，无 `hosts` 字段。
- 验证：`evidence\state-sanitization.txt`。fixture 中放入 `hosts: secret.example=10` 后加载并优雅退出，结果 `switchCount=2` 保留、`processMapNames=demo`、`hostsFieldPresent=False`、`secretHostStillInFile=False`。

### H-05 禁止回退写 `%LOCALAPPDATA%`

- 删除 `$StateFallbackDir` 及 Save 时切盘逻辑；`Shell\data` 不可写时只在内存运行并 stdout 警告，不再创建/写入用户目录。
- 实测：fixture 优雅退出后 `%LOCALAPPDATA%\CVPro` 不存在；源码已无 `LOCALAPPDATA\CVPro` 引用（只有 Shell.cs 里“不写 LOCALAPPDATA”的注释）。

### H-06 离线托盘仍绿

- `ApplyTrayStatus` 现在读取 `snap["online"]`：
  - 桥不可达/null → 灰 `[bridge offline]`；
  - 桥在但 `online=false` → 灰 `[CORE OFFLINE]`，code=0；
  - 内核在线且 allRedAlert → 琥珀；
  - 只有内核在线且无全红 → 绿。
- 托盘创建初始图标改为 `TrayIconFor(0)`（灰），首次轮询成功且内核在线前不亮绿。
- 实测日志（见 `evidence\owned-core-e2e.txt`）：
  - 自建 core 未运行时：`tray status -> GRAY(offline) | ... [CORE OFFLINE]`；
  - 自建 core 在线且 `/api/_health ok:true` 后：`tray status -> GREEN(ok) | ... [OK]`。

### H-02 / H-03 的边界处理（改善但不等于完成）

`/api/_meta` 与 `/api/_ws` 仍没有完整实现，但现在会先于通用透传返回 501 JSON，不再伪装成离线 503 或去撞 mihomo；前端对应的失败不会走到原客户端。它们是功能缺口而非本次两个严重安全问题，完整实现见 §7 的后续项。**不能把这两条说成已经修好功能。**

### H-07 代码签名/完整性：未完成

没有代码签名证书，本轮没有伪造“已签名”。exe/PS1 仍为 NotSigned，`-ExecutionPolicy Bypass` 仍在桥启动/PowerShell 入口使用。缓解：现已限制模型/数据边界、发布物清单与哈希见证据，但发布前必须做签名/发布哈希校验，并考虑将脚本放入仅当前用户可写且完整性可验证的位置。

---

## 4. 桥接如何连接：源码自建 core，不复用原客户端

### 4.1 结合实际落地

```
用户双击 Start-CVPro.bat / Start-CVPro.ps1
  ├─（仅用户主动启动）Start-CVProCore.ps1
  │     core\cvpro-core.exe -d Shell\data\core -f Shell\data\core\config.yaml
  │     - 127.0.0.1:<随机空闲 controller 端口>
  │     - 127.0.0.1:<随机空闲 mixed 端口>
  │     - secret 由本机加密 RNG 生成，写仅在 Shell\data\core\config.yaml
  │     - owner.json 记录 PID/启动时间/端口，用于只回收自己启动的进程
  │     - 最小 profile：MATCH,DIRECT；不复制原 Clash Verge 的配置/订阅/secret
  │     - 不使用原 Windows 服务、TUN、系统代理，不自动接管流量
  └─ shell → CVProShell.exe
        └─ owned bridge：启动控制台_Pro.ps1 -NoBrowse
             只读 Shell\data\core\config.yaml 的 127.0.0.1:<端口> 与 secret
             → HttpWebRequest GET/PUT http://127.0.0.1:<端口>/... + Authorization: Bearer <secret>
             → 自身 HttpListener 127.0.0.1:8788 对 WebView2 提供同源 /api/*
  壳退出 → 启动器 WaitForExit 返回 → Start-CVProCore.ps1 -Stop（只停本次拉起的 core）
```

- 桥源码 `Get-MihomoConfig` 现在**只**读 `Shell\data\core\config.yaml`；默认端口 19097，不读 `%APPDATA%\io.github.clash-verge-rev...`，不读 `%LOCALAPPDATA%\...`，不连接 9097。原 Clash Verge 的目录、服务、Run 值完全不在启动/连接路径中。
- `Start-CVProCore.ps1` 只接受 127.0.0.1 controller，验证 secret 长度与端口；只杀有 owner PID+启动时间+路径证明的自建 core；已运行则返回 10（启动器不会误停）。
- 自建 core 退出后由启动器清理；若壳被强杀，壳/桥可能需手动清理（本次自动化验证后已用精确路径清理遗留桥并确认 0 残留）。
- 启动器代码路径会弹出冲突提示（若启用系统代理）并可能清 HKCU 代理；本次验证时 ProxyEnable=0，无弹窗，也未修改注册表。原 Clash 自启未动。

### 4.2 源码来源与“Clash Verge”口径

- 实际编译、实际进入运行路径的是 **mihomo v1.19.35 源代码**（Clash Verge Rev 使用的核心引擎）：
  - 源码完整 vendored 在 `vendor\mihomo-1.19.35`（1052 个文件，约 4.9 MB；含 LICENSE）；
  - 已用 Go 1.26.12 `CGO_ENABLED=0`、`-tags with_gvisor` 构建成功，退出 0；
  - 产物 `core\cvpro-core.exe` 61,088,768 B，SHA-256 `699F48C46979DA1592E4AB052B5FBC017BBD2B5CD63BF5FE0BAC954B45C78E91`；
  - `-v`：`Mihomo Meta v1.19.35-cvpro-src windows amd64 with go1.26.12 2026-12-26 / tags with_gvisor`；
  - `core\SOURCE.json` 记录 tag、commit `af0c8cd6fe314e01cad8bb6bfbe3df717262a1a0`、工具链、标签、哈希；`core\BUILD.md` 记录复现命令；`core\LICENSE.txt` 保留 GPL-3.0。
- 同时只读取了 **Clash Verge Rev v2.6.0 源码**对照（tag 指向 commit `a5f58a7f5a95eb59cba5e6b7bbe3bb858185c8fd`）。其本地服务是嵌入式 `warp` server + `x-instance-token`，核心管理在 `CoreManager::global()`、通过 `tauri_plugin_mihomo` 的 LocalSocket 通信。若要原样 fork 它的 GUI/服务层，后续应：固定该 tag、独立 app identifier/数据目录、独立 singleton 记录与服务名、只编译自建 mihomo 作为 sidecar、在 fork 内提供 CVPRO 的 DTO/事件流命令；**不能**拿已安装的 `clash-verge.exe` 当运行时或调用原 `clash_verge_service`。
- **边界声明**：本次真正编译并跑通的是 mihomo 核心源代码；没有把 Clash Verge 的 Rust/Tauri GUI 整包编译成新客户端（当前机器无 Rust/完整 MSVC 工具链，构建产物 48 MB 级源码树也仅作对照，未 vendor 到运行路径）。如果“直接使用其原有源代码”特指 Clash Verge 客户端本体源码而非其核心引擎，这部分属于尚未落地的后续，不应误报已完成。

### 4.3 实测连接链路

1. **手动启 core**：`Start-CVProCore.ps1` 退出 0，core PID 39572，controller=127.0.0.1:51741，mixed=127.0.0.1:51742；带 secret GET `/version` 返回 `{"meta":true,"version":"v1.19.35-cvpro-src"}`；原 `clash-verge.exe`/`verge-mihomo.exe` 进程为 0，原 9097 无监听。
2. **整链**：`Start-CVPro.ps1` 启动（隐藏，PID 27072）→ `cvpro-core.exe` PID 43024 → `CVProShell.exe` PID 36072 → `GET 127.0.0.1:8788/api/_health` = `{"ok":true,"bridge":"pro-1.0","version":"v1.19.35-cvpro-src"}`；`GET /api/proxies` 200（收到自建 core 的 DIRECT/COMPATIBLE 等）；`bridge_boot.log` 显示 `Core http://127.0.0.1:51741 (from CVPRO Shell\data\core\config.yaml)`；`launcher.log` 随后记录 `tray status -> GREEN(ok) | ... [OK]`；原 Clash 进程仍为 0。
3. **退出清理**：强杀 CVProShell 后启动器退出，自己启动的 core 停止；强杀遗留的桥（正常托盘退出会优雅停）用精确命令行匹配清理，最后 CVProShell/core/桥/原 Clash 均 0，8788/51741/51742 无监听。
   - 完整时间线/字段见 `evidence\owned-core-e2e.txt`。

**限制**：当前自建 core 是独立、最小、`MATCH,DIRECT` 的只读/直连 profile，不包含订阅、代理节点或 TUN；不会改系统代理，不会接管任何流量，也没有导入原来 profile 数据。因此它是“连接链路已独立且可验证”的基础，不是可用于日常代理的完整内核数据面。

---

## 5. 修改文件、备份与影响

| 路径（项目内） | 变化 | 关键点 |
|---|---|---|
| `Clash Verge Pro.html` | 修改 | CSRF meta/hook、nonce script、转义修复、移除 ensureCore、动态端口提示 |
| `启动控制台_Pro.ps1` | 修改 | CORS 移除、Host/来源/CSRF、CSP、状态脱敏、禁 LOCALAPPDATA 回退、仅读自建 core |
| `Start-CVPro.ps1` | 修改 | 启动自建 core，等壳退出后回收；仍只启动 CVProShell，不启动原 Clash |
| `Start-CVProCore.ps1` | 新增 | 自建 sidecar core 的生成/启动/健康检查/所有权停止；UTF-8 BOM；PS5.1/pwsh7 均可解析 |
| `Shell\Shell.cs` | 修改 | 托盘 online 判定/初始灰、Edge 默认否、去掉 9097 探测 |
| `Shell\CVProShell.exe` | 重编译 | 170,496 B；SHA-256 `DAD5ACC0B5C732AB2572BA11BFD9B2DD67BA683D1A347E6963819F6A1CCA4BB1` |
| `core\cvpro-core.exe`、`core\SOURCE.json`、`core\LICENSE.txt`、`core\BUILD.md` | 新增 | mihomo v1.19.35 源码自建，GPL-3.0 |
| `vendor\mihomo-1.19.35\` | 新增 | 上游源代码快照，供审计/复现 |
| `README.md` | 新增 | 当前安全模型、隔离启动、局限说明；旧规格书仍是历史文档 |
| `Shell\data\core\config.yaml`、`owner.json`、日志 | 运行生成 | 本地随机 secret/端口，属于运行数据，不进入源码发布包 |
| `Shell\data\state_JLFBAI_1f43f341.json` | 清理 | 已备份；去除 host 明文与 `hosts` 字段 |

完整新文件哈希见 `evidence\fixed-hashes.txt`。修改前原文件在备份目录可回滚。除项目内上述文件及 `Shell\data\core` 运行数据、`Shell\data` 计数外，未改注册表、系统服务、junction、Run 值、Desktop 快捷方式或原 Clash 数据。

新增影响：

- 用户双击启动器时，除原 CVProShell 外会多启动一个自建 `cvpro-core.exe`（本机端口随机，约 61 MB 可执行文件；只在显式启动/测试时运行）。这是与旧版“只有桥+壳”相比新增的运行时组件。
- `Shell\data\core\config.yaml` 含有该 core 的本地随机 secret（明文，位于项目数据目录）；不打印/不进报告，但任何可读该项目目录的同用户进程能读到，符合本机单用户模型。
- 旧的原 Clash 服务/自启保持不变；本项目不再依赖它们，但也没有帮你删除它们。
- 已停止的旧 CVPro 实例（09:02 留下的 PID 812/15340）由本次为部署修复版而终止；最后没有 CVPro 守护常驻，需要使用时请手动启动 `Start-CVPro.bat`。原 `clash_verge_service` 仍保持系统原状态。

---

## 6. 复验命令（可重复）

```powershell
# 1) 语法
# 在 pwsh 7 与 Windows PowerShell 5.1 用 Parser.ParseFile 对三个 PS1 均为 0 error；node --check 对 HTML 内联脚本 exit 0。
# 2) 安全探测（需先以 fixture 或正式方式启动补丁桥，指定其 BaseUrl）
& 'M:\AITools\DSHPortable\outputs\2026-12-26\cvpro-build-audit\scripts\security-probes.ps1' -BaseUrl 'http://127.0.0.1:18888'
# 3) 浏览器 CSP/XSS（fixture 走真实 bridge 响应，非直接 file://）
# 将 scripts\xss-browser-test.js 以同一 nonce 占位符注入 fixture HTML，然后 Chrome --headless=new --dump-dom --virtual-time-budget=6000。
# 结果 JSON 在 evidence\xss-browser-result.json（pass=true，12/12，xssFired=0）。
# 4) 自建 core
& powershell.exe -NoProfile -ExecutionPolicy Bypass -File 'M:\AITools\ClashVergePro\Start-CVProCore.ps1'
# 返回 0 表示新启动；10 表示已在运行。随后可用 config.yaml 的 controller 端口 + secret GET /version。
& powershell.exe -NoProfile -ExecutionPolicy Bypass -File 'M:\AITools\ClashVergePro\Start-CVProCore.ps1' -Stop
```

注意：fixture 的测试输出里不包含正式 `Shell\data\core\config.yaml` 的 secret；正式 core 在本轮验证后已停止，无 8788/51741/51742 残留。

---

## 7. 仍然没有解决/不能宣称完成的事

| 项 | 当前状态 | 建议 |
|---|---|---|
| `_meta` / `_ws` | 桥显式 501；前端不再伪装成功，但订阅/模板与实际日志/实时流量功能缺失 | 在自建 core/桥内按自有数据重做；日志可先改 SSE/轮询；不要把旧 9097 或未认证 WS 再接回来 |
| 订阅导入/节点配置 | 无：自建 core 只有 `MATCH,DIRECT` 最小 profile | 新建导入向导/配置 store（仅写 `Shell\data\core`），支持显式导入订阅、自动更新、凭据加密或至少明确本机存储风险 |
| TUN、系统代理、服务 | 没有：自建 core 是用户态 sidecar，不改系统代理 | 若需要接管流量，另做显式授权和服务/安装设计；不要悄悄复用旧 `clash_verge_service` |
| 完整 Clash Verge Rev GUI/服务 fork | 未做：只读对照 v2.6.0 源码；当前编译的是 mihomo core | 若要求客户端本体 fork，需准备 Rust 1.100.1+MSVC、Node/pnpm、Tauri 打包，独立 app id/数据目录/服务名后再编译验收 |
| 代码签名/完整性 | 未签名，Bypass 仍在；有 vendor/SOURCE/哈希记录 | 签 exe/PS1、生成发布 manifest、启动前哈希校验；之后去掉 Bypass |
| 中低风险旧项 | 动态端口握手竞态、`shortConnBytes` 统计口径、文档/版本漂移、日志轮转、真实鼠标/双屏/24h 稳定性等仍未处理 | 按前一报告 M/L 列表作为后续工程项，不要在新安全修复后宣称产品全部验收通过 |

**一句话**：两项严重浏览器面已修复并用真实 HTTP 与 Chrome 做了负向/正向回归；桥已从“借原 Clash Verge 配置 + 9097”改为“独立源码编译的 CVPRO core sidecar”；但自建 core 目前是最小隔离实现，完整订阅/流量接管、`_meta/_ws`、客户端本体 fork 与签名还须继续做，不能把今天的结果说成完整替代原客户端。

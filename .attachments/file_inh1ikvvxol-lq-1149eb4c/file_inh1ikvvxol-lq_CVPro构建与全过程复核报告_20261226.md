# Clash Verge Pro 构建、生成与全过程复核报告

| 项目 | 内容 |
|---|---|
| 日期 | 2026-12-26（Asia/Shanghai） |
| 复核对象 | `M:\AITools\ClashVergePro`（工作副本，未改运行源码） |
| 参考交接 | `outputs\2026-12-26\cvp-closeout-handoff\`（WorkBuddy，09:12） |
| 证据用语 | **实测**＝本次命令或影子构建直接得到；**静态**＝源码/文档可定位但未做攻击或运行复现；**未验**＝没有足够证据 |
| 结论口径 | 「构建动作是否启动程序」与「产品运行后是否自动启动」分开判断；「能运行」与「可称正式版」分开判断 |

## 0. 先说结论

1. **当前 `Shell\build.ps1` 本身是纯编译，不会启动网页版、CVProShell、桥、原 Clash Verge 或内核。** 我直接调用 csc 做了两次隔离的影子构建，均退出 0；构建前后 CVPro 生命周期相关进程没有新增，未打开浏览器。生成的两份 exe 只在本次审计的 `work\` 里，未覆盖正式目录。
2. **但「产品全链路绝不会自动打开浏览器」并不成立。** 手动直接运行 `启动控制台_Pro.ps1`（不带 `-NoBrowse`）会在启动桥后执行 `Start-Process $ListenUrl` 自动打开默认浏览器；由壳托管时壳会传 `-NoBrowse`，这条路径不自动开浏览器。WebView2 初始化失败时，壳会询问是否用 Edge 应用模式，且确认框默认按钮是「是」，用户直接回车就会启动外部 Edge。
3. **构建和项目代码都没有启动原 `clash-verge.exe` 或 `verge-mihomo.exe`。** 壳只启动 cmd/pwsh 桥；桥把流量请求转发给 9097，不负责启动内核。前端的「正在拉起 Clash Verge」是空头承诺：对应接口不存在，离线时只得到 503。**不过，HKCU Run 里原 Clash Verge 的登录自启仍存在**，这是现有系统设置，不由构建产生；下次登录 Windows 时它仍可能独立启动。如果要做到「连登录后也不启动原版」，需另行处理该 Run 值并留回滚，不能在报告里假装它已不存在。
4. **不能把当前工作副本认定为已完成的正式版。** 除交接单的 R-01～R-17 外，本次确认了两项更严重的安全问题（桥对全部来源放行 CORS，在未被浏览器本地网络策略拦截或用户授权本地访问时，外部网页可借桥读取/修改本机 mihomo；订阅/节点名可进入 innerHTML 的存储型 XSS 面），以及 `/api/_meta`、`/api/_ws` 两条前端依赖路由从未在桥中实现——「8 视图」中订阅、日志、实时流量至少有三块并没有按设计工作。R-01 的「透传到 mihomo 404」也要更正：**当前内核离线时先被桥的 300ms 预探拦下，实测返回 503 `{"error":"core offline"}`；内核在线时才会去请求不存在的 `/core/start`。**

**本次没有做的事**：没有改任何 CVPro 源码/配置/备份，没有停现有进程，没有重启 Explorer，没有动注册表、服务、junction、原 Clash Verge 或内核，没有发布新版本，也没有跑真实桌面交互测试。本报告是接手复核与整改依据，不是「正式版已发布」的证明。

---

## 1. 本次接手实际做了什么

1. 读取交接单、原始交接手册、桌宠/Mini 更新说明、v2.1 规格书以及当前源码。
2. 对关键文件做 SHA-256 复核：HTML `63B56C4C9A9DCB63…`、壳 exe `8F0BB8C94FCA20BF…`、`Shell.cs` `921D31301F68075F…`、桥 `2D786BAD288362AF…`、启动脚本 `60F2DD80703D113C…`，与交接单一致；三处主 ICO 仍同哈希 `F66ABEF660BBFA5F…`。完整值见 `evidence\hashes.txt`。
3. 检查构建、图标生成、桌宠生成、启动、owned/adopted、WebView2、桥路由和状态落盘代码。
4. 在 `work\shadow-a`、`work\shadow-b` 各做一次影子构建；只写本审计目录。没有运行 `build.ps1` 本体，因为当前 812 号 `CVProShell.exe` 正在运行，原脚本会直接覆盖被占用的正式 exe。
5. 对现网桥只做无状态探测：带伪造 Origin 的 GET/OPTIONS、GET 缺失路由、POST `_core/start`。没有调用 `_pro_switch`、配置写入、连接删除或 `_shutdown`。
6. 记录基线进程/端口/服务/Run 值、数据落盘概况，并保存证据。

基线（09:41 左右）：`CVProShell.exe` PID 812 创建于 09:02:31，桥 `pwsh.exe` PID 15340 创建于 09:02:37，`clash-verge-service.exe` PID 6088；8788 在听，7897/9097 无人监听；无 `clash-verge.exe`、`verge-mihomo.exe`。CVPro 进程和 8788 是**本次接手前**就已存在的现场，不是我的影子构建启动的。

---

## 2. 构建/生成链逐段拆解

### 2.1 当前并没有一条「一条命令生成全部产物」的构建链

| 产物 | 当前产生方式 | 实际行为与缺口 |
|---|---|---|
| `Shell\CVProShell.exe` | `Shell\build.ps1` 调 .NET Framework 4.x `csc.exe` | 只读 `Shell.cs`、manifest、ico、WebView2 DLL，直接 `/out:Shell\CVProShell.exe`；无 staging、无备份、无回滚、无测试、无清单。exe 正在运行时预期因文件锁失败（本次未故意复验锁冲突）。 |
| 图标/托盘 | `Shell\Resources\IconGenMaster.cs/.exe` 手工运行，再人工复制到 `Shell\` | 输入 `master_newcat_1024.png`；只写 `IconGenMaster.exe` 同目录的 `app_icon.ico`、`tray_*.ico`、`png\`；不会自动部署到 Shell 根、不会改 exe/HTML，也不会打开程序。无自动前后哈希核对。 |
| 桌宠素材 | `Shell\tools\build_pet_assets.py`（Python+Pillow+numpy，仅构建期） | 默认从 `Resources\pet_originals` 读，**原地覆盖** `assets\pet\pet_*.png`、`pet_manifest.json` 和 `shots\pet_assets_preview.png`；无 staging、无备份。无进程/网络调用，只有图像和文件写入。 |
| `Clash Verge Pro.html` | 在成品单文件上手工原地改（多份 `.bak_*` 就是证据） | 没有模板/源码到 HTML 的生成器，也没有 CSS/DOM/JS 分离源码；197 KB、3,506 行就是唯一源。不能靠构建脚本重建或自动验证。 |
| 桌宠更新 zip | 12-23 手工打包 | 只是部分文件更新包，不是完整发行包；见 M-10。 |
| 文档/规格 | 手工维护 | 版本和数值多处漂移；交接材料本身也仍有误判，见第 6 节。 |

### 2.2 影子构建结果（实测）

直接照 `build.ps1` 的参数把 `/out:` 改到审计工作目录，做两次独立编译：

| 项 | 结果 |
|---|---|
| 退出码 | 两次均 0 |
| 大小 | 两次均 170,496 B，与现役 exe 同大小 |
| SHA-256 | A：`4E932642C87514D1…`；B：`4239A6B1D85754CA…`；现役：`8F0BB8C94FCA20BF…` |
| 编译器警告 | 每次 7 条：1 条 CS0169（`_animStep` 未使用）、6 条 CS0649（MINMAXINFO 未赋值字段），见 `work\shadow-a\csc.log` |
| 可复现性 | **不是逐位可复现**：同一源码、参数、图标和依赖，两次产物哈希都不同，且都不同现役。不能宣称「干净目录重建后哈希一致」。 |
| 副作用 | 只有 `work\shadow-*\CVProShell.exe` 和 `csc.log`；没有运行生成的 exe。 |

语法层：两份 PS1 在 pwsh 7 与 Windows PowerShell 5.1 的 Parser 中均 0 个解析错误；HTML 只有 1 个内联 script 块、0 个外部 script src，`node --check` 退出 0。**这只证明语法可解析，不证明运行时行为、布局或功能正确。** 项目里没有自动化测试（按 `*test*/*spec*/*check*` 只命中两张检查截图）。

### 2.3 启动链的每个启动点

| 位置 | 实际启动对象 | 是否构建触发 | 是否原版 Clash |
|---|---|---|---|
| `Shell\build.ps1:22` | `csc.exe` 编译 | 是，仅构建工具 | 否 |
| `Start-CVPro.ps1:86` | 仅 `Shell\CVProShell.exe` | 否，是用户点启动器后的运行行为 | 否 |
| `Shell.cs:161-170` | `cmd.exe /s /c pwsh … 启动控制台_Pro.ps1 -NoBrowse` | 否，壳体运行行为 | 否，启动的是桥 |
| `Shell.cs:327-330` | `msedge.exe --app=… --user-data-dir=Shell\data\edge-profile` | 否，且只在 WebView2 失败并**用户点「是」**后 | 否，是外部浏览器，但属于自动打开网页版的例外路径 |
| `Shell.cs:1097-1099` | `taskkill /PID <记录的桥 PID> /F` | 否，仅 owned 桥退出兜底 | 否，只杀记录的桥 PID/时间戳 |
| `启动控制台_Pro.ps1:540-542` | `Start-Process $ListenUrl` | 否；无 `-NoBrowse` 的手工桥启动会走到 | 否，会开默认浏览器 |

项目代码中未找到任何 `clash-verge.exe`、`verge-mihomo.exe` 的启动调用；对这些名字的出现是配置路径、帮助文案或前端提示。原 Clash Verge 的启动来源是现有 Windows 登录自启和用户手动运行，不是 CVP 构建或 CVP 桥。

---

## 3. 「生成后不自动启动」判定表

| 场景 | 自动打开系统浏览器/网页版 | 自动启动原 Clash Verge | 判定 |
|---|---|---|---|
| 执行 `build.ps1`（若 exe 未被占用） | 否。脚本只有 csc，无 Start-Process/Process.Start/URL | 否 | **通过（构建范围）** |
| 本次影子构建 | 否；构建前后进程和 8788 状态一致，GUI 浏览器带 CVPro 工作目录参数的数量为 0 | 否 | **通过（实测）** |
| 运行图标/桌宠生成器 | 否；静态扫描只发现文件/图像写入 | 否 | 通过（但会原地覆盖素材，见 M-06） |
| 双击 `Start-CVPro.bat` | 通常不打开系统浏览器，而是自动启动壳并显示**内嵌 WebView2** 的 Full 界面；WebView2 失败时询问是否改用外部 Edge，**默认按钮为「是」** | 否 | 不属于构建；但「绝不打开网页窗口」表述不成立 |
| 直接运行 `CVProShell.exe` | 自动创建 WebView2 并导航到本地桥地址，见 `Shell.cs:1153-1158, 1392-1398, 593` | 否 | 产品自身运行行为，不是构建 |
| 独立运行 `启动控制台_Pro.ps1` 不带 `-NoBrowse` | **是**，桥绑定成功后 `Start-Process $ListenUrl` | 否 | **不满足「任何时候都不自动开」；需把浏览器打开改为显式 opt-in** |
| 内核离线时前端点重试/切站 | 不打开网页；只发 `POST /api/_core/start`，桥返回 503，没有启动任何进程 | 否；它本来想拉但没有实现 | 功能失败，但不是误启动 |
| 下次 Windows 登录 | 与本项目构建无关 | **可能**：HKCU Run `ClashVerge = "M:\AITools\ClashVerge\app\clash-verge.exe"` 仍在；服务 `clash_verge_service` 是自动启动且当前 Running | 不是构建产生；若要求「登录也不启动原版」需另行改 Run/服务策略 |

**结论措辞建议**：当前应说「构建过程不启动任何成品或原版程序；壳的启动路径不启动原版且默认不打开外部浏览器；但手工直接起桥默认会开浏览器，WebView2 失败回退的确认框默认也是打开 Edge。把这两处改成显式选择后才可宣称全链路不自动打开网页版。」

---

## 4. 生成产物和运行对现有环境的影响

### 4.1 已有环境耦合（不是本次构建产生，但必须算进「可移植/正式版」）

- **4 个目录 junction（此前迁移留下）**：
  - `%APPDATA%\io.github.clash-verge-rev.clash-verge-rev` → `M:\AITools\ClashVerge\data\roaming`
  - `%LOCALAPPDATA%\io.github.clash-verge-rev.clash-verge-rev` → `M:\AITools\ClashVerge\data\local`
  - `C:\Program Files\Clash Verge` → `M:\AITools\ClashVerge\app`
  - `C:\Users\Administrator\Doubao\chats` → `M:\AITools\DoubaoArchive\chats`
- 原 Clash Verge 服务仍是系统服务：`clash_verge_service`，自动启动、当前 Running，Path 指向 `C:\ProgramData\clash-verge-service\bin\clash-verge-service.exe`；该目录没有搬走。
- HKCU Run 仍有 `ClashVerge` 指向 `M:\AITools\ClashVerge\app\clash-verge.exe`；桌面另有旧「Clash Verge 控制台.lnk」指向旧的 I 盘脚本，不是当前 Pro 启动器（当前 Pro 快捷方式指向 `Start-CVPro.bat`）。这些是存量设置，本次未动。
- 因此「CVP 绿色便携」目前只在**本机、已装好 Clash Verge + 4 个 junction + 服务 + pwsh7 + WebView2 + .NET 4.8** 的条件下成立。把 `M:\AITools\ClashVergePro` 单独拷走不等于能跑；所谓绿色/跨机无安装尚无验证。桥会按 `%APPDATA%\…\clash-verge.yaml` 读 `external-controller` 和 `secret`，也依赖这些路径。

### 4.2 本次审计产物

只新增了 `M:\AITools\DSHPortable\outputs\2026-12-26\cvpro-build-audit\` 下的报告、证据、两份影子 exe 和编译日志。未写 `M:\AITools\ClashVergePro`，未改注册表、服务、自启、快捷方式、junction、CVPro 数据或原 Clash 数据；没有启动 CVProShell、桥、浏览器或 Clash。影子构建的磁盘占用只有几百 KB，不影响现有运行。

### 4.3 如果以后运行原 `build.ps1`

- 唯一写入目标是 `Shell\CVProShell.exe`（替换现役二进制；哈希/时间变、大小可能相同），不会改 HTML、桥、素材、data、注册表或服务，不会自动启动程序。
- 但它是**原地覆盖**：没有备份、没有失败回滚、没有先验证成功再切换；现役 exe 被壳占用时会失败。规范做法应改成 staging 编译 + 哈希/依赖/静态检查 → 原子替换或新版目录。
- 对 `IconGenMaster`/`build_pet_assets.py` 直接重跑，则会在源目录覆盖图标/素材/预览，可能改变运行效果；它们不自动启动进程，但不等于零影响。

### 4.4 运行后有形/无形影响

- **落盘**：`Shell\data\` 当前约 9.1 MB、193 个文件，主要是 WebView2 profile/cache（含 Crashpad、GPUCache、Dawn/Shader cache、浏览器指标文件）；`launcher.log` 约 28 KB（只追加、无轮转），`bridge_boot.log` 383 B，`state_JLFBAI_1f43f341.json` 38,231 B（12-19 的旧账本）。WebView2 使用显式 `userDataFolder` 是正确方向；本次未发现 `%LOCALAPPDATA%\CVPro` 已生成，但代码存在回退写它，见 H-05。
- **网络/权限**：桥只绑定 127.0.0.1:8788（本次实测；脚本本意 8788–8799），无需管理员；按配置向 127.0.0.1:9097 发请求并带本地 secret，不做代理规则改写。壳与桥是用户态 asInvoker（`app.manifest` 已核）。前端 `node` 无外部脚本/CDN；页面延迟探测会使用 gstatic `generate_204` 作为测延迟目标，经内核发出，不是构建联网。
- **隐私**：`state_*.json` 是明文，历史文件里实际有 160 个 host 条目和进程维度计数；代码还持续把 host、进程和流量写入该文件，未发现大小/TTL 上限或清除入口。这等于长期保存一份按进程组织的访问目的地清单，比「几个流量数字」敏感得多。见 H-04。
- **系统状态**：运行的桥不主动改系统代理、不启停服务、不写 Run；`Start-CVPro.ps1` 只在用户选择「是」后杀 `v2rayN/xray/v2ray` 进程并清除 `ProxyEnable/ProxyServer/ProxyOverride`，这是显式确认的高影响操作，且无恢复。CVP 壳本身启动后自动显示 Full、添加托盘图标并常驻，退出由用户触发。原 Clash 的 Run/服务仍是独立影响。

---

## 5. 具体问题、影响与建议（严重/高/中/低）

> 说明：`静态` 是读代码可确定、本次未做破坏性复现；`实测` 是直接测得。与 WorkBuddy 交接单编号的对应关系写在行内，新增项不强行套 R 号。

### 5.1 严重——在发布/让任何订阅进入此程序前必须先修

| ID | 问题 | 证据与影响 | 建议调整 |
|---|---|---|---|
| **C-01** | **桥对所有网站开放 CORS，并把任意 `/api/*` 透传为带 secret 的 mihomo 控制请求** | `启动控制台_Pro.ps1:572-574,576-579` 返回 `Access-Control-Allow-Origin:*` 及全方法/常用头；`:658-670` 不区分路由/方法/来源，读取入站体并注入 `Authorization: Bearer …`。实测带 `Origin: https://example.invalid` 的 GET 仍回 `ACAO:*`，OPTIONS 回 `ACAO:*` + `GET,POST,PUT,PATCH,DELETE` + `Content-Type,Authorization`。影响：在没有被浏览器的私有/本地网络访问策略拦截、或用户对该站点授权本地访问的浏览器中，任意网页的可执行请求即可读取本机 mihomo 的配置/代理/连接，亦可改配置、切节点、删连接、重启内核等；只有 `/api/_shutdown` 有 token，其余都在 CORS 放行范围内。浏览器未来收紧 localhost 访问策略可降低可达性，但服务器的通配放行本身仍是严重缺陷，不能依赖客户端缓解。 | 删除通配 CORS；只允许 `http://127.0.0.1:<实际端口>` 自身来源。对所有 `/api/*` 校验 `Origin`/`Sec-Fetch-Site`（拒绝跨站与 `null`）；写操作另加每会话随机 CSRF 头或带外 token，并禁止 GET 有副作用。改成**白名单路由+方法**，默认不向 mihomo 透传配置修改/内核控制类端点；如保留只读代理，只放行明确只读方法。不要把 `Authorization` 放入 `Access-Control-Allow-Headers`。 |
| **C-02** | **多个 `innerHTML` 拼接来自订阅/内核的字符串，存在存储型 XSS 面** | 静态：`Clash Verge Pro.html:2624` 节点名直接进 `innerHTML`；`:2587-2590` 组名、`:1608`/`:1611` 地区下拉、`:2001-2003`、`:2018`、`:2548-2565` 订阅/模板字段、`:2777-2784` 连接 chains/host、`:3381-3385`（该处用了 esc，是正面例子）；`esc()` 定义在 `:2363` 却未处处使用。节点/组/订阅名可由订阅提供者控制，能含 HTML/引号；脚本在 WebView2 页面同源执行。WebView 仅关 DevTools/右键菜单（`Shell.cs:1154-1157` 等）不能阻止注入脚本；再叠加 C-01，可从远程内容走到本机控制面。 | 统一输出编码：不可信字段一律 `esc`，属性还要转义单引号；先 `textContent`/DOM API 构造节点，少用 `innerHTML`；对所有代理/规则/订阅数据在进入视图前做白名单化/长度限制。加严格 CSP（至少 `default-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'`，逐步去 unsafe-inline）和 `X-Content-Type-Options: nosniff`。在 WebView2 `NavigationStarting` 禁止离开本地同源。 |
| **C-03** | **前端承诺的自动拉起内核不存在，R-01 现场比交接描述更严重** | 前端 `:1675-1698` 发 `POST /api/_core/start` 并显示「正在拉起 Clash Verge…」；桥只处理 `/`、`/_pro_snapshot`、`/_health`、`/_pro_switch`、`/_shutdown`，其余进通用转发。离线时 `Invoke-MihomoApi` 在 `Test-CorePort` 就返回 503（实测 POST = 503 `core offline`），在线时 mihomo 也没有 `/core/start`（会 404）。所以「失败后自动恢复并重试」分支永远走不通，且把一个会与「绝不自动启动原版」冲突的意图写进了 UI。 | 优先选**显式用户操作**：离线时只显示「内核离线，请手动打开 Clash Verge」，删除 `ensureCore` 自动调用。若产品真要代启，需另行设计独立受控方案（服务 API/白名单启动器）并明确它是否允许启动原客户端，不可继续留假路由。桥对 `_core/*` 明确返回可判定 JSON（如 501/409），别透传。 |
| **H-01** | **浏览器/Edge 自动打开的条件仍存在，且手工桥默认就触发** | 桥 `:540-542` 在无 `-NoBrowse` 时 `Start-Process $ListenUrl`。壳 `Shell.cs:157-158` 已传 `-NoBrowse`，所以壳路径无系统浏览器；但直接按文档/排障手动起桥就会开默认浏览器。WebView2 失败路径 `Shell.cs:308-315` 是 Yes/No、默认 `Button1`=Yes，`:327-330` 启动写死 x86 的 `msedge.exe --app`。 | 把安全默认反过来：增加显式 `-Browse`（默认不打开）或默认 `NoBrowse=true`；只在用户主动点「在浏览器打开」时启动。Edge 回退对话框默认按钮改「否」，明确写「不会启动 Clash Verge」，并通过 App Paths/注册表查 Edge 路径，不要写死 `C:\Program Files (x86)`。若目标真的是「任何情况下不出现网页版」，则连 Edge 回退也应删除，只保留 WebView2/提示安装依赖。 |

### 5.2 高——功能、隐私或交付可信度问题（发布前应修或明确降级）

| ID | 问题 | 证据与影响 | 建议调整 |
|---|---|---|---|
| **H-02** | **`/api/_meta` 未实现，订阅/模板页没有数据源** | HTML `:1768-1772` 的 `loadMeta` 在初始化 `:3435` 调用 `/_meta`；全项目脚本搜索不到该路由，桥只有上述内置路由后通用转发；实测离线 503；内核在线时会请求 mihomo `/_meta` 而 404。`state.meta` 一直为空，`paintSub/paintTemplates` 不渲染真实数据。交接单「8 视图」不准确。 | 在桥实现 `/_meta`（推荐直接读取 `%APPDATA%` 下 profiles/verge 配置并返回明确 schema），或把 Profiles 页降级为「未实现」并去掉无效调用。补接口契约测试：每个前端 `api()` 路径都须有成功/失败定义。 |
| **H-03** | **`/api/_ws` 未实现，日志与实时流量 WebSocket 成为死路** | HTML `:2796-2818` 先 `api('/_ws')` 取 `w.logs/w.traffic` 再 `new WebSocket(...)`，初始化 `:3439` 调用；桥没有 `_ws` 处理，HttpListener 通用转发也不支持 WebSocket Upgrade。实测离线 503；在线也只可能 404。日志页、实时流量不会按设计滚动，且 `onclose` 若 online 还会每 4s 重连，产生无意义请求。 | PowerShell HttpListener 做双向 WS 代理成本高，建议改为 `GET /api/_ws-ticket` 返回一次性短期 URL/token 并直连同源 WS，或改用 SSE/轮询替代，再删掉旧文案 `ws://127.0.0.1:9097`（当前也不是真实 URL）。在 UI 不可用时明确显示「实时流不可用」，不要静默空白。 |
| **H-04** | **明文持久化进程→主机访问账本，无上限/保留期/清除入口** | 桥 `:399-409` 把每个进程的 d/u/proxy 和 host→bytes 写入 `State.processMap`；`:462-465` 才截 TOP 40，原始字典不截；`:280-297,445-448` 每 10s 序列化全量到 `Shell\data\state_*.json`。现存旧账本 38 KB，含 160 个 host 条目；本次实测 `state` 为 UTF-8 BOM 明文。影响：泄露用户访问过哪些主机、哪些进程用了代理，且长期运行会无限膨胀。 | 明确产品隐私边界并写入 README；持久化只留必要聚合，host 明细默认不落盘或加密，加容量/TTL 上限（如最多 N 条、7 天）、退出/崩溃安全截断，提供「清空账本」和「不保存历史」开关。敏感字段（processPath、host、destinationIP）脱敏或哈希可选。 |
| **H-05** | **只读盘时把账本回落到 `%LOCALAPPDATA%\CVPro`，与「绝不写 C 盘/用户目录」红线直接矛盾** | `启动控制台_Pro.ps1:40-57,284-294` 显式在 Shell\data 不可写时切到 `$env:LOCALAPPDATA\CVPro`。目前未发现该目录（本次未触发），但逻辑一旦触发就产生影子账本；下次盘恢复后两处状态可能不一致，配额/冷却可被绕过或丢。 | 删除该回退；不可写就只保留内存、写诊断日志并提示便携盘只读，不要偷偷换盘。若需可选回退，必须由显式参数/用户同意并显示位置，默认关闭。 |
| **H-06** | **托盘离线仍显示 GREEN(ok)，并掩盖核心未运行** | `Shell.cs:898-930` 只看 `snap!=null` 和 `allRedAlert`，没有读 `online`；托盘起始还先 `MakeTrayIcon(green)` `:583`。交接单实测今日 `_health ok:false`、mihomo 不在时日志 `tray status -> GREEN(ok)`；交接单 R-17 仍成立。 | `code = snap==null ? 0 : (!Boolean(snap["online"]) ? 0 : allRed ? 2 : 1)`；tooltip 分「桥离线 / 内核离线 / 全红 / 正常」，起始先灰色，首次轮询成功前不宣称正常。 |
| **H-07** | **所有运行脚本从可写目录经 `-ExecutionPolicy Bypass` 执行，无签名/完整性校验** | 壳 `Shell.cs:157-158` 明传 `Bypass` 启动 PowerShell 桥；`Start-CVPro.bat:11` 同样 Bypass。exe 无版本资源（FileVersion/ProductVersion 0.0.0.0），无签名者；脚本/HTML/素材均可被任意解包替换，构建也不发布哈希清单。影响：供应链/更新被替换后以用户身份执行任意代码，且无版本可审计。 | 正式版至少：发布 manifest（逐文件 SHA-256 + 版本）、启动前校验关键脚本哈希、签名 exe 和 PS1；部署时用 ACL 限制可写；升级走签名包。`Bypass` 最好改为签名后可 `RemoteSigned`，若保留需在 README 明确为临时方案。 |

### 5.3 中——正确性、运维与体验，正式发布前排期

| ID | 问题 | 证据与影响 | 建议调整 |
|---|---|---|---|
| **M-01** | **动态端口的「壳下发→桥绑定」缺回路，存在竞态** | 壳 `ProbeBridgePort` 先探测空端口，再把该端口放 env；桥 `:74-79,508-528` 若首选被抢可绑到后面的端口。壳仍用旧 `BridgePort` 做 `WaitHealth`/WebView/退出，不知道桥实际绑了别端口；若 8788 被外来占用且扫描期间再被抢，甚至可能一直不对。`IdentityOk` 只 `Contains("pro-1.0")`（`:274-286`），外来进程伪造 body 可被误认。属于交接单 A5 的动态端口设计落地的缺口，不是动态端口思路本身错。 | 明确握手：桥把实际端口+随机 nonce 写入受限状态/管道或 stdout 协议，壳读实际值并校验 nonce；或先成功绑定再交接 socket（复杂）。端口耗尽是明确失败而不是继续猜测。身份校验用 nonce/HMAC，不用裸字符串。 |
| **M-02** | **账本/统计的语义与边界情况未收口** | `:332-343` 用 tick/累计量差分，内核重启后累计量变小只跳过这一周期并在 `:341-343` 重置基线（不会长期错位），但会丢上一段尾部未采样字节并把差值落到 `shortConnBytes=totalSession-capturedBytes`；`:455` 命名成「短连接」会把采样间隔、重启丢量、首见连接未计部分都混在一起。`:300-314` 跨日清空路由/进程/总吞吐，而文档多处称「累计/日账本」混用；`:468-469` `coolRemain` 只取「节点选择」组，服务端却按任意 group 记录冷却。跨日/回拨/核心重启均无自动化测试；10s 节流+只在成功切站/优雅退出时存盘，崩溃会丢最近配额计数。 | 统一术语：把 `shortConnBytes` 改名「未归属/采样残差」并在 UI 说明；给数据加日期+核心会话 generation，核心重启时新建一组基线；明确「日」与「本次壳会话」。`coolRemain` 返回每个组的剩余或所有组的最小值；服务端响应自带 `retryAfterMs`。增加 Unit 测试：跨日、时钟回拨、核心重启、连续首次连接、写盘失败。 |
| **M-03** | **配置解析/目标地址校验过于依赖路径和正则** | `Get-MihomoConfig` `:82-111` 从固定 3 个 APPDATA 路径按顺序找第一个 YAML，用逐行正则取 `external-controller`/`secret`，不处理 YAML 转义/内联注释/多文档/实际进程配置路径；可能在多安装/自定义数据目录时读错 secret 或端口。若配置的 controller host 是公网/局域网地址，`MihomoBase` 会被拼成该地址并把 Bearer secret 发过去（没有 `host` 必须回环的断言）。 | 只允许回环地址（127.0.0.1/localhost/::1）；用正式 YAML 解析器（或直接调用 Clash Verge 的配置 API），校验当前运行内核的 pid/端口后加载；读源可增加显式 `-ConfigPath` 便于多机/排障。不要默认发送 secret 到非回环。 |
| **M-04** | **日志、账本、浏览器 profile 无上限清理，持久影响会随使用增长** | `Shell.cs:131` 每行 AppendAllText 到 `launcher.log`；桥 stdout 追加到 `bridge_boot.log`（cmd 重定向，进程启动时截断/追加行为取决于重定向 `>`，当前每日启动会覆盖 boot log；launcher 始终追加）；WebView2 `EBWebView` 下有缓存/指标/Crashpad；当前数据 9.1 MB。交接 R-10 的 24h 压测未做。 | 日志按大小轮转（如 1–5 MB×N）或退出时裁剪；提供环境/数据清理命令；启动时清理超过 N 天的 WebView2 临时缓存（不要删用户设置）；在 README 列明 profile 可删/不可删；加长时间挂机与资源监控。 |
| **M-05** | **构建工程化不足：原地写、无 staging/清单/版本号/测试，不可复现** | 见第 2.2 节与 `Shell\build.ps1:10-22`：直接覆盖正式 exe，不备份不校验；两次影子哈希不同；无 `/deterministic`、无 AssemblyVersion/FileVersion（exe 显示 0.0.0.0，manifest 的 assemblyIdentity 2.1.0.0 不等于 exe 版本）；编译用 `CVProShell.ico`，运行时 `AppIcon()` 首选 `app_icon.ico`，两者现在同哈希但来源不唯一；有 7 条警告仍 0 失败。项目无任何自动化测试/CI/哈希清单。 | 建 `build/`：只读源 → 临时 staging → 编译（加版本属性/警告不放过）→ 校验清单/图标哈希/禁用词（如无自动启动调用）→ 生成 manifest → 原子发布到 versioned dir/zip。把图标唯一母版与部署链写成脚本；用可复现构建参数（探测 `csc /deterministic` 或记录不可复现原因并固定构建容器/工具链）；把本次影子审计的静态检查纳入 CI。 |
| **M-06** | **`Start-CVPro.ps1` 的冲突清理范围过宽且不可恢复** | `:29-38` 按进程名整体找 `v2rayN`、`xray`、`v2ray`；选「是」后 `:70-80` 对它们全部 `Stop-Process -Force` 并删除 `ProxyEnable/ProxyServer/ProxyOverride`，没有记录旧值/恢复、没有确认 Clash 核心已可用来避免清完代理断网。只检查 3 个名字和 HKCU 代理，不够全面。虽然确实要用户点 Yes，且不自动发生，但对现有环境的损害可能是永久配置丢失。 | 弹窗前保存注册表旧值到 `Shell\data\` 并可一键恢复；只终止明确属于冲突套件的已确认 PID/路径，或让用户选对象；先验证 mihomo 9097 在线再清系统代理；加 `-DryRun`/`-RestoreProxy`/静默受控参数。 |
| **M-07** | **启动行为固定显示 Full，不记住用户上次锚点** | `TrayContext` 构造函数 `:593` 无条件 `ShowFull()` 并 Activate；`_anchor` 仅内存默认 Pet（`:541`），重启后丢失 Mini/Pet/EdgeDock 偏好，也不会从托盘静默启动。对「桌面伴侣」常驻定位不友好；`Full` 还每次抢焦点。 | 非缺陷而是产品取舍：若用户预期常驻桌宠，增加「上次状态/最小化到托盘/总是 Full」设置并持久化；首次启动也要可选。此项需用户定，不建议代理擅自改。 |
| **M-08** | **回退 Edge 的路径写死且默认打开** | `Shell.cs:327` 固定 `C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe`；32 位/其他安装位置/已迁移环境可能不存在。`OpenEdgeApp` 用 `UseShellExecute=true`，参数里的 user-data-dir 在 `data` 下是好的，但进程路径查找脆弱。 | 查询 `HKLM/HKCU\Software\Microsoft\Windows\CurrentVersion\App Paths\msedge.exe` 或直接 `Start-Process msedge.exe` 并由 OS 解析；无 Edge 给中文诊断。与 H-01 一起把回退改为 opt-in。 |
| **M-09** | **文档、注释、UI、版本四套口径漂移，直接误导复刻** | 例：v2.1 规格书 `:43,56,75` 仍写 `-ShutdownTokenCli`、8788 固定、Mini 380×540、Dock 8×180；代码 v2.3 端口 8788–8799、Mini 320×520 可调、Dock 10×180。v2.1 `§6.1` 还写「Pro 桥无 ensureCore」，HTML `:1682` 明明在调。HTML 头注释 `:1504-1506` 写 8787，`proSwitch` 异常 `:3223` 把动态端口写死成「8788 中枢」，`paintRuntime` `:2889` 让人「运行 启动控制台.ps1」而非 Pro；Shell.cs 头注释 v2.1、日志 `=== start v2.2 ===` `:97`、注释 v2.3/v2.4、manifest 2.1.0.0、exe FileVersion 0.0.0.0。 | 建一份**唯一事实源**（代码常量/`manifest.json` + 自动生成规格/README），旧 v2.0/v2.1/同步清单标「历史，已过期」；代码注释/异常文案同 PR 改；设版本语义：app SemVer、协议 `pro-1.0`、素材/图标版本分开。正式版前必须有 README（安装前提、数据/隐私、端口/回退、已知未实现）。 |
| **M-10** | **现有 `CVPro_Pet_Update_20261222.zip` 是部分更新包，不是可独立分发的正式包，且包含不该进发布物的东西** | 实测 zip 5,708,518 B：只含 html、Shell.cs、exe、三张 pet 图+manifest、originals 三张 1 MB 原图、shots 预览、build.ps1、更新说明。不含根桥/启动脚本、DLL、manifest/config、主 ico；且含 shots、原始素材、构建脚本。产物无机器可读 manifest/全文件哈希。文档 §5 却说它可以换机更新，依赖旧目录已有其他文件。`CVProShell.exe` 由 zip 中 Shell.cs 重建结果又与 zip exe 哈希不保证一致。 | 发布两种明确包：① 完整可运行发行包（白名单运行件+许可/说明+manifest+哈希+版本）；② 增量更新包（只变更运行件，需声明源版本/目标版本和前置哈希）。排除 `.bak_*`、`shots`、原图、构建源码、`data`、日志、私钥/secret；另给源码包。按 M-05 流水线产出并校验解压/升级/回滚。 |

### 5.4 低——可排后，但不要忘记

| ID | 问题 | 影响/建议 |
|---|---|---|
| **L-01** | **单线程同步 `HttpListener` 容易被慢请求拖住** | 桥 `:551-691` 在一个循环中轮询 150ms，随后同步处理一个请求；`/delay` 最长 6.5s、常规 2.5s。单用户下可用，但延迟测试/内核慢会拖住健康、快照和退出；无请求限流。建议正式版用异步/编译服务或至少把耗时的 delay 测试隔离为队列，并设超时；取消长轮询。 |
| **L-02** | **主题/首屏默认不一致** | HTML `<html data-theme="light">`（交接指 L2），但 `init()` `:3411` 无 `cv.style` 时强制 `applyTheme('gemini')`；用户首次打开是 Gemini 而文档/名「落语版」可能预期白蓝；有闪一帧风险（未目视）。建议定默认（用户拍板），统一服务端初始属性、JS 回落和文档；`luyu`/`light` 双键收敛。 |
| **L-03** | **界面/日志细节不准确** | 冷启动 `_tray.Icon=green` 一秒后才会被轮询纠正（与 H-06 同修）；`IsWin11` 用 OS build>=22000、`ForegroundFullscreen` 真实全屏未测（交接 R-04）；WebView 禁止菜单/DevTools 但未禁导航/脚本对话框。和正式版检查表一并补自动/人工验收。 |
| **L-04** | **生成器/备份不留审计链** | `.bak_*` 很多是手工命名，没有时间戳清单/恢复验证；`IconGenMaster` 直接在 Resources 里原地生成、再人工复制；失败或并行运行会与旧文件混。建议版本化 `assets/brand/<rev>/`、生成后写 sha256、原子替换，旧件进归档而非与新件混在同一目录。 |

---

## 6. 从头回顾：哪些做法合理、哪些地方开始走偏

### 12-15～12-16：从稳定版复制 UI、另起 Pro 桥/壳

- **合理**：物理隔离 feature2，不让实验改动稳定版；复用已验证 CSS/DOM 减少重画；用系统自带 .NET Framework/WinForms/WebView2、asInvoker、只绑回环，避免引入 Electron 等大依赖。这些让它在项目前一周快速成型。
- **开始积累的问题**：桥选择 PowerShell 脚本 + 通用透传是快的路径，但安全边界从一开始就只考虑「关桥 token」，没把浏览器跨站请求当威胁；未实现 `_meta`/`_ws`/`_core` 却保留前端调用；「骨架冻结」使前端旧接口和新桥的契约未逐条验收。从此「代码在位」被当成「功能可用」。
- **评价**：原型阶段可接受，不应直接以「8 视图完成」交产品。

### 12-17～12-18：端口回退、owned/adopted、按机器账本、离线快失败

- **合理**：owned 退出只关自己的桥、adopted 不乱杀别人的桥；token 不拼在命令行而走环境（降低进程列表泄露）；离线用 TCP 300ms 预探避免单线程被 SYN_SENT 堵死；账本按机器隔离避免双机互相覆盖；这些是真实踩坑后的有效修正。
- **问题**：动态端口只实现「选」和「绑」，没做「实际绑定→返回壳」的握手（M-01）；身份校验只搜子串；「按机隔离」的数据本身无保留期且含大量 host（H-04）；代码又加入 `%LOCALAPPDATA%` 回退，从红线退让成「失败时偷偷写用户目录」（H-05）；CORS 通配在此时仍是默认，没人把它列进风险。

### 12-19：蓝猫图标收口、主题标签修复、搬到 M 盘、建桌面入口

- **合理**：母版→多尺寸 ICO→exe/窗口/托盘/网页统一品牌，确实解决了视觉不一致；文件迁移后做哈希核对、保留备份、快捷方式指新版，流程有证据意识。
- **不合适/高代价**：为「绿色」用 4 个系统级 junction 把 `Program Files`、AppData、旧聊天目录硬连到 M，系统更新/服务/重装都可能打破；`ProgramData` 服务目录最终搬不动只能留 C；桌面快捷方式在便携目录外，本机专属且无法随盘复制。这不是零影响便携，已对原 Clash 安装布局做了实质改造；以后应正大光明称「本机迁移版 + 安装前提」，而不是「绿色无依赖」。
- **未收口**：任务栏图标缓存未确认刷新，托盘目视未做；大量备份和旧生成器混在运行目录。

### 12-19 晚：C/D 盘清理与迁移

- **影响**：旧 `C:\Users\Administrator\Doubao\chats` 变 junction；`Program Files\Clash Verge` 和两个 AppData 目录变 junction；`C:\ProgramData\clash-verge-service` 服务目录保留。前者是历史记录目录，后三者是原 Clash 程序的安装/数据路径。对现有环境的影响远比一个独立小工具大：原 Clash 的路径、服务 owner/普通目录约束成了 CVP 的隐式前提。
- **评价**：若用户接受本机整理，这可以是一种方案；但必须写进 README/SOP/升级回滚，不能把「复制整个文件夹就走」当事实；更不能让构建或更新去重复修改这些系统位置。

### 12-22～12-23：三态 PNG 桌宠、缩 50%、Mini 圆角/投影/拖拽记忆

- **合理**：使用透明分层窗口+命中蒙版、预烘焙帧降低 CPU；DWM 原生圆角/投影比假 Region/PNG 阴影更接近系统；尺寸持久化在 Shell\data；素材/对齐参数有 manifest，可重建；更新说明诚实写了「真鼠标手势未验、用程序化渲染代替」，这一点值得保留。
- **问题**：验证仍主要靠程序化窗口 API/渲染缓冲，用户实际 hover/click/拖边/双屏/全屏抑制未做，不应把「程序化通过」升级为「体验全部验收」；素材生成器原地覆盖（M-06/L-04）；Mini 文档和代码数值漂移、旧版说明还在误导（M-09）；半成品更新 zip 命名为更新包易被误当完整产品（M-10）。

### 12-26 至今：收口材料→本次接手

- **交接做对的事**：WorkBuddy 没有把现状美化成正式版，正确列出 L3 未开始、内核离线、托盘绿、真交互未验、发布工程缺失、文档漂移等；实测指纹齐全；这为本次复核提供了基础。
- **交接的遗漏/误判**：
  1. 说「8 视图已落地/全红哨兵」却未验证 `_meta`、`_ws` 的桥实现，也未将 Profiles/日志/实时流量列 P0/P1。
  2. R-01 写成「透传到 mihomo 404」，未区分当前离线先在桥层 503；更严重的是未发现这一调用与「不启动原版」目标冲突。
  3. R-06 只把安全写成「回环、单机单用户」并认为读接口无鉴权可接受，漏了**回环 + CORS `*` = 任意网站可调用**这一浏览器威胁模型；漏掉 innerHTML/XSS 面。
  4. 红线条目 B2 要求核实 `%LOCALAPPDATA%`，但没有发现桥脚本 `:40-57,284-294` 明确把 CVPro 回退写进去了；因此「写路径全在 Shell\data」不能照抄。
  5. R-04 用程序化证据覆盖不了真实交互；R-05 任务栏目视仍悬而未决。交接将其列为未验是对的，下一步不应继续用新截图/代码评论充当「已验收」。
- **本次接手纠正的结论**：不是「已有个人作品只差发布」，而是「原型功能有一些关键路径尚未工作，且存在必须先修的安全边界」。构建链本身没有自动启动成品是少数可以明确打勾的部分。

### 哪些是有价值、应保留的设计

1. `.NET 4.8 + WinForms + WebView2 + PowerShell 7` 的零安装运行时组合，对这台已装环境启动成本低，exe 170 KB；不应为了「正式」重写成 Electron。
2. 壳/桥/内核分离、owned/adopted、token 不进命令行、退出只强杀记录的 PID+启动时间、离线快速失败、WebView2 explicit profile dir、asInvoker、回环绑定、原子写状态、首次见连接只立基线等都是有价值的工程决策；修的是边界实现，不是全盘推翻。
3. 母版驱动的图标/品牌、素材 manifest 与对齐说明、保留备份、证据标签、诚实列未验项，都应继续；但要让过程可重复（脚本+哈希+版本化）而不是依赖手工记忆。

---

## 7. 建议的整改顺序（每次只做可回滚的小步）

### 第一批：立刻（在把订阅/节点数据带入前、在发给任何其他人前）

1. **C-01**：关闭通配 CORS，所有 `/api/*` 做同源+CSRF，删掉配置/内核写透传的默认开放。
2. **C-02**：统一 HTML 转义/DOM 文本节点，加 CSP 与 WebView 导航限制。
3. **H-01**：桥默认不打开浏览器；Edge 回退默认「否」并保留为显式选择。
4. **C-03/H-02/H-03**：对三条缺失路由作产品决策：要么实现并写契约测试，要么删除/明确禁用并改 UI，不能保留假「正在拉起/实时/订阅」。
5. **H-05/H-06**：删 `%LOCALAPPDATA%` 回退；托盘离线改灰/说明；H-04 先把 host 明细移出持久化并加保留上限。

### 第二批：发布工程（叫正式版之前）

6. **M-05/M-10**：不覆盖运行中 exe；staging 构建→版本信息/图标单源→静态与接口测试→manifest→原子发布；生成完整包+增量包；包内排除 data/log/shots/备份/旧生成器。
7. **H-07**：签名/哈希校验/发布来源说明；加入依赖自检（pwsh7、WebView2、.NET、服务、9097、secret 缺失的中文指引）。
8. **M-01/M-02/M-03**：实际端口握手、nonce 身份、状态/时钟/内核重启/配置解析测试；把单线程桥压测结果写清或用更合适实现。
9. **M-06/M-09**：启动器清理前备份可恢复、缩小范围；文档收敛到单一事实源，旧文档标历史。

### 第三批：体验与长期

10. **M-04/M-07/M-08/L-01/L-02/L-03/L-04**：日志轮转/清理、启动偏好、Edge 路径、异步或限流、默认主题决策、完整真鼠标六项与 24h 验证、备份版本化。

### 需要用户拍板的事项（不要由代理默认）

- **产品形态**：只给自己本机用，还是要给别人装？前者可继续接受 4 junction/系统服务前提；后者必须做安装/依赖检测/卸载/升级。
- **「绝不启动原版」的范围**：只指构建期间与 CVP 自身不调用，还是也包括下次登录时关闭原 Clash Verge 的 HKCU Run/服务自启？（后者是系统环境改动，应单独备份和确认。）
- **内核离线时的体验**：是否允许用户在 UI 点一次「打开 Clash Verge」再手动启动？若允许，这是用户动作不是自动启动；若不允许，只能提示用户自行去启动。
- **默认启动状态/主题**：Full 还是 Pet/Mini；Gemini 还是落语白蓝。
- **账本隐私**：是否必须保存 host/进程明细、保留多久、是否允许清除。
- **服务目录例外**：接受留 `C:\ProgramData\clash-verge-service` 并写进部署前提，还是改回随原 Clash 安装。

---

## 8. 验收与证据文件

- `evidence\hashes.txt`：当前运行件 SHA-256/大小/时间，三处 ICO 一致。
- `evidence\baseline.json`：接手时进程、8788、服务、HKCU Run。
- `evidence\shadow-build.txt`：两次影子编译结果、哈希差异、警告数。
- `evidence\live-probes.txt`：现网 CORS 头与缺失路由的真实响应。
- `evidence\syntax-check.txt`：PS5.1/pwsh7 解析、HTML JS 语法检查。
- `work\shadow-a\`、`work\shadow-b\`：影子 exe 与 csc 日志（仅审计工作产物，不是发行包）。
- `work\inline-1.js`：从 HTML 抽出供 `node --check` 的内联脚本副本，不是源码分发件。

**本次验证覆盖**：当前哈希与资产一致性、源码/启动链静态核对、两次无启动影子构建、PS/JS 语法、现网只读 CORS/缺失路由探测。

**本次未验证/不能据此宣称**：真实鼠标桌宠手势、Mini 拖边与 DWM、双屏、全屏抑制、托盘三态目视、任务栏图标是否刷新、内核在线时的 8 页/写接口/WS、24h 稳定/内存/日志上限、另一台机部署、非中文/非 125% DPI、Win10 回退、恶意订阅攻击的实际复现。后续修复每个 P0 都要有对应回归证据；没有证据就仍列未验。

---

**一句话**：构建脚本这一公里是干净的（只编译、不启动），但 CVP 离「可交付的 Pro 正式版」还有安全、缺失功能、数据边界和发布工程四道门槛；交接单的 17 条风险只是下限，不是完整验收清单。

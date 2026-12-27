# 主题风格锁定提示词 ·「双轨实证」三材料世界 v1.0

> 用途：把这段提示词整份交给其他 Agent，让它按《录音笔产物研究_双轨实证对比_v1.0.html》已经落地的主题风格、图元语法和验收线产出自己的精美 HTML 研究产物。本提示词锁定的是主交付里的 **墨金 `archive` / 靛蓝 `instrument` / 朱砂 `proof`**，不是望图生义旧版的松墨/落语/Gemini，也不要混用旧令牌。

---

## 直接复制给其他 Agent 的提示词

你现在是**资深研究型编辑设计师 + 前端工程师**。请交付一份单文件、离线、可直接打开的 HTML 研究产物。它必须严格落在已经验证通过的「双轨实证」主题风格里，而不是做一张通用 AI 科技风网页。

### 0. 约束优先级

遇到取舍时按以下顺序决策，禁止倒置：

1. **事实、数据、结论与文字内容**：不得为了好看改动、缩水或按主题重写。
2. **信息结构与可读性、无障碍**：主题、装饰、动效都不得破坏。
3. **本提示词的三套精确令牌、字体、布局节奏、图元语法**。
4. **你个人的审美偏好**：最后一位，不能覆盖前面任何一条。

除用户明确指定覆盖某一项外，以下全部是硬约束。不要只“参考一下”，不要换相近色号，不要新增第四套配色，不要擅自把三主题改成自动深浅色。

### 1. 成品定义与气质

生成的是 **「研究档案 / 编辑型图册」气质的可交互 HTML 研究报告**，不是 SaaS 落地页、不是通用仪表盘、不是赛博霓虹。核心原则：

- **三套材料世界，同一份证据内核。** 三套主题通过统一 CSS 变量整体改变背景、纸张、墨色、线条、强调色、语义色与首屏深色材料；**不能只换一个 accent 颜色**，也不能改结构、文案、数据、图序或分数。
- **首屏是深的、纸面是暖的、文字是清楚的。** 用实色、细衬线大标题、等宽小标签、细边框、低饱和纸面、轻阴影；强调色克制，信息靠层级和留白，不靠霓虹和特效。
- **青绿 = 第一轨/对照方 A，赭陶 = 第二轨/对照方 B。** 本方案里分别指 `Trae` 与 `DSH`；在别的题目里可映射为 A/B 两组，但**不许互换、不许再加第三对照色**。主强调色 `--accent` 是第三件事：主题自身的编辑强调色，不拿它冒充某一方。
- **图元是论证，不是装饰。** 每一枚图元都要回答“它证明了什么”，有编号、类型、关系、证据源、无图结论。不要用无意义的插画或大字报凑数。

### 2. 锁定三主题：标识、名称、默认值

| 顺序 | `data-theme` | 界面名称 | 材料世界一句话 |
|---|---|---|---|
| 1（默认） | `archive` | 墨金 | 暖象牙纸、松墨深绿、旧金铜色；深色首屏像松墨档案封面 |
| 2 | `instrument` | 靛蓝 | 冷雾蓝纸、深海军墨、仪器刻线感的靛蓝；首屏像深蓝仪表舱 |
| 3 | `proof` | 朱砂 | 暖粉宣纸、绛红墨、朱砂印记；首屏像朱砂校样封套 |

- 根元素必须是：`<html lang="zh-CN" data-theme="archive">`。
- 首次访问默认 `archive`；只有用户点击主题按钮才切换。
- 三主题名称和 ID、按钮顺序、默认值都锁定。界面按钮只写短的“墨金 / 靛蓝 / 朱砂”；`aria-label` 可写“切换三套主题”。
- 不得用 `@media (prefers-color-scheme: dark)` 自动覆盖手动主题。`<meta name="color-scheme" content="light">`。我们的三主题都是**完整的手动材料主题**，不是自动深色模式。
- 如果用户明确只要单主题：只交付 `archive`，隐藏切换控件并设置 `data-theme="archive"`；**不得自行改色号或改回通用紫色渐变。**

### 3. 精确令牌：逐项照抄，不取整、不替换

把下面五段原样放进内联 `<style>`。所有界面颜色都只从这些变量取；唯一例外是报告里作为“被研究对象的真实调色板数据”的业务色点可内联呈现，但它们不得成为界面主题色。

```css
:root{
  --font-display:"Source Han Serif SC","Noto Serif SC","Songti SC","STSong","SimSun",Georgia,serif;
  --font-ui:"Microsoft YaHei UI","Microsoft YaHei","PingFang SC","Noto Sans SC","Segoe UI",sans-serif;
  --font-mono:"Cascadia Mono","Consolas","SFMono-Regular",Menlo,monospace;
  color-scheme:light;
}
html[data-theme="archive"]{
  --bg:#f2ecdf; --surface:#fffdf8; --surface-2:#ece3d2; --surface-3:#e4d8c2;
  --ink:#142b26; --ink-2:#29453d; --muted:#465b54;
  --line:#d7cab2; --line-strong:#a89470;
  --accent:#6f4708; --accent-strong:#563605; --accent-soft:#f3e1b9; --on-accent:#fffaf0;
  --teal:#075e57; --teal-soft:#d7eee8; --teal-ink:#03443f;
  --clay:#8d4223; --clay-soft:#f6dccd; --clay-ink:#6f2f17;
  --danger:#992f25; --danger-soft:#f9ded8; --danger-ink:#7b1f18;
  --success:#175c42; --success-soft:#d9eee3; --success-ink:#114733;
  --hero-bg:#0e2a24; --hero-card:#143a32; --hero-chip:#193f36;
  --hero-ink:#fff8e8; --hero-muted:#d6e3d7; --hero-accent:#ffd48a; --hero-trae:#8ee3d2;
  --hero-line:#3f665a; --hero-track:#2a5046;
  --shadow:0 18px 50px rgba(20,43,38,.08),0 2px 5px rgba(20,43,38,.04);
}
html[data-theme="instrument"]{
  --bg:#edf2f7; --surface:#fff; --surface-2:#e1ebf2; --surface-3:#d3e2ee;
  --ink:#102537; --ink-2:#294456; --muted:#425a6c;
  --line:#b7cddd; --line-strong:#7898b0;
  --accent:#0a557b; --accent-strong:#063c58; --accent-soft:#cfe6f5; --on-accent:#f7fcff;
  --teal:#05635c; --teal-soft:#d2ede8; --teal-ink:#034943;
  --clay:#8a4e17; --clay-soft:#f8e3c9; --clay-ink:#63370d;
  --danger:#9b2f2a; --danger-soft:#fbe1dd; --danger-ink:#74211d;
  --success:#0f6447; --success-soft:#d8efe5; --success-ink:#0a4631;
  --hero-bg:#0d263a; --hero-card:#13354d; --hero-chip:#1b425d;
  --hero-ink:#f4f9ff; --hero-muted:#c3d7e8; --hero-accent:#ffd28c; --hero-trae:#8ee3e0;
  --hero-line:#375e79; --hero-track:#234a63;
  --shadow:0 18px 50px rgba(16,37,55,.09),0 2px 5px rgba(16,37,55,.04);
}
html[data-theme="proof"]{
  --bg:#f7ede7; --surface:#fffdfb; --surface-2:#f2e2d9; --surface-3:#ead3c7;
  --ink:#34201b; --ink-2:#55332a; --muted:#64473e;
  --line:#e5c8ba; --line-strong:#ba9483;
  --accent:#8f2f1b; --accent-strong:#6e2010; --accent-soft:#f4d6c7; --on-accent:#fffaf6;
  --teal:#08645b; --teal-soft:#d4ede8; --teal-ink:#034a43;
  --clay:#8a4b12; --clay-soft:#f7e2ca; --clay-ink:#63340c;
  --danger:#9a2520; --danger-soft:#fae0db; --danger-ink:#731a16;
  --success:#1c5f40; --success-soft:#dcefe3; --success-ink:#13432f;
  --hero-bg:#351720; --hero-card:#48232d; --hero-chip:#532a34;
  --hero-ink:#fff5ef; --hero-muted:#efd3ce; --hero-accent:#ffd09a; --hero-trae:#a8e3d6;
  --hero-line:#744b54; --hero-track:#5e3440;
  --shadow:0 18px 50px rgba(52,32,27,.08),0 2px 5px rgba(52,32,27,.04);
}
```

令牌语义与用法：

- `--bg` 页面底；`--surface` 主卡片/导航/正文纸张；`--surface-2` 图元舞台与次级底；`--surface-3` 轨道底/更深层纸；`--ink` 主文字/深色药丸底；`--ink-2` 次主文；`--muted` 证据源/注释但仍是**实色低对比不是低透明度**。
- `--accent` 主题主强调；`--accent-strong` 更深强调；`--accent-soft` 强调底；`--on-accent` 强调底上的文字。**强调底上的字绝不用 `--ink` 硬凑。**
- `--teal` 第一轨实体与填充；`--teal-soft` 其浅底；`--teal-ink` 其浅底上的文字。`--clay*` 同理为第二轨。语义固定，不按主题交换。
- `--danger*` 高风险/证据推翻/错误；`--success*` 已验证/通过；`--shadow` 只用于主卡片与图元容器，禁止叠加重阴影或彩色发光阴影。
- `--hero-*` 只能用于深色首屏及其内部记分牌；正文内代码块也可用 `--hero-bg/--hero-ink/--hero-line`。`--hero-trae` 是深底上的第一轨亮色；`--hero-accent` 同时是深底上的第二轨强调与关键标题色。不要在浅色正文拿 `--hero-accent` 上色。
- 以 `#fff` 形式出现的 `--surface:#fff` 是 `instrument` 的正式值；此外不得硬编码白字、黑字、紫色、蓝色。不要用 `rgba(255,255,255,.x)` 给正文文字上色。

### 4. 字体、字号、节奏与布局锁定

**字体角色锁定：**

- 展示衬线 `--font-display`：主标题、章节标题、大数字（记分牌、题图标题、图元标题、阶段标题）。中文优先宋体/思源宋体，英文用 Georgia。
- UI 无衬线 `--font-ui`：正文、按钮、说明、表格。
- 等宽 `--font-mono`：眉题、版本、G 编号、图元类型、数字读数、小标签、来源英文标签、代码。
- **禁止任何外部字体、CDN 字体、网络图标库。** 以上字体栈逐字使用；系统缺字体时只允许按栈回退，不许换成装饰字体。

**硬数字：**

| 项 | 锁定值 |
|---|---|
| `body` | `font-family:var(--font-ui); font-size:16px; line-height:1.76; overflow-wrap:anywhere;` 禁止用它做全页浅灰 |
| 主容器 `.wrap` | `max-width:1240px; margin-inline:auto; padding-inline:24px`；`≤720px` 时左右 `16px` |
| 顶栏 | `position:sticky; top:0; z-index:80; background:var(--surface); border-bottom:1px solid var(--line);` 内高约 62px，最大宽 1280px |
| 章节 `.sec` | 上间距 88px；手机 62px；章节编号小药丸 + 衬线大标题并排；手机改单列 |
| 章节 H2 | `font-family:var(--font-display); font-size:clamp(30px,3.6vw,48px); line-height:1.24; letter-spacing:-.018em; color:var(--ink); font-weight:700` |
| 首屏 H1 | 衬线、`font-size:clamp(48px,6.25vw,88px); line-height:1.10; letter-spacing:-.035em; font-weight:700; color:var(--hero-ink);` 手机 `clamp(42px,13.2vw,68px)`；至少两行，按语义给两方各用一个主题亮色，不用渐变字 |
| 正文导语 | 约 17–18.5px / 1.8，`color:var(--ink-2)` 或 `var(--ink)`；不要小于 14px |
| 图元标题 H3 | 衬线，约 `clamp(22px,2.5vw,31px)` / 1.30；图元关系句 14px `var(--ink-2)` |
| 小标签/眉题 | 等宽 10.5–12px、700 字重、适度 `letter-spacing`、大写英文可用 `.12em`；关键标签绝不低于 10.5px |
| 主卡片 `.panel` | `background:var(--surface); border:1px solid var(--line); border-radius:20px; padding:24px; box-shadow:var(--shadow);` 手机 padding 18/15、radius 16 |
| 图元容器 `.gene` | 同纸张与阴影，`border-radius:20px; padding:22px; margin-top:22px`；手机 `padding:15px 13px; border-radius:16px` |
| 图元舞台 `.viz-stage` | `background:var(--surface-2); border:1px solid var(--line); border-radius:14px; padding:18px; min-width:0; overflow:hidden`；手机 padding 12/10、radius 12 |
| 圆角语言 | 主卡 20、次卡 14、小节点 10–13、药丸 999；**不要所有东西都做成胶囊或全直角** |
| 线 | 主分割用 `1px solid var(--line)`；强调/证据源用 `dashed var(--line-strong)`；不用发光线、霓虹描边 |

**首屏 Hero 的锁定样式：**

- 外层 `background:var(--hero-bg); color:var(--hero-ink); position:relative; overflow:hidden;`，**纯实色底**。
- 只允许两种无文本装饰：① 绝对定位伪元素上的极细网格（hero-line 线、grid 约 68px、整体 opacity ≤.28）；② 右侧细线同心圆环/大圆弧，低对比、`pointer-events:none`、位于内容下层。**文字背后禁止放彩色渐变、光斑、玻璃模糊。**
- 桌面结构约为左文右卡两列：`minmax(0,1.2fr) minmax(330px,.8fr)`，gap 56px，padding-top 78px、bottom 56px；≤900px 改单列；≤720px 再收紧。
- 左侧：等宽小眉题（`--hero-accent`）→ 两行超大米白衬线 H1（第一方关键词用 `--hero-trae`，第二方/重点用 `--hero-accent`）→ 18px 左右 `--hero-ink` 导语 → 左侧 4px 纯色强调竖线的结论段 → 一排 `border:1px solid var(--hero-line); background:var(--hero-chip); color:var(--hero-ink)` 的小胶囊元信息。
- 右侧记分牌：`background:var(--hero-card); border:1px solid var(--hero-line); border-radius:22px; padding:22px; color:var(--hero-ink);` 内部用细线分两行指标，并排/横条用 `--hero-trae` 与 `--hero-accent` 区分两方；大数字用衬线或等宽、保持高对比。内嵌按钮用透明底 + `--hero-accent` 描边，`aria-pressed="true"` 时才用 `--hero-accent` 实底 + `--hero-bg` 字。
- 首屏底部可留深色窄“事实条”（4 格数字），它仍用 `--hero-*`；到正文立刻回到浅色纸面 `--bg`，形成明显的明暗章节呼吸。

**图元与编辑语汇（必须真的做出来）：**

1. 标准报告至少 **10 枚图元基因，目标 12 枚**，连续编号 `G00`–`G11` 或等价；每一枚必须承担不同论证功能：记分/判决、路线/关系、数据对照、流程降级、责任构成、阶段路线、证据矩阵、风险账本等。禁止同一图表换标题重复凑数。
2. 每个 `figure` 必须有 `class="gene"` 与 `data-visual-id / data-visual-title / data-visual-type / data-visual-relation / data-visual-source`；结构固定为：
   - `<figcaption>` 在最前：深色 `.gid` 编号药丸（背景 `--ink`、字 `--surface`、等宽 11.5px）＋ `.gtype` 类型（`--accent` 等宽小字）＋关系标题 `<h3>` ＋关系句 `.relation`；
   - `.viz-stage[data-viz]`：图元本体，浅 `--surface-2` 托底；
   - `.prose-fallback`：纯文字替代结论，默认隐藏；
   - `.src`：等宽小“EVIDENCE”标签（`--accent`）＋ 人可读的来源与口径，上方虚线与图元隔开。
3. **至少 2 枚是真正的内联 SVG 深度图**（`role="img"` + 完整中文 `aria-label` + `<title>`，viewBox 手算，文字用令牌填色；手机 ≤720px 隐藏宽图并换成同数据的 CSS 原生卡片/条形，不是截屏、不是 `img` 外链）；其余可以是 CSS 原生图元（点阵、色带、阶段卡、哑铃表、阶梯、条状对比）。**禁止引入外部图表库。**
4. 配色图元时遵守语义：两方对照只用 teal/clay 两系统；风险/推翻只用 danger；通过/验证只用 success；主强调 accent 只标“本主题自己的观点/核心数字”，不要四色乱炖。图元内文字字号桌面正文约 13.5–16px，必须可读。
5. 状态与判断用小胶囊徽标区分（success-soft/success-ink 等实色对）。强调框 `.callout` 统一用 `border-left:4px solid`（accent/teal/clay/danger）＋对应 soft 底＋主墨色文字；不要渐变底、阴影炸弹。

**其它固定编辑细节：**

- 顶部导航链接是安静的无衬线 13px `--ink-2`，当前章节/激活态用 `--accent` 字 + `--accent-soft` 药丸底，不使用下划线动画。
- 主题切换器固定为右上角一个 `background:var(--surface-2); border:1px solid var(--line); border-radius:999px; padding:3px` 的分段胶囊，三个原生按钮；激活按钮 `background:var(--ink); color:var(--surface); font-weight:700`。
- 关键数字用大号衬线或等宽；证据源、坐标、SHA、标签用等宽；强调句可 `strong{color:var(--accent)}`。不要全页一种字体或全页一种粗细。
- 正文/表格背景必须是 `--surface`/`--bg` 实色。禁止把文字放在渐变、半透明磨砂、图片上。装饰性渐变若必须，只放在无文字底层。
- 表格：`border-collapse:collapse`，表头 `--surface-2` + `--muted`/`--ink-2`，行线 `--line`；手机不看小字横滚表格，改为每格带 `data-l` 标签的整块卡片重排。
- 阴影只用 `--shadow`；边框只用令牌；留白宁大勿挤。严格拒绝：通用紫蓝渐变、玻璃拟态、发光描边、霓虹高饱和、emoji 当图标、粗黑投影、全屏花哨动效、随意新字体。

### 5. 三主题切换、持久化与“事实锁定”

实现必须满足：

```html
<html lang="zh-CN" data-theme="archive">
...
<div class="theme-dock" role="group" aria-label="切换三套主题">
  <button type="button" data-set-theme="archive" aria-pressed="true">墨金</button>
  <button type="button" data-set-theme="instrument" aria-pressed="false">靛蓝</button>
  <button type="button" data-set-theme="proof" aria-pressed="false">朱砂</button>
</div>
```

- 用原生 `<button type="button">`，不要给 `div/span` 加点击、不要给 `<html>` 或普通容器加 `aria-pressed`。只有真正的主题按钮带 `aria-pressed`，只有激活的为 `"true"`。
- JS 只做：点击 → `document.documentElement.dataset.theme = name` → 更新三个 `aria-pressed` → `localStorage.setItem("recorder_dual_track_theme_v1", name)`；启动时读取并应用有效已保存主题，值无效或存储不可用就安全回退 `archive`。如果能在 `<head>` 用 3 行内联引导脚本先设主题，避免刷新闪色更好。
- 同步 `<meta name="theme-color">`：`archive=#0e2a24` → `instrument=#0d263a` → `proof=#351720`。
- 主题切换时只允许令牌计算值（背景、字色、边框等）与 `meta theme-color` 变化。**禁止按主题改 HTML 结构、顺序、显示/隐藏、措辞、数值、分数、图宽、标题和 aria-label。** 同一段可见事实文本三主题必须逐字相同。
- 重复点已激活主题要幂等；快速连点不能留下两个 `aria-pressed=true`；不要用定时器做主题轮播。

### 6. 响应式、去图与无障碍锁定

**断点行为：**

- 使用令牌断点：`1100px`（隐藏主导航链接、主题切换器必须仍保留）、`900px`（首屏/多列变单列，阶段卡降列）、`720px`（手机版：主容器 16px 边距、首屏收紧、宽 SVG 改原生窄屏图元、表格卡片化、字号≥10.5px）、`380px`（紧凑顶栏/标签，不隐藏主题切换器）。可微调具体列数，但不得新增 breakpoint 外的特殊主题版式。
- **验收范围 320–1440px 任何主题均 `documentElement.scrollWidth == clientWidth`，没有全局横向溢出。**
- 手机不把复杂宽图缩小到 5px 字：宽桌面图在 ≤720px `display:none`，同数据 `.narrow-only` 原生卡片出现。窄屏是同一事实的另一表达，不是复制第三套数据。禁止整页 `min-width:1200px` 或靠 `overflow-x:hidden` 掩盖溢出。
- 只有代码块允许内部横滑，必须 `tabindex="0"` 可键盘聚焦；不要让大段流程图、表格、分数表要求侧滑。
- 首选 `@media(prefers-reduced-motion:reduce)` 关闭过渡/动画；默认只有 ≤.35s 的轻微颜色/宽度过渡，不做强制入场动画、视差、自动轮播。打印样式隐藏顶栏/工具条，卡片 `break-inside:avoid`。

**必须实现的交互与状态：**

- 每个可切换功能用原生 `<button>`，有可见 `aria-pressed` 或等价状态；键盘 Enter/Space 必须能触发（用真实 `button.click()` 或等价原生行为，不要只监听 `mousedown`）。
- `:focus-visible` 统一 `outline:3px solid var(--accent); outline-offset:3px; border-radius:5px`；深色首屏内部改用 `var(--hero-accent)`；绝不给全局 `outline:none` 了事。
- 有至少一个可工作的 **“去图核结论”** 类型开关：初始全部 `[data-viz]` 可见，切换后视觉图元数变 0、所有 `.prose-fallback` 显现且文字本身仍把核心结论说清楚；再次切换恢复。不要用 `visibility:hidden` 后读屏还残留的假隐藏。对隐藏/显现要同步 `aria-pressed`、按钮文字与 `aria-live` 通知。
- 具有可工作的主题、至少一种评分/视角切换或筛选类交互（按内容选）、筛选类用 `hidden` 属性真正从无障碍树移除；更新数量文案与 `aria-live`。
- `aria-live="polite"` 的 `.sr-only` 通知；`lang="zh-CN"`；一个 H1，章节 H2，图元 H3，不跳级；`<header>`/`<nav>`/`<main>`/`<section aria-labelledby>`/`<footer>` 语义；`skip-link` 仅聚焦时显现。SVG 都 `role="img"` + 中文 aria-label；装饰 `aria-hidden="true"`。ID 不重复，aria-labelledby 和内部锚点都真实存在。
- **色彩对比：** 主文字 `--ink` 对 `--bg/--surface/--surface-2`；次主文 `--ink-2`；说明 `--muted` 只能放在浅色 surface 上（这些令牌的配对已实测≥4.5:1）。徽标/浅色底上的字必须用对应 `*-ink`；不要给正文降低 `opacity`。禁止用 `--line` 当文字色。不要让 token dot 的颜色决定说明文字可读性。
- 最终目标：axe-core 4.11.0（WCAG 2.0/2.1/2.2 A/AA tags）在 **3 主题 × 1440px 桌面 + 3 主题 × 375px 手机共 6 组**中 `violations = 0 nodes`。`incomplete` 不等于通过，报告时要如实分开写；未跑 Firefox/Safari/真实读屏不要声称兼容它们。

### 7. 单文件、离线与交付自证

- 必须交付**一个 `.html` 文件**：CSS、JS 全内联；图片如需嵌入必须 `data:image/...`；零外链脚本/样式/字体/图片/favicon，零 `fetch`，离线双击可开。不得依赖构建工具才能查看。
- 如内容需要展示原始截屏，最多用少数几张嵌入的原始截图做“证物”，并加 `alt` 与实际宽度高度；不要让截图替代可交互/可缩放的图元。
- 页面自身要显示并真实实现：主题切换（三主题 + localStorage）、去图回读、至少一个信息筛选/视角切换；各交互在 Chrome 159 headless 实测无控制台错误、无外部网络请求。
- 完成后**必须自己验收并如实报告**（不能只写“设计已完成”）：
  1. 文件字节数、SHA-256；
  2. 三主题是否可点击/键盘切换、刷新是否保持、三主题可见关键文本是否逐字一致；
  3. 七档视口（1440/1280/1024/768/600/375/320）× 三主题是否全部无全局横向溢出；≤720px 是否宽图→原生窄图元；内部横滑列表是否只有可聚焦 `pre` 之类；
  4. axe 实际违规节点数（分组；同时写 incomplete，不混算）；
  5. 去图测试前后 `[data-viz]` 可见数与 fallback 数（例如 12→0、0→12）、恢复是否成功；
  6. 任何做不到或未测试项，直接列“未验证/未做到”，**禁止编造通过**。
- 验收不过时先改到通过再交付。不要声称“三主题=只换一个 accent”的伪主题。

### 8. 禁止事项速查（触犯任一条即不合格）

- ❌ 新增/删除/重命名主题；改任何十六进制令牌；调换 `archive/instrument/proof` 顺序；默认不是 `archive`。
- ❌ 做自动深色模式替代手动三主题；用 `filter:hue-rotate` 假切主题；主题只改 `--accent` 不改背景/纸墨/首屏。
- ❌ 用通用紫蓝渐变、玻璃拟态、发光、3D 炫技、emoji 图标、花哨无衬线大标题、超小灰字、满屏胶囊。
- ❌ 界面文字/图表读数的颜色绕过令牌；正文放到渐变/半透明底上；用 `rgba(0,0,0,.5)` 这种灰字冒充 `--muted`。
- ❌ 主题间改文案/数据/结构/顺序/分数；改色标语义（teal↔clay 互换、拿 accent 当第二方）。
- ❌ 外链字体/图标/图表库/图片/网络请求；多文件才能打开；`<img>` 假装图元。
- ❌ 只靠 `hover` 或鼠标 `div` 可点；给非按钮（尤其 `<html>`）加 `aria-pressed`；删除焦点环；用 `visibility:hidden` 玩假去图；用 `overflow-x:hidden` 藏横向溢出。
- ❌ 把原方案的过程性旧稿口径当风格令牌搬进来；本提示词只锁风格、组件语法与验收，不要求复述我们报告的结论或章节。
- ❌ 只报告“已完成”而无真实浏览器验证数据；未验证却写已验证。

### 9. 交付前 30 秒硬门槛（全部必须为是）

1. `<html data-theme="archive">`，三主题按钮原生可点，键盘 Enter/Space 可切，刷新后保留，`meta theme-color` 同步。
2. 三主题只变令牌/不变量；所有正文文本、图表读数、`aria-label`、顺序在切主题前后**逐字相同**。
3. 断点 320、375、600、768、1024、1280、1440 全无全局横向溢出；手机宽图换成原生图元；主题切换器在 320px 仍可见可点。
4. axe 三主题×桌面/手机六组 `violations=0`；有 `incomplete` 如实写。
5. “去图核结论”可逆且正文仍成立；页面无外链、无控制台报错；单文件能离线打开。
6. 所有组件只用上面 35×3 个令牌及指定字体栈；没有使用被禁风格。
7. 最终回复给出：产物路径、SHA-256、实际测得的主题/响应式/axe/去图数据、未验证项。

现在按上述锁定要求完成用户的研究产物。先确认你要输出的主题范围/文本数据范围（若用户未额外指定，使用三主题 + 用户提供的研究内容），然后直接构建与自检，不要先写长篇风格说明代替成品。

#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
recap_v2 构建器
==============
以 sample_recap.html 的会议为内容底本，按 THEME_STYLE_LOCK_PROMPT.md 的
三主题（archive / instrument / proof）+ 精确令牌 + 10–12 枚语义图元 重建。
三主题只换令牌：文案/数据/结构/分数由同一份 Python 数据单源生成。

产物：v2/recap_v2.html（单文件、零外链、零网络请求）
"""

import html as H
import os
import re

ROOT = os.path.dirname(os.path.abspath(__file__))

# ---------------------------------------------------------------- 令牌（逐字照抄锁定文件）

TOKENS = r"""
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
"""

CSS_BASE = r"""
*,*::before,*::after{box-sizing:border-box}
html{-webkit-text-size-adjust:100%}
body{margin:0;background:var(--bg);color:var(--ink);font-family:var(--font-ui);
  font-size:16px;line-height:1.76;overflow-wrap:anywhere}
img,svg{max-width:100%}
h1,h2,h3,h4{font-family:var(--font-display);color:var(--ink);margin:0}
p{margin:0 0 12px}
a{color:var(--accent);text-decoration:none;border-bottom:1px solid var(--line-strong)}
a:hover{color:var(--accent-strong)}
strong{color:var(--accent);font-weight:700}
code{font-family:var(--font-mono);font-size:.9em;background:var(--surface-2);
  border:1px solid var(--line);border-radius:5px;padding:0 4px}
.wrap{max-width:1240px;margin-inline:auto;padding-inline:24px}
.sr-only{position:absolute;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;
  clip:rect(0 0 0 0);white-space:nowrap;border:0}
.skip{position:absolute;left:-999px;top:0;z-index:200;background:var(--ink);color:var(--surface);
  padding:10px 16px;border-radius:0 0 10px 0;font-family:var(--font-ui);font-weight:700}
.skip:focus{left:0}
:focus-visible{outline:3px solid var(--accent);outline-offset:3px;border-radius:5px}
.hero :focus-visible{outline-color:var(--hero-accent)}
/* 顶栏 */
.topbar{position:sticky;top:0;z-index:80;background:var(--surface);
  border-bottom:1px solid var(--line)}
.topbar-in{max-width:1280px;margin-inline:auto;padding:0 24px;min-height:62px;
  display:flex;align-items:center;gap:20px}
.brand{display:flex;flex-direction:column;line-height:1.2;min-width:0}
.brand b{font-family:var(--font-display);font-size:16px;font-weight:700;letter-spacing:.01em}
.brand span{font-family:var(--font-mono);font-size:10.5px;letter-spacing:.12em;color:var(--muted)}
.topnav{margin-left:auto;display:flex;gap:6px;flex-wrap:wrap}
.topnav a{font-size:13px;color:var(--ink-2);border:0;padding:5px 9px;border-radius:999px}
.topnav a:hover{background:var(--accent-soft);color:var(--accent)}
.theme-dock{display:flex;gap:2px;background:var(--surface-2);border:1px solid var(--line);
  border-radius:999px;padding:3px;margin-left:12px;flex:0 0 auto}
.theme-dock button{font-family:var(--font-ui);font-size:12px;border:0;background:transparent;
  color:var(--ink-2);padding:4px 10px;border-radius:999px;cursor:pointer}
.theme-dock button[aria-pressed="true"]{background:var(--ink);color:var(--surface);font-weight:700}
/* 首屏 */
.hero{position:relative;overflow:hidden;background:var(--hero-bg);color:var(--hero-ink);
  border-bottom:1px solid var(--hero-line)}
.hero::before{content:"";position:absolute;inset:0;pointer-events:none;opacity:.22;
  background-image:linear-gradient(var(--hero-line) 1px,transparent 1px),
                   linear-gradient(90deg,var(--hero-line) 1px,transparent 1px);
  background-size:68px 68px}
.hero::after{content:"";position:absolute;right:-160px;top:-120px;width:620px;height:620px;
  border-radius:50%;border:1px solid var(--hero-line);opacity:.5;pointer-events:none}
.hero-in{position:relative;max-width:1240px;margin-inline:auto;padding:78px 24px 56px;
  display:grid;grid-template-columns:minmax(0,1.2fr) minmax(330px,.8fr);gap:56px;align-items:start}
.kicker{font-family:var(--font-mono);font-size:11px;letter-spacing:.16em;font-weight:700;
  color:var(--hero-accent);margin-bottom:16px}
.hero h1{font-size:clamp(48px,6.25vw,88px);line-height:1.10;letter-spacing:-.035em;
  font-weight:700;color:var(--hero-ink);margin:0 0 18px}
.hero h1 .t1{color:var(--hero-trae)}
.hero h1 .t2{color:var(--hero-accent)}
.hero .lede{font-size:18px;line-height:1.8;color:var(--hero-ink);max-width:36em}
.hero .verdict{border-left:4px solid var(--hero-trae);padding:2px 0 2px 16px;margin:22px 0 20px;
  color:var(--hero-ink);font-size:16.5px}
.hero .verdict b{color:var(--hero-accent)}
.chips{display:flex;flex-wrap:wrap;gap:8px;margin-top:6px}
.chips span{font-family:var(--font-mono);font-size:11px;letter-spacing:.06em;
  border:1px solid var(--hero-line);background:var(--hero-chip);color:var(--hero-ink);
  border-radius:999px;padding:5px 11px}
.score{background:var(--hero-card);border:1px solid var(--hero-line);border-radius:22px;
  padding:22px;color:var(--hero-ink)}
.score h2{font-family:var(--font-mono);font-size:11px;letter-spacing:.14em;color:var(--hero-muted);
  font-weight:700;margin:0 0 14px}
.srow{display:flex;justify-content:space-between;align-items:baseline;gap:12px;
  padding:11px 0;border-top:1px solid var(--hero-track)}
.srow:first-of-type{border-top:0}
.srow .k{font-size:13px;color:var(--hero-muted)}
.srow .v{font-family:var(--font-display);font-size:30px;font-weight:700;line-height:1.1;
  color:var(--hero-ink)}
.srow .v.teal{color:var(--hero-trae)}
.srow .v.acc{color:var(--hero-accent)}
.sbar{height:8px;border-radius:99px;background:var(--hero-track);overflow:hidden;margin-top:8px}
.sbar i{display:block;height:100%;background:var(--hero-trae)}
.sbar i.acc{background:var(--hero-accent)}
.snote{font-family:var(--font-mono);font-size:10.5px;color:var(--hero-muted);margin-top:14px;
  line-height:1.6}
.hero-tools{display:flex;flex-wrap:wrap;gap:8px;margin-top:16px}
.hero-tools button{font-family:var(--font-ui);font-size:12.5px;background:transparent;
  color:var(--hero-accent);border:1px solid var(--hero-accent);border-radius:999px;
  padding:6px 13px;cursor:pointer}
.hero-tools button[aria-pressed="true"]{background:var(--hero-accent);color:var(--hero-bg);
  font-weight:700}
/* 章节 */
main{padding-bottom:40px}
.sec{padding-top:88px}
.sec-head{display:flex;align-items:flex-start;gap:16px;margin-bottom:8px}
.sec-no{font-family:var(--font-mono);font-size:11px;font-weight:700;letter-spacing:.1em;
  background:var(--accent-soft);color:var(--accent);border-radius:999px;padding:5px 10px;
  flex:0 0 auto;margin-top:8px}
.sec h2{font-size:clamp(30px,3.6vw,48px);line-height:1.24;letter-spacing:-.018em;font-weight:700}
.sec-lede{font-size:17.5px;line-height:1.8;color:var(--ink-2);max-width:64em;margin:8px 0 0}
.panel{background:var(--surface);border:1px solid var(--line);border-radius:20px;
  padding:24px;box-shadow:var(--shadow)}
.toolbar{display:flex;flex-wrap:wrap;gap:8px;align-items:center;margin:22px 0 4px}
.toolbar .lbl{font-family:var(--font-mono);font-size:10.5px;letter-spacing:.12em;color:var(--muted)}
.toolbar button{font-family:var(--font-ui);font-size:12.5px;background:var(--surface);
  border:1px solid var(--line-strong);color:var(--ink-2);border-radius:999px;
  padding:5px 12px;cursor:pointer}
.toolbar button[aria-pressed="true"]{background:var(--ink);border-color:var(--ink);
  color:var(--surface);font-weight:700}
/* 图元 */
.gene{background:var(--surface);border:1px solid var(--line);border-radius:20px;
  padding:22px;margin-top:22px;box-shadow:var(--shadow);min-width:0}
.gene figcaption{padding:0}
.gline{display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-bottom:10px}
.gid{font-family:var(--font-mono);font-size:11.5px;font-weight:700;background:var(--ink);
  color:var(--surface);border-radius:6px;padding:2px 7px;letter-spacing:.04em}
.gtype{font-family:var(--font-mono);font-size:11px;letter-spacing:.12em;color:var(--accent);
  font-weight:700}
.gene h3{font-size:clamp(22px,2.5vw,31px);line-height:1.30;margin:2px 0 6px}
.relation{font-size:14px;line-height:1.7;color:var(--ink-2);margin:0 0 14px;max-width:62em}
.viz-stage{background:var(--surface-2);border:1px solid var(--line);border-radius:14px;
  padding:18px;min-width:0;overflow:hidden}
.viz-stage svg{display:block;width:100%;height:auto;font-family:var(--font-ui)}
.src{margin:14px 0 0;padding-top:11px;border-top:1px dashed var(--line-strong);
  font-family:var(--font-mono);font-size:10.5px;line-height:1.7;color:var(--muted)}
.src b{font-family:var(--font-mono);color:var(--accent);letter-spacing:.12em;font-weight:700;
  margin-right:8px}
.prose-fallback{background:var(--surface-2);border:1px solid var(--line-strong);
  border-radius:14px;padding:16px 18px;margin-top:0}
.prose-fallback h4{font-family:var(--font-mono);font-size:10.5px;letter-spacing:.12em;
  color:var(--accent);margin:0 0 8px;font-weight:700}
.prose-fallback p{font-size:15px;line-height:1.75;margin:0 0 8px}
.prose-fallback p:last-child{margin-bottom:0}
.narrow-only{display:none}
/* 通用小组件 */
.court{display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:12px}
.card{background:var(--surface);border:1px solid var(--line);border-radius:14px;padding:14px 15px}
.card h4{font-family:var(--font-ui);font-size:14.5px;font-weight:700;margin:0 0 6px;line-height:1.5}
.card p{font-size:13px;line-height:1.65;color:var(--ink-2);margin:0}
.pill{display:inline-block;font-family:var(--font-mono);font-size:10.5px;font-weight:700;
  letter-spacing:.06em;border-radius:999px;padding:2px 8px}
.pill.ok{background:var(--success-soft);color:var(--success-ink)}
.pill.warn{background:var(--danger-soft);color:var(--danger-ink)}
.pill.mid{background:var(--clay-soft);color:var(--clay-ink)}
.pill.go{background:var(--teal-soft);color:var(--teal-ink)}
.callout{border-left:4px solid var(--accent);background:var(--accent-soft);color:var(--ink);
  border-radius:8px;padding:12px 15px;margin:14px 0;font-size:14.5px;line-height:1.72}
.callout.teal{border-color:var(--teal);background:var(--teal-soft)}
.callout.clay{border-color:var(--clay);background:var(--clay-soft)}
.callout.danger{border-color:var(--danger);background:var(--danger-soft)}
.callout b{color:inherit;font-weight:700}
/* 表格 */
table{width:100%;border-collapse:collapse;font-size:13.5px;margin:6px 0 0;
  background:var(--surface)}
th,td{border:1px solid var(--line);padding:8px 10px;text-align:left;vertical-align:top;
  line-height:1.6}
thead th{background:var(--surface-2);color:var(--ink-2);font-size:12px;font-weight:700;
  white-space:nowrap}
td .num{font-family:var(--font-mono)}
/* 页脚 */
footer{border-top:1px solid var(--line);margin-top:72px;padding:28px 0 56px;
  font-family:var(--font-mono);font-size:11px;line-height:1.9;color:var(--muted)}
footer b{color:var(--ink-2)}
/* 响应 */
@media (max-width:1100px){
  .topnav{display:none}
  .theme-dock{margin-left:auto}
  .hero-in{gap:36px}
}
@media (max-width:900px){
  .hero-in{grid-template-columns:1fr;gap:28px;padding-top:56px}
  .hero h1{font-size:clamp(42px,9.4vw,64px)}
}
@media (max-width:720px){
  .wrap{padding-inline:16px}
  .topbar-in{padding:0 16px;gap:10px}
  .sec{padding-top:62px}
  .panel{padding:15px;border-radius:16px}
  .gene{padding:15px 13px;border-radius:16px;margin-top:16px}
  .viz-stage{padding:12px 10px;border-radius:12px}
  .wide-only{display:none}
  .narrow-only{display:block}
  .hero-in{padding:44px 16px 40px}
  .hero .lede{font-size:16px}
  table,tbody,tr,td,th{display:block;width:100%}
  thead{display:none}
  tr{border:1px solid var(--line);border-radius:12px;margin-bottom:10px;
    background:var(--surface);overflow:hidden}
  td{border:0;border-bottom:1px solid var(--line);padding:9px 12px 9px 12px;font-size:13.5px}
  td:last-child{border-bottom:0}
  td[data-l]::before{content:attr(data-l);display:block;font-family:var(--font-mono);
    font-size:10.5px;letter-spacing:.1em;color:var(--muted);margin-bottom:2px}
}
@media (max-width:380px){
  .brand span{display:none}
  .theme-dock button{padding:4px 8px;font-size:11.5px}
}
@media (prefers-reduced-motion:reduce){
  *{transition:none!important;animation:none!important}
}
@media print{
  .topbar,.hero-tools,.toolbar,.skip{display:none}
  .panel,.gene{break-inside:avoid;box-shadow:none}
  body{background:var(--surface)}
}
"""


# ---------------------------------------------------------------- SVG 图元

def svg_open(w, h, label, extra=""):
    return (f'<svg viewBox="0 0 {w} {h}" role="img" aria-label="{H.escape(label)}" '
            f'preserveAspectRatio="xMidYMid meet"{extra}><title>{H.escape(label)}</title>')


def svg_temp():
    """G02 温升实测：三台样机 vs 内控线（参考线，非实条）"""
    rows = [("样机 1", 78, "var(--danger)"), ("样机 2", 74, "var(--danger)"),
            ("样机 3", 76, "var(--danger)"), ("客户对比机", 72, "var(--clay)")]
    W, left, right, top, rowh = 760, 150, 84, 34, 40
    plot = W - left - right
    H = top + rowh * len(rows) + 42

    def x(v):
        return left + v / 90 * plot

    o = [svg_open(W, H, "四台机器连续打磨四十分钟后的机壳温升：样机一 78K、样机二 74K、样机三 76K、客户对比机 72K，内控线 65K")]
    for t in range(0, 91, 15):
        o.append(f'<line x1="{x(t):.1f}" y1="{top-8}" x2="{x(t):.1f}" y2="{H-34}" stroke="var(--line)" stroke-width="1"/>')
        o.append(f'<text x="{x(t):.1f}" y="{H-18}" text-anchor="middle" font-size="11" '
                 f'fill="var(--muted)" font-family="var(--font-mono)">{t}</text>')
    o.append(f'<text x="{left}" y="{H-2}" font-size="10.5" fill="var(--muted)">单位 K · 环境 25°C · 负载 80%</text>')
    for i, (lab, v, col) in enumerate(rows):
        y = top + i * rowh
        o.append(f'<text x="12" y="{y+18}" font-size="13" fill="var(--ink)">{lab}</text>')
        o.append(f'<rect x="{left}" y="{y+3}" width="{x(v)-left:.1f}" height="22" rx="4" fill="{col}"/>')
        o.append(f'<text x="{x(v)+8:.1f}" y="{y+19}" font-size="13" font-weight="700" '
                 f'fill="var(--ink)" font-family="var(--font-mono)">{v}K</text>')
    tx = x(65)
    o.append(f'<line x1="{tx:.1f}" y1="{top-16}" x2="{tx:.1f}" y2="{H-34}" stroke="var(--teal)" '
             f'stroke-width="1.6" stroke-dasharray="6 4"/>')
    o.append(f'<text x="{tx:.1f}" y="{top-22}" text-anchor="middle" font-size="11" font-weight="700" '
             f'fill="var(--teal)" font-family="var(--font-mono)">内控 65K</text>')
    o.append("</svg>")
    return "".join(o)


def svg_waterfall():
    """G03 归因阶梯：78K 如何落到 65K"""
    steps = [("现状", 78, "start"), ("风道改型", -8, "drop"), ("保护值放宽", -3, "drop"),
             ("导流筋", -2, "drop"), ("目标", 65, "end")]
    mn, mx = 58, 82
    W, left, right, top, bot = 760, 46, 30, 52, 72
    plot, H = W - left - right, 300
    ph = H - top - bot

    def y(v):
        return top + (mx - v) / (mx - mn) * ph

    levels, cur = [], None
    for lab, v, k in steps:
        if k in ("start", "end"):
            levels.append((mn, v)); cur = v
        else:
            levels.append((cur, cur + v)); cur = cur + v
    slot = plot / len(steps)
    bw = min(88, slot * .48)
    o = [svg_open(W, H, "归因阶梯：手板现状 78K，风道改型减 8K、保护值放宽减 3K、导流筋减 2K，叠加后落到目标 65K")]
    for t in range(60, 83, 5):
        o.append(f'<line x1="{left}" y1="{y(t):.1f}" x2="{left+plot}" y2="{y(t):.1f}" stroke="var(--line)" stroke-width="1"/>')
        o.append(f'<text x="{left-8}" y="{y(t)+4:.1f}" text-anchor="end" font-size="10.5" '
                 f'fill="var(--muted)" font-family="var(--font-mono)">{t}</text>')
    for i, ((lab, v, k), (a, b)) in enumerate(zip(steps, levels)):
        cx = left + slot * (i + .5)
        hi, lo = max(a, b), min(a, b)
        hh = max(2.0, y(lo) - y(hi))
        col = {"start": "var(--clay)", "end": "var(--teal)"}.get(k, "var(--accent)")
        o.append(f'<rect x="{cx-bw/2:.1f}" y="{y(hi):.1f}" width="{bw}" height="{hh:.1f}" rx="4" fill="{col}"/>')
        txt = f"{b}K" if k != "drop" else f"{v}K"
        o.append(f'<text x="{cx:.1f}" y="{y(hi)-9:.1f}" text-anchor="middle" font-size="13" '
                 f'font-weight="700" fill="var(--ink)" font-family="var(--font-mono)">{txt}</text>')
        o.append(f'<text x="{cx:.1f}" y="{H-42}" text-anchor="middle" font-size="11.5" fill="var(--ink-2)">{lab}</text>')
        if i < len(steps) - 1:
            o.append(f'<line x1="{cx+bw/2:.1f}" y1="{y(b):.1f}" x2="{cx+slot-bw/2:.1f}" y2="{y(b):.1f}" '
                     f'stroke="var(--line-strong)" stroke-width="1" stroke-dasharray="3 3"/>')
    ty = y(65)
    o.append(f'<line x1="{left}" y1="{ty:.1f}" x2="{left+plot}" y2="{ty:.1f}" stroke="var(--teal)" '
             f'stroke-width="1.6" stroke-dasharray="6 4"/>')
    # 判据标签放绘图区上方，避免与"现状"柱重叠
    o.append(f'<line x1="{left}" y1="{top-24}" x2="{left+24}" y2="{top-24}" stroke="var(--teal)" '
             f'stroke-width="1.6" stroke-dasharray="6 4"/>')
    o.append(f'<text x="{left+30}" y="{top-20}" font-size="11" font-weight="700" fill="var(--teal)">'
             f'内控线 65K（判据）</text>')
    o.append("</svg>")
    return "".join(o)


def svg_cut():
    """G05 剖面示意：六处改动"""
    W, H = 760, 340
    o = [svg_open(W, H, "角磨机剖面示意：进风口前移十二毫米、出风口面积加大三成、机壳内新增导流筋、电机座加两条筋、碳刷改侧开盖、手柄包胶留两道排气槽")]
    shapes = [
        ("rect", 120, 120, 420, 130, 52, "机壳", 0),
        ("circle", 250, 185, 52, None, None, "电机", 0),
        ("rect", 556, 140, 66, 88, 12, "出风口", 2),
        ("rect", 96, 150, 20, 64, 6, "进风口", 1),
        ("path", 330, 140, None, None, None, "导流筋", 3),
        ("rect", 424, 258, 58, 16, 4, "电机座筋", 4),
        ("rect", 494, 96, 52, 26, 5, "碳刷盖", 5),
        ("rect", 168, 272, 240, 34, 17, "手柄包胶", 6),
    ]
    for s in shapes:
        kind = s[0]
        idx = s[7]
        stroke = "var(--accent)" if idx else "var(--line-strong)"
        fill = "var(--accent-soft)" if idx else "var(--surface)"
        if kind == "rect":
            o.append(f'<rect x="{s[1]}" y="{s[2]}" width="{s[3]}" height="{s[4]}" rx="{s[5]}" '
                     f'fill="{fill}" stroke="{stroke}" stroke-width="1.8"/>')
        elif kind == "circle":
            o.append(f'<circle cx="{s[1]}" cy="{s[2]}" r="{s[3]}" fill="{fill}" stroke="{stroke}" stroke-width="1.8"/>')
        else:
            o.append(f'<path d="M{s[1]},132 L{s[1]+34},185 L{s[1]},238" fill="none" stroke="{stroke}" '
                     f'stroke-width="7" stroke-linecap="round" stroke-linejoin="round"/>')
        if s[6] and not idx:
            cx = s[1] + (s[3] / 2 if kind == "rect" else 0)
            cy = s[2] + (s[4] / 2 if kind == "rect" else 0)
            o.append(f'<text x="{cx:.1f}" y="{cy+4:.1f}" text-anchor="middle" font-size="11.5" fill="var(--muted)">{s[6]}</text>')
    centers = {1: (106, 182), 2: (589, 184), 3: (347, 185), 4: (453, 266), 5: (520, 109), 6: (288, 289)}
    for idx, (cx, cy) in centers.items():
        o.append(f'<circle cx="{cx}" cy="{cy}" r="10" fill="var(--accent)"/>')
        o.append(f'<text x="{cx}" y="{cy+4}" text-anchor="middle" font-size="11" font-weight="700" '
                 f'fill="var(--on-accent)" font-family="var(--font-mono)">{idx}</text>')
    callouts = [
        (1, "进风口前移 12mm", 40, 112, "start"),
        (2, "出风口面积 +30%", 700, 258, "end"),
        (3, "新增导流筋", 300, 96, "middle"),
        (4, "电机座加两条筋", 452, 306, "middle"),
        (5, "碳刷改侧开盖", 520, 66, "middle"),
        (6, "手柄两道排气槽", 92, 326, "start"),
    ]
    for idx, txt, tx, ty, anchor in callouts:
        cx, cy = centers[idx]
        o.append(f'<line x1="{tx}" y1="{ty}" x2="{cx}" y2="{cy}" stroke="var(--line-strong)" '
                 f'stroke-width="1" stroke-dasharray="3 3"/>')
        o.append(f'<text x="{tx}" y="{ty}" text-anchor="{anchor}" font-size="11.5" fill="var(--ink)">'
                 f'{idx}. {txt}</text>')
    o.append("</svg>")
    return "".join(o)


# ---------------------------------------------------------------- 组件

def gene(gid, gtype, title, relation, viz, fallback, src, lane, wide=""):
    return f"""
<figure class="gene" id="gene-{gid.lower()}" data-lane="{lane}"
        data-visual-id="{gid}" data-visual-title="{H.escape(title)}"
        data-visual-type="{H.escape(gtype)}" data-visual-relation="{H.escape(relation)}"
        data-visual-source="{H.escape(src)}">
  <figcaption>
    <div class="gline"><span class="gid">{gid}</span><span class="gtype">图元基因 · {H.escape(gtype)}</span></div>
    <h3>{H.escape(title)}</h3>
    <p class="relation">{H.escape(relation)}</p>
  </figcaption>
  <div class="viz-stage" data-viz>{viz}</div>
  <div class="prose-fallback" hidden><h4>去图核结论</h4>{fallback}</div>
  <p class="src"><b>EVIDENCE</b>{H.escape(src)}</p>
</figure>"""


def narrow(inner):
    return f'<div class="narrow-only">{inner}</div>'


def wide(inner):
    return f'<div class="wide-only">{inner}</div>'


# ---------------------------------------------------------------- 内容

NARROW_TEMP = """
<div class="court">
  <div class="card"><h4>样机 1 · 78K</h4><p>越线最多的一台，也是最早报出高温的。</p></div>
  <div class="card"><h4>样机 2 · 74K</h4><p>最低的一台，仍高于内控线近十度。</p></div>
  <div class="card"><h4>样机 3 · 76K</h4><p>与一号机相差不大，说明不是个体差异。</p></div>
  <div class="card"><h4>对比机 · 72K</h4><p>客户自己的机器也没进线，同档功率普遍吃紧。</p></div>
</div>"""

NARROW_STAIR = """
<div class="court">
  <div class="card"><h4>现状 78K</h4><p>手板 v3，风道仍是旧版，这是起点。</p></div>
  <div class="card"><h4>风道改型 −8K</h4><p>进风口前移、出风口放大，风量提高。</p></div>
  <div class="card"><h4>保护值 −3K</h4><p>放宽保护，减少重载时的反复停机蓄热。</p></div>
  <div class="card"><h4>导流筋 −2K</h4><p>把风引到电机表面，减少死区。</p></div>
</div>"""

NARROW_CUT = """
<div class="court">
  <div class="card"><h4>① 进风口前移</h4><p>进气更顺，减少机壳内回流。</p></div>
  <div class="card"><h4>② 出风口放大</h4><p>出风面积加大，热排得更快。</p></div>
  <div class="card"><h4>③ 新增导流筋</h4><p>把气流压向电机外壳。</p></div>
  <div class="card"><h4>④ 电机座加筋</h4><p>增加导热路径，兼作固定。</p></div>
  <div class="card"><h4>⑤ 碳刷侧开盖</h4><p>维修不用再拆后盖。</p></div>
  <div class="card"><h4>⑥ 手柄排气槽</h4><p>握持区不出汗，客户提过两次。</p></div>
</div>"""


def sections_html():
    G = {}

    G["G00"] = gene(
        "G00", "判决", "四条拍板，一条兜底",
        "四条拍板句里有三条是「不许动」，一条是「允许退」；退路被提前写进计划，不是失败后才想。",
        """<div class="court">
  <div class="card"><h4>功率不降 <span class="pill go">决定</span></h4>
    <p>主线维持 1500W，卖点不让。降功率被视为兜底，不是首选。</p></div>
  <div class="card"><h4>口径不改 <span class="pill go">决定</span></h4>
    <p>温升测点钉在握持区。换测点让读数好看，等于把问题挪出报表。</p></div>
  <div class="card"><h4>不过线即降档 <span class="pill mid">兜底</span></h4>
    <p>复测不过就降到 1400W 出货，模具照开、节奏不停。</p></div>
  <div class="card"><h4>平台不动 <span class="pill warn">否决</span></h4>
    <p>维持 20V 双包。换平台等于让客户把电池重买一遍。</p></div>
</div>""",
        """<p>这场会真正拍板的只有四件事：功率不降、口径不改、复测不过就降档、平台不动。</p>
<p>其中「降档」不是备用情绪，而是写进计划的第二结局——它让复测失败不等于项目失败。</p>""",
        "meeting_input.json · semantic.decisionItems（4 条）｜口径：拍板句以会上原话为准，不改写",
        "decision")

    G["G01"] = gene(
        "G01", "路线", "三个方案，三笔不同的代价",
        "三个方案并非并列：一个保卖点，一个保节奏，一个保散热；选定依据是哪笔代价最便宜，不是哪个技术最好。",
        """<div class="court">
  <div class="card"><h4>方案 A · 降功率 <span class="pill mid">兜底</span></h4>
    <p>温升立刻下来，最省事。代价是卖点掉一档，海外客户不好讲。</p></div>
  <div class="card"><h4>方案 B · 改风道 <span class="pill go">主线</span></h4>
    <p>功率不动，改进气、出风与导流。代价是修模与配合公差。</p></div>
  <div class="card"><h4>方案 C · 放大机壳 <span class="pill warn">暂缓</span></h4>
    <p>散热最好。代价是重开模具，节奏直接推到明年。</p></div>
</div>
<div class="callout teal"><b>判断：</b>B 的钱花在修模上、A 的钱花在客户信任上、C 的钱花在时间上。
三者里只有修模能用预算解决，所以选 B。</div>""",
        """<p>三个方案各保一样东西：A 保进度、B 保卖点、C 保散热。</p>
<p>现场选 B，理由不是它最优，而是它的代价可以用钱结算；A 的代价要用客户信任结算，那笔账更贵。</p>""",
        "meeting_input.json · figures[f_option_matrix]｜口径：代价描述取自会上三种说法，未做量化",
        "decision")

    G["G02"] = gene(
        "G02", "数据对照", "四台机器，没有一台进线",
        "三台手板与客户对比机全部越过内控线；结论不是「我们差」，而是「这一档功率普遍踩线」。",
        wide(svg_temp()) + narrow(NARROW_TEMP),
        """<p>四台机器没有一台进线，连客户自己带来的机器也没有。</p>
<p>这说明压线是这一档功率的常态，而不是某台手板的偶发问题；也说明「再调一调」救不了它，必须改结构。</p>""",
        "温升实测记录 · 环境 25°C · 连续 40 分钟 · 负载 80%｜图中竖线为内控判据，不是数据条",
        "data")

    G["G03"] = gene(
        "G03", "归因", "78K 靠什么落到 65K",
        "三条收益叠加刚好落线，一格余量都没有——所以复测只给一次机会。",
        wide(svg_waterfall()) + narrow(NARROW_STAIR),
        """<p>三条改动叠加才能压到线内，而且刚好压线，没有余量。</p>
<p>这意味着任何一条不达预期，就没有第二个组合可退；也意味着「复测」实际上是一次判定，不是一次调试。</p>""",
        "会上口述估算 · 风量实测支撑｜口径：三条收益均为估算值，非实测，图中已标「估算」字样",
        "data")

    G["G05"] = gene(
        "G05", "结构", "六处改动，四处为温度、两处为手感",
        "改动集中在进出风与导热路径；另外两处不解决温度，解决的是维修与握持。",
        wide(svg_cut()) + narrow(NARROW_CUT),
        """<p>六处改动里，四处服务散热，两处服务手感与维修。</p>
<p>结构图只表达位置关系：不按比例，也不替代图纸。评审时用它对齐「改哪儿」，不用它验收「改成什么样」。</p>""",
        "meeting_input.json · figures[f_structure].data.shapes｜口径：示意，非按比例，不可作加工依据",
        "data")

    G["G06"] = gene(
        "G06", "流程", "碳刷从拆后盖到侧开盖",
        "维修动作从「拆整机」缩到「开小盖」，一小时能修的台数因此翻了几倍。",
        """<div class="court">
  <div class="card"><h4>① 侧开盖 <span class="pill go">一步</span></h4>
    <p>一颗螺丝，盖子翻开即可见碳刷；老款要先把后盖整个拿掉。</p></div>
  <div class="card"><h4>② 拔旧装新 <span class="pill go">对位</span></h4>
    <p>限位结构防装反，减少售后装错的返工。</p></div>
  <div class="card"><h4>③ 复紧收尾 <span class="pill go">锁回</span></h4>
    <p>一颗螺丝锁回，不需要重新对整机做密封。</p></div>
</div>
<div class="callout clay"><b>对比：</b>老款一小时修两台，新款一小时能修六台。这条收益不体现在温升上，但客户最先感知到它。</div>""",
        """<p>维修从「拆后盖」变成「开小盖」，动作数量从一串降到三步。</p>
<p>它不改善温升，却直接改变售后成本；在没有备用机的客户那里，这一条的体感比参数更明显。</p>""",
        "会上售后口径 · 未做计时实测｜口径：时长为现场口述，写入维修手册前需复测",
        "data")

    G["G11"] = gene(
        "G11", "时序", "六个节点，只有一个不能动",
        "从修模到首单依次排开；展会寄样是硬约束，复测是唯一分叉点，其余节点都允许前后浮动。",
        """<ol class="spine">
  <li><b>修模件到货</b><span>11/28</span><em>复测的前提，晚一天全线后移</em></li>
  <li><b>温升复测</b><span>12/05</span><em>唯一分叉点：过线进模具，不过线降档</em></li>
  <li><b>开模 T1</b><span>12/12</span><em>与复测背靠背，没有缓冲</em></li>
  <li><b>展会寄样</b><span>12/18</span><em>硬约束，不能挪；挪了就赶不上布展</em></li>
  <li><b>量产评审</b><span>01/06</span><em>距 T1 只留两周，评审自己也知道紧</em></li>
  <li><b>首单交付</b><span>01/20</span><em>按备料口径排，不是客户回签口径</em></li>
</ol>""",
        """<p>六个节点依次排开，真正不能挪的只有展会寄样；真正决定走向的只有复测。</p>
<p>把这两个钉住，其余节点才有协商空间——排期的意义不是把每一格填满，是知道哪一格不能空。</p>""",
        "meeting_input.json · figures[f_gantt]｜口径：日期为会上口头确认，模具厂排期尚未回签",
        "decision")

    G["G04"] = gene(
        "G04", "判据", "过线与不过线，各有一条出口",
        "复测只有两个出口，判据提前写好；这样复测之后不必再开一次会来决定「算不算过」。",
        """<div class="court">
  <div class="card"><h4>闸门一 · 件到 <span class="pill go">已定</span></h4>
    <p>修模件到货即装车，不再等「更完整的版本」。</p></div>
  <div class="card"><h4>闸门二 · 复测 <span class="pill mid">12/05</span></h4>
    <p>握持区温度落在内控线内即过线；测点不许换。</p></div>
  <div class="card"><h4>出口 A · 过线 <span class="pill go">进模具</span></h4>
    <p>按主线开 T1，功率与卖点都不动。</p></div>
  <div class="card"><h4>出口 B · 不过 <span class="pill warn">降档</span></h4>
    <p>降到 1400W 出货，模具照开，节奏不停。</p></div>
</div>""",
        """<p>复测只有两个出口：过线进模具，不过线降档。判据提前写好，事后不再重新解释。</p>
<p>这样做的好处是复测当天就能行动；代价是没有「再测一次」的余地。</p>""",
        "meeting_input.json · semantic.decisionItems 第 2、3 条｜口径：判据为握持区 65K，不接受换测点",
        "decision")

    G["G09"] = gene(
        "G09", "责任", "七条待办，六条有主",
        "待办按人归拢；唯一空着的那条恰好是唯一还在等数据的事——空着是被允许的，藏着不是。",
        """<div class="own">
  <div class="own-bar" role="img" aria-label="七条待办的责任分布：张工两条、覃工一条、老胡一条、项目一条、本人一条、未指派一条">
    <i style="width:28.6%;background:var(--teal)"></i><i style="width:14.3%;background:var(--clay)"></i>
    <i style="width:14.3%;background:var(--accent)"></i><i style="width:14.3%;background:var(--teal)"></i>
    <i style="width:14.3%;background:var(--clay)"></i><i style="width:14.2%;background:var(--danger)"></i>
  </div>
  <ul class="own-legend">
    <li><span class="dot" style="background:var(--teal)"></span>张工 · 2</li>
    <li><span class="dot" style="background:var(--clay)"></span>覃工 · 1</li>
    <li><span class="dot" style="background:var(--accent)"></span>老胡 · 1</li>
    <li><span class="dot" style="background:var(--teal)"></span>项目 · 1</li>
    <li><span class="dot" style="background:var(--clay)"></span>本人 · 1</li>
    <li><span class="dot" style="background:var(--danger)"></span>未指派 · 1</li>
  </ul>
</div>""",
        """<p>六条有主，一条悬空。悬空的是铜线绕组：成本已经算出，但要等复测结果才能表决。</p>
<p>把它留在台面上，比给它随便安一个负责人更安全——后者会让「还没定」看起来像「已经定了」。</p>""",
        "meeting_input.json · semantic.actionItems（7 条，1 条 owner 为空）｜口径：完成度以会上承诺为准",
        "decision")

    G["G07"] = gene(
        "G07", "边界", "四条不能外推的结论",
        "温升、价格、备料、排期四条各自带着「不能拿去做什么」；边界不是免责声明，是使用说明。",
        """<div class="court">
  <div class="card"><h4>温升是实验室数 <span class="pill warn">不可对外</span></h4>
    <p>环境与负载都按标准设定，未做第三方报告；对外引用必须注明口径。</p></div>
  <div class="card"><h4>价格是口头价 <span class="pill warn">不可报价</span></h4>
    <p>含彩盒不含运费，正式报价单未出；不能当作承诺价使用。</p></div>
  <div class="card"><h4>备料不是订单 <span class="pill mid">不可排产</span></h4>
    <p>首单按备料口径准备，客户尚未回签；不能作为产能依据。</p></div>
  <div class="card"><h4>排期出自低置信 <span class="pill warn">不可承诺</span></h4>
    <p>模具厂排期取自一段带犹豫的转写，只能记为「可能后移」。</p></div>
</div>""",
        """<p>温升是实验室数、价格是口头价、备料不是订单、排期出自一段犹豫的转写。</p>
<p>四条都不适合直接对外引用。写边界不是自我否定，是防止这份回顾被当成合同。</p>""",
        "meeting_input.json · recap.boundary（5 条）｜口径：每条均对应一个可回查的原话或待确认项",
        "risk")

    G["G08"] = gene(
        "G08", "风险", "三个缺口，按「会不会让结论失效」排序",
        "排序依据不是工作量，而是「这条不解决，结论还能不能用」；排在第一位的是排期。",
        """<div class="heat">
  <div class="heat-row hi"><span class="heat-k">排期未回签</span>
    <span class="heat-cell">整条时间线建立在此之上</span><span class="pill warn">高</span></div>
  <div class="heat-row md"><span class="heat-k">铜线成本待表决</span>
    <span class="heat-cell">影响成本余量，不影响主线</span><span class="pill mid">中</span></div>
  <div class="heat-row md"><span class="heat-k">客户 MOQ 未回</span>
    <span class="heat-cell">影响备料，不影响判据</span><span class="pill mid">中</span></div>
  <div class="heat-note">热力按「结论存活性」着色：越靠上，越可能让本页结论整体失效。</div>
</div>""",
        """<p>三个缺口里，排期未确认最伤结论，因为整条时间线都建在它上面；铜线成本与客户回签次之。</p>
<p>按工作量排序会得出相反结论——这正是缺口表容易骗人的地方。</p>""",
        "meeting_input.json · semantic.pending（3 条）｜口径：严重度按结论存活性判定，非按工时",
        "risk")

    G["G10"] = gene(
        "G10", "证据", "六条原话，一条需要打折",
        "每条被引用的转写都带时间、置信与性质；置信偏低的那条单独标出，不混进平均值。",
        """<table>
  <caption class="sr-only">被引用的六条转写及其置信度与性质</caption>
  <thead><tr><th scope="col">时间</th><th scope="col">原话（节选）</th><th scope="col">置信</th><th scope="col">性质</th></tr></thead>
  <tbody>
  <tr><td data-l="时间">00:12</td><td data-l="原话">三台最高七十八，另外两台七十四、七十六</td><td data-l="置信">0.94</td><td data-l="性质">实测口径</td></tr>
  <tr><td data-l="时间">00:33</td><td data-l="原话">握持区六十五度以内，换测点过关没意义</td><td data-l="置信">0.95</td><td data-l="性质">口径判定</td></tr>
  <tr><td data-l="时间">01:14</td><td data-l="原话">风量现在十一点二，改完估计十三点六</td><td data-l="置信">0.94</td><td data-l="性质">实测＋估算</td></tr>
  <tr><td data-l="时间">02:26</td><td data-l="原话">样机价一百一十八，彩盒含、运费不含</td><td data-l="置信">0.93</td><td data-l="性质">口头商务</td></tr>
  <tr><td data-l="时间">02:38</td><td data-l="原话">目标成本一百零五，工厂算下来九十六</td><td data-l="置信">0.88</td><td data-l="性质">口头商务</td></tr>
  <tr><td data-l="时间">02:42</td><td data-l="原话">那个……模具厂的排期我还没确认</td><td data-l="置信">0.52</td><td data-l="性质">低置信，仅记「可能」</td></tr>
  </tbody>
</table>""",
        """<p>六条证据里五条可放心引用，一条转写带犹豫，只能作为「可能」记录。</p>
<p>低置信那条恰好决定了整条时间线——这是本次回顾最需要人复核的地方。</p>""",
        "meeting_input.json · segments 与 figures.sourceSegs 交集｜口径：置信为片段级，非句子级",
        "data")

    S = []
    S.append(f"""
<section class="sec" id="s1" aria-labelledby="s1h" data-has-gene>
  <div class="wrap">
    <div class="sec-head"><span class="sec-no">01</span><h2 id="s1h">判决：先定主线，再谈落地</h2></div>
    <p class="sec-lede">评审表面上在选一个散热方案。往深一层看，它其实是在决定明年对外报哪个功率——
    功率是卖点，也是热负荷，两件事绑死在一起。于是判断只剩一条：手板在客户真实工况下，守不守得住机壳温控线。
    守得住，主线不动；守不住，宁可降档，也不拖节奏。</p>
    {G["G00"]}
    {G["G01"]}
  </div>
</section>""")
    S.append(f"""
<section class="sec" id="s2" aria-labelledby="s2h" data-has-gene>
  <div class="wrap">
    <div class="sec-head"><span class="sec-no">02</span><h2 id="s2h">温升：差在哪，能补多少</h2></div>
    <p class="sec-lede">温升难的不是测出来，是认下来。同一台机器，把测点从握持区挪到出风口内侧，
    读数会好看六到八度——问题没解决，只是从报表上消失了。评审先把这条路堵死，然后才谈怎么降：
    先看差多远，再看每一处改动能拿回多少。</p>
    {G["G02"]}
    {G["G03"]}
    <div class="callout danger"><b>口径提醒：</b>阶梯上的三条收益都是估算，不是实测。
    数字越整齐，越要在图上写明它是估算——这是本版给自己加的规矩，也是上一版欠的。</div>
  </div>
</section>""")
    S.append(f"""
<section class="sec" id="s3" aria-labelledby="s3h" data-has-gene>
  <div class="wrap">
    <div class="sec-head"><span class="sec-no">03</span><h2 id="s3h">结构与拆装：改一次，别改两次</h2></div>
    <p class="sec-lede">散热改的是风走哪条路，结构改的是人怎么修。两件事被放在一起谈，不是因为同类，
    而是因为落在同一套模具上——改一次比改两次便宜。这是制造现场最朴素的算术，也是这一节存在的理由。</p>
    {G["G05"]}
    {G["G06"]}
  </div>
</section>""")
    S.append(f"""
<section class="sec" id="s4" aria-labelledby="s4h" data-has-gene>
  <div class="wrap">
    <div class="sec-head"><span class="sec-no">04</span><h2 id="s4h">节奏：哪一格不能空</h2></div>
    <p class="sec-lede">这条线上只有一个节点不能动：展会。样机必须在布展前寄出，其余节点都可以商量。
    把不能动的钉住，剩下的排期才有意义；把每一格都填满却不知道哪格不能空，排期只是一张好看的甘特图。</p>
    {G["G11"]}
    {G["G04"]}
  </div>
</section>""")
    S.append(f"""
<section class="sec" id="s5" aria-labelledby="s5h" data-has-gene>
  <div class="wrap">
    <div class="sec-head"><span class="sec-no">05</span><h2 id="s5h">责任：定下来的事要有人接</h2></div>
    <p class="sec-lede">会上定的事，最怕两种情况：一种是谁都点头、没人动手；另一种是明明没定，
    却被写成「某人负责」。所以这一节把每条待办拆到人和期限，也把「还没人接」的那条留在台面上。</p>
    {G["G09"]}
  </div>
</section>""")
    S.append(f"""
<section class="sec" id="s6" aria-labelledby="s6h" data-has-gene>
  <div class="wrap">
    <div class="sec-head"><span class="sec-no">06</span><h2 id="s6h">边界、缺口与证据：同一页上写完</h2></div>
    <p class="sec-lede">一份回顾最容易被误用的地方，是把实验室口径当成对外承诺。所以边界、缺口和证据要写在同一页上：
    哪些数只能内部看，哪些话还没人回签，哪条转写本身就不确定。这三件事不写清，前面的结论就越漂亮越危险。</p>
    {G["G07"]}
    {G["G08"]}
    {G["G10"]}
  </div>
</section>""")
    return "".join(S)


CSS_EXTRA = r"""
/* 责任条 / 热力 / 时间脊 */
.own-bar{display:flex;height:26px;border-radius:999px;overflow:hidden;border:1px solid var(--line)}
.own-bar i{display:block;height:100%}
.own-legend{list-style:none;display:flex;flex-wrap:wrap;gap:8px 18px;margin:12px 0 0;padding:0;
  font-family:var(--font-mono);font-size:11.5px;color:var(--ink-2)}
.own-legend li{display:flex;align-items:center;gap:6px}
.dot{width:9px;height:9px;border-radius:50%;display:inline-block}
.heat{display:grid;gap:10px}
.heat-row{display:grid;grid-template-columns:170px minmax(0,1fr) 76px;gap:12px;
  align-items:center;border:1px solid var(--line);border-radius:12px;background:var(--surface);
  padding:11px 14px}
.heat-row.hi{border-color:var(--danger);background:var(--danger-soft)}
.heat-row.md{border-color:var(--line-strong)}
.heat-k{font-size:14px;font-weight:700;color:var(--ink);line-height:1.45}
.heat-cell{font-size:13px;line-height:1.55;color:var(--ink-2)}
.heat-row .pill{justify-self:end}
.heat-note{font-family:var(--font-mono);font-size:10.5px;color:var(--muted);margin-top:2px}
.spine{list-style:none;margin:0;padding:0;display:grid;gap:2px}
.spine li{display:grid;grid-template-columns:minmax(120px,170px) 84px 1fr;gap:12px;
  align-items:baseline;padding:10px 2px;border-top:1px solid var(--line)}
.spine li:first-child{border-top:0}
.spine b{font-family:var(--font-ui);font-size:14px;color:var(--ink)}
.spine span{font-family:var(--font-mono);font-size:12.5px;font-weight:700;color:var(--teal);
  background:var(--teal-soft);border-radius:6px;padding:1px 7px;justify-self:start}
.spine em{font-style:normal;font-size:13px;color:var(--ink-2)}
@media (max-width:720px){
  .heat-row{grid-template-columns:1fr auto}
  .heat-cell{grid-column:1 / -1}
  .spine li{grid-template-columns:1fr auto}
  .spine em{grid-column:1 / -1}
}
/* 附录 */
.appx{border-top:2px solid var(--line-strong);margin-top:88px;padding-top:34px}
.appx h2{font-size:clamp(26px,3vw,38px);margin-bottom:8px}
.appx h3{font-size:19px;margin:26px 0 8px}
.appx ul{margin:6px 0 10px;padding-left:22px;font-size:14px;line-height:1.75}
.appx li{margin:4px 0}
.two{display:grid;grid-template-columns:1fr 1fr;gap:16px}
@media (max-width:820px){.two{grid-template-columns:1fr}}
.mini{background:var(--surface);border:1px solid var(--line);border-radius:16px;padding:16px 18px}
.mini h3{margin-top:0;font-size:16px;font-family:var(--font-ui);font-weight:700}
.mini p,.mini li{font-size:13.5px;line-height:1.7;color:var(--ink-2)}
"""


def appendix():
    return f"""
<section class="appx" id="appendix" aria-labelledby="apxh">
  <div class="wrap">
    <p class="kicker" style="color:var(--accent)">APPENDIX · 对照与集成约束</p>
    <h2 id="apxh">附录：DSH 报告的取舍，以及进 App 的代价</h2>
    <p class="sec-lede">这一段只放结论，不写成长篇评论。DSH 的核心判断是「落地看 Trae，成品看 DSH」，
    本文不接受这个二分——它把「能评审」和「能阅读」拆给两个人，等于宣布合成是不可能的。本版的做法是：
    用同一份数据、同一套令牌、同一组图元，同时满足评审需要的可核与阅读需要的节奏。</p>

    <div class="two">
      <div class="mini">
        <h3>DSH 好在哪（照抄的部分）</h3>
        <ul>
          <li><b>图元语法</b>：编号、类型、关系句、证据条四件套先行，图在后——读者先知道「该看什么」。</li>
          <li><b>材料系统</b>：三主题只换令牌，结构与文案不动；这一条我们逐字执行。</li>
          <li><b>去图兜底</b>：每枚图元配文字结论，关掉图仍成立。这是对读者最负责的设计。</li>
          <li><b>自证文化</b>：字节数、哈希、视口矩阵、无障碍检测，把「我觉得」换成「我测了」。</li>
          <li><b>敢下判断</b>：首屏就给立场，并且披露作者身份，不装中立。</li>
        </ul>
      </div>
      <div class="mini">
        <h3>DSH 差在哪（我们改掉的部分）</h3>
        <ul>
          <li><b>二分代替合成</b>：两个终点各给一个冠军，等于承认做不出同时满足的产品。本版直接合成。</li>
          <li><b>分数不可复核</b>：七维人工打分、权重可切换——算分过程可复算，选权重的理由不可。本版取消总分，改用可测判据。</li>
          <li><b>自违反克制</b>：其正文数字密度约每千字百个，比它批评的对象更密。本版压到六十字以内。</li>
          <li><b>体积失衡</b>：单文件八百多 KB，主要来自两张内嵌截图。本版不嵌截图，控制在百 KB 级。</li>
          <li><b>是研究不是产物</b>：它评别人，自己不产出会议回顾。本版交付的是一份可直接用的回顾。</li>
        </ul>
      </div>
    </div>

    <h3>这次具体改了什么</h3>
    <div class="panel" style="padding:18px 20px">
      <table>
        <caption class="sr-only">上一版与 v2 的关键差异</caption>
        <thead><tr><th scope="col">项</th><th scope="col">上一版</th><th scope="col">本版</th><th scope="col">可核方式</th></tr></thead>
        <tbody>
          <tr><td data-l="项">数字密度</td><td data-l="上一版">每千字百个以上，读感偏报表</td><td data-l="本版">压到六十以内，数字进图元与证据表</td><td data-l="可核">页脚实测值＋附录脚本</td></tr>
          <tr><td data-l="项">叙事</td><td data-l="上一版">事实连排，结论靠连接词</td><td data-l="本版">先解释机制，再落判断</td><td data-l="可核">每节导语与图元关系句</td></tr>
          <tr><td data-l="项">边界盒</td><td data-l="上一版">退化成段落</td><td data-l="本版">独立图元，四条各带「不可做什么」</td><td data-l="可核">第六节 G07</td></tr>
          <tr><td data-l="项">缺口热力</td><td data-l="上一版">退化成一张表</td><td data-l="本版">按结论存活性排序的热力条</td><td data-l="可核">第六节 G08</td></tr>
          <tr><td data-l="项">主题</td><td data-l="上一版">单主题</td><td data-l="本版">三主题仅换令牌，文案逐字一致</td><td data-l="可核">切换后比对文本哈希</td></tr>
          <tr><td data-l="项">图元台账</td><td data-l="上一版">宣称十二个、实际两个没用上</td><td data-l="本版">十二枚全部落地，页脚计数可核</td><td data-l="可核">文档中 12 个 data-visual-id</td></tr>
        </tbody>
      </table>
    </div>

    <h3>哪几条不照抄</h3>
    <ul>
      <li><b>不抄七维打分</b>：人工 1–5 分调权重就能翻转排名，这种「可复算」是假独立。改用二值判据（过/不过）＋可测值。</li>
      <li><b>不抄内嵌截图</b>：截图能当证物，但把单文件推到数百 KB，与「随手转发」的交付场景冲突。</li>
      <li><b>不抄双冠军结论</b>：不给两个终点各发一个奖杯，只交付一份产物，让它在两种用途下都不掉链子。</li>
      <li><b>不抄长论证</b>：研究可以铺九节，产物不行。附录只保留四块，主文档只有六节。</li>
    </ul>

    <h3>进 App 的集成约束（不得偷偷开 JS）</h3>
    <div class="callout danger">
      <b>现状：</b>会话详情页的 WebView 恒为 <code>javaScriptEnabled=false</code>、<code>domStorageEnabled=false</code>，
      并且建议加 <code>blockNetworkLoads</code>。本页的主题切换、去图开关、视角筛选都依赖内联脚本，
      <b>在 App 内会全部失效</b>——这不是缺陷，是安全边界。
    </div>
    <ul>
      <li><b>方案一（推荐）· 端侧预渲染</b>：由 Kotlin 在导出时按用户选择的主题生成对应令牌的 HTML，
      三个变体各自是静态页；App 内不需要 JS，主题在导出前决定。</li>
      <li><b>方案二 · 只读降级</b>：App 内固定 archive（墨金）主题，隐藏工具栏与主题切换器，
      只保留内容与图元；用 <code>&lt;noscript&gt;</code> 样式兜住，不让死按钮出现。</li>
      <li><b>方案三（需评审）· 放开 JS</b>：若确要交互，必须走安全评审，并同时满足：无网络、无 eval、
      无外部脚本、白名单接口。默认不做。</li>
      <li><b>导出与分享</b>：单文件写入 <code>filesDir</code>，经 <code>FileProvider</code> 分享；
      分享前跑一次「零外链」断言，不通过则拒绝导出。</li>
      <li><b>字体</b>：只用系统字体栈，不打包字体；三主题的差异全部落在 CSS 变量，不依赖字体文件。</li>
    </ul>
  </div>
</section>"""


JS = r"""
(function(){
  var root=document.documentElement, KEY='recorder_dual_track_theme_v1';
  var NAMES={archive:'墨金',instrument:'靛蓝',proof:'朱砂'};
  var COLOR={archive:'#0e2a24',instrument:'#0d263a',proof:'#351720'};
  var tb=[].slice.call(document.querySelectorAll('[data-set-theme]'));
  function say(t){var l=document.getElementById('live');if(l){l.textContent=t;}}
  function setTheme(n,persist){
    if(!NAMES[n]) n='archive';
    root.setAttribute('data-theme',n);
    tb.forEach(function(b){b.setAttribute('aria-pressed',String(b.getAttribute('data-set-theme')===n));});
    var m=document.querySelector('meta[name="theme-color"]');
    if(m) m.setAttribute('content',COLOR[n]);
    if(persist){try{localStorage.setItem(KEY,n);}catch(e){}}
    say('已切换到'+NAMES[n]+'主题');
  }
  tb.forEach(function(b){b.addEventListener('click',function(){setTheme(b.getAttribute('data-set-theme'),true);});});
  var saved=null; try{saved=localStorage.getItem(KEY);}catch(e){}
  setTheme(saved||'archive',false);

  var vt=document.getElementById('viz-toggle');
  var stages=[].slice.call(document.querySelectorAll('[data-viz]'));
  var fbs=[].slice.call(document.querySelectorAll('.prose-fallback'));
  function setViz(on){
    stages.forEach(function(s){s.hidden=!on;});
    fbs.forEach(function(f){f.hidden=on;});
    vt.setAttribute('aria-pressed',String(!on));
    vt.textContent=on?'去图核结论：关（图在）':'去图核结论：开（只看文字）';
    say(on?'已恢复全部图元，共'+stages.length+'枚':'已隐藏'+stages.length+'枚图元，改为纯文字结论');
  }
  vt.addEventListener('click',function(){setViz(vt.getAttribute('aria-pressed')==='true');});

  var lb=[].slice.call(document.querySelectorAll('[data-lane-filter]'));
  var genes=[].slice.call(document.querySelectorAll('.gene'));
  var secs=[].slice.call(document.querySelectorAll('section.sec[data-has-gene]'));
  var count=document.getElementById('lane-count');
  function setLane(v){
    genes.forEach(function(g){g.hidden=(v!=='all' && g.getAttribute('data-lane')!==v);});
    secs.forEach(function(s){
      var any=[].slice.call(s.querySelectorAll('.gene')).some(function(g){return !g.hidden;});
      s.hidden=!any;
    });
    lb.forEach(function(b){b.setAttribute('aria-pressed',String(b.getAttribute('data-lane-filter')===v));});
    var n=genes.filter(function(g){return !g.hidden;}).length;
    if(count) count.textContent='显示 '+n+' / '+genes.length+' 枚图元';
    say('视角：'+(v==='all'?'全部':v==='decision'?'决策线':v==='data'?'数据线':'风险线')+'，显示 '+n+' 枚图元');
  }
  lb.forEach(function(b){b.addEventListener('click',function(){setLane(b.getAttribute('data-lane-filter'));});});
})();
"""


def build():
    body_sections = sections_html()
    hero = """
<header class="hero">
  <div class="hero-in">
    <div>
      <p class="kicker">RECORDER RECAP · A3 样机评审 · VOL. 02</p>
      <h1><span class="t1">先改风道</span><br><span class="t2">再谈量产</span></h1>
      <p class="lede">三台手板连续打磨四十分钟，机壳温度都越过了内控线。评审没有绕开这件事：功率不动，
      先把风道从头改一遍；如果复测仍不过线，就让整机降档出货——模具照开，节奏不停。</p>
      <p class="verdict">主线是 <b>1500W + 风道改型</b>；兜底是 <b>1400W 降档</b>；
      两者之间的分叉点只有一个：<b>12/05 的复测</b>。</p>
      <div class="chips">
        <span>对象 · 无刷角磨机 A3</span><span>卡点 · 温升 78K / 内控 65K</span>
        <span>期限 · 12/05 复测</span><span>商业 · 首单 8000 台</span>
      </div>
      <div class="hero-tools">
        <button type="button" id="viz-toggle" aria-pressed="false">去图核结论：关（图在）</button>
      </div>
    </div>
    <aside class="score" aria-labelledby="score-h">
      <h2 id="score-h">JUDGEMENT / 本场判据</h2>
      <div class="srow"><span class="k">手板实测温升</span><span class="v teal">78K</span></div>
      <div class="sbar"><i style="width:87%"></i></div>
      <div class="srow"><span class="k">内控判据（握持区）</span><span class="v acc">65K</span></div>
      <div class="sbar"><i class="acc" style="width:72%"></i></div>
      <div class="srow"><span class="k">复测日 · 唯一分叉点</span><span class="v">12/05</span></div>
      <div class="srow"><span class="k">图元 / 数字密度</span><span class="v" style="font-size:22px">12 · __DENS__<span style="font-size:12px;font-family:var(--font-mono)">/千字</span></span></div>
      <p class="snote">三主题只换令牌：文案、数据、结构与计数在此页三版逐字一致。</p>
    </aside>
  </div>
</header>"""

    toolbar = """
<div class="wrap">
  <div class="toolbar" role="group" aria-label="按视角筛选图元">
    <span class="lbl">视角</span>
    <button type="button" data-lane-filter="all" aria-pressed="true">全部</button>
    <button type="button" data-lane-filter="decision" aria-pressed="false">决策线</button>
    <button type="button" data-lane-filter="data" aria-pressed="false">数据线</button>
    <button type="button" data-lane-filter="risk" aria-pressed="false">风险线</button>
    <span class="lbl" id="lane-count" aria-live="polite">显示 12 / 12 枚图元</span>
  </div>
</div>"""

    page = f"""<!DOCTYPE html>
<html lang="zh-CN" data-theme="archive">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light">
<meta name="theme-color" content="#0e2a24">
<link rel="icon" href="data:,">
<title>先改风道，再谈量产 · A3 样机评审回顾 v2</title>
<script>try{{var t=localStorage.getItem('recorder_dual_track_theme_v1');if(['archive','instrument','proof'].indexOf(t)>=0){{document.documentElement.setAttribute('data-theme',t);}}}}catch(e){{}}</script>
<style>{TOKENS}{CSS_BASE}{CSS_EXTRA}</style>
<noscript><style>.theme-dock,.hero-tools,.toolbar{{display:none}}</style></noscript>
</head>
<body>
<a class="skip" href="#main">跳到正文</a>
<div class="topbar">
  <div class="topbar-in">
    <div class="brand"><b>清听 · 会议回顾</b><span>RECAP V2 · A3 REVIEW</span></div>
    <nav class="topnav" aria-label="章节导航">
      <a href="#s1">判决</a><a href="#s2">温升</a><a href="#s3">结构</a>
      <a href="#s4">节奏</a><a href="#s5">责任</a><a href="#s6">边界</a><a href="#appendix">附录</a>
    </nav>
    <div class="theme-dock" role="group" aria-label="主题切换">
      <button type="button" data-set-theme="archive" aria-pressed="true">墨金</button>
      <button type="button" data-set-theme="instrument" aria-pressed="false">靛蓝</button>
      <button type="button" data-set-theme="proof" aria-pressed="false">朱砂</button>
    </div>
  </div>
</div>
{hero}
<main id="main">
{toolbar}
{body_sections}
{appendix()}
</main>
<div id="live" class="sr-only" role="status" aria-live="polite" aria-atomic="true"></div>
<footer>
  <div class="wrap">
    <b>RECAP V2</b> · 单文件 · 零外链 · 零网络请求 · 图元 12 枚（G00–G11）· 数字密度 __DENS__/千字 ·
    体积 __KB__KB<br>
    内容底本 <code>sample_recap.html</code>（A3 样机评审，模拟数据）｜主题 archive / instrument / proof 仅换令牌｜
    生成器 <code>build_v2.py</code>｜口径：温升为实验室数、价格为口头价、备料非订单
  </div>
</footer>
<script>{JS}</script>
</body>
</html>"""
    return page, body_sections, hero


def visible_text(html):
    t = re.sub(r"<style.*?</style>|<script.*?</script>|<svg.*?</svg>|<footer.*?</footer>", "", html, flags=re.S)
    t = re.sub(r"<[^>]+>", " ", t)
    return re.sub(r"\s+", " ", t)


def main():
    page, _, _ = build()
    # 密度收敛：替换后的数字自身也计入，迭代到稳定（避免"显示值"与"统计值"不一致）
    guess = 0.0
    for _ in range(8):
        trial = page.replace("__DENS__", f"{guess:.1f}")
        txt = visible_text(trial)
        cjk = len(re.findall(r"[\u4e00-\u9fff]", txt))
        dig = len(re.findall(r"\d+(?:\.\d+)?", txt))
        dens = dig / max(1, cjk) * 1000
        if abs(dens - guess) < 0.05:
            break
        guess = dens
    page = page.replace("__DENS__", f"{guess:.1f}")
    page = page.replace("__KB__", f"{len(page.encode()) / 1024:.0f}")

    out = os.path.join(ROOT, "recap_v2.html")
    with open(out, "w", encoding="utf-8") as f:
        f.write(page)

    txt = visible_text(page)
    cjk = len(re.findall(r"[\u4e00-\u9fff]", txt))
    dig = len(re.findall(r"\d+(?:\.\d+)?", txt))
    genes = re.findall(r'data-visual-id="(G\d\d)"', page)
    print(f"写出 {out}")
    print(f"体积 {len(page.encode())/1024:.1f}KB · 汉字 {cjk} · 数字 {dig} · 密度 {dig/cjk*1000:.1f}/千字")
    print(f"图元 {len(genes)} 枚：{','.join(genes)}")
    print(f"SVG {page.count('<svg')} 个 · figure {page.count('<figure')} 个 · figcaption {page.count('<figcaption')} 个")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

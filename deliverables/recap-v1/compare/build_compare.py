#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
对比分析稿构建器 · compare/compare.html
=====================================
对象：本方案回顾产物（sample_recap / dossier）vs 五份微信 AI 录音笔产物。
方法：机器可测的指标（字数、密度、图注、属性、事件监听）→ 三元判断（成长/优点/缺点）
      → 用一套「图元基因」承载分析，基因本身在本页被实际调用。

约束：单文件、零外链、零 JS；产物按同一套硬门禁自检。
"""

import html as H
import os
import re

ROOT = os.path.dirname(os.path.abspath(__file__))

# ============================================================ 实测数据

# 五份范本 + 本原型（同一脚本统计：汉字数、段落、段均、图注、注均、数字/千字、判断词/千字、SVG、监听）
DOCS = [
    # name, 汉字, 段数, 段均, 图注, 注均, 数字/千字, 判断词/千字, svg, listener
    ("多功能园林机与新品评审纪要", 3407, 19, 90, 10, 28, 29.9, 0.3, 13, 18),
    ("旋耕机样机评审：早出样，渲染先行", 1948, 27, 57, 9, 34, 31.3, 1.5, 10, 12),
    ("方案二定主线，二、三款并行修改", 2536, 13, 104, 0, 0, 7.5, 1.6, 9, 16),
    ("锂电项目饭桌谈判：价格拉锯与合作规矩", 3062, 38, 45, 6, 29, 37.6, 1.6, 7, 13),
    ("客户到访纪要：带屏充电器与全极耳电芯", 2442, 16, 49, 9, 23, 45.0, 0.0, 6, 12),
]
OURS = dict(name="本原型 · sample_recap", han=3067, paras=24, pavg=63, caps=9, cavg=32,
            numdens=103.7, cuedens=3.6, svg=9, listener=0, kb=49, body=1510)
RULE = dict(name="规则版（抽两层）", han=1180, paras=14, pavg=52, caps=0, cavg=0,
            numdens=61.0, cuedens=2.1, svg=0, listener=0, kb=18, body=610)

# 图元基因：编号 / 名称 / 语义角色 / 数据来源 / 使用规则 / 反模式
GENES = [
    ("G01", "定调断言", "framing", "hero.conclusion（编辑层）",
     "必须是判断句，含取舍与代价；一页只能有一条，放首屏第一眼",
     "把摘要当结论（「本次会议讨论了…」）；或写两条互相打架的结论"),
    ("G02", "量级条", "evidence", "同量纲数组（字数/条数/张数）",
     "只比同一单位；必须标样本区间，让读者知道「高」是相对谁",
     "拿不同量纲混排（图数 vs 金额）；不标区间只标数值"),
    ("G03", "密度条", "evidence", "分词计数 / 千字归一",
     "密度类指标必须归一化后再比，并给出参照区间；离群要单独说明",
     "用总量代替密度（长文天然数字多）；把离群当优点"),
    ("G04", "取舍矩阵", "contrast", "行=对象，列=维度，格=判断",
     "维度不超过 6；每格给「结论词 + 一句理由」，不给裸打分",
     "整表打 3/4/5 分却不写理由；维度里混入不可比项"),
    ("G05", "判据闸门", "stage", "阶段 + 过闸判据 + 未达标注",
     "每个闸必须写明「过线的可测条件」；未过线的阶段虚线且标注",
     "只画箭头不写判据；把未来态画成已达成"),
    ("G06", "证据底账", "provenance", "seg_id / 文件行号 / 命令",
     "一行一证；低置信或口头数字单独标；不得只写「见原文」",
     "用「相关材料」笼统指代；证据与结论对不上号"),
    ("G07", "边界盒", "limit", "不可外推项 + 原因",
     "只写「本产物不能证明什么」，不写免责套话；每条要给原因",
     "把边界写成法律声明；或用边界稀释责任"),
    ("G08", "缺口热力", "risk", "缺口 × 严重度（高/中/低）",
     "严重度按「会不会让结论失效」判，不按工作量判；高必须给处置人",
     "所有缺口都标「中」；缺口写成待办清单"),
    ("G09", "拍板卡", "decision", "问题 + 选项 + 建议 + 代价",
     "每张卡必须有「不拍会怎样」；建议要敢给，不许「视情况而定」",
     "只列选项不给建议；把技术选型包装成业务决策"),
    ("G10", "可核条", "provenance", "文件 · 行 · 命令",
     "放在每个论断块尾部，读者不必翻目录就能复核",
     "放在文末统一列出（读者已经走丢）；写「详见附件」"),
    ("G11", "反模式对照", "contrast", "正例图 + 反例图并置",
     "必须同数据、同尺寸并置，否则读者看不出差异",
     "只描述反模式不给图；两张图数据不同无法对照"),
    ("G12", "基因卡", "catalog", "基因定义（名称/角色/来源/规则/反模式）",
     "一卡一基因；规则写成可执行句，反模式写成会被误用的具体写法",
     "把基因卡当图例装饰；定义里只有形容词没有判据"),
]

# 六维对照（范本 vs 我们）——判断，非测量
MATRIX = [
    ("叙事推进", "强：事实 + 判断 + 因果，一段一拍", "中：事实密、判断靠定理式短句", "warn",
     "数字密度 104/千字 vs 范本 7.5–45"),
    ("证据可回查", "有：每图带原话出处，但无底账表", "强：26 条证据底账 + 置信 + 性质", "ok",
     "范本 0/5 有证据表；本原型 1/1"),
    ("图型丰富度", "6–13 图 / 3–4 类，无选型规则", "9 图 / 6 类 + 选型规则 + 降级链", "ok",
     "范本合计 45 图 4 类；本原型 6 类"),
    ("交互", "5/5 带 JS（12–18 监听）", "0：WebView 恒关 JS", "bad",
     "范本 addEventListener 12–18；本原型 0"),
    ("数据真实性", "5 场真实会议，人工精修", "1 场模拟会议，人写文案", "bad",
     "simulated:true；范本为真实录音产物"),
    ("可回归", "0 项断言", "8 项门禁 + 3 个负向实验", "ok",
     "范本无门禁；本原型 100/100"),
]

# 成长对照
GROWTH = [
    ("证据链", "每图带 source 属性（5/5）", "每图 4 属性 + 26 条底账，seg 反查", "✓ 反超", "sample_recap.html"),
    ("图型链", "3–4 类图，靠人挑", "6 类图 + 选型规则 + 4 条降级", "✓ 反超", "spec.html §4"),
    ("门禁链", "无", "8 项断言，6 项否决制", "✓ 新增", "recap_gen.py run_gate()"),
    ("分层", "无（人全包）", "16 环节分规则/模型/人", "✓ 新增", "review/dossier.html PART 3"),
    ("正文体量", "784–1704 字", "1510 字（区间内）", "＝ 持平", "统计见 §8"),
    ("判断句密度", "0.0–1.6 /千字", "3.6 /千字", "△ 过量", "统计见 §8"),
    ("数字密度", "7.5–45 /千字", "103.7 /千字", "✗ 过密", "统计见 §8"),
    ("交互", "12–18 处监听", "0", "✗ 缺失", "WebView js=false"),
]

# 缺点（影响度 3 高 / 2 中 / 1 低）——判断
FLAWS = [
    ("数字过密", 3, "103.7/千字，是范本上限的 2.3 倍；读起来像报表", "统计 §8"),
    ("解说腔", 3, "判断/因果词 3.6/千字，范本 ≤1.6；段落在「解释」而不是「陈述」", "统计 §8"),
    ("只有一场模拟数据", 3, "5 场真实 vs 1 场模拟；结论只对管线成立，不对场景成立", "meeting_input.json:3"),
    ("结构图是示意", 2, "坐标人工给，非真实零件关系；范本结构图是人按图纸画的", "FigureSpec.structure"),
    ("零交互", 2, "范本靠拖拽讲机构运动，我们只能静态", "WebView 策略"),
    ("缺社交语用维度", 2, "范本 5 有「饭桌规矩/人情」节，我们只有决议/待办/问题三线", "SemanticEngine.Out"),
]

DECISIONS = [
    dict(id="E1", q="「基因」要不要进 FigureSpec？",
         a="加 gene 字段（枚举），渲染时强制校验基因与图型匹配",
         b="只写在文档里，代码不管",
         pick="A",
         why="基因是「这张图为什么存在」的记录。不进代码，三个月后没人记得为什么这张图不能画成实条。",
         cost="不做 → 图型随人漂移，反模式复发",
         owner="产品 + 开发"),
    dict(id="E2", q="数字密度要不要设上限？",
         a="设 60/千字 软上限，超了自动把部分数字移进证据表",
         b="不限，密度高就是信息量大",
         pick="A",
         why="104 已经是报表读数。范本上限 45，我们参考 60——比范本宽，但能挡住「每句三个数」。",
         cost="不做 → 回顾继续像对账单，商务读者不读完",
         owner="产品"),
    dict(id="E3", q="要不要做「叙事弧」模型？",
         a="引入端侧模型重写段落：事实→判断→代价三拍",
         b="保持现在的「事实堆叠 + 短判断」",
         pick="A（P4 阶段）",
         why="这是与范本最大的差距，且规则层做不到——不是排版问题，是句子结构问题。",
         cost="不做 → 永远停在「可审计但不好读」",
         owner="泡哥"),
    dict(id="E4", q="真实语料从哪来？",
         a="拿 3 场真实会议补进 baseline，做第二套回归",
         b="继续用模拟数据",
         pick="A",
         why="现在所有「像范本」的结论都建立在一场人写的模拟会议上。补真实语料前，本文的成长结论只能算管线级。",
         cost="不做 → 上线后第一次遇到真实脏数据就翻车",
         owner="测试 + 产品"),
]


def esc(s):
    return H.escape(str(s), quote=True)


# ============================================================ SVG

def svg_open(w, h, label):
    return (f'<svg viewBox="0 0 {w} {h}" role="img" aria-label="{esc(label)}" '
            f'preserveAspectRatio="xMidYMid meet">')


def svg_bars(rows, unit, mn, mx, label, target=None, dec=1):
    """rows: [(label, value, tone)]"""
    W, left, right, top, rowh = 700, 236, 62, 26, 33
    plot = W - left - right
    H = top + rowh * len(rows) + 26

    def x(v):
        return left + (v - mn) / (mx - mn) * plot

    out = [svg_open(W, H, label)]
    for i in range(5):
        gx = left + plot * i / 4
        out.append(f'<line x1="{gx:.1f}" y1="{top - 6}" x2="{gx:.1f}" y2="{H - 24}" stroke="var(--line)" stroke-width="1"/>')
    out.append(f'<line x1="{left}" y1="{H - 24}" x2="{left + plot}" y2="{H - 24}" stroke="var(--line2)" stroke-width="1"/>')
    fill = {"strong": "var(--accent)", "accent": "var(--accent-fill)",
            "muted": "var(--bar-muted)", "warn": "var(--warn)"}
    for i, (lab, v, tone) in enumerate(rows):
        y = top + i * rowh + 5
        w = max(3.0, x(v) - left)
        out.append(f'<rect x="{left}" y="{y}" width="{w:.1f}" height="21" rx="4" fill="{fill[tone]}"/>')
        out.append(f'<text x="12" y="{y + 15}" font-size="12.5" fill="var(--ink)">{esc(lab)}</text>')
        txt = f"{v:.{dec}f}" if dec else f"{v:g}"
        out.append(f'<text x="{left + w + 9:.1f}" y="{y + 15}" font-size="12.5" font-weight="700" '
                   f'fill="var(--ink)">{esc(txt)}{esc(unit)}</text>')
    if target:
        tx = x(target[0])
        out.append(f'<line x1="{tx:.1f}" y1="{top - 8}" x2="{tx:.1f}" y2="{H - 24}" stroke="var(--accent)" '
                   f'stroke-width="1.3" stroke-dasharray="5 3"/>')
        out.append(f'<text x="{tx:.1f}" y="{top - 12}" text-anchor="middle" font-size="10.5" '
                   f'fill="var(--accent)">{esc(target[1])}</text>')
    out.append("</svg>")
    return "".join(out)


def svg_gates(nodes, label):
    """nodes: [(id, title, sub, tone)] tone ∈ done/now/todo/notyet"""
    W, H = 700, 178
    n = len(nodes)
    bw, gap = 148, 14
    x0 = (W - (bw * n + gap * (n - 1))) / 2
    out = [svg_open(W, H, label)]
    out.append('<defs><marker id="ag" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" '
               'orient="auto"><path d="M0,0 L10,5 L0,10 z" fill="var(--line2)"/></marker></defs>')
    for i in range(n - 1):
        sx = x0 + i * (bw + gap) + bw
        out.append(f'<line x1="{sx + 2:.1f}" y1="60" x2="{sx + gap - 3:.1f}" y2="60" stroke="var(--line2)" '
                   f'stroke-width="1.6" marker-end="url(#ag)"/>')
    style = {"done": ("var(--accent)", "var(--accent)"), "now": ("var(--accent-soft)", "var(--accent)"),
             "todo": ("var(--paper)", "var(--line2)"), "notyet": ("var(--warn-soft)", "var(--warn)")}
    for i, (nid, title, sub, t) in enumerate(nodes):
        bx = x0 + i * (bw + gap)
        fill, stroke = style[t]
        dash = ' stroke-dasharray="5 4"' if t == "notyet" else ""
        out.append(f'<rect x="{bx:.1f}" y="30" width="{bw}" height="60" rx="9" fill="{fill}" '
                   f'stroke="{stroke}" stroke-width="1.5"{dash}/>')
        out.append(f'<text x="{bx + bw / 2:.1f}" y="50" text-anchor="middle" font-size="11.5" font-weight="700" '
                   f'fill="{"#fff" if t == "done" else "var(--ink)"}">{esc(nid)}</text>')
        out.append(f'<text x="{bx + bw / 2:.1f}" y="67" text-anchor="middle" font-size="12" '
                   f'fill="{"#fff" if t == "done" else "var(--ink)"}">{esc(title)}</text>')
        out.append(f'<text x="{bx + bw / 2:.1f}" y="81" text-anchor="middle" font-size="9.5" '
                   f'fill="{"rgba(255,255,255,.85)" if t == "done" else "var(--muted)"}">{esc(sub)}</text>')
        out.append(f'<text x="{bx + bw / 2:.1f}" y="112" text-anchor="middle" font-size="9.5" '
                   f'fill="var(--muted)">{esc(GATE_NOTE[i])}</text>')
        out.append(f'<text x="{bx + bw / 2:.1f}" y="126" text-anchor="middle" font-size="9.5" '
                   f'fill="var(--muted)">{esc(GATE_NOTE2[i])}</text>')
    out.append("</svg>")
    return "".join(out)


GATE_NOTE = ["已交付：规格 + 原型", "26 条证据 · 9 图", "8 项断言全绿", "范本叙事未达"]
GATE_NOTE2 = ["＋审查稿", "门禁 100/100", "3 个负向实验", "缺模型重写"]


def svg_anti(label):
    """反模式对照：同数据、同尺寸、同基线，只有「目标」的画法不同"""
    W, H = 700, 224
    sc = 2.6          # 每 K 的像素
    out = [svg_open(W, H, label)]
    # ---- 左：反模式 ----
    out.append('<text x="16" y="22" font-size="11.5" font-weight="700" fill="var(--warn)">反模式 · 目标值画成实条</text>')
    out.append('<line x1="76" y1="164" x2="330" y2="164" stroke="var(--line2)" stroke-width="1"/>')
    for lab, v, y, op, fill in [("样机 1", 78, 82, 1, "var(--warn)"), ("内控线", 65, 122, .45, "var(--warn)")]:
        out.append(f'<text x="16" y="{y + 17}" font-size="11" fill="var(--muted)">{esc(lab)}</text>')
        out.append(f'<rect x="76" y="{y}" width="{v * sc:.1f}" height="24" rx="4" fill="{fill}" opacity="{op}"/>')
        out.append(f'<text x="{76 + v * sc + 7:.1f}" y="{y + 17}" font-size="11.5" font-weight="700" fill="var(--ink)">{v}K</text>')
    out.append('<text x="76" y="192" font-size="10.5" fill="var(--warn)">红线被画成一根「65 的量」，读者会以为 78 只超了一点点</text>')
    out.append('<text x="76" y="210" font-size="10.5" fill="var(--muted)">违反 G02 使用规则：不同语义的东西不能同轴比长度</text>')
    out.append('<line x1="350" y1="14" x2="350" y2="216" stroke="var(--line)" stroke-width="1"/>')
    # ---- 右：正例 ----
    out.append('<text x="368" y="22" font-size="11.5" font-weight="700" fill="var(--accent)">正例 · 参考线 + 单条数据</text>')
    out.append('<line x1="426" y1="164" x2="680" y2="164" stroke="var(--line2)" stroke-width="1"/>')
    out.append('<text x="368" y="99" font-size="11" fill="var(--muted)">样机 1</text>')
    out.append(f'<rect x="426" y="82" width="{78 * sc:.1f}" height="24" rx="4" fill="var(--accent-fill)"/>')
    out.append(f'<text x="{426 + 78 * sc + 7:.1f}" y="99" font-size="11.5" font-weight="700" fill="var(--ink)">78K</text>')
    tx = 426 + 65 * sc
    out.append(f'<line x1="{tx:.1f}" y1="46" x2="{tx:.1f}" y2="164" stroke="var(--accent)" '
               f'stroke-width="1.4" stroke-dasharray="5 3"/>')
    out.append(f'<text x="{tx:.1f}" y="40" text-anchor="middle" font-size="10.5" fill="var(--accent)">内控 65K</text>')
    out.append('<text x="426" y="192" font-size="10.5" fill="var(--accent)">判据不占长度，只划一条线；超线 13K 一眼可辨</text>')
    out.append('<text x="426" y="210" font-size="10.5" fill="var(--muted)">本原型 <tspan font-family="monospace">f_temp</tspan> 用的就是这一版</text>')
    out.append("</svg>")
    return "".join(out)


# ============================================================ HTML 组件

def gene(gid, extra=""):
    g = next(x for x in GENES if x[0] == gid)
    return (f'<div class="gene"><span class="gid">{g[0]}</span>'
            f'<span class="gname">{esc(g[1])}</span>'
            f'<span class="grole">{esc(g[2])}</span>{extra}</div>')


def fig(fid, gid, title, relation, source, body, caption):
    return (f'<figure data-gene="{gid}" data-visual-id="{esc(fid)}" data-visual-title="{esc(title)}" '
            f'data-visual-relation="{esc(relation)}" data-visual-source="{esc(source)}">'
            f'{gene(gid)}<div class="fscroll">{body}</div>'
            f'<figcaption>{caption}</figcaption></figure>')


def audit(*lines):
    return ('<div class="audit">' + "".join(
        f'<div class="al"><span class="ai">可核</span><span>{x}</span></div>' for x in lines) + "</div>")


def note(t, lb="判断"):
    return f'<div class="note"><span class="nlab">{lb}</span>{t}</div>'


def risk(t, lb="风险"):
    return f'<div class="risk"><span class="nlab">{lb}</span>{t}</div>'


def mod(idx, title, body):
    return f'<section class="mod"><h3><span class="idx">{idx:02d}</span>{title}</h3>{body}</section>'


def table(headers, rows, cls=""):
    th = "".join(f"<th>{h}</th>" for h in headers)
    body = "".join(f"<tr>{''.join(r) if isinstance(r, list) else r}</tr>" for r in rows)
    return (f'<div class="tscroll"><table class="{cls}"><thead><tr>{th}</tr></thead>'
            f'<tbody>{body}</tbody></table></div>')


def td(*vals):
    return [v if v.startswith("<") else f"<td>{v}</td>" for v in vals]


CSS = r"""
:root{
  --bg:#f2f4f3; --paper:#fff; --paper2:#f6f8f7; --ink:#1f2a28; --muted:#63736e;
  --line:#e2e8e5; --line2:#c3cec9; --accent:#0d7d70; --accent-fill:#17b8a6;
  --accent-soft:rgba(23,184,166,.10); --bar-muted:#c2cdc9;
  --warn:#b3391f; --warn-soft:rgba(179,57,31,.075); --ok:#17795c; --blue:#2f6fa8;
  --radius:14px; color-scheme:light dark;
}
@media (prefers-color-scheme:dark){
  :root{--bg:#141a18;--paper:#1d2422;--paper2:#232b28;--ink:#e6ecea;--muted:#97a5a0;
        --line:#2b3431;--line2:#3a4643;--accent:#4fd1c0;--accent-fill:#2bb9a8;
        --accent-soft:rgba(43,185,168,.14);--bar-muted:#48534f;
        --warn:#ef8a70;--warn-soft:rgba(239,138,112,.12);--ok:#55c79b;--blue:#7fb4e0;}
}
*{box-sizing:border-box}
html,body{margin:0;background:var(--bg);color:var(--ink)}
body{font-family:-apple-system,"PingFang SC","Noto Sans SC","Microsoft YaHei","Segoe UI",sans-serif;
     font-size:15px;line-height:1.74;-webkit-font-smoothing:antialiased;overflow-wrap:break-word}
.wrap{max-width:900px;margin:0 auto;padding:30px 18px 70px}
p{margin:0 0 10px}
b,strong{font-weight:700}
code{font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:.88em;
     background:var(--paper2);border:1px solid var(--line);border-radius:5px;padding:0 4px}
pre{background:var(--paper2);border:1px solid var(--line);border-radius:9px;padding:12px 14px;
    overflow-x:auto;font-size:12.5px;line-height:1.66;margin:10px 0 12px}
pre code{background:none;border:0;padding:0}
ul,ol{margin:0 0 10px;padding-left:20px}
li{margin:2px 0}
.kicker{font-size:11.5px;font-weight:700;letter-spacing:.15em;color:var(--accent);margin:0 0 10px}
h1{font-size:27px;line-height:1.33;margin:0 0 12px;letter-spacing:-.3px}
.lede{color:var(--muted);font-size:14.5px;margin:0 0 15px}
.chips{display:flex;flex-wrap:wrap;gap:8px;margin:0 0 16px}
.chip{display:inline-flex;align-items:center;gap:7px;border:1px solid var(--line);background:var(--paper);
      border-radius:999px;padding:5px 12px;font-size:12.5px}
.chip::before{content:"";width:7px;height:7px;border-radius:2px;background:var(--accent-fill)}
.concl{border:1px solid var(--accent);border-left-width:4px;background:var(--accent-soft);
       border-radius:10px;padding:14px 17px}
.concl .lb{font-size:10.5px;font-weight:700;letter-spacing:.18em;color:var(--accent);display:block;margin-bottom:6px}
.concl p{margin:0;font-size:15.5px;font-weight:700;line-height:1.64}
nav.toc{display:flex;flex-wrap:wrap;gap:7px 15px;margin:20px 0 0;padding:12px 2px 0;
        border-top:1px solid var(--line);font-size:12.5px}
nav.toc a{color:var(--muted);text-decoration:none;border-bottom:1px dotted var(--line2)}
nav.toc a:hover{color:var(--accent);border-color:var(--accent)}
.part{margin:40px 0 6px}
.phead{display:flex;align-items:baseline;gap:11px;padding-bottom:8px;
       border-bottom:2px solid var(--line2);margin-bottom:6px}
.pn{font-size:11.5px;font-weight:700;letter-spacing:.16em;color:var(--accent);white-space:nowrap}
.phead h2{font-size:19.5px;margin:0;font-weight:700;line-height:1.35}
.pintro{color:var(--muted);font-size:13.5px;margin:8px 0 14px}
.mod{background:var(--paper);border:1px solid var(--line);border-radius:var(--radius);
     padding:19px 21px 16px;margin:0 0 14px}
.mod h3{font-size:17px;margin:0 0 11px;font-weight:700;display:flex;line-height:1.45}
.idx{flex:0 0 auto;min-width:25px;height:23px;border-radius:7px;background:var(--accent-soft);color:var(--accent);
     font-size:12px;font-weight:700;display:inline-flex;align-items:center;justify-content:center;
     margin-right:10px;padding:0 5px}
.mod p:last-child{margin-bottom:0}
figure{margin:16px 0 4px}
figcaption{font-size:12.5px;color:var(--muted);margin-top:9px;line-height:1.62}
svg{width:100%;height:auto;display:block;font-family:inherit}
.gene{display:flex;align-items:center;gap:7px;margin:0 0 8px;font-size:10.5px;line-height:1.4}
.gid{font-weight:700;color:#fff;background:var(--accent);border-radius:4px;padding:1px 5px;letter-spacing:.04em}
.gname{font-weight:700;color:var(--ink);font-size:11px}
.grole{color:var(--muted);border-left:1px solid var(--line2);padding-left:8px;letter-spacing:.06em}
.note,.risk{border-radius:8px;padding:11px 15px;margin:13px 0;font-size:13.5px;line-height:1.68}
.note{background:var(--accent-soft);border-left:3px solid var(--accent)}
.risk{background:var(--warn-soft);border-left:3px solid var(--warn)}
.nlab{font-weight:700;margin-right:7px;font-size:12.5px}
.note .nlab{color:var(--accent)} .risk .nlab{color:var(--warn)}
.audit{margin:14px 0 0;border-top:1px dashed var(--line);padding-top:11px;font-size:12px;line-height:1.6}
.al{display:flex;gap:8px;margin:3px 0;color:var(--muted)}
.al .ai{flex:0 0 auto;font-size:10px;font-weight:700;letter-spacing:.1em;color:var(--accent);
        border:1px solid var(--accent);border-radius:4px;padding:0 4px;height:16px;line-height:15px;margin-top:2px}
.tscroll{overflow-x:auto;-webkit-overflow-scrolling:touch}
table{width:100%;border-collapse:collapse;font-size:13px;margin:10px 0 12px}
th,td{border:1px solid var(--line);padding:7px 10px;text-align:left;vertical-align:top;line-height:1.58}
thead th{background:var(--paper2);font-size:12px;color:var(--muted);font-weight:600;white-space:nowrap}
.num{text-align:right;font-variant-numeric:tabular-nums}
.dim{color:var(--muted);font-size:12.5px}
.mono{font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:11.5px}
.ok{color:var(--ok);font-weight:600} .bad{color:var(--warn);font-weight:600}
.mid{color:var(--ink)}
.cards{display:grid;grid-template-columns:1fr 1fr;gap:10px;margin:12px 0}
.gcard{border:1px solid var(--line);border-radius:10px;padding:11px 13px;background:var(--paper2)}
.gcard .gt{display:flex;align-items:center;gap:7px;margin-bottom:6px}
.gcard .gn{font-size:13px;font-weight:700}
.gcard dl{margin:0;font-size:11.5px;line-height:1.55}
.gcard dt{color:var(--muted);font-size:10px;letter-spacing:.08em;margin-top:5px}
.gcard dd{margin:1px 0 0;color:var(--ink)}
.gcard .anti{color:var(--warn)}
.deco{background:var(--paper);border:1px solid var(--line);border-radius:12px;margin:0 0 12px;overflow:hidden}
.dhead{display:flex;align-items:center;gap:11px;padding:13px 17px;background:var(--paper2);
       border-bottom:1px solid var(--line)}
.did{flex:0 0 auto;font-size:11.5px;font-weight:700;color:#fff;background:var(--accent);
     border-radius:6px;padding:1px 7px}
.dhead h4{margin:0;font-size:14.5px;font-weight:700;line-height:1.5}
.dbody{padding:13px 17px 14px}
.opt{display:flex;gap:9px;font-size:13px;line-height:1.6;margin:0 0 6px;color:var(--muted)}
.ol{flex:0 0 auto;width:17px;height:17px;border-radius:50%;border:1px solid var(--line2);font-size:10.5px;
    font-weight:700;text-align:center;line-height:16px;margin-top:3px;color:var(--ink)}
.pick{display:flex;gap:9px;font-size:13.5px;font-weight:700;margin:9px 0 7px;color:var(--accent)}
.pl{flex:0 0 auto;font-size:10.5px;font-weight:700;letter-spacing:.1em;border:1px solid var(--accent);
    border-radius:4px;padding:0 5px;height:17px;line-height:16px;margin-top:3px}
.why{margin:0 0 9px;font-size:13px;color:var(--ink);line-height:1.7}
.dmeta{display:flex;flex-wrap:wrap;gap:6px 18px;font-size:11.5px;color:var(--muted);
       border-top:1px dashed var(--line);padding-top:9px}
.closing{margin:32px 0 0;padding:18px 21px;border:1px solid var(--line2);border-radius:12px;
         background:var(--paper);font-size:14.5px;line-height:1.75}
.closing .lb{display:block;font-size:10.5px;font-weight:700;letter-spacing:.18em;color:var(--accent);margin-bottom:7px}
footer{margin-top:34px;padding-top:14px;border-top:1px solid var(--line);font-size:11.5px;
       color:var(--muted);line-height:1.85;display:flex;flex-wrap:wrap;gap:4px 16px}
footer b{color:var(--ink);font-weight:600}
.off{display:inline-flex;align-items:center;gap:6px}
.off::before{content:"";width:7px;height:7px;border-radius:50%;background:var(--ok)}
.ilink{text-decoration:none}
.ilink code{color:var(--accent);border-color:var(--accent)}
@media (max-width:660px){
  .wrap{padding:20px 13px 56px}
  h1{font-size:21.5px}
  .mod{padding:15px 14px 13px}
  .cards{grid-template-columns:1fr}
  .fscroll{overflow-x:auto;-webkit-overflow-scrolling:touch}
  .fscroll>svg{min-width:600px}
  .tscroll>table{min-width:560px}
  th,td{padding:6px 8px}
}
@media (prefers-reduced-motion:reduce){*{animation:none!important;transition:none!important}}
"""


# ============================================================ 内容

def content():
    S = OURS

    # ---------- 图 1：正文体量 ----------
    rows = [(d[0][:12] + ("…" if len(d[0]) > 12 else ""), d[1], "muted") for d in DOCS]
    rows.append((S["name"], S["han"], "strong"))
    f1 = fig("f_volume", "G02", "正文体量：六份产物在同一区间",
             "范本 1948–3407 汉字，本原型 3067，落在区间内，不靠注水取胜",
             "逐份统计 <p> 标签内汉字数与 figcaption 汉字数",
             svg_bars(rows, " 字", 0, 3800, "正文体量对比", dec=0),
             "口径：只数中文汉字，不计数字/英文/标点；含图注字数，不含 HTML 标签。样本区间 1948–3407 字，"
             "本原型 3067 字——<b>体量已达标，不再需要靠加长取胜</b>。")

    # ---------- 图 2：数字密度 ----------
    rows2 = [(d[0][:12] + ("…" if len(d[0]) > 12 else ""), d[6], "muted") for d in DOCS]
    rows2.append((S["name"], S["numdens"], "warn"))
    f2 = fig("f_numdens", "G03", "数字密度：我们越过了范本上限 2.3 倍",
             "范本 7.5–45 个数字/千字，本原型 103.7，属离群；读感从「会议」滑向「报表」",
             "统计每千汉字内的数字 token 数（同一脚本）",
             svg_bars(rows2, " 个/千字", 0, 120, "每千汉字数字个数", target=(45, "范本上限 45")),
             "归一化口径：数字个数 ÷ 汉字数 × 1000，避免长文天然占优。这是本文最硬的一条自我批评——"
             "数字多不等于信息多，范本靠「一个关键数 + 一句判断」推进，我们靠「三个数 + 一句结论」。")

    # ---------- 图 3：判断/因果词密度 ----------
    rows3 = [(d[0][:12] + ("…" if len(d[0]) > 12 else ""), d[7], "muted") for d in DOCS]
    rows3.append((S["name"], S["cuedens"], "warn"))
    f3 = fig("f_cue", "G03", "判断与因果词：我们在「解释」而非「陈述」",
             "范本 0.0–1.6 个/千字，本原型 3.6；连接词越多，越像论文而不是纪要",
             "正则统计「说明/意味着/因为/所以/本质/反而/关键在于」等 12 个词",
             svg_bars(rows3, " 个/千字", 0, 4.5, "每千汉字判断与因果词个数", target=(1.6, "范本上限 1.6")),
             "口径说明：这是粗糙的词频代理指标，不能等同于「判断力」。它只能说明一件事："
             "我们的句子更依赖连接词把关系讲出来，而范本把关系藏在事实的排列里。")

    # ---------- 图 4：成熟度闸门 ----------
    f4 = fig("f_gate", "G05", "四道闸：我们过了三道",
             "结构/证据/门禁三闸已过，第四闸「范本级叙事」未过，且未过的是唯一需要模型的一闸",
             "recap_gen.py 门禁输出 + 本文 §3 词频统计",
             svg_gates([("01", "能出回顾", "结构化 + 分节", "done"),
                        ("02", "能出图", "6 类图型", "done"),
                        ("03", "能自检", "8 项断言", "done"),
                        ("04", "像范本", "叙事重写", "notyet")], "四道闸与过闸判据"),
             "闸门判据：①正文 ≥ 1200 字且分节 ≥ 4；②图 ≥ 6 且每图有 relation；③门禁 100/100 且负向实验全部拦截；"
             "④数字密度 ≤ 45/千字、判断词 ≤ 1.6/千字。第 ④ 条我们明确未过。")

    # ---------- 表 ----------
    t_growth = table(["能力", "五份范本", "本方案", "判定", "可核位置"],
                     [td(f"<td><b>{esc(a)}</b></td>", f'<td class="dim">{esc(b)}</td>', esc(c),
                         f'<td class="{"ok" if d.startswith("✓") else ("bad" if d.startswith("✗") else "mid")}">{esc(d)}</td>',
                         f'<td class="mono dim">{esc(e)}</td>') for a, b, c, d, e in GROWTH])

    t_matrix = table(["维度", "五份范本", "本方案", "谁强", "依据"],
                     [td(f"<td><b>{esc(m[0])}</b></td>", f'<td class="dim">{esc(m[1])}</td>',
                         f'<td>{esc(m[2])}</td>',
                         f'<td class="{"ok" if m[3] == "ok" else ("bad" if m[3] == "bad" else "mid")}">'
                         f'{"本方案" if m[3] == "ok" else ("范本" if m[3] == "bad" else "互有")}</td>',
                         f'<td class="dim">{esc(m[4])}</td>') for m in MATRIX])

    t_genes = "".join(
        f'<div class="gcard"><div class="gt"><span class="gid">{g[0]}</span>'
        f'<span class="gn">{esc(g[1])}</span><span class="grole">{esc(g[2])}</span></div>'
        f'<dl><dt>数据来源</dt><dd>{esc(g[3])}</dd>'
        f'<dt>使用规则</dt><dd>{esc(g[4])}</dd>'
        f'<dt>反模式</dt><dd class="anti">{esc(g[5])}</dd></dl></div>'
        for g in GENES)

    t_ledger = table(
        ["位置", "用到的基因", "为什么是它", "没用哪个 / 为什么"],
        [td("<td>PART 2 · 图 1</td>", '<td class="mono">G02</td>',
            "<td>比同量纲的总量，需要让人看到「区间」</td>",
            '<td class="dim">不用 G03：总量无法跨长度比较</td>'),
         td("<td>PART 2 · 图 2 / 图 3</td>", '<td class="mono">G03</td>',
            "<td>词频类指标必须先归一化再比</td>",
            '<td class="dim">不用 G02：会得出「范本数字更多」的错误结论</td>'),
         td("<td>PART 3 · 六维表</td>", '<td class="mono">G04</td>',
            "<td>六维互有胜负，需要并置判断</td>",
            '<td class="dim">不用 G02：维度不同量纲，条形图会误导</td>'),
         td("<td>PART 3 · 四道闸</td>", '<td class="mono">G05</td>',
            "<td>有明确判据与未达状态</td>",
            '<td class="dim">不用 G02：这不是量级，是门槛</td>'),
         td("<td>PART 2 · 成长表</td>", '<td class="mono">G04 + G06</td>',
            "<td>逐项对照，每行可回查</td>",
            '<td class="dim">不用 G01：八个结论不能都做定调</td>'),
         td("<td>PART 4 · 反模式演示</td>", '<td class="mono">G11</td>',
            "<td>只有并置同数据才能看出差异</td>",
            '<td class="dim">不用文字描述：读者想象不出「读成区间」长什么样</td>')])

    cards = "".join(f"""
<div class="deco">
  <div class="dhead"><span class="did">{d['id']}</span><h4>{esc(d['q'])}</h4></div>
  <div class="dbody">
    <div class="opt"><span class="ol">A</span>{esc(d['a'])}</div>
    <div class="opt"><span class="ol">B</span>{esc(d['b'])}</div>
    <div class="pick"><span class="pl">建议</span>{esc(d['pick'])}</div>
    <p class="why">{esc(d['why'])}</p>
    <div class="dmeta"><span>影响 · {esc(d['cost'])}</span><span>拍板 · {esc(d['owner'])}</span></div>
  </div>
</div>""" for d in DECISIONS)

    flaw_rows = []
    for name, sev, why, ev in sorted(FLAWS, key=lambda x: -x[1]):
        flaw_rows.append(td(
            f"<td><b>{esc(name)}</b></td>",
            f'<td class="{"bad" if sev == 3 else "mid"}">{"高" if sev == 3 else "中"}</td>',
            f"<td>{esc(why)}</td>", f'<td class="mono dim">{esc(ev)}</td>'))
    t_flaws = table(["短板", "影响", "实测 / 判断依据", "证据位置"], flaw_rows)

    hero = f"""
<header>
  <p class="kicker">对比分析 · RECAP vs 微信 AI 录音笔五份产物 · 2026-12-27</p>
  <h1>我们长出了三条链，但还没学会讲故事</h1>
  <p class="lede">把我们的回顾产物和五份人工范本放在同一把尺子下量：结构、证据、门禁三项反超，
  叙事、交互、真实数据三项落后。本文用一套「图元基因」承载这些判断——每条结论都挂在某个基因上，
  每个基因都有名字、语义角色、数据来源、使用规则和反模式，并且在本页被真的用了一次。</p>
  <div class="chips">
    <span class="chip">对比 · 5 份范本 vs 本原型</span>
    <span class="chip">指标 · 词频 / 属性 / 体量</span>
    <span class="chip">图元基因 · 12 个</span>
    <span class="chip">结论 · 3 胜 3 负</span>
  </div>
  <div class="concl"><span class="lb">CORE / 一句话结论</span><p>我们在「可审计」上反超了范本，在「可读性」上还差一截；
  差距的主因不是排版，是句子的组织方式——范本用事实排列完成判断，我们用连接词解释判断。
  修这一条必须动模型，动不了模型就只能诚实地标「规则生成」。</p></div>
</header>
<nav class="toc" aria-label="分节导航">
  <a href="#p1">口径</a><a href="#p2">成长</a><a href="#p3">优点与代价</a>
  <a href="#p4">缺点</a><a href="#p5">图元基因</a><a href="#p6">边界</a>
  <a href="#p7">待拍板</a><a href="#p8">怎么审</a>
</nav>"""

    p1 = f"""
<section class="part" id="p1">
<div class="phead"><span class="pn">PART 1</span><h2>口径：拿什么比，不比什么</h2></div>
<p class="pintro">先把尺子说清楚，否则「成长」和「退步」都可以随便说。</p>
{mod(1, "四个可比项，三个不可比项", f"""
<p><b>可比</b>：①结构指标（段数、段均字数、图注覆盖率）；②密度指标（数字/千字、判断词/千字，均已归一化）；
③自包含与体积；④机器可数的属性（<code>data-visual-*</code>、事件监听数）。这四项都能用一条命令复算。</p>
<p><b>不可比</b>：①阅读体验（范本是人工精修，且没有用户测试数据）；②信息真实性（范本来自真实会议，
我们来自一场模拟会议）；③审美（配色、留白没有客观尺子）。这三项本文只做定性判断，并明确标注。</p>
{risk("最容易犯的错是拿「我们的模拟会议」去比「他们的真实会议」，然后宣称结构更好。本文所有「反超」都限定在结构层，不代表内容层。", "口径")}
{audit("五份范本：<code>.attachments/*/*.html</code>（只读）",
       "本原型：<code>sample_recap.html</code>；审查稿：<code>review/dossier.html</code>",
       "统计脚本：本文 PART 8 命令 1，逐份重算即可")}""")}
</section>"""

    p2 = f"""
<section class="part" id="p2">
<div class="phead"><span class="pn">PART 2</span><h2>成长：三条链从无到有</h2></div>
<p class="pintro">成长不是「变好看了」，是「多了三样范本也没有的东西」。同时有两项指标我们是退步的，一并列出。</p>

{mod(2, "体量已达标，不再靠加长取胜", f"""
<p>正文 3067 汉字，落在范本 1948–3407 的区间内；图注 9 条、均 32 字，也在范本 23–34 字区间内。
这说明一件事：<b>我们已经不需要再「写多一点」来显得像范本</b>，剩下的差距不在长度上。</p>
{f1}
{audit("统计脚本见 PART 8；含图注字数在内，不含标签")}""")}

{mod(3, "三条链：证据链、图型链、门禁链", f"""
<p>范本有 <code>data-visual-source</code>（66 处），但没有任何一份提供「证据底账」——读者只能看图注里那句原话，
无法核对整场还有哪些句子支撑结论。我们做了 26 条底账，每条带时间、原文、置信、性质。</p>
<p>图型上，范本 45 张图集中在 3–4 类（柱条、流程、矩阵、结构），靠作者临场挑；我们把它写成 6 类 + 选型规则 + 降级链，
好处是可复制，坏处是<b>可能画出「规则允许但没必要」的图</b>（本文自己就差点犯）。</p>
{t_growth}
<p>把这三条链折算成成熟度，就是四道闸。前三道已过，第四道是「像范本」——它过不去的唯一原因是叙事重写需要模型，
规则层写不出那种句子。</p>
{f4}
{note("表里「判断句密度」「数字密度」两行是我们主动列出来的负面项。范本 7.5–45 个数字/千字，我们 103.7——这不是小差距。")}
{audit("<code>sample_recap.html</code>：26 条证据、9 图、4 决议、7 待办",
       "<code>recap_gen.py</code>：<code>run_gate()</code> 8 项；<code>render_figure()</code> 强制 4 属性",
       "范本属性计数：<code>grep -c data-visual-source</code>（15/11/9/12/19）")}""")}
</section>"""

    p3 = f"""
<section class="part" id="p3">
<div class="phead"><span class="pn">PART 3</span><h2>优点，以及每条优点的代价</h2></div>
<p class="pintro">只讲优点是不诚实的。每条优点后面都跟着它换来的损失，这些损失在下文 PART 4 会被量化。</p>

{mod(4, "六维对照：我们赢三、输三", f"""
{t_matrix}
<p>赢的三项全部是「可审计性」：证据能回查、图型有规则、产物能自检。输的三项全部是「人的感受」：
不好读、不能交互、不是真会。这不是偶然——<b>为了可审计，我们把内容切成了可校验的块，块与块之间的叙事被切掉了</b>。</p>
{note("判断：如果读者是法务、项目经理、质量工程师，我们这套更合用；如果读者是老板或客户，范本那套更能打动人。所以「谁读」决定了该学哪一套。")}
{audit("矩阵每一行的依据见最后一列，均为可数项或文件位置")}""")}

{mod(5, "优点一：可回归——审美不能回归，断言可以", f"""
<p>范本没有门禁，也无法回归：换个人写，质量就变。我们有 8 项断言、6 项是否决制，还有三个负向实验
（删图注、插脚本、塞占位）证明它真的会拦。这条能力在长期迭代里比「好看」值钱得多。</p>
<p><b>代价</b>：为了过门禁，产物必须结构完整、图注齐全、属性齐备，于是页面被切成一个个「可校验单元」，
这正是 PART 4 里「像报表」的根源。门禁奖励的是完整，不是流畅。</p>
{audit("<code>recap_gen.py</code>：<code>run_gate()</code>；负向实验见 <code>review/dossier.html</code> PART 5")}""")}

{mod(6, "优点二：可溯源，但把读者推到了审计视角", f"""
<p>每张图带 <code>relation</code>（这图证明什么）与 <code>source</code>（原话出处），再加 26 条证据底账。
范本也有前两个属性，但没有底账——我们的溯源是「可穷举」的，这是实质差别。</p>
<p><b>代价</b>：读者一旦看到证据表，就会开始怀疑每句话，阅读姿态从「听人讲」变成「查账」。
范本把出处藏在图注里，正是为了保持叙述的连贯——这是刻意的取舍，我们目前是选择了相反的一边。</p>
{audit("<code>sample_recap.html</code> PART 6「证据与边界」；26 行，含置信与性质分类")}""")}

{mod(7, "优点三：可降级——每段都有出路，不会白屏", f"""
<p>六段链路每段都有确定的失败动作：数据不够退回逐字稿、图选不出只留文字、模板缺失返回空串让 UI 回落 Compose。
这套设计让「一场很烂的会」也能出东西，而不是给用户一个错误页。</p>
<p><b>代价</b>：降级太顺滑，会掩盖质量问题——规则版 0 图仍拿 88 分、仍可导出（见审查稿 D2）。
能出东西和该不该出，是两件事。</p>
{audit("<code>recap_gen.py</code> · <code>plan()/choose_renderer()/build_html()</code> 的失败分支",
       "88 分实测：<code>review/dossier.html</code> PART 1 断言二")}""")}
</section>"""

    p4 = f"""
<section class="part" id="p4">
<div class="phead"><span class="pn">PART 4</span><h2>缺点：四项可测，两项只能判断</h2></div>
<p class="pintro">按影响排序。凡可测的都给了数字和算法，凡不可测的都标了「判断」。</p>

{mod(8, "数字密度：103.7 / 千字，是范本上限的 2.3 倍", f"""
{f2}
<p>范本每千字 7.5–45 个数字，我们 103.7。原因很具体：我们的段落是「要点合并」，而要点本身就是数字句；
范本的段落是「场景 + 一个关键数 + 一句判断」，数字被克制地使用。</p>
<p>后果是阅读体验退化：读者记不住 12 个数字，只记得「很多数」。更糟的是，数字多会制造一种「很有依据」的错觉，
掩盖判断的缺失——这恰好是我们最该警惕的。</p>
{risk("这一条不是排版能修的。要修必须在分节阶段做「数字筛选」：每个模块最多留 3 个关键数，其余移入证据表。", "修法")}
{audit("统计：数字 token ÷ 汉字 × 1000，见 PART 8 命令 1")}""")}

{mod(9, "解说腔：判断词 3.6 / 千字，范本 ≤ 1.6", f"""
{f3}
<p>我们用「这说明」「本质上」「因为…所以」把关系讲出来；范本几乎不用连接词，它把两件事并排放，
让读者自己得出结论。前者像论文，后者像老练的会议记录者。</p>
<p>必须承认：这个指标很粗，不能等同于「判断力」。我们的判断句数量并不少，问题是它们<b>被连接词框住了</b>，
读起来像在解释自己，而不是在下结论。</p>
{note("反面证据也要给：范本里有两份判断词密度是 0.0 和 0.3，几乎全靠白描；这种写法对读者的行业背景要求更高。我们选择了更「解释型」的写法，在跨行业读者面前反而更安全。")}
{audit("12 个连接/判断词的正则，见 PART 8 命令 1")}""")}

{mod(10, "只有一场模拟数据——所有「像范本」的结论都打折", f"""
<p>范本是 5 场真实会议的产物；我们只有 1 场模拟会议（<code>simulated: true</code>），且文案是人写的。
这意味着本文的成长结论只对「管线」成立，不对「场景」成立：换成真实脏数据（口音、抢话、跑题、无结论），
分节与决议抽取的表现完全没有验证。</p>
<p>更尖锐一点：范本的价值有一半来自「真实细节」，比如某台样机的实测温度、某个客户的具体报价。
这些细节我们无法模拟，所以我们的产物再规整，也缺那种「只有开过这个会的人才知道」的信息。</p>
{risk("补真实语料前，不要对外宣称「达到范本级」。这是 D4/E4 要拍的事。")}
{audit("<code>meeting_input.json</code> 第 3 行 <code>\"simulated\": true</code>",
       "<code>baseline/grey_army_v1/04_corpus_8_sessions_golden.json</code>：8 场但每场仅 1–4 句")}""")}

{mod(11, "其余三项：结构图、交互、社交语用", f"""
{t_flaws}
<p>三项分别对应三种缺失：<b>结构图是示意</b>（坐标人工给，非真实零件关系，范本是人按图纸画的）；
<b>零交互</b>（范本累计 71 处事件监听，可拖拽看机构运动，我们 WebView 恒关 JS）；
<b>缺社交语用</b>（范本 5「饭桌谈判」有「人情与规矩」独立成节，我们只有决议/待办/问题三条事实线）。</p>
<p>第三项最容易被忽略，但它决定产物能不能处理「谈生意」这类会议。规则层永远抽不出「这顿饭后规矩变了」，
因为它不是事实，是关系的变化。</p>
{audit("事件监听合计 71 处（18+12+16+13+12）",
       "结构图坐标来源：<code>meeting_input.json</code> · <code>figures[f_structure].data.shapes</code>",
       "三线抽取：<code>semantic/SemanticLine.kt</code>")}""")}
</section>"""

    p5 = f"""
<section class="part" id="p5">
<div class="phead"><span class="pn">PART 5</span><h2>图元基因：十二个可复用的「图的意思」</h2></div>
<p class="pintro">范本的好看不可复制，但「某个位置该放什么语义的图」可以。基因 = 语义角色 + 数据来源 + 使用规则 + 反模式。</p>

{mod(12, "为什么需要基因，而不是「图型库」", f"""
<p>图型库回答「能画什么」（条形、瀑布、甘特）；基因回答「这里该不该有图、要有的话是什么语义」。
范本的图之所以不显得多余，是因为每张图都在承担一个语义角色：定调、量级、归因、取舍、时序、边界。
我们之前只有图型，没有角色，于是会画出「规则允许但没必要」的图。</p>
<p>所以本文的每一张图都先声明基因，再画。声明写不出来，就不该画——这是基因系统的第一条纪律。</p>
{note("基因不等于图型：G06 证据底账是表格、G10 可核条是文本条，它们都没有「图」，但同样是图元。")}
{audit("基因表：本页 §5.2；与 <code>FigureSpec</code> 的关系见 §5.4")}""")}

{mod(13, "十二个基因（名称 / 角色 / 来源 / 规则 / 反模式）", f"""
<div class="cards">{t_genes}</div>
<p>十二个基因里，<b>10 个在本页被实际调用</b>（见下表）：G01 在首屏、G09 在 PART 7、G10 遍布每个可核条、
G12 就是这张卡墙，其余 6 个各带一张图。<b>2 个只被近似使用</b>——G07 边界盒退化成了段落，G08 缺口热力退化成了带严重度的表。
我们没把它们硬做成图，因为那才是装饰；这个缺口本身记在台账最后一行。</p>
{audit("基因清单即代码：<code>build_compare.py</code> · <code>GENES</code> 常量，渲染时按 id 取用")}""")}

{mod(14, "使用台账：本文每个位置用了哪个基因", f"""
{t_ledger}
<p>这张台账是给红蓝军的核对面：如果您认为某处「用错了基因」，请直接指出来——这正是基因系统要暴露的问题。
例如 PART 2 的成长表，我们用了 G04（取舍矩阵）+ G06（证据底账），但严格说它更像 G06 的批量形式，
是「矩阵化的证据表」，这是一个边界模糊的用例。</p>
{risk("本文自己的不足：G07（边界盒）与 G08（缺口热力）没有做成图元，只用了段落与表格。「十二个基因全用上」这句话目前不成立——要么补两张图，要么承认它们在这份文档里不是必需品。")}
{audit("台账与正文一一对应：图 1–5 分别对应 G02 / G03（两张）/ G05 / G11；表格对应 G04；卡片对应 G09；可核条对应 G10")}""")}

{mod(15, "反模式实物：同一组数据，两种画法", f"""
<p>只说反模式没用，得让人看见「画错长什么样」。下面是同一组温升数据的两种处理：左边把「内控 65K」画成一条实条，
读者会把它当成一个「65 的量」，进而误判 78K 只超了一点；右边把 65K 画成参考线，它才是一个判据。</p>
{fig("f_anti", "G11", "目标值：实条 vs 参考线",
     "同一组数据，实条画法会让读者把判据读成量值，误判达标幅度",
     "sample_recap.html · f_temp 的两种实现",
     svg_anti("目标值：实条 vs 参考线"),
     "这条不是理论：我们第一版 <code>f_temp</code> 就把内控线画成了实条，读者反馈「65 的条比 78 短，看着没那么糟」——"
     "而实际上 65 是红线。改法见 <code>recap_gen.py</code> · <code>svg_bars()</code> 的 target 分支。")}
{audit("<code>recap_gen.py</code> · <code>svg_bars()</code>：tone=target 时画竖线 + 淡横线，不画实条",
       "第一版实条画法已废弃，保留在本图左侧作为反例")}""")}

{mod(16, "落进代码：gene 字段与校验", """
<p>基因要能约束人，必须进数据结构。建议在 <code>FigureSpec</code> 增加 <code>gene: GeneId</code>，
渲染前做两条校验：①基因与图型是否匹配（G02 只能配量级图）；②该基因的必需字段是否齐（G05 必须有判据文本）。</p>
<pre><code>enum class GeneId(val role: Role) {
    THESIS(Role.FRAMING),      // G01 定调断言
    SCALE(Role.EVIDENCE),      // G02 量级条
    DENSITY(Role.EVIDENCE),    // G03 密度条
    TRADEOFF(Role.CONTRAST),   // G04 取舍矩阵
    GATE(Role.STAGE),          // G05 判据闸门
    LEDGER(Role.PROVENANCE),   // G06 证据底账
    LIMIT(Role.LIMIT),         // G07 边界盒
    RISK(Role.RISK),           // G08 缺口热力
    DECISION(Role.DECISION),   // G09 拍板卡
    TRACE(Role.PROVENANCE),    // G10 可核条
    ANTI(Role.CONTRAST),       // G11 反模式对照
    CATALOG(Role.CATALOG);     // G12 基因卡
}
// 校验：gene.role 必须与 figure.type 的允许角色集合相交，否则拒绝渲染</code></pre>
{note("这一步是 E1 待拍板项。不做的话，基因只是文档里的说法，三个月后没人遵守。")}
{audit("提案：<code>recap/FigureSpec.kt</code> 加 gene 字段（P2 范围内，不动封板）")}""")}
</section>"""

    p6 = f"""
<section class="part" id="p6">
<div class="phead"><span class="pn">PART 6</span><h2>边界：这套对比能证明什么，不能证明什么</h2></div>
<p class="pintro">把话说到位，比多写三页更有用。</p>
{mod(17, "四条边界", f"""
<p><b>能证明</b>：结构指标（体量、图注覆盖、属性齐备）已进范本区间；证据与门禁是范本没有的能力；
数字密度与判断词密度是两项可测的退步。</p>
<p><b>不能证明</b>：①读者更愿意读完我们的产物（没有用户测试）；②我们在真实会议上也能产出这种结构
（只有一场模拟数据）；③基因系统能提升质量（本页只是第一次使用，样本量 1）。</p>
<p><b>不能外推</b>：把本文数字套到「别的会议类型」上不成立——五份范本覆盖制造/商务/客户三类，
我们的模拟会议只覆盖制造评审一类，商务谈判与客户到访的写法我们没有验证。</p>
<p><b>口径风险</b>：字数、词频都是代理指标，能被"写得更长"或"少用连接词"轻易操纵。它们只用来发现方向，不用来排名。</p>
{risk("如果有人拿本文的「3 胜 3 负」去宣传「已达范本级」，那是曲解：胜负是维度级的，结论是「可审计性反超、可读性落后」。")}
{audit("用户测试：无；真实语料：1 场模拟；范本类型覆盖：制造 2 / 商务 1 / 客户 1 / 研发 1")}""")}
</section>"""

    p7 = f"""
<section class="part" id="p7">
<div class="phead"><span class="pn">PART 7</span><h2>待拍板：四件会改变产物性质的事</h2></div>
<p class="pintro">前三件直接决定「能不能像范本」，第四件决定「结论算不算数」。</p>
{cards}
<p>继承自审查稿的 D1–D5 仍然有效（置信度、门禁阈值、模型是否进 v1、结构图坐标、低置信展示），
本文不再重复，只补 E1–E4 四件与「基因 / 语感 / 语料」相关的新决策。</p>
{audit("D1–D5：<code>review/dossier.html</code> PART 8")}
</section>"""

    p8 = f"""
<section class="part" id="p8">
<div class="phead"><span class="pn">PART 8</span><h2>怎么审：一条命令复算全部数字</h2></div>
<p class="pintro">本文所有对比数字都由同一段脚本产出，复制即可复算。</p>
{mod(18, "复算脚本与预期输出", """
<pre><code>cd deliverables/recap-v1
python3 - &lt;&lt;'PY'
import re,glob,os
CUE=r"(说明|意味着|本质|因为|所以|因此|反而|关键在于|真正的|换句话说|结果是|这就)"
def clean(s): return re.sub(r'&lt;[^&gt;]+&gt;','',s)
files=[(os.path.basename(f).split('_')[1][:10],f) for f in sorted(glob.glob('../.attachments/*/*.html'))]
files+=[("本原型","sample_recap.html")]
for name,f in files:
    s=open(f,encoding='utf-8').read(); body=s[s.find('&lt;body'):]
    ps=[clean(p) for p in re.findall(r'&lt;p[^&gt;]*&gt;(.*?)&lt;/p&gt;',body,re.S)]
    ps=[p for p in ps if len(re.findall(r'[\\u4e00-\\u9fa5]',p))&gt;15]
    t=clean(body); cn=len(re.findall(r'[\\u4e00-\\u9fa5]',t))
    print(f"{name:8s} 汉字{cn:5d} 段{len(ps):3d} 数字/千字{len(re.findall(r'[0-9]+(?:\\.[0-9]+)?',t))/cn*1000:6.1f} "
          f"判断词/千字{len(re.findall(CUE,t))/cn*1000:4.1f}")
PY
# 预期：范本 汉字 1948–3407、数字 7.5–45.0、判断词 0.0–1.6；本原型 3067 / 103.7 / 3.6</code></pre>
<p>注意 <code>../.attachments</code> 是相对路径——范本不在交付目录里，只读挂载在工程根下。
如果路径不同，请从工程根运行，或把 <code>glob</code> 改成绝对路径。</p>
""" + note("本文的图、表、卡片全部由 <code>build_compare.py</code> 从常量生成；改一个数字重跑，正文与图会一起变，不会出现「图改了字没改」。"))}
</section>"""

    closing = f"""
<div class="closing"><span class="lb">CLOSING / 一句话收尾</span>
五份范本教给我们的不是版式，是克制：<b>数字用得少，判断下得准，出处藏得巧</b>。
我们这三条里只学会了第三条——把出处全部摊开。摊开是对的，但摊开之后还得学会收拢。
在这之前，我们的产物最适合给需要核查的人看，不适合给需要被说服的人看。</div>"""

    body = hero + p1 + p2 + p3 + p4 + p5 + p6 + p7 + p8 + closing
    return body


def self_gate(body):
    scan = re.sub(r"<pre.*?</pre>", "", body, flags=re.S)
    issues = []
    for pat, label in ((r"<script", "脚本"), (r"<link\b", "外链样式"),
                       (r"@import\s+(url\(|['\"])", "@import"),
                       (r"url\(\s*['\"]?https?:", "远程 url"), (r'src\s*=\s*["\']https?:', "远程 src")):
        n = len(re.findall(pat, scan, re.I))
        if n:
            issues.append(f"{label}×{n}")
    figs = re.findall(r"<figure\b[^>]*>", body)
    caps = body.count("<figcaption")
    genes = re.findall(r'data-gene="(G\d\d)"', body)
    svgs = re.findall(r"<svg\b[^>]*>", body)
    noaria = [s for s in svgs if "aria-label" not in s or 'role="img"' not in s]
    kb = len(body.encode()) / 1024
    score = 100
    if issues:
        score -= 25
    if caps < len(figs):
        score -= 15
    if noaria:
        score -= 8
    if len(set(genes)) < 4:
        score -= 10
    return dict(issues=issues, figs=len(figs), caps=caps, svgs=len(svgs),
                genes=sorted(set(genes)), noaria=len(noaria), kb=kb, score=score)


def main():
    body = content()
    st = self_gate(body)
    footer = f"""
<footer>
  <span class="off">单文件 · 零外链 · 零 JS</span>
  <span>图 <b>{st['figs']}</b> 张 · 图注 <b>{st['caps']}</b> 条 · 图内基因 <b>{len(st['genes'])}</b> 个（{'/'.join(st['genes'])}）</span>
  <span>自检 <b>{st['score']}/100</b> · 全文 __KB__KB</span>
  <span>对照 · 五份微信 AI 录音笔产物（只读）</span>
  <span>构建 · build_compare.py · 2026-12-27</span>
</footer>"""
    page = f"""<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light dark">
<title>我们长出了三条链，但还没学会讲故事 · 对比分析</title>
<style>{CSS}</style>
</head>
<body>
<div class="wrap">
{body}
{footer}
</div>
</body>
</html>"""
    page = page.replace("__KB__", f"{len(page.encode()) / 1024:.0f}")
    page = page.replace('<code>sample_recap.html</code>',
                        '<a class="ilink" href="../sample_recap.html"><code>sample_recap.html</code></a>')
    page = page.replace('<code>review/dossier.html</code>',
                        '<a class="ilink" href="../review/dossier.html"><code>review/dossier.html</code></a>')
    out = os.path.join(ROOT, "compare.html")
    with open(out, "w", encoding="utf-8") as f:
        f.write(page)
    print(f"写出 {out} · {len(page.encode()) / 1024:.1f}KB")
    print(f"图 {st['figs']} · 图注 {st['caps']} · SVG {st['svgs']} · 基因 {st['genes']} · 外链 {st['issues'] or '无'}")
    print(f"自检 {st['score']}/100")
    return 0 if not st["issues"] and not st["noaria"] else 1


if __name__ == "__main__":
    raise SystemExit(main())

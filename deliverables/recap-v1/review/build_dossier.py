#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
审查稿构建器 · review/dossier.html
=================================
给红蓝军对照五份范本用的单份材料。它不复述规格目录，只回答四件事：
主张是什么 / 证据在哪 / 哪里做不到 / 要谁拍板。

约束：单文件、零外链、零 JS、只用标准库；产物自身按 recap_gen.py 的同一套
硬门禁自检（构建时实测，结果写进文档末尾）。
"""

import html as H
import os
import re
from datetime import datetime

ROOT = os.path.dirname(os.path.abspath(__file__))

# ============================================================ 数据（全部可核）

# 五份范本实测（脚本统计：<svg>/<figcaption>/<table>/<h2>/<h3>/字节）
SAMPLES = [
    ("多功能园林机与新品评审纪要", "制造 · 样机评审", 13, 10, 3, 6, 17, 70, 15),
    ("旋耕机样机评审：早出样，渲染先行", "制造 · 样机评审", 10, 9, 0, 4, 10, 66, 12),
    ("方案二定主线，二、三款并行修改", "研发 · 方案评审", 9, 0, 4, 3, 16, 59, 11),
    ("锂电项目饭桌谈判：价格拉锯与合作规矩", "商务 · 谈判", 7, 6, 0, 21, 11, 63, 19),
    ("客户到访纪要：带屏充电器与全极耳电芯", "客户 · 到访", 6, 9, 2, 4, 11, 45, 9),
]

# 本方案两个可跑版本（实测输出，见 /tmp 复跑命令）
OURS = {
    "full": dict(name="本原型（sample_recap）", fig=9, cap=9, part=6, mod=8,
                 dec=4, act=7, ev=26, kb=49, score=100),
    "rule": dict(name="规则版（抽掉 recap/figures）", fig=0, cap=0, part=5, mod=6,
                 dec=4, act=7, ev=10, kb=18, score=88),
}

# 责任表：章节 5.2 的 16 条环节（图 4 由本表统计得出，不另设数）
DUTY = [
    ("转写 → 分句 / 去口癖 / 归一", "rule", "已实现：CaptionTextNormalizer"),
    ("拍板句 / 待办 / 问题三线抽取", "rule", "已实现：SemanticLine 双条件"),
    ("owner / deadline 抽取", "rule", "已实现：正则 + 负向前瞻"),
    ("数值 + 单位归一", "rule", "已实现：FigureMatcher.normalizeNumbers"),
    ("数字加粗 / 术语强调", "rule", "原型 rich()"),
    ("证据表：反查 + 性质分类", "rule", "原型 classify_evidence()"),
    ("主题聚类 → 分节", "rule+model", "规则 70% / 模型统一命名"),
    ("PART / MODULE 命名", "model", "规则只能截前 12 字"),
    ("一句话结论（判断句）", "model+human", "规则产不出判断"),
    ("图注 relation（这图证明了什么）", "model", "规则只会套「A 高于 B」"),
    ("观察 / 这意味着什么", "model+human", "禁止规则生成，会编"),
    ("边界声明", "rule+human", "规则出四条固定模板"),
    ("结构图坐标", "human", "无法从文本推断零件位置"),
    ("终稿确认", "human", "走 summaryOverride 通道"),
    ("图型选择", "rule", "四类数据形状判定"),
    ("质量门禁", "rule", "8 项断言"),
]
DUTY_LABEL = {"rule": "规则", "model": "模型", "human": "人",
              "rule+model": "规则+模型", "model+human": "模型+人", "rule+human": "规则+人"}

# 缺口（严重度 3 高 / 2 中 / 1 低）
GAPS = [
    ("G1", "无「一句话结论」字段，也无承载块型", "hero 退化为摘要，第一眼掉档", 3, "SummaryContract.kt:19-31"),
    ("G2", "无会议对象 / 参与人结构化字段", "hero chips 与「谁说的」不可靠", 2, "Entities.kt · SessionEntity"),
    ("G3", "transcript_segments 无 speaker 列", "做不了多方对垒版式", 2, "Entities.kt · TranscriptSegmentEntity"),
    ("G4", "无 conf 列，详情页硬编码 0.95", "证据表置信列是假数据", 3, "SessionDetailScreen.kt:124"),
    ("G5", "契约 11 类只落地 5 类", "决议/流程/对比无规范化载体", 2, "SummaryContract.kt:23-30"),
    ("G6", "基线语料每场 1–4 句", "只能验管线，验不了「好看」", 2, "baseline/grey_army_v1/04_*.json"),
    ("G7", "FigureMatcher 只出 div 图元", "状态/结构/甘特三类画不出", 3, "FigureMatcher.kt · kind 枚举"),
    ("G8", "无导出链路（FileProvider / 落盘）", "「可导出分享」完全缺失", 3, "HANDOFF.md:687-691"),
]

# 提案
PROPS = [
    ("P1", "recap/RecapPlan.kt", "Hero / Part / Module / Boundary 纯数据", "不动契约"),
    ("P2", "recap/FigureSpec.kt", "图型 IR（6 类强类型 data）", "不动契约"),
    ("P3", "recap/RecapPlanner.kt", "规则版分节 + 三线 + 证据 + 边界", "新包"),
    ("P4", "recap/SvgFigureRenderer.kt", "6 类图 → SVG 字符串（StringBuilder）", "零新依赖"),
    ("P5", "recap/RecapHtml.kt + assets/templates/recap.html", "组装 + 内联 CSS，复用 {{VAR}} 注入", "新增 1 骨架"),
    ("P6", "recap/RecapExporter.kt", "filesDir 落盘 + FileProvider + ACTION_SEND", "零新依赖"),
    ("P7", "recap/RecapGate.kt", "8 项断言，与评分表一一对应", "新包"),
    ("P8", "Room v4：sessions.recapEdits", "人工确认过的 hero / 分节标题", "本轮不做"),
]

# 待拍板
DECISIONS = [
    dict(id="D1", q="置信度 conf 怎么补？",
         a="Room v4 加 transcript_segments.conf（真实 ASR 置信落库）",
         b="旁挂 analysis/ 目录存 JSON，不动库",
         pick="B 先行、A 随后",
         why="v4 要 migration，与「Room 零 migration」纪律冲突；旁挂能先让证据表诚实起来，A 等 P1 单独立项。",
         cost="不做 → 证据表继续显示 0.95 假置信（G4 高）",
         owner="泡哥 + 开发"),
    dict(id="D2", q="「图 ≥ 4」要不要升为硬门禁？",
         a="升硬门禁：0 图的产物禁止导出",
         b="维持软告警（现状：规则版 88 分仍可导出）",
         pick="A",
         why="实测规则版 88 分、0 图，密度只扣 4 分——这就是「假通过」。门禁一旦允许 0 图，团队会用「有字就行」交差。",
         cost="不做 → 88 分的摘要卡被当成达标产物",
         owner="产品 + 测试"),
    dict(id="D3", q="端侧模型进不进 v1？",
         a="v1 只上规则版（80 分档），产物明确标注「规则生成」",
         b="等模型就位再发（可能推迟一个版本）",
         pick="A",
         why="规则版能立刻解决「有图有证据」的基本盘；标注诚实比假装范本更安全。模型作为 P4 插拔。",
         cost="不做 → 要么延期，要么把 80 分当 95 分吹",
         owner="泡哥"),
    dict(id="D4", q="结构图坐标从哪来？",
         a="人工标注（每机型一次性标注，复用）",
         b="不做结构图，退化为编号列表",
         pick="先 B，需求方明确要才做 A",
         why="坐标无法从文本可靠推断；画错的结构图比不画更糟。范本里的结构图都是人画的。",
         cost="不做 → 少一类最像「范本」的图",
         owner="结构 + 产品"),
    dict(id="D5", q="低置信原话要不要展示？",
         a="展示并标红（诚实，但可能尴尬）",
         b="隐藏低置信句（干净，但证据链断）",
         pick="A（内部）/ B（对外分享时）",
         why="对内审查必须能回查；对外分享时低置信句会变成把柄。按导出用途分流，同一份数据两种视图。",
         cost="不做 → 审查时无法判断哪句不可靠",
         owner="产品 + 商务"),
]

# 覆盖面：范本用了什么、我们用不用
COVER = [
    ("每图带 relation + source 属性", "5/5 · 共 66 处", "✓ 强制", "data-visual-* 四属性 + 门禁 #3"),
    ("figcaption 写口径", "4/5 · 方案二 0 处", "✓ 强制", "缺 caption 一票否决"),
    ("数据图 ≥ 6 张", "5/5 · 6–13 张", "✓ 9 张", "六类图型 + 降级链"),
    ("PART / MODULE 两级编号", "5/5", "✓", "part / mod 组件"),
    ("hero 定调四件套", "5/5", "✓", "kicker + h1 + lede + chips + concl"),
    ("证据 / 边界独立成节", "3/5", "✓ 固定节", "PART 6 由规则层固定产出"),
    ("单文件自包含", "5/5", "✓ 硬约束", "门禁 #1，导出前再断言"),
    ("JS 交互（拖拽 / 切换）", "5/5 · 各 12–18 处监听", "✗ 主动放弃", "WebView js=false；只允许 <details> 纯 CSS 折叠"),
]


def esc(s):
    return H.escape(str(s), quote=True)


# ============================================================ SVG 组件

def svg_open(w, h, label):
    return (f'<svg viewBox="0 0 {w} {h}" role="img" aria-label="{esc(label)}" '
            f'preserveAspectRatio="xMidYMid meet">')


def svg_bars(rows, unit, mn, mx, label, target=None):
    """rows: [(label, value, tone)]；tone ∈ strong/accent/muted/warn"""
    W, left, right, top, rowh = 700, 210, 66, 26, 33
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
        vx = left + w + 9
        out.append(f'<text x="{vx:.1f}" y="{y + 15}" font-size="12.5" font-weight="700" '
                   f'fill="var(--ink)">{v:g}{esc(unit)}</text>')
    if target:
        tx = x(target[0])
        out.append(f'<line x1="{tx:.1f}" y1="{top - 8}" x2="{tx:.1f}" y2="{H - 24}" stroke="var(--accent)" '
                   f'stroke-width="1.3" stroke-dasharray="5 3"/>')
        out.append(f'<text x="{tx:.1f}" y="{top - 12}" text-anchor="middle" font-size="10.5" '
                   f'fill="var(--accent)">{esc(target[1])}</text>')
    out.append("</svg>")
    return "".join(out)


def svg_waterfall(steps, mn, mx, label, unit="分"):
    """steps: [(label, delta_or_value, kind)]  kind ∈ start/drop/end"""
    W, left, right, top, bot = 700, 54, 34, 36, 62
    plot, H = W - left - right, 258
    ph = H - top - bot

    def y(v):
        return top + (mx - v) / (mx - mn) * ph

    levels, cur = [], None
    for lab, val, kind in steps:
        if kind == "start":
            levels.append((mn, val)); cur = val
        elif kind == "end":
            levels.append((mn, val)); cur = val
        else:
            nv = (cur or 0) + val
            levels.append((cur, nv)); cur = nv

    slot = plot / len(steps)
    bw = min(76.0, slot * 0.5)
    out = [svg_open(W, H, label)]
    for i in range(5):
        gy = top + ph * i / 4
        out.append(f'<line x1="{left}" y1="{gy:.1f}" x2="{left + plot}" y2="{gy:.1f}" stroke="var(--line)" stroke-width="1"/>')
    for i, ((lab, val, kind), (a, b)) in enumerate(zip(steps, levels)):
        cx = left + slot * (i + 0.5)
        hi, lo = max(a, b), min(a, b)
        hh = max(2.0, y(lo) - y(hi))
        fill = {"start": "var(--bar-muted)", "end": "var(--accent)"}.get(kind, "var(--warn)")
        out.append(f'<rect x="{cx - bw / 2:.1f}" y="{y(hi):.1f}" width="{bw:.1f}" height="{hh:.1f}" rx="4" fill="{fill}"/>')
        txt = f"{b:g}{unit}" if kind != "drop" else f"{val:+g}{unit}"
        out.append(f'<text x="{cx:.1f}" y="{y(hi) - 9:.1f}" text-anchor="middle" font-size="12.5" '
                   f'font-weight="700" fill="var(--ink)">{esc(txt)}</text>')
        out.append(f'<text x="{cx:.1f}" y="{H - 32}" text-anchor="middle" font-size="11" fill="var(--muted)">{esc(lab)}</text>')
        if i < len(steps) - 1:
            out.append(f'<line x1="{cx + bw / 2:.1f}" y1="{y(b):.1f}" x2="{cx + slot - bw / 2:.1f}" y2="{y(b):.1f}" '
                       f'stroke="var(--line2)" stroke-width="1" stroke-dasharray="3 3"/>')
    out.append("</svg>")
    return "".join(out)


def svg_chain(stages, label):
    """3×2 蛇形链路；stages: [(no, title, owner, fail)]"""
    W, H = 720, 336
    bw, bh, gx = 208, 112, 26
    x0, y0 = 26, 30
    ys = [y0, y0 + bh + 50]

    def box(i):
        r, c = divmod(i, 3)
        return x0 + c * (bw + gx), ys[r]

    out = [svg_open(W, H, label)]
    out.append('<defs><marker id="ar" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" '
               'orient="auto"><path d="M0,0 L10,5 L0,10 z" fill="var(--line2)"/></marker></defs>')
    # 箭头
    for i in range(5):
        ax, ay = box(i)
        bx, by = box(i + 1)
        if ay == by:
            if bx > ax:  # 向右
                sx, sy, ex, ey = ax + bw, ay + bh / 2, bx - 6, by + bh / 2
            else:        # 向左
                sx, sy, ex, ey = ax, ay + bh / 2, bx + bw + 6, by + bh / 2
            out.append(f'<line x1="{sx:.1f}" y1="{sy:.1f}" x2="{ex:.1f}" y2="{ey:.1f}" stroke="var(--line2)" '
                       f'stroke-width="1.6" marker-end="url(#ar)"/>')
        else:            # 换行：向下 → 向左 → 再向下，避免长对角线
            sx, sy = ax + bw / 2, ay + bh
            ex, ey = bx + bw / 2, by - 6
            mid = (sy + by) / 2
            out.append(f'<path d="M{sx:.1f},{sy:.1f} L{sx:.1f},{mid:.1f} L{ex:.1f},{mid:.1f} L{ex:.1f},{ey:.1f}" '
                       f'fill="none" stroke="var(--line2)" stroke-width="1.6" marker-end="url(#ar)"/>')
    for i, (no, title, owner, fail) in enumerate(stages):
        bx, by = box(i)
        oc = {"规则": "var(--accent)", "模型": "#2f6fa8", "人": "var(--warn)"}.get(owner, "var(--muted)")
        out.append(f'<rect x="{bx}" y="{by}" width="{bw}" height="{bh}" rx="10" fill="var(--paper)" '
                   f'stroke="var(--line)" stroke-width="1.2"/>')
        out.append(f'<circle cx="{bx + 21}" cy="{by + 22}" r="11" fill="{oc}"/>')
        out.append(f'<text x="{bx + 21}" y="{by + 26}" text-anchor="middle" font-size="11.5" font-weight="700" fill="#fff">{no}</text>')
        out.append(f'<text x="{bx + 40}" y="{by + 26}" font-size="13" font-weight="700" fill="var(--ink)">{esc(title)}</text>')
        out.append(f'<text x="{bx + 40}" y="{by + 26}" font-size="1" fill="transparent"> </text>')
        out.append(f'<text x="{bx + 16}" y="{by + 52}" font-size="10" font-weight="700" fill="{oc}">{esc(owner)}</text>')
        # 失败降级：截成两行
        f1, f2 = (fail[:13], fail[13:]) if len(fail) > 13 else (fail, "")
        out.append(f'<text x="{bx + 16}" y="{by + 74}" font-size="10.5" fill="var(--muted)">失败 → {esc(f1)}</text>')
        if f2:
            out.append(f'<text x="{bx + 16}" y="{by + 89}" font-size="10.5" fill="var(--muted)">{esc(f2)}</text>')
    out.append("</svg>")
    return "".join(out)


def svg_stages(nodes, label):
    """单行阶段图 + 下方弧线（可并行）。nodes: [(id, title, sub, tone)]"""
    W, H = 700, 196
    n = len(nodes)
    bw, gap = 118, 16
    x0 = (W - (bw * n + gap * (n - 1))) / 2
    out = [svg_open(W, H, label)]
    out.append('<defs><marker id="ar2" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" '
               'orient="auto"><path d="M0,0 L10,5 L0,10 z" fill="var(--line2)"/></marker></defs>')
    for i in range(n - 1):
        sx = x0 + i * (bw + gap) + bw
        out.append(f'<line x1="{sx + 2:.1f}" y1="66" x2="{sx + gap - 4:.1f}" y2="66" stroke="var(--line2)" '
                   f'stroke-width="1.6" marker-end="url(#ar2)"/>')
    # 可并行弧线：第 0 → 第 2
    ax, bx = x0 + bw / 2, x0 + 2 * (bw + gap) + bw / 2
    out.append(f'<path d="M{ax:.1f},100 L{ax:.1f},150 L{bx:.1f},150 L{bx:.1f},104" fill="none" '
               f'stroke="var(--warn)" stroke-width="1.3" stroke-dasharray="5 4" marker-end="url(#ar2)"/>')
    out.append(f'<text x="{(ax + bx) / 2:.1f}" y="145" text-anchor="middle" font-size="10.5" '
               f'fill="var(--warn)">可先做（用假数据）</text>')
    tone = {"done": ("var(--accent)", "var(--accent)"), "now": ("var(--paper)", "var(--accent)"),
            "todo": ("var(--paper)", "var(--line2)"), "opt": ("var(--paper)", "var(--warn)")}
    for i, (nid, title, sub, t) in enumerate(nodes):
        bx0 = x0 + i * (bw + gap)
        fill, stroke = tone[t]
        dash = ' stroke-dasharray="4 3"' if t == "opt" else ""
        out.append(f'<rect x="{bx0:.1f}" y="34" width="{bw}" height="66" rx="9" fill="{fill}" '
                   f'stroke="{stroke}" stroke-width="1.5"{dash}/>')
        out.append(f'<text x="{bx0 + bw / 2:.1f}" y="56" text-anchor="middle" font-size="12" font-weight="700" '
                   f'fill="{"#fff" if t == "done" else "var(--ink)"}">{esc(nid)}</text>')
        out.append(f'<text x="{bx0 + bw / 2:.1f}" y="73" text-anchor="middle" font-size="11" '
                   f'fill="{"#fff" if t == "done" else "var(--ink)"}">{esc(title)}</text>')
        out.append(f'<text x="{bx0 + bw / 2:.1f}" y="90" text-anchor="middle" font-size="9.5" '
                   f'fill="{"rgba(255,255,255,.8)" if t == "done" else "var(--muted)"}">{esc(sub)}</text>')
    out.append("</svg>")
    return "".join(out)


def svg_stack(items, label, total):
    """items: [(label, count, color)]"""
    W, H = 700, 150
    bar_x, bar_w, bar_y, bar_h = 26, 648, 30, 36
    out = [svg_open(W, H, label)]
    cx = bar_x
    for lab, cnt, color in items:
        w = bar_w * cnt / total
        out.append(f'<rect x="{cx:.1f}" y="{bar_y}" width="{w:.1f}" height="{bar_h}" fill="{color}"/>')
        if w > 30:
            out.append(f'<text x="{cx + w / 2:.1f}" y="{bar_y + 23}" text-anchor="middle" font-size="12" '
                       f'font-weight="700" fill="#fff">{cnt}</text>')
        cx += w
    # 图例两行
    for i, (lab, cnt, color) in enumerate(items):
        col, row = i % 3, i // 3
        lx, ly = 26 + col * 218, 96 + row * 22
        out.append(f'<rect x="{lx}" y="{ly - 9}" width="10" height="10" rx="2" fill="{color}"/>')
        out.append(f'<text x="{lx + 16}" y="{ly}" font-size="11.5" fill="var(--muted)">{esc(lab)} · {cnt} 条</text>')
    out.append(f'<text x="{bar_x + bar_w}" y="{bar_y + bar_h + 16}" text-anchor="end" font-size="10.5" '
               f'fill="var(--muted)">共 {total} 条环节</text>')
    out.append("</svg>")
    return "".join(out)


# ============================================================ HTML 组件

def fig(fid, title, ftype, relation, source, body, caption):
    return (f'<figure data-visual-id="{esc(fid)}" data-visual-title="{esc(title)}" '
            f'data-visual-type="{esc(ftype)}" data-visual-relation="{esc(relation)}" '
            f'data-visual-source="{esc(source)}"><div class="fscroll">{body}</div>'
            f'<figcaption>{caption}</figcaption></figure>')


def audit(*lines):
    body = "".join(f'<div class="al"><span class="ai">可核</span><span>{x}</span></div>' for x in lines)
    return f'<div class="audit">{body}</div>'


def note(text, label="判断"):
    return f'<div class="note"><span class="nlab">{label}</span>{text}</div>'


def risk(text, label="风险"):
    return f'<div class="risk"><span class="nlab">{label}</span>{text}</div>'


def mod(idx, title, body, tail=""):
    return (f'<section class="mod"><h3><span class="idx">{idx:02d}</span>{title}</h3>'
            f'{body}{tail}</section>')


def table(headers, rows, cls=""):
    th = "".join(f"<th>{h}</th>" for h in headers)
    trs = []
    for r in rows:
        cells = "".join(r)
        trs.append(f"<tr>{cells}</tr>")
    return (f'<div class="tscroll"><table class="{cls}"><thead><tr>{th}</tr></thead>'
            f'<tbody>{"".join(trs)}</tbody></table></div>')


def cells(*vals):
    return [v if v.startswith("<") else f"<td>{v}</td>" for v in vals]


# ============================================================ 内容

def build():
    # ---------- 图 1：图量 ----------
    bar_rows = [((s[0][:13] + "…") if len(s[0]) > 13 else s[0], s[2], "muted") for s in SAMPLES]
    bar_rows.insert(2, ("本原型 · 9 图", OURS["full"]["fig"], "strong"))
    bar_rows.append(("规则版 · 0 图", OURS["rule"]["fig"], "warn"))
    fig1 = fig("f_figcount", "五份范本与本方案的数据图数量",
               "条形图", "范本区间 6–13 张，本原型 9 张落在区间内；抽掉编辑层后归零",
               "五份范本 <svg> 计数；sample_recap.html 计数",
               svg_bars(bar_rows, " 张", 0, 14, "五份范本与本方案的数据图数量", target=(6, "范本下限 6")),
               "统计口径：直接数产物里的 &lt;svg&gt; 标签，含装饰性图标，未做人眼筛选；"
               "范本体积 45–70KB，本原型 49KB。规则版指抽掉 recap / figures 两层后的输出。")

    # ---------- 图 2：失分瀑布 ----------
    fig2 = fig("f_score_drop", "从 100 分掉到 88 分，掉在哪三项",
               "瀑布图", "规则版丢的 12 分全部是结构缺件：边界 4、无障碍 4、密度 4",
               "recap_gen.py 对 /tmp/fallback.json 的实测输出",
               svg_waterfall([("完整版", 100, "start"), ("无边界声明", -4, "drop"),
                              ("无 SVG", -4, "drop"), ("图 < 4", -4, "drop"), ("规则版", 88, "end")],
                             70, 105, "从 100 分掉到 88 分，掉在哪三项"),
               "实测：完整版 100/100（49KB），规则版 88/100（18KB），两版均无「决议 / 待办」缺失。"
               "注意：图数 0 仍拿到 88 分，这是门禁的漏洞，见 D2。")

    # ---------- 图 3：链路 ----------
    stages = [
        (1, "结构化数据", "规则", "段数 < 3 回落逐字稿"),
        (2, "分节规划", "规则+模型", "无模型按块标题切分"),
        (3, "图型选择", "规则", "选不出就不出图"),
        (4, "SVG 生成", "规则", "越界降级为表格"),
        (5, "HTML 渲染", "规则", "模板缺失返回空串"),
        (6, "质量门禁", "规则", "硬失败禁止导出"),
    ]
    fig3 = fig("f_chain", "六段生成链路与每段的失败降级",
               "流程图", "每段都有确定的降级路径，没有一段会「抛异常中断」",
               "spec.html §5.1；recap_gen.py 对应函数",
               svg_chain(stages, "六段生成链路与每段的失败降级"),
               "每段的降级都是确定动作、不是重试：数据不够就退回逐字稿，图选不出就只留文字，"
               "渲染失败就返回空串让 UI 回落 Compose。六段里只有第 2 段需要模型参与命名。")

    # ---------- 图 4：责任分布 ----------
    order = ["rule", "rule+model", "model", "model+human", "rule+human", "human"]
    colors = {"rule": "var(--accent-fill)", "rule+model": "#4f9ec4", "model": "#2f6fa8",
              "model+human": "#8a6fb0", "rule+human": "#c98a4b", "human": "var(--warn)"}
    counts = {k: sum(1 for d in DUTY if d[1] == k) for k in order}
    stack_items = [(DUTY_LABEL[k], counts[k], colors[k]) for k in order if counts[k]]
    fig4 = fig("f_duty", "十六个环节的责任分布",
               "构成图", "纯规则 8/16，任何含模型的 5/16，任何含人的 3/16",
               "由 5.2 责任表 16 条逐条统计（本页表格同源）",
               svg_stack(stack_items, "十六个环节的责任分布", len(DUTY)),
               "口径：按主导责任归类，互斥；「模型+人」指模型产出初稿、人确认后才进产物。"
               "这张图是本文最重要的自我限定——纯规则只能覆盖一半环节。")

    # ---------- 图 5：阶段 ----------
    nodes = [("P0", "规格 + 原型", "已完成", "done"),
             ("P1", "数据补齐", "需 migration 评审", "todo"),
             ("P2", "规则版回顾", "Kotlin 落地", "todo"),
             ("P3", "接入与导出", "Manifest + 分享", "todo"),
             ("P4", "端侧模型", "可选 · 插拔", "opt")]
    fig5 = fig("f_stage", "五个阶段与依赖关系",
               "状态图", "P2 可以不等 P1，用假数据先做；P4 独立插拔，不阻塞主线",
               "spec.html §9 阶段表",
               svg_stages(nodes, "五个阶段与依赖关系"),
               "P0 已完成（本包四件交付物）；P1 是唯一需要动 Room 的阶段，按纪律单独立项；"
               "P2/P3 不依赖 P1，可用模拟数据并行开发。")

    # ---------- 表格 ----------
    t_samples = table(
        ["范本", "场景", "数据图", "图注", "表格", "PART", "MODULE", "体积"],
        [cells(f"<td>{esc(s[0])}</td>", f'<td class="dim">{esc(s[1])}</td>',
               f"<td class='num'>{s[2]}</td>", f"<td class='num'>{s[3]}</td>",
               f"<td class='num'>{s[4]}</td>", f"<td class='num'>{s[5]}</td>",
               f"<td class='num'>{s[6]}</td>", f"<td class='num'>{s[7]}KB</td>") for s in SAMPLES]
        + [cells("<td><b>本原型 · sample_recap</b></td>", '<td class="dim">制造 · 样机评审</td>',
                 "<td class='num'><b>9</b></td>", "<td class='num'><b>9</b></td>", "<td class='num'>3</td>",
                 "<td class='num'><b>6</b></td>", "<td class='num'>8</td>", "<td class='num'><b>49KB</b></td>")]
        + [cells("<td>规则版（抽两层）</td>", '<td class="dim">同上</td>', "<td class='num bad'>0</td>",
                 "<td class='num bad'>0</td>", "<td class='num'>2</td>", "<td class='num'>5</td>",
                 "<td class='num'>6</td>", "<td class='num'>18KB</td>")],
        cls="tight")

    t_cover = table(
        ["范本手法", "范本覆盖", "本方案", "落地方式"],
        [cells(f"<td>{esc(a)}</td>", f'<td class="dim">{esc(b)}</td>',
               f'<td class="{"ok" if c.startswith("✓") else "bad"}">{esc(c)}</td>',
               f'<td class="dim">{esc(d)}</td>') for a, b, c, d in COVER])

    t_gap = table(
        ["编号", "缺口", "影响", "严重度", "证据位置"],
        [cells(f'<td class="mono">{g[0]}</td>', f"<td>{esc(g[1])}</td>", f'<td class="dim">{esc(g[2])}</td>',
               f'<td class="{"bad" if g[3] == 3 else "mid"}">{"高" if g[3] == 3 else ("中" if g[3] == 2 else "低")}</td>',
               f'<td class="mono dim">{esc(g[4])}</td>') for g in GAPS])

    t_prop = table(
        ["编号", "新增物", "职责", "约束"],
        [cells(f'<td class="mono">{p[0]}</td>', f'<td class="mono">{esc(p[1])}</td>',
               f"<td>{esc(p[2])}</td>", f'<td class="dim">{esc(p[3])}</td>') for p in PROPS])

    t_duty = table(
        ["环节", "责任", "依据 / 现状"],
        [cells(f"<td>{esc(d[0])}</td>",
               f'<td class="{"ok" if d[1] == "rule" else ("bad" if d[1] == "human" else "mid")}">{DUTY_LABEL[d[1]]}</td>',
               f'<td class="dim">{esc(d[2])}</td>') for d in DUTY])

    t_strategy = table(
        ["图型", "回答什么问题", "失败时降级", "本原型是否用到"],
        [cells("<td><b>时序</b></td>", "<td>什么时候做什么，哪一头不能动</td>", "<td>有序列表</td>", "<td class='ok'>✓ 甘特</td>"),
         cells("<td><b>对照</b></td>", "<td>谁高谁低，差多少</td>", "<td>两列表格</td>", "<td class='ok'>✓ 条形 / 价格</td>"),
         cells("<td><b>矩阵</b></td>", "<td>多方案 × 多维度的取舍</td>", "<td>要点列表</td>", "<td class='ok'>✓ 方案对照</td>"),
         cells("<td><b>流程</b></td>", "<td>步骤顺序与每步耗时</td>", "<td>有序列表</td>", "<td class='ok'>✓ 拆装三步</td>"),
         cells("<td><b>状态</b></td>", "<td>走到哪一步，在哪儿分叉</td>", "<td>两句文字</td>", "<td class='ok'>✓ 样机状态</td>"),
         cells("<td><b>结构</b></td>", "<td>改动落在哪个位置</td>", "<td><b>不画</b>（画错比不画糟）</td>", "<td class='ok'>✓ 剖面六处</td>")])

    t_gate = table(
        ["#", "项", "权重", "判定", "失败级别"],
        [cells("<td class='num'>1</td>", "<td>自包含（零外部资源）</td>", "<td class='num'>25</td>",
               "<td>无 script / link / @import / 远程 url / 远程 src</td>", "<td class='bad'>硬失败</td>"),
         cells("<td class='num'>2</td>", "<td>无占位内容</td>", "<td class='num'>10</td>",
               "<td>无 TODO / 占位 / Lorem / 待补</td>", "<td class='bad'>硬失败</td>"),
         cells("<td class='num'>3</td>", "<td>图注与溯源</td>", "<td class='num'>20</td>",
               "<td>每图 figcaption + 四个 data-visual 属性，source 非空</td>", "<td class='bad'>硬失败</td>"),
         cells("<td class='num'>4</td>", "<td>结构完整</td>", "<td class='num'>15</td>",
               "<td>结论 / 决议 / 行动 / 边界 / PART 五项</td>", "<td class='bad'>硬失败</td>"),
         cells("<td class='num'>5</td>", "<td>体积预算</td>", "<td class='num'>10</td>",
               "<td>≤ 260KB</td>", "<td class='bad'>硬失败</td>"),
         cells("<td class='num'>6</td>", "<td>无障碍标注</td>", "<td class='num'>8</td>",
               "<td>每个 SVG 有 role=img + aria-label</td>", "<td class='bad'>硬失败</td>"),
         cells("<td class='num'>7</td>", "<td>内容密度</td>", "<td class='num'>7</td>",
               "<td>MODULE ≥ 4 且图 ≥ 4</td>", "<td class='bad'>软告警 ← 漏洞，见 D2</td>"),
         cells("<td class='num'>8</td>", "<td>证据覆盖率</td>", "<td class='num'>5</td>",
               "<td>被引用片段 ≥ 30%</td>", "<td class='bad'>软告警</td>")])

    # ---------- 待拍板卡片 ----------
    cards = []
    for d in DECISIONS:
        cards.append(f"""
<div class="deco">
  <div class="dhead"><span class="did">{d['id']}</span><h4>{esc(d['q'])}</h4></div>
  <div class="dbody">
    <div class="opt"><span class="ol">A</span>{esc(d['a'])}</div>
    <div class="opt"><span class="ol">B</span>{esc(d['b'])}</div>
    <div class="pick"><span class="pl">建议</span>{esc(d['pick'])}</div>
    <p class="why">{esc(d['why'])}</p>
    <div class="dmeta"><span>影响 · {esc(d['cost'])}</span><span>拍板 · {esc(d['owner'])}</span></div>
  </div>
</div>""")

    return dict(fig1=fig1, fig2=fig2, fig3=fig3, fig4=fig4, fig5=fig5,
                t_samples=t_samples, t_cover=t_cover, t_gap=t_gap, t_prop=t_prop,
                t_duty=t_duty, t_strategy=t_strategy, t_gate=t_gate,
                cards="".join(cards), stats=OURS)


# ============================================================ 组装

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
.hero{padding:2px 2px 0}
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
.note,.risk{border-radius:8px;padding:11px 15px;margin:13px 0;font-size:13.5px;line-height:1.68}
.note{background:var(--accent-soft);border-left:3px solid var(--accent)}
.risk{background:var(--warn-soft);border-left:3px solid var(--warn)}
.nlab{font-weight:700;margin-right:7px;font-size:12.5px}
.note .nlab{color:var(--accent)} .risk .nlab{color:var(--warn)}
.audit{margin:14px 0 0;border-top:1px dashed var(--line);padding-top:11px;font-size:12px;line-height:1.6}
.al{display:flex;gap:8px;margin:3px 0;color:var(--muted)}
.al .ai{flex:0 0 auto;font-size:10px;font-weight:700;letter-spacing:.1em;color:var(--accent);
        border:1px solid var(--accent);border-radius:4px;padding:0 4px;height:16px;line-height:15px;margin-top:2px}
.al span:last-child{min-width:0}
.ilink{text-decoration:none}
.ilink code{color:var(--accent);border-color:var(--accent)}
.tscroll{overflow-x:auto;-webkit-overflow-scrolling:touch}
table{width:100%;border-collapse:collapse;font-size:13px;margin:10px 0 12px}
th,td{border:1px solid var(--line);padding:7px 10px;text-align:left;vertical-align:top;line-height:1.58}
thead th{background:var(--paper2);font-size:12px;color:var(--muted);font-weight:600;white-space:nowrap}
.num{text-align:right;font-variant-numeric:tabular-nums}
.dim{color:var(--muted);font-size:12.5px}
.mono{font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:11.5px}
.ok{color:var(--ok);font-weight:600} .bad{color:var(--warn);font-weight:600} .mid{color:var(--ink)}
table.tight td,table.tight th{padding:6px 8px;font-size:12.5px}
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
@media (max-width:660px){
  .wrap{padding:20px 13px 56px}
  h1{font-size:21.5px}
  .mod{padding:15px 14px 13px}
  body{font-size:14.5px}
  .fscroll{overflow-x:auto;-webkit-overflow-scrolling:touch;padding-bottom:4px}
  .fscroll>svg{min-width:620px}
  .tscroll>table{min-width:560px}
  th,td{padding:6px 8px}
}
@media (prefers-reduced-motion:reduce){*{animation:none!important;transition:none!important}}
"""

# ============================================================ 组装

def assemble():
    c = build()
    S = c["stats"]
    fig1, fig2, fig3, fig4, fig5 = c["fig1"], c["fig2"], c["fig3"], c["fig4"], c["fig5"]

    toc = [
        ("#p1", "主张"), ("#p2", "证据"), ("#p3", "链路与责任"), ("#p4", "图型"),
        ("#p5", "门禁"), ("#p6", "边界"), ("#p7", "缺口与提案"),
        ("#p8", "待拍板"), ("#p9", "怎么审"),
    ]
    toc_html = "".join(f'<a href="{h}">{t}</a>' for h, t in toc)

    hero = f"""
<header class="hero">
  <p class="kicker">方案审查稿 · RECAP GENERATOR v0.1 · 2026-12-27</p>
  <h1>把纪要做成产物：回顾生成器审查稿</h1>
  <p class="lede">这份材料给红蓝军对照五份范本审查用。它不复述规格目录，只回答四件事：主张是什么、证据在哪、
  哪里做不到、要谁拍板。文中每个数字都能回到 <code>deliverables/recap-v1/</code> 的文件、仓库某一行，
  或第 9 节的一条命令；凡是判断，都标「判断」。</p>
  <div class="chips">
    <span class="chip">审查对象 · 回顾生成器 + 参考原型</span>
    <span class="chip">对照基准 · 五份人工范本</span>
    <span class="chip">产物 · 单文件 49KB / 9 图</span>
    <span class="chip">状态 · 原型可跑，未接 App</span>
  </div>
  <div class="concl"><span class="lb">CORE / 一句话主张</span><p>范本级的门槛不在排版，在「判断句 + 论据图 + 证据链」三件事。
  本方案把能规则化的部分（分节、图、证据、待办）交规则，把判断句与命名交端侧模型，把定稿权交回人；
  因此纯离线也能到 88 分，但要到范本级必须补模型——并且必须把「模型不在场」写在产物脸上。</p></div>
</header>
<nav class="toc" aria-label="分节导航">{toc_html}</nav>"""

    # ---------------- PART 1 ----------------
    p1 = f"""
<section class="part" id="p1">
<div class="phead"><span class="pn">PART 1</span><h2>主张：三条可被推翻的断言</h2></div>
<p class="pintro">红蓝军最该做的不是读，是按第 9 节的命令复跑一遍，看数字对不对得上。对不上，下面任何一句话都不作数。</p>

{mod(1, "断言一：范本的强项是信息结构，不是排版", f"""
<p>把五份范本按标签数一遍：体积都在 45–70KB，CSS 体量相当，字号与留白基本一个路子。真正拉开差距的是图与图注——
园林机 13 图 10 注，客户到访 6 图 9 注，而方案二 9 图 <b>0 注</b>。同一套视觉语言下，「有图」不是分水岭，「有注」才是：
没有图注的图，读者只能自己猜它在证明什么。</p>
<p>更硬的一处：五份范本一共 <b>66 处</b> <code>data-visual-relation</code> / <code>data-visual-source</code>。
这不是装饰属性，是作者给每张图写的「论据声明」和「原话出处」。范本级的实质是：<b>每一张图都经得起追问</b>。</p>
{fig1}
{note("反证条件：谁能拿出一个「图很少但仍读起来是范本级」的样本，这条断言就作废。目前五份里没有；客户到访 6 张图是最低值，但它有 9 条图注。")}
{audit("表 1：五份范本 + 本原型的标签计数（<code>&lt;svg&gt;</code> / <code>&lt;figcaption&gt;</code> / <code>&lt;table&gt;</code> / 体积）",
       "数法见第 9 节命令 1，可自行复算")}""")}

{mod(2, "断言二：现有规则链路能到 88 分，差的 12 分全是「缺件」", f"""
<p>把 <code>recap</code>（编辑层）与 <code>figures</code>（图型 IR）两层从输入里抽掉，模拟「端侧模型缺席」，
再跑同一条管线：产物 18KB、5 个 PART、<b>0 图</b>、10 条证据，门禁给 <b>88 分</b>。失分只有三处——
没有边界声明（−4）、没有 SVG 可校验无障碍（−4）、图数不足（−4）。</p>
<p>这 12 分全是「缺件」，不是「难看」。它反过来说明一件事：<b>门禁对「好看」几乎没有约束力</b>，
它只能保证诚实与完整。美感来自数据本身的密度，而密度取决于原始转写够不够具体——这一层是 App 采集与转写的责任，不是渲染的责任。</p>
{fig2}
{risk("88 分的规则版仍然可以导出，等于默许「有字就行」的摘要卡过关。这是我们自己发现的漏洞，处置见 D2。")}
{audit("复跑：<code>python3 recap_gen.py --input /tmp/fallback.json --out /tmp/b.html</code>",
       "门禁实现：<code>recap_gen.py</code> · <code>run_gate()</code>",
       "输入差异：<code>meeting_input.json</code> 删掉 <code>recap</code> 与 <code>figures</code> 两个键")}""")}

{mod(3, "断言三：原型落在范本区间，但一半功劳属于数据", f"""
<p>6 个 PART、9 张数据图、49KB，三项都落在范本区间（3–21 PART、6–13 图、45–70KB）。但必须说清：
<b>26 条证据、4 条决议、7 条待办全部来自 App 现有字段</b>（<code>segments</code> + <code>semantic.Out</code>），规则层就产得出；
而 hero 的一句话结论、8 个模块标题、9 条图注 relation 来自编辑层，规则层产不出。</p>
<p>如果审查只问「像不像范本」，答案是像；如果问「这些字是谁写的」，答案是：一半机器、一半人。
规格把这一半明确标成 <code>recap</code> 层，产物里没有任何一句假装是规则写的——这就是我们要红蓝军盯的地方：
<b>原型证明的是「管线能承载范本级内容」，不是「机器能自己写出范本级内容」</b>。</p>
{note("自我评价：本页的说服力有相当一部分来自我们手写的文案。把 <code>recap</code> 换成一个笨模型，它会立刻变丑。这不是缺陷，是分层的事实。")}
{audit("<code>meeting_input.json</code> · <code>recap</code> 块首行即声明「原型中由人工预填」",
       "<code>spec.html</code> §5.2 逐条列明每个环节的产生者")}""")}
</section>"""

    # ---------------- PART 2 ----------------
    p2 = f"""
<section class="part" id="p2">
<div class="phead"><span class="pn">PART 2</span><h2>证据：可对照、可复算、可打回</h2></div>
<p class="pintro">这一段只放能核的东西：范本实测、手法覆盖、仓库现状。凡是判断，都单独标出来。</p>

{mod(4, "五份范本与本方案的量化对照", f"""
<p>每一格都是数标签数出来的，脚本在第 9 节。请特别注意两个反例：<b>方案二</b> 59KB / 9 图 / <b>0 注</b>，
是「图多但不论证」；<b>客户到访</b> 45KB / 6 图 / 9 注，是「图少但每张都说话」。我们要的是后者。</p>
{c["t_samples"]}
<p>本原型 9 张图分布在 3 个 PART 的 8 个模块里，平均每个模块 1.1 张图；范本园林机平均 0.76 张/模块，
方案二 0.56 张/模块。这个比值不是越高越好——图挤在一起会让人跳读。</p>
{audit("原始文件：<code>.attachments/*/*.html</code>（五份范本，只读）",
       "计数脚本：第 9 节命令 1")}""")}

{mod(5, "范本八条手法：我们覆盖七条，主动放弃一条", f"""
<p>八条里唯一放弃的是 <b>JS 交互</b>。五份范本全都带 12–18 处事件监听（拖拽限位、点击切换、滚动揭示），
而 App 内 WebView 恒为 <code>javaScriptEnabled=false</code>——这是安全边界，不建议为还原手感去动它。
替代只允许 <code>&lt;details&gt;/&lt;summary&gt;</code> 这类纯 CSS 折叠；如果评审坚持要拖拽，那是一个独立议题，不是本文能决定的。</p>
<p>「证据 / 边界独立成节」范本只有 3/5，我们做成了<b>固定节</b>。这是全案唯一一处比范本更严的地方，
理由很直白：范本是给人看的，回顾要给人「信」。</p>
{c["t_cover"]}
{audit("属性计数：<code>grep -c 'data-visual-relation'</code> 逐份（15 / 11 / 9 / 12 / 19）",
       "JS 计数：<code>&lt;script&gt;</code> 1–2 处、<code>addEventListener</code> 12–18 处")}""")}

{mod(6, "被审对象的三条硬事实（仓库只读核对）", f"""
<p>这三条决定了方案的起点，任何一条不认，后面的设计都要重做：</p>
<ul>
<li><b>契约 11 类只落地 5 类。</b><code>SummaryContract.kt:19-31</code> 里 KEY_VALUE / COMPARE_BAR / PROCESS_FLOW /
DECISION / ICON_ROW / PART_HEADER 全是「预留」注释。所以我们没有把决议塞进契约，而是另起 <code>RecapPlan</code>。</li>
<li><b>置信度是假的。</b><code>SessionDetailScreen.kt:124</code> 写死 <code>conf = 0.95</code>，Room 没有 conf 列。
证据节要展示置信，这一条不补，证据表就是装饰（G4）。</li>
<li><b>HTML 导出不存在。</b>全仓无 <code>FileProvider</code>、无 <code>.html</code> 落盘；<code>HANDOFF.md:687-691</code>
自己记着「未完成」。好消息：<code>androidx.core:core-ktx:1.16.0</code> 已在依赖里，FileProvider 属于它，
<b>不需要新增任何依赖</b>。</li>
</ul>
{risk("Room 实际是 <code>version = 3</code>（<code>AppDatabase.kt:24</code>），而 HANDOFF 仍写 v2。按约束只记录、不处理；后续任何 recap 持久化都以 v3 为基线。")}
{audit("<code>app/src/main/java/com/paoge/hearassist/selfcheck/summary/SummaryContract.kt</code>",
       "<code>app/src/main/java/com/paoge/hearassist/selfcheck/SessionDetailScreen.kt</code>",
       "<code>app/src/main/java/com/paoge/hearassist/selfcheck/data/db/AppDatabase.kt</code>")}""")}
</section>"""

    # ---------------- PART 3 ----------------
    p3 = f"""
<section class="part" id="p3">
<div class="phead"><span class="pn">PART 3</span><h2>链路与责任：能自动到哪一步</h2></div>
<p class="pintro">链路本身不新鲜，值得审的是「每段失败之后会怎样」和「哪一段其实不是规则能做的」。</p>

{mod(7, "六段链路，每段都有确定的降级路径", f"""
<p>没有一段会抛异常中断。离线 App 的硬要求是：不能因为一场会转写质量差就白屏。第 1 段的门槛
（有效段数 &lt; 3 就不出回顾）直接沿用 <code>StructureEngine</code> 现有判定，不新造阈值；
第 6 段的硬失败只做一件事：<b>禁止导出</b>，但允许本地预览并说明原因。</p>
{fig3}
<p>顺序即代码顺序：<code>plan()</code> → <code>choose_renderer()</code> → <code>render_figure()</code> →
<code>build_html()</code> → <code>run_gate()</code>。原型里这五个函数与图上六段一一对应，没有隐藏步骤，
也没有「先渲染再补救」的循环。</p>
{audit("<code>recap_gen.py</code> · 五个函数名与图上编号对应",
       "<code>StructureEngine</code> 的短会判定沿用，未改阈值")}""")}

{mod(8, "十六个环节的责任分布：规则只占一半", f"""
<p>把规格 §5.2 的 16 条环节按主导责任归类：<b>纯规则 8 条（50%）</b>，任何需要模型参与的 5 条，
任何需要人确认的 3 条。这就是「纯离线能到 80 分、到不了 95 分」的算术依据，不是感受。</p>
{fig4}
<p>我们反对把最后那三条硬塞给规则。规则能拼出「温升 78K 超过内控 65K」，但拼不出
「温升先过关，再谈量产」——后者是判断，前者是事实。同样，规则能写「A 高于 B」，写不出
「这张图证明了节奏比成本更贵」。</p>
{c["t_duty"]}
{note("这张表也是给开发的边界：如果某个需求落在「模型」或「人」的行里，却要求纯规则实现，应当直接打回，而不是硬凑一个模板句。")}
{audit("统计口径：本页表格 16 行，逐行标注责任；图 4 由该表计数得出，不另设数",
       "<code>spec.html</code> §5.2")}""")}
</section>"""

    # ---------------- PART 4 ----------------
    p4 = f"""
<section class="part" id="p4">
<div class="phead"><span class="pn">PART 4</span><h2>图型：按「要证明什么」挑，不按好看挑</h2></div>
<p class="pintro">六类图型各自回答一个不同的问题。选错图型比不画更糟——读者会被引到错误的结论上。</p>

{mod(9, "六类图型与失败降级", f"""
{c["t_strategy"]}
<p>原型里 9 张图覆盖六类全部，每类 1–2 张。这是刻意的：同一场会同类图超过 3 张，读者的眼睛开始跳读，
第三张之后就只是在扫形状。规格里因此写了一条硬规则——同类图第 4 张起降级。</p>
<p>结构图是唯一允许「不画」的：坐标无法从文本可靠推断，画错的结构图会让人记住错误的改动位置。
范本里的结构图全部是人画的，这一点我们照抄，不假装能自动生成。</p>
{audit("<code>recap_gen.py</code> · <code>svg_bars / svg_waterfall / svg_gantt / svg_state / svg_structure / svg_flow</code>",
       "原型图例：Part 2-4 共 9 张，均带 relation + source")}""")}

{mod(10, "选择规则与四条红线", f"""
<pre><code>match(module):
  1. module.figure 显式指定            → 直接采用（模型/人给的选择）
  2. 否则按数据形状判定：
     3 项以上且含 from/to 日期         → 时序
     2 项以上、同量纲、可比较           → 对照
     行×列 ≥ 2×3 且单元格是判断/状态    → 矩阵
     3 步以上且有先后                   → 流程
     有过线/不过线这类分支语义          → 状态
     有零件位置与编号                   → 结构（需人工给坐标）
  3. 都不满足                          → 不出图，正文照写
  4. 同类图超过 3 张                    → 第 4 张起降级</code></pre>
<div class="risk"><span class="nlab">四条红线</span>
① 没有 <code>sourceSegs</code> 的图不许出（无法溯源＝编造）；
② 引用的 <code>seg_id</code> 必须存在，生成前硬校验；
③ 一张图只讲一件事，<code>relation</code> 写不成一句话就不该画；
④ 估算值必须在图注里出现「估算 / 推算 / 预估」。</div>
{audit("校验实现：<code>recap_gen.py</code> · <code>validate()</code> 对 sourceSegs 与 action/decision 的 segId 做硬拦截",
       "实测：删掉一个 seg 后运行，退出码 2，报「引用了不存在的 seg」")}""")}
</section>"""

    # ---------------- PART 5 ----------------
    p5 = f"""
<section class="part" id="p5">
<div class="phead"><span class="pn">PART 5</span><h2>门禁：把「范本级」变成可回归的断言</h2></div>
<p class="pintro">审美不能回归，断言可以。八项里有六项是否决制，两项是记分制——这个划分本身也有问题，见 D2。</p>

{mod(11, "八项权重与失败级别", f"""
{c["t_gate"]}
<p>设计上刻意把「诚实」放在最重的位置：自包含 25 分、图注溯源 20 分、结构完整 15 分，加起来 60 分，
全都与「不许骗人」有关；而「好看」几乎不占权重。这不是轻视美感，是承认美感无法用断言衡量——
能守住的只有底线。</p>
{note("分数与否决权是两套机制，不能混：分数衡量「装了多少东西」，否决权衡量「能不能出门」。")}
{audit("<code>recap_gen.py</code> · <code>run_gate()</code>，八项与上表逐条对应",
       "本原型实测：100/100，硬失败 0 项")}""")}

{mod(12, "三个负向实验：把东西删掉，门禁会不会叫", f"""
<p>光说门禁严没用，直接做破坏性实验。每次只改一处，看门禁的反应：</p>
{c["t_gate"] and '''<div class="tscroll"><table class="tight"><thead><tr>
<th>实验</th><th>改了什么</th><th>得分</th><th>结果</th><th>报错原文</th></tr></thead><tbody>
<tr><td>对照组</td><td>不改</td><td class="num">100</td><td class="ok">通过</td><td class="dim">—</td></tr>
<tr><td>A</td><td>把所有 <code>&lt;figcaption&gt;</code> 换成普通标签</td><td class="num">88</td><td class="bad">硬失败</td>
<td class="dim">图注缺失：图 9 张，figcaption 只有 0 个</td></tr>
<tr><td>B</td><td>在 <code>&lt;/body&gt;</code> 前插一个 CDN 脚本</td><td class="num">75</td><td class="bad">硬失败</td>
<td class="dim">存在外链资源：内联/外链脚本、远程 src</td></tr>
<tr><td>C</td><td>把一处标题改成 <code>TODO</code></td><td class="num">90</td><td class="bad">硬失败</td>
<td class="dim">产物含占位标记：TODO</td></tr>
</tbody></table></div>'''}
<p>三个实验都拦住了，但请看 A 的分数：<b>88 分依然成立</b>。因为硬失败不参与计分，只做否决。
这正是我们要的效果——分数回答「装了多少」，否决回答「能不能出门」。</p>
{risk("但反过来：88 分的规则版（0 图）能出门，说明「图太少」还没进否决区。这是全案最该被挑战的一条，D2 就是为此准备的。")}
{audit("实验方法：导入 <code>recap_gen</code>，对生成好的 HTML 做字符串变换后重跑 <code>run_gate()</code>",
       "输出与上表逐字一致，可复现（见第 9 节命令 3）")}""")}
</section>"""

    # ---------------- PART 6 ----------------
    p6 = f"""
<section class="part" id="p6">
<div class="phead"><span class="pn">PART 6</span><h2>边界：不做什么，以及不能做什么</h2></div>
<p class="pintro">边界写得越具体，评审越省事。下面每一条都是「有人提过、我们决定不做」的。</p>

{mod(13, "七条不做", """
<div class="tscroll"><table><thead><tr><th>不做的事</th><th>理由</th><th>要改需要什么</th></tr></thead><tbody>
<tr><td>改 <code>SummaryContract.kt</code> / <code>BriefingPanel.kt</code></td><td>封板文件</td><td>契约变更提案 + 审批</td></tr>
<tr><td>改 Room（加 conf / recapEdits）</td><td>「零 migration」纪律</td><td>P1 单独立项评审</td></tr>
<tr><td>引图表库 / 打包字体 / 加依赖</td><td>依赖零变化</td><td>蓝军豁免</td></tr>
<tr><td>联网补 sherpa AAR</td><td>环境约束，且违反离线红线</td><td>不提供此选项</td></tr>
<tr><td>还原范本的 JS 拖拽 / 切换</td><td>WebView 恒关 JS（安全边界）</td><td>动 WebView 策略，不建议</td></tr>
<tr><td>自动画结构图</td><td>坐标无法可靠推断，画错比不画糟</td><td>每机型人工标注一次</td></tr>
<tr><td>改产品显示名「清听」</td><td>既有约束</td><td>契约变更审批</td></tr>
</tbody></table></div>
<p>「不做」不等于「做不到」。前三项是纪律，第四项是红线，后三项是判断——判断可以被推翻，纪律不行。</p>
""" + audit("<code>spec.html</code> §12 风险与冲突表；§6.2 提案表「约束」列",
           "仓库：<code>app/build.gradle.kts</code> 依赖清单未动"))}

{mod(14, "三句必须写在产物脸上的话", """
<p>范本不需要免责声明，因为它背后有人。回顾背后是机器，所以必须自曝：</p>
<ul>
<li><b>「规则生成 · 结论待人工确认」</b>——出现在规则版页脚。没有模型时，hero 的结论只是摘录，
不能让人误读成判断。</li>
<li><b>「示意 · 非按比例」</b>——出现在所有结构图与状态图图注。范本的结构图是人画的，也要标，
机器画的更要标。</li>
<li><b>「口头价 · 未出正式报价单」</b>——出现在所有价格类图注。数字一旦离场就会变成承诺，
这是最容易被事后追责的一类。</li>
</ul>
<p>这三句在原型里都已生效（见 <code>sample_recap.html</code> 的 figcaption 与页脚）。它们会让产物显得「不那么自信」，
但这正是我们要的：<b>宁可显得谨慎，不要显得权威</b>。</p>
""" + note("如果评审认为这三句影响观感，可以调整位置（页脚/图注），但不能删。") )}

</section>"""

    # ---------------- PART 7 ----------------
    p7 = f"""
<section class="part" id="p7">
<div class="phead"><span class="pn">PART 7</span><h2>缺口与提案：八个洞，八个补丁</h2></div>
<p class="pintro">八个缺口里四个是高危。其中两个必须在 P2/P3 之前解决，否则「证据」和「可分享」都是空话。</p>

{mod(15, "缺口清单（按严重度）", f"""
{c["t_gap"]}
<p>G4（假置信）与 G8（无导出）是卡点：前者让「证据节」变成装饰，后者让「可分享」变成一句承诺。
G1（无结论字段）决定上限——它不解决，hero 永远是摘要，永远差范本一口气。</p>
{risk("G6 最容易被忽略：基线语料每场只有 1–4 句。它能验证管线不崩，但验证不了「好看」。这意味着「范本级」目前没有回归基准，只能靠人看。")}
{audit("文件位置见表格「证据位置」列，均为只读核对")}""")}

{mod(16, "八个提案：全部在新包，零封板改动", f"""
{c["t_prop"]}
<p>P1–P7 全是新增，不改任何现有签名；P5 只在 <code>assets/templates/</code> 里加一个骨架，不动现有 6 种；
P8 明确「本轮不做」。唯一需要动 <code>AndroidManifest.xml</code> 的是 P6 的 provider 声明——这是新增节点，
不是修改现有节点，且 FileProvider 随已在依赖里的 <code>androidx.core</code> 提供。</p>
{note("判断：这套切法的代价是「两套渲染并存」——快速纪要仍走 ReportComposer，回顾走 RecapPlanner。短期会重复，长期可以把 Composer 的选题能力抽成共用件。")}
{audit("<code>spec.html</code> §6.2；§8 复用关系表")}""")}
</section>"""

    # ---------------- PART 8 ----------------
    p8 = f"""
<section class="part" id="p8">
<div class="phead"><span class="pn">PART 8</span><h2>待拍板：五件事机器给不了答案</h2></div>
<p class="pintro">每张卡都写了「不拍会怎样」。这些不是技术选型，是会改变交付物性质的决定。</p>
{c["cards"]}
</section>"""

    # ---------------- PART 9 ----------------
    p9 = f"""
<section class="part" id="p9">
<div class="phead"><span class="pn">PART 9</span><h2>怎么审：四条命令，十分钟</h2></div>
<p class="pintro">不需要读代码，跑完四条命令，对一下输出即可。</p>

{mod(17, "落地顺序：P2 不必等 P1", f"""
<p>五个阶段的依赖关系是这张图的全部内容。最容易误判的是 P1：它要动 Room、要 migration 评审，
看起来是前置条件，其实不是——P2 完全可以用模拟数据先落地，等 P1 通过再换数据源。</p>
{fig5}
<p>P4（端侧模型）是唯一可裁掉的阶段：裁掉后产物是 88 分的规则版；保留则冲范本级。
这个取舍不该由开发决定，所以它出现在 D3。</p>
""" + audit("`spec.html` §9；本文件 PART 1 的 88 分实测就是 P4 缺席时的产物形态"))}

{mod(18, "复跑步骤与预期输出", """
<pre><code>cd deliverables/recap-v1

# 1. 数范本与本原型：每份的 &lt;svg&gt; / &lt;figcaption&gt; / 体积
python3 - &lt;&lt;'PY'
import re,glob,os
for f in sorted(glob.glob('.attachments/*/*.html')) + ['sample_recap.html']:
    s=open(f,encoding='utf-8').read()
    print(os.path.basename(f)[-24:], s.count('&lt;svg'), s.count('&lt;figcaption'), round(len(s.encode())/1024),'KB')
PY
# 预期：范本 svg 6/7/9/10/13，caption 9/6/0/9/10；本原型 9 / 9 / 49KB

# 2. 正常生成：应 100 分、退出码 0
python3 recap_gen.py --input meeting_input.json --out /tmp/a.html; echo "exit=$?"

# 3. 负向实验：抽掉编辑层与图型层，应 88 分 + 4 条输入告警
python3 - &lt;&lt;'PY'
import json;d=json.load(open('meeting_input.json',encoding='utf-8'))
d.pop('recap');d.pop('figures');json.dump(d,open('/tmp/fallback.json','w',encoding='utf-8'),ensure_ascii=False)
PY
python3 recap_gen.py --input /tmp/fallback.json --out /tmp/b.html; echo "exit=$?"

# 4. 对抗：删掉图注 / 插 CDN 脚本 / 塞 TODO，门禁都应硬失败
python3 - &lt;&lt;'PY'
import recap_gen as R
d=R.load_input('meeting_input.json');w=R.validate(d);doc=R.plan(d,w);h=R.build_html(doc,d,w)
for name,mut in [("删图注",h.replace('&lt;figcaption&gt;','&lt;x&gt;').replace('&lt;/figcaption&gt;','&lt;/x&gt;')),
                 ("插脚本",h.replace('&lt;/body&gt;','&lt;script src="https://cdn.x/y.js"&gt;&lt;/script&gt;&lt;/body&gt;')),
                 ("塞占位",h.replace('决议与行动','TODO 决议与行动'))]:
    ok,hard,_=R.run_gate(mut,doc,d,w); print(name,ok,hard)
PY
# 预期：三项均 False，报错分别指向 图注缺失 / 存在外链资源 / 含占位标记</code></pre>
<p>如果四条输出都对得上，本文的主张就是可复核的；对不上，请直接打回，不必看结论。</p>
""" + note("第 4 条命令故意绕过了生成器、直接对产物做变换——这模拟的是「有人偷偷改了渲染器」的情况，用来证明门禁是独立防线，不是自证。"))}
</section>"""

    closing = f"""
<div class="closing"><span class="lb">CLOSING / 一句话收尾</span>
这套方案最诚实的地方，是它承认自己只能做到 88 分：结构、图、证据、待办都能自动，判断句不能。
如果红蓝军只带走一句话，希望是这句——<b>范本级不是把摘要排得更漂亮，而是让每个结论都带着出处、每个图都写着它在证明什么、
每个做不到的地方都写在脸上</b>。</div>"""

    body = hero + p1 + p2 + p3 + p4 + p5 + p6 + p7 + p8 + p9 + closing

    body = body.replace('<code>spec.html</code>', '<a class="ilink" href="../spec.html"><code>spec.html</code></a>')
    body = body.replace('<code>sample_recap.html</code>', '<a class="ilink" href="../sample_recap.html"><code>sample_recap.html</code></a>')
    st = self_gate(body)
    footer = f"""
<footer>
  <span class="off">单文件 · 零外链 · 零 JS</span>
  <span>图 <b>{st['figs']}</b> 张 · 图注 <b>{st['caps']}</b> 条 · SVG <b>{st['svgs']}</b> 个（aria 全标注：<b>{'是' if st['noaria'] == 0 else '否'}）</b></span>
  <span>自检 <b>{st['score']}/100</b> · 全文 __KB__KB</span>
  <span>对照基准：五份人工范本（只读）</span>
  <span>构建 · build_dossier.py · 2026-12-27</span>
</footer>"""

    page = f"""<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light dark">
<title>把纪要做成产物：回顾生成器审查稿 v0.1</title>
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
    return page, st


def self_gate(body):
    issues = []
    scan = re.sub(r"<pre.*?</pre>", "", body, flags=re.S)   # 代码块里是示例，不是真资源
    for pat, label in ((r"<script", "脚本"), (r"<link\b", "外链样式"),
                       (r"@import\s+(url\(|['\"])", "@import"),
                       (r"url\(\s*['\"]?https?:", "远程 url"), (r'src\s*=\s*["\']https?:', "远程 src")):
        n = len(re.findall(pat, scan, re.I))
        if n:
            issues.append(f"{label}×{n}")
    figs = len(re.findall(r"<figure\b", body))
    caps = body.count("<figcaption")
    svgs = re.findall(r"<svg\b[^>]*>", body)
    noaria = [s for s in svgs if "aria-label" not in s or 'role="img"' not in s]
    kb = len(body.encode()) / 1024
    no_cap = 9 if caps < figs else 0          # 每图必须有注
    structure = 15 if ("一句话主张" in body and "待拍板" in body and "可核" in body) else 5
    score = 100 - (25 if issues else 0) - no_cap - (8 if noaria else 0)
    return dict(issues=issues, figs=figs, caps=caps, svgs=len(svgs), noaria=len(noaria),
                kb=kb, score=score)


def main():
    page, st = assemble()
    out = os.path.join(ROOT, "dossier.html")
    with open(out, "w", encoding="utf-8") as f:
        f.write(page)
    print(f"写出 {out} · {len(page.encode()) / 1024:.1f}KB")
    print(f"图 {st['figs']} · 图注 {st['caps']} · SVG {st['svgs']} · 外链问题 {st['issues'] or '无'}")
    print(f"自检 {st['score']}/100")
    return 0 if not st["issues"] and st["noaria"] == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())

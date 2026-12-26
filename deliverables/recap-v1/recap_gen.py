#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
清听 · 会议回顾离线生成器（参考实现 / reference implementation）
================================================================

输入：一场结构化会议数据（App 现有形状：SessionEntity + transcript_segments +
      SummaryContract.SummaryBlock + SemanticEngine.Out），外加两层本提案新增的
      中间产物 —— figures（图型 IR）与 recap（编辑层）。
输出：单文件、自包含、零外部依赖的 HTML 回顾（可 WebView 预览 / 可直接分享）。

设计约束（与规格一致）：
  * 100% 离线：不读网络、不引 CDN、不加载外部字体与脚本；产物内联 CSS + 内联 SVG。
  * 零第三方库：只用 Python 标准库，便于把同一套规则逐条移植到 Kotlin。
  * 不写死内容：所有数字、条数、图型尺寸都从输入算；换一场会即换一份产出。
  * 产物不带 JS：App 的纪要 WebView 恒为 javaScriptEnabled=false，交互一律走 CSS。

用法：
  python3 recap_gen.py --input meeting_input.json --out sample_recap.html
  python3 recap_gen.py --input meeting_input.json --out /tmp/x.html --strict

退出码：0 = 通过质量门禁；1 = 硬门禁失败；2 = 输入非法。
"""

from __future__ import annotations

import argparse
import hashlib
import html as htmlmod
import json
import os
import re
import sys
from datetime import date, datetime

# =============================================================================
# 0 · 输出规格常量（规格书 §2 的可执行版本）
# =============================================================================

GEN_NAME = "清听 · 离线回顾生成器"
GEN_VERSION = "0.1.0"
SCHEMA_IN = "hearassist.recap.input/0.1"

# 六类图型 → 人话名（写进 data-visual-type，供无障碍与二次编辑识别）
FIG_TYPE_LABEL = {
    "bars": "条形图",
    "waterfall": "瀑布图",
    "gantt": "时序图",
    "state": "状态图",
    "structure": "结构示意图",
    "flow": "流程图",
    "matrix": "对照矩阵",
    "compare": "对照表",
}

# 规则层负责的术语强调（不改变原文，只加粗）
DEFAULT_TERMS = [
    "方案 B", "方案 A", "方案 C", "风道改型", "导流筋", "侧开盖",
    "20V 双包", "40V 单包", "CE 认证", "MOQ", "T1", "T2",
]

NUM_UNIT_RE = re.compile(
    r"(?<![\w./])(\d+(?:\.\d+)?)\s*(K|mm|CFM|W|A|g|°C|台|元|天|周|小时|分钟|秒|个点|%)"
)

HARD_MAX_BYTES = 260 * 1024  # 单文件预算：260KB（参考五份范本 38–72KB，留足图表余量）


# =============================================================================
# 1 · 载入与校验
# =============================================================================

class InputError(Exception):
    pass


def load_input(path: str) -> dict:
    try:
        with open(path, encoding="utf-8") as f:
            data = json.load(f)
    except FileNotFoundError:
        raise InputError(f"输入文件不存在：{path}")
    except json.JSONDecodeError as e:
        raise InputError(f"输入 JSON 解析失败：{e}")
    return data


def validate(data: dict) -> list[str]:
    """返回告警列表；缺关键结构直接抛 InputError。"""
    warnings: list[str] = []
    if data.get("schema") != SCHEMA_IN:
        warnings.append(f"schema 不是 {SCHEMA_IN}，按兼容模式继续：{data.get('schema')}")

    sess = data.get("session") or {}
    for k in ("title", "createdAt"):
        if sess.get(k) in (None, ""):
            raise InputError(f"session.{k} 缺失，无法成稿")

    segs = data.get("segments") or []
    if not segs:
        raise InputError("segments 为空：没有转写就没有证据链，拒绝生成")
    ids = [s.get("id") for s in segs]
    if len(ids) != len(set(ids)):
        raise InputError("segments.id 有重复，证据链无法唯一回指")
    for s in segs:
        if not s.get("displayText"):
            raise InputError(f"片段 {s.get('id')} 缺 displayText（禁止拿 rawText 顶替）")
        if "conf" not in s:
            warnings.append(f"片段 {s.get('id')} 未带置信度，按 1.0 处理")

    blocks = data.get("summaryBlocks") or []
    if not blocks:
        warnings.append("summaryBlocks 为空：只能退化为「逐字稿兜底」版式")
    known = {"META", "TITLE", "STICKY_NOTE", "TIMELINE", "BULLET_LIST"}
    for b in blocks:
        if b.get("type") not in known:
            warnings.append(f"未知块类型 {b.get('type')}（契约 11 类里只有 5 类已实现），已跳过")

    sem = data.get("semantic") or {}
    if not sem:
        warnings.append("semantic 为空：决议/待办/证据区将只依据 summaryBlocks 推导")

    # 证据完整性：所有引用的 seg id 必须存在
    id_set = set(ids)
    for fid, fig in (("figures", f) for f in (data.get("figures") or [])):
        for s in fig.get("sourceSegs") or []:
            if s not in id_set:
                raise InputError(f"{fid}:{fig.get('id')} 引用了不存在的 seg {s}")

    for a in (sem.get("actionItems") or []):
        if a.get("segId") and a["segId"] not in id_set:
            raise InputError(f"待办引用了不存在的 seg {a['segId']}")
    for d in (sem.get("decisionItems") or []):
        if d.get("segId") and d["segId"] not in id_set:
            raise InputError(f"决议引用了不存在的 seg {d['segId']}")

    if not data.get("recap"):
        warnings.append("recap 编辑层缺失：hero / 分节标题 / 图注取舍将由规则层降级生成（质量会掉一档）")
    if not data.get("figures"):
        warnings.append("figures 为空：成品只能是纯文本纪要，达不到范本级")
    if not data.get("simulated"):
        warnings.append("输入未声明 simulated：本工具只用于原型验证，真实数据请走端侧管线")
    return warnings


# =============================================================================
# 2 · 文本工具
# =============================================================================

def esc(s) -> str:
    return htmlmod.escape(str(s if s is not None else ""), quote=True)


def attr(s) -> str:
    return esc(s).replace("\n", " ")


def rich(text: str, terms: list[str]) -> str:
    """
    强调排版：先加粗术语，再给「数字+单位」加粗。
    只加 <b>，绝不改写原文任何字符 —— 与 ASR 原文不可变红线一致。
    """
    out = esc(text)
    holders: list[str] = []

    def stash(fragment: str) -> str:
        holders.append(fragment)
        return f"\x01{len(holders)-1}\x02"

    for t in terms:
        if not t:
            continue
        out = out.replace(esc(t), stash(f"<b>{esc(t)}</b>"))
    out = NUM_UNIT_RE.sub(lambda m: stash(f"<b>{m.group(0)}</b>"), out)
    while "\x01" in out:
        out = re.sub(r"\x01(\d+)\x02", lambda m: holders[int(m.group(1))], out, count=1)
        if "\x01" not in out:
            break
        # 一轮替换可能产生新的占位（嵌套），循环直到清空
        if not re.search(r"\x01\d+\x02", out):
            break
    return out


def paras(items: list[str], min_chars: int = 96, max_items: int = 3) -> list[list[str]]:
    """把要点句合并成段落：句子本来就是连贯叙述，规则层只决定「在哪切段」。"""
    groups: list[list[str]] = []
    cur: list[str] = []
    cur_len = 0
    for it in items:
        cur.append(it)
        cur_len += len(it)
        if cur_len >= min_chars or len(cur) >= max_items:
            groups.append(cur)
            cur = []
            cur_len = 0
    if cur:
        if groups and sum(len(x) for x in cur) < 24:
            groups[-1].extend(cur)
        else:
            groups.append(cur)
    return groups


def fmt_ts(ms: int) -> str:
    s = max(0, int(ms)) // 1000
    return f"{s // 60:02d}:{s % 60:02d}"


def parse_day(s: str) -> date:
    y, m, d = (int(x) for x in s.split("-"))
    return date(y, m, d)


# =============================================================================
# 3 · 分节规划（Planner）
# =============================================================================

class Doc:
    """规划结果：hero + parts + 决议/行动 + 证据；渲染层只读它。"""

    def __init__(self):
        self.kicker = ""
        self.title = ""
        self.lede = ""
        self.conclusion = ""
        self.chips: list[str] = []
        self.parts: list[dict] = []          # {no,title,intro,modules:[...]}
        self.decisions: list[dict] = []
        self.actions: list[dict] = []
        self.evidence: list[dict] = []
        self.pending: list[dict] = []
        self.boundary: list[str] = []
        self.closing = ""
        self.part_rules = 0                  # 规则层独立产出的 part 数
        self.part_editorial = 0              # 编辑层产出的 part 数
        self.module_count = 0
        self.figure_count = 0


def plan(data: dict, warnings: list[str]) -> Doc:
    doc = Doc()
    sess = data["session"]
    segs = {s["id"]: s for s in data["segments"]}
    blocks = {b["id"]: b for b in (data.get("summaryBlocks") or []) if b.get("id")}
    figs = {f["id"]: f for f in (data.get("figures") or [])}
    sem = data.get("semantic") or {}
    recap = data.get("recap") or {}

    title_b = next((b for b in (data.get("summaryBlocks") or []) if b.get("type") == "TITLE"), None)
    sticky = next((b for b in (data.get("summaryBlocks") or []) if b.get("type") == "STICKY_NOTE"), None)

    # ---- hero：编辑层优先，缺则规则降级 ----
    hero = recap.get("hero") or {}
    doc.title = sess["title"]
    doc.kicker = hero.get("kicker") or "会议回顾 · " + (next(
        (b.get("categoryTag") for b in (data.get("summaryBlocks") or []) if b.get("type") == "META"), ""
    ) or "会谈")
    doc.lede = hero.get("lede") or (title_b or {}).get("summary", "")
    doc.conclusion = hero.get("conclusion") or ""
    if not doc.conclusion:
        # 规则降级：取第一条决议当结论，并显式标注「规则层生成」
        if sem.get("decisionItems"):
            doc.conclusion = "会上结论：" + sem["decisionItems"][0]["conclusion"]
            warnings.append("hero.conclusion 缺省，已用首条决议降级（口径为「结论」而非「一句话判断」）")
        else:
            doc.conclusion = (title_b or {}).get("summary", "")
    doc.chips = list(hero.get("chips") or [])
    if not doc.chips and sticky:
        doc.chips = list(sticky.get("topics") or [])

    # ---- parts：编辑层的 parts 为准 ----
    for p in (recap.get("parts") or []):
        modules = []
        for m in (p.get("modules") or []):
            mod = {
                "title": m.get("title") or "本节",
                "block": blocks.get(m.get("block")) if m.get("block") else None,
                "figure": figs.get(m.get("figure")) if m.get("figure") else None,
                "paras": list(m.get("paras") or []),
                "note": m.get("note") or "",
                "sub": None,
            }
            sub = m.get("sub") or None
            if sub:
                mod["sub"] = {
                    "title": sub.get("title") or "补充",
                    "figure": figs.get(sub.get("figure")) if sub.get("figure") else None,
                    "bullets": list(sub.get("bullets") or []),
                }
            if mod["block"] is None and not mod["paras"] and mod["figure"] is None:
                warnings.append(f"模块「{mod['title']}」既无文本也无图，已跳过")
                continue
            modules.append(mod)
        if modules:
            doc.parts.append({"no": p.get("no") or len(doc.parts) + 1, "title": p["title"],
                              "intro": p.get("intro", ""), "modules": modules})
    doc.part_editorial = len(doc.parts)

    # ---- 规则层补位：没有编辑层时，从 summaryBlocks 自动分节 ----
    if not doc.parts:
        grouped: dict[str, list] = {}
        order: list[str] = []
        for b in (data.get("summaryBlocks") or []):
            if b.get("type") not in ("TIMELINE", "BULLET_LIST"):
                continue
            key = b.get("partTitle") or f"要点 {b.get('partIndex', 0)}"
            if key not in grouped:
                grouped[key] = []
                order.append(key)
            grouped[key].append(b)
        for i, key in enumerate(order, 1):
            mods = []
            for b in grouped[key]:
                mods.append({"title": key, "block": b, "figure": None, "paras": [],
                             "note": "", "sub": None})
            doc.parts.append({"no": i, "title": key, "intro": "", "modules": mods})
        doc.part_rules = len(doc.parts)
        if doc.parts:
            warnings.append(f"未提供 recap.parts，规则层按块标题自动切成 {doc.parts.__len__()} 个 PART")

    # ---- 决议 / 行动 / 证据：规则层产出 ----
    doc.decisions = [
        {"text": d["conclusion"], "seg": d.get("segId", "")}
        for d in (sem.get("decisionItems") or [])
    ]
    doc.actions = [
        {"owner": a.get("owner", ""), "text": a.get("action", ""),
         "due": a.get("deadline", ""), "seg": a.get("segId", ""),
         "complete": bool(a.get("complete"))}
        for a in (sem.get("actionItems") or [])
    ]
    doc.pending = [
        {"term": p.get("term", ""), "status": p.get("status", ""),
         "reason": p.get("reason", ""), "segs": p.get("segs") or []}
        for p in (sem.get("pending") or [])
    ]

    # 证据底账：被图/决议/行动引用到的片段，按时间排序，去重
    used: list[str] = []
    for f in (data.get("figures") or []):
        used += f.get("sourceSegs") or []
    for d in doc.decisions:
        if d["seg"]:
            used.append(d["seg"])
    for a in doc.actions:
        if a["seg"]:
            used.append(a["seg"])
    seen = set()
    for sid in used:
        if sid in seen or sid not in segs:
            continue
        seen.add(sid)
        s = segs[sid]
        conf = float(s.get("conf", 1.0))
        doc.evidence.append({
            "id": sid, "ts": fmt_ts(s.get("startTimeMs", 0)),
            "text": s.get("displayText", ""), "conf": conf,
            "nature": classify_evidence(s),
        })
    doc.evidence.sort(key=lambda e: e["ts"])

    doc.boundary = list((recap.get("boundary") or {}).get("items") or [])
    doc.closing = recap.get("closing", "")

    doc.module_count = sum(len(p["modules"]) for p in doc.parts)
    doc.figure_count = sum(
        (1 if m["figure"] else 0) + (1 if m.get("sub") and m["sub"]["figure"] else 0)
        for p in doc.parts for m in p["modules"]
    )
    return doc


def classify_evidence(seg: dict) -> str:
    """证据性质分类：全部靠关键词与置信度，不猜。"""
    t = seg.get("displayText", "")
    conf = float(seg.get("conf", 1.0))
    if conf < 0.6:
        return "低置信转写"
    if NUM_UNIT_RE.search(t) and re.search(r"(实测|测了|跑完|数据|温升|风量|CFM|温度|重量|K[，,。])", t):
        return "实测口径"
    if re.search(r"(价|成本|元|美元|FOB|报价)", t):
        return "口头商务数字"
    if re.search(r"(必须|前必须|定在|定死)", t):
        return "时点承诺"
    return "现场陈述"


# =============================================================================
# 4 · SVG 生成（六类图型，全部数据驱动）
# =============================================================================

def svg_open(w: float, h: float, label: str) -> str:
    return (f'<svg viewBox="0 0 {w:g} {h:g}" role="img" aria-label="{attr(label)}" '
            f'preserveAspectRatio="xMidYMid meet">')


BAR_FILL = {
    "bad": "var(--warn)",
    "warn": "var(--warn)",
    "muted": "var(--bar-muted)",
    "accent": "var(--accent-fill)",
    "strong": "var(--accent)",
    "ok": "var(--accent-fill)",
}


def svg_bars(fig: dict) -> str:
    d = fig["data"]
    rows = d["rows"]
    unit = d.get("unit", "")
    values = [float(r["value"]) for r in rows]
    mn = float(d.get("min", 0))
    mx = float(d.get("max", max(values) * 1.15))
    W, left, right, top, rowh = 560, 116, 30, 26, 34
    plot = W - left - right
    H = top + rowh * len(rows) + 30

    def x(v: float) -> float:
        return left + (v - mn) / (mx - mn) * plot

    parts = [svg_open(W, H, fig["title"])]
    # 网格
    ticks = 5
    for i in range(ticks + 1):
        gx = left + plot * i / ticks
        parts.append(f'<line x1="{gx:.1f}" y1="{top - 6}" x2="{gx:.1f}" y2="{H - 24}" '
                     f'stroke="var(--border)" stroke-width="1"/>')
    parts.append(f'<line x1="{left}" y1="{H - 24}" x2="{left + plot}" y2="{H - 24}" '
                 f'stroke="var(--border-strong)" stroke-width="1"/>')

    has_target_row = any(r.get("tone") == "target" for r in rows)
    placed_labels: list[float] = []
    for i, r in enumerate(rows):
        y = top + i * rowh + 5
        v = float(r["value"])
        tone = r.get("tone", "accent")
        w = max(2.0, x(v) - left)
        if tone == "target":
            # 目标值不是一个「从 0 累加的量」，画成竖向参考线，避免被读成一条实条
            parts.append(f'<line x1="{left + w:.1f}" y1="{y - 5}" x2="{left + w:.1f}" y2="{y + 25}" '
                         f'stroke="var(--accent)" stroke-width="1.4" stroke-dasharray="5 3"/>')
            parts.append(f'<line x1="{left}" y1="{y + 10:.1f}" x2="{left + plot}" y2="{y + 10:.1f}" '
                         f'stroke="var(--accent)" stroke-width="1" stroke-dasharray="3 4" opacity="0.5"/>')
        else:
            parts.append(f'<rect x="{left}" y="{y}" width="{w:.1f}" height="20" rx="4" '
                         f'fill="{BAR_FILL.get(tone, "var(--accent-fill)")}"/>')
        parts.append(f'<text x="12" y="{y + 14.5}" font-size="12" fill="var(--text)">{esc(r["label"])}</text>')
        # 数值标签：碰到右边界就收到条内
        vx = left + w + 8
        anchor = "start"
        if vx > W - 54:
            vx = left + w - 8
            anchor = "end"
            parts.append(f'<text x="{vx}" y="{y + 14.5}" text-anchor="{anchor}" font-size="12" '
                         f'font-weight="700" fill="var(--surface)">{v:g}{esc(unit)}</text>')
        else:
            parts.append(f'<text x="{vx}" y="{y + 14.5}" text-anchor="{anchor}" font-size="12" '
                         f'font-weight="700" fill="var(--text)">{v:g}{esc(unit)}</text>')
        placed_labels.append(vx)

    # 目标线（若已有 target 行则不重复画）
    tg = d.get("target")
    if tg and not has_target_row:
        tx = x(float(tg["value"]))
        parts.append(f'<line x1="{tx:.1f}" y1="{top - 10}" x2="{tx:.1f}" y2="{H - 24}" '
                     f'stroke="var(--accent)" stroke-width="1.4" stroke-dasharray="5 3"/>')
        parts.append(f'<text x="{tx:.1f}" y="{top - 14}" text-anchor="middle" font-size="10.5" '
                     f'fill="var(--accent)">{esc(tg.get("label", ""))}</text>')
    parts.append(f'<text x="{left + plot}" y="{H - 8}" text-anchor="end" font-size="10.5" '
                 f'fill="var(--muted)">单位 {esc(unit)}</text>')
    parts.append("</svg>")
    return "".join(parts)


def svg_waterfall(fig: dict) -> str:
    d = fig["data"]
    unit = d.get("unit", "")
    steps = d["steps"]
    mn = float(d.get("min", 0))
    mx = float(d.get("max", 100))
    W, left, right, top, bot = 560, 40, 26, 34, 56
    plot = W - left - right
    H = 250
    plot_h = H - top - bot

    def y(v: float) -> float:
        return top + (mx - v) / (mx - mn) * plot_h

    # 计算累计值：起止柱从坐标底起，跌水柱只画增量段
    levels: list[tuple[float, float]] = []
    cur = None
    for s in steps:
        if "value" in s:
            v = float(s["value"])
            levels.append((mn, v))
            cur = v
        else:
            nv = (cur or 0) + float(s["delta"])
            levels.append((cur, nv))
            cur = nv

    slot = plot / len(steps)
    bw = min(62.0, slot * 0.52)
    parts = [svg_open(W, H, fig["title"])]
    for i in range(5):
        gy = top + plot_h * i / 4
        parts.append(f'<line x1="{left}" y1="{gy:.1f}" x2="{left + plot}" y2="{gy:.1f}" '
                     f'stroke="var(--border)" stroke-width="1"/>')

    for i, (s, (a, b)) in enumerate(zip(steps, levels)):
        cx = left + slot * (i + 0.5)
        x0 = cx - bw / 2
        hi, lo = max(a, b), min(a, b)
        height = max(2.0, y(lo) - y(hi))
        kind = s.get("kind", "drop")
        fill = {"start": "var(--bar-muted)", "end": "var(--accent)", "drop": "var(--accent-fill)"}.get(kind, "var(--accent-fill)")
        parts.append(f'<rect x="{x0:.1f}" y="{y(hi):.1f}" width="{bw:.1f}" height="{height:.1f}" '
                     f'rx="4" fill="{fill}"/>')
        label = f"{b:g}{unit}" if kind != "drop" else f"{float(s['delta']):+g}{unit}"
        parts.append(f'<text x="{cx:.1f}" y="{y(hi) - 8:.1f}" text-anchor="middle" font-size="12" '
                     f'font-weight="700" fill="var(--text)">{esc(label)}</text>')
        # 分类标签：超过 7 字折两行，避免「保护值 60 → 7…」这种半截话
        lab = s["label"]
        lines = [lab] if len(lab) <= 7 else [lab[:len(lab) // 2], lab[len(lab) // 2:]]
        for li, ln in enumerate(lines):
            parts.append(f'<text x="{cx:.1f}" y="{H - 40 + li * 14}" text-anchor="middle" font-size="11" '
                         f'fill="var(--muted)">{esc(ln)}</text>')
        # 连接虚线
        if i < len(steps) - 1:
            nx = left + slot * (i + 1.5) - bw / 2
            parts.append(f'<line x1="{x0 + bw:.1f}" y1="{y(b):.1f}" x2="{nx:.1f}" y2="{y(b):.1f}" '
                         f'stroke="var(--border-strong)" stroke-width="1" stroke-dasharray="3 3"/>')

    # 目标横线
    tg = d.get("target")
    if tg:
        ty = y(float(tg["value"]))
        parts.append(f'<line x1="{left}" y1="{ty:.1f}" x2="{left + plot}" y2="{ty:.1f}" '
                     f'stroke="var(--accent)" stroke-width="1.3" stroke-dasharray="6 4"/>')
        parts.append(f'<text x="{left + 2}" y="{top - 12:.1f}" font-size="10.5" '
                     f'fill="var(--accent)">{esc(tg.get("label", ""))}</text>')
        parts.append(f'<line x1="{left + 2}" y1="{top - 8:.1f}" x2="{left + 28}" y2="{top - 8:.1f}" '
                     f'stroke="var(--accent)" stroke-width="1.3" stroke-dasharray="5 3"/>')
    parts.append("</svg>")
    return "".join(parts)


def svg_gantt(fig: dict) -> str:
    d = fig["data"]
    d0, d1 = parse_day(d["start"]), parse_day(d["end"])
    total = max(1, (d1 - d0).days)
    W, left, right, top, rowh = 560, 120, 22, 46, 32
    plot = W - left - right
    tasks = d["tasks"]
    H = top + rowh * len(tasks) + 34

    def x(ds: date) -> float:
        return left + (ds - d0).days / total * plot

    parts = [svg_open(W, H, fig["title"])]
    # 周刻度
    tick = d0
    while tick <= d1:
        gx = x(tick)
        parts.append(f'<line x1="{gx:.1f}" y1="{top - 10}" x2="{gx:.1f}" y2="{H - 22}" '
                     f'stroke="var(--border)" stroke-width="1"/>')
        parts.append(f'<text x="{gx:.1f}" y="{H - 8}" text-anchor="middle" font-size="10" '
                     f'fill="var(--muted)">{tick.month}/{tick.day}</text>')
        tick = date.fromordinal(tick.toordinal() + 7)

    for i, t in enumerate(tasks):
        y = top + i * rowh
        x0, x1 = x(parse_day(t["from"])), x(parse_day(t["to"]))
        parts.append(f'<text x="12" y="{y + 15}" font-size="12" fill="var(--text)">{esc(t["label"])}</text>')
        fill = {"done": "var(--bar-muted)", "accent": "var(--accent)"}.get(t.get("tone"), "var(--accent-fill)")
        op = ' opacity="0.55"' if t.get("tone") == "done" else ""
        parts.append(f'<rect x="{x0:.1f}" y="{y + 2}" width="{max(4.0, x1 - x0):.1f}" height="18" rx="4" '
                     f'fill="{fill}"{op}/>')

    # 里程碑
    for m in d.get("milestones") or []:
        mx = x(parse_day(m["date"]))
        col = "var(--warn)" if m.get("tone") == "bad" else "var(--accent)"
        parts.append(f'<line x1="{mx:.1f}" y1="{top - 16}" x2="{mx:.1f}" y2="{H - 22}" '
                     f'stroke="{col}" stroke-width="1.4" stroke-dasharray="4 3"/>')
        parts.append(f'<polygon points="{mx - 4:.1f},{top - 24} {mx + 4:.1f},{top - 24} {mx:.1f},{top - 17}" '
                     f'fill="{col}"/>')
        anchor = "middle"
        tx = mx
        if mx > W - 70:
            anchor, tx = "end", mx - 4
        elif mx < left + 20:
            anchor, tx = "start", mx + 4
        parts.append(f'<text x="{tx:.1f}" y="{top - 28}" text-anchor="{anchor}" font-size="10.5" '
                     f'fill="{col}">{esc(m["label"])}</text>')
    parts.append("</svg>")
    return "".join(parts)


def svg_state(fig: dict) -> str:
    d = fig["data"]
    raw_nodes = d.get("nodes") or d.get("lanes") or []
    nodes = {n["id"]: n for n in raw_nodes}
    cols = max(n.get("col", i) for i, n in enumerate(raw_nodes)) + 1
    W = 720
    nw, nh, gx = 100, 58, 16
    x0 = (W - (nw * cols + gx * (cols - 1))) / 2
    rowh = 98
    y0 = 52
    H = y0 + nh + (max(n.get("row", 0) for n in raw_nodes) * rowh) + 24

    def box(n):
        bx = x0 + n.get("col", 0) * (nw + gx)
        by = y0 + n.get("row", 0) * rowh
        return bx, by

    parts = [svg_open(W, H, fig["title"])]
    parts.append('<defs>'
                 '<marker id="ah" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto">'
                 '<path d="M0,0 L10,5 L0,10 z" fill="var(--accent)"/></marker>'
                 '<marker id="ahw" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto">'
                 '<path d="M0,0 L10,5 L0,10 z" fill="var(--warn)"/></marker>'
                 '</defs>')

    tone_fill = {
        "done": "var(--surface-2)", "now": "var(--accent-soft)", "gate": "var(--accent-soft)",
        "todo": "var(--surface)", "branch": "var(--warn-soft)",
    }
    tone_stroke = {
        "done": "var(--border-strong)", "now": "var(--accent)", "gate": "var(--accent)",
        "todo": "var(--border-strong)", "branch": "var(--warn)",
    }

    # 边
    for e in d.get("edges") or []:
        a, b = nodes.get(e["from"]), nodes.get(e["to"])
        if not a or not b:
            continue
        ax, ay = box(a)
        bx, by = box(b)
        warn = e.get("kind") == "dash"
        stroke = "var(--warn)" if warn else "var(--accent)"
        dash = ' stroke-dasharray="5 4"' if warn else ""
        marker = "ahw" if warn else "ah"
        if a.get("row") == b.get("row") and b.get("col", 0) > a.get("col", 0):
            sx, sy = ax + nw, ay + nh / 2
            ex, ey = bx - 5, by + nh / 2
            path = f'M{sx:.1f},{sy:.1f} L{ex:.1f},{ey:.1f}'
            lx, ly = (sx + ex) / 2, sy - 9
        elif b.get("col", 0) > a.get("col", 0):
            sx, sy = ax + nw / 2, ay + nh
            below = by > ay
            ex = bx + nw / 2
            ey = by - 5 if below else by + nh + 5
            mid = (sy + ey) / 2
            path = f'M{sx:.1f},{sy:.1f} L{sx:.1f},{mid:.1f} L{ex:.1f},{mid:.1f} L{ex:.1f},{ey:.1f}'
            lx, ly = (sx + ex) / 2, mid - 6
        else:
            sx, sy = ax + nw / 2, ay + nh
            ex, ey = bx + nw / 2, by + nh
            under = max(sy, ey) + 22
            path = f'M{sx:.1f},{sy:.1f} L{sx:.1f},{under:.1f} L{ex:.1f},{under:.1f} L{ex:.1f},{ey:.1f}'
            lx, ly = (sx + ex) / 2, under + 13
        parts.append(f'<path d="{path}" fill="none" stroke="{stroke}" stroke-width="1.6"{dash} '
                     f'marker-end="url(#{marker})"/>')
        if e.get("label"):
            parts.append(f'<text x="{lx:.1f}" y="{ly:.1f}" text-anchor="middle" font-size="9.5" '
                         f'font-weight="700" fill="{stroke}">{esc(e["label"])}</text>')

    # 节点
    for n in raw_nodes:
        bx, by = box(n)
        tone = n.get("tone", "todo")
        parts.append(f'<rect x="{bx:.1f}" y="{by:.1f}" width="{nw}" height="{nh}" rx="10" '
                     f'fill="{tone_fill.get(tone, "var(--surface)")}" '
                     f'stroke="{tone_stroke.get(tone, "var(--border-strong)")}" stroke-width="1.4"/>')
        lab = n["label"]
        if len(lab) * 12.2 <= nw - 8:
            lines = [lab]
        else:
            cut = (len(lab) + 1) // 2
            lines = [lab[:cut], lab[cut:]]
        base = by + (23 if len(lines) == 1 else 20)
        for li, ln in enumerate(lines):
            parts.append(f'<text x="{bx + nw / 2:.1f}" y="{base + li * 13:.1f}" text-anchor="middle" '
                         f'font-size="11.5" font-weight="700" fill="var(--text)">{esc(ln)}</text>')
        if n.get("sub"):
            sub_y = base + (13 * len(lines)) + 9
            parts.append(f'<text x="{bx + nw / 2:.1f}" y="{sub_y:.1f}" text-anchor="middle" font-size="9.5" '
                         f'fill="var(--muted)">{esc(n["sub"])}</text>')
    parts.append("</svg>")
    return "".join(parts)


def svg_structure(fig: dict) -> str:
    d = fig["data"]
    W, H = float(d.get("width", 520)), float(d.get("height", 300))
    parts = [svg_open(W, H, fig["title"])]

    def center(s):
        t = s.get("type")
        if t == "circle":
            return float(s["cx"]), float(s["cy"])
        if t == "path":
            return W / 2, H / 2
        return float(s["x"]) + float(s["w"]) / 2, float(s["y"]) + float(s["h"]) / 2

    for s in d.get("shapes") or []:
        t = s.get("type")
        idx = int(s.get("index", 0))
        stroke = "var(--accent)" if idx > 0 else "var(--border-strong)"
        fill = "var(--accent-soft)" if idx > 0 else "var(--surface-2)"
        if t == "rect":
            parts.append(f'<rect x="{s["x"]}" y="{s["y"]}" width="{s["w"]}" height="{s["h"]}" '
                         f'rx="{s.get("rx", 4)}" fill="{fill}" stroke="{stroke}" stroke-width="1.6"/>')
        elif t == "circle":
            parts.append(f'<circle cx="{s["cx"]}" cy="{s["cy"]}" r="{s["r"]}" '
                         f'fill="{fill}" stroke="{stroke}" stroke-width="1.6"/>')
        elif t == "path":
            parts.append(f'<path d="{s["d"]}" fill="none" stroke="{stroke}" stroke-width="5" '
                         f'stroke-linecap="round" stroke-linejoin="round"/>')
        if s.get("label") and idx == 0:
            cx, cy = center(s)
            parts.append(f'<text x="{cx:.1f}" y="{cy + 4:.1f}" text-anchor="middle" font-size="11" '
                         f'fill="var(--muted)">{esc(s["label"])}</text>')

    # 编号徽标 + 引线
    for s in d.get("shapes") or []:
        idx = int(s.get("index", 0))
        if idx <= 0:
            continue
        cx, cy = center(s)
        parts.append(f'<circle cx="{cx:.1f}" cy="{cy:.1f}" r="9" fill="var(--accent)"/>')
        parts.append(f'<text x="{cx:.1f}" y="{cy + 3.6:.1f}" text-anchor="middle" font-size="10" '
                     f'font-weight="700" fill="#fff">{idx}</text>')

    for c in d.get("callouts") or []:
        idx = int(c["index"])
        shape = next((s for s in d.get("shapes") or [] if int(s.get("index", 0)) == idx), None)
        if not shape:
            continue
        cx, cy = center(shape)
        tx, ty = float(c["x"]), float(c["y"])
        anchor = {"left": "start", "right": "end", "top": "middle", "bottom": "middle"}.get(
            c.get("anchor", "left"), "start")
        parts.append(f'<line x1="{tx:.1f}" y1="{ty:.1f}" x2="{cx:.1f}" y2="{cy:.1f}" '
                     f'stroke="var(--border-strong)" stroke-width="1" stroke-dasharray="3 3"/>')
        parts.append(f'<text x="{tx:.1f}" y="{ty:.1f}" text-anchor="{anchor}" font-size="11" '
                     f'fill="var(--text)">{idx}. {esc(c["text"])}</text>')
    parts.append("</svg>")
    return "".join(parts)


def svg_flow(fig: dict) -> str:
    d = fig["data"]
    steps = d["steps"]
    n = len(steps)
    W, H = 520, 168
    gap = 26
    bw = (W - 24 - gap * (n - 1)) / n
    parts = [svg_open(W, H, fig["title"])]
    for i, s in enumerate(steps):
        x = 12 + i * (bw + gap)
        parts.append(f'<rect x="{x:.1f}" y="28" width="{bw:.1f}" height="74" rx="10" '
                     f'fill="var(--surface-2)" stroke="var(--border)" stroke-width="1.2"/>')
        parts.append(f'<circle cx="{x + 22:.1f}" cy="50" r="10" fill="var(--accent)"/>')
        parts.append(f'<text x="{x + 22:.1f}" y="54" text-anchor="middle" font-size="11" '
                     f'font-weight="700" fill="#fff">{i + 1}</text>')
        parts.append(f'<text x="{x + 12:.1f}" y="78" font-size="12.5" font-weight="700" '
                     f'fill="var(--text)">{esc(s["title"])}</text>')
        parts.append(f'<text x="{x + 12:.1f}" y="94" font-size="10.5" fill="var(--muted)">{esc(s.get("sub", ""))}</text>')
        if s.get("metric"):
            parts.append(f'<text x="{x + bw - 10:.1f}" y="94" text-anchor="end" font-size="10.5" '
                         f'font-weight="700" fill="var(--accent)">{esc(s["metric"])}</text>')
        if i < n - 1:
            ax = x + bw + 4
            parts.append(f'<text x="{ax + 6:.1f}" y="70" font-size="14" font-weight="700" '
                         f'fill="var(--accent)">→</text>')
    c = d.get("contrast")
    if c:
        parts.append(f'<rect x="12" y="116" width="{W - 24}" height="34" rx="8" fill="var(--warn-soft)"/>')
        parts.append(f'<text x="24" y="137" font-size="11" fill="var(--warn)">'
                     f'<tspan font-weight="700">{esc(c.get("label", ""))}</tspan> · {esc(c.get("text", ""))}</text>')
    parts.append("</svg>")
    return "".join(parts)


def table_figure(fig: dict) -> str:
    """matrix / compare 走语义化 table（可横滑、可复制，优于硬画 SVG）。"""
    d = fig["data"]
    t = fig["type"]
    if t == "matrix":
        head = "".join(f"<th>{esc(c)}</th>" for c in d["cols"])
        body = []
        for r, cells in zip(d["rows"], d["cells"]):
            tds = "".join(
                f'<td class="t-{c.get("tone", "plain")}">{esc(c["text"])}</td>' for c in cells
            )
            rowcls = ' class="row-accent"' if r.get("tone") == "accent" else ""
            body.append(f'<tr{rowcls}><th scope="row">{esc(r["label"])}</th>{tds}</tr>')
        return (f'<div class="tbl-scroll"><table class="matrix"><thead><tr><th>方案 ＼ 维度</th>{head}</tr></thead>'
                f'<tbody>{"".join(body)}</tbody></table></div>')
    # compare
    head = "".join(f"<th>{esc(c)}</th>" for c in d["cols"])
    body = []
    for r in d["rows"]:
        tds = "".join(f'<td class="t-{c.get("tone", "plain")}">{esc(c["text"])}</td>' for c in r["cells"])
        body.append(f'<tr><th scope="row">{esc(r["label"])}</th>{tds}</tr>')
    return (f'<div class="tbl-scroll"><table class="compare"><thead><tr><th>维度</th>{head}</tr></thead>'
            f'<tbody>{"".join(body)}</tbody></table></div>')


SVG_RENDERERS = {
    "bars": svg_bars,
    "waterfall": svg_waterfall,
    "gantt": svg_gantt,
    "state": svg_state,
    "structure": svg_structure,
    "flow": svg_flow,
}


def choose_renderer(fig: dict, warnings: list[str]):
    """
    图型选择：先认显式 type；type 缺失或不认识时，按数据形状兜底。
    「不能画」比「画错」体面 —— 兜不出来就返回 None，正文退化为表格/纯文本。
    """
    t = fig.get("type")
    if t in SVG_RENDERERS:
        return SVG_RENDERERS[t]
    if t in ("matrix", "compare"):
        return table_figure
    d = fig.get("data") or {}
    if "cells" in d and "rows" in d:
        warnings.append(f"{fig.get('id')}: type={t} 未知，按矩阵表兜底")
        return table_figure
    if "steps" in d and all("delta" in s for s in d["steps"]):
        warnings.append(f"{fig.get('id')}: type={t} 未知，按瀑布图兜底")
        return svg_waterfall
    if "rows" in d and all("value" in r for r in d["rows"]):
        warnings.append(f"{fig.get('id')}: type={t} 未知，按条形图兜底")
        return svg_bars
    warnings.append(f"{fig.get('id')}: 图型无法判定，已降级为纯文本")
    return None


def render_figure(fig: dict, data: dict, warnings: list[str]) -> str:
    fn = choose_renderer(fig, warnings)
    if fn is None:
        return ""
    segs = {s["id"]: s for s in data["segments"]}
    first = next((segs[s] for s in (fig.get("sourceSegs") or []) if s in segs), None)
    src_attr = ""
    if first:
        quote = first["displayText"]
        if len(quote) > 52:
            quote = quote[:51] + "…"
        src_attr = f'{first["id"]}「{quote}」'
    label = FIG_TYPE_LABEL.get(fig.get("type"), "图")
    body = fn(fig)
    cap = (fig.get("data") or {}).get("caption", "")
    return (
        f'<figure data-visual-id="{attr(fig["id"])}" data-visual-title="{attr(fig["title"])}" '
        f'data-visual-type="{label}" data-visual-relation="{attr(fig.get("relation", ""))}" '
        f'data-visual-source="{attr(src_attr)}">'
        f'{body}'
        f'<figcaption>{esc(cap)}</figcaption>'
        f'</figure>'
    )


# =============================================================================
# 5 · HTML 渲染（单文件 / 内联 CSS / 无 JS）
# =============================================================================

CSS = """
:root{
  --page-bg:#f2f4f3; --surface:#ffffff; --surface-2:#f6f8f7;
  --text:#1f2a28; --muted:#63736e; --border:#e2e8e5; --border-strong:#c3cec9;
  --accent:#0d7d70; --accent-deep:#0a5f56; --accent-fill:#17b8a6;
  --accent-soft:rgba(23,184,166,.10);
  --bar-muted:#c2cdc9; --warn:#b3391f; --warn-soft:rgba(179,57,31,.08); --ok:#17795c;
  --radius:14px; color-scheme:light dark;
}
@media (prefers-color-scheme:dark){
  :root{
    --page-bg:#141a18; --surface:#1d2422; --surface-2:#232b28;
    --text:#e6ecea; --muted:#97a5a0; --border:#2b3431; --border-strong:#3a4643;
    --accent:#4fd1c0; --accent-deep:#7ee0d2; --accent-fill:#2bb9a8;
    --accent-soft:rgba(43,185,168,.14);
    --bar-muted:#48534f; --warn:#ef8a70; --warn-soft:rgba(239,138,112,.12); --ok:#55c79b;
  }
}
*{box-sizing:border-box}
html,body{background:var(--page-bg);color:var(--text);margin:0}
body{font-family:-apple-system,"PingFang SC","Noto Sans SC","Microsoft YaHei","Segoe UI",sans-serif;
     font-size:15px;line-height:1.72;-webkit-font-smoothing:antialiased;overflow-wrap:break-word}
.wrap{max-width:880px;margin:0 auto;padding:26px 16px 64px}
.hero{padding:4px 4px 2px}
.kicker{font-size:12px;font-weight:700;letter-spacing:.14em;color:var(--accent);margin:0 0 10px}
h1{font-size:26px;line-height:1.32;margin:0 0 12px;font-weight:700;letter-spacing:-.2px}
.lede{color:var(--muted);font-size:14.5px;margin:0 0 16px}
.chips{display:flex;flex-wrap:wrap;gap:8px;margin-bottom:16px}
.chip{display:inline-flex;align-items:center;gap:7px;border:1px solid var(--border);background:var(--surface);
      border-radius:999px;padding:5px 12px;font-size:12.5px}
.chip::before{content:"";width:7px;height:7px;border-radius:2px;background:var(--accent-fill)}
.concl{border:1px solid var(--accent);border-left-width:4px;background:var(--accent-soft);
       border-radius:10px;padding:13px 16px;margin:0 0 4px}
.concl .lb{font-size:10.5px;font-weight:700;letter-spacing:.18em;color:var(--accent);display:block;margin-bottom:5px}
.concl p{margin:0;font-size:15.5px;font-weight:700;line-height:1.62}
nav.toc{display:flex;flex-wrap:wrap;gap:6px 14px;margin:22px 0 0;padding:12px 2px 0;
        border-top:1px solid var(--border);font-size:12.5px}
nav.toc a{color:var(--muted);text-decoration:none;border-bottom:1px dotted var(--border-strong);padding-bottom:1px}
nav.toc a:hover{color:var(--accent);border-color:var(--accent)}
.part{margin:36px 0 4px;scroll-margin-top:14px}
.phead{display:flex;align-items:baseline;gap:10px;padding-bottom:8px;
       border-bottom:2px solid var(--border-strong);margin-bottom:12px}
.pn{font-size:11.5px;font-weight:700;letter-spacing:.16em;color:var(--accent);white-space:nowrap}
.phead h2{font-size:18.5px;margin:0;font-weight:700;line-height:1.35}
.pintro{color:var(--muted);font-size:13.5px;margin:-4px 0 14px;line-height:1.7}
.mod{background:var(--surface);border:1px solid var(--border);border-radius:var(--radius);
     padding:19px 20px 17px;margin:0 0 14px}
.mod h3{font-size:17px;margin:0 0 11px;font-weight:700;display:flex;align-items:flex-start;line-height:1.45}
.idx{flex:0 0 auto;min-width:24px;height:23px;border-radius:7px;background:var(--accent-soft);color:var(--accent);
     font-size:12px;font-weight:700;display:inline-flex;align-items:center;justify-content:center;margin-right:9px;padding:0 4px}
.mod p{margin:0 0 10px}
.mod p:last-child{margin-bottom:0}
b{font-weight:700}
.warn-t{color:var(--warn);font-weight:700}
.note{margin:14px 0 0;background:var(--accent-soft);border-left:3px solid var(--accent);border-radius:8px;
      padding:10px 14px;font-size:13.5px;line-height:1.66}
.note .nlab{font-weight:700;color:var(--accent);margin-right:6px;font-size:12.5px}
.sub{margin-top:16px;padding-top:13px;border-top:1px dashed var(--border)}
.sub h4{font-size:14.5px;margin:0 0 8px;font-weight:700}
figure{margin:16px 0 4px}
figcaption{font-size:12.5px;color:var(--muted);margin-top:9px;line-height:1.62}
svg{width:100%;height:auto;display:block;font-family:inherit;overflow:visible}
.tbl-scroll{overflow-x:auto;-webkit-overflow-scrolling:touch}
table{width:100%;border-collapse:collapse;font-size:13px}
th,td{border:1px solid var(--border);padding:8px 10px;text-align:left;vertical-align:top;line-height:1.55}
thead th{background:var(--surface-2);font-size:12px;color:var(--muted);font-weight:600;white-space:nowrap}
tbody th{background:var(--surface-2);font-weight:600;white-space:nowrap}
.matrix td,.matrix thead th{text-align:center}
tr.row-accent th,tr.row-accent td{background:var(--accent-soft)}
.t-ok{color:var(--ok);font-weight:600}
.t-mid{color:var(--text)}
.t-bad,.t-warn{color:var(--warn);font-weight:600;background:var(--warn-soft)}
.t-strong{color:var(--accent-deep);font-weight:700;background:var(--accent-soft)}
.t-muted,.t-plain{color:var(--muted)}
ol.dec{margin:0;padding:0;list-style:none;counter-reset:d}
ol.dec li{counter-increment:d;position:relative;padding:9px 0 9px 34px;border-bottom:1px dashed var(--border);font-size:14px}
ol.dec li:last-child{border-bottom:none}
ol.dec li::before{content:counter(d);position:absolute;left:0;top:9px;width:22px;height:22px;border-radius:50%;
                  background:var(--accent);color:#fff;font-size:11.5px;font-weight:700;display:flex;align-items:center;justify-content:center}
.segref{font-size:11px;color:var(--muted);border:1px solid var(--border);border-radius:5px;padding:0 5px;margin-left:6px;white-space:nowrap}
ul.check{list-style:none;padding:0;margin:4px 0 0}
ul.check li{display:flex;gap:11px;align-items:flex-start;border:1px solid var(--border);border-radius:10px;
            padding:10px 13px;margin-bottom:8px;background:var(--surface-2);font-size:13.5px;line-height:1.6}
ul.check li::before{content:"";flex:0 0 auto;width:15px;height:15px;border:2px solid var(--accent);border-radius:4px;margin-top:4px}
ul.check li.todo::before{border-style:dashed;border-color:var(--warn)}
.who{display:inline-block;font-size:11px;font-weight:700;color:var(--accent);border:1px solid var(--accent);
     border-radius:5px;padding:0 5px;margin-right:7px;white-space:nowrap;vertical-align:1px}
.who.warn{color:var(--warn);border-color:var(--warn)}
.due{font-size:11px;color:var(--muted);border:1px solid var(--border-strong);border-radius:5px;padding:0 6px;
     margin-left:8px;white-space:nowrap}
ul.kv{margin:0;padding:0;list-style:none}
ul.kv li{padding:10px 0;border-bottom:1px dashed var(--border);font-size:13.5px;line-height:1.7}
ul.kv li:last-child{border-bottom:none;padding-bottom:0}
ul.kv strong{color:var(--text)}
.conf{font-variant-numeric:tabular-nums;font-weight:700}
.conf.low{color:var(--warn)}
.closing{margin:30px 0 0;padding:18px 20px;border:1px solid var(--border-strong);border-radius:12px;
         background:var(--surface);font-size:14.5px;line-height:1.75}
.closing .lb{display:block;font-size:10.5px;font-weight:700;letter-spacing:.18em;color:var(--accent);margin-bottom:7px}
footer{margin-top:34px;padding-top:14px;border-top:1px solid var(--border);font-size:11.5px;color:var(--muted);
       line-height:1.8;display:flex;flex-wrap:wrap;gap:4px 16px}
footer b{color:var(--text);font-weight:600}
.tbl-note{font-size:12.5px;color:var(--muted);margin:9px 0 0;line-height:1.62}
.offline{display:inline-flex;align-items:center;gap:6px}
.offline::before{content:"";width:7px;height:7px;border-radius:50%;background:var(--ok)}
@media (max-width:640px){
  .wrap{padding:18px 13px 52px}
  h1{font-size:21.5px}
  .mod{padding:15px 13px 13px}
  body{font-size:14.5px}
  svg{overflow:visible}
  th,td{padding:7px 8px}
  /* 窄屏不压表：给表格一个下限宽度，让它在自己容器里横滑，而不是把每格挤成一列字 */
  .tbl-scroll>table{min-width:520px}
  .matrix{min-width:600px}
  .compare{min-width:480px}
}
@media (prefers-reduced-motion:reduce){*{animation:none!important;transition:none!important}}
"""


def module_html(m: dict, num: int, data: dict, warnings: list[str]) -> str:
    out = ['<section class="mod">']
    out.append(f'<h3><span class="idx">{num:02d}</span>{esc(m["title"])}</h3>')

    # 正文：block 要点合并成段落；模块自带 paras 时优先用它（编辑层）
    text_items: list[str] = []
    if m["block"]:
        b = m["block"]
        if b.get("type") == "BULLET_LIST":
            text_items = list(b.get("items") or [])
        elif b.get("type") == "TIMELINE":
            text_items = [f'{(n.get("time") or "")}　{n.get("content") or n.get("label") or ""}'
                          for n in (b.get("nodes") or [])]
    groups = paras(text_items) if text_items else []
    for g in groups:
        body = "".join(rich(x, DEFAULT_TERMS) for x in g)
        out.append(f"<p>{body}</p>")
    for p in m["paras"]:
        out.append(f"<p>{rich(p, DEFAULT_TERMS)}</p>")

    if m["figure"]:
        out.append(render_figure(m["figure"], data, warnings))
    if m["note"]:
        out.append(f'<div class="note"><span class="nlab">观察</span>{rich(m["note"], DEFAULT_TERMS)}</div>')
    if m.get("sub"):
        sub = m["sub"]
        out.append('<div class="sub">')
        out.append(f'<h4>{esc(sub["title"])}</h4>')
        if sub.get("bullets"):
            out.append("<ul>")
            for x in sub["bullets"]:
                out.append(f"<li>{rich(x, DEFAULT_TERMS)}</li>")
            out.append("</ul>")
        if sub.get("figure"):
            out.append(render_figure(sub["figure"], data, warnings))
        out.append("</div>")
    out.append("</section>")
    return "".join(out)


def build_html(doc: Doc, data: dict, warnings: list[str]) -> str:
    sess = data["session"]
    parts_html: list[str] = []
    toc: list[str] = []
    num = 0
    for p in doc.parts:
        pid = f"part-{p['no']}"
        toc.append(f'<a href="#{pid}">PART {p["no"]} · {esc(p["title"])}</a>')
        parts_html.append(f'<section class="part" id="{pid}">')
        parts_html.append(f'<div class="phead"><span class="pn">PART {p["no"]}</span>'
                          f'<h2>{esc(p["title"])}</h2></div>')
        if p.get("intro"):
            parts_html.append(f'<p class="pintro">{rich(p["intro"], DEFAULT_TERMS)}</p>')
        for m in p["modules"]:
            num += 1
            parts_html.append(module_html(m, num, data, warnings))
        parts_html.append("</section>")

    # ---- 决议与行动（规则层固定结构） ----
    if doc.decisions or doc.actions:
        no = len(doc.parts) + 1
        toc.append(f'<a href="#part-decide">PART {no} · 决议与行动</a>')
        parts_html.append(f'<section class="part" id="part-decide">')
        parts_html.append(f'<div class="phead"><span class="pn">PART {no}</span><h2>决议与行动</h2></div>')
        parts_html.append('<p class="pintro">决议只收录会上明确拍板的句子；待办只收有责任人或有期限的句子，'
                          '缺一项的单独标注，不当成已承诺。</p>')
        if doc.decisions:
            num += 1
            parts_html.append('<section class="mod">')
            parts_html.append(f'<h3><span class="idx">{num:02d}</span>会上拍板</h3><ol class="dec">')
            for d in doc.decisions:
                ref = f'<span class="segref">{esc(d["seg"])}</span>' if d["seg"] else ""
                parts_html.append(f'<li>{rich(d["text"], DEFAULT_TERMS)}{ref}</li>')
            parts_html.append("</ol></section>")
        if doc.actions:
            num += 1
            parts_html.append('<section class="mod">')
            parts_html.append(f'<h3><span class="idx">{num:02d}</span>待办与责任人</h3><ul class="check">')
            for a in doc.actions:
                who = f'<span class="who">{esc(a["owner"])}</span>' if a["owner"] else \
                    '<span class="who warn">未指派</span>'
                due = f'<span class="due">{esc(a["due"])}</span>' if a["due"] else ""
                cls = "" if a["complete"] else ' class="todo"'
                ref = f'<span class="segref">{esc(a["seg"])}</span>' if a["seg"] else ""
                parts_html.append(f'<li{cls}><span>{who}{rich(a["text"], DEFAULT_TERMS)}{due}{ref}</span></li>')
            parts_html.append("</ul></section>")
        parts_html.append("</section>")

    # ---- 证据与边界（规则层固定结构） ----
    no = len(doc.parts) + (1 if (doc.decisions or doc.actions) else 0) + 1
    toc.append(f'<a href="#part-evidence">PART {no} · 证据与边界</a>')
    parts_html.append('<section class="part" id="part-evidence">')
    parts_html.append(f'<div class="phead"><span class="pn">PART {no}</span><h2>证据与边界</h2></div>')
    intro = (data.get("recap") or {}).get("evidenceIntro") or \
        "每条数字与结论都能回到具体一句转写；口述数字与实测数据分开标注，低置信片段不隐藏、只标灰。"
    parts_html.append(f'<p class="pintro">{esc(intro)}</p>')

    if doc.evidence:
        num += 1
        parts_html.append('<section class="mod">')
        parts_html.append(f'<h3><span class="idx">{num:02d}</span>证据底账</h3>')
        parts_html.append('<div class="tbl-scroll"><table><thead><tr>'
                          '<th style="width:52px">时间</th><th>转写原文（展示文本）</th>'
                          '<th style="width:74px">置信</th><th style="width:96px">性质</th>'
                          '</tr></thead><tbody>')
        for e in doc.evidence:
            low = " low" if e["conf"] < 0.6 else ""
            parts_html.append(
                f'<tr><td>{e["ts"]}</td><td>{esc(e["text"])}</td>'
                f'<td class="conf{low}">{e["conf"]:.2f}</td><td>{esc(e["nature"])}</td></tr>'
            )
        parts_html.append("</tbody></table></div>")
        parts_html.append(f'<p class="tbl-note">共 {len(doc.evidence)} 条被引用片段；'
                          f'低置信（&lt;0.60）单独标出，不参与图元数值。</p>')
        parts_html.append("</section>")

    if doc.pending or doc.boundary:
        num += 1
        parts_html.append('<section class="mod">')
        parts_html.append(f'<h3><span class="idx">{num:02d}</span>未决与边界</h3>')
        if doc.pending:
            parts_html.append('<ul class="kv">')
            for p in doc.pending:
                parts_html.append(
                    f'<li><strong>{esc(p["term"])}</strong> · {esc(p["reason"])}'
                    f'<span class="segref">{esc(" / ".join(p["segs"]))}</span></li>'
                )
            parts_html.append("</ul>")
        if doc.boundary:
            parts_html.append('<div class="note"><span class="nlab">边界</span><ul class="kv">')
            for b in doc.boundary:
                parts_html.append(f"<li>{rich(b, DEFAULT_TERMS)}</li>")
            parts_html.append("</ul></div>")
        parts_html.append("</section>")
    parts_html.append("</section>")

    closing = ""
    if doc.closing:
        closing = (f'<div class="closing"><span class="lb">CLOSING / 一句话收尾</span>'
                   f'{rich(doc.closing, DEFAULT_TERMS)}</div>')

    stats = {
        "segs": len(data["segments"]),
        "figs": doc.figure_count,
        "blocks": len(data.get("summaryBlocks") or []),
    }
    footer = (
        '<footer>'
        f'<span class="offline">100% 离线生成 · 无外部字体 / CDN / 脚本</span>'
        f'<span>输入 <b>{stats["segs"]}</b> 句转写 · <b>{stats["blocks"]}</b> 个结构化块 · '
        f'<b>{stats["figs"]}</b> 张数据图</span>'
        f'<span>生成器 <b>{GEN_NAME} v{GEN_VERSION}</b></span>'
        f'<span>产物 <b>{esc(sess.get("dateText", ""))}</b></span>'
        '</footer>'
    )

    return f"""<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light dark">
<title>{esc(doc.title)}</title>
<style>{CSS}</style>
</head>
<body>
<div class="wrap">
<header class="hero">
  <p class="kicker">{esc(doc.kicker)}</p>
  <h1>{esc(doc.title)}</h1>
  <p class="lede">{esc(doc.lede)}</p>
  <div class="chips">{"".join(f'<span class="chip">{esc(c)}</span>' for c in doc.chips)}</div>
  <div class="concl"><span class="lb">CORE / 一句话结论</span><p>{esc(doc.conclusion)}</p></div>
</header>
<nav class="toc" aria-label="分节导航">{"".join(toc)}</nav>
{"".join(parts_html)}
{closing}
{footer}
</div>
</body>
</html>
"""


# =============================================================================
# 6 · 质量门禁（可执行评分表）
# =============================================================================

def run_gate(html: str, doc: Doc, data: dict, warnings: list[str]) -> tuple[bool, list[str], dict]:
    hard: list[str] = []
    soft: list[str] = []
    score: dict[str, tuple[int, int, str]] = {}

    size = len(html.encode("utf-8"))

    # H1 单文件自包含：无网络引用
    net = []
    for pat, label in (
        (r"<script", "内联/外链脚本"),
        (r"<link\b", "外部样式表"),
        (r"@import", "CSS @import"),
        (r"url\(\s*['\"]?https?:", "CSS 远程 url()"),
        (r'src\s*=\s*["\']https?:', "远程 src"),
    ):
        if re.search(pat, html, re.I):
            net.append(label)
    if re.search(r'href\s*=\s*["\']https?://(?!www\.w3\.org)', html, re.I):
        net.append("远程 href")
    if net:
        hard.append("存在外链资源：" + "、".join(sorted(set(net))))
    score["自包含（零外部资源）"] = (25, 0 if net else 25,
                                "单文件内联 CSS/SVG，无 script" if not net else "命中：" + ",".join(net))

    # H2 占位物
    ph = [w for w in ("TODO", "占位", "Lorem", "待补", "示例文本") if w in html]
    if ph:
        hard.append("产物含占位标记：" + "、".join(ph))
    score["无占位内容"] = (10, 0 if ph else 10, "无占位词" if not ph else "命中 " + ",".join(ph))

    # H3 图注与可追溯属性
    figs = re.findall(r"<figure\b[^>]*>", html)
    bad_fig = [f for f in figs if "figcaption" not in html[html.index(f):html.index(f) + 4000]
               or "data-visual-id" not in f or "data-visual-source" not in f]
    caps = html.count("<figcaption")
    if doc.figure_count and caps < doc.figure_count:
        hard.append(f"图注缺失：图 {doc.figure_count} 张，figcaption 只有 {caps} 个")
    no_src = [f for f in figs if 'data-visual-source=""' in f]
    if no_src:
        hard.append(f"{len(no_src)} 张图没有 source 溯源")
    score["图注与溯源（每图 relation+source）"] = (
        20, 20 if (caps >= doc.figure_count and not no_src) else 8,
        f"{caps}/{doc.figure_count} 张图带 figcaption 与 data-visual-source")

    # H4 结构完整
    missing = []
    if not doc.conclusion:
        missing.append("hero 一句话结论")
    if not doc.decisions:
        missing.append("决议")
    if not doc.actions:
        missing.append("行动项")
    if not doc.boundary:
        missing.append("边界声明")
    if not doc.parts:
        missing.append("PART 分节")
    if missing:
        hard.append("结构缺件：" + "、".join(missing))
    score["结构完整（hero/决策/行动/边界）"] = (
        15, 15 if not missing else max(0, 15 - 4 * len(missing)),
        "齐备" if not missing else "缺 " + ",".join(missing))

    # 体积预算
    if size > HARD_MAX_BYTES:
        hard.append(f"产物 {size/1024:.0f}KB 超出预算 {HARD_MAX_BYTES/1024:.0f}KB")
    score["体积预算（≤260KB）"] = (10, 10 if size <= HARD_MAX_BYTES else 0, f"{size/1024:.1f}KB")

    # 无障碍：每个 svg 有 role/aria-label
    svgs = re.findall(r"<svg\b[^>]*>", html)
    no_label = [s for s in svgs if 'role="img"' not in s or "aria-label" not in s]
    if no_label:
        hard.append(f"{len(no_label)} 个 SVG 缺 role=img / aria-label")
    if not svgs:
        score["无障碍标注"] = (8, 4, "无 SVG，无从校验（不计满分）")
    else:
        score["无障碍标注"] = (8, 8 if not no_label else 0,
                             f"{len(svgs)} 个 SVG 均带 aria-label" if not no_label else "有缺失")

    # 内容密度（软）：模块数、每 PART 图数
    density_ok = doc.module_count >= 4 and doc.figure_count >= 4
    score["内容密度"] = (7, 7 if density_ok else 3,
                      f"{doc.module_count} 个模块 / {doc.figure_count} 张图")
    if not density_ok:
        soft.append("模块或图数量偏少，成品接近「摘要卡」而非「回顾」")

    # 证据覆盖（软）：引用片段占全部转写比例
    cover = len(doc.evidence) / max(1, len(data["segments"]))
    score["证据覆盖率"] = (5, 5 if cover >= 0.3 else 2, f"{cover*100:.0f}% 片段被引用")
    if cover < 0.3:
        soft.append("被引用片段不足 30%，读者无法回查多数结论")

    total = sum(v[1] for v in score.values())
    full = sum(v[0] for v in score.values())
    pct = round(total / full * 100)
    if pct < 80:
        soft.append(f"质量分 {pct} 低于 80，建议补图表或补证据")
    return (not hard), hard, {"score": score, "total": total, "full": full, "pct": pct,
                              "soft": soft, "size": size}


def print_report(gate: dict, doc: Doc, warnings: list[str]) -> None:
    print(f"\n{GEN_NAME} v{GEN_VERSION} · 质量门禁")
    print("─" * 62)
    for k, (full, got, note) in gate["score"].items():
        bar = "█" * int(round(got / full * 10)) + "░" * (10 - int(round(got / full * 10)))
        print(f"{k:<22} {bar} {got:>2}/{full:<2}  {note}")
    print("─" * 62)
    print(f"合计 {gate['total']}/{gate['full']} = {gate['pct']} 分 · 产物 {gate['size']/1024:.1f}KB")
    print(f"结构：{len(doc.parts)} 个 PART（编辑层 {doc.part_editorial} / 规则层 {doc.part_rules}）"
          f" · {doc.module_count} 模块 · {doc.figure_count} 图"
          f" · 决议 {len(doc.decisions)} · 待办 {len(doc.actions)} · 证据 {len(doc.evidence)}")
    if warnings:
        print("\n输入告警：")
        for w in warnings:
            print("  · " + w)
    if gate["soft"]:
        print("\n软告警：")
        for s in gate["soft"]:
            print("  · " + s)


# =============================================================================
# 7 · 入口
# =============================================================================

def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(description="清听 · 会议回顾离线生成器（参考实现）")
    ap.add_argument("--input", required=True, help="结构化会议 JSON")
    ap.add_argument("--out", required=True, help="输出 HTML 路径")
    ap.add_argument("--strict", action="store_true", help="软告警也按失败处理")
    ap.add_argument("--quiet", action="store_true", help="只输出最终结论")
    args = ap.parse_args(argv)

    try:
        data = load_input(args.input)
        warnings = validate(data)
    except InputError as e:
        print(f"[输入非法] {e}", file=sys.stderr)
        return 2

    doc = plan(data, warnings)
    html_text = build_html(doc, data, warnings)
    ok, hard, gate = run_gate(html_text, doc, data, warnings)

    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as f:
        f.write(html_text)

    if not args.quiet:
        print_report(gate, doc, warnings)
        print(f"\n已写出：{args.out}")
        print(f"内容指纹：sha256:{hashlib.sha256(html_text.encode()).hexdigest()[:16]}")

    if not ok:
        print("\n[硬门禁失败]", file=sys.stderr)
        for h in hard:
            print("  ✗ " + h, file=sys.stderr)
        return 1
    if args.strict and gate["soft"]:
        print("\n[strict 模式] 软告警视为失败", file=sys.stderr)
        return 1
    if not args.quiet:
        print("\n✓ 硬门禁全部通过")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

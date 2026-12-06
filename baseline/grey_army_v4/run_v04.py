#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
run_v04.py —— 把 SemanticEngine 的导出文档适配成 verify_v0_4.py 认得的口径，然后跑真尺子。

为什么需要适配层：引擎输出的是前端契约（action_items / issues / decision_items，
segments 用 dict 寻址），尺子读的是校验契约（actions / problems / decisions，
segments 按 list 遍历）。两套名字同源，运行前就地转形，不伪造任何字段——
转不出来的东西宁可空着，也不补一个假 deadline。

用法：
    python run_v04.py            # 跑两场真实语料 + corpus_health
    python run_v04.py --selfcheck  # 直接调尺子自检（好桩 8 绿 / 坏桩逐条被逮）
"""
import sys, json, importlib.util
from pathlib import Path

BASE = Path(__file__).resolve().parent
REAL = BASE.parent.parent / "app" / "build" / "real"

spec = importlib.util.spec_from_file_location("v4", BASE / "verify_v0_4.py")
v4 = importlib.util.module_from_spec(spec)
spec.loader.exec_module(v4)


def adapt(doc, min_blocks):
    """把前端契约转成校验契约。只做结构转形，不造值。"""
    # segments: dict -> list（尺子按 list 遍历，dict 会直接崩）
    segs = doc.get("segments")
    if isinstance(segs, dict):
        lst = []
        for k, v in segs.items():
            if isinstance(v, dict):
                s = dict(v)
                s.setdefault("seg_id", k)
                lst.append(s)
        doc["segments"] = lst

    # pending / decisions: {items:[...]} -> [...]
    for key in ("pending", "decisions", "facts"):
        v = doc.get(key)
        if isinstance(v, dict):
            doc[key] = v.get("items", []) or []

    # 契约里这条通道叫 problems，前端叫 issues。同源，补一份别名。
    if not doc.get("problems"):
        doc["problems"] = doc.get("issues", []) or []

    # 块数阈值来自契约 R2：318 句的长会 block_count>=15
    doc["_expect_min_blocks"] = min_blocks
    return doc


def engine_docs():
    docs = []
    plan = [("real_meeting", 15), ("yongkang", 11)]
    for name, minb in plan:
        p = REAL / f"{name}.json"
        if not p.exists():
            print(f"!! 缺导出文档 {p}，先跑 RealMeetingExportTest")
            continue
        d = json.loads(p.read_text(encoding="utf-8"))
        docs.append((name, adapt(d, minb)))
    return docs


def main():
    if "--selfcheck" in sys.argv:
        sys.exit(v4.selfcheck())

    docs = engine_docs()
    if not docs:
        sys.exit(2)

    results = []
    for name, doc in docs:
        for fn in v4.ASSERTS:
            results.append((name,) + fn(doc))
        # V4-6 单独对 corpus_health.json 跑
    health_path = REAL / "corpus_health.json"
    if health_path.exists():
        health = json.loads(health_path.read_text(encoding="utf-8"))
        results.append(("corpus_health",) + v4.assert_corpus_health_array(health))

    fail = [r for r in results if r[2] == "FAIL"]
    for r in results:
        mark = "PASS" if r[2] == "PASS" else "FAIL"
        print(f"[{mark}] {r[0]:14s} {r[1]:12s} {r[3]}")
    print(f"\n=== v0.4 汇总 === 断言 {len(results)} 项 / FAIL {len(fail)}")
    print("结论:", "PASS" if not fail else "FAIL")
    return 0 if not fail else 1


if __name__ == "__main__":
    sys.exit(main())

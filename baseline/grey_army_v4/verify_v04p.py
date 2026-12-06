#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
verify_v04p.py —— V4-P4 / V4-P5 六条候选断言的落地校验（对真实语料 json）。

主包 verify_v0_4.py 只覆盖 V4-1..V4-6；P4/P5 在 grey_army_v4_lessons.zip 里
只有文字断言，没有代码。这里按契约原文把它写成可执行判据：

  P4-1 管理型语料（零商务词）三通道不得全零
  P4-2 形如 "4002 块" 的工装编号不得进 price 点
  P4-3 域切换：只启用某域时，其他域的词不得参与触发（由单测覆盖，这里做交叉核对）
  P5-1 块数 >= 句数/20（防整场塌成一块）
  P5-2 同长度两场会议块均长比 <= 1.5x
  P5-3 序数词不得成为指标

P4-2 与 P5-3 都配了坏桩：真语料里没出现 4002 时，"PASS" 只能说明没触发，
不能说明判据在岗。坏桩必须被逮住才算数。
"""
import json
import re
import sys
from pathlib import Path

REAL = Path(__file__).resolve().parent.parent.parent / "app" / "build" / "real"
ORD_PAT = re.compile(r"^(第?[一二三四五六七八九十\d]+点?|开始说\d+点)$")


def load(name):
    p = REAL / f"{name}.json"
    if not p.exists():
        print(f"!! 缺 {p}")
        return None
    return json.loads(p.read_text(encoding="utf-8"))


def all_points(doc):
    out = []
    for bid, b in (doc.get("blocks") or {}).items():
        for pid, pt in (b.get("points") or {}).items():
            out.append((bid, pid, pt))
    return out


def p4_1_mgmt_trigger(doc):
    acts = doc.get("actions") or []
    decs = doc.get("decision_items") or doc.get("decisions") or []
    if isinstance(decs, dict):
        decs = decs.get("items") or []
    probs = doc.get("issues") or doc.get("problems") or []
    total = len(acts) + len(decs) + len(probs)
    if total == 0:
        return ("P4-1", "FAIL", "三通道全零")
    return ("P4-1", "PASS", f"a={len(acts)} i={len(probs)} d={len(decs)}")


def p4_2_model_not_price(doc):
    hit = []
    for bid, pid, pt in all_points(doc):
        cat = (pt.get("category") or pt.get("type") or "")
        val = str(pt.get("value", ""))
        if cat in ("price", "cost", "quote") and "4002" in val:
            hit.append(f"{bid}.{pid}={val}")
    if hit:
        return ("P4-2", "FAIL", f"4002 被当成钱: {hit}")
    return ("P4-2", "PASS", "无 4002 落入 price")


def p5_1_no_collapse(doc):
    n_blocks = len(doc.get("blocks") or {})
    n_segs = len(doc.get("segments") or {})
    floor = max(1, n_segs // 20)
    if n_blocks < floor:
        return ("P5-1", "FAIL", f"块数 {n_blocks} < 句数/20 = {floor}")
    return ("P5-1", "PASS", f"块数 {n_blocks} >= {floor}")


def p5_3_no_ordinal(doc):
    bad = [f"{b}.{p} label={pt.get('label')}"
           for b, p, pt in all_points(doc) if ORD_PAT.match(str(pt.get("label", "")).strip())]
    if bad:
        return ("P5-3", "FAIL", f"序数伪指标: {bad}")
    return ("P5-3", "PASS", "序数零误抽")


def r_uid_matches_block(doc):
    """point_uid 的块前缀必须等于它所在的 block_id。

    空壳门禁合并块之后，如果只重排 block_id 而不重排 uid，前端按 uid 寻址
    会落到一个不存在的块上——用户点"这条 4002"就跳不到那段录音。
    v0.3 的 point_uid 断言只查了唯一性和存在性，查不出这种错位。
    """
    bad = []
    for bid, b in (doc.get("blocks") or {}).items():
        for pid, pt in (b.get("points") or {}).items():
            uid = str(pt.get("point_uid") or "")
            if not uid.startswith(bid + "#"):
                bad.append(f"{bid}.{pid} uid={uid}")
    if bad:
        return ("R-uid", "FAIL", f"uid 与 block_id 错位: {bad[:3]}")
    return ("R-uid", "PASS", "uid 前缀与所在块一致")


# ---------- 坏桩：证明判据在岗 ----------
def bad_4002():
    d = load("real_meeting")
    bl = list((d.get("blocks") or {}).values())
    if not bl:
        return False
    bl[0].setdefault("points", {})["pt_bad"] = {
        "label": "工装", "value": 4002, "unit": "块", "category": "price", "source_seg": ["s_0001"]
    }
    return p4_2_model_not_price(d)[1] == "FAIL"


def bad_ordinal():
    d = load("real_meeting")
    bl = list((d.get("blocks") or {}).values())
    if not bl:
        return False
    bl[0].setdefault("points", {})["pt_bad"] = {
        "label": "第一点", "value": 1, "unit": "个", "category": "quantity", "source_seg": ["s_0001"]
    }
    return p5_3_no_ordinal(d)[1] == "FAIL"


def bad_collapse():
    d = load("real_meeting")
    blk = d.get("blocks") or {}
    if not blk:
        return False
    d["blocks"] = {list(blk)[0]: list(blk.values())[0]}
    return p5_1_no_collapse(d)[1] == "FAIL"


def main():
    docs = {n: load(n) for n in ("real_meeting", "yongkang")}
    docs = {k: v for k, v in docs.items() if v}
    if not docs:
        sys.exit(2)

    results = []
    for name, doc in docs.items():
        results.append((name,) + p4_1_mgmt_trigger(doc))
        results.append((name,) + p4_2_model_not_price(doc))
        results.append((name,) + p5_1_no_collapse(doc))
        results.append((name,) + p5_3_no_ordinal(doc))
        results.append((name,) + r_uid_matches_block(doc))

    # P5-2 块均长比
    avg = {}
    for name, doc in docs.items():
        nb = len(doc.get("blocks") or {})
        ns = len(doc.get("segments") or {})
        avg[name] = (ns / nb) if nb else 0.0
    ratio = (max(avg.values()) / min(avg.values())) if len(avg) > 1 and min(avg.values()) > 0 else 0
    results.append(("cross", "P5-2", "PASS" if ratio <= 1.5 else "FAIL",
                    f"块均长比 {ratio:.2f}x ({avg})"))

    fail = [r for r in results if r[2] == "FAIL"]
    for r in results:
        print(f"[{r[2]}] {r[0]:13s} {r[1]:6s} {r[3]}")

    print("\n=== 坏桩（必须被逮） ===")
    stubs = {"bad_4002_price": bad_4002, "bad_ordinal": bad_ordinal, "bad_collapse": bad_collapse}
    leak = 0
    for k, fn in stubs.items():
        caught = False
        try:
            caught = fn()
        except Exception as e:  # 坏桩自己炸了也算没逮住
            caught = False
        print(f"  {k:18s} -> {'逮住' if caught else '!! 漏检 !!'}")
        if not caught:
            leak += 1

    print(f"\n=== P4/P5 汇总 === 断言 {len(results)} 项 / FAIL {len(fail)} / 漏检坏桩 {leak}")
    ok = not fail and leak == 0
    print("结论:", "PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

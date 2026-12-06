#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
negcheck_v03.py — 反向验证：把主角自己的输出故意弄坏，看红军标尺会不会响。

为什么必须做这一步：正向全绿只说明"标尺没拦我"，不说明"标尺能拦"。
如果某条断言其实是空跑（比如字段名写错导致取到 None 就跳过），
正向也会绿，而那是假绿。只有"弄坏了立刻红"才能证明这条断言真的在岗。
"""
import copy
import importlib.util
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import run_v03  # noqa: E402

m = run_v03.load_verifier()
base = run_v03.merge_scenarios(sorted(
    p for p in run_v03.E2E_DIR.glob("*.json") if p.name != "merged.json"))


def check(name, mutate, expect_key):
    out = copy.deepcopy(base)
    inp = {"privacy_sanitized": True}
    if name == "privacy_false":
        inp["privacy_sanitized"] = False
    else:
        mutate(out)
    errs = m.run_one(name, inp, out)
    hit = [e for e in errs if expect_key.lower() in e.lower()]
    if hit:
        print(f"[CAUGHT] {name:22s} ← {hit[0][:96]}")
        return True
    print(f"[MISSED] {name:22s} 标尺没响！ 全部错误={errs}")
    return False


def drop_uid(o):
    for b in o["blocks"].values():
        for p in (b.get("points") or {}).values():
            p.pop("point_uid", None)


def block_null(o):
    for b in o["blocks"].values():
        pts = list((b.get("points") or {}).values())
        if any(p.get("acoustic_tag") for p in pts):
            b["acoustic_tag"] = None
            return


def split_sub(o):
    for pd in o["pending"]["items"]:
        for sub in pd.get("sub_items", []):
            sub["source_seg"] = ["s_999"]


def drop_pt04(o):
    o["blocks"]["b_401"]["points"].pop("pt_04", None)


def keep_s501(o):
    o["pending"]["items"].append(
        {"pending_id": "pd_x", "status": "unconfirmed", "source_seg": ["s_501"], "sub_items": []}
    )


def skew_ts(o):
    for b in o["blocks"].values():
        for p in (b.get("points") or {}).values():
            p["source_seg"] = ["00:00"]


def no_privacy(dummy):
    pass


cases = [
    ("drop_point_uid", drop_uid, "point_uid"),
    ("block_null_mix", block_null, "mixed"),
    ("sub_seg_broken", split_sub, "sub_items"),
    ("drop_pt04", drop_pt04, "U1"),
    ("s501_back_to_pool", keep_s501, "U2"),
    ("seek_degrade", skew_ts, "seek"),
    ("privacy_false", no_privacy, "privacy_gate"),
]

ok = 0
for name, fn, key in cases:
    if check(name, fn, key):
        ok += 1

print()
print(f"=== 反向验证 === {ok}/{len(cases)} 条断言被证明在岗")
sys.exit(0 if ok == len(cases) else 1)

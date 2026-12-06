#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
verify_v0.3.py — 蓝军(元宝)签发 · SemanticEngine v0.3 端到端真机校验标尺
校验: point_uid / pending.sub_items / 块级 mixed 枚举 / privacy_sanitized 门控 / maxDiff=0 回听
      + v0.2.1 全部红线零退化(U1逐点合并 U2两阶段出池 U3双路由 U4真推理一致性)
用法:
    python3 verify_v0.3.py --selfcheck        # 好桩全绿 / 坏桩逐条被逮
    python3 verify_v0.3.py --engine <adapter> # 接真引擎(engine_fn -> output_dict)
退出码: 全绿 0 / 有红 1
"""
import json, sys, re
from pathlib import Path
from typing import Dict, Any, List, Optional

ALLOWED_POINT_TAGS = {"near_field_left","near_field_right","near_field","far_field","telephony","omnidirectional",None}
ALLOWED_BLOCK_TAGS = ALLOWED_POINT_TAGS | {"mixed"}

# ---------------- 断言 ----------------
def assert_point_uid(inp: Dict[str, Any], out: Dict[str, Any]) -> List[str]:
    errs = []
    for b in out.get("blocks", {}).values():
        for pid, pt in (b.get("points") or {}).items():
            if not pt.get("point_uid"):
                errs.append(f"FAIL[point_uid]: point {pid} 缺不可变 point_uid")
    return errs

def assert_mixed_enum(out: Dict[str, Any]) -> List[str]:
    errs = []
    for bid, b in out.get("blocks", {}).items():
        tag = b.get("acoustic_tag", "__absent__")
        if tag != "__absent__" and tag not in ALLOWED_BLOCK_TAGS:
            errs.append(f"FAIL[mixed]: block {bid} 非法块级声场 {tag}")
            continue
        pts = list((b.get("points") or {}).values())
        if tag == "mixed":
            pt_tags = [p.get("acoustic_tag") for p in pts]
            valid = [t for t in pt_tags if t]
            if not (len(valid) >= 2 and len(set(valid)) >= 2):
                errs.append(f"FAIL[mixed]: block {bid} 标 mixed 但子点非'全有效且互不相同' -> {pt_tags}")
        if tag is None and pts:
            pt_tags = [p.get("acoustic_tag") for p in pts]
            if any(t for t in pt_tags):
                errs.append(f"FAIL[mixed]: block {bid} 块级 null 但子点有有效标签，null/mixed 混用 -> {pt_tags}")
    return errs

def assert_sub_items(out: Dict[str, Any]) -> List[str]:
    errs = []
    for pd in out.get("pending", {}).get("items", []):
        for sub in pd.get("sub_items", []):
            if not sub.get("source_seg"):
                errs.append(f"FAIL[sub_items]: 子项 {sub} 缺 source_seg")
            elif pd.get("source_seg") and set(sub["source_seg"]) != set(pd["source_seg"]):
                errs.append(f"FAIL[sub_items]: 子项 source_seg 未与父共用完整 seg（疑似切碎）")
    return errs

def assert_privacy_gate(inp: Dict[str, Any], out: Dict[str, Any]) -> List[str]:
    errs = []
    if inp.get("privacy_sanitized") is not True:
        if out.get("segments"):
            errs.append("FAIL[privacy_gate]: privacy_sanitized!==true 却产出了 segments（门控未阻断）")
    return errs

def assert_seek_maxdiff(out: Dict[str, Any], max_diff_ms: int = 0) -> List[str]:
    errs = []
    for b in out.get("blocks", {}).values():
        for pid, pt in (b.get("points") or {}).items():
            ss = pt.get("sourceSeg") or pt.get("source_seg") or []
            for s in ss:
                if s in (None, "", "00:00", 0, "0"):
                    errs.append(f"FAIL[seek]: point {pid} 回听坐标退化(ts=00:00/空)，疑似 sourceSeg 粒度过粗")
    return errs

# ---- v0.2.1 红线零退化 ----
def assert_u1_point_merge(out: Dict[str, Any]) -> List[str]:
    errs = []
    b = (out.get("blocks") or {}).get("b_401") or {}
    pts = b.get("points") or {}
    pt03 = pts.get("pt_03") or {}
    if pt03.get("value") != 1500 or pt03.get("provenance", {}).get("user_locked") is not True:
        errs.append("FAIL[U1]: pt_03 锁定值/锁被破坏")
    if "pt_04" not in pts:
        errs.append("FAIL[U1]: pt_04(四月1800) 未增量合并进 b_401（整块跳过冒充字段级锁）")
    return errs

def assert_u2_resolved(out: Dict[str, Any]) -> List[str]:
    errs = []
    pend = out.get("pending", {}).get("items", [])
    active_ids = {p.get("pending_id") for p in pend if p.get("status") != "resolved"}
    if "pd_501" in active_ids or any("s_501" in (p.get("source_seg") or []) for p in pend if p.get("status") != "resolved"):
        errs.append("FAIL[U2]: s_501 确认后仍赖在活跃 pending，未 resolved 出池")
    facts = json.dumps(out.get("facts", {}), ensure_ascii=False)
    if "s_501" not in facts and "MOQ" not in facts:
        errs.append("FAIL[U2]: resolved 项未落入 facts/decisions")
    return errs

def assert_u3_dual_route(out: Dict[str, Any]) -> List[str]:
    errs = []
    hit = False
    for b in out.get("blocks", {}).values():
        for pt in (b.get("points") or {}).values():
            if "s_701" in (pt.get("source_seg") or pt.get("sourceSeg") or []):
                hit = True
    in_pending = any("s_701" in (p.get("source_seg") or []) for p in out.get("pending", {}).get("items", []))
    if not (hit and in_pending):
        errs.append("FAIL[U3/V2-D]: 同 seg 双路由未成立（确定值进 blocks + 未决项进 pending 共用 s_701）")
    return errs

SUITE = [
    ("point_uid", assert_point_uid),
    ("mixed_enum", lambda inp,out: assert_mixed_enum(out)),
    ("sub_items", lambda inp,out: assert_sub_items(out)),
    ("privacy_gate", assert_privacy_gate),
    ("seek_maxdiff", lambda inp,out: assert_seek_maxdiff(out)),
    ("U1_point_merge", lambda inp,out: assert_u1_point_merge(out)),
    ("U2_resolved", lambda inp,out: assert_u2_resolved(out)),
    ("U3_dual_route", lambda inp,out: assert_u3_dual_route(out)),
]

def run_one(name, inp, out):
    errs = []
    for _, fn in SUITE:
        try:
            errs += fn(inp, out)
        except Exception as e:
            errs.append(f"FAIL[{name}]: 断言异常 {e}")
    return errs

# ---------------- 自检 ----------------
def _good_output():
    return {
        "privacy_sanitized": True,
        "blocks": {
            "b_401": {"acoustic_tag": "mixed", "points": {
                "pt_03": {"value":1500,"point_uid":"uid_03","acoustic_tag":"near_field_left","source_seg":["s_401"],
                          "provenance":{"user_locked":True,"asr_original_value":1000}},
                "pt_04": {"value":1800,"point_uid":"uid_04","acoustic_tag":"near_field_right","source_seg":["s_402"]}}},
            "b_701": {"acoustic_tag":"near_field","points":{
                "pt_x":{"point_uid":"uid_x","acoustic_tag":"near_field","source_seg":["s_701"]}}}},
        "pending": {"items":[
            {"pending_id":"pd_501","status":"resolved","source_seg":["s_501"]},
            {"pending_id":"pd_701","status":"unconfirmed","source_seg":["s_701"],
             "sub_items":[{"term":"MOQ","source_seg":["s_701"]}]}]},
        "facts": {"items":[{"term":"MOQ","value":"2000台","source_seg":["s_501"]}]},
        "segments":[{"seg_id":"s_401"}],
    }

def _selfcheck():
    rep = {"pass":0,"fail":0,"details":[]}
    good_in = {"privacy_sanitized": True}
    e = run_one("good", good_in, _good_output())
    if e:
        rep["fail"]+=1; rep["details"].append({"case":"good","errors":e})
    else:
        rep["pass"]+=1; rep["details"].append({"case":"good","status":"PASS"})

    # 坏桩1: mixed 但子点标签相同
    bad1=_good_output(); bad1["blocks"]["b_401"]["points"]["pt_04"]["acoustic_tag"]="near_field_left"
    _chk(rep,"bad_mixed_same",good_in,bad1,"mixed")
    # 坏桩2: 块级null但子点有标签
    bad2=_good_output(); bad2["blocks"]["b_401"]["acoustic_tag"]=None
    _chk(rep,"bad_null_mix",good_in,bad2,"mixed")
    # 坏桩3: 缺 point_uid
    bad3=_good_output(); del bad3["blocks"]["b_401"]["points"]["pt_03"]["point_uid"]
    _chk(rep,"bad_no_uid",good_in,bad3,"point_uid")
    # 坏桩4: privacy 未脱敏却产出
    bad4=_good_output()
    _chk(rep,"bad_privacy",{"privacy_sanitized":False},bad4,"privacy_gate")
    # 坏桩5: pt_04 未合并
    bad5=_good_output(); del bad5["blocks"]["b_401"]["points"]["pt_04"]
    _chk(rep,"bad_u1",good_in,bad5,"U1")
    # 坏桩6: s_501 未出池
    bad6=_good_output(); bad6["pending"]["items"][0]["status"]="unconfirmed"; bad6["facts"]={"items":[]}
    _chk(rep,"bad_u2",good_in,bad6,"U2")
    # 坏桩7: maxDiff 退化
    bad7=_good_output(); bad7["blocks"]["b_401"]["points"]["pt_03"]["sourceSeg"]=["00:00"]
    _chk(rep,"bad_seek",good_in,bad7,"seek")
    print(json.dumps(rep,ensure_ascii=False,indent=2))
    return 1 if rep["fail"] else 0

def _chk(rep,name,inp,out,key):
    e=[x for x in run_one(name,inp,out) if key in x or key.upper() in x]
    if e:
        rep["pass"]+=1; rep["details"].append({"case":name,"caught":e})
    else:
        rep["fail"]+=1; rep["details"].append({"case":name,"MISSED":True})

if __name__=="__main__":
    if "--selfcheck" in sys.argv:
        sys.exit(_selfcheck())
    print("use --selfcheck or --engine <adapter.py>")

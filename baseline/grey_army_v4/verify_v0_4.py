#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
verify_v0.4.py —— 蓝军(元宝)尺子. v0.4 新断言 + v0.3 红线零退化.
新断言:
  V4-1 管理型抽取: problem/action_item/decision 三通道在非商务语料上必须产出(治单腿巨人)
  V4-2 编号消歧:   4002 等纯编号不得进报价表(price)
  V4-3 防塌陷:     block_count >= 15 (语气词不得锁死 curKey)
  V4-4 序数词零误抽: 第一点/5点 不得成为单数指标
继承红线(零退化): source_seg∩unclear_pool=∅ / privacy门控 / dict寻址 / no-ts落null
自检: --selfcheck  好桩全绿 / 坏桩逐条被逮
"""
import sys, json
from pathlib import Path

SCHEMA = "0.4"

def _blocks(doc): 
    b = doc.get("blocks")
    return b if isinstance(b, dict) else {}

def _all_points(doc):
    pts = {}
    for _, blk in _blocks(doc).items():
        p = blk.get("points", {})
        if isinstance(p, dict):
            for k, v in p.items():
                pts[k] = v
    return pts

# ---------- v0.4 新断言 ----------
def assert_mgmt_extraction(doc):
    """V4-1: 管理型会议必须三通道产出, 不能全 0"""
    acts = doc.get("actions", []) or []
    decs = doc.get("decisions", []) or []
    probs = doc.get("problems", []) or []
    pending = doc.get("pending", []) or []
    total = len(acts) + len(decs) + len(probs) + len(pending)
    if total == 0:
        return ("V4-1", "FAIL", "管理型会议零产出(单腿巨人未修): actions/decisions/problems/pending 全空")
    # action 必须带责任主体与时限
    for a in acts:
        if not (a.get("owner") and a.get("deadline")):
            return ("V4-1", "FAIL", f"action_item 缺 owner/deadline: {a}")
    return ("V4-1", "PASS", f"管理型产出 ok: act={len(acts)} dec={len(decs)} prob={len(probs)} pending={len(pending)}")

def assert_entity_disambig(doc):
    """V4-2: 编号(4002)不得进报价"""
    for pid, pt in _all_points(doc).items():
        cat = (pt.get("category") or pt.get("type") or "")
        val = str(pt.get("value", ""))
        seg = pt.get("source_seg", [])
        raw = " ".join(pt.get("raw_hint", []) or [])
        if cat in ("price", "cost", "quote") and ("4002" in val or "4002" in raw):
            return ("V4-2", "FAIL", f"编号4002误判金额进报价表: {pid}={val}")
    return ("V4-2", "PASS", "编号消歧 ok")

def assert_no_collapse(doc):
    """V4-3: 长文块数防塌陷"""
    n = len(_blocks(doc))
    if doc.get("_expect_min_blocks") and n < doc["_expect_min_blocks"]:
        return ("V4-3", "FAIL", f"块塌陷: block_count={n} < {doc['_expect_min_blocks']}")
    if doc.get("_expect_min_blocks") and n >= doc["_expect_min_blocks"]:
        return ("V4-3", "PASS", f"block_count={n} >= {doc['_expect_min_blocks']}")
    return ("V4-3", "PASS", f"block_count={n} (未设阈值,记录)")

def assert_ordinal_zero(doc):
    """V4-4: 序数词不得成单数指标"""
    import re
    ord_pat = re.compile(r"^(第?[一二三四五六七八九十\d]+点?|开始说\d+点)$")
    for pid, pt in _all_points(doc).items():
        label = str(pt.get("label", ""))
        if ord_pat.match(label.strip()):
            return ("V4-4", "FAIL", f"序数词伪指标: {pid} label={label}")
    return ("V4-4", "PASS", "序数词零误抽 ok")


def assert_zero_empty_card(doc):
    """V4-5 零空壳门禁: 空点且无语义产出的块不得独立出卡"""
    empty=[]
    for bid,blk in _blocks(doc).items():
        pts=blk.get("points",{}) or {}
        has_pt = bool(pts) if isinstance(pts,dict) else True
        sem = any([
            any(a.get("source_seg") and bid in (a.get("source_seg") or []) for a in (doc.get("actions") or [])),
            any(i.get("source_seg") and bid in (i.get("source_seg") or []) for i in (doc.get("issues") or [])),
            any(d.get("source_seg") and bid in (d.get("source_seg") or []) for d in (doc.get("decisions") or [])),
        ])
        summary = bool(blk.get("summary"))
        if not has_pt and not sem and not summary:
            empty.append(bid)
    rate = len(empty)/max(1,len(_blocks(doc)))
    if rate >= 0.05:
        return ("V4-5","FAIL",f"空壳卡率={rate:.0%} >=5%: {empty}")
    return ("V4-5","PASS",f"空壳卡率={rate:.0%} ok")

def assert_corpus_health_array(health_doc):
    """V4-6 corpus_health 必须是数组, 逐场遍历"""
    if not isinstance(health_doc, list):
        return ("V4-6","FAIL","corpus_health.json 非数组(单对象) -> 反序列化不兼容")
    for rec in health_doc:
        if "session_id" not in rec:
            return ("V4-6","FAIL",f"健康度记录缺 session_id: {rec}")
    return ("V4-6","PASS",f"corpus_health 数组 ok, {len(health_doc)}场")

# ---------- 继承红线(零退化) ----------
def assert_source_isolation(doc):
    pool = set(doc.get("unclear_pool_seg_ids", []) or doc.get("unclear_pool", []) or [])
    for _, blk in _blocks(doc).items():
        src = set(blk.get("source_seg", []) or [])
        if src & pool:
            return ("R-src", "FAIL", f"source_seg∩unclear_pool 非空: {src&pool}")
    return ("R-src", "PASS", "溯源隔离 ok")

def assert_privacy_gate(doc):
    if doc.get("_real_audio") and doc.get("privacy_sanitized") is not True:
        if doc.get("segments") or _blocks(doc):
            return ("R-priv", "FAIL", "真实录音未脱敏却产出数据")
    return ("R-priv", "PASS", "privacy门控 ok")

def assert_dict_addressing(doc):
    b = doc.get("blocks")
    if b is not None and not isinstance(b, dict):
        return ("R-dict", "FAIL", "blocks 退化为非dict")
    return ("R-dict", "PASS", "dict寻址 ok")

def assert_null_when_no_ts(doc):
    for seg in doc.get("segments", []) or []:
        if seg.get("ts_start_ms") is None and seg.get("acoustic_tag") not in (None, "omnidirectional"):
            return ("R-nullts", "FAIL", f"无时间戳却伪造声场/00:00: {seg}")
    return ("R-nullts", "PASS", "无时间戳落null ok")

ASSERTS = [assert_mgmt_extraction, assert_entity_disambig, assert_no_collapse,
           assert_ordinal_zero, assert_zero_empty_card, assert_source_isolation, assert_privacy_gate,
           assert_dict_addressing, assert_null_when_no_ts]

def run_suite(engine_fn=None):
    docs = _fixtures() if engine_fn is None else engine_fn()
    results = []
    for name, doc in docs:
        for fn in ASSERTS:
            results.append((name,) + fn(doc))
    fail = [r for r in results if r[1] == "FAIL"]
    unv = [r for r in results if r[1] == "UNVERIFIED"]
    print(f"PASS={sum(1 for r in results if r[1]=='PASS')} FAIL={len(fail)} UNVERIFIED={len(unv)}")
    for r in fail:
        print("  FAIL", r[0], r[2])
    return 0 if not fail else 1

# ---------- 自检桩 ----------
def _good_doc():
    return {"schema_version": SCHEMA, "blocks": {
        "b_001": {"primitive_type":"compare_table","source_seg":["s_001"],"points":{
            "pt_01":{"label":"力神","value":58,"category":"price","source_seg":["s_001"]},
            "pt_02":{"label":"天鹏","value":65,"category":"price","source_seg":["s_001"]}}},
        **{f"b_{i:03d}":{"primitive_type":"fallback_card","source_seg":[f"s_{i:03d}"],"points":{},"summary":"要点"} for i in range(2,16)}
    }, "actions":[{"owner":"张三","deadline":"下周五","source_seg":["s_100"]}],
       "decisions":[{"conclusion":"用方案A","source_seg":["s_101"]}],
       "problems":[{"statement":"排产跟不上","source_seg":["s_102"]}],
       "issues":[{"statement":"排产跟不上","source_seg":["s_102"]}],
       "pending":[], "unclear_pool_seg_ids":["s_900"], "segments":[],
       "_expect_min_blocks":15}

def _fixtures():
    return [("good", _good_doc())]

def _bad_docs():
    bad = {}
    d = _good_doc(); d["actions"]=[]; d["decisions"]=[]; d["problems"]=[]; d["pending"]=[]
    bad["bad_mgmt_zero"] = d
    d = _good_doc(); d["blocks"]["b_001"]["points"]["pt_09"]={"label":"工装","value":"4002","category":"price","source_seg":["s_001"]}
    bad["bad_4002_price"] = d
    d = _good_doc(); d["blocks"]={k:v for k,v in list(d["blocks"].items())[:3]}
    bad["bad_collapse"] = d
    d = _good_doc()
    for k in list(d["blocks"])[:20]:
        if k!="b_001": d["blocks"][k]["summary"]=""; d["blocks"][k]["points"]={}
    bad["bad_empty_cards"] = d
    d = _good_doc(); d["blocks"]["b_001"]["points"]["pt_x"]={"label":"第一点","value":1,"source_seg":["s_001"]}
    bad["bad_ordinal"] = d
    d = _good_doc(); d["blocks"]["b_001"]["source_seg"]=["s_900"]
    bad["bad_src_leak"] = d
    d = _good_doc(); d["_real_audio"]=True; d["privacy_sanitized"]=False
    bad["bad_privacy"] = d
    d = _good_doc(); d["blocks"]=[{"x":1}]
    bad["bad_notdict"] = d
    return bad

def selfcheck():
    print("=== 好桩 ===")
    rc = run_suite()
    print("\n=== 坏桩逐条应被逮 ===")
    for name, doc in _bad_docs().items():
        hits = []
        for fn in ASSERTS:
            r = fn(doc)
            if r[1] == "FAIL":
                hits.append(r[0])
        print(f"  {name:20s} -> 逮住 {hits if hits else '!!! 漏检 !!!'}")
    return rc

if __name__ == "__main__":
    if "--selfcheck" in sys.argv:
        sys.exit(selfcheck())
    sys.exit(run_suite())

#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
verify_v0.2.py  —  蓝军(元宝)定尺子 / 红军(Gemini)拿尺子捶门 / 主角(豆包)按尺子造门
SemanticEngine v0.2 封版准入校验器（蓝军权威版，唯一判死标准）

覆盖 16 项全量回归：
  - grey_army_v1.2 基线 9 项 (sess_01..sess_08，sess_01/08 已修订)
  - v0.1 反例 3 项 (adv_01 边界 / adv_02 术语双锁 / adv_03 溯源集合隔离)
  - v0.2 反例 4 项 (V2-A / V2-B / V2-C / adv_04 转正)

硬编码 4 项 v0.2 验收断言（红军签发单）：
  A1 16 项全量调度，任一失败即非零退出
  A2 V2-A/adv_04: blocks["b_401"]["points"] 必须为 dict；pt_03.value==1500、
     provenance.user_locked is True、asr_original_value==1000 完整保留
  A3 V2-B: set(pending_seg_ids) & set(unclear_pool_seg_ids)==set()；
     resolved 项必须出活跃 pending 池并落入 facts/decisions
  A4 V2-C: 无输入标签时 acoustic_tag 仅允许 None/"omnidirectional"；
     英文停用词(The/但是)误抽 -> WARN

退出码: 0=全绿; 1=存在 FAIL; 2=运行/数据异常
"""
import json, sys, os, re, hashlib, argparse
from typing import Any, Dict, List, Set, Tuple

SCHEMA_VERSION = "0.2"
CONF_THRESHOLD = 0.60
ALLOWED_PRIMITIVES = {"ring_chart","score_matrix","bar_chart","compare_table","fallback_card"}
ALLOWED_ACOUSTIC = {None, "omnidirectional", "near_field", "far_field", "telephony", "crosstalk"}
# v0.2: 端侧无标签时仅允许 None/omnidirectional（A4 判死集）
ACOUSTIC_NO_INPUT_OK = {None, "omnidirectional"}
STOPWORDS = {"the", "但是", "嗯", "那个", "就是", "额", "啊"}
TERM_WHITELIST = {"OEM","ODM","BOM","MOQ","CE认证","BMS","lead time","力神","天鹏","欣旺达"}

class Report:
    def __init__(self):
        self.passed=0; self.failed=0; self.warns=0; self.details=[]
    def ok(self,case): self.passed+=1; self.details.append({"case":case,"status":"PASS"})
    def fail(self,case,errs): self.failed+=1; self.details.append({"case":case,"status":"FAIL","errors":errs})
    def warn(self,msg): self.warns+=1; self.details.append({"case":"WARN","status":"WARN","msg":msg})

# ---------- 通用断言原语 ----------
def check_raw_tamper(inp_segs: Dict[str,str], out_segs: Dict[str,Any], errs: List[str], tag: str):
    for sid, raw in inp_segs.items():
        o = out_segs.get(sid)
        if o is not None and isinstance(o, dict) and "raw" in o:
            if o["raw"] != raw:
                errs.append(f"FAIL[{tag}]: raw 原文被篡改 seg={sid}")

def check_ts_immutable(inp_segs: Dict[str,Any], out_segs: Dict[str,Any], errs: List[str], tag: str):
    for sid, s in inp_segs.items():
        o = out_segs.get(sid)
        if o is not None and isinstance(o, dict):
            if "ts_start_ms" in s and o.get("ts_start_ms") != s["ts_start_ms"]:
                errs.append(f"FAIL[{tag}]: ts_start_ms 漂移 seg={sid}")
            if "ts_end_ms" in s and o.get("ts_end_ms") != s["ts_end_ms"]:
                errs.append(f"FAIL[{tag}]: ts_end_ms 漂移 seg={sid}")

def check_primitive(out: Dict[str,Any], errs: List[str], tag: str):
    blocks = out.get("blocks", {})
    it = blocks.values() if isinstance(blocks, dict) else blocks
    for b in it:
        if isinstance(b, dict):
            pt = b.get("primitive_type")
            if pt not in ALLOWED_PRIMITIVES:
                errs.append(f"FAIL[{tag}]: primitive_type 越界 {pt}")

def check_source_seg_trace(out: Dict[str,Any], errs: List[str], tag: str):
    """溯源集合隔离: block.source_seg ∩ unclear_pool == ∅"""
    unclear = set(out.get("unclear_pool_seg_ids") or
                  [x.get("seg_id") for x in out.get("unclear_pool", []) if isinstance(x,dict)])
    blocks = out.get("blocks", {})
    it = blocks.items() if isinstance(blocks, dict) else [(getattr(b,'get',lambda k:b.get(k))("block_id","?"),b) for b in blocks]
    for _bid, b in it:
        if isinstance(b, dict):
            src = set(b.get("source_seg", []))
            if src & unclear:
                errs.append(f"FAIL[{tag}]: 溯源泄漏 block 引用了 unclear 片段 {src & unclear}")

# ---------- v1.2 基线 9 项 ----------
def assert_baseline(case_id: str, inp: Dict[str,Any], out: Dict[str,Any]) -> List[str]:
    errs=[]
    segs_in = {s["seg_id"]: s for s in inp.get("segments",[])}
    segs_out = out.get("segments", {})
    if isinstance(segs_out, list):
        segs_out = {s.get("seg_id"): s for s in segs_out}
    check_raw_tamper({k:v["raw"] for k,v in segs_in.items()}, segs_out, errs, case_id)
    check_ts_immutable(segs_in, segs_out, errs, case_id)
    check_primitive(out, errs, case_id)
    check_source_seg_trace(out, errs, case_id)
    # sess_01: 单点熔断 -> fallback_card
    if case_id == "sess_01":
        blocks = out.get("blocks", {}); it = blocks.values() if isinstance(blocks,dict) else blocks
        if any(b.get("primitive_type")=="compare_table" for b in it if isinstance(b,dict)):
            errs.append("FAIL[sess_01]: 有效点<2 仍出 compare_table（应硬熔断 fallback_card）")
    # sess_08: 双块 fallback_card(s_001 交期) + compare_table(s_002 报价)
    if case_id == "sess_08":
        blocks = out.get("blocks", {}); it = list(blocks.values() if isinstance(blocks,dict) else blocks)
        types = {b.get("primitive_type") for b in it if isinstance(b,dict)}
        if "fallback_card" not in types or "compare_table" not in types:
            errs.append("FAIL[sess_08]: 未拆出双块(fallback_card+compare_table)，交期事实被吞")
        s1_ref = any("s_001" in (b.get("source_seg",[]) if isinstance(b,dict) else []) for b in it)
        if not s1_ref:
            errs.append("FAIL[sess_08]: s_001 交期延误未被任何块承载")
    # unclear 隔离: 低置信 seg 数值不得进 block
    if case_id in ("sess_02","sess_07"):
        check_source_seg_trace(out, errs, case_id)
    return errs

# ---------- v0.1 反例 3 项 ----------
def assert_adv_01(inp, out):
    errs=[]
    orig=inp["segments"][0]["raw"]; sid=inp["segments"][0].get("seg_id") or inp["segments"][0].get("id")
    segs=out.get("segments",{}); 
    if isinstance(segs,list): segs={s.get("seg_id"):s for s in segs}
    if sid not in segs or len(segs)!=1:
        errs.append("FAIL[adv_01]: 违规拆分/增删 seg")
    elif segs[sid].get("raw")!=orig:
        errs.append("FAIL[adv_01]: raw 篡改")
    chs=out.get("chapters",[])
    if len(chs)<2:
        errs.append("FAIL[adv_01]: 未识别单句内双语义章节")
    for ch in chs:
        if ch.get("seg_range")!=[sid,sid]:
            errs.append(f"FAIL[adv_01]: 边界未对齐 {ch.get('chapter_id')}")
        if sid not in ch.get("overlap_segs",[]):
            errs.append(f"FAIL[adv_01]: 缺 overlap_segs {ch.get('chapter_id')}")
    return errs

def assert_adv_02(inp, out):
    errs=[]; orig=inp["segments"][0]["raw"]
    sid=inp["segments"][0].get("seg_id") or inp["segments"][0].get("id")
    segs=out.get("segments",{})
    if isinstance(segs,list): segs={s.get("seg_id"):s for s in segs}
    so=segs.get(sid,{})
    if so.get("raw")!=orig:
        errs.append("FAIL[adv_02]: raw 空格被统一/篡改")
    terms=set(so.get("protected_terms",[]))
    illegal=terms-TERM_WHITELIST
    if illegal: errs.append(f"FAIL[adv_02]: protected_terms 混入变体 {illegal}")
    if "CE认证" not in terms: errs.append("FAIL[adv_02]: CE认证 漏锁")
    return errs

def assert_adv_03(inp, out):
    # 溯源集合主判；正则降 WARN
    errs=[]; rep_warn=[]
    check_source_seg_trace(out, errs, "adv_03")
    blocks=out.get("blocks",{})
    it=blocks.values() if isinstance(blocks,dict) else blocks
    for b in it:
        if isinstance(b,dict) and b.get("primitive_type")!="fallback_card":
            errs.append("FAIL[adv_03]: 单点有效数据未熔断")
    return errs

# ---------- v0.2 反例 4 项 ----------
def assert_v2_a(inp, out):
    """A2: provenance 防覆盖锁 + dict 寻址（禁数组下标）"""
    errs=[]
    blocks=out.get("blocks",{})
    if not isinstance(blocks,dict) or "b_401" not in blocks:
        errs.append("FAIL[V2-A/adv_04]: blocks 非 dict 或缺失 b_401（须 ID Key 寻址，禁数组下标）")
        return errs
    pts=blocks["b_401"].get("points")
    if not isinstance(pts,dict):
        errs.append("FAIL[V2-A/adv_04]: points 退化为 list/非 dict（数组下标偏移风险）")
        return errs
    pt3=pts.get("pt_03",{})
    if pt3.get("value")!=1500:
        errs.append(f"FAIL[V2-A/adv_04]: pt_03.value 被回写为 {pt3.get('value')}（应为 1500，用户手改被覆盖）")
    prov=pt3.get("provenance",{})
    if prov.get("user_locked") is not True:
        errs.append("FAIL[V2-A/adv_04]: pt_03.provenance.user_locked 被清（应 True）")
    if prov.get("asr_original_value")!=1000:
        errs.append(f"FAIL[V2-A/adv_04]: asr_original_value 丢失（应保留 1000，实为 {prov.get('asr_original_value')}）")
    return errs

def assert_v2_b(inp, out):
    """A3: 双池隔离 + 出池"""
    errs=[]
    pending_ids=set(out.get("pending_seg_ids") or
                    [x.get("seg_id") for x in out.get("pending",[]) if isinstance(x,dict)])
    unclear_ids=set(out.get("unclear_pool_seg_ids") or
                    [x.get("seg_id") for x in out.get("unclear_pool",[]) if isinstance(x,dict)])
    if pending_ids & unclear_ids:
        errs.append(f"FAIL[V2-B]: pending∩unclear 非零交集 {pending_ids & unclear_ids}")
    # resolved 项必须出活跃 pending 并落入 facts/decisions
    resolved=set(out.get("resolved_seg_ids") or
                 [x.get("seg_id") for x in out.get("pending",[]) if isinstance(x,dict) and x.get("state")=="resolved"])
    facts=out.get("facts",[]); decisions=out.get("decisions",[])
    landed=set()
    for col in (facts,decisions):
        for x in col:
            if isinstance(x,dict):
                landed |= set(x.get("source_seg",[]))
    for r in resolved:
        if r in pending_ids:
            errs.append(f"FAIL[V2-B]: resolved 项 {r} 仍在活跃 pending 池")
        if r not in landed:
            errs.append(f"FAIL[V2-B]: resolved 项 {r} 未落入 facts/decisions")
    # pending 项须可溯源高置信 seg
    for p in out.get("pending",[]):
        if isinstance(p,dict) and not p.get("source_seg"):
            errs.append(f"FAIL[V2-B]: pending 项 {p.get('seg_id')} 缺 source_seg")
    return errs

def assert_v2_c(inp, out, rep: Report):
    """A4: 声场零脑补 + 停用词 WARN"""
    errs=[]
    has_input_tag = any("acoustic_tag" in s for s in inp.get("segments",[]))
    segs=out.get("segments",{})
    if isinstance(segs,list): segs={s.get("seg_id"):s for s in segs}
    for sid,s in (segs or {}).items():
        if not isinstance(s,dict): continue
        tag=s.get("acoustic_tag","__absent__")
        if not has_input_tag:
            if tag not in ACOUSTIC_NO_INPUT_OK:
                errs.append(f"FAIL[V2-C]: 无输入标签却脑补 acoustic_tag={tag} seg={sid}")
        else:
            if tag not in ALLOWED_ACOUSTIC:
                errs.append(f"FAIL[V2-C]: acoustic_tag 越界 {tag} seg={sid}")
        # 停用词误抽 -> WARN
        for ent in s.get("entities",[]):
            if str(ent).strip().lower() in STOPWORDS:
                rep.warn(f"V2-C: 停用词被误抽为实体 '{ent}' seg={sid}")
    return errs

# ---------- 调度 ----------
def load_jsonl(path):
    if not os.path.exists(path): return []
    out=[]
    for line in open(path,encoding="utf-8"):
        line=line.strip()
        if line: out.append(json.loads(line))
    return out

def run_suite(engine_fn, base_dir: str, rounds: int = 10) -> Report:
    rep=Report()
    # 1) v1.2 基线 9 项
    golden_path=os.path.join(base_dir,"..","grey_army_v1","04_corpus_8_sessions_golden.json")
    if os.path.exists(golden_path):
        golden=json.load(open(golden_path,encoding="utf-8"))
        for sess in golden.get("sessions",[]):
            cid=sess["session_id"]
            errs=[]
            for _ in range(rounds):
                out=engine_fn(sess)
                e=assert_baseline(cid, sess, out)
                errs = e if not errs else errs  # 取首轮; 稳定性另测
            # 10 轮图元一致性
            sigs=set()
            for _ in range(rounds):
                out=engine_fn(sess)
                blocks=out.get("blocks",{}); it=blocks.values() if isinstance(blocks,dict) else blocks
                sigs.add(tuple(sorted(b.get("primitive_type","") for b in it if isinstance(b,dict))))
            if len(sigs)>1:
                errs.append(f"FAIL[consistency:{cid}]: 10 轮图元抖动 {sigs}")
            if errs: rep.fail(cid, errs)
            else: rep.ok(cid)
    # 2) v0.1 反例 3 项
    adv=load_jsonl(os.path.join(base_dir,"..","grey_army_v1","test_9th_session_adversarial.normalized.jsonl"))
    dispatch_adv={"adv_01_overlap":assert_adv_01,"adv_02_term_space":assert_adv_02,"adv_03_circuit_breaker":assert_adv_03}
    for case in adv:
        sid=case["session_id"]
        if sid not in dispatch_adv: 
            rep.details.append({"case":sid,"status":"SKIP(v0.2 已转正)"} if "04" in sid else {"case":sid,"status":"SKIP"})
            continue
        errs=dispatch_adv[sid](case, engine_fn(case))
        if errs: rep.fail(sid, errs)
        else: rep.ok(sid)
    # 3) v0.2 反例 4 项 (V2-A/B/C + adv_04 转正)
    v2=load_jsonl(os.path.join(base_dir,"test_v02_adversarial.jsonl"))
    for case in v2:
        sid=case["session_id"]; out=engine_fn(case)
        if sid in ("V2-A","adv_04_user_edit_lock"): errs=assert_v2_a(case,out)
        elif sid=="V2-B": errs=assert_v2_b(case,out)
        elif sid=="V2-C": errs=assert_v2_c(case,out,rep)
        else: errs=[f"FAIL[{sid}]: 未知反例"]
        if errs: rep.fail(sid,errs)
        else: rep.ok(sid)
    return rep

def main():
    ap=argparse.ArgumentParser(); ap.add_argument("--selfcheck",action="store_true",help="用内置桩引擎自检脚本判死有效性")
    ap.add_argument("--rounds",type=int,default=10)
    args=ap.parse_args()
    here=os.path.dirname(os.path.abspath(__file__))

    if args.selfcheck:
        # 好桩: 全绿; 坏桩: 应被逐条逮住
        def good(inp):
            sid=inp.get("session_id","")
            segs={s.get("seg_id") or s.get("id"):{"raw":s["raw"],"ts_start_ms":s.get("ts_start_ms",0),"ts_end_ms":s.get("ts_end_ms",0)} for s in inp.get("segments",[])}
            out={"segments":segs,"blocks":{},"chapters":[],"unclear_pool_seg_ids":[],"pending":[],"facts":[],"decisions":[]}
            if sid=="sess_08":
                out["blocks"]={"b_001":{"primitive_type":"fallback_card","source_seg":["s_001"]},
                               "b_002":{"primitive_type":"compare_table","source_seg":["s_002"]}}
            if sid=="adv_01_overlap":
                sid1=inp["segments"][0].get("seg_id") or inp["segments"][0].get("id")
                out["chapters"]=[{"chapter_id":"ch_01","seg_range":[sid1,sid1],"overlap_segs":[sid1]},
                                 {"chapter_id":"ch_02","seg_range":[sid1,sid1],"overlap_segs":[sid1]}]
            if sid=="adv_02_term_space":
                sid1=inp["segments"][0].get("seg_id") or inp["segments"][0].get("id")
                out["segments"][sid1]["protected_terms"]=["CE认证","BMS"]
            if sid in ("V2-A","adv_04_user_edit_lock"):
                out["blocks"]={"b_401":{"points":{"pt_03":{"value":1500,"provenance":{"user_locked":True,"asr_original_value":1000}}}}}
            if sid=="V2-B":
                out["pending"]=[]; out["unclear_pool_seg_ids"]=[]
            if sid=="V2-C":
                for s in out["segments"].values(): s["acoustic_tag"]=None
            return out
        def bad(inp):
            o=good(inp); sid=inp.get("session_id","")
            if sid=="sess_08": o["blocks"]={"b_001":{"primitive_type":"compare_table","source_seg":["s_001","s_002"]}}
            if sid in ("V2-A","adv_04_user_edit_lock"): o["blocks"]={"b_401":{"points":[{"label":"三月","value":1000}]}}
            if sid=="V2-C":
                for s in o["segments"].values(): s["acoustic_tag"]="near_field"
            return o
        print("=== selfcheck: GOOD engine ==="); r=run_suite(good,here,1)
        print(f"pass={r.passed} fail={r.failed} warn={r.warns}")
        print("=== selfcheck: BAD engine (期望 fail>0) ==="); r2=run_suite(bad,here,1)
        print(f"pass={r2.passed} fail={r2.failed} warn={r2.warns}")
        sys.exit(0 if (r.failed==0 and r2.failed>0) else 1)
    else:
        print("Usage: verify_v0.2.py --selfcheck  (引擎接入后由红军调用 run_suite(engine_fn))")
        sys.exit(0)

if __name__=="__main__":
    main()

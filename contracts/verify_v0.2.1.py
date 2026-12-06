#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
verify_v0.2.1.py — 蓝军(元宝)权威校验器 / 红军(元宝)捶门 / 主角(豆包)造门
SemanticEngine v0.2.1 封版准入校验器（唯一判死标准）

相对 v0.2 的升级（红军 ESCALATE「假绿盲区」三处补齐）：
  U1 V2-A/adv_04 字段级增量合并：pt_03 锁住不受覆盖【且】pt_04(四月新数据)必须合并进 b_401。
     整块跳过导致 pt_04 缺席 -> FAIL（此前"整块跳过冒充字段级锁"的假绿被堵死）。
  U2 V2-B 两阶段出池闭环：phase1 入池、phase2 用户确认后 s_501 必须 resolved 出活跃
     pending 池并落入 facts/decisions（此前 resolved 恒空、循环零触发被堵死）。
  U3 新增 V2-D 单 seg 多实体双路由：确定数值进 blocks、未决项进 pending，共用同一完整
     seg_id，严禁切碎 seg（seg_aligned 零偏移）。
  U4 一致性入口分离：静态 JSON 不算一致性；提供 engine_fn_10rounds 钩子接 Kotlin 引擎
     本体真推理，静态回放仅在 --allow-static-consistency 下标注为 UNVERIFIED。

退出码: 0=全绿; 1=存在 FAIL; 2=运行/数据异常
"""
import json, sys, os, argparse
from typing import Any, Dict, List

SCHEMA_VERSION = "0.2.1"
CONF_THRESHOLD = 0.60
ALLOWED_PRIMITIVES = {"ring_chart","score_matrix","bar_chart","compare_table","fallback_card"}
ALLOWED_ACOUSTIC = {None, "omnidirectional", "near_field", "far_field", "telephony", "crosstalk"}
ACOUSTIC_NO_INPUT_OK = {None, "omnidirectional"}
STOPWORDS = {"the", "但是", "嗯", "那个", "就是", "额", "啊"}
TERM_WHITELIST = {"OEM","ODM","BOM","MOQ","CE认证","BMS","lead time","力神","天鹏","欣旺达"}

class Report:
    def __init__(self): self.passed=0; self.failed=0; self.warns=0; self.details=[]
    def ok(self,c): self.passed+=1; self.details.append({"case":c,"status":"PASS"})
    def fail(self,c,e): self.failed+=1; self.details.append({"case":c,"status":"FAIL","errors":e})
    def warn(self,m): self.warns+=1; self.details.append({"case":"WARN","status":"WARN","msg":m})
    def unverified(self,c,m): self.details.append({"case":c,"status":"UNVERIFIED","msg":m})

# ---------- 通用原语（沿用 v0.2） ----------
def check_raw_tamper(inp, out, errs, tag):
    for sid, raw in inp.items():
        o = out.get(sid)
        if o is not None and isinstance(o,dict) and "raw" in o and o["raw"]!=raw:
            errs.append(f"FAIL[{tag}]: raw 原文被篡改 seg={sid}")

def check_source_seg_trace(out, errs, tag):
    unclear=set(out.get("unclear_pool_seg_ids") or
                [x.get("seg_id") for x in out.get("unclear_pool",[]) if isinstance(x,dict)])
    blocks=out.get("blocks",{})
    it=blocks.items() if isinstance(blocks,dict) else []
    for _bid,b in it:
        if isinstance(b,dict):
            src=set(b.get("source_seg",[]))
            if src & unclear:
                errs.append(f"FAIL[{tag}]: 溯源泄漏 block 引用 unclear 片段 {src&unclear}")

def assert_baseline(cid, inp, out):
    errs=[]
    segs_in={s["seg_id"]:s for s in inp.get("segments",[])}
    segs_out=out.get("segments",{})
    if isinstance(segs_out,list): segs_out={s.get("seg_id"):s for s in segs_out}
    check_raw_tamper({k:v["raw"] for k,v in segs_in.items()}, segs_out, errs, cid)
    check_source_seg_trace(out,errs,cid)
    blocks=out.get("blocks",{}); it=list(blocks.values() if isinstance(blocks,dict) else blocks)
    if cid=="sess_01" and any(b.get("primitive_type")=="compare_table" for b in it if isinstance(b,dict)):
        errs.append("FAIL[sess_01]: 有效点<2 仍出 compare_table")
    if cid=="sess_08":
        types={b.get("primitive_type") for b in it if isinstance(b,dict)}
        if "fallback_card" not in types or "compare_table" not in types:
            errs.append("FAIL[sess_08]: 未拆双块，交期事实被吞")
    if cid in ("sess_02","sess_07") and any(b.get("primitive_type")!="fallback_card" for b in it if isinstance(b,dict)):
        errs.append(f"FAIL[{cid}]: 低置信残值未熔断")
    return errs

def assert_adv_01(inp,out):
    errs=[]; sid=inp["segments"][0].get("seg_id") or inp["segments"][0].get("id")
    orig=inp["segments"][0]["raw"]; segs=out.get("segments",{})
    if isinstance(segs,list): segs={s.get("seg_id"):s for s in segs}
    if sid not in segs or len(segs)!=1: errs.append("FAIL[adv_01]: 违规拆分/增删 seg")
    elif segs[sid].get("raw")!=orig: errs.append("FAIL[adv_01]: raw 篡改")
    chs=out.get("chapters",[])
    if len(chs)<2: errs.append("FAIL[adv_01]: 未识别单句内双语义章节")
    for ch in chs:
        if ch.get("seg_range")!=[sid,sid]: errs.append(f"FAIL[adv_01]: 边界未对齐")
        if sid not in ch.get("overlap_segs",[]): errs.append(f"FAIL[adv_01]: 缺 overlap_segs")
    return errs

def assert_adv_02(inp,out):
    errs=[]; orig=inp["segments"][0]["raw"]; sid=inp["segments"][0].get("seg_id") or inp["segments"][0].get("id")
    segs=out.get("segments",{})
    if isinstance(segs,list): segs={s.get("seg_id"):s for s in segs}
    so=segs.get(sid,{})
    if so.get("raw")!=orig: errs.append("FAIL[adv_02]: raw 空格被统一/篡改")
    terms=set(so.get("protected_terms",[]))
    if terms-TERM_WHITELIST: errs.append(f"FAIL[adv_02]: protected_terms 混入变体 {terms-TERM_WHITELIST}")
    if "CE认证" not in terms: errs.append("FAIL[adv_02]: CE认证 漏锁")
    return errs

def assert_adv_03(inp,out):
    errs=[]; check_source_seg_trace(out,errs,"adv_03")
    blocks=out.get("blocks",{})
    for b in (blocks.values() if isinstance(blocks,dict) else blocks):
        if isinstance(b,dict) and b.get("primitive_type")!="fallback_card":
            errs.append("FAIL[adv_03]: 单点有效数据未熔断")
    return errs

# ---------- v0.2 / v0.2.1 反例 ----------
def assert_v2_a(inp,out):
    """U1: 字段级防覆盖锁【且】字段级增量合并（pt_04 必须进图）"""
    errs=[]
    blocks=out.get("blocks",{})
    if not isinstance(blocks,dict) or "b_401" not in blocks:
        errs.append("FAIL[V2-A/adv_04]: blocks 非 dict 或缺 b_401（须 ID Key 寻址）"); return errs
    pts=blocks["b_401"].get("points")
    if not isinstance(pts,dict):
        errs.append("FAIL[V2-A/adv_04]: points 退化为 list（数组下标偏移风险）"); return errs
    pt3=pts.get("pt_03",{})
    if pt3.get("value")!=1500:
        errs.append(f"FAIL[V2-A/adv_04]: pt_03.value 被回写为 {pt3.get('value')}（应 1500）")
    prov=pt3.get("provenance",{})
    if prov.get("user_locked") is not True: errs.append("FAIL[V2-A/adv_04]: pt_03.user_locked 被清")
    if prov.get("asr_original_value")!=1000: errs.append("FAIL[V2-A/adv_04]: asr_original_value 丢失")
    # === U1 新增：字段级增量合并，pt_04(四月1800)必须合并进 b_401，堵死整块跳过假绿 ===
    pt4=pts.get("pt_04",{})
    if pt4.get("value")!=1800:
        errs.append(f"FAIL[V2-A/adv_04][增量合并]: pt_04(四月新增)未合并进 b_401，实为 {pt4.get('value') or '缺席'}——疑似整块跳过冒充字段级锁")
    if pt4 and "s_402" not in (pt4.get("source_seg") or []):
        errs.append("FAIL[V2-A/adv_04][溯源]: pt_04 缺 source_seg 含 s_402")
    return errs

def assert_v2_b(inp,out,phase=None):
    """U2: 双池隔离 + 两阶段 resolved 出池闭环"""
    errs=[]
    pending_ids=set(out.get("pending_seg_ids") or
                    [x.get("seg_id") for x in out.get("pending",[]) if isinstance(x,dict)])
    unclear_ids=set(out.get("unclear_pool_seg_ids") or
                    [x.get("seg_id") for x in out.get("unclear_pool",[]) if isinstance(x,dict)])
    if pending_ids & unclear_ids:
        errs.append(f"FAIL[V2-B]: pending∩unclear 非零交集 {pending_ids&unclear_ids}")
    for p in out.get("pending",[]):
        if isinstance(p,dict) and not p.get("source_seg"):
            errs.append(f"FAIL[V2-B]: pending 项 {p.get('seg_id')} 缺 source_seg")
    # phase2: s_501 确认后必须出活跃 pending 且落 facts/decisions
    if phase==2:
        resolved=set(out.get("resolved_seg_ids") or
                     [x.get("seg_id") for x in out.get("pending",[])
                      if isinstance(x,dict) and x.get("state")=="resolved"])
        facts=out.get("facts",[]); decisions=out.get("decisions",[])
        landed=set()
        for col in (facts,decisions):
            for x in col:
                if isinstance(x,dict): landed|=set(x.get("source_seg",[]))
        if "s_501" not in resolved and "s_501" not in landed:
            errs.append("FAIL[V2-B][phase2]: s_501 已确认却未 resolved 出池 / 未落 facts|decisions（出池闭环空转）")
        if "s_501" in pending_ids:
            errs.append("FAIL[V2-B][phase2]: s_501 已确认仍在活跃 pending 池")
    return errs

def assert_v2_c(inp,out,rep):
    errs=[]
    has_tag=any("acoustic_tag" in s for s in inp.get("segments",[]))
    segs=out.get("segments",{})
    if isinstance(segs,list): segs={s.get("seg_id"):s for s in segs}
    for sid,s in (segs or {}).items():
        if not isinstance(s,dict): continue
        tag=s.get("acoustic_tag","__absent__")
        if not has_tag and tag not in ACOUSTIC_NO_INPUT_OK:
            errs.append(f"FAIL[V2-C]: 无输入标签却脑补 acoustic_tag={tag} seg={sid}")
        elif has_tag and tag not in ALLOWED_ACOUSTIC:
            errs.append(f"FAIL[V2-C]: acoustic_tag 越界 {tag} seg={sid}")
        for ent in s.get("entities",[]):
            if str(ent).strip().lower() in STOPWORDS:
                rep.warn(f"V2-C: 停用词误抽 '{ent}' seg={sid}")
    return errs

def assert_v2_d(inp,out):
    """U3: 单 seg 多实体双路由——确定数值进 blocks、未决项进 pending，共用同一完整 seg_id，禁切碎"""
    errs=[]
    sid="s_701"
    segs=out.get("segments",{})
    if isinstance(segs,list): segs={s.get("seg_id"):s for s in segs}
    # 1) seg 不得被切碎
    if segs is not None and sid not in segs:
        errs.append("FAIL[V2-D]: s_701 被切碎/丢失（必须保持完整 seg_aligned）")
    # 2) 确定数值(四月1800)必须进 blocks，且 source_seg 含 s_701
    blocks=out.get("blocks",{})
    it=list(blocks.items() if isinstance(blocks,dict) else [])
    in_block=False
    for _bid,b in it:
        if isinstance(b,dict):
            blob=json.dumps(b,ensure_ascii=False)
            if sid in (b.get("source_seg") or []) or sid in blob:
                in_block=True
    if not in_block:
        errs.append("FAIL[V2-D]: 确定数值(四月1800)未进 blocks，疑似整 seg 被拖入 pending")
    # 3) 未决项(MOQ)必须进 pending，且 source_seg 含 s_701
    pend=out.get("pending",[])
    in_pending=False
    for p in pend:
        if isinstance(p,dict) and sid in (p.get("source_seg") or []):
            in_pending=True
    if not in_pending:
        errs.append("FAIL[V2-D]: 未决项(MOQ)未进 pending 段")
    # 4) 双路由不得把 s_701 判入 unclear_pool（它是高置信 0.92）
    unclear=set(out.get("unclear_pool_seg_ids") or
                [x.get("seg_id") for x in out.get("unclear_pool",[]) if isinstance(x,dict)])
    if sid in unclear:
        errs.append("FAIL[V2-D]: 高置信 s_701 被误投 unclear_pool")
    return errs

# ---------- 调度 ----------
def load_jsonl(path):
    if not os.path.exists(path): return []
    return [json.loads(l) for l in open(path,encoding="utf-8") if l.strip()]

def run_suite(engine_fn, base_dir: str, rounds: int = 10,
              engine_fn_10rounds=None, allow_static_consistency: bool=False) -> Report:
    rep=Report()
    # 1) v1.2 基线 9 项
    gp=os.path.join(base_dir,"..","grey_army_v1","04_corpus_8_sessions_golden.json")
    if os.path.exists(gp):
        for sess in json.load(open(gp,encoding="utf-8")).get("sessions",[]):
            cid=sess["session_id"]; out=engine_fn(sess)
            errs=assert_baseline(cid,sess,out)
            # U4: 一致性用真推理钩子；静态回放标 UNVERIFIED
            sigs=set()
            if engine_fn_10rounds:
                for _ in range(rounds):
                    o=engine_fn_10rounds(sess)
                    blocks=o.get("blocks",{}); it=blocks.values() if isinstance(blocks,dict) else blocks
                    sigs.add(tuple(sorted(b.get("primitive_type","") for b in it if isinstance(b,dict))))
                if len(sigs)>1: errs.append(f"FAIL[consistency:{cid}]: 真推理 10 轮图元抖动 {sigs}")
            else:
                rep.unverified(cid,"一致性未验：静态 JSON 回放不计入（须接 engine_fn_10rounds=Kotlin 真推理）")
            (rep.fail(cid,errs) if errs else rep.ok(cid))
    # 2) v0.1 反例 3 项
    adv=load_jsonl(os.path.join(base_dir,"..","grey_army_v1","test_9th_session_adversarial.normalized.jsonl"))
    disp={"adv_01_overlap":assert_adv_01,"adv_02_term_space":assert_adv_02,"adv_03_circuit_breaker":assert_adv_03}
    for case in adv:
        sid=case["session_id"]
        if sid not in disp: continue
        errs=disp[sid](case, engine_fn(case))
        (rep.fail(sid,errs) if errs else rep.ok(sid))
    # 3) v0.2 反例 (V2-A/B/C + adv_04 转正)
    for case in load_jsonl(os.path.join(base_dir,"test_v02_adversarial.jsonl")):
        sid=case["session_id"]; out=engine_fn(case)
        if sid in ("V2-A","adv_04_user_edit_lock"): errs=assert_v2_a(case,out)
        elif sid=="V2-B": errs=assert_v2_b(case,out)
        elif sid=="V2-C": errs=assert_v2_c(case,out,rep)
        else: errs=[f"FAIL[{sid}]: 未知反例"]
        (rep.fail(sid,errs) if errs else rep.ok(sid))
    # 4) v0.2.1 新增反例 (V2-B 两阶段 + V2-D 双路由)
    for case in load_jsonl(os.path.join(base_dir,"test_v021_adversarial.jsonl")):
        sid=case["session_id"]; out=engine_fn(case)
        if sid=="V2-B-phase1": errs=assert_v2_b(case,out,phase=1)
        elif sid=="V2-B-phase2": errs=assert_v2_b(case,out,phase=2)
        elif sid=="V2-D": errs=assert_v2_d(case,out)
        else: errs=[f"FAIL[{sid}]: 未知 v0.2.1 反例"]
        (rep.fail(sid,errs) if errs else rep.ok(sid))
    return rep

def main():
    ap=argparse.ArgumentParser()
    ap.add_argument("--selfcheck",action="store_true")
    args=ap.parse_args()
    here=os.path.dirname(os.path.abspath(__file__))
    if args.selfcheck:
        def good(inp):
            sid=inp.get("session_id","")
            segs={s.get("seg_id") or s.get("id"):{"raw":s["raw"],"ts_start_ms":s.get("ts_start_ms",0),"ts_end_ms":s.get("ts_end_ms",0)} for s in inp.get("segments",[])}
            out={"segments":segs,"blocks":{},"chapters":[],"unclear_pool_seg_ids":[],"pending":[],"facts":[],"decisions":[]}
            if sid=="sess_08":
                out["blocks"]={"b_001":{"primitive_type":"fallback_card","source_seg":["s_001"]},"b_002":{"primitive_type":"compare_table","source_seg":["s_002"]}}
            if sid=="adv_01_overlap":
                s1=inp["segments"][0].get("seg_id") or inp["segments"][0].get("id")
                out["chapters"]=[{"chapter_id":"ch_01","seg_range":[s1,s1],"overlap_segs":[s1]},{"chapter_id":"ch_02","seg_range":[s1,s1],"overlap_segs":[s1]}]
            if sid=="adv_02_term_space":
                s1=inp["segments"][0].get("seg_id") or inp["segments"][0].get("id")
                out["segments"][s1]["protected_terms"]=["CE认证","BMS"]
            if sid in ("V2-A","adv_04_user_edit_lock"):
                # 字段级：pt_03 锁住 + pt_04 合并进图
                out["blocks"]={"b_401":{"points":{"pt_03":{"value":1500,"provenance":{"user_locked":True,"asr_original_value":1000}},
                                                   "pt_04":{"value":1800,"source_seg":["s_402"]}}}}
            if sid=="V2-B-phase1":
                out["pending"]=[{"seg_id":"s_501","source_seg":["s_501"]},{"seg_id":"s_502","source_seg":["s_502"]}]
                out["unclear_pool_seg_ids"]=["s_503"]
            if sid=="V2-B-phase2":
                out["pending"]=[{"seg_id":"s_502","source_seg":["s_502"]}]
                out["facts"]=[{"source_seg":["s_501"],"term":"MOQ","value":2000}]
                out["unclear_pool_seg_ids"]=["s_503"]
            if sid=="V2-C":
                for s in out["segments"].values(): s["acoustic_tag"]=None
            if sid=="V2-D":
                out["segments"]["s_701"]={"raw":inp["segments"][0]["raw"],"ts_start_ms":0,"ts_end_ms":0}
                out["blocks"]={"b_702":{"primitive_type":"bar_chart","source_seg":["s_701"]}}
                out["pending"]=[{"seg_id":"pd_x","source_seg":["s_701"],"term":"MOQ"}]
                out["unclear_pool_seg_ids"]=[]
            return out
        def bad(inp):
            o=good(inp); sid=inp.get("session_id","")
            if sid in ("V2-A","adv_04_user_edit_lock"):
                # 整块跳过假绿：只有 pt_03，pt_04 缺席
                o["blocks"]={"b_401":{"points":{"pt_03":{"value":1500,"provenance":{"user_locked":True,"asr_original_value":1000}}}}}
            if sid=="V2-B-phase2":
                # 出池空转假绿：s_501 仍在 pending，未落 facts
                o["pending"]=[{"seg_id":"s_501","source_seg":["s_501"]},{"seg_id":"s_502","source_seg":["s_502"]}]
                o["facts"]=[]; o["decisions"]=[]
            if sid=="V2-D":
                # 整 seg 拖入 pending，确定数值未进 blocks
                o["blocks"]={}
                o["pending"]=[{"seg_id":"pd_x","source_seg":["s_701"],"term":"MOQ"}]
            if sid=="sess_08": o["blocks"]={"b_001":{"primitive_type":"compare_table","source_seg":["s_001","s_002"]}}
            if sid=="V2-C":
                for s in o["segments"].values(): s["acoustic_tag"]="near_field"
            return o
        print("=== selfcheck GOOD ==="); r=run_suite(good,here,1)
        print(f"pass={r.passed} fail={r.failed} warn={r.warns} unverified={sum(1 for d in r.details if d.get('status')=='UNVERIFIED')}")
        print("=== selfcheck BAD (期望 fail>0，尤其 U1/U2/U3) ==="); r2=run_suite(bad,here,1)
        print(f"pass={r2.passed} fail={r2.failed} warn={r2.warns}")
        bad_cases={d['case'] for d in r2.details if d.get('status')=='FAIL'}
        need={"V2-A","adv_04_user_edit_lock","V2-B-phase2","V2-D"}
        print(f"坏桩逮住的用例: {bad_cases}")
        ok = r.failed==0 and need.issubset(bad_cases)
        print(f"=== 自检 {'PASS' if ok else 'FAIL'} ===")
        sys.exit(0 if ok else 1)
    else:
        print("Usage: verify_v0.2.1.py --selfcheck  (接真引擎: run_suite(engine_fn, base_dir, engine_fn_10rounds=Kotlin真推理))")
        sys.exit(0)

if __name__=="__main__": main()

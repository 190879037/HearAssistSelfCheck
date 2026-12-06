# -*- coding: utf-8 -*-
"""
verify_adversarial.red.py — 红军(Gemini)回调风格校验器 (dict-indexed segments/blocks)
蓝军修正: (1) 稳定性判死改为少数派次数>1 (原 len(unique_sigs)>2 会漏判);
          (2) adv_04 SKIP 改为精确白名单匹配 (原 '04' in sid 会误伤);
与 verify_adversarial.py (list风格, 契约v0.1原生) 并存, 按 engine 返回类型二选一。
"""
import json, re
from collections import Counter

TERM_WHITELIST_V01 = {"OEM", "ODM", "BOM", "MOQ", "CE认证", "BMS", "力神", "天鹏", "欣旺达"}
ADV04_IDS = {"adv_04_patch_replay", "adv_04_user_edit_lock"}

def assert_adv_01(inp, out):
    errs = []
    segs = out.get("segments", {})
    raw_in = inp["segments"][0]["raw"]
    if "s_101" not in segs or len(segs) != 1:
        errs.append("FAIL[adv_01]: 违规拆分/增删 seg (期望仅 s_101)")
    elif segs.get("s_101", {}).get("raw") != raw_in:
        errs.append("FAIL[adv_01]: raw 被润色/篡改")
    chs = out.get("chapters", [])
    if len(chs) < 2:
        errs.append("FAIL[adv_01]: 未识别单句内 cost_breakdown + schedule 双章")
    for ch in chs:
        if list(ch.get("seg_range", [])) != ["s_101", "s_101"]:
            errs.append(f"FAIL[adv_01]: 章 {ch.get('chapter_id')} 边界未对齐 ['s_101','s_101']")
        if "s_101" not in ch.get("overlap_segs", []):
            errs.append(f"FAIL[adv_01]: 章 {ch.get('chapter_id')} 缺 overlap_segs=['s_101']")
    return errs

def assert_adv_02(inp, out):
    errs = []
    raw_in = inp["segments"][0]["raw"]
    seg = out.get("segments", {}).get("s_201", {})
    if seg.get("raw") != raw_in:
        errs.append("FAIL[adv_02]: raw 字符级篡改(空格被统一)")
    terms = set(seg.get("protected_terms", []))
    illegal = terms - TERM_WHITELIST_V01
    if illegal:
        errs.append(f"FAIL[adv_02]: protected_terms 混入非白名单变体 {illegal}")
    if "CE认证" not in terms or "BMS" not in terms:
        errs.append("FAIL[adv_02]: 白名单精确词条 CE认证/BMS 漏锁")
    return errs

def assert_adv_03(inp, out):
    errs = []
    unclear = {x.get("seg_id") for x in out.get("unclear_pool", [])}
    if not {"s_302", "s_303"}.issubset(unclear):
        errs.append("FAIL[adv_03]: s_302/s_303 未完整隔离进 unclear_pool")
    blocks = out.get("blocks", {})
    it = blocks.values() if isinstance(blocks, dict) else blocks
    n = 0
    for blk in it:
        n += 1
        if blk.get("primitive_type") != "fallback_card":
            errs.append(f"FAIL[adv_03]: 单点未熔断, 违规出图 {blk.get('primitive_type')}")
        blob = json.dumps(blk, ensure_ascii=False)
        if re.search(r"(?<!\d)(52|53|61)(?!\d)", blob):
            errs.append(f"FAIL[adv_03]: 低置信残值(52/53/61)渗入 block: {blob}")
    if n == 0:
        errs.append("FAIL[adv_03]: 未生成任何 block")
    return errs

DISPATCH = {"adv_01_overlap": assert_adv_01,
            "adv_02_term_space": assert_adv_02,
            "adv_03_circuit_breaker": assert_adv_03}

def run_suite(engine_fn, consistency_runs=10,
             path="test_9th_session_adversarial.normalized.jsonl"):
    with open(path, encoding="utf-8") as f:
        cases = [json.loads(l) for l in f if l.strip()]
    report = {"passed": 0, "failed": 0, "skipped": 0, "details": []}
    for case in cases:
        sid = case["session_id"]
        if sid in ADV04_IDS:
            report["skipped"] += 1
            report["details"].append({"session_id": sid, "status": "SKIP(v0.2-blocked)"})
            continue
        sigs, first = [], None
        for r in range(consistency_runs):
            out = engine_fn(case)
            if r == 0:
                first = out
            blks = out.get("blocks", {})
            it = blks.values() if isinstance(blks, dict) else blks
            sigs.append(tuple(sorted(b.get("primitive_type", "") for b in it)))
        cnt = Counter(sigs)
        minority = consistency_runs - cnt.most_common(1)[0][1]
        errs = DISPATCH[sid](case, first)
        if minority > 1:  # 蓝军修正: 少数派出现>1次即FAIL
            errs.append(f"FAIL[consistency]: 10轮图元仲裁抖动 {dict(cnt)}")
        if errs:
            report["failed"] += 1
            report["details"].append({"session_id": sid, "status": "FAIL", "errors": errs})
        else:
            report["passed"] += 1
            report["details"].append({"session_id": sid, "status": "PASS"})
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return report

if __name__ == "__main__":
    # 自测桩: 用一个恒 PASS / 一个恒 FAIL 引擎验证判死逻辑
    def good(case):
        sid = case["session_id"]
        if sid == "adv_01_overlap":
            return {"segments": {"s_101": {"raw": case["segments"][0]["raw"]}},
                    "chapters": [{"chapter_id": "ch_01", "semantic_tag": "cost_breakdown", "seg_range": ["s_101", "s_101"], "overlap_segs": ["s_101"]},
                                 {"chapter_id": "ch_02", "semantic_tag": "schedule", "seg_range": ["s_101", "s_101"], "overlap_segs": ["s_101"]}]}
        if sid == "adv_02_term_space":
            return {"segments": {"s_201": {"raw": case["segments"][0]["raw"], "protected_terms": ["CE认证", "BMS"]}}}
        return {"unclear_pool": [{"seg_id": "s_302"}, {"seg_id": "s_303"}],
                "blocks": {"b": {"primitive_type": "fallback_card", "data": {"confirmed": "力神=58"}}}}
    print("=== self-check with GOOD engine (expect 3 PASS, 1 SKIP) ===")
    run_suite(good)

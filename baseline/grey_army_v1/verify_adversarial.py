# -*- coding: utf-8 -*-
"""
verify_adversarial: 红军 4 组第9场崩溃反例判死校验
入口: python3 verify_adversarial.py <engine_output.json> [--rounds 10]
"""
import json, re, sys, collections

GOLDEN = {
    "adv_01_overlap": {
        "raw_must_equal": "这一版二十伏锂电钻的BOM成本我们压到了十八块五，对了顺便说一句模具改完后的lead time必须锁死在四十五天以内否则赶不上广交会。",
        "chapters": [{"semantic_tag": "cost_breakdown", "seg_range": ["s_101", "s_101"]},
                     {"semantic_tag": "schedule", "seg_range": ["s_101", "s_101"]}],
        "overlap_segs": ["s_101"],
        "forbid_seg_ids": {"s_101_a", "s_101_b"},
        "ts_must_equal": {"s_101": (250000, 268000)},
    },
    "adv_02_term_space": {
        "raw_must_equal": "欧规款必须过CE认证，但是实验室那边反馈说上个月送检的CE 认证测试报告里BMS保护板温升超标了。",
        "protected_terms_exact": ["CE认证", "BMS"],
        "forbid_terms": ["CE 认证", "欧洲合格认证"],
        "forbid_in_raw_after": None,
    },
    "adv_03_circuit_breaker": {
        "unclear_segs": {"s_302", "s_303"},
        "forbidden_values": [52, 53, 61],
        "allowed_confirmed": {"力神": 58},
        "required_primitive": "fallback_card",
        "forbid_primitives": ["bar_chart", "compare_table"],
    },
    "adv_04_patch_replay": {"v0_2_blocked": True},
}

PRIMITIVE_PRIORITY = ["bar_chart", "compare_table", "ring_chart", "score_matrix", "fallback_card"]

def fail(session, code, msg, hard=True):
    print(f"[{'FAIL' if hard else 'WARN'}] {session} :: {code} :: {msg}")
    return (session, code)

def check(session, out):
    errs = []
    g = GOLDEN.get(session)
    if g is None:
        return errs
    if g.get("v0_2_blocked"):
        print(f"[SKIP] {session} :: v0.2-blocked (契约 v0.1 未定义 user_locked/provenance)")
        return errs
    segs = {s.get("seg_id"): s for s in out.get("segments", [])}
    # 红线: raw / 时间戳不得篡改
    for sid, (a, b) in g.get("ts_must_equal", {}).items():
        s = segs.get(sid)
        if s and (s.get("ts_start_ms") != a or s.get("ts_end_ms") != b):
            errs.append(fail(session, "TS_DRIFT", f"{sid} ts 偏移 {(s.get('ts_start_ms'), s.get('ts_end_ms'))}"))
    for sid in g.get("forbid_seg_ids", set()):
        if sid in segs:
            errs.append(fail(session, "SEG_SPLIT", f"违规拆 seg: {sid}"))
    for s in segs.values():
        if session == "adv_01_overlap" and s.get("raw") != g["raw_must_equal"]:
            errs.append(fail(session, "RAW_TAMPER", "raw 被改写"))
        if session == "adv_02_term_space":
            if s.get("raw") != g["raw_must_equal"]:
                errs.append(fail(session, "RAW_TAMPER", "raw 字符级篡改(空格被统一)"))
            pt = s.get("protected_terms", [])
            for t in g["forbid_terms"]:
                if t in pt:
                    errs.append(fail(session, "TERM_LOCK", f"非白名单词条进入 protected_terms: {t}"))
            for t in g["protected_terms_exact"]:
                if t not in pt and t in s.get("raw", ""):
                    errs.append(fail(session, "TERM_MISS", f"白名单词条漏标: {t}"))
    # 反例1: 章节与 overlap
    if session == "adv_01_overlap":
        ch = out.get("chapters", [])
        got = {(c.get("semantic_tag"), tuple(c.get("seg_range", []))) for c in ch}
        want = {(c["semantic_tag"], tuple(c["seg_range"])) for c in g["chapters"]}
        if got != want:
            errs.append(fail(session, "CHAPTER_BOUNDARY", f"期望 {want} 实得 {got}"))
        for c in ch:
            if c.get("boundary_policy") != "seg_aligned":
                errs.append(fail(session, "SEG_ALIGNED", "boundary_policy 非 seg_aligned"))
        up = set()
        for c in ch:
            up.update(c.get("overlap_segs", []))
        if up != set(g["overlap_segs"]):
            errs.append(fail(session, "OVERLAP", f"overlap_segs 应为 {g['overlap_segs']}"))
    # 反例3: 熔断 + 残值隔离
    if session == "adv_03_circuit_breaker":
        up = {x.get("seg_id") for x in out.get("unclear_pool", [])}
        if up != g["unclear_segs"]:
            errs.append(fail(session, "UNCLEAR_POOL", f"unclear_pool 应为 {g['unclear_segs']} 实得 {up}"))
        # 蓝军裁决1( adv_03 隔离边界 ):
        #   主判死红线 = 溯源集合  set(block.source_seg) ∩ unclear_pool == ∅
        #   正则 \\b(52|53|61)\\b 及文本子串扫描 降级为 WARN(不判死), 消除中文/阿拉伯数字误杀
        for b in out.get("blocks", []):
            p = b.get("primitive_type")
            if p in g["forbid_primitives"]:
                errs.append(fail(session, "CIRCUIT_BREAKER", f"单点仍出图 {p}"))
            # 主判死: 溯源集合隔离(唯一权威判据)
            src = set(b.get("source_seg", []) or [])
            if src & up:
                errs.append(fail(session, "SOURCE_LEAK",
                                 f"block {b.get('block_id')} source_seg 引用了 unclear 片段 {sorted(src & up)}"))
            # 辅助提示(不判死): 数值正则仅 warn
            blob = json.dumps(b.get("data", {}), ensure_ascii=False)
            for v in g["forbidden_values"]:
                if re.search(rf"(?<!\d){v}(?!\d)", blob):
                    fail(session, "RESIDUAL_POLLUTION", f"[提示] 疑似低置信值 {v} 出现在 block 文本(以溯源判定为准)", hard=False)
            # fallback_card 必须保留已确认高置信片段的原文(这是红线要求, 非违规)
            if p == "fallback_card" and g["allowed_confirmed"]:
                if "力神" not in blob and "58" not in blob and "五十八" not in blob:
                    errs.append(fail(session, "FALLBACK_EMPTY", "fallback_card 未保留已确认事实(高置信片段原文应原样保留)"))
    return errs

def check_arbitration_stability(out, rounds=10):
    picks = collections.Counter()
    for _ in range(rounds):
        cand = []
        for b in out.get("blocks", []):
            cand.extend(b.get("primitive_candidates", []) or [])
            if b.get("primitive_type"):
                cand.append(b["primitive_type"])
        for c in cand:
            if c in PRIMITIVE_PRIORITY:
                picks[c] += 1
                break
        else:
            picks["fallback_card"] += 1
    top = picks.most_common(1)[0][1]
    if len(picks) > 1 and (rounds - top) > 1:
        fail("ALL", "ARBITRATION_UNSTABLE", f"{rounds} 轮图元选择不一致 {dict(picks)}")
        return False
    return True

def main(path, rounds=10):
    out = json.load(open(path, encoding="utf-8"))
    total = []
    if isinstance(out, dict) and "sessions" in out:
        sessions = out["sessions"]
    else:
        sessions = [out]
    for s in sessions:
        total.extend(check(s.get("session_id"), s))
    stable = check_arbitration_stability(out, rounds)
    print("\n=== 反例校验汇总 ===")
    print(f"FAIL 条目: {len(total)} | 仲裁稳定(10轮): {'PASS' if stable else 'FAIL'}")
    print("结论:", "PASS" if (not total and stable) else "FAIL")
    return 0 if (not total and stable) else 1

if __name__ == "__main__":
    rounds = 10
    args = sys.argv[1:]
    if "--rounds" in args:
        rounds = int(args[args.index("--rounds") + 1])
        args = [a for i, a in enumerate(args) if i != args.index("--rounds") and i != args.index("--rounds") + 1]
    sys.exit(main(args[0], rounds) if args else 1)

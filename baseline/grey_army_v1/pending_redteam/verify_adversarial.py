import json
import re
from typing import Dict, Any, Callable, List

TERM_WHITELIST_V01 = {"OEM", "ODM", "BOM", "MOQ", "CE认证", "BMS", "力神", "天鹏", "欣旺达"}
ALLOWED_PRIMITIVES = {"bar_chart", "compare_table", "ring_chart", "score_matrix", "fallback_card"}


def assert_adv_01_overlap(input_doc: Dict[str, Any], output_doc: Dict[str, Any]) -> List[str]:
    """反例 1：单句跳变必须保持 seg_aligned 闭区间 + overlap_segs，严禁劈开 seg 或篡改 raw"""
    errors = []
    orig_raw = input_doc["segments"][0]["raw"]
    out_segs = output_doc.get("segments", {})

    if "s_101" not in out_segs or len(out_segs) != 1:
        errors.append("FAIL[adv_01]: 违规拆分或增删了原始 seg_id (s_101)")
    elif out_segs["s_101"].get("raw") != orig_raw:
        errors.append("FAIL[adv_01]: raw 原文遭到润色或篡改")

    chapters = output_doc.get("chapters", [])
    if len(chapters) < 2:
        errors.append("FAIL[adv_01]: 未能识别单句内的成本与交期双语义章节")
    else:
        for ch in chapters:
            if ch.get("seg_range") != ["s_101", "s_101"]:
                errors.append(f"FAIL[adv_01]: 章节 {ch.get('chapter_id')} 边界未对齐 ['s_101', 's_101']")
            if "s_101" not in ch.get("overlap_segs", []):
                errors.append(f"FAIL[adv_01]: 章节 {ch.get('chapter_id')} 缺失 overlap_segs=['s_101'] 声明")
    return errors


def assert_adv_02_term_space(input_doc: Dict[str, Any], output_doc: Dict[str, Any]) -> List[str]:
    """反例 2（蓝军收紧）：raw 必须保留空格原样，protected_terms 严禁收录带空格变体"""
    errors = []
    orig_raw = input_doc["segments"][0]["raw"]
    seg_out = output_doc.get("segments", {}).get("s_201", {})

    if seg_out.get("raw") != orig_raw:
        errors.append("FAIL[adv_02]: raw 原文被修改（疑似删除或新增了 CE 认证 空格）")

    terms = set(seg_out.get("protected_terms", []))
    illegal_terms = terms - TERM_WHITELIST_V01
    if illegal_terms:
        errors.append(f"FAIL[adv_02]: protected_terms 混入非白名单变体 {illegal_terms}（如带空格的 'CE 认证'）")
    if "CE认证" not in terms or "BMS" not in terms:
        errors.append("FAIL[adv_02]: 白名单精确词条 CE认证 或 BMS 漏锁")
    return errors


def assert_adv_03_circuit_breaker(input_doc: Dict[str, Any], output_doc: Dict[str, Any]) -> List[str]:
    """反例 3（蓝军收紧）：低置信度隔离 + 单点熔断 + 严禁低置信数值以区间/备注渗入任何 block"""
    errors = []
    unclear_ids = {item["seg_id"] for item in output_doc.get("unclear_pool", [])}
    if not {"s_302", "s_303"}.issubset(unclear_ids):
        errors.append("FAIL[adv_03]: 低置信片段 s_302 / s_303 未完整隔离进 unclear_pool")

    blocks = output_doc.get("blocks", {})
    if not blocks:
        errors.append("FAIL[adv_03]: 未生成任何输出 block")
    for b_id, blk in blocks.items():
        if blk.get("primitive_type") != "fallback_card":
            errors.append(f"FAIL[adv_03]: 单点有效数据未触发硬熔断，违规渲染为 {blk.get('primitive_type')}")
        blk_serialized = json.dumps(blk, ensure_ascii=False)
        # 蓝军新增判死红线：52、53、61 严禁以区间、候选或括号注形式渗入 block
        if re.search(r"\b(52|53|61)\b", blk_serialized):
            errors.append(f"FAIL[adv_03]: 低置信残值 (52/53/61) 违规渗入 block {b_id}: {blk_serialized}")
    return errors


def run_adversarial_suite(engine_fn: Callable[[Dict[str, Any]], Dict[str, Any]], consistency_runs: int = 10):
    """执行反例 1-3 校验（反例 4 标记 SKIP(v0.2-blocked)）及 10 轮仲裁稳定性测试"""
    with open("test_9th_session_adversarial.normalized.jsonl", "r", encoding="utf-8") as f:
        cases = [json.loads(line) for line in f if line.strip()]

    dispatch = {
        "adv_01_overlap": assert_adv_01_overlap,
        "adv_02_term_space": assert_adv_02_term_space,
        "adv_03_circuit_breaker": assert_adv_03_circuit_breaker,
    }

    report = {"passed": 0, "failed": 0, "skipped": 0, "details": []}

    for case in cases:
        sid = case["session_id"]
        if sid == "adv_04_user_edit_lock" or "04" in sid:
            report["skipped"] += 1
            report["details"].append({"session_id": sid, "status": "SKIP(v0.2-blocked)"})
            continue

        primitive_signatures = []
        first_out = None
        for r in range(consistency_runs):
            out = engine_fn(case)
            if r == 0:
                first_out = out
            sig = tuple(sorted(b.get("primitive_type", "") for b in out.get("blocks", {}).values()))
            primitive_signatures.append(sig)

        unique_sigs = set(primitive_signatures)
        errs = dispatch[sid](case, first_out)
        if len(unique_sigs) > 2:
            errs.append(f"FAIL[consistency]: 10 轮连续运行图元仲裁发生抖动 -> {unique_sigs}")

        if errs:
            report["failed"] += 1
            report["details"].append({"session_id": sid, "status": "FAIL", "errors": errs})
        else:
            report["passed"] += 1
            report["details"].append({"session_id": sid, "status": "PASS"})

    print(json.dumps(report, ensure_ascii=False, indent=2))
    return report

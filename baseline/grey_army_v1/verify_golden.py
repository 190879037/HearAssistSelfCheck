import json, sys, re

PATH = "/data/workspace/baseline/grey_army_v1/04_corpus_8_sessions_golden.json"
data = json.load(open(PATH, encoding="utf-8"))

PRIMITIVES = {"ring_chart","score_matrix","bar_chart","compare_table","fallback_card"}
# 优先级按图元类型建表：bar_chart 是 time_series 的渲染形态，占最高位
PRIORITY = {"bar_chart":1,"compare_table":2,"ring_chart":3,"score_matrix":4,"fallback_card":5}
CONF_TH = data["conf_threshold"]
GLOBAL_TERMS = set(data["protected_terms_global"])

errors = []
def chk(cond, msg):
    if not cond:
        errors.append(msg)

def walk_num(node, raw_blob, seg_id):
    """数字归一核验：value 非空的节点，其 raw_text 应能在原话中找到对应中文数字或阿拉伯数字。"""
    if isinstance(node, dict):
        if "value" in node and node.get("value") is not None:
            raw_text = node.get("raw_text","")
            if raw_text and raw_text != "待确认":
                chk(raw_text in raw_blob or str(node["value"]) in raw_blob,
                    f"[{seg_id}] 数字归一失配: raw_text='{raw_text}' value={node['value']} 不在原话中")
        for v in node.values():
            walk_num(v, raw_blob, seg_id)
    elif isinstance(node, list):
        for v in node:
            walk_num(v, raw_blob, seg_id)

for s in data["sessions"]:
    segs = {seg["seg_id"]: seg for seg in s["segments"]}

    # 指标4：时间戳边界——start<end，且同会话内按时间序不重叠
    last_end = -1
    for seg in s["segments"]:
        chk(seg["ts_start_ms"] < seg["ts_end_ms"], f"[{s['session_id']}/{seg['seg_id']}] 时间戳 start>=end")
        chk(seg["ts_start_ms"] >= last_end, f"[{s['session_id']}/{seg['seg_id']}] 时间戳与上一句重叠/乱序")
        last_end = seg["ts_end_ms"]
        # 指标3：术语零改写——protected_terms 必须原样出现在 raw 中
        for t in seg["protected_terms"]:
            chk(t in seg["raw"], f"[{s['session_id']}/{seg['seg_id']}] 术语'{t}'未在raw中原样保留")

    # 指标4：chapters 的 seg_range 必须严丝合缝落在 seg 边界，且不引用不存在的 seg
    for ch in s["chapters"]:
        r0, r1 = ch["seg_range"][0], ch["seg_range"][-1]
        chk(r0 in segs and r1 in segs, f"[{s['session_id']}/{ch['chapter_id']}] seg_range 引用了不存在的seg")
        if r0 in segs and r1 in segs:
            chk(segs[r0]["ts_start_ms"] <= segs[r1]["ts_end_ms"],
                f"[{s['session_id']}/{ch['chapter_id']}] seg_range 时间区间非法")
        # 低置信度 seg 不得进入章节（conf<TH 且 need_review 应被隔离）
        for sid in ch["seg_range"]:
            if sid in segs:
                chk(segs[sid]["confidence"] >= CONF_TH or not segs[sid]["need_review"],
                    f"[{s['session_id']}/{ch['chapter_id']}] 低置信seg {sid} 进入了章节")

    # 指标2：图元类型落枚举 + 仲裁优先级（candidates 优先级须低于选中）
    for b in s["blocks"]:
        chk(b["primitive_type"] in PRIMITIVES, f"[{s['session_id']}/{b['block_id']}] 非法图元类型")
        sel = PRIORITY.get(b["primitive_type"], 99)
        for c in b.get("primitive_candidates", []):
            chk(PRIORITY.get(c,99) > sel,
                f"[{s['session_id']}/{b['block_id']}] 仲裁违规: 候选'{c}'优先级不低于选中'{b['primitive_type']}'")
        # block.source_seg 必须存在且非低置信
        for sid in b.get("source_seg", []):
            chk(sid in segs, f"[{s['session_id']}/{b['block_id']}] source_seg {sid} 不存在")
            if sid in segs:
                chk(segs[sid]["confidence"] >= CONF_TH,
                    f"[{s['session_id']}/{b['block_id']}] 低置信seg {sid} 进入了block")

    # 指标1：数字归一 raw_text 对照（逐 block 拿该 block 涉及 seg 的原话拼接）
    for b in s["blocks"]:
        blob = "".join(segs[sid]["raw"] for sid in b.get("source_seg", []) if sid in segs)
        walk_num(b.get("data",{}), blob, f"{s['session_id']}/{b['block_id']}")

    # unclear_pool 只收低置信/残句
    for sid in s.get("unclear_pool_seg_ids", []):
        chk(sid in segs and segs[sid]["confidence"] < CONF_TH,
            f"[{s['session_id']}] unclear_pool 收了非低置信seg {sid}")

print("=" * 60)
if errors:
    print(f"校验未通过，共 {len(errors)} 项：")
    for e in errors:
        print("  ✗", e)
    sys.exit(1)
else:
    n_sess = len(data["sessions"])
    n_seg = sum(len(s["segments"]) for s in data["sessions"])
    n_blk = sum(len(s["blocks"]) for s in data["sessions"])
    print("四项硬指标全部通过 ✅")
    print(f"  会话数={n_sess}  seg数={n_seg}  block数={n_blk}")
    print("  ✓ 数字归一与原话对照")
    print("  ✓ 图元类型判定与仲裁优先级")
    print("  ✓ 术语零改写(protected_terms)")
    print("  ✓ 时间戳起止边界对齐")
    print("=" * 60)

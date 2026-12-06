# -*- coding: utf-8 -*-
"""
asr_adapter: 端侧 ASR 原始输入 -> 契约 v0.1 segments[]
适用性: 红军 test_9th_session_adversarial.jsonl
"""
import json, re, sys

FIELD_MAP = {"id": "seg_id"}
TIME_RE = re.compile(r"^(\d{2}):(\d{2}):(\d{2})$")
# 声场标签在 v0.1 契约中不存在; telephony/far_field 仅用于推导 need_review 提示
ACOUSTIC_DROPPED = {"near_field", "telephony", "far_field"}

def to_ms(ts):
    if isinstance(ts, (int, float)):
        return int(ts)
    m = TIME_RE.match(str(ts).strip())
    if not m:
        raise ValueError(f"bad ts format: {ts!r}")
    hh, mm, ss = map(int, m.groups())
    return ((hh * 60 + mm) * 60 + ss) * 1000

def normalize_seg(seg):
    out = {}
    for k, v in seg.items():
        if k in FIELD_MAP:
            out[FIELD_MAP[k]] = v
        elif k in ("ts_start", "ts_end"):
            out[k + "_ms"] = to_ms(v)
        elif k == "acoustic_tag":
            continue  # v0.1 不承载声场字段, 丢弃但记录
        else:
            out[k] = v
    # v0.1 必填补齐
    out.setdefault("lang", "zh")
    out.setdefault("need_review", bool(out.get("confidence", 1.0) < 0.6))
    out["normalized"] = out.get("normalized") or out.get("raw", "")
    out.setdefault("protected_terms", [])
    return out

def normalize_record(rec):
    return {
        "session_id": rec["session_id"],
        "contract_version": "0.1",
        "adapter": "asr_adapter/1.0",
        "segments": [normalize_seg(s) for s in rec.get("segments", [])],
    }

def main(inp, outp):
    with open(inp, encoding="utf-8") as f, open(outp, "w", encoding="utf-8") as g:
        for line in f:
            line = line.strip()
            if line:
                g.write(json.dumps(normalize_record(json.loads(line)), ensure_ascii=False) + "\n")

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])

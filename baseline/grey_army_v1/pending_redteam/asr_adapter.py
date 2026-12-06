import json
from typing import Dict, Any


def ts_str_to_ms(ts_str: str) -> int:
    """将 HH:MM:SS 或 HH:MM:SS.mmm 转换为整数毫秒"""
    parts = ts_str.strip().split(":")
    hours = int(parts[0])
    minutes = int(parts[1])
    sec_parts = parts[2].split(".")
    seconds = int(sec_parts[0])
    millis = int(sec_parts[1].ljust(3, "0")[:3]) if len(sec_parts) > 1 else 0
    return (hours * 3600 + minutes * 60 + seconds) * 1000 + millis


def normalize_session_to_v01(raw_session: Dict[str, Any]) -> Dict[str, Any]:
    """严格对齐契约 v0.1：映射主键与毫秒时间戳，剥离 v0.2 专属声场标签"""
    normalized_segs = []
    for seg in raw_session.get("segments", []):
        normalized_segs.append({
            "seg_id": seg.get("seg_id") or seg.get("id"),
            "speaker": seg["speaker"],
            "ts_start_ms": seg["ts_start_ms"] if "ts_start_ms" in seg else ts_str_to_ms(seg["ts_start"]),
            "ts_end_ms": seg["ts_end_ms"] if "ts_end_ms" in seg else ts_str_to_ms(seg["ts_end"]),
            "lang": seg["lang"],
            "raw": seg["raw"],
            "confidence": float(seg["confidence"])
            # 刻意剥离 acoustic_tag，确保 v0.1 契约纯净
        })
    return {
        "session_id": raw_session["session_id"],
        "schema_version": "0.1",
        "segments": normalized_segs
    }


if __name__ == "__main__":
    with open("test_9th_session_adversarial.jsonl", "r", encoding="utf-8") as fin, \
         open("test_9th_session_adversarial.normalized.jsonl", "w", encoding="utf-8") as fout:
        for line in fin:
            if not line.strip():
                continue
            raw_obj = json.loads(line)
            norm_obj = normalize_session_to_v01(raw_obj)
            fout.write(json.dumps(norm_obj, ensure_ascii=False) + "\n")
    print("[asr_adapter] v0.1 归一化完成 -> test_9th_session_adversarial.normalized.jsonl")

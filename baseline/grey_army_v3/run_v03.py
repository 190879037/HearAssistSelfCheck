#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
run_v03.py — 主角侧 v0.3 端到端适配器。

verify_v0.3.py 是红军无状态标尺，一个字节都不改，这里只做两件事：
  1. 把 build/v03_e2e/ 下四份场景 JSON 合并成一份"全场景输出"
  2. 交给 verify_v0.3.py 的 SUITE 跑，逐条报 PASS/FAIL

合并为什么是必要的：SUITE 是"一次全量断言"，对同一份输出同时查
point_uid / mixed / sub_items / privacy / seek / U1 / U2 / U3。
单场景文件各缺一半，合并后才齐。

用法: python run_v03.py [--selfcheck 也跑一遍蓝军自带坏桩]
"""
import json
import sys
import importlib.util
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = Path(r"P:/APP/HearAssistSelfCheck")
E2E_DIR = ROOT / "app/build/v03_e2e"
VERIFIER = HERE / "verify_v0.3.py"


def load_verifier():
    spec = importlib.util.spec_from_file_location("verify_v03", str(VERIFIER))
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


def merge_scenarios(paths):
    """把多份前端 JSON 合并成一份全场景输出。键冲突直接报错，不静默覆盖。"""
    merged = {
        "privacy_sanitized": True,
        "segments": {},
        "blocks": {},
        "pending": {"items": []},
        "facts": {"items": []},
        "decisions": {"items": []},
        "unclear_pool": [],
        "unclear_pool_seg_ids": [],
        "resolved_seg_ids": [],
        "pending_seg_ids": [],
    }

    def put(bucket, k, v, src):
        # 每个场景各自从 b_001 起编号，合并必然撞键。
        # 不静默覆盖：冲突的加场景前缀改名，**但 b_401 必须留原名**——
        # 校验器的 U1 是写死找 "b_401" 的，改名等于自废。
        if k in bucket:
            if k == "b_401":
                raise SystemExit(f"[合并冲突] b_401 在 {src} 与已有键重复，U1 无法判定")
            tag = Path(src).stem
            nk = f"{tag}_{k}"
            i = 1
            while nk in bucket:
                i += 1
                nk = f"{tag}_{k}_{i}"
            k = nk
        bucket[k] = v

    for p in paths:
        d = json.loads(p.read_text(encoding="utf-8"))
        for k, v in (d.get("segments") or {}).items():
            put(merged["segments"], k, v, p.name)
        for k, v in (d.get("blocks") or {}).items():
            put(merged["blocks"], k, v, p.name)
        # pending / facts 是列表，直接拼；但 pending_id 撞了就补前缀
        for it in (d.get("pending") or {}).get("items", []):
            pid = it.get("pending_id", "")
            if any(x.get("pending_id") == pid for x in merged["pending"]["items"]):
                it["pending_id"] = f"{p.stem}_{pid}"
            merged["pending"]["items"].append(it)
        merged["facts"]["items"] += (d.get("facts") or {}).get("items", [])
        merged["decisions"]["items"] += (d.get("decisions") or {}).get("items", [])
        merged["unclear_pool"] += d.get("unclear_pool") or []
        merged["unclear_pool_seg_ids"] += d.get("unclear_pool_seg_ids") or []
        merged["resolved_seg_ids"] += d.get("resolved_seg_ids") or []
        merged["pending_seg_ids"] += d.get("pending_seg_ids") or []

    for key in ("unclear_pool_seg_ids", "resolved_seg_ids", "pending_seg_ids"):
        merged[key] = sorted(set(merged[key]))
    # 音频时长取所有 seg 的最大终点。合并不带 audio 会让下游渲染器无从下手
    max_ms = max((v.get("ts_end_ms") or 0) for v in merged["segments"].values()) if merged["segments"] else 0
    merged["audio"] = {"duration_ms": max_ms}
    return merged


def main():
    if not E2E_DIR.exists() or not list(E2E_DIR.glob("*.json")):
        print(f"[缺件] {E2E_DIR} 没有场景 JSON，先跑 V03E2EExportTest")
        sys.exit(2)

    m = load_verifier()
    # merged.json 是本脚本自己的输出，不能当成输入再合一次（会与自己撞 b_401）
    paths = [p for p in sorted(E2E_DIR.glob("*.json")) if p.name != "merged.json"]
    if not paths:
        print("[缺件] 只有 merged.json，没有原始场景")
        sys.exit(2)
    out = merge_scenarios(paths)

    print(f"[输入] {len(paths)} 份场景 → " + ", ".join(p.name for p in paths))
    print(f"[规模] blocks={len(out['blocks'])} pending={len(out['pending']['items'])} "
          f"facts={len(out['facts']['items'])} segments={len(out['segments'])}")
    print()

    errs = m.run_one("v0.3_e2e", {"privacy_sanitized": True}, out)

    names = [n for n, _ in m.SUITE]
    hit = {n: [] for n in names}
    for e in errs:
        placed = False
        for n in names:
            if n.split("_")[0].lower() in e.lower() or n.lower() in e.lower():
                hit[n].append(e); placed = True; break
        if not placed:
            hit.setdefault("other", []).append(e)

    bad = 0
    for n in names:
        if hit.get(n):
            bad += 1
            print(f"[FAIL] {n}")
            for e in hit[n]:
                print(f"       {e}")
        else:
            print(f"[PASS] {n}")
    for e in hit.get("other", []):
        print(f"[FAIL] other: {e}")
        bad += 1

    print()
    print(f"=== v0.3 汇总 === 断言 {len(names)} 项 / FAIL {bad}")
    print("结论:", "PASS" if bad == 0 else "FAIL")

    if "--selfcheck" in sys.argv:
        print("\n--- 蓝军自带坏桩自检 ---")
        rc = m._selfcheck()
        print("selfcheck 退出码:", rc)

    sys.exit(0 if bad == 0 else 1)


if __name__ == "__main__":
    main()

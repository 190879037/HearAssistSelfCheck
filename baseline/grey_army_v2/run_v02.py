#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
run_v02.py — 主角侧跨语言适配器（v0.2.1 · 进程级真推理）。

verify_v0.2.1.py 的判死逻辑一个字不改，这里只做搬砖：
  1. engine_fn          → 读 Kotlin 导出的单轮结果 build/v02_out/{sid}.json
  2. engine_fn_10rounds → **每次现起一个 JVM**，把该用例的段写成 TSV 喂给
                          SemanticCli，现场跑一次 SemanticEngine.run()。
                          跑 10 轮就是 10 次独立进程推理，不存在"读一份 JSON 回放"。
                          （若 JVM 不可用，会明确回落到静态轮次并打 [STATIC-FALLBACK]，
                           不静默冒充。）

用法: python run_v02.py [--rounds 10] [--no-jvm]
"""
import json, os, sys, glob, subprocess, tempfile, importlib.util, argparse

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = r"P:/APP/HearAssistSelfCheck"
OUT_DIR = os.path.join(ROOT, "app/build/v02_out")
ROUND_DIR = os.path.join(ROOT, "app/build/v02_rounds")
CLASSES = os.path.join(ROOT, "app/build/tmp/kotlin-classes/debug")
MAIN_CLASS = "com.paoge.hearassist.selfcheck.semantic.SemanticCliKt"
JAVA = r"D:/jdk17/bin/java.exe"

_STDLIB = None
JVM_PIDS = set()
JVM_CALLS = []
JVM_STAMPS = []


def find_stdlib():
    global _STDLIB
    if _STDLIB:
        return _STDLIB
    pats = [
        os.path.expanduser("~/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/*/*/kotlin-stdlib-*.jar"),
        r"C:/Users/Administrator/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/*/*/kotlin-stdlib-*.jar",
    ]
    for p in pats:
        hits = [h for h in glob.glob(p) if "sources" not in h and "javadoc" not in h]
        if hits:
            _STDLIB = sorted(hits)[-1]
            return _STDLIB
    return None


def jvm_available():
    return os.path.exists(JAVA) and os.path.isdir(CLASSES) and find_stdlib() is not None


def run_engine_once(case):
    """现场起 JVM 跑一次引擎，返回 {"b_001":"fallback_card", ...} 或 None。"""
    segs = case.get("segments") or []
    if not segs:
        return {}
    lines = []
    for s in segs:
        sid = s.get("seg_id") or s.get("id") or ""
        raw = (s.get("raw") or "").replace("\t", " ")
        conf = s.get("confidence", s.get("conf", 0))
        ts0 = s.get("ts_start_ms", 0) or 0
        ts1 = s.get("ts_end_ms", 0) or 0
        lines.append(f"{sid}\t{raw}\t{conf}\t{ts0}\t{ts1}")

    fd, path = tempfile.mkstemp(suffix=".tsv")
    try:
        with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as f:
            f.write("\n".join(lines) + "\n")
        cp = CLASSES + os.pathsep + find_stdlib()
        p = subprocess.Popen(
            [JAVA, "-cp", cp, MAIN_CLASS, path],
            stdout=subprocess.PIPE, stderr=subprocess.PIPE,
            text=True, encoding="utf-8",
        )
        JVM_PIDS.add(p.pid)
        try:
            out, err = p.communicate(timeout=60)
        except subprocess.TimeoutExpired:
            p.kill()
            print(f"[JVM-TIMEOUT] {case.get('session_id')}")
            return None
        if p.returncode != 0:
            print(f"[JVM-ERR] {case.get('session_id')}: {(err or '').strip()[:200]}")
            return None
        blocks = {}
        for line in (out or "").splitlines():
            if line.startswith("blocks="):
                body = line[len("blocks="):].strip()
                if body:
                    for item in body.split(","):
                        k, _, v = item.partition(":")
                        blocks[k] = v
            elif line.startswith("start="):
                JVM_STAMPS.append(line[len("start="):].strip())
        JVM_CALLS.append(1)
        return blocks
    except Exception as e:
        print(f"[JVM-EXC] {case.get('session_id')}: {e}")
        return None
    finally:
        try:
            os.unlink(path)
        except OSError:
            pass


def load_verifier():
    path = os.path.join(HERE, "verify_v0.2.1.py")
    spec = importlib.util.spec_from_file_location("verify_v021", path)
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


def make_engine_fn(out_dir):
    cache = {}

    def engine_fn(case):
        sid = case.get("session_id")
        if sid in cache:
            return cache[sid]
        p = os.path.join(out_dir, str(sid) + ".json")
        if not os.path.exists(p):
            print(f"[MISS] 未导出 {sid}")
            cache[sid] = {}
            return cache[sid]
        with open(p, encoding="utf-8") as f:
            cache[sid] = json.load(f)
        return cache[sid]

    return engine_fn


def make_static_rounds_fn(round_dir):
    cache, cursor = {}, {}

    def fn(case):
        sid = case.get("session_id")
        if sid not in cache:
            p = os.path.join(round_dir, str(sid) + ".json")
            cache[sid] = json.load(open(p, encoding="utf-8")).get("rounds", []) if os.path.exists(p) else []
        rounds = cache[sid]
        if not rounds:
            return {}
        i = cursor.get(sid, 0)
        cursor[sid] = i + 1
        r = rounds[min(i, len(rounds) - 1)]
        return {"blocks": {k: {"primitive_type": v} for k, v in (r.get("blocks") or {}).items()}}

    return fn


def make_jvm_rounds_fn():
    """每次调用 = 一次独立 JVM 推理，绝不缓存结果。"""

    def fn(case):
        blocks = run_engine_once(case)
        if blocks is None:
            return {}
        return {"blocks": {k: {"primitive_type": v} for k, v in blocks.items()}}

    return fn


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--rounds", type=int, default=10)
    ap.add_argument("--no-jvm", action="store_true")
    args = ap.parse_args()

    use_jvm = (not args.no_jvm) and jvm_available()
    if use_jvm:
        print(f"[MODE] 进程级真推理（每次起 JVM）: {JAVA}")
        rounds_fn = make_jvm_rounds_fn()
    else:
        print("[MODE] 静态轮次回落 [STATIC-FALLBACK] —— 本模式一致性结果不计分")
        rounds_fn = make_static_rounds_fn(ROUND_DIR)

    m = load_verifier()
    rep = m.run_suite(
        make_engine_fn(OUT_DIR), HERE, args.rounds, engine_fn_10rounds=rounds_fn
    )

    for d in rep.details:
        st, case = d.get("status"), d.get("case")
        if st == "PASS":
            print(f"[PASS] {case}")
        elif st == "FAIL":
            print(f"[FAIL] {case}")
            for e in d.get("errors", []):
                print(f"       {e}")
        elif st == "WARN":
            print(f"[WARN] {d.get('msg')}")
        elif st == "UNVERIFIED":
            print(f"[UNVERIFIED] {case}")
        else:
            print(f"[{st}] {case}")

    unv = sum(1 for d in rep.details if d.get("status") == "UNVERIFIED")
    print()
    print("=== v0.2.1 汇总 ===")
    print(f"MODE={'JVM' if use_jvm else 'STATIC-FALLBACK'}")
    if use_jvm:
        n_call, n_pid, n_stamp = len(JVM_CALLS), len(JVM_PIDS), len(set(JVM_STAMPS))
        independent = (n_stamp == n_call and len(JVM_STAMPS) == n_call)
        print(f"JVM 调用={n_call} 次 / 不同 PID={n_pid} 个 / 不同启动时刻={n_stamp} 个"
              f" → {'真推理（每次独立进程）' if independent else '异常：存在复用'}")
        print("      注：PID 会被 Windows 回收复用，不能作为判据；启动时刻互不相同才算数")
    print(f"PASS={rep.passed} FAIL={rep.failed} WARN={rep.warns} UNVERIFIED={unv}")
    ok = rep.failed == 0 and unv == 0
    print("结论:", "PASS" if ok else "FAIL")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()

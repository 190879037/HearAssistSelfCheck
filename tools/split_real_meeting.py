# -*- coding: utf-8 -*-
"""
把《关于唐剑成长.docx》的实录切成 seg，喂给 SemanticEngine。

素材实况（2026-12-06 实测）：
  - 11989 字，353 个句末标点，无时间戳、无说话人标记
  - 典型的 1 对 1 工作谈话：口语流水、大量重复、ASR 错字（"岳飞/岳姐""清波/新波"等）

因为整份实录**没有任何时间锚点**，这里生成的 seg 一律 ts = -1。
-1 不是"0 秒"，FrontendPayload 会把它落成 null，前端显示"时间未知"，
不许伪装成 00:00 让用户点回开头——那正是 v0.3 第一棒抓到的真缺陷形态。
"""
import re
import sys
import unicodedata

import sys as _sys
SRC = _sys.argv[1] if len(_sys.argv) > 1 else r"P:\_zz_v03\tangjian_raw.txt"
OUT_TSV = _sys.argv[2] if len(_sys.argv) > 2 else r"P:\_zz_v03\real_meeting_segs.tsv"
OUT_STAT = _sys.argv[3] if len(_sys.argv) > 3 else r"P:\_zz_v03\real_meeting_split_stat.txt"

MIN_LEN = 8      # 比这短的碎片并到后一句
MAX_LEN = 90     # 比这长的句子在逗号处再切


def clean(s: str) -> str:
    s = s.replace("\u00a0", " ")
    s = re.sub(r"[ \t]+", " ", s)
    s = re.sub(r"\n+", " ", s)
    return s.strip()


def split_sentences(text: str):
    # 先按句末标点切，保留标点
    parts = re.split(r"(?<=[。？！?!])", text)
    raw = [p.strip() for p in parts if p and p.strip()]
    # 合并过短碎片
    merged = []
    buf = ""
    for p in raw:
        if len(buf) + len(p) <= MIN_LEN * 3 and len(p) < MIN_LEN:
            buf += p
            continue
        if buf:
            buf += p
            merged.append(buf)
            buf = ""
        else:
            merged.append(p)
    if buf:
        merged.append(buf)
    # 拆分超长句
    out = []
    for s in merged:
        if len(s) <= MAX_LEN:
            out.append(s)
            continue
        chunks = re.split(r"(?<=[，,；;])", s)
        cur = ""
        for c in chunks:
            if len(cur) + len(c) > MAX_LEN and cur:
                out.append(cur)
                cur = c
            else:
                cur += c
        if cur:
            out.append(cur)
    return [s for s in out if len(s) >= 3]


def main():
    text = open(SRC, encoding="utf-8").read()
    text = clean(text)
    total_chars = len(text)
    sents = split_sentences(text)

    rows = []
    for i, s in enumerate(sents, 1):
        sid = "s_%04d" % i
        s = s.replace("\t", " ")
        rows.append((sid, s, 0.88, -1, -1))

    with open(OUT_TSV, "w", encoding="utf-8", newline="\n") as f:
        for sid, s, c, a, b in rows:
            f.write("%s\t%s\t%.2f\t%d\t%d\n" % (sid, s, c, a, b))

    lens = [len(r[1]) for r in rows]
    stat = [
        "源文件字符合计: %d" % total_chars,
        "切出 seg 数: %d" % len(rows),
        "平均句长: %.1f 字" % (sum(lens) / len(lens)),
        "最长句: %d 字 / 最短句: %d 字" % (max(lens), min(lens)),
        "时间戳: 全部 -1（素材无时间锚点，前端将显示 null 而非 00:00）",
        "",
        "前 8 条样例（脱敏前，仅本机）:",
    ]
    for r in rows[:8]:
        stat.append("  %s [%2d字] %s" % (r[0], len(r[1]), r[1][:60]))
    open(OUT_STAT, "w", encoding="utf-8").write("\n".join(stat))
    print("\n".join(stat))


if __name__ == "__main__":
    main()

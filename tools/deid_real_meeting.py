# -*- coding: utf-8 -*-
"""
真实会议产出脱敏 + 多场体检统计。

铁律：原始录音与未脱敏转写仅限本机离线脚本处理，
只有经本地脱敏门控的占位符数据才可进入联调与报告。

用法：python deid_real_meeting.py  （自动遍历 build/real/*.json，跳过 *_deid）
"""
import json
import glob
import os
import re
import collections

REAL_DIR = r"P:\APP\HearAssistSelfCheck\app\build\real"

PERSON = {
    "唐剑": "[人员A]", "唐姐": "[人员A]",
    "岳飞": "[人员B]", "岳姐": "[人员B]",
    "燕军": "[人员C]", "叶军": "[人员C]", "冷艳军": "[人员C]",
    "小桃": "[人员D]", "桃姐": "[人员D]",
    "小曹": "[人员E]",
    "王杰": "[人员F]",
    "新波": "[人员G]", "清波": "[人员G]", "信波": "[人员G]", "秦波": "[人员G]", "新歌": "[人员G]",
    "小李": "[人员H]",
    "小燕": "[人员I]", "小烟": "[人员I]",
    "张斌": "[人员J]",
    "谢斌": "[人员K]",
    "方明慧": "[人员L]", "方明辉": "[人员L]", "方面会": "[人员L]",
    "胡俊杰": "[人员M]",
    "高琴": "[人员N]",
    "何伟": "[人员O]",
    "老胡": "[人员P]",
    "温瑶瑶": "[人员Q]",
    "雅倩": "[人员R]",
    "小华": "[人员S]",
    "老唐": "[人员T]",
    "彦俊": "[人员U]",
    "罗西": "[人员V]", "罗特": "[人员V]",
    "何泰": "[人员W]",
    "小猴": "[人员X]", "小陶": "[人员Y]", "小夏": "[人员Z]",
    "胡永丰": "[人员P]",
}
ORG = {
    "天海": "[客户1]", "巨星": "[客户2]", "力神": "[客户3]",
    "天鹏": "[客户4]", "欣旺达": "[客户5]", "迪奥": "[客户6]",
    "克拉顿": "[客户7]",
}

# 「X总」「X经理」这类称谓式指代，用正则兜住没进表的人
TITLE = re.compile(r"([\u4e00-\u9fa5]{1,2})(总|经理|主管)")


def deid(s: str) -> str:
    for k, v in PERSON.items():
        s = s.replace(k, v)
    for k, v in ORG.items():
        s = s.replace(k, v)
    s = TITLE.sub(r"[人员\2]", s)
    return s


def process(path: str):
    d = json.load(open(path, encoding="utf-8"))
    out = json.loads(json.dumps(d))
    for _, s in out["segments"].items():
        s["raw"] = deid(s["raw"])
    for _, b in out["blocks"].items():
        b["title"] = deid(b.get("title", ""))
        for _, p in b["points"].items():
            p["label"] = deid(p["label"])
    for it in out["pending"]["items"]:
        it["reason"] = deid(it["reason"])
        for sb in it["sub_items"]:
            sb["snippet"] = deid(sb["snippet"])
    for it in out["facts"]["items"] + out["decisions"]["items"]:
        it["name"] = deid(it["name"])
        it["term"] = deid(it["term"])
    for it in out["unclear_pool"]:
        it["raw"] = deid(it["raw"])

    base = os.path.splitext(os.path.basename(path))[0]
    dst = os.path.join(REAL_DIR, base + "_deid.json")
    json.dump(out, open(dst, "w", encoding="utf-8"), ensure_ascii=False, indent=1)

    blocks = out["blocks"]
    sizes = sorted(((len(b["points"]), bid) for bid, b in blocks.items()), reverse=True)
    values = [p["value"] for b in blocks.values() for p in b["points"].values()]
    units = collections.Counter(p["unit"] for b in blocks.values() for p in b["points"].values())
    nseg = len(out["segments"])
    return {
        # 校验器 V4-6 按 session_id 逐场遍历，缺了它就整条 FAIL。
        # "场次" 是 v0.3 报告脚本用的键，保留一版给旧渲染器，两把钥匙开同一扇门。
        "session_id": base,
        "场次": base,
        "切出句数": nseg,
        "聚合块数": len(blocks),
        "平均每块句数": round(nseg / max(1, len(blocks)), 1),
        "数据点数": len(values),
        "最大块点数": sizes[0][0] if sizes else 0,
        "值<10的点数": sum(1 for v in values if v < 10),
        # v0.4 双轨：待办走 action_items，问题走 issues，决议走 decision_items
        "待办数": len(out.get("action_items") or []),
        "具名待办数": len(out.get("actions") or []),
        "问题数": len(out.get("issues") or []),
        "已确认事实数": len(out["facts"]["items"]),
        "决策数": len(out.get("decision_items") or []) or len(out["decisions"]["items"]),
        "低置信池": len(out["unclear_pool"]),
        "空块数(0点)": sum(1 for b in blocks.values() if not b["points"]),
        "单位分布": dict(units),
        "时间轴": "全部 null（纯文字实录，无时间锚点）",
        "声场": "全部 null（单声道素材）",
    }


def main():
    files = sorted(f for f in glob.glob(os.path.join(REAL_DIR, "*.json"))
                   if not f.endswith("_deid.json") and not f.endswith("corpus_health.json"))
    health = [process(f) for f in files]
    json.dump(health, open(os.path.join(REAL_DIR, "corpus_health.json"), "w",
                           encoding="utf-8"), ensure_ascii=False, indent=1)
    for h in health:
        print(json.dumps(h, ensure_ascii=False))


if __name__ == "__main__":
    main()

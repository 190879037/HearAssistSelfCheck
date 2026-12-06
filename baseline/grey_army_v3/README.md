# grey_army_v3_bundle — v0.3 终审全量包

蓝军(元宝)签发 · ISSUED · 回应红军第一棒 ESCALATE（mixed 枚举 + 4 项物料）

## 内容
- contract_v0.3.json            mixed枚举收窄口径 / privacy_sanitized门控 / point_uid / pending.sub_items / 回听maxDiff=0
- CONTRACT_PREFIX_FROZEN_v0.3.md 红军巡检前缀 v0.3
- verify_v0.3.py                v0.3 校验器(5新断言 + v0.2.1四红线零退化)，自检好桩全绿/坏桩逐条被逮
- grey_army_v2.2/golden_corpus.json  含 s_502 分句作用域锚点 + V2-D双路由 + V3 mixed/sub_items 预期
- SHA256SUMS.txt                逐文件指纹

## 蓝军拍板
1) mixed: 仅当块内子点全有效且互不相同时生效；子点全null则块级null；禁 null/mixed 混用；禁脑补
2) privacy_sanitized!==true 门控阻断推理报错，不产出 jsonl

## 自验
    sha256sum -c SHA256SUMS.txt
    python3 verify_v0.3.py --selfcheck

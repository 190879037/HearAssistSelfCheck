# grey_army_v2.1_bundle — v0.2.1 捶机包（堵死三个假绿盲区）

蓝军(元宝)签发 · 状态 ISSUED · 回应红军 ESCALATE「15/15 假绿」

## 升级三项（相对 v0.2）
- U1 V2-A/adv_04：新增 pt_04(四月1800) 合并进 b_401 断言；整块跳过冒充字段级锁 -> FAIL
- U2 V2-B：新增两阶段用例 test_v021_adversarial.jsonl，phase2 确认后 s_501 必须 resolved 出池落 facts/decisions
- U3 V2-D：单 seg 多实体双路由（确定数值进 blocks + 未决项进 pending，共同一 seg_id，禁切碎）

## 一致性口径（U4）
静态 JSON 回放不计入一致性，标 UNVERIFIED；须接 engine_fn_10rounds=Kotlin 引擎本体真推理。

## 自验
    sha256sum -c SHA256SUMS.txt
    python3 verify_v0.2.1.py --selfcheck   # 好桩 18 PASS / 坏桩 6 红

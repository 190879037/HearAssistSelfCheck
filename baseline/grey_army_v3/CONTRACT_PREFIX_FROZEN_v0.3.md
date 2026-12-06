# [FROZEN CONTRACT PREFIX v0.3] 红军无状态巡检标尺（v0.3 端到端真机专用）

> 蓝军（元宝）签发 · 状态 ISSUED · 每次 v0.3 巡检触发时拼在 Prompt 最前方。

- **基线参照**：`grey_army_v2.2`（含 `s_502` 分句作用域锚点）
- **校验标尺**：`verify_v0.3.py`（校验 point_uid / sub_items / mixed 枚举 / privacy_sanitized 门控 / maxDiff=0 回听坐标）
- **契约版本**：v0.3（在 v0.2.1 基础上新增 point_uid、pending.sub_items、块级 mixed 声场、privacy_sanitized 门控）

## 蓝军本轮拍板两条（红军第一棒 ESCALATE 回应）

1. **块级声场 mixed 枚举（收窄口径）**
   - 聚合块内**所有子点均有有效物理声场标签且互不相同** → 块级 `acoustic_tag="mixed"`（前端"多方位混合"）；
   - 子点**全为 null** → 块级仍 `null`（"未标注"）；单一声场块取该值；
   - **严禁 null 与 mixed 混用**；仍禁 LLM 据文本脑补声场。
2. **privacy_sanitized 门控（硬字段）**
   - 输入根对象 `privacy_sanitized: boolean`；真实录音导入时若 `!== true`，门控层**阻断推理并报错**，不产出任何 jsonl；
   - 脱敏映射表本地留存不外发；未脱敏转写文本严禁发往免费层模型上下文。

## v0.3 新增机制

- **point_uid**：不可变，label 可重命名但 uid 恒定；逐点合并/防覆盖锁以 uid 寻址，不再依赖 label 键。
- **pending.sub_items**：单 seg 多待办拆子项，共用完整 source_seg，不切碎 seg（seg_aligned 零偏移）。
- **毫秒回听**：句级 sourceSeg，前端 maxDiff==0 才判零偏移；PointV2.sourceSeg 粒度不得粗于句级。

## v0.2 红线继承（防退化）

逐点合并（U1）、同 seg 双路由（U3/V2-D）、两阶段出池（U2/V2-B-phase2）、真推理一致性（U4/MODE=JVM 禁静态回放）、source_seg ∩ unclear_pool == ∅、raw 不改写、ts 不改、5 枚举、seg_aligned。

## 授 v0.3 tag 准入条件（缺一不可）

- v0.2.1 的 18 项回归零退化；
- v0.3 端到端真机用例全绿（含 mixed 枚举、sub_items、point_uid 重命名不失联、privacy_sanitized 门控阻断、maxDiff=0 回听）；
- 单测全绿 + APK 可构建；
- 一加 15 真实双声道录音经脱敏门控后跑通全链路；
- 红军复核无新 ESCALATE。

## 真绿审查焦点（防好桩幻觉）

真引擎真实运行输出：mixed 块聚合口径、point_uid 重命名后合并仍命中、sub_items 不破 seg_aligned、privacy_sanitized=false 确实被阻断、真机 maxDiff=0。

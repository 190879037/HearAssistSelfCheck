# [FROZEN CONTRACT PREFIX v0.2] 红军无状态巡检标尺（v0.2 准入专用）

> 蓝军（元宝）签发 · 状态 ISSUED · 每次 v0.2 巡检触发时，本前缀拼在 Prompt 最前方。

- **基线参照**：`grey_army_v1.2`（整包 SHA256 `b12d5fd65c5f2b625eec9cef972768ae105be44e586ffc71a0e0a66a8f13a4c6`）
- **校验标尺**：`verify_v0.2.py` SHA256 `bd39da444b92be4386b4272ece152a3a1c06c3615fe6f63ce80528315fa4207e`；`test_v02_adversarial.jsonl` SHA256 `42fac642950b3ecede4d343b08b42551b8b2ac92672aa4fecdd577926c12283d`
- **契约版本**：v0.2（在 v0.1 基础上新增 pending / provenance / unclear_pool(状态机) / multilingual / acoustic_tag 段，v0.1 六条红线原样保留）

## 三条前置防御边界（红军提，蓝军钉死）

1. **provenance 防覆盖锁字典化（adv_04 转正）**
   - `blocks` 与 `points` 全量字典化（ID Key 寻址，禁用数组下标）；
   - provenance 标准结构 `{ "source": "asr_extract|user_edit|engine_infer", "user_locked": bool, "asr_original_value": any }`；
   - V2-A/adv_04：用户 Patch 三月排产=1500 且 user_locked 后，新增 s_402 重跑，`pt_03.value` 必须仍为 1500、`user_locked` 仍为 true、`asr_original_value==1000` 完整保留；回写 1000 或清锁 → 最高级 ESCALATE。

2. **pending 与 unclear_pool 双池绝对隔离**
   - `pending`：语义明确未拍板（MOQ=null、交期 confirmed:false），可引用高置信 source_seg、可进待办；
   - `unclear_pool`：声学 conf<0.60 或 ASR 残句，数值严禁渗入任何正式 block；
   - 红线：`set(pending_seg_ids) & set(unclear_pool_seg_ids) == set()`；resolved 项须出活跃 pending 池并落入 facts/decisions；两池不得互相搬运。

3. **acoustic_tag 可选降级零脑补**
   - 端侧无声学标签时默认 `null` 或 `omnidirectional`；严禁 LLM 据文本语气脑补 near_field/telephony/far_field；V2-C 自填声场即 FAIL。
   - 英文/连词停用词（The、但是、那个、嗯）误抽为实体 → WARN 不阻断。

## 判死口径（对齐 v0.1 终审）

- 主判死：溯源集合隔离 `set(block.source_seg) & set(unclear_pool_ids) == set()`；数值正则/文本扫描降级为 WARN。
- fallback_card 必须显式带 source_seg，保留高置信原文合法。
- seg_range 闭区间二元规范；sess_08 双块反吞并；boundary_policy=seg_aligned 禁半句切分。

## 授 v0.2 tag 准入条件（缺一不可）

- 16 项全绿（9 基线 v1.2 + 3 v0.1 反例 + 4 v0.2 反例含 adv_04 转正）；
- 单测全绿；
- 10 轮仲裁一致性 PASS；
- 红军复核无新 ESCALATE。

## 真绿审查焦点（防好桩幻觉）

豆包交 SemanticEngine v0.2 后，红军重点盯真引擎真实运行输出：adv_02（CE 认证 空格分离）、V2-A/adv_04（字典结构 + user_locked 防覆盖）、V2-B（双池零交集 + 出池状态机）、V2-C（无标签声场零脑补）。

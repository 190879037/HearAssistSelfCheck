# [FROZEN CONTRACT PREFIX v0.1] 红军无状态巡检标尺
# 蓝军签字冻结 · 已吸收 4 处收紧条款 · 每次红军巡检拼在 Prompt 最前方

- **契约版本**: v0.1（严格屏蔽 v0.2 字段: acoustic_tag / user_locked / provenance）
- **输入映射**: 端侧原始输入必须先经 asr_adapter 归一化
  （id -> seg_id、ts_start/end -> ts_start_ms/end_ms 整数毫秒、剥离 acoustic_tag）后方可进入校验
- **图元优先级与枚举（严格 5 选 1）**: bar_chart > compare_table > ring_chart > score_matrix > fallback_card
- **硬熔断与隔离铁律**:
  1. confidence < 0.60 片段强制锁入 unclear_pool，其数值严禁以任何形态
     （含区间、括号备注、待确认列表）出现在任何 block（含 fallback_card.data）中；
  2. 剔除低置信点后，有效数据 < 2 组强制硬熔断降级为 fallback_card。
- **双锁分离（术语锁 vs 原文锁）**:
  1. raw 必须字符级 100% 保留原始 ASR 文本（含原生误识空格）；
  2. protected_terms 仅允许收录白名单精确词条
     ["OEM","ODM","BOM","MOQ","CE认证","BMS","力神","天鹏","欣旺达"]，
     严禁将带空格变体（如 "CE 认证"）混入 protected_terms。
- **反例调度口径**: 全量回归 11 项（8 场灰军基线 + 反例 1~3）；
  反例 4 标记 SKIP(v0.2-blocked)，不计入分母。
  同一语料连跑 10 轮，图元选择少数派出现 > 1 次即判 FAIL 并触发 ESCALATE。

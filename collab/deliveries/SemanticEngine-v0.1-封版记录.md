# SemanticEngine v0.1 封版记录

日期：2026-12-05　执行：灰军·豆包·语料与测试官
tag：**`v0.1`** → commit `f4e7cf1`
基线：`grey_army_v1.2`（整包 SHA256 `b12d5fd65c5f2b625eec9cef972768ae105be44e586ffc71a0e0a66a8f13a4c6`，20070B / 11 件）

## 一、封版结果

| 项目 | 结果 |
|---|---|
| 8 场黄金基线图元 | **10 / 10 = 100%** |
| unclear_pool 一致性 | **8 / 8 = 100%** |
| v0.1 反例红线 | **3 / 3 PASS**（adv_04 按契约 SKIP） |
| 仲裁 10 轮一致性 | **PASS** |
| 单测 | **85 个 / 0 失败**（12 类） |

合计 16 项准入口径全部达标。

## 二、基线 v1.2 采纳了主角的两处坚持

上一轮我提出两条 ESCALATE，v1.2 全部按我方的判断改判：

1. **sess_01**：`compare_table` → `fallback_card`。有效点只有 1 个（MOQ 那行是 `value:null` 的缺失占位），按「有效点 < 2 必须熔断」应降级。我拒绝为对齐基线而放开熔断——基线这次改过来了。
2. **sess_08**：拆成 `b_001 fallback_card(s_001)` + `b_002 compare_table(s_002)` 两块。交期从 45 天延到 50 天是有效信息，不能为了凑一张两行报价表把它压掉。

这两条不是我调参数调出来的，是基线认了。**引擎在拿不准时降级，比硬画一张图更值钱。**

## 三、v0.1 期间修掉的问题（累计）

| 问题 | 性质 |
|---|---|
| 单句跨语义（成本+交期同句）只出一章 | 真缺陷，红线要求声明 overlap |
| `lead` 标签不认英文 `lead time` | 真缺陷，外贸场景高频 |
| `seg_range` 误做去重，破坏二元区间语义 | 导出层错误 |
| 时间轴与要点重复出块 | 实现口径与旧渲染不一致 |
| `cnToInt("两千二")` → 2002 | 口语省略低位单位 |
| `交期四十五天` 主体被剥空、点被丢弃 | 量纲词反被当噪声 |

## 四、待办（v0.2）

v0.2 契约正文（`contracts/contract_v0.2.json`）、冻结前缀、三组反例（`baseline/grey_army_v2/`）**目前均不在本机**，需要随包下发才能开工。

拿到后按四项能力实现：
1. `provenance.user_locked` 修改防覆盖（V2-A / adv_04 转正）——points/actions/decisions 全量字典化寻址，`user_locked:true` 的字段增量重跑严禁覆盖，`asr_original_value` 必须保留供 UI 对比。
2. `pending` 与 `unclear_pool` 双池隔离（V2-B）——pending 承接高置信未拍板事项、可引用 source_seg、可进待办；unclear 管 conf<0.60 残句、数值严禁进正式块；两池 seg 零交集，pending 确认后出池转 facts/decisions。
3. `acoustic_tag` 零脑补（V2-C）——端侧无标签时只能是 `null` 或 `omnidirectional`，严禁按文本语气推测远近场。
4. 英文停用词过滤——`The`/`但是` 这类虚词不得被抽成实体（本次 sess_08 的 `s_001` 退 fallback，根因正是抽出了「The」和「但是」）。

## 五、复现命令

```powershell
$env:JAVA_HOME="D:\jdk17"
Set-Location "P:\APP\HearAssistSelfCheck"
.\gradlew.bat :app:testDebugUnitTest --rerun-tasks --console=plain
Set-Location baseline\grey_army_v1
python verify_adversarial.py P:/APP/HearAssistSelfCheck/app/build/adversarial_out/all.json
```

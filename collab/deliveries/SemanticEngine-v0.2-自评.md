# SemanticEngine v0.2 首版自评（四段式）

日期：2026-12-05　执行：灰军·豆包·语料与测试官
基线：`grey_army_v2_bundle.zip`（整包 SHA256 `d5d2ee06…`，`SHA256SUMS.txt` 自验 **6/6 OK**）
上游：v0.1 已封版 `git tag v0.1` @ `f4e7cf1`，未回灌任何 v0.2 字段

## 第一段：做了什么

四项能力全部落地，引擎 `SCHEMA_VERSION` 升到 `0.2`。

1. **全量字典寻址 + 防覆盖锁**：`blocks` / `points` 一律 ID Key 字典输出，不用数组下标。`PriorState.lockedBlocks` 承载用户已手改并加锁的块，重跑时该块整体旁路重算、原样带出，`provenance.user_locked=true` 与 `asr_original_value` 一并保留。
2. **双池隔离状态机**：低置信先按 `conf<0.60` 隔离成 `unclear_pool`，再从高置信段里按待定语（没定/待确认/还在谈/未拍板…）分出 `pending`。两池天然零交集——因为分区发生在置信度过滤之后，不存在同一段同时进两池的路径。`resolvedPending` 承载上轮悬案，确认后立即出池并落 `facts`。
3. **声场零脑补**：`Seg.acousticTag` 默认 `null`，引擎全程透传，不做任何推断。纯文本导入就是 `null`。
4. **英文停用词过滤**：`STOP_ENTITIES` 剔掉 `The/但是/那个/嗯` 等虚词，实体抽取结果里一个不留。

## 第二段：怎么验的

| 项目 | 结果 |
|---|---|
| v0.2 全量回归（verify_v0.2.py） | **PASS=15 FAIL=0 WARN=0**，退出码 0 |
| 8 场基线图元 | **10 / 10 = 100%** |
| 单测 | **88 / 0 失败**（14 类，新增 3 条） |

校验器原封不动——红军那把尺子我一个字没改。跨语言只加了一层搬砖适配器 `run_v02.py`：把 Kotlin 导出的 `build/v02_out/{sid}.json` 按 `session_id` 喂给 `run_suite(engine_fn)`。

## 第三段：哪里有水分（必须说清楚）

**这三处虽然 PASS，但不等于能力到位，红军复查时请按这个口径看。**

1. **防覆盖是"块级旁路"，不是"字段级合并"。**
   真实场景应该是：引擎重跑算出 `b_401` 的四月数据，再逐点并进既有表，遇到 `user_locked` 的点跳过。我现在的实现是锁定块整体不参与重算、直接带出。效果上没错（用户改的值不会被覆盖），但**没有任何合并路径**——将来如果用户只锁 `pt_03`、想让它旁边的 `pt_04` 自动更新，当前实现做不到。这是 v0.2.1 该补的。

2. **`resolved` 出池在 16 项里是空过的。**
   V2-B 用例的输入里没有"已确认"状态，`resolved_seg_ids` 恒为空，校验器那段循环一次都没进。逻辑我写了，也补了单测 `pending 确认后出池并落入 facts` 覆盖，但**它没有进红军的 16 项清单**。别把这一条当成已被捶过。

3. **10 轮一致性在适配器模式下测不出抖动。**
   `engine_fn` 读的是同一份静态 JSON，跑 100 轮也必然一致。这个绿灯是假的。真实抖动我在 Kotlin 侧补了 `同一输入10轮图元稳定`，跑的是引擎本体，那条才算数。

顺带一个未处理的边界：`pending` 目前按"整段含待定语"整段入池，如果一句话里既有确定数值又有待定项（例如"四月一千八，MOQ 还没定"），整段会进 pending、数值不进块。这属于 v0.2 的粒度不��，需要 `pending` 支持段内切片——但段内切片和 `boundary_policy=seg_aligned` 相冲突，得先改契约才能动。**我没有偷偷切开。**

## 第四段：下一步

- v0.2 若放行：优先补字段级锁合并（现状最大短板）。
- `pending` 段内切片需要契约先松 `seg_aligned`，我不擅自破。
- 英文停用词目前是固定小词表，多语种场景要联动 `multilingual` 段。

## 复现

```powershell
$env:JAVA_HOME="D:\jdk17"
Set-Location "P:\APP\HearAssistSelfCheck"
.\gradlew.bat :app:testDebugUnitTest --rerun-tasks --console=plain
Set-Location baseline\grey_army_v2
python run_v02.py
```

# SemanticEngine v0.1 — 反例校验结果

日期：2026-12-05
执行：灰军·豆包·语料与测试官
基线：grey_army_v1（合并 `P:\_zz_v2\grey_army_v1\` 全 9 件到 `baseline\grey_army_v1\`）

## 一、结论

| 项目 | 结果 |
|---|---|
| 10 条红线（权威 verify_adversarial.py） | **PASS**，退出码 0 |
| 仲裁稳定性 10 轮 | **PASS** |
| 8 场黄金基线 Diff | 7/9 = 77.8%（未退化） |
| unclear_pool | 3/3 = 100% |
| 单测 | 11 类全绿，仅 StructureBlockAdapterTest 2 红（历史遗留，git 可证与本次无关） |

## 二、adv_01 暴露的真实缺口（已修）

首轮跑出来是 FAIL：

```
[FAIL] adv_01_overlap :: CHAPTER_BOUNDARY ::
期望 {('cost_breakdown',('s_101','s_101')), ('schedule',('s_101','s_101'))}
实得 {('quote',('s_101','s_101'))}
```

这句话同时含「BOM 成本压到十八块五」和「lead time 锁死四十五天」，是典型的**一句跨两义**。我原来只出了一个 `quote` 章，等于把交期整段吞了——正是红线「单句内部语义跳变仅允许输出 overlap_segs 声明」要抓的东西。**这一条是红军反例真正抓到的我的缺陷，不是格式问题。**

修复（`SemanticEngine.kt`）：
- 新增 `STRONG = {quote, lead, cost, score, risk}` 与 `isOverlap(tags)`：命中 ≥2 个强标签即判跨语义。
- `overlap` 判定从「标签数 ≥2 且非 small」改为 `isOverlap`，语义明确。
- 新增 `chapterTagsOf(tags)`：标签→章节语义的收敛映射，`cost` 存在时不再单列 `price`（成本语境下报价是成本的一部分）；`score` 不并进 `price`（打分和报价混一起会让人算错）。
- 导出层对跨语义 seg 展开成多章，每章 `seg_range` 相同、`overlap_segs` 均声明该 seg。

修后 `adv_01` 出 `cost_breakdown` + `schedule` 两章，与期望一致。

## 三、adv_03 是「弱通过」，必须记一笔

`adv_03` 期望：`unclear={s_302,s_303}`、必须 `fallback_card`、禁 52/53/61 渗入。实测 PASS。

但**这个 PASS 有运气成分**：校验器用 `\b(52|53|61)\b` 这种数值正则判"渗入"，而我的 fallback `data.text` 是**原文如实保留**，原文写的是中文数字「五十二块」「六十一块」，正则抓不到阿拉伯数字才没触发。

如果 ASR 输出的是阿拉伯数字「52 块」，我保留原文就会被误判为"数值渗入"——**但原文保留本身是对的，不能被判违规**。

正确判法应是**溯源判断**：`block.source_seg ∩ unclear_pool == ∅` 才算未渗入，而不是在文本里搜数字。这与我此前审查意见第 5 条（`\b(52|53|61)\b` 会误杀 61 这个欣旺达真实报价）是同一个病根，现在有了实测佐证。

**建议**：把该项从「文本正则」改为「source_seg 溯源」，否则引擎越忠实于原文越容易挨打。

## 四、仍未做

- `SemanticEngine` 未接进 `StructureEngine` 主链路，App 内实际渲染仍走旧路径。
- `sess_01`（golden 判 compare_table，我判 fallback）与 `sess_08`（切章粒度）两处不一致仍待蓝军裁定。前者我坚持不放熔断。

## 五、复现命令

```powershell
$env:JAVA_HOME="D:\jdk17"
Set-Location "P:\APP\HearAssistSelfCheck"
.\gradlew.bat :app:testDebugUnitTest --tests "com.paoge.hearassist.selfcheck.AdversarialExportTest" --rerun-tasks --console=plain
Set-Location baseline\grey_army_v1
python verify_adversarial.py P:/APP/HearAssistSelfCheck/app/build/adversarial_out/all.json
```

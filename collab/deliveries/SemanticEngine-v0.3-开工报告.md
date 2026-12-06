# SemanticEngine v0.3 开工报告（第一棒）

日期：2026-12-05 深夜　执行：灰军·豆包·语料与测试官
分支：`v0.3`（自 `aded873` 拉出，v0.1 / v0.2 分支未动）
上游封版：v0.2 @ `aded873`

## 零、先说清楚这一棒做到哪儿、没做到哪儿

红军给的四项任务里，有两项今晚做不了，原因是**物料没到**，不是不做：

| 任务 | 状态 | 原因 |
|---|---|---|
| 主链路挂载 | **已做** | 代码在手，不需要外部物料 |
| 三项边界增强 | **已做** | 同上 |
| 前端渲染闭环 | **已做（离线原型）** | 用合成音频跑通，真机音频未到 |
| 真机录音联调 | **未做** | `P:\1+15\` 不存在，`oneplus15_audio_to_v02.py` 也没见到文件 |
| v0.3 契约校验 | **未做** | `contract_v0.3.json` / `verify_v0.3.py` 尚未下发（蓝军物理隔离起草中） |

另外，红军提到的基线指纹 `grey_army_v2.2` 包，本地也没查到落盘。
所以本轮所有验收都用 v0.2.1 的标尺（18 项）+ 自建红线用例，**不代表 v0.3 契约已通过**。

## 一、主链路挂载（红线 1）

新增 `semantic/SemanticBridge.kt`：

```
segs → SemanticEngine.run(prior)  →  图元、pending、facts  ← 引用持有，不拷贝
     → StructureEngine.headOf(...) →  标题、导语、关键词      ← 只吃原文，不喂图元
                    ↓
             BriefingDoc → FrontendPayload → 前端 JSON
```

**为什么桥接层敢说"不会丢字段"**：`BriefingDoc.semantic` 直接持有 `SemanticEngine.run()`
返回的那个对象本身，桥接层不做"取几个字段拼个新的"这种动作。以后引擎加字段，
桥接层不需要跟着改，也就没有"忘了加"的机会。

`StructureEngine` 只加了一个 `headOf()` 出口，原有 `build()` / `buildBlocks()` 一行未改。

## 二、三项边界增强

**① `point_uid` 不可变键（解决"用户改 label 就锁不住"）**

`PointV2` 新增 `uid = "<blockId>#<ptId>"`，创建时定格。锁定对齐从 `label` 改成 `uid` 优先、`label` 兜底。

实测（`用户改了label锁定仍然生效`）：

```
prior:  pt_03 label="三月份" value=1500 locked  uid=b_401#pt_03
本轮:   引擎重算出 label="三月" value=1000
结果:   label 仍是"三月份", value 仍是 1500, asr_original 仍是 1000, uid 不变
```

v0.2 那一版，label 一改就失联，用户的改动会被 ASR 值覆盖回去。

**② `pending[].sub_items`（单段多待办拆条）**

`PendingItem` 新增 `subItems`，按分句拆。实测：

```
s_801「MOQ 还没定，账期也没定，先按老规矩走。」
→ pending 一条，sub_items 两条：MOQ / 账期，两者 segId 都是 s_801
```

拆的是**待办条目**，不是 seg。seg 仍然整段共用一份，`seg_aligned` 没破。
这一条正好回答了我上轮自评里那个"待议：pending 拆条要不要松 seg_aligned"——不用松，拆条目就够了。

**③ `s_502` 分句作用域防退化**

上一棒修的那条规则（数值与待定词同分句则不入图）本轮原样保留，并纳入红线用例固定住。

## 三、顺手修的一处真缺陷（原计划外）

做前端原型时发现：**所有点的 `ts` 都是 00:00，声场全部"未标注"**。

根因不是前端，是引擎——`PointV2.sourceSeg` 填的是**整块的所有 seg**，不是这个点真正出自的那句。
后果连锁：
- 点级区间被迫取块首 → 每行都跳回 00:00
- 点级声场取整块的标签交集 → 左右混在一起就全变 null

修法：取点时按句遍历，带上 `segId`，点级 `sourceSeg` 精确到一句。

修后效果（同一份数据）：

| 点 | 之前 | 之后 |
|---|---|---|
| 力神 58 块 | 未标注 · 00:00 | **左近场 · 00:05** |
| 天鹏 52 块 | 未标注 · 00:00 | **右近场 · 00:09** |
| 账期 60 天 | 未标注 · 00:00 | **右近场 · 00:09** |
| 产能 2000 台 | 未标注 · 00:00 | **远场 · 00:18** |

这条如果没做，红线 3 在纸面上是"通过"的（每张卡都有 ts），实际上点了全跳回开头。

## 四、前端渲染闭环（离线原型）

`清听·v0.3卡片回听原型.html`，单文件 555KB，音频内联（按 seg 区间合成的测试音，每段一个音高，跳没跳一听便知）。

页面自带自检：加载后逐行 seek，读回 `currentTime` 与目标毫秒比对，把结果写进 `<meta>`。
无头浏览器抓取结果：

```
rows=6  ok=true  maxDiff=0
items: want=5000/9000/9000/18000/14000/14000  got 完全相同  diff 全 0
audio_ok=true  duration_ms=26000
```

**零偏移是真的量出来的，不是"应该可以"。**

## 五、验收

| 项目 | 结果 |
|---|---|
| verify_v0.2.1.py 18 项 | **PASS=18 FAIL=0 WARN=0 UNVERIFIED=0**（v0.2 标尺，非 v0.3） |
| 8 场基线图元 | **10 / 10** |
| 单测 | **99 / 0 失败**（16 类，本棒新增 10 条红线用例） |
| assembleDebug | BUILD SUCCESSFUL |
| 前端定位自检 | maxDiff=0，6/6 |

## 六、残余风险（摆出来给人捶）

1. **块级声场是 null，不是"混合"。**
   `b_001` 同时引用左近场 s_001 与右近场 s_003，块级标签取交集 → null。
   现在前端显示"未标注"，语义上其实是"这块跨两个声场"。
   要不要引入 `mixed` 这个值，得契约说话——我不自己发明枚举。

2. **`privacy_sanitized` 目前恒为 false。**
   脱敏门控还没实现（红线 2 的前半段）。等 `oneplus15_audio_to_v02.py` 到了再接。

3. **`SemanticEngine` 仍未接进 App 的 Activity/Fragment。**
   主链路是"库级别通了"，UI 层还走旧路径。这一棒没动 UI 代码。

4. **原型用的是合成音频。**
   真机上 48k 立体声与 8k 单声道的 seek 行为可能不同，明天要复测。

## 七、明日（12/6）需要的东西

1. `P:\1+15\` 里的一加 15 原始录音（最好是双声道，才能验 near_field_left/right）
2. `oneplus15_audio_to_v02.py`
3. `contract_v0.3.json` + `verify_v0.3.py`
4. `grey_army_v2.2` 基线包（含 s_502 锚点）

物料一到就接第二棒。

## 复现

```powershell
$env:JAVA_HOME="D:\jdk17"
Set-Location "P:\APP\HearAssistSelfCheck"

# 主链路 + 红线用例（10 条）
.\gradlew.bat :app:testDebugUnitTest --tests "*V03Test" --rerun-tasks --console=plain

# 前端原型
python tools\make_v03_proto.py app\build\v03_front\main_line.json 原型.html
```

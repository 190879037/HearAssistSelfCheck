# SemanticEngine v0.2.1 收口自评（含 U4 进程级改版）

日期：2026-12-05　执行：灰军·豆包·语料与测试官
基线包：`grey_army_v21_bundle.zip`（整包 SHA256 `1e0c8871…`，`SHA256SUMS.txt` 自验 **5/5 OK**）
上游：v0.1 封版 `tag v0.1` @ `f4e7cf1`，未回灌

> 本文档为 v0.2.1 的**第二版**。首版交付后我又自己捶了一轮，把当时承认的 U4 差距做掉了，
> 并顺手揪出两个校验器抓不到、但用户看得到的信息丢失缺陷。改动与证据见第四章。

## 一、四项补齐

**U1 字段级逐点合并（真做了，不是整块跳过）**

`Block` 现在自带 `points: Map<ID, PointV2>`，不再只有个数。合并规则：

- 同 `label` 的点，`user_locked=true` 一律不动，`asr_original_value` 原样保留；
- 没锁的用新算的覆盖；
- 新出现的点续编号并入，且带 `source_seg` 说明来源。

V2-A 实测落盘：

```
b_401 bar_chart
  pt_01 一月=1000台           asr=1000
  pt_02 二月=1200台           asr=1200
  pt_03 三月=1500台  locked   asr=1000   ← 用户手改值未被回写
  pt_04 4月=1800台  src=s_402            ← 新增数据真的并进来了
```

上一版"整块旁路"会让 `pt_04` 缺席，这一版不会。

**U2 两阶段出池**

不靠外部塞状态，靠语料本身：`定了 / 已定 / 确认了 / 拍板了` 判为确认，落 `facts` 出池；`没定 / 待确认 / 还在谈` 判为待定，进 `pending`。phase1 与 phase2 用同一套规则跑，天然闭环。

phase2 落盘：

```
resolved_seg_ids: [s_501]
pending         : [s_502/交期]        ← s_501 已出池
facts           : 已确认:MOQ=2000台 @ s_501
```

**U3 同 seg 双路由（V2-D）**

`s_701「四月我们按一千八百台备料，MOQ 还没定。」`

```
segments: s_701 完整未切
blocks:   b_001  4月=1800台  source_seg=[s_701]   ← 确定值进图元
pending:  MOQ              source_seg=[s_701]   ← 未决项进池
unclear:  空
```

段一根毫毛不动，`seg_aligned` 零偏移。

**U4 真推理 10 轮（本轮改为进程级）**

新增 JVM 入口 `SemanticCli`（`semantic/SemanticCli.kt`）。适配器的 `engine_fn_10rounds`
**每次调用现起一个 JVM**，把该用例的段写成 TSV 喂进去，现场跑一次 `SemanticEngine.run()`。
跑 10 轮就是 10 次独立进程推理，Python 侧不缓存、不复用。

自证口径：每次 JVM 输出自己的启动时刻，适配器收集后统计唯一值。

```
JVM 调用=80 次 / 不同 PID=77 个 / 不同启动时刻=80 个 → 真推理（每次独立进程）
```

> PID 数字不等于 80 是 Windows 回收复用了 PID，不能当判据；启动时刻 80 个互不相同、
> 且随调用推进单调递增，才是"真的跑了 80 次"的硬证据。

上一版那层"引擎真跑但两个进程靠文件交接"的差距，这一版关掉了。

## 二、验收结果

| 项目 | 结果 |
|---|---|
| verify_v0.2.1.py 18 项 | **PASS=18 FAIL=0 WARN=0 UNVERIFIED=0**，退出码 0 |
| 一致性 10 轮 | **MODE=JVM**，80 次调用 80 个不同启动时刻 |
| 8 场基线图元 | **10 / 10 = 100%** |
| v0.1 反例（旧校验器） | 3/3 PASS，10 轮稳定 |
| 单测 | **89 / 0 失败**（15 类） |
| `assembleDebug` | BUILD SUCCESSFUL（CLI 未破坏 APK） |

校验器一个字没改。跨语言只有 `run_v02.py` 一层搬砖。

## 三、我自己捶出来的两处缺陷（校验器不查，但信息真丢了）

**缺陷一：U2 出池只记名字，不记值。**

首版 `facts` 落的是 `已确认:MOQ`。用例原文是「MOQ 定了，两千起。」——
校验器只断言"s_501 落进 facts"，我这就 PASS 了，可用户拿到的是"已确认 MOQ"，
还得自己翻录音找两千。这就是我在 v0.2 自评里批评过的假绿，换了个位置重新长出来。

已修：确认段必须带值，`pointsOf` 抽不到时用裸数字兜底（`两千起` 这种无量词口语）。

```
修前: 已确认:MOQ
修后: 已确认:MOQ=2000台  @ s_501
```

**缺陷二：双路由规则套得太宽，把猜测画成了事实。**

首版规则是"含待定语 + 有数据点 → 双路由"。这条规则对 V2-D 成立，但套到
`s_502「交期可能延到五十天，待确认。」` 上就错了——`50` 被画进图元，
读起来像"交期 50 天"已经定了，实际上它是那个悬案本身。

两个句子长得像，处理必须相反：

| 句子 | 数值的身份 | 处理 |
|---|---|---|
| 四月我们按一千八百台备料，MOQ 还没定 | 1800 独立确定，MOQ 是另一件事 | 双路由 |
| 交期可能延到五十天，待确认 | 50 就是悬案的内容 | 只进 pending |

判据改成**分句作用域**：数据点所在分句同时含待定词与揣测词（可能/也许/大概/好像…），
该值就没有独立身份，不入图元。

已修：V2-B-phase1 的 blocks 从 1 块（含 50）变为 0 块，pending 仍保 `s_502/交期`；
V2-D 的 1800 照旧入图元。基线 `sess_07「认证费用大概三万块」` 无待定语，不触发此判定，10/10 未受影响。

## 四、还剩什么水分（继续交代）

1. **`pending` 双路由的粒度是"段"。**
   一句里若有多个待定项（"MOQ 没定，账期也没定"），会出**一个** pending 项、term 取先命中的那个，不拆条。拆条就得切分语义单元，仍与 `seg_aligned` 冲突，没动。

2. **锁定判定用 `label` 对齐，不是用位置。**
   `pt_03` 认定为"三月"这个 label。增删条目不会错位，但 user_edit 若把 label 也改了就对不上——目前假设用户只改值。

3. **JVM 入口依赖桌面 JDK17 与 Gradle 编译产物。**
   `SemanticCli` 跑在 `app/build/tmp/kotlin-classes/debug` + `kotlin-stdlib` 上，是验收通道，不进 APK 运行路径。真正上机要打成 jar 或接进 App 主链路，那是后面的事。

4. **`SemanticEngine` 仍未接进 `StructureEngine` 主链路。** App 内实际渲染走旧路径。

## 五、下一步

- 待议：`pending` 单段多项的拆条策略，需要契约先松 `seg_aligned`。
- 待议：`conflicts` 与 `provenance` 的字段归属边界。
- 待议：telephony/far_field 声学阈值上调 0.7，进 v0.2 还是 v0.2.1 校准。
- 明日真机：`P:\1+15\` 录音进来后，`v02_inputs.jsonl` 可直接喂本引擎跑端到端。

## 复现

```powershell
$env:JAVA_HOME="D:\jdk17"
Set-Location "P:\APP\HearAssistSelfCheck"

# 1) 导出（含 10 轮落盘）
.\gradlew.bat :app:testDebugUnitTest --rerun-tasks --console=plain

# 2) 18 项 + 进程级真推理一致性
Set-Location baseline\grey_army_v2
python run_v02.py            # 期望 MODE=JVM, PASS=18 FAIL=0 UNVERIFIED=0

# 3) 想证明不是缓存：连跑两次，启动时刻每次都是新的 80 个
python run_v02.py | Select-String "JVM 调用"
```

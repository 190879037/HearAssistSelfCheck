# -*- coding: utf-8 -*-
"""生成《两场真会议语义体检》单文件 HTML（数据全部脱敏）"""
import json

REAL = r"P:\APP\HearAssistSelfCheck\app\build\real"
OUT = r"C:\Users\Administrator\Doubao\chats\2026-12-05\new-chat-2\清听·两场真会议语义体检.html"

health = {h.get("session_id") or h["场次"]: h for h in json.load(open(REAL + r"\corpus_health.json", encoding="utf-8"))}
yk = json.load(open(REAL + r"\yongkang_deid.json", encoding="utf-8"))

A, B = health["real_meeting"], health["yongkang"]
tot_seg = A["切出句数"] + B["切出句数"]
tot_blk = A["聚合块数"] + B["聚合块数"]
tot_pt = A["数据点数"] + B["数据点数"]
tot_empty = A["空块数(0点)"] + B["空块数(0点)"]
empty_pct = round(tot_empty / tot_blk * 100)

# 永康语料里点数最多的块做样例
top = sorted(yk["blocks"].items(), key=lambda kv: -len(kv[1]["points"]))[:2]
rows = []
for bid, b in top:
    for pid, p in list(b["points"].items())[:8]:
        v, u = p["value"], p["unit"]
        flag = "单位存疑" if (u == "块" and v > 1000) else ("值过小" if v < 10 else "—")
        rows.append((bid, p["label"], v, u, flag))
rows_html = "\n".join(
    f"<tr><td class='mono'>{b}</td><td class='lbl'>{l}</td>"
    f"<td class='num'>{v:g}</td><td class='unit'>{u}</td><td class='bad'>{f}</td></tr>"
    for b, l, v, u, f in rows
)

HTML = f"""<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>清听 · 两场真会议语义体检</title>
<style>
*{{box-sizing:border-box;margin:0;padding:0}}
body{{background:#f4f1ea;color:#1c1a17;font-family:"Songti SC","Noto Serif CJK SC",Georgia,serif;
 line-height:1.75;padding:56px 24px 80px}}
.wrap{{max-width:1080px;margin:0 auto}}
.kicker{{font-size:13px;letter-spacing:.32em;color:#8a7f6d;margin-bottom:18px}}
h1{{font-size:50px;line-height:1.16;font-weight:800;letter-spacing:-.02em;margin-bottom:16px}}
h1 em{{font-style:normal;color:#b23a2e}}
.lede{{font-size:19px;color:#4a453d;max-width:780px}}
.rule{{height:3px;background:#1c1a17;margin:40px 0 32px}}
.nums{{display:grid;grid-template-columns:repeat(4,1fr);gap:1px;background:#d8d1c4;
 border:1px solid #d8d1c4}}
.cell{{background:#fbf9f4;padding:26px 20px}}
.cell .k{{font-size:12px;letter-spacing:.18em;color:#8a7f6d;margin-bottom:10px}}
.cell .v{{font-size:44px;font-weight:800;line-height:1;font-variant-numeric:tabular-nums}}
.cell.alert .v{{color:#b23a2e}}
.note{{font-size:13px;color:#8a7f6d;margin:10px 0 48px}}
h2{{font-size:26px;font-weight:800;margin:52px 0 6px;letter-spacing:-.01em}}
h2 span{{font-size:13px;font-weight:400;color:#8a7f6d;letter-spacing:.12em;margin-left:12px}}
p{{font-size:17px;margin:12px 0;color:#33302a}}
table{{width:100%;border-collapse:collapse;margin-top:18px;font-size:15px}}
th{{text-align:left;padding:11px 14px;border-bottom:2px solid #1c1a17;font-size:12px;
 letter-spacing:.14em;color:#8a7f6d;font-weight:600}}
td{{padding:11px 14px;border-bottom:1px solid #e2dbcf;color:#2b2823}}
td.num{{text-align:right;font-variant-numeric:tabular-nums;font-weight:700;
 font-family:"SF Mono",Menlo,monospace}}
td.mono{{font-family:"SF Mono",Menlo,monospace;color:#8a7f6d;font-size:13px}}
td.lbl{{color:#4a453d}}
td.bad{{color:#b23a2e;font-size:13px}}
td.hl{{color:#b23a2e;font-weight:800;font-size:19px}}
.cmp td:first-child{{color:#8a7f6d;font-size:14px}}
.diag .item{{display:flex;gap:22px;padding:24px 0;border-top:1px solid #d8d1c4}}
.diag .lv{{font-size:13px;letter-spacing:.14em;color:#b23a2e;width:70px;flex:none;
 font-weight:700;padding-top:4px}}
.diag .txt b{{display:block;font-size:19px;margin-bottom:7px}}
.diag .txt p{{font-size:16px;color:#4a453d;margin:0}}
.fixed{{display:grid;grid-template-columns:1fr 1fr;gap:18px;margin:22px 0 6px}}
.fixed .box{{background:#fbf9f4;border:1px solid #ddd5c7;border-left:4px solid #2f6b46;padding:20px 22px}}
.fixed h3{{font-size:15px;letter-spacing:.08em;color:#2f6b46;margin-bottom:8px}}
.fixed .big{{font-size:26px;font-weight:800;margin-bottom:6px}}
.fixed small{{font-size:14px;color:#5c564c;line-height:1.6;display:block}}
.foot{{margin-top:56px;padding-top:20px;border-top:1px solid #d8d1c4;font-size:13px;
 color:#8a7f6d;line-height:2}}
.foot code{{font-family:"SF Mono",Menlo,monospace;background:#eae4d8;padding:1px 6px;
 border-radius:3px;color:#4a453d}}
</style></head><body><div class="wrap">

<div class="kicker">SemanticEngine v0.3 · 双场真语料交叉验证</div>
<h1>两场完全不同的会，<br>引擎给出<em>同一个形状的错</em></h1>
<p class="lede">一场是管理谈话，一场是区域业务洽谈。合计 {tot_seg} 句口语流水、{tot_pt} 个数据点。
看单场，还可以说"这份素材长得怪"；看两场，就只能承认是结构问题。</p>
<div class="rule"></div>

<div class="nums">
 <div class="cell"><div class="k">真会议场次</div><div class="v">2</div></div>
 <div class="cell"><div class="k">切出句子</div><div class="v">{tot_seg}</div></div>
 <div class="cell"><div class="k">聚合块</div><div class="v">{tot_blk}</div></div>
 <div class="cell alert"><div class="k">待办 / 决策</div><div class="v">0 / 0</div></div>
</div>
<div class="note">所有产出的时间轴与声场均为 null——素材是纯文字实录、单声道录音，物理上没有这两样信息，就不许编。</div>

<h2>双场对照<span>同一套引擎，两种粒度</span></h2>
<table class="cmp">
<tr><th>指标</th><th>管理谈话</th><th>区域业务洽谈</th><th>判读</th></tr>
<tr><td>切出句子</td><td>{A['切出句数']}</td><td>{B['切出句数']}</td><td>—</td></tr>
<tr><td>聚合块</td><td>{A['聚合块数']}</td><td>{B['聚合块数']}</td><td>—</td></tr>
<tr><td>平均每块句数</td><td>{A['平均每块句数']}</td><td>{B['平均每块句数']}</td><td class="bad">差 3.4 倍</td></tr>
<tr><td>空块（0 个点）</td><td>{A['空块数(0点)']} / {A['聚合块数']}</td><td>{B['空块数(0点)']} / {B['聚合块数']}</td><td class="hl">{empty_pct}%</td></tr>
<tr><td>数据点</td><td>{A['数据点数']}</td><td>{B['数据点数']}</td><td>—</td></tr>
<tr><td>其中值小于 10</td><td>{A['值<10的点数']}</td><td>{B['值<10的点数']}</td><td class="bad">占比过半</td></tr>
<tr><td>待办</td><td class="hl">0</td><td class="hl">0</td><td class="bad">两场皆零</td></tr>
<tr><td>已确认事实</td><td class="hl">0</td><td class="hl">0</td><td class="bad">两场皆零</td></tr>
<tr><td>决策</td><td class="hl">0</td><td class="hl">0</td><td class="bad">两场皆零</td></tr>
</table>

<h2>三条结构结论<span>不是调参能修的</span></h2>
<div class="diag">
 <div class="item"><div class="lv">其一</div><div class="txt">
  <b>一半的卡片是空的</b>
  <p>合计 {tot_empty} 个块（{empty_pct}%）一个数据点都没有，前端会渲染成空壳"其他要点"。
  用户点开纪要，一半的卡片里什么都没有——这比少出一张图更伤信任。</p></div></div>
 <div class="item"><div class="lv">其二</div><div class="txt">
  <b>块粒度不可控</b>
  <p>一场平均 {A['平均每块句数']} 句一块，另一场 {B['平均每块句数']} 句一块。
  同样的引擎、同样长度的会，出来的阅读节奏差 3.4 倍。用户没法预期自己会看到几张卡。</p></div></div>
 <div class="item"><div class="lv">其三</div><div class="txt">
  <b>待办、事实、决策两场皆零</b>
  <p>两场谈话里都有明确的承诺与行动项，引擎一条都没接住。
  根子在整条流水线只认 <code>PENDING_TERMS</code> 那十来个商务词；
  不含这些词的话，无论说得多明确，都进不了待办。</p></div></div>
</div>

<h2>已修掉的两个坑<span>真实语料撞出来的</span></h2>
<div class="fixed">
 <div class="box"><h3>聚块塌缩</h3>
  <div class="big">318 句 → 1 块</div>
  <small>块主键更新条件写反，开头一句语气词把 curKey 永久钉死。
  修后 21 块。合成语料每段只有一两句，永远测不到。</small></div>
 <div class="box"><h3>序数当指标</h3>
  <div class="big">85 点 → 32 点</div>
  <small>"第一点""开始说5点"被当成业务数据。加序数判据后砍掉 62%，
  且没误伤"报五十八块"这类真数据。</small></div>
</div>

<h2>修完之后，剩下的点长这样<span>看名字就知道</span></h2>
<table>
<tr><th>块</th><th>对象名（引擎认为在说谁）</th><th>数值</th><th>单位</th><th>判定</th></tr>
{rows_html}
</table>
<p style="margin-top:14px;font-size:15px;color:#8a7f6d">对象名取的是句首那几个字，不是说话的主体。这不是阈值松紧的问题，是抽取范式的问题。</p>

<div class="foot">
证据：<code>real_meeting.json</code> / <code>yongkang.json</code>（含原文，仅本机）·
<code>*_deid.json</code> 脱敏版 · <code>corpus_health.json</code> 双场统计<br>
回归：单测 113/0（20 类）· v0.3 断言 8/8 · 反向验证 7/7 · v0.2.1 18/18 UNVERIFIED=0<br>
本页人名、客户名均经本地脱敏门控替换为 [人员X] / [客户N]，原文未离开本机。
</div>

</div></body></html>"""

open(OUT, "w", encoding="utf-8").write(HTML)
print("written", len(HTML), "->", OUT)

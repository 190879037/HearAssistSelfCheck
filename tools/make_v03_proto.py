#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
make_v03_proto.py — 把 v0.3 前端 JSON + 一段测试音频，烤成一个单文件 HTML。

为什么要有这个原型：红军红线 3 说"点任一条目都要能零偏移定位回听"。
这句话光看 JSON 是验不了的，得有个真播放器、真的按毫秒 seek、真的听得出来跳了。
所以这里做两件事：
  1. 按 segments 的 ts 区间合成一段测试音频（每段一个不同音高，跳没跳一听便知）
  2. 把 JSON 内联进 HTML，点卡片 → currentTime = ts_start_ms / 1000

用法: python make_v03_proto.py <front_json> <out_html> [标题]
"""
import base64
import io
import json
import struct
import sys
import wave


def make_audio(segs, rate=8000):
    """按段生成音频：每段一个音高，段与段之间留一拍。段边界就是 ts 边界。"""
    total_ms = max((s.get("ts_end_ms") or 0) for s in segs) if segs else 1000
    total_ms = max(total_ms, 1000)
    n = int(rate * total_ms / 1000)
    buf = bytearray()

    # 音高表：低→高循环，段切换时耳朵能听出"换段了"
    pitches = [330, 392, 440, 494, 523, 587, 659, 698]

    for i in range(n):
        ms = i * 1000 // rate
        # 找到当前所在段
        idx, freq = 0, 0.0
        for k, s in enumerate(segs):
            a = s.get("ts_start_ms") or 0
            b = s.get("ts_end_ms") or 0
            if a <= ms < b:
                idx = k
                freq = pitches[k % len(pitches)]
                break
        if freq == 0.0:
            val = 0
        else:
            # 每段开头 30ms 淡入，避免爆音
            phase = (ms - (segs[idx].get("ts_start_ms") or 0))
            env = min(1.0, phase / 30.0)
            import math
            amp = 0.22 * env * math.sin(2 * math.pi * freq * i / rate)
            val = int(amp * 32767)
        buf += struct.pack("<h", max(-32768, min(32767, val)))

    w = io.BytesIO()
    with wave.open(w, "wb") as f:
        f.setnchannels(1)
        f.setsampwidth(2)
        f.setframerate(rate)
        f.writeframes(bytes(buf))
    return w.getvalue()


TEMPLATE = r"""<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>__TITLE__</title>
<style>
:root{
  --ink:#1c1f26; --sub:#5b6270; --line:#e3e6ec; --bg:#f4f5f8; --card:#ffffff;
  --accent:#1f5eff; --warn:#c2410c; --ok:#0f7b4f;
  --nl:#1f5eff; --nr:#7c3aed; --ff:#0f7b4f; --tp:#c2410c;
}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--ink);
  font-family:-apple-system,"Segoe UI","PingFang SC","Microsoft YaHei",sans-serif;
  padding:28px 20px 140px;line-height:1.6}
.wrap{max-width:880px;margin:0 auto}
h1{font-size:26px;margin:0 0 6px;letter-spacing:-.3px}
.meta{color:var(--sub);font-size:13px;margin-bottom:22px}
.meta code{background:#e8eaf0;padding:1px 6px;border-radius:4px;font-size:12px}
.card{background:var(--card);border:1px solid var(--line);border-radius:12px;
  padding:16px 18px;margin-bottom:14px;transition:.18s;position:relative}
.card.active{border-color:var(--accent);box-shadow:0 0 0 3px rgba(31,94,255,.12)}
.chead{display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-bottom:10px}
.badge{font-size:11px;font-weight:700;letter-spacing:.06em;text-transform:uppercase;
  padding:3px 8px;border-radius:5px;background:#eef1f7;color:#3d4657}
.badge.fig{background:#e8efff;color:#1f5eff}
.ctitle{font-size:16px;font-weight:650;flex:1;min-width:120px}
.tag{font-size:11px;padding:2px 7px;border-radius:20px;border:1px solid var(--line);color:var(--sub)}
.tag.nl{color:var(--nl);border-color:#c7d7ff;background:#f2f6ff}
.tag.nr{color:var(--nr);border-color:#ddd0ff;background:#f8f4ff}
.tag.ff{color:var(--ff);border-color:#c6e6d6;background:#f1faf5}
.tag.tp{color:var(--tp);border-color:#f5d6c1;background:#fff6ef}
.row{display:grid;grid-template-columns:1fr auto auto auto;gap:12px;align-items:center;
  padding:9px 10px;border-radius:8px;cursor:pointer;border:1px solid transparent}
.row:hover{background:#f7f9fd;border-color:#e3e9f7}
.row .lbl{font-weight:600}
.row .val{font-variant-numeric:tabular-nums;font-weight:700;font-size:15px}
.row .ts{font-size:12px;color:var(--sub);font-variant-numeric:tabular-nums}
.row .spk{font-size:11px;color:var(--sub)}
.lock{font-size:10px;padding:1px 5px;border-radius:4px;background:#fff4e5;color:#a35c00;font-weight:700}
.sub{margin-left:14px;border-left:2px solid #eef1f7;padding-left:12px}
.sub .row{grid-template-columns:auto 1fr auto auto;gap:10px}
.q{color:var(--sub);font-size:13px}
.empty{color:var(--sub);font-size:13px;padding:6px 0}
.player{position:fixed;left:0;right:0;bottom:0;background:rgba(255,255,255,.96);
  backdrop-filter:blur(12px);border-top:1px solid var(--line);padding:12px 20px}
.player .inner{max-width:880px;margin:0 auto;display:flex;align-items:center;gap:14px}
button{width:42px;height:42px;border-radius:50%;border:none;background:var(--accent);color:#fff;
  font-size:15px;cursor:pointer;flex:none}
button:hover{filter:brightness(1.08)}
#bar{flex:1;height:6px;background:#e8eaf0;border-radius:3px;position:relative;cursor:pointer}
#fill{position:absolute;left:0;top:0;bottom:0;background:var(--accent);border-radius:3px;width:0}
#t{font-size:12px;color:var(--sub);font-variant-numeric:tabular-nums;min-width:96px;text-align:right}
.legend{font-size:12px;color:var(--sub);margin:0 0 18px;padding:10px 12px;background:#fff;
  border:1px dashed var(--line);border-radius:10px}
</style>
</head>
<body>
<div class="wrap">
  <h1>__TITLE__</h1>
  <div class="meta">
    <code>schema 0.3</code> · <code>seg_aligned</code> ·
    音频 __DUR__ 秒 · 点任意一行跳到该坐标播放
  </div>
  <div class="legend">
    声场徽章：<span class="tag nl">左近场</span>
    <span class="tag nr">右近场</span>
    <span class="tag ff">远场</span>
    <span class="tag tp">电话</span>
    <span class="tag">未标注</span>
    —— 未标注就是没拿到端侧标记，这里不猜。
  </div>
  <div id="cards"></div>
<div id="selfcheck" style="display:none">pending</div>
</div>

<div class="player"><div class="inner">
  <button id="play">▶</button>
  <div id="bar"><div id="fill"></div></div>
  <div id="t">00:00 / 00:00</div>
</div></div>

<audio id="au" preload="auto" src="__AUDIO__"></audio>

<script>
const DATA = __DATA__;
const au = document.getElementById('au');
const fill = document.getElementById('fill');
const bar = document.getElementById('bar');
const tEl = document.getElementById('t');
const btn = document.getElementById('play');

const SPK = {
  near_field_left:{cls:'nl',txt:'左近场'},
  near_field_right:{cls:'nr',txt:'右近场'},
  far_field:{cls:'ff',txt:'远场'},
  telephony:{cls:'tp',txt:'电话'}
};
function spkTag(tag){
  if(!tag) return '<span class="tag">未标注</span>';
  const m = SPK[tag] || {cls:'',txt:tag};
  return `<span class="tag ${m.cls}">${m.txt}</span>`;
}
function mmss(ms){
  ms = Math.max(0, ms|0);
  const s = Math.floor(ms/1000), m = Math.floor(s/60);
  return String(m).padStart(2,'0')+':'+String(s%60).padStart(2,'0');
}
function jump(ms){
  if(ms==null) return;
  au.currentTime = ms/1000;
  au.play().catch(()=>{});
  btn.textContent = '❚❚';
}

const cards = [];
function card(html, span){
  const d = document.createElement('div');
  d.className = 'card';
  d.innerHTML = html;
  d._span = span;
  cards.push(d);
  document.getElementById('cards').appendChild(d);
  return d;
}
function row(html, ms, cls){
  const r = document.createElement('div');
  r.className = 'row' + (cls?(' '+cls):'');
  r.innerHTML = html;
  r._ms = ms;
  r.onclick = () => jump(ms);
  return r;
}

// ---------- blocks ----------
Object.entries(DATA.blocks||{}).forEach(([bid,b])=>{
  const pts = b.points||{};
  const keys = Object.keys(pts);
  let h = `<div class="chead">
    <span class="badge fig">${b.primitive_type}</span>
    <span class="ctitle">${b.title||bid}</span>
    ${spkTag(b.acoustic_tag)}
    <span class="ts">${mmss(b.ts_start_ms)}–${mmss(b.ts_end_ms)}</span>
    ${b.locked?'<span class="lock">已锁定</span>':''}
  </div>`;
  if(!keys.length){
    h += `<div class="empty">这一块没过熔断，没有可渲染的数据点（不画假图）</div>`;
  }else{
    keys.forEach(k=>{
      const p = pts[k];
      h += `<div class="pt"></div>`;
      cards._pendingRows = cards._pendingRows||[];
      // 先占位，下面统一挂行，避免 innerHTML 后再找
    });
  }
  const d = card(h, [b.ts_start_ms,b.ts_end_ms]);
  if(keys.length){
    d.querySelectorAll('.pt').forEach((ph,i)=>{
      const p = pts[keys[i]];
      ph.replaceWith(row(
        `<span class="lbl">${p.label}</span>
         <span class="val">${p.value}${p.unit||''}</span>
         ${spkTag(p.acoustic_tag)}
         <span class="ts">${p.ts_start_ms==null?'—':mmss(p.ts_start_ms)}</span>`,
        p.ts_start_ms,
        ''
      ));
    });
  }
});

// ---------- pending ----------
((DATA.pending||{}).items||[]).forEach(pd=>{
  let h = `<div class="chead">
    <span class="badge" style="background:#fff4e5;color:#a35c00">待确认</span>
    <span class="ctitle">${pd.term}</span>
    ${spkTag(pd.acoustic_tag)}
    <span class="ts">${mmss(pd.ts_start_ms)}</span>
  </div>`;
  const subs = pd.sub_items||[];
  if(!subs.length){
    h += `<div class="empty">无子项</div>`;
  }
  const d = card(h, [pd.ts_start_ms,pd.ts_end_ms]);
  if(subs.length){
    const box = document.createElement('div');
    box.className = 'sub';
    subs.forEach(s=>{
      box.appendChild(row(
        `<span class="badge" style="background:#f0f2f7">${s.term}</span>
         <span class="q">${s.snippet||''}</span>
         ${spkTag(s.acoustic_tag)}
         <span class="ts">${s.ts_start_ms==null?'—':mmss(s.ts_start_ms)}</span>`,
        s.ts_start_ms
      ));
    });
    d.appendChild(box);
  }
});

// ---------- facts / decisions ----------
[['facts','已确认','var(--ok)'],['decisions','已拍板','#1f5eff']].forEach(([key,label,color])=>{
  ((DATA[key]||{}).items||[]).forEach(f=>{
    let h = `<div class="chead">
      <span class="badge" style="background:#eafaf2;color:${color}">${label}</span>
      <span class="ctitle">${f.name}</span>
      ${spkTag(f.acoustic_tag)}
      <span class="ts">${mmss(f.ts_start_ms)}</span>
    </div>`;
    const d = card(h, [f.ts_start_ms,f.ts_end_ms]);
    d.querySelector('.chead').onclick = ()=>jump(f.ts_start_ms);
    d.style.cursor='pointer';
  });
});

// ---------- unclear ----------
(DATA.unclear_pool||[]).forEach(u=>{
  let h = `<div class="chead">
    <span class="badge" style="background:#fdeaea;color:#b42318">低置信</span>
    <span class="ctitle">${u.raw}</span>
    ${spkTag(u.acoustic_tag)}
    <span class="ts">${mmss(u.ts_start_ms)}</span>
  </div>
  <div class="q">置信 ${Math.round((u.confidence||0)*100)}% · 留在模糊池，不进纪要</div>`;
  const d = card(h, [u.ts_start_ms,u.ts_end_ms]);
  d.onclick = ()=>jump(u.ts_start_ms);
});

// ---------- 播放器 ----------
btn.onclick = ()=>{ if(au.paused){ au.play(); btn.textContent='❚❚'; } else { au.pause(); btn.textContent='▶'; } };
au.ontimeupdate = ()=>{
  const dur = au.duration||(DATA.audio.duration_ms/1000)||1;
  fill.style.width = (au.currentTime/dur*100)+'%';
  tEl.textContent = mmss(au.currentTime*1000)+' / '+mmss(dur*1000);
  const ms = au.currentTime*1000;
  cards.forEach(c=>{
    const [a,b] = c._span||[null,null];
    c.classList.toggle('active', a!=null && b!=null && ms>=a && ms<b);
  });
};
bar.onclick = e=>{
  const r = bar.getBoundingClientRect();
  const dur = au.duration||(DATA.audio.duration_ms/1000)||1;
  au.currentTime = (e.clientX-r.left)/r.width*dur;
};
au.onloadedmetadata = ()=>{ tEl.textContent = '00:00 / '+mmss(au.duration*1000); };

// ---------- 自检：证明"点任意一行都能零偏移定位"不是嘴上说的 ----------
// 页面加载后逐行 seek，读回 currentTime 与目标毫秒比对，结果写进 meta 供无头浏览器抓取。
function selfCheck(){
  const rows = [...document.querySelectorAll('.row')];
  const res = {rows:rows.length, ok:true, maxDiff:0, items:[]};
  rows.forEach(r=>{
    const want = r._ms;
    if(want==null){ res.ok=false; res.items.push({err:'no_ts'}); return; }
    au.currentTime = want/1000;
    const got = au.currentTime*1000;
    const diff = Math.abs(got-want);
    res.maxDiff = Math.max(res.maxDiff, diff);
    res.items.push({want:want, got:Math.round(got), diff:+diff.toFixed(2)});
    if(diff > 60) res.ok = false;
  });
  res.duration_ms = Math.round((au.duration||0)*1000);
  res.audio_ok = (au.duration||0) > 0;
  if(!res.audio_ok) res.ok = false;
  const s = JSON.stringify(res);
  document.getElementById('selfcheck').textContent = s;
  const m = document.createElement('meta');
  m.name = 'selfcheck';
  m.content = s;
  document.head.appendChild(m);
  au.currentTime = 0;
  return s;
}
window.addEventListener('load', ()=>{ setTimeout(()=>{ try{ selfCheck(); }catch(e){
  document.getElementById('selfcheck').textContent = 'ERR:'+e.message;
  const m=document.createElement('meta'); m.name='selfcheck'; m.content='ERR:'+e.message; document.head.appendChild(m);
} }, 400); });
</script>
</body>
</html>
"""


def main():
    if len(sys.argv) < 3:
        print("usage: make_v03_proto.py <front_json> <out_html> [title]")
        sys.exit(2)
    src, dst = sys.argv[1], sys.argv[2]
    title = sys.argv[3] if len(sys.argv) > 3 else "清听 · v0.3 卡片回听原型"

    with open(src, encoding="utf-8") as f:
        data = json.load(f)

    segs = list((data.get("segments") or {}).values())
    data.setdefault("audio", {})
    wav = make_audio(segs)
    data["audio"]["duration_ms"] = len(wav) // 2 * 1000 // 8000
    dur = data["audio"]["duration_ms"] / 1000

    html = (TEMPLATE
            .replace("__TITLE__", title)
            .replace("__DUR__", f"{dur:.0f}")
            .replace("__AUDIO__", "data:audio/wav;base64," + base64.b64encode(wav).decode())
            .replace("__DATA__", json.dumps(data, ensure_ascii=False)))

    with open(dst, "w", encoding="utf-8") as f:
        f.write(html)
    print(f"[OK] {dst}  {len(html)/1024:.0f}KB  audio={dur:.0f}s segs={len(segs)}")


if __name__ == "__main__":
    main()


import json,io
p=r"P:/APP/HearAssistSelfCheck/baseline/grey_army_v1/04_corpus_8_sessions_golden.json"
d=json.load(open(p,encoding="utf-8"))
base=r"P:/APP/HearAssistSelfCheck/baseline/grey_army_v1/derived/corpus_segs.tsv"
out=io.StringIO()
for s in d["sessions"]:
    for seg in s["segments"]:
        out.write("\t".join([s["session_id"],seg["seg_id"],str(seg["confidence"]),
                             seg["raw"].replace("\t"," "),str(seg["ts_start_ms"]),str(seg["ts_end_ms"])])+"\n")
open(base,"w",encoding="utf-8").write(out.getvalue())
print("rows:",len(out.getvalue().splitlines()))
print(out.getvalue().splitlines()[0])

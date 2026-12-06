import json, sys
from pathlib import Path
sys.path.insert(0, ".")
import run_v03
paths = [p for p in sorted(run_v03.E2E_DIR.glob("*.json")) if p.name != "merged.json"]
merged = run_v03.merge_scenarios(paths)
out = run_v03.E2E_DIR / "merged.json"
out.write_text(json.dumps(merged, ensure_ascii=False, indent=1), encoding="utf-8")
print("merged ->", out, len(merged["blocks"]), "blocks", len(merged["segments"]), "segs")

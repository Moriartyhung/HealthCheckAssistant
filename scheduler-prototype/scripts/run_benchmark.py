"""求解 5／20／50 人情境並輸出運算時間摘要到 out/benchmark.json（out/ 不進 Git）。"""
import json
import platform
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "src"))

from hc_sched.solve import solve  # noqa: E402
from hc_sched.synthetic import DEFAULT_SEED  # noqa: E402

rows = []
for n in (5, 20, 50):
    name = f"synthetic_p{n:03d}_seed{DEFAULT_SEED}.json"
    d = json.loads((ROOT / "data" / "synthetic" / name).read_text(encoding="utf-8"))
    res = solve(d)
    out = ROOT / "out" / name.replace(".json", ".result.json")
    out.parent.mkdir(exist_ok=True)
    out.write_text(json.dumps(res, ensure_ascii=False, indent=2), encoding="utf-8")
    row = {
        "patients": n,
        "tasks": res["metrics"]["tasks"] if res["metrics"] else None,
        "status": res["status"],
        "checkerOk": (res["checker"] or {}).get("ok"),
        "maxTimeSec": d["solver"]["maxTimeSec"],
        "numWorkers": d["solver"]["numWorkers"],
        "buildSec": res["timing"].get("buildSec"),
        "solveSec": res["timing"].get("solveSec"),
        "objective": (res["solver"] or {}).get("objectiveValue"),
        "bestBound": (res["solver"] or {}).get("bestObjectiveBound"),
        "makespanLocal": (res["metrics"] or {}).get("makespanLocal"),
        "totalWaitMin": (res["metrics"] or {}).get("totalWaitMin"),
    }
    rows.append(row)
    print(row)
summary = {"python": sys.version, "platform": platform.platform(),
           "ortools": (res["solver"] or {}).get("ortoolsVersion"), "runs": rows}
(ROOT / "out" / "benchmark.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
print("wrote out/benchmark.json")

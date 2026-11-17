"""v0.2 CP-SAT 合成 benchmark（SYNTHETIC；真正 OR-Tools 求解，不重播任何手工結果）。

每種規模（預設 5／20／50 人）× 每個情境 seed（預設 1／2／3）執行：
  gcd   無損 GCD 縮放（正式預設）
  gcd#2 同一輸入、同一參數重跑一次，檢查可重現性（objective 與 assignments 雜湊）
  none  原始秒級建模，與 gcd 比較
可重現設定：numWorkers=1、randomSeed 固定、以 maxDeterministicTime 為停止條件（wallTimeSec 只是安全上限）。
因限制而停止的結果是 FEASIBLE（terminationReason=UNSPECIFIED），**不會**被稱為 OPTIMAL。

每筆結果另以獨立 checker（hc_sched.v02.checker.check_result）重驗。

用法（Windows，在 scheduler-prototype 目錄）：
  .\\.venv\\Scripts\\python.exe scripts\\v02_benchmark.py --out out\\v02_benchmark
  可選：--sizes 5 20 --seeds 1 2 3 --modes gcd gcd none --det 5=5 20=20 50=40 --wall 5=30 20=120 50=300
        --workers 1
輸出：<out>.json（完整紀錄）、<out>.md（摘要表）。stdout 只印進度。
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import platform
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
for p in (ROOT / "src", ROOT / "tests", ROOT / "tests" / "v02"):
    sys.path.insert(0, str(p))

import synth_v02 as S  # noqa: E402
from builders import to_bytes  # noqa: E402
from hc_sched.v02.checker import check_result  # noqa: E402
from hc_sched.v02.model import ModelOptions, build_model, choose_scale, load_cp_model  # noqa: E402
from hc_sched.v02.objective import build_objective  # noqa: E402
from hc_sched.v02.solve import run_cp_sat, solve_bytes  # noqa: E402
from hc_sched.v02.validate import validate_json  # noqa: E402


def _kv(items: list[str]) -> dict[int, str]:
    return {int(k): v for k, v in (x.split("=", 1) for x in items)}


def _asg_hash(r: dict) -> str | None:
    if not r["assignments"]:
        return None
    rows = [(a["taskId"], a["candidateId"], a["startSec"], a["endSec"], a["orderNo"]) for a in r["assignments"]]
    return hashlib.sha256(json.dumps(sorted(rows)).encode()).hexdigest()[:16]


VARIANTS = {
    "base": ModelOptions.baseline(),                  # v0.2 初版模型（ff80c63）；與既有紀錄比較用
    "prune": ModelOptions(prune_route_arcs=True, route_lower_bound=False),
    "lb": ModelOptions(prune_route_arcs=False, route_lower_bound=True),
    "full": ModelOptions.strengthened(),              # 實驗：兩項強化
    "dp": ModelOptions.dp_bound(),                    # 目前 solve.py 預設：初版＋路徑 DP 下界
}


def _token(tok: str) -> tuple[str, str]:
    """'gcd' → ('gcd', 'base')；'gcd/full' → ('gcd', 'full')。"""
    mode, _, variant = tok.partition("/")
    variant = variant or "base"
    if mode not in ("gcd", "none") or variant not in VARIANTS:
        raise SystemExit(f"unknown run token {tok!r}")
    return mode, variant


def _model_size(cp, data: bytes, mode: str, variant: str = "base") -> dict:
    env = validate_json(data).envelope
    t = time.perf_counter()
    bm = build_model(env, cp, choose_scale(env, mode), VARIANTS[variant])
    build_objective(bm)
    build_sec = time.perf_counter() - t
    proto = bm.model.proto if hasattr(bm.model, "proto") else bm.model.Proto()
    return {**bm.stats, "buildSec": round(build_sec, 4), "protoVariables": len(proto.variables),
            "protoConstraints": len(proto.constraints)}


def run_one(data: bytes, mode: str, cp, variant: str = "base") -> dict:
    timing = {}

    def timed(cpm, bm):
        t = time.perf_counter()
        out = run_cp_sat(cpm, bm)
        timing["solveCallSec"] = time.perf_counter() - t
        return out

    t0 = time.perf_counter()
    rep = validate_json(data)
    validate_sec = time.perf_counter() - t0
    t1 = time.perf_counter()
    o = solve_bytes(data, scale_mode=mode, runner=timed, model_options=VARIANTS[variant])
    total = time.perf_counter() - t1
    r = o.result
    sv = r["solver"]
    indep = check_result(rep.envelope, r) if r["assignments"] else None
    return {
        "scaleMode": mode, "variant": variant,
        "resultStatus": r["resultStatus"], "solveStatus": sv["solveStatus"],
        "terminationReason": sv["terminationReason"],
        "objective": sv["objectiveValue"], "bestBound": sv["bestBound"], "relativeGap": sv["relativeGap"],
        "components": {c["componentId"]: c["value"] for c in sv.get("components") or []
                       if c["componentId"] == "MAKESPAN"},
        "endBySum": str(sum(int(c["value"]) for c in sv.get("components") or []
                            if c["componentId"].startswith("END_BY:"))) if sv.get("components") else None,
        "solverWallSec": sv["diagnostics"]["wallTimeSec"],
        "solverDeterministicTime": sv["diagnostics"].get("deterministicTime"),
        "solveCallSec": round(timing.get("solveCallSec", 0.0), 4),
        "pipelineSec": round(total, 4), "validateSec": round(validate_sec, 4),
        "overheadSec": round(total - timing.get("solveCallSec", 0.0), 4),
        "pythonCheck": r["pythonCheck"]["status"],
        "independentCheckViolations": None if indep is None else len(indep.violations),
        "independentCheckCodes": None if indep is None else sorted(set(indep.codes())),
        "assignments": len(r["assignments"]), "omissions": len(r["omissions"]),
        "assignmentHash": _asg_hash(r),
        "scaleUnitSec": next((d["stats"]["scaleUnitSec"] for d in o.diagnostics
                              if d.get("code") == "MODEL_BUILT"), None),
        "diagnosticCodes": sorted({d.get("code") for d in o.diagnostics if d.get("code")}),
        "findings": [d for d in o.diagnostics
                     if d.get("stage") in ("checker", "objective", "extract")][:20],
    }


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--sizes", type=int, nargs="+", default=[5, 20, 50])
    ap.add_argument("--seeds", type=int, nargs="+", default=[1, 2, 3])
    ap.add_argument("--det", nargs="*", default=["5=5", "20=20", "50=40"])
    ap.add_argument("--wall", nargs="+", default=["5=30", "20=120", "50=300"])
    ap.add_argument("--workers", type=int, default=1)
    ap.add_argument("--solver-seed", type=int, default=1)
    ap.add_argument("--modes", nargs="+", default=["gcd", "gcd", "none"],
                    help="每個情境依序執行的 縮放[/模型變體]（gcd|none ／ base|prune|lb|full|dp，預設 base 以便與既有紀錄比較）；"
                         "重複的項目用來檢查可重現性")
    ap.add_argument("--out", default=str(ROOT / "out" / "v02_benchmark"))
    a = ap.parse_args(argv)
    det, wall = _kv(a.det), _kv(a.wall)
    cp = load_cp_model()
    import ortools
    meta = {"generatedBy": "scripts/v02_benchmark.py", "dataClass": "SYNTHETIC",
            "python": sys.version.split()[0], "ortools": ortools.__version__,
            "platform": platform.platform(), "machine": platform.machine(), "cpuCount": os.cpu_count(),
            "workers": a.workers, "solverSeed": a.solver_seed, "det": det, "wall": wall,
            "startedAt": time.strftime("%Y-%m-%dT%H:%M:%S%z")}
    rows = []
    for n in a.sizes:
        for seed in a.seeds:
            prm = S.Params(n, seed, wall_time=int(wall.get(n, 300)), workers=a.workers,
                           solver_seed=a.solver_seed, det_time=det.get(n))
            env, summary = S.generate(prm)
            data = to_bytes(env)
            inst = {**summary, "inputHash": env["inputHash"], "inputBytes": len(data),
                    "model": {v: _model_size(cp, data, "gcd", v) for v in sorted({_token(t)[1] for t in a.modes})}}
            runs = []
            seen: dict[str, int] = {}
            for tok in a.modes:
                mode, variant = _token(tok)
                key = f"{mode}/{variant}"
                seen[key] = seen.get(key, 0) + 1
                res = run_one(data, mode, cp, variant)
                res["run"] = f"{key}#{seen[key]}"
                runs.append(res)
                print(f"N={n} seed={seed} {res['run']}: {res['resultStatus']} obj={res['objective']} "
                      f"bound={res['bestBound']} gap={res['relativeGap']} wall={res['solverWallSec']}s "
                      f"check={res['independentCheckViolations']}", flush=True)
            rows.append({"instance": inst, "runs": runs})
    meta["finishedAt"] = time.strftime("%Y-%m-%dT%H:%M:%S%z")
    out = Path(a.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.with_suffix(".json").write_text(json.dumps({"meta": meta, "rows": rows}, ensure_ascii=False, indent=2),
                                        encoding="utf-8")
    out.with_suffix(".md").write_text(markdown(meta, rows), encoding="utf-8")
    print(f"written {out.with_suffix('.json')} {out.with_suffix('.md')}", flush=True)
    return 0


def markdown(meta: dict, rows: list[dict]) -> str:
    lines = [f"# v0.2 CP-SAT synthetic benchmark (SYNTHETIC)", "",
             f"python {meta['python']} · ortools {meta['ortools']} · {meta['platform']} · cpu {meta['cpuCount']} · "
             f"workers {meta['workers']} · solverSeed {meta['solverSeed']} · maxDeterministicTime {meta['det']} · "
             f"wallTimeSec {meta['wall']}", "",
             "| N | seed | tasks | cand | run | status | objective | bestBound | gap | makespan | ΣEND_BY | "
             "solver s | det | pipeline s | unit | check | asgHash |",
             "|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|"]
    for row in rows:
        i = row["instance"]
        for r in row["runs"]:
            lines.append("| {} | {} | {} | {} | {} | {} | {} | {} | {} | {} | {} | {} | {} | {} | {} | {} | {} |".format(
                i["subjects"], i["instanceSeed"], i["selectedTasks"], i["candidates"], r["run"], r["resultStatus"],
                r["objective"], r["bestBound"], r["relativeGap"], r["components"].get("MAKESPAN"), r["endBySum"],
                r["solverWallSec"], r["solverDeterministicTime"], r["pipelineSec"], r["scaleUnitSec"],
                r["independentCheckViolations"], r["assignmentHash"]))
    lines += ["", "| N | seed | variant | trivial makespan LB | proto vars | proto cons | routeArcs | pruned | build s |",
              "|---|---|---|---|---|---|---|---|---|"]
    for row in rows:
        i = row["instance"]
        for v, ms in i["model"].items():
            lines.append(f"| {i['subjects']} | {i['instanceSeed']} | {v} | {i['trivialMakespanLowerBound']} | "
                         f"{ms['protoVariables']} | {ms['protoConstraints']} | {ms['routeArcs']} | "
                         f"{ms['prunedRouteArcs']} | {ms['buildSec']} |")
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    raise SystemExit(main())

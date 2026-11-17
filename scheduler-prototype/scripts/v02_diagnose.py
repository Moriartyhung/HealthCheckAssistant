"""v0.2 CP-SAT 最佳化證據與求解策略診斷（SYNTHETIC；真正 OR-Tools）。

階段（--phases，可多選；每個階段的時間上限寫在旁邊）
  slack     SOLVER_OBJECTIVE_SLACK 證據：已知案例 20 人 seed 2 none（det 20，≤120 秒）＋ 5 人小案例掃描
            （5 seed × gcd／none，det 1，每次 ≤30 秒）。每個解（solution callback）與最終回覆都記錄：
              reported  CP-SAT objective_value
              varsum    Σ weight × 解中目標變數值（makespan、late）
              exact     依解中 end 值精確重算（max end、Σ max(0, end − target)）
            出現差異的案例再以 cp_model_presolve=False 重跑一次（同限制）。
  capacity  20 人 seed 1 容量放寬 ×10（det 20，≤120 秒）：排隊對目標與下界的影響；放寬問題的最優值是原問題的合法下界。
  workers   20 人 seed 1 初版模型，numWorkers 1／2／4／8，各 wall 30 秒（共 ≤120 秒）。
  hint      20 人 seed 1 greedy hint：1 worker det 20（≤120 秒）、8 workers wall 60 秒。
  hint50    50 人 seed 1 greedy hint：8 workers wall 120 秒、1 worker wall 120 秒（共 ≤240 秒）。
  dp        20 人 seed 1 路徑 DP 下界（ModelOptions.route_dp_bound）：1 worker det 20（≤120 秒）、8 workers wall 60 秒。
  dp50      50 人 seed 1 路徑 DP 下界：8 workers wall 120 秒。
輸出 <out>.json；stdout 只印進度。

用法：
  .\\.venv\\Scripts\\python.exe scripts\\v02_diagnose.py --phases slack capacity workers hint --out out\\v04_diag
"""
from __future__ import annotations

import argparse
import copy
import json
import platform
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
for p in (ROOT / "src", ROOT / "tests", ROOT / "tests" / "v02"):
    sys.path.insert(0, str(p))

import synth_v02 as S  # noqa: E402
from builders import materialize, rehash, to_bytes  # noqa: E402
from hc_sched.v02.checker import check_result  # noqa: E402
from hc_sched.v02.model import ModelOptions  # noqa: E402
from hc_sched.v02.solve import SolveStrategy, solve_bytes  # noqa: E402
from hc_sched.v02.validate import validate_json  # noqa: E402
from objective_evidence import make_runner  # noqa: E402


def solve_case(label: str, env: dict, mode="gcd", extra=None, strategy=None, callback=True,
               options=None) -> dict:
    data = to_bytes(env)
    rec: dict = {"label": label, "mode": mode, "inputHash": env["inputHash"],
                 "limits": env["payload"]["run"]["solverLimits"]}
    t = time.perf_counter()
    o = solve_bytes(data, scale_mode=mode, runner=make_runner(rec, extra, callback), strategy=strategy,
                    model_options=options)
    rec["pipelineSec"] = round(time.perf_counter() - t, 3)
    r = o.result
    sv = r["solver"]
    indep = check_result(validate_json(data).envelope, r) if r["assignments"] else None
    rec.update({"resultStatus": r["resultStatus"], "objective": sv["objectiveValue"], "bestBound": sv["bestBound"],
                "relativeGap": sv["relativeGap"], "pythonCheck": r["pythonCheck"]["status"],
                "independentViolations": None if indep is None else len(indep.violations),
                "diagnostics": [d for d in o.diagnostics if d.get("stage") in ("objective", "strategy", "checker")],
                "modelStats": next((d["stats"] for d in o.diagnostics if d.get("code") == "MODEL_BUILT"), None)})
    rec.pop("solutions", None) if len(rec.get("solutions", [])) > 400 else None
    f = rec.get("final", {})
    print(f"{label} [{mode}] {rec['resultStatus']} obj={rec['objective']} bound={rec['bestBound']} "
          f"gap={rec['relativeGap']} reported={f.get('reportedSec')} varsum={f.get('varsumSec')} "
          f"exact={f.get('exactSec')} wall={rec.get('wall'):.1f}s check={rec['independentViolations']}", flush=True)
    return rec


def _has_gap(rec):
    f = rec.get("final")
    return bool(f) and (f["reportedSec"] != f["exactSec"] or f["varsumSec"] != f["exactSec"])


def phase_slack(out):
    env, _ = S.generate(S.Params(20, 2, det_time="20", wall_time=120))
    rows = [solve_case("N20-S2 known", env, "none")]
    for seed in range(1, 6):
        for mode in ("gcd", "none"):
            e, _ = S.generate(S.Params(5, seed, det_time="1", wall_time=30))
            rows.append(solve_case(f"N5-S{seed} hunt", e, mode))
    for rec in list(rows):
        if _has_gap(rec):
            e = S.generate(S.Params(int(rec["label"][1:].split("-")[0]),
                                    int(rec["label"].split("-S")[1].split()[0]),
                                    det_time=rec["limits"]["maxDeterministicTime"],
                                    wall_time=rec["limits"]["wallTimeSec"]))[0]
            rows.append(solve_case(rec["label"] + " presolve-off", e, rec["mode"], {"cp_model_presolve": False}))
    out["slack"] = rows


def relax_capacity(env: dict, factor: int) -> dict:
    env = copy.deepcopy(env)
    for w in env["payload"]["capacityWindows"]:
        w["capacity"] *= factor
    materialize(env)
    return rehash(env)


def phase_capacity(out):
    env, _ = S.generate(S.Params(20, 1, det_time="20", wall_time=120))
    out["capacity"] = [solve_case("N20-S1 capacity x10", relax_capacity(env, 10), "gcd", callback=False)]


def phase_workers(out):
    rows = []
    for w in (1, 2, 4, 8):
        env, _ = S.generate(S.Params(20, 1, wall_time=30, workers=w))
        rows.append(solve_case(f"N20-S1 workers={w} wall30", env, "gcd", callback=False))
    out["workers"] = rows


def phase_hint(out):
    hint = SolveStrategy(greedy_hint=True)
    e1, _ = S.generate(S.Params(20, 1, det_time="20", wall_time=120))
    e8, _ = S.generate(S.Params(20, 1, wall_time=60, workers=8))
    out["hint"] = [solve_case("N20-S1 hint workers=1 det20", e1, "gcd", strategy=hint, callback=False),
                   solve_case("N20-S1 hint workers=8 wall60", e8, "gcd", strategy=hint, callback=False)]


def phase_hint50(out):
    hint = SolveStrategy(greedy_hint=True)
    e8, _ = S.generate(S.Params(50, 1, wall_time=120, workers=8))
    e1, _ = S.generate(S.Params(50, 1, wall_time=120, workers=1))
    out["hint50"] = [solve_case("N50-S1 hint workers=8 wall120", e8, "gcd", strategy=hint, callback=False),
                     solve_case("N50-S1 hint workers=1 wall120", e1, "gcd", strategy=hint, callback=False)]


def phase_dp(out):
    dp = ModelOptions.dp_bound()
    e1, _ = S.generate(S.Params(20, 1, det_time="20", wall_time=120))
    e8, _ = S.generate(S.Params(20, 1, wall_time=60, workers=8))
    out["dp"] = [solve_case("N20-S1 dp workers=1 det20", e1, "gcd", options=dp, callback=False),
                 solve_case("N20-S1 dp workers=8 wall60", e8, "gcd", options=dp, callback=False)]


def phase_dp50(out):
    dp = ModelOptions.dp_bound()
    e8, _ = S.generate(S.Params(50, 1, wall_time=120, workers=8))
    out["dp50"] = [solve_case("N50-S1 dp workers=8 wall120", e8, "gcd", options=dp, callback=False)]


PHASES = {"slack": phase_slack, "capacity": phase_capacity, "workers": phase_workers,
          "hint": phase_hint, "hint50": phase_hint50, "dp": phase_dp, "dp50": phase_dp50}


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--phases", nargs="+", choices=sorted(PHASES), required=True)
    ap.add_argument("--out", default=str(ROOT / "out" / "v04_diag"))
    a = ap.parse_args(argv)
    import ortools
    out = {"meta": {"python": sys.version.split()[0], "ortools": ortools.__version__,
                    "platform": platform.platform(), "dataClass": "SYNTHETIC",
                    "startedAt": time.strftime("%Y-%m-%dT%H:%M:%S%z")}}
    for ph in a.phases:
        PHASES[ph](out)
        out["meta"]["finishedAt"] = time.strftime("%Y-%m-%dT%H:%M:%S%z")
        Path(a.out).with_suffix(".json").write_text(json.dumps(out, ensure_ascii=False, indent=1), encoding="utf-8")
    print("written", Path(a.out).with_suffix(".json"), flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

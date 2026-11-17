"""CP-SAT 目標值證據（測試與 scripts/v02_diagnose.py 共用；需要 OR-Tools 時才會建立 solver）。

對每個解（solution callback）與最終回覆記錄：
  reported  CP-SAT objective_value
  varsum    Σ weight × 解中目標變數值（makespan、late）
  exact     依解中 end 值精確重算（max end、Σ max(0, end − target)）
"""
from __future__ import annotations

from decimal import Decimal

from hc_sched.v02.solve import SolverRun


def _get(obj, *names):
    for n in names:
        if hasattr(obj, n):
            v = getattr(obj, n)
            return v() if callable(v) else v
    return None


def _exact_and_varsum(value, bm):
    """回傳 (exact, varsum, slackDetail)，皆為模型單位 × 權重的整數。"""
    s = bm.scale.to_model
    ends = {tid: int(value(tv.end)) for tid, tv in bm.tasks.items()}
    exact = varsum = 0
    detail = []
    prefs = {sp.preference_id: sp for sp in bm.env.payload.soft_preferences}
    for c in bm.objective_components:
        if c.component_id == "MAKESPAN":
            e = max(ends.values()) if ends else 0
            v = int(value(c.expr))
        else:
            tgt = s(prefs[c.component_id[len("END_BY:"):]].target_sec)
            e = sum(max(0, ends[t] - tgt) for t, _ in c.terms)
            v = sum(int(value(late)) for _, late in c.terms)
        exact += c.weight * e
        varsum += c.weight * v
        if v != e:
            detail.append({"componentId": c.component_id, "varValue": v, "exact": e})
    return exact, varsum, detail


def make_runner(record: dict, extra_params: dict | None = None, callback: bool = True):
    def run(cp, bm):
        lim = bm.env.payload.run.solver_limits
        solver = cp.CpSolver()
        prm = solver.parameters
        prm.max_time_in_seconds = float(lim.wall_time_sec)
        prm.num_workers = lim.num_workers
        prm.random_seed = lim.random_seed
        prm.log_search_progress = False
        if lim.max_deterministic_time is not None:
            prm.max_deterministic_time = float(Decimal(lim.max_deterministic_time))
        for k, v in (extra_params or {}).items():
            setattr(prm, k, v)
        sols = record.setdefault("solutions", [])

        class CB(cp.CpSolverSolutionCallback):
            def on_solution_callback(self):
                exact, varsum, detail = _exact_and_varsum(lambda x: self.value(x), bm)
                sols.append({"t": round(float(_get(self, "wall_time", "WallTime")), 3),
                             "reported": float(_get(self, "objective_value", "ObjectiveValue")),
                             "bound": float(_get(self, "best_objective_bound", "BestObjectiveBound")),
                             "varsum": varsum, "exact": exact, "slackComponents": len(detail)})

        code = solver.solve(bm.model, CB()) if callback else solver.solve(bm.model)
        name = str(solver.status_name(code))
        has = name in ("OPTIMAL", "FEASIBLE")
        resp = _get(solver, "response_proto")
        g = bm.scale.unit
        record.update({"status": name, "scaleUnitSec": g,
                       "wall": float(_get(solver, "wall_time", "WallTime")),
                       "det": float(resp.deterministic_time) if resp is not None else None,
                       "extraParams": extra_params or {}})
        if has:
            exact, varsum, detail = _exact_and_varsum(lambda x: int(solver.value(x)), bm)
            rep = float(_get(solver, "objective_value", "ObjectiveValue"))
            bound = float(_get(solver, "best_objective_bound", "BestObjectiveBound"))
            record.update({"final": {"reportedSec": rep * g, "varsumSec": varsum * g, "exactSec": exact * g,
                                     "boundSec": bound * g, "slackDetail": detail[:10],
                                     "slackDetailCount": len(detail)},
                           "solutionCount": len(sols),
                           "solutionsWithGap": sum(1 for x in sols if x["reported"] != x["exact"])})
        return SolverRun(name, (lambda x: int(solver.value(x))) if has else None,
                         float(_get(solver, "objective_value", "ObjectiveValue")) if has else None,
                         float(_get(solver, "best_objective_bound", "BestObjectiveBound")) if has else None,
                         float(_get(solver, "wall_time", "WallTime")), record.get("det"))
    return run

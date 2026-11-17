"""路徑 DP 下界（ModelOptions.route_dp_bound）與 CP-SAT 目標值證據。

離線：DP 值等於窮舉所有與 ≺ 一致的順序與 candidate 組合的最小值（合法且精確的放寬最優）。
CP-SAT：DP 下界不改變可證明案例的狀態與最優值；5 人 seed 2 可由 DP 下界證明最優 6900；
每個 solution callback 中，目標變數值等於精確重算值，CP-SAT 回報值只會 ≥ 精確值（slack 的實測不變量）。
"""
import itertools

import pytest

import scenarios
import synth_v02 as S
from builders import to_bytes
from hc_sched.v02.model import ModelOptions, precedence_order, route_dp_seconds, unique_last
from hc_sched.v02.validate import validate_json
from result_schema import errors as schema_errors

DP = ModelOptions.dp_bound()


def _brute(env, v, ids, before):
    p = env.payload
    travel = {e.key: e.selected_sec for e in p.travel_edges}
    opts = {t: sorted({(c.location_id, c.duration_sec) for c in p.candidates_of(t)}) for t in ids}
    best = None
    for order in itertools.permutations(ids):
        pos = {t: k for k, t in enumerate(order)}
        if not all(pos[a] < pos[b] for a in ids for b in before[a] if b in pos):
            continue
        for choice in itertools.product(*(opts[t] for t in order)):
            loc, total = v.initial_observation.location_id, 0
            for lc, d in choice:
                total += travel[(loc, lc, v.mobility_profile)] + d
                loc = lc
            best = total if best is None else min(best, total)
    return best


@pytest.mark.parametrize("seed", [1, 2, 3])
def test_dp_equals_brute_force_on_synthetic_visits(seed):
    env = validate_json(to_bytes(S.generate(S.Params(5, seed))[0])).envelope
    p = env.payload
    sel = {t.task_id for t in p.selected_tasks()}
    before = precedence_order(env, sel)
    for v in p.visits:
        ids = [t.task_id for t in p.selected_tasks() if t.visit_id == v.visit_id]
        assert route_dp_seconds(env, v, ids, before) == _brute(env, v, ids, before)


@pytest.mark.parametrize("name", ["cross_location", "directed_travel", "non_triangle", "first_last"])
def test_dp_equals_brute_force_on_small_scenarios(name):
    env = validate_json(to_bytes(scenarios.ALL[name]()[0])).envelope
    p = env.payload
    before = precedence_order(env, {t.task_id for t in p.selected_tasks()})
    for v in p.visits:
        ids = [t.task_id for t in p.selected_tasks() if t.visit_id == v.visit_id]
        assert route_dp_seconds(env, v, ids, before) == _brute(env, v, ids, before)


def test_unique_last_requires_total_dominance():
    assert unique_last(["a", "b", "c"], {"a": {"c"}, "b": {"c"}, "c": set()}) == "c"
    assert unique_last(["a", "b", "c"], {"a": {"c"}, "b": set(), "c": set()}) is None
    assert unique_last(["a"], {"a": set()}) == "a"
    assert unique_last(["a", "b"], {"a": {"b", "a"}, "b": {"a", "b"}}) is None      # 循環


def test_dp_skipped_above_task_limit(monkeypatch):
    import hc_sched.v02.model as model
    monkeypatch.setattr(model, "ROUTE_DP_MAX_TASKS", 3)
    import fake_cp
    from hc_sched.v02.model import build_model, choose_scale
    env = validate_json(to_bytes(S.generate(S.Params(5, 1))[0])).envelope
    bm = build_model(env, fake_cp, choose_scale(env), DP)
    assert bm.stats["routeDpBounds"] == 0 and bm.stats["routeDpSkipped"] == 5


def test_dp_is_on_by_default_and_baseline_reverts():
    assert ModelOptions() == ModelOptions.dp_bound()
    assert ModelOptions.baseline().route_dp_bound is False


# ---------------------------------------------------------------- 真正 CP-SAT

def _solve(env_dict, options=None, **kw):
    pytest.importorskip("ortools")
    from hc_sched.v02.solve import solve_bytes
    o = solve_bytes(to_bytes(env_dict), model_options=options, **kw)
    assert o.exit_code == 0 and schema_errors(o.result) == []
    return o.result


EQUIV = [(n, f) for n, f in sorted(scenarios.ALL.items())] + \
        [(n, getattr(S, n)) for n in ("overload", "overload_ok", "travel_too_short", "travel_exact",
                                      "hard_cycle", "hard_max_lag_impossible")]


@pytest.mark.parametrize("name,factory", EQUIV, ids=[n for n, _ in EQUIV])
def test_dp_preserves_status_and_optimum(name, factory):
    built = factory()
    env = built[0] if isinstance(built, tuple) else built
    base, dp = _solve(env, ModelOptions.baseline()), _solve(env, DP)
    assert base["resultStatus"] == dp["resultStatus"] and dp["resultStatus"] in ("OPTIMAL", "INFEASIBLE")
    assert base["solver"]["objectiveValue"] == dp["solver"]["objectiveValue"]


@pytest.mark.parametrize("seed,optimum", [(1, "6660"), (2, "6900")])
def test_dp_bound_proves_five_subject_optimum(seed, optimum):
    """初版模型在 det 5 內無法證明 seed 2（bound 4500）；DP 下界 6900 等於已知可行解。"""
    env, _ = S.generate(S.Params(5, seed, det_time="5", wall_time=30))
    r = _solve(env, DP)
    assert r["resultStatus"] == "OPTIMAL" and r["solver"]["objectiveValue"] == optimum
    assert r["pythonCheck"]["status"] == "PASSED"


@pytest.mark.parametrize("seed,mode", [(4, "none"), (2, "gcd")])
def test_objective_evidence_invariant(seed, mode):
    """每個解：目標變數值 == 精確重算值；CP-SAT 回報值 ≥ 精確值（不會低估）。"""
    pytest.importorskip("ortools")
    from hc_sched.v02.solve import solve_bytes
    from objective_evidence import make_runner
    env, _ = S.generate(S.Params(5, seed, det_time="1", wall_time=30))
    rec: dict = {}
    o = solve_bytes(to_bytes(env), scale_mode=mode, runner=make_runner(rec))
    sols = rec["solutions"]
    assert sols and all(x["varsum"] == x["exact"] for x in sols)
    assert all(x["reported"] >= x["exact"] for x in sols)
    assert all(x["bound"] <= x["exact"] for x in sols)
    assert o.result["pythonCheck"]["status"] == "PASSED"

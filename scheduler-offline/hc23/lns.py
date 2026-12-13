"""Custom large-neighbourhood search on top of the V2.3 CP-SAT model.

Every iteration copies the full model, fixes the start of every task outside a neighbourhood to its incumbent
value (domain [v, v]) and lets CP-SAT re-optimise the rest for a short time with the incumbent as hint. The copy
keeps all HARD constraints, so every accepted solution is a feasible solution of the full model; the incumbent is
always feasible in the sub-model, so the objective never gets worse. Neighbourhoods:
  time-window   tasks whose incumbent start lies in [T, T + W)
  visits        every task of k random visits
  station       every task of one random station / pool in a window
"""
from __future__ import annotations

import random
import time


def _neighbourhood(kind, inst, b, values, rng, size):
    tids = list(b.tasks)
    if kind == "time":
        span = max(values[("e", t)] for t in tids)
        width = max(1, int(span * size))
        lo = rng.randrange(0, max(1, span - width // 2))
        return {t for t in tids if lo <= values[("s", t)] < lo + width}
    if kind == "visits":
        vids = list(inst.visits)
        k = max(2, int(len(vids) * size))
        chosen = rng.sample(vids, min(k, len(vids)))
        return {t for v in chosen for t in inst.visits[v].tasks}
    # station: one resource (pool or checkpoint), a wide window
    groups = {}
    for t, tv in b.tasks.items():
        key = tv.pool or inst.tasks[t].cands[0].checkpoint_id
        groups.setdefault(key, []).append(t)
    key = rng.choice(sorted(groups))
    span = max(values[("e", t)] for t in tids)
    width = max(1, int(span * min(1.0, size * 3)))
    lo = rng.randrange(0, max(1, span - width // 2))
    core = {t for t in groups[key] if lo <= values[("s", t)] < lo + width}
    # free the whole visit of each selected task so routes can be re-ordered around it
    return {x for t in core for x in inst.visits[inst.tasks[t].visit_id].tasks}


def lns_improve(inst, b, cp_model, values, start_obj, opt, deadline):
    from .solve import _read, _params
    rng = random.Random(opt.seed)
    best_vals = values
    best_obj = start_obj
    log = {"iterations": 0, "improvements": 0, "start": best_obj}
    kinds = ["time", "visits", "station"]
    size = {"time": 0.15, "visits": 0.12, "station": 0.10}
    sub_wall = 3.0
    while time.perf_counter() < deadline - 0.5:
        kind = kinds[log["iterations"] % len(kinds)]
        free = _neighbourhood(kind, inst, b, best_vals, rng, size[kind])
        sub = b.model.clone()
        for t, tv in b.tasks.items():
            if t in free:
                continue
            sub.add(sub.get_int_var_from_proto_index(tv.start.index) == best_vals[("s", t)])
        sub.clear_hints()
        _hint_values(sub, b, best_vals)
        solver = cp_model.CpSolver()
        _params(solver, opt, min(sub_wall, deadline - time.perf_counter() - 0.2))
        code = solver.solve(sub)
        log["iterations"] += 1
        name = solver.status_name(code)
        if name in ("OPTIMAL", "FEASIBLE"):
            val = solver.objective_value
            if val < best_obj - 1e-9:
                log["improvements"] += 1
                best_obj = val
                best_vals = _read_clone(b, solver)
                size[kind] = min(0.5, size[kind] * 1.0)
            elif name == "OPTIMAL":
                size[kind] = min(0.5, size[kind] * 1.15)     # neighbourhood exhausted: grow it
            else:
                size[kind] = max(0.03, size[kind] * 0.9)
        else:
            size[kind] = max(0.03, size[kind] * 0.85)
    log["end"] = best_obj
    log["sizes"] = {k: round(v, 3) for k, v in size.items()}
    return best_vals, best_obj, log


def _read_clone(b, solver):
    # the clone keeps variable indices, so the original variable handles read the clone's solution
    from .solve import _read
    return _read(b, solver)


def _hint_values(sub, b, values):
    for tid, tv in b.tasks.items():
        sub.add_hint(tv.start, values[("s", tid)])
        for cid, x in tv.presence.items():
            sub.add_hint(x, values[("x", tid, cid)])
    for vid, arcs in b.arcs.items():
        for fa, fb, lit in arcs:
            sub.add_hint(lit, values[("a", vid, fa, fb)])
        sub.add_hint(b.completion[vid], values[("C", vid)])



"""Stronger makespan lower bound (report §4.2): exact CP-SAT solve of a relaxation that keeps only the resource
groups on the body -> pressure -> ECG chain (and the most loaded single groups), their precedences, every visit's
own no-overlap among the kept tasks, heads/tails of every task, and drops everything else. Any proven bound of this
relaxation is a valid lower bound of the full problem.

usage: lb_joint.py <fixture> <wall> <groups...|auto> > out.json
"""
import json
import sys
import time

from ortools.sat.python import cp_model

from hc23 import bounds as B
from hc23.instance import _end_start_lags, from_payload


def main():
    fx, wall = sys.argv[1], float(sys.argv[2])
    want = sys.argv[3:]
    inst = from_payload(json.load(open(fx))["input"]["payload"])
    g = inst.time_gcd()
    head, tail, p = B.heads_tails(inst)
    groups = B.resource_groups(inst)
    if want == ["auto"]:
        lag = _end_start_lags(inst)
        chain = {t for pair in lag for t in pair}
        want = sorted({s for gr in groups if set(gr["tasks"]) & chain for s in gr["stations"]})
    keep = [gr for gr in groups if set(gr["stations"]) & set(want)]
    tasks = [t for gr in keep for t in gr["tasks"]]
    T = set(tasks)
    m = cp_model.CpModel()
    H = inst.horizon // g
    st = {t: m.new_int_var(head[t] // g, H - (p[t] + tail[t]) // g, f"s{t}") for t in tasks}
    iv = {t: m.new_fixed_size_interval_var(st[t], p[t] // g, f"i{t}") for t in tasks}
    for gr in keep:
        m.add_cumulative([iv[t] for t in gr["tasks"]], [1] * len(gr["tasks"]), gr["capacity"])
    for v in inst.visits.values():
        own = [t for t in v.tasks if t in T]
        if len(own) > 1:
            m.add_no_overlap([iv[t] for t in own])
    for (a, b), l in _end_start_lags(inst).items():
        if a in T and b in T:
            ti = inst.tasks[a]
            gap = max(l, min(inst.travel_time(ti.visit_id, x, y) for x in ti.locations for y in inst.tasks[b].locations))
            m.add(st[b] >= st[a] + (p[a] + gap) // g)
    mk = m.new_int_var(0, H, "mk")
    for t in tasks:
        m.add(mk >= st[t] + (p[t] + tail[t]) // g)
    m.minimize(mk)
    s = cp_model.CpSolver()
    s.parameters.max_time_in_seconds = wall
    s.parameters.num_workers = 2
    t0 = time.time()
    r = s.solve(m)
    print(json.dumps({"fixture": fx.split("/")[-1], "stations": want, "tasks": len(tasks),
                      "status": s.status_name(r), "relaxationIncumbentSec": s.objective_value * g,
                      "provenBoundSec": s.best_objective_bound * g, "wallSec": round(time.time() - t0, 1)}))


if __name__ == "__main__":
    main()

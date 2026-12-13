"""Model size of V2.2 (pinned prototype model + strategy.py objective) vs V2.3 (hc23) for each strategy."""
import json
import os
import sys

sys.setrecursionlimit(10000)
from ortools.sat.python import cp_model  # noqa: E402
from hc_sched.v02 import canonical  # noqa: E402
from hc_sched.v02.model import build_model  # noqa: E402
from hc_sched.v02.timebase import TimeScale  # noqa: E402
from hc_sched.v02.validate import validate_json  # noqa: E402

import strategy as S  # noqa: E402
from hc23 import bounds as B  # noqa: E402
from hc23.instance import from_payload  # noqa: E402
from hc23.model import PRIMARY, add_metrics, build  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
FIX = os.path.join(HERE, "../../backend/src/main/resources/scheduler-demo-fixtures")


def stats(model):
    p = model.proto
    n_bool = sum(1 for v in p.variables if list(v.domain) == [0, 1])
    dom = [list(v.domain)[-1] - list(v.domain)[0] + 1 for v in p.variables]
    kinds = {}
    names = ("bool_or", "bool_and", "at_most_one", "exactly_one", "linear", "lin_max", "interval", "no_overlap",
             "cumulative", "circuit")
    for c in p.constraints:
        k = next((n for n in names if getattr(c, "has_" + n)()), "other")
        kinds[k] = kinds.get(k, 0) + 1
    return {"variables": len(p.variables), "booleans": n_bool, "constraints": len(p.constraints),
            "maxDomain": max(dom), "sumDomainLog2": round(sum(max(1, d).bit_length() for d in dom)), "kinds": kinds}


def main():
    out = []
    for n in ("010", "030", "050", "100"):
        fixture = json.load(open(os.path.join(FIX, f"integrated-scale-{n}.json")))
        env_raw = fixture["input"]
        rep = validate_json(canonical.canonical_bytes(env_raw))
        payload = env_raw["payload"]
        inst = from_payload(payload)
        for strategy in ("MIN_TOTAL_WAITING_TIME", "MIN_MAKESPAN", "MIN_MAX_WAITING_TIME", "MIN_TOTAL_TARDINESS"):
            pol = S.Policy.read({"strategy": strategy, "visitDueSec": fixture["visitDueSec"], "fasting": None}, payload)
            bm = build_model(rep.envelope, cp_model, TimeScale(1))
            pol.build(bm)
            head, tail, _ = B.heads_tails(inst)
            b = build(inst, cp_model, inst.time_gcd(list(fixture["visitDueSec"].values())), head_tail=(head, tail))
            met = add_metrics(inst, b, fixture["visitDueSec"])
            b.model.minimize(met[PRIMARY[strategy]])
            row = {"size": n, "strategy": strategy, "v22": stats(bm.model), "v23": stats(b.model), "v23stats": b.stats}
            out.append(row)
            print(n, strategy, row["v22"]["variables"], row["v23"]["variables"], row["v22"]["booleans"],
                  row["v23"]["booleans"], row["v22"]["constraints"], row["v23"]["constraints"],
                  row["v22"]["maxDomain"], row["v23"]["maxDomain"], flush=True)
    json.dump(out, open(sys.argv[1], "w"), indent=1)


if __name__ == "__main__":
    main()

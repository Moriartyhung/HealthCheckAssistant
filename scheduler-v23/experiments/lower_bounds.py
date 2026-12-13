"""Analytic lower bounds (report §4) for every cohort: person bound (B1), resource-group energy bound (B2),
exact P|r_j,p_j=p|Cmax by ERD for groups without tails (B3'), heads/tails summary, and waiting facts."""
import json
import os
import sys

from hc23 import bounds as B
from hc23.instance import from_payload

HERE = os.path.dirname(os.path.abspath(__file__))
FIX = os.path.join(HERE, "../../backend/src/main/resources/scheduler-demo-fixtures")
out = []
for name in ("integrated-cohort-10", "integrated-scale-010", "integrated-scale-030", "integrated-scale-050",
             "integrated-scale-100"):
    fx = json.load(open(os.path.join(FIX, name + ".json")))
    inst = from_payload(fx["input"]["payload"])
    a = B.analytic_bounds(inst)
    vf = B.visit_facts(inst)
    due = fx["visitDueSec"]
    late_lb = sum(max(0, f["arrival"] + f["minSpan"] - due[v]) for v, f in vf.items())
    work = sum(f["work"] for f in vf.values())
    row = {"fixture": name, "visits": len(inst.visits), "tasks": len(inst.tasks),
           "arrivalSpanSec": max(v.arrival for v in inst.visits.values()),
           "personBoundSec": a["personBound"], "makespanLowerBoundSec": a["makespanAnalytic"],
           "groups": a["groups"], "totalServiceSec": work,
           "tardinessLowerBoundSec": late_lb, "dueSec": sorted(set(due.values())),
           "minTravelSumSec": sum(f["minTravel"] for f in vf.values()),
           "maxTravelSumSec": sum(f["maxTravel"] for f in vf.values())}
    out.append(row)
    print(name, row["makespanLowerBoundSec"], row["personBoundSec"], late_lb,
          [(g["stations"][0], g["capacity"], g["work"], g["energyBound"], g["erdBound"]) for g in a["groups"]])
json.dump(out, open(sys.argv[1], "w"), indent=1)

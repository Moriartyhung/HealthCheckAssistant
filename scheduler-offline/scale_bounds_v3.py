"""Slot-independent probability ceilings for the synthetic four-hour A2 scenario.

The first ceiling ignores all queues, lift delays and outages. The second uses
unavoidable travel risk for non-anticipating policies and the PET outage only.
Both assume fixed appointment times, even if other tasks can be rearranged.
"""
import argparse
from dataclasses import dataclass
from fractions import Fraction
from functools import cache
import json
from math import prod
from pathlib import Path

from disruptions_v3 import FLOORS, HERE, HORIZON, load_record
from robust_bound_v3 import COUNT, LATE, OVERRUN, chances, combine, excess, marginal, percent

LIFT = {0: 5, **dict.fromkeys(range(1, 6), 1)}  # denominator 10


def shortest(zones, tasks):
    """Minimum walk in minutes and unavoidable floor changes on shortest routes.

    The route starts and ends at 10F. With k known and u unknown zones, a shortest
    nontrivial tour has k+u transitions and at most 2u touch an unknown zone.
    Adding x transitions can reduce the required known transitions by at most x
    (there are at most u+x runs in unknown zones). Each extra transition costs
    seven minutes, more than one five-minute lift delay could save.
    """
    if "10" not in zones:
        raise ValueError("expected registration and checkout at 10F")
    if len(zones) == 1:
        return tasks, 0
    return tasks + 7 * len(zones), max(0, len(zones) - 2 * len(zones - FLOORS))


@cache
def probability(exams, lifts, slack):
    """Exact chance that independent minimum delays fit, including the deadline."""
    weights = combine(LATE, excess(exams), int.__add__)
    for _ in range(lifts):
        weights = combine(weights, LIFT, int.__add__)
    return Fraction(sum(p for delay, p in weights.items() if delay <= slack), sum(weights.values()))


@dataclass(frozen=True)
class Budget:
    earliest_finish: int
    exams: int
    shortest_lifts: int
    ideal: Fraction
    causal: Fraction


def visit_budgets(clinic):
    """Per-visit necessary conditions. Non-anticipating route choices see no future lift draw.

    Independent task-specific lift draws can equivalently be exposed in order of
    actual eligible legs from independent streams per visitor. By shortest(), the
    base tour plus the first shortest_lifts draws lower-bounds every realized trip,
    even if rerouting adaptively avoids some lifts. Never reuse a task or a draw.
    """
    config = json.loads((HERE / "disruptions_v3.json").read_bytes())["reference"]
    if (config != dict(late=[0.15, 5, 15], overrun=[0.10, 1, 5], elevator=[0.50, 1, 5],
                       outages=[1, 30, 180, 15]) or len(clinic.plan.stations) != COUNT
            or HORIZON != 14400
            or any(t != (60 if a == b else 480) for (a, b), t in clinic.moves.items())):
        raise ValueError("these bounds require the reference A2 disruption and travel model")

    budgets = {}
    pet_seen = False
    for v, middle in clinic.middle.items():
        tasks = [clinic.plan.first[v], *middle, clinic.last[v]]
        groups = [clinic.group[t] for t in tasks]
        zones = [clinic.place[g] for g in groups]
        durations = [clinic.duration[g] for g in groups]
        release = clinic.plan.arrivals[v]
        if (zones[0] != "10" or zones[-1] != "10" or release % 60 or
                any(d % 60 for d in durations) or durations[0] != 300 or durations[-1] != 300):
            raise ValueError("expected whole minutes and five-minute desks at 10F")
        walk, lifts = shortest(set(zones), len(tasks))
        earliest = (release + sum(durations)) // 60 + walk
        slack = 240 - earliest
        exams = sum(t in clinic.plan.audit.exam_ids for t in tasks)
        ideal = probability(exams, 0, slack)
        causal = probability(exams, lifts, slack)
        if "15" in zones:
            # Even parallel PET lanes share one station-wide outage. Putting PET
            # last gives the largest possible window for avoiding that interruption.
            i = zones.index("15")
            if (pet_seen or sorted(zones) != ["10"] * 4 + ["15"] or exams != 3
                    or durations[i] != 10800 or sum(durations) != 205 * 60
                    or clinic.stations[groups[i]] != ["801"]):
                raise ValueError("unexpected PET package")
            pet_seen = True
            before = combine(LATE, excess(2), int.__add__)
            starts = {release // 60 + 31 + delay: p for delay, p in before.items()}
            causal = marginal(chances(starts, OVERRUN, 180, 227))
        budgets[v] = Budget(earliest, exams, lifts, ideal, causal)
    return budgets


def bounds(clinic):
    """Product of independent necessary conditions. Only one visit uses the common outage."""
    budgets = visit_budgets(clinic)
    return {kind: prod(getattr(b, kind) for b in budgets.values()) for kind in ("ideal", "causal")}


if __name__ == "__main__":
    from scale_v3 import ScaleClinic

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=HERE.parent / "backend/target/v3-batch.jsonl")
    parser.add_argument("--exams", nargs="+", type=int, default=[700, 750, 800])
    parser.add_argument("--roster", default="original")
    args = parser.parse_args()
    record = load_record(args.source)
    for n in args.exams:
        estimates = bounds(ScaleClinic(record, n, roster=args.roster))
        print(n, args.roster, "ideal", percent(estimates["ideal"]), "causal", percent(estimates["causal"]))

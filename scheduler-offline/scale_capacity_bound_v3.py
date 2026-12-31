"""A2 necessary slot counts, starting from the 62-slot protected configuration.

Relax all queues, elevator waits and interchangeable multi-lane groups. Retain
the PET visitor and each examination possible at exactly one single-lane station.
An extra slot there removes that entire condition. This produces upper bounds on
success and lower bounds on slots, never a claim that a schedule is attainable.
"""
import argparse
from collections.abc import Mapping
from fractions import Fraction
from itertools import combinations
import json
from pathlib import Path

from disruptions_v3 import HERE, load_record
from hc23.catalog import load_catalog
from load_cases_v3 import packages
from robust_bound_v3 import (COUNT, LATE, OVERRUN, Limit, ceiling, chances, combine,
                             excess, first_arrival, marginal, percent)


def _arrivals(arrivals):
    if arrivals is None:
        return [0] * 100
    if isinstance(arrivals, Mapping):
        if len(arrivals) != 100:
            raise ValueError("expected exactly 100 appointment IDs")
        arrivals = [arrivals.get(str(1000 + i), arrivals.get(1000 + i)) for i in range(100)]
    if len(arrivals) != 100 or any(type(t) is not int or t < 0 for t in arrivals):
        raise ValueError("expected 100 nonnegative arrival seconds ordered by synthetic visit ID")
    # Floor partial minutes to stay optimistic.
    return [t // 60 for t in arrivals]


def _single_lane(station, appointments, minutes, walk):
    # Include the mandatory initial walk, registration and walk to first exam.
    starts = {t + 6 + walk: p for t, p in first_arrival(appointments).items()}
    latest = 240 - walk - 5  # Return to checkout, then 5 minutes of service.
    users = frozenset(i for i, t in appointments.items() if t < min(appointments.values()) + max(LATE))
    over = excess(len(appointments))
    work = len(appointments) * minutes
    return Limit(station, users, chances(starts, over, work, latest),
                 chances({min(starts): 1}, over, work, latest))


def capacity_limits(load, arrivals=None):
    """Return (PET limit, singleton limits) for robust_bound_v3.ceiling.

    load counts pure exams. arrivals accepts a seconds vector in package order
    or a synthetic visit ID -> seconds map. Omitting it relaxes all appointments
    to minute zero, so the result applies to any preassigned wave permutation.
    """
    config = json.loads((HERE / "disruptions_v3.json").read_bytes())["reference"]
    if (config["late"] != [0.15, 5, 15] or config["overrun"] != [0.1, 1, 5]
            or config["outages"] != [1, 30, 180, 15]):
        raise ValueError("bounds require the A2 medium disruption model")
    stations = load_catalog()
    profile = json.loads((HERE / "batch_scenarios_v3.json").read_bytes())["profiles"]["reserve"]
    capacity = {s.code: profile.get(s.code, 1) for s in stations}
    capacity.update({"41": 2, "181": 2, "311": 1, "402": 1})
    if len(capacity) != COUNT or sum(capacity.values()) != 62:
        raise ValueError("expected the A2 protected capacity profile")
    lanes = {}
    for s in stations:
        lanes[s.exam_code] = lanes.get(s.exam_code, 0) + capacity[s.code]
    # These times also enter the PET calculation below. Refuse catalogue drift
    # rather than silently reusing constants for a different synthetic case.
    times = {"BLOOD_DRAW": 5, "ECG": 10, "REGISTRATION": 5, "CHECKOUT": 5, "PET": 180}
    if any(s.exam_code in times and (s.duration_sec != times[s.exam_code] * 60 or
           (s.exam_code != "PET" and s.location != "HC_10F")) for s in stations):
        raise ValueError("different desk or PET package assumptions")
    groups = packages(stations, load + 201)
    release = _arrivals(arrivals)
    pet_id, = [i for i, g in enumerate(groups) if "PET" in g]
    if sorted(groups[pet_id]) != sorted(["REGISTRATION", "PET", "BLOOD_DRAW", "ECG", "CHECKOUT"]):
        raise ValueError("unexpected PET package")

    # Same PET necessary condition as the 632 study. Even the earliest start
    # gives a completion after every possible outage onset. Postponing the scan
    # until after the other two exams minimizes unavoidable downtime.
    before = combine(LATE, excess(2), int.__add__)
    pet_pair = chances({release[pet_id] + 31 + t: p for t, p in before.items()}, OVERRUN, 180, 227)
    pet = Limit("801", frozenset([pet_id]), pet_pair, pet_pair)

    items = []
    for s in stations:
        if s.kind != "EXAM" or s.exam_code == "PET" or lanes[s.exam_code] != 1:
            continue
        appointments = {i: release[i] for i, g in enumerate(groups) if s.exam_code in g}
        if pet_id in appointments or s.duration_sec % 60:
            raise ValueError("expected whole-minute exams independent of PET tasks")
        walk = 1 if s.location == "HC_10F" else 8
        items.append(_single_lane(s.code, appointments, s.duration_sec // 60, walk))
    items.sort(key=lambda x: (marginal(x.actual), x.station))
    return pet, items


def minimum_slots(bounds, target=Fraction(95, 100)):
    """Return (slot lower bound, remaining candidate subsets) or (None, []) if ruled out."""
    codes = [item.station for item in bounds[1]]
    for count in range(len(codes) + 1):
        options = [subset for subset in combinations(codes, count) if ceiling(bounds, subset) >= target]
        if options:
            return 62 + count, options
    return None, []


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group()
    source.add_argument("--source", type=Path, help="Use original reserve-10 appointment waves from batch JSONL")
    source.add_argument("--arrivals", type=Path, help="JSON array or visit ID map, in seconds")
    parser.add_argument("--loads", nargs="+", type=int, default=[700, 750, 800])
    args = parser.parse_args()
    vector = None
    if args.source:
        visits = load_record(args.source)["request"]["input"]["payload"]["visits"]
        vector = {v["visitId"]: v["releaseSec"] for v in visits}
    elif args.arrivals:
        vector = json.loads(args.arrivals.read_text(encoding="utf-8-sig"))
    for n in args.loads:
        bounds = capacity_limits(n, vector)
        minimum, subsets = minimum_slots(bounds)
        print(n, "necessary minimum slots", minimum)
        for subset in subsets:
            print("  not ruled out", "+".join(sorted(subset, key=int)), percent(ceiling(bounds, subset)))

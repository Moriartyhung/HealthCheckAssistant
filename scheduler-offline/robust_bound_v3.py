"""Necessary probability bounds for the fixed A2 roster, independent of dispatch.

Minute units, integer probability weights throughout. One uniformly located 15-minute
outage, uniform start in [30,180]. The stochastic model is independent by visitor and
by examination, not independent by station (two stations may share a visitor).
"""
import argparse
from collections import Counter
from dataclasses import dataclass
from fractions import Fraction
from functools import cache
from itertools import combinations
import json
from math import ceil, prod
from pathlib import Path

from disruptions_v3 import HERE, load_record
from robust_v3 import Clinic

LATE = {0: 187, **dict.fromkeys(range(5, 16), 3)}  # denominator 220
OVERRUN = {0: 45, **dict.fromkeys(range(1, 6), 1)}  # denominator 50
DOWNS = range(30, 181)
COUNT = 43


def combine(left, right, op):
    combined = Counter()
    for a, p in left.items():
        for b, q in right.items():
            combined[op(a, b)] += p * q
    return combined


@cache
def excess(count):
    """Integer weights for total overrun of count distinct exam tasks."""
    if count == 0:
        return {0: 1}
    return combine(excess(count - 1), OVERRUN, int.__add__)


def first_arrival(arrivals):
    """Distribution of the earliest actual arrival among all required visitors."""
    first = min(arrivals.values())
    earliest = {first + max(LATE): 1}
    for scheduled in arrivals.values():
        if scheduled < first + max(LATE):
            shifted = {scheduled + late: p for late, p in LATE.items()}
            earliest = combine(earliest, shifted, min)
    return earliest


def chances(starts, overruns, work, latest):
    """Chances that enough service minutes exist with no outage or an own-station outage.

    For PET, 'starts' includes arrival and all tasks placed before the scan. 'latest'
    allows the return trip and checkout. All other tasks of this visitor are on 10F.
    Putting the scan last maximizes opportunities to absorb the outage with other
    tasks. Even the earliest possible scan ends after the final possible outage onset.
    """
    normal = down = 0
    for start, p in starts.items():
        for extra, q in overruns.items():
            slack = latest - start - work - extra
            if slack < 0:
                continue
            normal += p * q
            # The window ends after all outages. If slack < 15, only outages starting
            # early enough to end no later than start + slack can fit.
            allowed = len(DOWNS)
            if slack < 15:
                allowed = max(0, min(len(DOWNS), start + slack - 15 - DOWNS.start + 1))
            down += p * q * allowed
    total = sum(starts.values()) * sum(overruns.values())
    return Fraction(normal, total), Fraction(down, total * len(DOWNS))


def marginal(pair):
    """Unconditional upper bound for one event, allowing for a 1/43 outage probability."""
    return ((COUNT - 1) * pair[0] + pair[1]) / COUNT


@dataclass(frozen=True)
class Limit:
    station: str
    users: frozenset
    actual: tuple
    on_time: tuple  # optimistic variant ignoring all lateness for this station


def station_limit(station, arrivals, work):
    # Earliest first start = arrival + 1 initial walk + 5 registration + 1 walk.
    # Last finish <= 234 since checkout still needs 1 walk + 5 service.
    starts = {m + 7: p for m, p in first_arrival(arrivals).items()}
    relevant = frozenset(v for v, m in arrivals.items() if m < min(arrivals.values()) + 15)
    over = excess(len(arrivals))
    return Limit(station, relevant, chances(starts, over, work, 234),
                 chances({min(starts): 1}, over, work, 234))


def limits(record):
    config = json.loads((HERE / "disruptions_v3.json").read_bytes())["reference"]
    if (config["late"] != [0.15, 5, 15] or config["overrun"] != [0.1, 1, 5]
            or config["outages"] != [1, 30, 180, 15]):
        raise ValueError("bound only applies to the A2 reference event model")
    clinic = Clinic(record)
    visitors = clinic.middle
    release = clinic.plan.arrivals
    edges = {(c["fromTaskId"], c["toTaskId"]) for c in record["request"]["input"]["payload"]["constraints"]}
    required = {}
    pet = None
    for v, middle in visitors.items():
        first, last = clinic.plan.first[v], clinic.last[v]
        if (release[v] % 60 or any(clinic.duration[clinic.group[t]] != 300
                                   or clinic.place[clinic.group[t]] != "10" for t in (first, last))
                or any((first, t) not in edges or (t, last) not in edges for t in middle)):
            raise ValueError("expected compulsory 10F desks and whole-minute appointments")
        for t in middle:
            group = clinic.group[t]
            stations = clinic.stations[group]
            if t not in clinic.plan.audit.exam_ids or len(stations) != 1:
                continue
            station = stations[0]
            if station == "801":
                other = [u for u in middle if u != t]
                if (pet or release[v] or clinic.place[group] != "15" or clinic.duration[group] != 180 * 60
                        or len(other) != 2 or any(clinic.place[clinic.group[u]] != "10"
                        or u not in clinic.plan.audit.exam_ids for u in other)
                        or sum(clinic.duration[clinic.group[u]] for u in other) != 15 * 60):
                    raise ValueError("expected one 180-minute PET package released at zero")
                pet = v
            elif clinic.plan.audit.capacity[station] == 1:
                if clinic.place[group] != "10" or clinic.duration[group] % 60:
                    raise ValueError("unsupported single-lane examination")
                arrivals, _ = required.setdefault(station, ({}, clinic.duration[group] // 60))
                if v in arrivals:
                    raise ValueError("expected one task per visitor per single-lane station")
                arrivals[v] = release[v] // 60

    if pet is None or any(pet in arrivals for arrivals, _ in required.values()):
        raise ValueError("PET workload must be independent of single-lane examinations")
    # 1 initial walk + 5 registration + 2 same-zone walks + 15 other exams + 8 to PET.
    before = combine(LATE, excess(2), int.__add__)
    pet_pair = chances({31 + delay: p for delay, p in before.items()}, OVERRUN, 180, 227)
    items = [station_limit(s, arrivals, len(arrivals) * minutes)
             for s, (arrivals, minutes) in required.items()]
    # The first station to use a lateness variable gets the tighter bound.
    items.sort(key=lambda limit: (marginal(limit.actual), limit.station))
    return Limit("801", frozenset([pet]), pet_pair, pet_pair), items


def ceiling(bounds, additions=()):
    """A dispatch-independent ceiling, conditional on this exact allocation.

    Drop a singleton constraint entirely when capacity is added there. Among retained
    stations using the same lateness draw, relax one to zero lateness. This makes all
    retained events independent conditional on the outage station and its start.
    A single outage affects at most one term, so mixing over outage times is exact.
    """
    pet, items = bounds
    users = set(pet.users)
    pairs = [pet.actual]
    for limit in items:
        if limit.station in additions:
            continue
        if users.isdisjoint(limit.users):
            pairs.append(limit.actual)
            users.update(limit.users)
        else:
            pairs.append(limit.on_time)
    if any(normal == 0 for normal, _ in pairs):
        return Fraction(0)
    return prod(normal for normal, _ in pairs) * (
        COUNT - len(pairs) + sum(down / normal for normal, down in pairs)) / COUNT


def envelopes(bounds):
    """Bound for additions to the original profile. Reductions at other stations are excluded."""
    stations = [item.station for item in bounds[1]]
    best = Fraction(0)
    for k in range(len(stations) + 1):
        # Fewer than k station constraints can be removed when additions repeat.
        best = max(best, max(ceiling(bounds, subset) for subset in combinations(stations, k)))
        yield 62 + k, best


def percent(value):
    # Round upward to avoid understating a mathematical upper bound.
    return f"{ceil(value * 1_000_000) / 10_000:.4f}%"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=HERE.parent / "backend/target/v3-batch.jsonl")
    parser.add_argument("--add", nargs="*", default=["41"])
    args = parser.parse_args()
    record = load_record(args.source)
    known = {s["checkpointId"] for s in record["request"]["input"]["payload"]["stations"]}
    if set(args.add) - known:
        parser.error("unknown station code")
    bounds = limits(record)
    for item in [bounds[0], *bounds[1]]:
        print("single necessary condition", item.station, percent(marginal(item.actual)))
    for i in range(len(args.add) + 1):
        print("allocation", 62 + i, args.add[:i], percent(ceiling(bounds, args.add[:i])))
    for slots, upper in envelopes(bounds):
        print("additions only", slots, percent(upper))

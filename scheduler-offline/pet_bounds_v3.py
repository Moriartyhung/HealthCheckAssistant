"""Capacity-independent ceilings for the A2 PET preopening experiment.

Times inside the calculation are seconds relative to the main opening. The
outage follows the main clock even if the PET appointment is brought forward.
For an independent session the appointment and outage both use its own clock.
"""
from fractions import Fraction
from functools import cache
import json

from disruptions_v3 import HERE, HORIZON
from hc23.catalog import load_catalog
from load_cases_v3 import packages
from mobility_bounds_v3 import pet_pair
from mobility_v3 import BASE, MIX
from robust_bound_v3 import DOWNS, LATE, OVERRUN, excess, marginal, percent
from scale_bounds_v3 import probability

EARLY = (0, 15, 30, 45)


def _fitting_starts(first_end, last_start, slack):
    """Count feasible PET outage starts after relaxing other queues/outages.

    The minimum trip costs the same whichever of the three exams comes first.
    If PET-first can finish by the outage start, it avoids the outage entirely.
    Otherwise, PET-last minimizes lost time by putting as much work as possible
    before the outage ends. Even a clairvoyant policy cannot do better.
    """
    if slack < 0:
        return 0
    if slack >= 900:
        return len(DOWNS)
    # Failure requires both strict inequalities: outage starts before PET-first
    # can end, and ends later than the latest permissible PET start.
    lo = max(DOWNS.start, (last_start + slack - 900) // 60 + 1)
    hi = min(DOWNS.stop - 1, (first_end - 1) // 60)
    return len(DOWNS) - max(0, hi - lo + 1)


@cache
def _level_bound(advance, deadline, level):
    same, cross = 120 + 30*level, 600 + 30*level
    normal = down = 0
    for late, p in LATE.items():
        first_start = -advance + 60*(late + 5) + same + cross
        for other, q in excess(2).items():
            last_start = first_start + 60*(15 + other) + 2*same
            for extra, r in OVERRUN.items():
                scan = 60*(180 + extra)
                slack = deadline - (last_start + scan + cross + 300)
                if slack >= 0:
                    normal += p*q*r
                    down += p*q*r * _fitting_starts(first_start + scan, last_start, slack)
    total = sum(LATE.values()) * sum(excess(2).values()) * sum(OVERRUN.values())
    return marginal((Fraction(normal, total), Fraction(down, total*len(DOWNS))))


def pet_ceiling(early_min=0, *, clock="main", level=None):
    """Exact probability of the relaxed PET necessary condition.

    'main' allows the visitor 240 + early_min minutes. 'first' and 'appointment'
    measure 240 minutes from the scheduled PET appointment. 'separate' uses a
    fresh 240-minute session with its own uniformly chosen outage among 43 sites.
    A level of None averages over the random 60/30/10 walking groups.
    """
    if type(early_min) is not int or early_min not in EARLY:
        raise ValueError("expected a PET advance of 0, 15, 30 or 45 minutes")
    if clock not in ("main", "first", "appointment", "separate") or (clock == "separate" and early_min):
        raise ValueError("unknown clock or nonzero advance for an independent session")
    if level is not None and (type(level) is not int or level not in range(len(MIX))):
        raise ValueError("unknown walk group")
    # Reuse the existing reference-model checks and the unshifted baseline.
    baseline = pet_pair(120, 600)
    if not early_min and level is None:
        return marginal(baseline)
    advance = 60*early_min
    deadline = HORIZON if clock == "main" else HORIZON - advance
    if level is not None:
        return _level_bound(advance, deadline, level)
    return sum(n*_level_bound(advance, deadline, i) for i, n in enumerate(MIX)) / sum(MIX)


@cache
def _main_workload(exams):
    """Longest non-PET package using exactly 10F and 11F, with two necessary lifts."""
    if exams not in BASE:
        raise ValueError("expected a scale-study workload")
    stations = load_catalog()
    catalog = {s.exam_code: s for s in stations}
    visitors = packages(stations, exams+201)
    options = []
    for group in visitors:
        items = [catalog[k] for k in group]
        if {s.location for s in items} == {"HC_10F", "HC_11F"} and "PET" not in group:
            if items[0].location != "HC_10F" or items[-1].location != "HC_10F":
                raise ValueError("expected registration and checkout on 10F")
            duration = sum(s.duration_sec for s in items) + 120*len(items) + 2*480
            options.append((duration, len(items), sum(s.kind == "EXAM" for s in items)))
    return max(options)


def strict_ceiling(exams, early_min=0):
    """Upper bound for all 100 done within 240 minutes of the first appointment.

    Even if all other bookings could start at main minute zero, the chosen
    visitor must complete a 10F/11F round trip. Dispatch cannot see future
    elevator shocks, so the first two actual crossings have independent draws.
    Disregard non-PET outages, queues and all 98 remaining people. Conditional
    on the two speeds, the retained delays use disjoint random variables.
    """
    if json.loads((HERE / "disruptions_v3.json").read_bytes())["reference"]["elevator"] != [0.5, 1, 5]:
        raise ValueError("expected reference elevator delays")
    pet = [pet_ceiling(early_min, clock="first", level=i) for i in range(len(MIX))]
    duration, tasks, tests = _main_workload(exams)
    other = [probability(tests, 2, (HORIZON - early_min*60 - duration - i*30*tasks)//60)
             for i in range(len(MIX))]
    weights = sum(pet[i] * other[j] * n * (m - (i == j))
                  for i, n in enumerate(MIX) for j, m in enumerate(MIX))
    return weights / (sum(MIX) * (sum(MIX)-1))


if __name__ == "__main__":
    print("advanceMin PET_mainDeadline PET_firstAppointmentDeadline", *[f"strict_{n}" for n in BASE])
    for minutes in EARLY:
        print(minutes, percent(pet_ceiling(minutes)), percent(pet_ceiling(minutes, clock="first")),
              *(percent(strict_ceiling(n, minutes)) for n in BASE))
    print("separate", percent(pet_ceiling(clock="separate")))

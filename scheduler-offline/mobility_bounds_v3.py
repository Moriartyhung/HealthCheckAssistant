"""Necessary four-hour condition from the A2 PET visitor, independent of capacity.

Relax registration to the earliest wave and ignore all queues and non-PET outages.
The one PET station is subject to a station-wide outage even with extra lanes.
"""
from fractions import Fraction
import json

from disruptions_v3 import HERE, HORIZON
from robust_bound_v3 import COUNT, DOWNS, LATE, OVERRUN, combine, excess, marginal, percent, station_limit
from mobility_v3 import MIX, cohort


def _conditional(same, cross):
    """Normal and own-outage probabilities for a fixed walking speed, in seconds.

    Registration, blood draw, ECG and checkout all take place on 10F. Every
    sequence uses three same-zone legs (including entry) and two cross-zone
    legs. PET lasts at least 180 minutes, so even its earliest finish is after
    every possible outage start. Doing both short exams before PET maximizes
    productive work that can overlap an early PET outage.
    """
    before = combine(LATE, excess(2), int.__add__)
    normal = down = 0
    for delay, p in before.items():
        # Five minutes at registration plus fifteen for the other two exams.
        start = 20 * 60 + 3 * same + cross + delay * 60
        for extra, q in OVERRUN.items():
            slack = HORIZON - start - (180 + extra) * 60 - cross - 5 * 60
            if slack < 0:
                continue
            normal += p * q
            allowed = len(DOWNS)
            if slack < 15 * 60:
                # To meet the deadline the outage must end by start + slack.
                # Round only the latest feasible *outage start* to whole minutes.
                latest = (start + slack - 15 * 60) // 60
                allowed = max(0, min(len(DOWNS), latest - DOWNS.start + 1))
            down += p * q * allowed
    total = sum(before.values()) * sum(OVERRUN.values())
    return Fraction(normal, total), Fraction(down, total * len(DOWNS))


def pet_pair(same_sec, cross_sec, mixed=True):
    """Upper bounds conditional on outage elsewhere and outage at PET, respectively.

    A random permutation of 60 standard, 30 slower and 10 slowest visitors
    gives exactly these marginal weights for this one visitor. Do not multiply
    such marginal probabilities across visitors with correlated speed draws.
    """
    if (type(same_sec) is not int or type(cross_sec) is not int or type(mixed) is not bool
            or not 0 < same_sec <= cross_sec or (mixed and same_sec % 4)):
        raise ValueError("expected whole seconds and integral walking increments")
    config = json.loads((HERE / "disruptions_v3.json").read_bytes())["reference"]
    if (config["late"] != [0.15, 5, 15] or config["overrun"] != [0.1, 1, 5]
            or config["outages"] != [1, 30, 180, 15] or COUNT != 43 or HORIZON != 14400):
        raise ValueError("expected A2 reference shocks, 43 stations and a four-hour deadline")
    if not mixed:
        return _conditional(same_sec, cross_sec)
    result = [Fraction(), Fraction()]
    for step, weight in enumerate(MIX):
        # Scale only walking. Keep the nonwalking part of cross-zone time fixed.
        extra = step * same_sec // 4
        for i, value in enumerate(_conditional(same_sec + extra, cross_sec + extra)):
            result[i] += weight * value / sum(MIX)
    return tuple(result)


def pet_bound(same_sec, cross_sec, mixed=True):
    """Exact marginal PET ceiling, with one station chosen uniformly to close."""
    return marginal(pet_pair(same_sec, cross_sec, mixed))


def breast_and_pet_bound(clinic):
    """700/mix2 at 1/8, considering any additions except to single-lane breast US.

    Relax all breast US visitors to standard speed so PET speed is the only
    remaining random walk effect. These groups share only the station outage.
    """
    if (clinic.exams, clinic.roster) != (700, "mix2"):
        raise ValueError("expected the scale study's 700/mix2 appointments")
    pet, = [v for v, k in clinic.keys.values() if k == "PET"]
    visits = {}
    for t, (v, code) in clinic.keys.items():
        if code == "BREAST_US":
            g = clinic.group[t]
            if (clinic.stations[g] != ["121"] or clinic.place[g] != "10" or clinic.duration[g] != 900
                    or clinic.plan.arrivals[v] % 60):
                raise ValueError("unexpected breast US assumptions")
            visits[v] = clinic.plan.arrivals[v] // 60
    if pet in visits or len(visits) != 14 or clinic.audit.capacity["121"] != 1:
        raise ValueError("expected 14 distinct breast US appointments disjoint from PET")
    b0, b1 = station_limit("121", visits, 15 * len(visits)).actual
    p0, p1 = pet_pair(60, 480)
    return ((COUNT-2)*p0*b0 + p1*b0 + p0*b1)/COUNT


if __name__ == "__main__":
    from argparse import ArgumentParser
    from pathlib import Path
    from disruptions_v3 import load_record

    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, help="Include the 700/mix2 bound for this reserve-10 record")
    args = parser.parse_args()
    print("sameMin crossMin standardCeiling mixedCeiling")
    for same in (1, 2, 3):
        for cross in (8, 10, 12, 15):
            print(same, cross, *(percent(pet_bound(same * 60, cross * 60, mixed)) for mixed in (False, True)))
    if args.source:
        print("700 with one lane at 121", percent(breast_and_pet_bound(cohort(load_record(args.source), 700))))

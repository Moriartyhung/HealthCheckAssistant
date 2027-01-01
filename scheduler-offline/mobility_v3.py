"""A2 travel scenarios for the same appointments and protected capacity as the scale study."""
from copy import copy
from random import Random

from disruptions_v3 import HORIZON
from robust_v3 import Dispatch
from run_scale_v3 import additions
from scale_v3 import ScaleClinic

BASE = {632: ("original", "62"), 700: ("mix2", "70a"), 750: ("mix3", "72"),
        800: ("due175", "72+141+301+161")}
MIX = (60, 30, 10)
SAME = (1, 2, 3)
CROSS = (8, 10, 12, 15)


def cohort(record, exams):
    return ScaleClinic(record, exams, BASE[exams][0])


def profiles(visits, seed, trial, mixed):
    """0/1/2 represent an additional 0/25/50 percent of the walking component on each leg."""
    ids = sorted(visits, key=int)
    if len(ids) != sum(MIX):
        raise ValueError("expected 100 synthetic visitors")
    if not mixed:
        return dict.fromkeys(ids, 0)
    Random(f"{seed}/{trial}/mobility").shuffle(ids)
    return dict(zip(ids, [i for i, count in enumerate(MIX) for _ in range(count)], strict=True))


class Scenario:
    """Travel time has a walking component and, across zones, a fixed transfer component."""

    def __init__(self, base, same, cross, mixed, extra=()):
        if (same not in SAME or cross not in CROSS or type(mixed) is not bool or
                any(s not in base.plan.stations for s in extra)):
            raise ValueError("invalid travel scenario or additional station")
        self.clinic = c = copy(base)
        self.same, self.cross, self.mixed, self.extra = same, cross, mixed, tuple(extra)
        self.slots = additions(BASE[c.exams][1]) + self.extra
        self.name = f"{c.exams}:{same}/{cross}:{'mixed' if mixed else 'normal'}:{'+'.join(extra) or 'base'}"
        c.moves = {(a, b): 60*(same if a == b else cross) for a, b in base.moves}
        self.pet, = [v for v, k in c.keys.values() if k == "PET"]
        if c.plan.arrivals[self.pet] != 0:
            raise ValueError("expected PET in wave 1")
        # The existing independent checker selects a travel matrix by visit profile.
        self.checker = copy(base.audit)
        self.checker.travel = {(a, b, level): 15*same*(4+level) + (0 if a == b else 60*(cross-same))
                               for a, b, _ in base.audit.travel for level in range(3)}
        self.fixed = None if mixed else Dispatch(c, self.slots, protect_long=True)

    def execute(self, sample, levels):
        c = self.clinic
        extra = {v: level*self.same*15 for v, level in levels.items()}
        policy = self.fixed or Dispatch(c, self.slots, protect_long=True, walk_extra=extra)
        rows, actual = policy.execute(sample)
        return policy, rows, actual

    def audit(self, policy, rows, actual, levels):
        checker = copy(self.checker)
        checker.visits = {v: (t, a, levels[v]) for v, (t, a, _) in self.clinic.audit.visits.items()}
        return checker.check(policy.capacity, actual, rows)

    def observe(self, sample, seed, trial):
        c = self.clinic
        levels = profiles(c.plan.arrivals, seed, trial, self.mixed)
        policy, rows, events = self.execute(sample, levels)
        stats = self.audit(policy, rows, events, levels)
        late = [0, 0, 0]
        for task, station, start, end in rows:
            if end > HORIZON:
                v = c.owner[task]
                if c.last[v] == task:
                    late[levels[v]] += 1
        if sum(late) != stats["late_visits"]:
            raise ValueError("inconsistent visitor completion counts")
        pet_finish, = [end for task, _, _, end in rows if task == c.last[self.pet]]
        return (trial, stats["finish"], stats["wait"], *late, levels[self.pet], pet_finish,
                len({s for _, s, _, _ in rows}), sum(events["elevator"].values()))

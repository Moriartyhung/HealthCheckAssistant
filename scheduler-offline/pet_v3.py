"""PET early opening, separate session and speed-aware booking at 2/10 minutes."""
from collections import Counter
from copy import copy
from re import fullmatch

from check_pet_v3 import check
from disruptions_v3 import HORIZON
from mobility_v3 import Scenario, profiles
from robust_v3 import Dispatch

EARLY = (0, 15, 30, 45)
SPLIT = "split"


def partition(clinic, visitors):
    """Restrict dispatch to this session. Keep original task IDs and shock identities."""
    c = copy(clinic)
    c.plan = copy(clinic.plan)
    c.middle = {v: clinic.middle[v] for v in visitors}
    c.plan.first = {v: clinic.plan.first[v] for v in visitors}
    c.plan.arrivals = {v: clinic.plan.arrivals[v] for v in visitors}
    c.service = {v: clinic.service[v] for v in visitors}
    c.counts = Counter(clinic.group[t] for v in visitors
                       for t in [c.plan.first[v], *c.middle[v], c.last[v]])
    return c


def starters(c, order, levels, slots):
    """Reserve fast first-wave openers for the single-lane stations with 190+ minutes of work."""
    capacity = Counter(c.plan.audit.capacity) + Counter(slots)
    busy = [g for g, stations in c.stations.items()
            if sum(capacity[s] for s in stations) == 1 and c.counts[g]*c.duration[g] >= 190*60]
    candidates = {g: [v for v in order if any(c.group[t] == g for t in c.middle[v])] for g in busy}
    first = [v for v in order if any(c.duration[c.group[t]] >= 90*60 for t in c.middle[v])][:1]
    for g in sorted(busy, key=lambda k: (len(candidates[k]), k)):
        for _ in range(3 if len(busy) == 1 else 1):
            pool = [v for v in candidates[g] if v not in first]
            if pool:
                first.append(min(pool, key=levels.get))
    return first


def book(c, pet, early, rule, levels, slots=()):
    """Only the known visit content, walking group and old appointment can affect booking."""
    old = c.plan.arrivals
    if rule == "fixed":
        return {v: -60*early if v == pet else t for v, t in old.items()}
    if rule.startswith("blind-"):
        levels = dict.fromkeys(old, 0)
        rule = rule[6:]
    front = rule.startswith("open-")
    if front:
        rule = rule[5:]
    people = [v for v in old if v != pet]
    score = {v: c.service[v] + (len(c.middle[v])+2)*(120 + levels[v]*30) + 480*c.crossings[v]
             for v in people}
    order = sorted(people, key=lambda v: (-score[v], old[v], v))
    initial = starters(c, order, levels, slots) if front else []
    if fullmatch(r"mix[0-9]", rule):
        short = int(rule[3:])
        rank = []
        while order:
            take = min(10-short, len(order))
            rank.extend(order[:take])
            del order[:take]
            if short:
                rank.extend(reversed(order[-short:]))
                del order[-short:]
    elif fullmatch(r"due[1-9][0-9]*", rule):
        target = int(rule[3:])*60
        rank = sorted(people, key=lambda v: (min(old[v], target-score[v]), -score[v], v))
    else:
        raise ValueError("unknown booking rule")
    if initial:
        rank = initial + [v for v in rank if v not in initial]
    times = {v: ((i + int(early == 0 and pet in old))//10)*600 for i, v in enumerate(rank)}
    return {v: -60*early if v == pet else times[v] for v in old}


class Study:
    def __init__(self, base, early, rule, extra=()):
        if early not in (*EARLY, SPLIT):
            raise ValueError("unsupported session")
        self.reference = base
        self.early = early
        self.rule = rule
        self.extra = tuple(extra)
        scenario = Scenario(base, 2, 10, True, self.extra)
        self.slots = scenario.slots
        self.pet = scenario.pet
        self.main, self.solo = scenario.clinic, None
        if early == SPLIT:
            self.solo = partition(self.main, [self.pet])
            self.main = partition(self.main, [v for v in self.main.middle if v != self.pet])

    def schedule(self, sample, levels):
        c = copy(self.main)
        c.plan = copy(self.main.plan)
        c.plan.arrivals = book(c, self.pet, 0 if self.solo else self.early, self.rule, levels, self.slots)
        policy = Dispatch(c, self.slots, protect_long=True,
                          walk_extra={v: levels[v]*30 for v in c.middle})
        rows, events = policy.execute(sample)
        return c.plan.arrivals, policy, rows, events

    def observe(self, cfg, seed, trial):
        base, pet = self.reference, self.pet
        levels = profiles(base.plan.arrivals, seed, trial, True)
        sample = base.sample(cfg, seed, trial)
        arrivals, policy, rows, events = self.schedule(sample, levels)
        batches = Counter(t for v, t in arrivals.items() if v != pet)
        if (len(batches) != 10 or sum(batches.values()) != 99 or max(batches.values()) > 10
                or set(batches) != set(range(0, 6000, 600)) or Counter(arrivals.values())[0] > 10):
            raise ValueError("invalid main waves")
        metrics = check(base, arrivals, levels, policy.capacity, events, rows)
        other = max(e for t, _, _, e in rows if base.owner[t] != pet)
        wait = metrics["wait"]
        if self.solo:
            # A different session reuses the staff and equipment. Retain visit
            # draws, but give that session its own independent station outage.
            separate = dict(sample, outages=base.sample(cfg, f"{seed}/separate", trial)["outages"])
            solo = Dispatch(self.solo, self.slots, protect_long=True, walk_extra={pet: 30*levels[pet]})
            solo_rows, actual = solo.execute(separate)
            result = check(base, {pet: 0}, levels, solo.capacity, actual, solo_rows)
            wait += result["wait"]
            pet_end = result["finish"]
            rows.extend(solo_rows)
            total = other + pet_end
        else:
            pet_end, = [e for t, _, _, e in rows if t == base.last[pet]]
            total = metrics["finish"] + 60*self.early
        if len(rows) != base.exams + 201:
            raise ValueError("missing examinations or services")
        return (trial, other, pet_end, total, wait, len({s for _, s, _, _ in rows}),
                sum(arrivals[v] != base.plan.arrivals[v] for v in arrivals if v != pet), levels[pet])

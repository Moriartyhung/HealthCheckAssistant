"""Expand the A2 synthetic packages and retain appointment waves, candidates and shock identities."""
from collections import Counter, defaultdict
from re import fullmatch
from types import SimpleNamespace

from catalog_cases_v3 import make_request
from check_robust_v3 import RobustChecker
from disruptions_v3 import HORIZON, Plan
from hc23.catalog import load_catalog
from load_cases_v3 import packages
from robust_v3 import Clinic, Dispatch


def starting_capacity(plan):
    caps = plan.audit.capacity.copy()
    for s in ("41", "181"):
        caps[s] += 1
    for s in ("311", "402"):
        caps[s] -= 1
    return caps


def visit_score(group, catalogue):
    zones = {catalogue[k].location for k in group}
    work = sum(catalogue[k].duration_sec + 60 for k in group)
    return work + (420 * len(zones) if len(zones) > 1 else 0)


def appointment_times(plan, groups, stations, roster):
    if roster == "original":
        return plan.arrivals.copy()
    catalogue = {s.exam_code: s for s in stations}
    visitors = list(plan.arrivals)
    scores = [visit_score(g, catalogue) for g in groups]
    by_length = sorted(range(len(groups)), key=lambda i: (-scores[i], plan.arrivals[visitors[i]], i))
    if roster == "long-first":
        rank = by_length
    elif fullmatch(r"mix[1-9]", roster):
        pairs = int(roster[3:])
        rank = []
        for _ in range(10):
            rank.extend(by_length[:10-pairs])
            rank.extend(by_length[-pairs:])
            by_length = by_length[10-pairs:-pairs]
    elif match := fullmatch(r"due([1-9][0-9]*)(?:-early([1-9][0-9]*)x([1-9][0-9]*))?", roster):
        # Soft priority only. All ten waves still have exactly ten appointments.
        cap = int(match[1]) * 60
        count, step = int(match[2] or 0), int(match[3] or 1)
        if count > len(groups) or (count-1)*step >= len(groups):
            raise ValueError("early appointments exceed the roster")
        # Stagger checkout demand by moving a few shortest visits into early waves.
        early = [by_length.pop() for _ in range(count)]
        rank = sorted(by_length, key=lambda i: (min(plan.arrivals[visitors[i]], cap - scores[i]), -scores[i], i))
        for j, i in enumerate(early):
            rank.insert(j*step, i)
    else:
        raise ValueError("unknown roster")
    times = {visitors[i]: j // 10 * 600 for j, i in enumerate(rank)}
    return {v: times[v] for v in visitors}


def task_keys(p):
    codes = {x["examDefId"]: x["examCode"] for x in p["exams"]}
    return {t["taskId"]: (t["visitId"], codes[t["examDefId"]]) for t in p["tasks"]
            if t["selectionDecision"] == "SELECTED"}


class ScaleClinic(Clinic):
    """Build a dispatch input directly from demand; no solver response is assumed."""

    def __init__(self, record, exams, roster="original"):
        if type(exams) is not int or exams < 632:
            raise ValueError("expected at least 632 pure exams")
        base = Plan(record)
        self.exams = exams
        self.roster = roster
        self.source = base.fingerprint
        stations = load_catalog()
        groups = packages(stations, exams + 201)
        if list(base.arrivals) != [str(1000 + i) for i in range(100)]:
            raise ValueError("expected original synthetic visitor order")
        arrivals = appointment_times(base, groups, stations, roster)
        if Counter(arrivals.values()) != {i * 600: 10 for i in range(10)}:
            raise ValueError("appointment waves changed")
        request = make_request(f"scale-{exams}-{roster}", stations, groups, horizon=HORIZON,
                               arrivals=list(arrivals.values()), capacities=starting_capacity(base),
                               same_sec=60, cross_sec=480)
        p = request["input"]["payload"]
        self.audit = RobustChecker({"request": request})
        original = task_keys(record["request"]["input"]["payload"])
        self.keys = task_keys(p)
        inverse = {pair: task for task, pair in self.keys.items()}
        if (len(inverse) != exams + 201 or len(self.audit.exams) != exams
                or not set(original.values()).issubset(inverse)
                or len({code for _, code in inverse}) != 28
                or set(self.audit.capacity) != set(base.stations)):
            raise ValueError("inconsistent workload or missing appointment items")
        # Keep the original route as tie-breaker; append new items before checkout.
        remap = {old: inverse[pair] for old, pair in original.items()}
        added = defaultdict(list)
        for task in self.keys.keys() - set(remap.values()):
            added[self.keys[task][0]].append(task)
        routes = {}
        for v, (_, path) in base.audit.routes.items():
            prior = [remap[row[0]] for row in path]
            routes[v] = prior[:-1] + sorted(added[v], key=int) + prior[-1:]
        extra = sorted(self.keys.keys() - set(remap.values()), key=int)
        self.plan = SimpleNamespace(
            arrivals=arrivals, first={v: ts[0] for v, ts in routes.items()},
            stations=base.stations, audit=SimpleNamespace(capacity=self.audit.capacity, exam_ids=self.audit.exams),
            exams=[remap[t] for t in base.exams] + extra,
            floors=[remap[t] for t in base.floors], uncertain=[remap[t] for t in base.uncertain])
        self._compile(p, routes)
        self.additional_legs = [remap[t] for t in sorted(original.keys() - set(base.floors), key=int)] + extra
        self.candidate_count = len(p["candidates"])

    def policy(self, additions=()):
        return Dispatch(self, additions, protect_long=True)

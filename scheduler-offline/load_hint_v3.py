"""Offline initial schedule for the A2 fixture. Never restrict CP-SAT to these choices."""
from bisect import insort
from collections import defaultdict
from random import Random

from catalog_cases_v3 import FIRST, LAST
from hc23.greedy import check_rows
from hc23.instance import from_payload


class LoadHint:
    """Insert a visit at a time, trying all orders of its middle tasks in the remaining calendar."""

    def __init__(self, payload):
        self.inst = from_payload(payload)
        exams = {e["examDefId"]: e["examCode"] for e in payload["exams"]}
        self.tasks = {}
        self.middle = []
        self.stations = {}
        self.location = {}
        self.duration = {}
        self.travel = {(e["fromLocationId"], e["toLocationId"]): e["selectedSec"]
                       for e in payload["travelEdges"]}
        for i, visit in enumerate(self.inst.visits.values()):
            group = []
            for task_id in visit.tasks:
                task = self.inst.tasks[task_id]
                code = exams[task.exam_def_id]
                self.tasks[i, code] = task
                if code not in (FIRST, LAST):
                    group.append(code)
                self.stations[code] = [c.checkpoint_id for c in task.cands]
                self.duration[code] = task.cands[0].duration
                self.location[code] = task.cands[0].location_id
            self.middle.append(group)
        self.costs = []
        for group in self.middle:
            codes = [FIRST, *group, LAST]
            places = {self.location[k] for k in codes}
            # Uniform travel only in this fixture. This estimate only ranks visitors.
            self.costs.append(sum(self.duration[k] for k in codes)
                              + max(self.travel.values()) * len(places) * (len(places) > 1))

    def order(self, seed, noise=160, slack=10):
        rng = Random(seed)
        seq = sorted(range(len(self.middle)), key=lambda i: -self.costs[i] - rng.random() * noise * 60)
        ordered = []
        for i in seq:
            left = self.inst.horizon - slack * 60 - self.costs[i]
            pos = len(self.stations[FIRST]) * (left // self.duration[FIRST] + 1) - 1
            ordered.insert(max(0, pos), i)
        return ordered

    def place(self, booked, code, start):
        duration = self.duration[code]
        best = None
        for station in self.stations[code]:
            t = start
            for begin, end in booked[station]:
                if t + duration <= begin:
                    break
                t = max(t, end)
            if best is None or t + duration < best[0]:
                best = t + duration, station
        return best

    def route(self, booked, i, slot):
        middle = self.middle[i]
        start, station = slot
        # For each visited subset and final location, earlier completion dominates later completion.
        dp = [{} for _ in range(1 << len(middle))]
        dp[0][self.location[FIRST]] = start, [(FIRST, start, station)]
        for mask, ends in enumerate(dp):
            for j, code in enumerate(middle):
                if mask >> j & 1:
                    continue
                dest = self.location[code]
                release, path = min((t + self.travel[loc, dest], path) for loc, (t, path) in ends.items())
                end, station = self.place(booked, code, release)
                nxt = dp[mask | (1 << j)]
                if dest not in nxt or end < nxt[dest][0]:
                    nxt[dest] = end, path + [(code, end, station)]
        return min((t + self.travel[loc, self.location[LAST]], path)
                   for loc, (t, path) in dp[-1].items())

    def initial_slots(self, order, rng, attempts):
        """Spread projected finishes over the available checkout slots before packing the middle."""
        first, last = len(self.stations[FIRST]), len(self.stations[LAST])
        n = len(order)
        # A target six minutes inside the horizon leaves some room for contention.
        target = self.inst.horizon - 6 * 60

        def loss():
            finishes = sorted(j // first * self.duration[FIRST] + self.costs[i] for j, i in enumerate(order))
            return sum((t - target + (n - 1 - j) // last * self.duration[LAST]) ** 2
                       for j, t in enumerate(finishes))

        best = loss()
        for _ in range(attempts):
            a, b = rng.randrange(n), rng.randrange(n)
            order[a], order[b] = order[b], order[a]
            current = loss()
            if current > best:
                order[a], order[b] = order[b], order[a]
            else:
                best = current
        return {i: ((j // first + 1) * self.duration[FIRST], self.stations[FIRST][j % first])
                for j, i in enumerate(order)}

    def find(self, seed=1, rounds=12000):
        """Repair overlapping demand by reinserting small groups. Return only checked, complete hints."""
        rng = Random(seed)
        order = self.order(seed)
        slots = self.initial_slots(order, rng, 1500 if rounds else 0)
        booked = defaultdict(list)
        paths = {}

        def book(i, saved=None):
            paths[i] = self.route(booked, i, slots[i]) if saved is None else saved
            for code, end, station in paths[i][1]:
                insort(booked[station], (end - self.duration[code], end))

        def undo(i):
            for code, end, station in paths[i][1]:
                booked[station].remove((end - self.duration[code], end))

        def overdue():
            # Compare the latest arrival at checkout with its latest available service slot.
            times = sorted(((r[0], i) for i, r in paths.items()), reverse=True)
            late = {}
            for j, (t, i) in enumerate(times):
                delay = t + (1 + j // len(self.stations[LAST])) * self.duration[LAST] - self.inst.horizon
                if delay > 0:
                    late[i] = delay
            return late

        for i in order:
            book(i)
        late = overdue()
        for _ in range(rounds):
            if not late:
                break
            # Focus on avoidable waiting and visits that compete for the same stations.
            delayed = [i for i in late if paths[i][0] > slots[i][0] + self.costs[i]
                       - self.duration[FIRST] - self.duration[LAST]]
            chosen = rng.choice(delayed or list(paths))
            peers = [i for i in order if i != chosen and abs(slots[i][0] - slots[chosen][0]) < 40 * 60
                     and set(self.middle[i]).intersection(self.middle[chosen])]
            group = [chosen] + rng.sample(peers, min(rng.randrange(1, 6), len(peers)))
            saved = {i: paths[i] for i in group}
            for i in group:
                undo(i)
            swap = rng.random() < 0.35 and len(group) > 1
            if swap:
                slots[chosen], slots[group[1]] = slots[group[1]], slots[chosen]
            for i in group:
                rng.shuffle(self.middle[i])
                book(i)
            proposed = overdue()
            if sum(proposed.values()) <= sum(late.values()):
                late = proposed
            else:
                if swap:
                    slots[chosen], slots[group[1]] = slots[group[1]], slots[chosen]
                for i in group:
                    undo(i)
                for i in group:
                    book(i, saved[i])

        if late:
            return None
        for ready, i in sorted((r[0], i) for i, r in paths.items()):
            end, station = self.place(booked, LAST, ready)
            paths[i][1].append((LAST, end, station))
            insort(booked[station], (end - self.duration[LAST], end))
        return self.rows({i: r[1] for i, r in paths.items()})

    def best_hint(self):
        # Try cheap orderings first. The search only suggests starts and routes, never locks them.
        rows = [r for seed in range(16) if (r := self.find(seed, rounds=0))]
        if rows:
            return min(rows, key=lambda plan: max(row["endSec"] for row in plan))
        return self.find()

    def rows(self, paths):
        rows = []
        for i, path in paths.items():
            for seq, (code, end, station) in enumerate(path, 1):
                task = self.tasks[i, code]
                cand = next(c for c in task.cands if c.checkpoint_id == station)
                rows.append(dict(taskId=task.task_id, visitId=task.visit_id, offeringId=cand.offering_id,
                                 runId=cand.run_id, candidateId=cand.candidate_id, locationId=cand.location_id,
                                 checkpointId=station, orderNo=str(seq), startSec=end - cand.duration, endSec=end))
        return rows if check_rows(self.inst, rows) else None

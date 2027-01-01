"""Causal dispatch of A2 visits. No change to appointments, demand or clinical precedences."""
from collections import Counter, defaultdict
from copy import copy
from heapq import heapify, heappop, heappush, heapreplace
from random import Random

from disruptions_v3 import FLOORS, HORIZON, Plan, draw, empty_events
from check_robust_v3 import RobustChecker


class Clinic:
    """Parallel stations can share one queue only when interchangeable for every relevant task."""

    def __init__(self, record):
        self.plan = Plan(record)
        self.audit = RobustChecker(record)
        routes = {vid: [step[0] for step in path] for vid, (_, path) in self.plan.audit.routes.items()}
        if any(path[0][3] != 60 for _, path in self.plan.audit.routes.values()):
            raise ValueError("expected the 10F arrival leg")
        self._compile(record["request"]["input"]["payload"], routes)

    def _compile(self, payload, routes):
        """Index all eligible candidates, including for larger rosters without a solved baseline."""
        plan = self.plan
        candidates = {}
        for c in payload["candidates"]:
            if c["earliestSec"] != plan.arrivals[c["visitId"]]:
                raise ValueError("unsupported candidate release")
            candidates.setdefault(c["taskId"], []).append(c)
        self.group, self.place, self.duration, self.stations = {}, {}, {}, {}
        self.middle, self.last = {}, {}
        self.service, self.crossings, self.owner = {}, {}, {}
        self.moves = {(e["fromLocationId"], e["toLocationId"]): e["selectedSec"] for e in payload["travelEdges"]}
        for vid, tasks in routes.items():
            self.middle[vid], self.last[vid] = tasks[1:-1], tasks[-1]
            for task in tasks:
                self.owner[task] = vid
                choices = candidates[task]
                attrs = {(c["examDefId"], c["durationSec"], c["locationId"]) for c in choices}
                if len(attrs) != 1:
                    raise ValueError("non-equivalent candidates")
                group, duration, location = attrs.pop()
                self.group[task] = group
                self.place[group], self.duration[group] = location, duration
                stations = sorted(c["checkpointId"] for c in choices)
                if self.stations.setdefault(group, stations) != stations:
                    raise ValueError("non-interchangeable parallel stations")
            self.service[vid] = sum(self.duration[self.group[t]] for t in tasks)
            zones = {self.place[self.group[t]] for t in tasks}
            self.crossings[vid] = len(zones) if len(zones) > 1 else 0
        _, _, self.burden, self.priority = self.travel_costs(dict.fromkeys(routes, 0))
        for c in payload["constraints"]:
            if c["fromTaskId"] not in plan.first.values() and c["toTaskId"] not in self.last.values():
                raise ValueError("only registration-first and checkout-last packages supported")
        if len({s for pool in self.stations.values() for s in pool}) != sum(map(len, self.stations.values())):
            raise ValueError("shared lanes across incompatible queues")
        self.counts = Counter(self.group.values())
        self.additional_legs = sorted(self.group.keys() - set(plan.floors), key=int)

    def travel_costs(self, walk_extra):
        """One walk per task, including entry. A tour starts and ends on 10F."""
        same = self.moves["10", "10"]
        cross = self.moves["10", "11"]
        if cross < same or any(t != (same if a == b else cross) for (a, b), t in self.moves.items()):
            raise ValueError("dispatch needs uniform same-zone and cross-zone travel")
        walk = {v: same + walk_extra[v] for v in self.middle}
        burden = {v: self.service[v] + (len(tasks) + 2) * walk[v] for v, tasks in self.middle.items()}
        priority = {v: t + self.crossings[v] * (cross - same) for v, t in burden.items()}
        return walk, cross - same, burden, priority

    def sample(self, config, seed, trial):
        # Retain published draws for all original legs, even if a new route avoids some of them.
        events, _ = draw(self.plan, config, seed, trial)
        rate, lo, hi = config["elevator"]
        rng = Random(f"{seed}/{trial}/new-legs")
        events["elevator"].update({t: 60 * rng.randint(lo, hi) for t in self.additional_legs
                                   if rng.random() < rate})
        return events


class Dispatch:
    """Assign the next item only after completing the current item. Times in seconds."""

    def __init__(self, clinic, additions=(), *, reductions=(), buffer=90, weight=0.32, age=0.8, front=10,
                 reserve=True, connect=8, critical=3, longer=0.15, protect_long=False, walk_extra=None):
        self.clinic = clinic
        if walk_extra is None:
            walk_extra = dict.fromkeys(clinic.middle, 0)
        if (walk_extra.keys() != clinic.middle.keys()
                or any(type(t) is not int or t < 0 for t in walk_extra.values())):
            raise ValueError("expected nonnegative extra walking seconds for every visit")
        self.walk, self.cross_delta, self.burden, self.priority = clinic.travel_costs(walk_extra)
        self.capacity = clinic.plan.audit.capacity.copy()
        if set(additions) & set(reductions) or len(reductions) > len(additions):
            raise ValueError("use disjoint station changes and keep at least 62 slots")
        for s in additions:
            self.capacity[s] += 1
        for s in reductions:
            self.capacity[s] -= 1
            if self.capacity[s] < 1:
                raise ValueError("all 43 stations must remain open")
        self.lanes = {g: [s for s in stations for _ in range(self.capacity[s])]
                      for g, stations in clinic.stations.items()}
        self.unit = {g: clinic.duration[g] / len(lanes) for g, lanes in self.lanes.items()}
        self.target = HORIZON - buffer * 60
        self.weight = weight
        self.age = age
        self.connect = connect * 60
        self.critical = critical * 60
        self.longer = longer
        # A long, single-lane exam with several bookings leaves little room to
        # recover. Give these visitors an early start and backfill 10F work
        # while the previous booking occupies the lane.
        self.long_groups = {g for g in self.lanes if protect_long and len(self.lanes[g]) == 1
                            and clinic.duration[g] >= 90 * 60 and clinic.counts[g] > 1}
        self.long_visits = {v for v, tasks in clinic.middle.items()
                            if any(clinic.group[t] in self.long_groups for t in tasks)}
        self.fast = {v for v in clinic.middle if clinic.plan.arrivals[v] + self.priority[v] >= 190 * 60}
        self.reserve = reserve
        self.urgent = {v for v in clinic.middle if clinic.plan.arrivals[v] <= 0 and self.priority[v] >= 220*60}
        # Hold a lane until the latest eligible arrival (15-minute delay plus the entry walk).
        self.guard_until = 15*60 + max((clinic.plan.arrivals[v] + self.walk[v] for v in self.urgent), default=0)
        self.opening = self.openers() if front else {}
        self.front = {v: (clinic.counts[g] * self.unit[g] - 185 * 60) * front
                      for v, g in self.opening.items()}

    def openers(self):
        """Minimize squared pressure from a late first service at single-lane bottlenecks."""
        from ortools.graph.python.linear_sum_assignment import SimpleLinearSumAssignment
        c = self.clinic
        early = [v for v, release in c.plan.arrivals.items() if release <= 1200]
        busy = [g for g in self.lanes if self.unit[g] * c.counts[g] >= 190*60]
        model = SimpleLinearSumAssignment()
        for i, v in enumerate(early):
            for j, g in enumerate(busy):
                if any(c.group[t] == g for t in c.middle[v]):
                    # Preserve the calibrated 1/8-minute costs. Add the change in
                    # travel to registration and from there to the opening exam.
                    delay = c.plan.arrivals[v] + 2 * (self.walk[v] - 60)
                    if c.place[g] != "10":
                        delay += self.cross_delta - 7 * 60
                    minutes = int(self.unit[g] * c.counts[g] / 60)
                    # Round after squaring so sub-minute changes count, but keep
                    # the original integer scale (it affects assignment tie-breaks).
                    seconds = (minutes - 180) * 60 + delay
                    model.add_arc_with_cost(i, j, (seconds**2 + 1800) // 3600)
            for j in range(len(busy), len(early)):
                model.add_arc_with_cost(i, j, 0)
        if model.solve() != model.OPTIMAL:
            raise ValueError("no opening match")
        return {v: busy[model.right_mate(i)] for i, v in enumerate(early)
                if model.right_mate(i) < len(busy)}

    def execute(self, sample):
        clinic = self.clinic
        place, duration, group = clinic.place, clinic.duration, clinic.group
        pending = {v: ts.copy() for v, ts in clinic.middle.items()}
        work = self.burden.copy()
        left = dict(clinic.counts)
        # Forecasts are nominal. True completion times live only in the event queue.
        opening = min(clinic.plan.arrivals.values())
        forecast = {g: [opening] * len(ls) for g, ls in self.lanes.items()}
        waiting = {g: [] for g in self.lanes}
        inbound = dict.fromkeys(self.lanes, 0)
        travel_until = {g: {} for g in self.lanes}
        for task in clinic.plan.first.values():
            inbound[group[task]] += 1
        guard = self.urgent.copy() if self.reserve else set()
        active = {g: [False] * len(ls) for g, ls in self.lanes.items()}
        down = {s: (a, b) for s, a, b in sample["outages"]}
        if len(down) != len(sample["outages"]):
            raise ValueError("at most one outage per station")
        # Process simultaneous releases before arrivals and station dispatch.
        finish, arrive, serve, route = range(4)
        timeline = [(clinic.plan.arrivals[v] + sample["late"].get(v, 0) + self.walk[v], arrive, t, v, 0)
                    for v, t in clinic.plan.first.items()]
        if guard:
            timeline.append((self.guard_until, serve, group[clinic.plan.first[min(guard)]], "", 0))
        heapify(timeline)
        elevator = {}
        rows = []
        while timeline:
            now, event, item, vid, lane = heappop(timeline)
            if event == finish:
                g = group[item]
                active[g][lane] = False
                forecast[g][lane] = now
                heappush(timeline, (now, serve, g, "", 0))
                if item != clinic.last[vid]:
                    heappush(timeline, (now, route, item, vid, 0))
            elif event == arrive:
                g = group[item]
                priority = work[vid]
                if item == clinic.plan.first[vid]:
                    priority = self.priority[vid] + self.front.get(vid, 0)
                else:
                    destinations = {place[group[t]] for t in pending[vid]}
                    destinations.add("10")
                    destinations.add(place[g])
                    changes = len(destinations) - 1
                    if changes and place[g] == "10":
                        changes += 1
                    priority += changes * self.cross_delta
                if vid in self.long_visits and now < 105 * 60:
                    priority += 60 * 60
                if vid in self.urgent:
                    priority += HORIZON
                heappush(waiting[g], (now*self.age - priority, now, item, vid))
                heappush(timeline, (now, serve, g, "", 0))
            elif event == serve:
                g = item
                if not waiting[g]:
                    continue
                for j, station in enumerate(self.lanes[g]):
                    if active[g][j]:
                        continue
                    off, up = down.get(station, (0, 0))
                    if off <= now < up:
                        heappush(timeline, (up, serve, g, "", 0))
                        continue
                    if (guard and j == 0 and waiting[g][0][2] in clinic.plan.first.values()
                            and waiting[g][0][3] not in guard and now < self.guard_until):
                        continue
                    _, _, task, v = heappop(waiting[g])
                    guard.discard(v)
                    active[g][j] = True
                    forecast[g][j] = now + duration[g]
                    end = now + duration[g] + sample["overrun"].get(task, 0)
                    if now < off < end:
                        end += up - off
                    rows.append((task, station, now, end))
                    heappush(timeline, (end, finish, task, v, j))
                    left[g] -= 1
                    inbound[g] -= 1
                    travel_until[g].pop(task, None)
                    work[v] -= duration[g] + self.walk[v]
                    if not waiting[g]:
                        break
            else:
                origin = place[group[item]]
                todo = pending[vid]
                if not todo:
                    task = clinic.last[vid]
                elif len(todo) == 1:
                    task = todo.pop(0)
                else:
                    best = float("inf")
                    backfill = (vid in self.long_visits and now < 90 * 60
                                and any(place[group[t]] == "10" for t in todo)
                                and any(group[t] in self.long_groups and
                                        (inbound[group[t]] or min(forecast[group[t]]) > now) for t in todo))
                    for candidate in todo:
                        g = group[candidate]
                        dest = place[g]
                        travel = self.walk[vid] + (self.cross_delta if origin != dest else 0)
                        # Estimate when a lane can accept another person, using only
                        # nominal unfinished work, current outages and people already en route.
                        times = forecast[g]
                        if down:
                            times = times.copy()
                            for j, s in enumerate(self.lanes[g]):
                                if s in down:
                                    off, up = down[s]
                                    if off <= now < up:
                                        times[j] = max(times[j], up)
                        if not inbound[g]:
                            free = min(times)
                        else:
                            times = [max(now, t) for t in times]
                            heapify(times)
                            for eta in travel_until[g].values():
                                heapreplace(times, max(times[0], eta) + duration[g])
                            free = times[0]
                        wait = max(0, free - now - travel)
                        pressure = max(0, now + self.unit[g] * left[g] - self.target)
                        score = wait - self.weight * pressure * (0.1 if vid in self.fast else 1) - duration[g] * self.longer
                        if now <= 4200 and self.unit[g]*clinic.counts[g] >= 190*60 and not inbound[g]:
                            score -= self.critical
                        if now <= 2400 and self.opening.get(vid) == g and left[g] == clinic.counts[g] and not inbound[g]:
                            score -= 3600
                        if origin != "10":
                            if origin == dest:
                                score -= 2400
                            elif dest != "10":
                                score -= self.connect
                        if backfill and dest != "10":
                            score += 45 * 60
                        if score < best:
                            best, task = score, candidate
                    todo.remove(task)
                g = group[task]
                dest = place[g]
                move = self.walk[vid] + (self.cross_delta if origin != dest else 0)
                travel_until[g][task] = now + move
                if origin != dest and origin in FLOORS and dest in FLOORS:
                    if task in sample["elevator"]:
                        elevator[task] = sample["elevator"][task]
                        move += elevator[task]
                inbound[g] += 1
                heappush(timeline, (now + move, arrive, task, vid, 0))
        return rows, dict(sample, elevator=elevator)

    def run(self, sample):
        rows, events = self.execute(sample)
        # Direct callers may supply a different walking time per visit. Keep
        # that time in travel, even when the source request had only WALK.
        audit = copy(self.clinic.audit)
        audit.visits = {v: (start, origin, self.walk[v])
                        for v, (start, origin, _) in audit.visits.items()}
        audit.travel = {(a, b, walk): walk + (self.cross_delta if a != b else 0)
                        for a, b in self.clinic.moves for walk in set(self.walk.values())}
        return audit.check(self.capacity, events, rows)


class StaticPlan:
    """Replay a fixed appointment book. Freeze every station, sequence and earliest start."""

    def __init__(self, clinic, buffered=False):
        self.clinic = clinic
        self.capacity = clinic.plan.audit.capacity
        self.plan = plan = copy(clinic.plan)
        if buffered:
            rows, events = Dispatch(clinic).execute(empty_events())
            clinic.audit.check(self.capacity, events, rows)
            routes = defaultdict(list)
            for t, s, b, e in rows:
                routes[clinic.owner[t]].append((t, s, b, e))
            plan.steps = {}
            plan.original = {}
            for path in routes.values():
                origin = "10"
                for i, (t, s, b, e) in enumerate(path):
                    dest = clinic.place[clinic.group[t]]
                    move = clinic.moves[origin, dest]
                    successor = path[i + 1][0] if i + 1 < len(path) else None
                    plan.steps[t] = (s, e-b, move, plan.arrivals[clinic.owner[t]], b, successor)
                    plan.original[t] = (b, e)
                    origin = dest
        self.floors = set()
        for task in plan.first.values():
            origin = "10"
            while task is not None:
                dest = clinic.place[clinic.group[task]]
                if dest != origin and origin in FLOORS and dest in FLOORS:
                    self.floors.add(task)
                origin = dest
                task = plan.steps[task][-1]
        rows, _ = self.execute(empty_events())
        if {t: (start, end) for t, _, start, end in rows} != plan.original:
            raise ValueError("static plan failed no-shock replay")

    def execute(self, sample):
        events = dict(sample, elevator={t: delay for t, delay in sample["elevator"].items() if t in self.floors})
        return [(t, self.plan.steps[t][0], s, e) for t, s, e in self.plan.execute(events)], events

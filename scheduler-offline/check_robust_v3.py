"""Independent audit for A2 executions with changed station choices and visit routes."""
from collections import defaultdict


# Synthetic 10F, 11F, 7F and 8F. Radiology and PET do not have confirmed floors.
_FLOORS = frozenset(("10", "11", "12", "13"))


class RobustChecker:
    """Compile constraints from the request only. The baseline solution never fixes a route."""

    def __init__(self, record):
        p = record["request"]["input"]["payload"]
        self.horizon = p["time"]["horizonSec"]
        self.capacity = {}
        for w in p["capacityWindows"]:
            station = w["checkpointId"]
            if (station in self.capacity or w["startSec"] != 0 or w["endSec"] != self.horizon
                    or w["capacity"] <= 0):
                raise ValueError("expected a constant capacity per station")
            self.capacity[station] = w["capacity"]

        self.visits = {}
        for visit in p["visits"]:
            vid, obs = visit["visitId"], visit["initialObservation"]
            if vid in self.visits or obs["atSec"] != visit["releaseSec"]:
                raise ValueError("invalid visit or release time")
            self.visits[vid] = (obs["atSec"], obs["locationId"], visit["mobilityProfile"])
        self.travel = {(e["fromLocationId"], e["toLocationId"], e["mobilityProfile"]): e["selectedSec"]
                       for e in p["travelEdges"]}

        tasks = {t["taskId"]: t for t in p["tasks"] if t["selectionDecision"] == "SELECTED"}
        if not tasks or {t["visitId"] for t in tasks.values()} != self.visits.keys():
            raise ValueError("missing or unexpected visits")
        pure = {e["examDefId"] for e in p["exams"] if e["kind"] == "EXAM"}
        self.exams = {tid for tid, t in tasks.items() if t["examDefId"] in pure}
        self.options = {tid: {} for tid in tasks}
        offers = {o["offeringId"]: o for o in p["offerings"]}
        places = {s["checkpointId"]: s["locationId"] for s in p["stations"]}
        for c in p["candidates"]:
            tid, station = c["taskId"], c["checkpointId"]
            task, offer = tasks.get(tid), offers.get(c["offeringId"])
            if (not task or not offer or station not in self.capacity or station in self.options[tid]
                    or c["resourceDemand"] != 1 or c["durationSec"] <= 0
                    or c["locationId"] != places.get(station)
                    or any(c[k] != task[k] for k in ("visitId", "examDefId"))
                    or any(c[k] != offer[k] for k in ("checkpointId", "examDefId", "durationSec", "resourceDemand"))):
                raise ValueError("inconsistent or ambiguous task candidate")
            earliest = max(c["earliestSec"], task["earliestStartSec"])
            self.options[tid][station] = c["visitId"], c["locationId"], c["durationSec"], earliest

        self.precedence = []
        for c in p["constraints"]:
            a, b = c["fromTaskId"], c["toTaskId"]
            if (a not in tasks or b not in tasks or c["type"] != "PRECEDENCE"
                    or c["fromAnchor"] != "END" or c["toAnchor"] != "START"
                    or c["maxLagSec"] is not None):
                raise ValueError("unsupported precedence constraint")
            self.precedence.append((a, b, c["minLagSec"]))

    def check(self, capacity, events, rows):
        """Audit (task, station, start, end) rows in any order, including work past closing."""
        if (capacity.keys() != self.capacity.keys()
                or any(type(capacity[s]) is not int or capacity[s] < 1 for s in self.capacity)
                or sum(capacity.values()) < sum(self.capacity.values())):
            raise ValueError("all stations must stay open and the total cannot decrease")
        late, overrun, elevator = events["late"], events["overrun"], events["elevator"]
        for delays, allowed in ((late, self.visits), (overrun, self.exams), (elevator, self.options)):
            if any(type(t) is not int or t < 0 or key not in allowed for key, t in delays.items()):
                raise ValueError("invalid delay or ineligible target")

        outages = defaultdict(list)
        for s, down, up in sorted(events["outages"]):
            if (s not in capacity or type(down) is not int or type(up) is not int
                    or not 0 <= down < up or (outages[s] and outages[s][-1][1] > down)):
                raise ValueError("invalid station outage")
            outages[s].append((down, up))

        starts, ends = {}, {}
        routes, endpoints = defaultdict(list), defaultdict(list)
        wait = 0
        for tid, s, start, end in rows:
            if (tid in starts or tid not in self.options or s not in self.options[tid]
                    or type(start) is not int or type(end) is not int or not 0 <= start < end):
                raise ValueError(f"duplicate or ineligible task, station or interval at {tid}")
            vid, place, duration, earliest = self.options[tid][s]
            paused = 0
            for down, up in outages.get(s, ()):
                if down <= start < up or down < end <= up:
                    raise ValueError(f"service boundary in outage at task {tid}")
                if start < down < end:
                    paused += up - down
            if start < earliest or end - start - paused != duration + overrun.get(tid, 0):
                raise ValueError(f"invalid start or active work at task {tid}")
            wait += paused
            starts[tid], ends[tid] = start, end
            routes[vid].append((start, end, place, tid))
            endpoints[s].append((start, 1))
            endpoints[s].append((end, -1))

        if len(starts) != len(self.options):
            raise ValueError("missing selected tasks")
        for a, b, lag in self.precedence:
            if ends[a] + lag > starts[b]:
                raise ValueError(f"precedence violation at {a} -> {b}")
        # A paused task holds its lane. Release at the exclusive end before any new start.
        for station, points in endpoints.items():
            occupied = 0
            for _, delta in sorted(points):
                occupied += delta
                if occupied > capacity[station]:
                    raise ValueError(f"capacity exceeded at station {station}")

        finish = late_visits = 0
        for vid, route in routes.items():
            prior, origin, mobility = self.visits[vid]
            prior += late.get(vid, 0)
            for start, end, place, tid in sorted(route):
                if tid in elevator and (origin == place or origin not in _FLOORS or place not in _FLOORS):
                    raise ValueError(f"unexpected elevator delay at task {tid}")
                ready = prior + self.travel[origin, place, mobility] + elevator.get(tid, 0)
                if start < ready:
                    raise ValueError(f"arrival or travel violation at task {tid}")
                wait += start - ready
                prior, origin = end, place
            finish = max(finish, prior)
            late_visits += prior > self.horizon
        return {"finish": finish, "late_visits": late_visits, "wait": wait}

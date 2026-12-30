"""Independent audit of A2 fixed-route execution, including work after closing."""
from collections import defaultdict


class Checker:
    """Compile the verified baseline once. No simulation state is reused across runs."""

    def __init__(self, record):
        payload = record["request"]["input"]["payload"]
        self.horizon = payload["time"]["horizonSec"]
        self.capacity = {}
        for w in payload["capacityWindows"]:
            station = w["checkpointId"]
            if (station in self.capacity or w["startSec"] != 0 or w["endSec"] != self.horizon
                    or w["capacity"] <= 0):
                raise ValueError("expected fixed all-session station capacity")
            self.capacity[station] = w["capacity"]

        tasks = {t["taskId"]: t for t in payload["tasks"] if t["selectionDecision"] == "SELECTED"}
        exams = {e["examDefId"] for e in payload["exams"] if e["kind"] == "EXAM"}
        self.exam_ids = {tid for tid, t in tasks.items() if t["examDefId"] in exams}
        candidates = {c["candidateId"]: c for c in payload["candidates"]}
        legs = {(e["fromLocationId"], e["toLocationId"], e["mobilityProfile"]): e["selectedSec"]
                for e in payload["travelEdges"]}
        assigned = defaultdict(list)
        for row in record["response"]["result"]["assignments"]:
            task = tasks.pop(row["taskId"], None)
            c = candidates.get(row["candidateId"])
            if (not task or not c or c["resourceDemand"] != 1 or c["checkpointId"] not in self.capacity
                    or any(c[k] != task[k] for k in ("taskId", "visitId", "examDefId"))
                    or any(c[k] != row[k] for k in ("offeringId", "visitId", "checkpointId", "locationId"))
                    or c["durationSec"] != row["endSec"] - row["startSec"]):
                raise ValueError("invalid baseline assignment")
            assigned[row["visitId"]].append((int(row["orderNo"]), c))
        if tasks:
            raise ValueError("baseline missing selected tasks")

        self.cross_zone = set()
        self.routes = {}
        for visit in payload["visits"]:
            vid = visit["visitId"]
            obs = visit["initialObservation"]
            origin = obs["locationId"]
            if vid not in assigned or obs["atSec"] != visit["releaseSec"]:
                raise ValueError("missing route or inconsistent arrival")
            route = []
            for index, (order, c) in enumerate(sorted(assigned.pop(vid), key=lambda a: a[0]), 1):
                if order != index:
                    raise ValueError("invalid visit order")
                dest = c["locationId"]
                if dest != origin:
                    self.cross_zone.add(c["taskId"])
                travel = legs[origin, dest, visit["mobilityProfile"]]
                route.append((c["taskId"], c["checkpointId"], c["durationSec"], travel, c["earliestSec"]))
                origin = dest
            self.routes[vid] = (obs["atSec"], route)
        if assigned or not self.routes:
            raise ValueError("invalid baseline visit set")

    def check(self, events, rows):
        """Verify a realized half-open interval per assigned task and return seconds and counts."""
        late, overrun, elevator = events["late"], events["overrun"], events["elevator"]
        for delays, allowed in ((late, self.routes), (overrun, self.exam_ids), (elevator, self.cross_zone)):
            if any(type(t) is not int or t < 0 or key not in allowed for key, t in delays.items()):
                raise ValueError("invalid delay or ineligible target")

        closures = defaultdict(list)
        for station, down, up in sorted(events["outages"]):
            if (station not in self.capacity or type(down) is not int or type(up) is not int
                    or not 0 <= down < up or (closures[station] and closures[station][-1][1] > down)):
                raise ValueError("invalid or overlapping station outage")
            closures[station].append((down, up))

        times = {}
        for tid, start, end in rows:
            if tid in times or type(start) is not int or type(end) is not int or not 0 <= start < end:
                raise ValueError(f"duplicate or invalid interval for task {tid}")
            times[tid] = (start, end)

        # Occupied lanes remain reserved during a pause. End events release capacity before
        # other tasks starting at that same second. Overtime uses unchanged station capacities.
        endpoints = defaultdict(list)
        finish = late_visits = wait = 0
        for vid, (arrival, route) in self.routes.items():
            prior = arrival + late.get(vid, 0)
            for tid, station, duration, travel, earliest in route:
                if tid not in times:
                    raise ValueError(f"missing task {tid}")
                start, end = times.pop(tid)
                ready = prior + travel + elevator.get(tid, 0)
                if start < ready or start < earliest:
                    raise ValueError(f"early start or route violation at task {tid}")
                paused = 0
                for down, up in closures.get(station, ()):
                    if down <= start < up or down < end <= up:
                        raise ValueError(f"service boundary during outage at task {tid}")
                    if start < down < end:
                        paused += up - down
                if end - start - paused != duration + overrun.get(tid, 0):
                    raise ValueError(f"wrong active duration at task {tid}")
                endpoints[station].append((start, 1))
                endpoints[station].append((end, -1))
                wait += start - ready + paused
                prior = end
            finish = max(finish, prior)
            late_visits += prior > self.horizon
        if times:
            raise ValueError("unexpected or excluded tasks")
        for station, points in endpoints.items():
            used = 0
            for _, change in sorted(points):
                used += change
                if used > self.capacity[station]:
                    raise ValueError(f"capacity exceeded at station {station}")
        return {"finish": finish, "late_visits": late_visits, "wait": wait}


def check(record, events, rows):
    return Checker(record).check(events, rows)

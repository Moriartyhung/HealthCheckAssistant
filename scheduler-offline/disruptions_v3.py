"""Execute the published A2 itinerary under delays. All internal times are seconds."""
from collections import Counter, defaultdict
from hashlib import sha256
from heapq import heapify, heappop, heappush, heapreplace
import json
from pathlib import Path
from random import Random

from check_disruptions_v3 import Checker

HORIZON = 240 * 60
FLOORS = {"10", "11", "12", "13"}  # Synthetic location IDs for 10F, 11F, 7F, 8F.
HERE = Path(__file__).resolve().parent


def load_record(path):
    record = None
    with path.open(encoding="utf-8-sig") as stream:
        for line in stream:
            if '"reserve-10"' not in line:
                continue
            obj = json.loads(line)
            if obj["case"] == "reserve-10":
                if record is not None:
                    raise ValueError("duplicate reserve-10 schedule")
                record = obj
    if record is None:
        raise ValueError("missing reserve-10 schedule")
    return record


def empty_events():
    return dict(late={}, overrun={}, elevator={}, outages=[])


class Plan:
    """Read just the verified reserve-10 case. Refuse a changed wave, demand or capacity."""

    def __init__(self, record):
        payload = record["request"]["input"]["payload"]
        result = record["response"]["result"]
        if (record["case"] != "reserve-10" or payload["dataClass"] != "SYNTHETIC"
                or result["resultStatus"] not in ("FEASIBLE", "OPTIMAL")
                or result["pythonCheck"]["status"] != "PASSED"):
            raise ValueError("expected a checked synthetic reserve-10 schedule")
        self.audit = Checker(record)
        self.arrivals = {v["visitId"]: v["releaseSec"] for v in payload["visits"]}
        self.stations = sorted(self.audit.capacity, key=int)
        self.exams = sorted(self.audit.exam_ids, key=int)
        config = json.loads((HERE / "batch_scenarios_v3.json").read_text(encoding="utf-8"))
        caps = config["profiles"]["reserve"]
        rows = result["assignments"]
        if (self.audit.horizon != HORIZON or len(self.stations) != 43
                or set(self.stations) != {a["checkpointId"] for a in rows}
                or sum(self.audit.capacity.values()) != 62
                or any(self.audit.capacity[s] != caps.get(s, 1) for s in self.stations)
                or Counter(self.arrivals.values()) != {600 * i: 10 for i in range(10)}
                or len(self.exams) != 632 or len(rows) != 833
                or len({t["examDefId"] for t in payload["tasks"] if t["selectionDecision"] == "SELECTED"}) != 28
                or any(e["selectedSec"] != (60 if e["fromLocationId"] == e["toLocationId"] else 480)
                       for e in payload["travelEdges"])):
            raise ValueError("different reserve-10 input")
        self.original = {r["taskId"]: (r["startSec"], r["endSec"]) for r in rows}
        self.base = self.audit.check(empty_events(), [(tid, *times) for tid, times in self.original.items()])
        if self.base["finish"] > HORIZON:
            raise ValueError("baseline runs past closing")
        for c in payload["constraints"]:
            before, after = c["fromTaskId"], c["toTaskId"]
            if (c["type"] != "PRECEDENCE" or c["fromAnchor"] != "END" or c["toAnchor"] != "START"
                    or c["minLagSec"] or c["maxLagSec"] is not None
                    or self.original[before][1] > self.original[after][0]):
                raise ValueError("unexpected constraint or invalid original order")
        location = {r["taskId"]: r["locationId"] for r in rows}
        self.first = {}
        self.steps = {}
        self.floors = []
        for vid, (_, route) in self.audit.routes.items():
            self.first[vid] = route[0][0]
            origin = "10"
            for i, (task, station, duration, move, earliest) in enumerate(route):
                dest = location[task]
                if origin != dest and {origin, dest} <= FLOORS:
                    self.floors.append(task)
                origin = dest
                successor = route[i + 1][0] if i + 1 < len(route) else None
                self.steps[task] = station, duration, move, earliest, self.original[task][0], successor
        self.floors.sort(key=int)
        self.uncertain = sorted(self.audit.cross_zone.difference(self.floors), key=int)
        snapshot = [sorted(self.arrivals.items()), sorted(self.audit.capacity.items()), sorted(self.steps.items())]
        self.fingerprint = sha256(json.dumps(snapshot, separators=(",", ":")).encode()).hexdigest()

    def execute(self, events, *, advance=False):
        """A busy lane wakes queued tasks at its next release. Only ready tasks compete.

        Prioritize original appointments, then actual readiness, then task ID. By default
        no task starts before its appointment. Optional early dispatch never advances an
        arrival or changes a route. Overtime is observed without truncating the schedule.
        """
        lanes = {s: [0] * c for s, c in self.audit.capacity.items()}
        outages = defaultdict(list)
        for station, start, end in sorted(events["outages"]):
            outages[station].append((start, end))
        overrun, elevator, late = events["overrun"], events["elevator"], events["late"]
        pending = []
        rows = []

        def ready(task, last):
            _, _, move, earliest, appointment, _ = self.steps[task]
            arrival = last + move + elevator.get(task, 0)
            tick = max(arrival, earliest) if advance else max(arrival, earliest, appointment)
            return tick, appointment, arrival, task

        for vid, task in self.first.items():
            pending.append(ready(task, self.arrivals[vid] + late.get(vid, 0)))
        heapify(pending)
        while pending:
            tick, appointment, arrival, task = heappop(pending)
            station, duration, _, _, _, successor = self.steps[task]
            free = lanes[station]
            start = max(tick, free[0])
            pauses = outages.get(station, ())
            for down, up in pauses:
                if down <= start < up:
                    start = up
            if start != tick:
                # No reservation for someone not yet ready on this lane.
                heappush(pending, (start, appointment, arrival, task))
                continue
            end = start + duration + overrun.get(task, 0)
            for down, up in pauses:
                if start < down < end:
                    end += up - down  # resume interrupted work in the same lane
            heapreplace(free, end)
            rows.append((task, start, end))
            if successor is not None:
                heappush(pending, ready(successor, end))
        return rows

    def simulate(self, events, *, advance=False):
        rows = self.execute(events, advance=advance)
        if not advance and any(start < self.original[task][0] for task, start, _ in rows):
            raise ValueError("started before the original appointment")
        return self.audit.check(events, rows)


def validate_levels(levels):
    for name, level in levels.items():
        if level.keys() != {"late", "overrun", "elevator", "outages"}:
            raise ValueError(f"{name}: expected four disruption types")
        for k in ("late", "overrun", "elevator"):
            rate, lo, hi = level[k]
            if (type(rate) not in (float, int) or not 0 <= rate <= 1 or type(lo) is not int
                    or type(hi) is not int or not 0 < lo <= hi):
                raise ValueError(f"{name}: invalid probability or delay")
        count, lo, hi, duration = level["outages"]
        if (any(type(n) is not int for n in level["outages"]) or not 0 <= count <= 43
                or not 0 <= lo <= hi < 240 or duration <= 0):
            raise ValueError(f"{name}: invalid station outage")


def draw(plan, level, seed, trial):
    """Sample per person, examination and leg. Use a separate stream for each cause."""
    def stream(key):
        return Random(f"{seed}/{trial}/{key}")

    def delays(ids, key, extra=False):
        rate, lo, hi = level[key]
        rng = stream(key + ("-other" if extra else ""))
        return {item: 60 * rng.randint(lo, hi) for item in ids if rng.random() < rate}

    rng = stream("outages")
    count, lo, hi, length = level["outages"]
    outages = []
    for station in rng.sample(plan.stations, count):
        start = rng.randint(lo, hi)
        outages.append((station, 60 * start, 60 * (start + length)))
    events = dict(late=delays(plan.arrivals, "late"), overrun=delays(plan.exams, "overrun"),
                  elevator=delays(plan.floors, "elevator"), outages=outages)
    return events, delays(plan.uncertain, "elevator", extra=True)

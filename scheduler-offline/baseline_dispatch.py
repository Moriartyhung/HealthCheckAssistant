"""Deterministic earliest-slot dispatch for validated synthetic initial-scheduling input."""

from collections import defaultdict
import json
import sys

from hc_sched.v02.validate import ValidationStatus, validate_json
from hc_sched.v02.wire import loads_strict

MAX_INPUT_BYTES = 2_000_000
BINDING_FIELDS = ("runId", "taskId", "visitId", "candidateId", "offeringId", "checkpointId", "locationId")


def earliest_slot(start, last_start, duration, demand, windows, reservations):
    # The load and capacity are constant between consecutive event times.
    events = defaultdict(lambda: [0, 0])
    for opened, closed, capacity in windows:
        events[opened][0] += capacity
        events[closed][0] -= capacity
    for reserved_start, reserved_end, reserved_demand in reservations:
        events[reserved_start][1] += reserved_demand
        events[reserved_end][1] -= reserved_demand

    capacity = load = 0
    free_since = None
    points = sorted(events)
    for left, right in zip(points, points[1:]):
        capacity_change, load_change = events[left]
        capacity += capacity_change
        load += load_change
        if right <= start or capacity - load < demand:
            free_since = None
            continue
        if free_since is None:
            free_since = max(left, start)
        if free_since > last_start:
            return None
        if right - free_since >= duration:
            return free_since
    return None


def candidate_start(candidate, route_end, location, mobility, travel, incoming, assigned, windows, reservations):
    move = travel.get((location, candidate["locationId"], mobility))
    if move is None:
        return None
    duration = candidate["durationSec"]
    start = max(candidate["earliestSec"], route_end + move)
    last_start = candidate["latestEndSec"] - duration
    for rule in incoming:
        previous = assigned[rule["fromTaskId"]]
        origin = previous["startSec" if rule["fromAnchor"] == "START" else "endSec"]
        offset = duration if rule["toAnchor"] == "END" else 0
        start = max(start, origin + rule["minLagSec"] - offset)
        if rule["maxLagSec"] is not None:
            last_start = min(last_start, origin + rule["maxLagSec"] - offset)
    return earliest_slot(start, last_start, duration, candidate["resourceDemand"], windows, reservations)


def dispatch(payload):
    """Make the next feasible dispatch, breaking simultaneous starts by arrival order."""
    visits = {row["visitId"]: row for row in payload["visits"]}
    roles = {row["examDefId"]: row["flowRole"] for row in payload["exams"]}
    travel = {(row["fromLocationId"], row["toLocationId"], row["mobilityProfile"]): row["selectedSec"]
              for row in payload["travelEdges"]}
    windows = defaultdict(list)
    for row in payload["capacityWindows"]:
        windows[row["checkpointId"]].append((row["startSec"], row["endSec"], row["capacity"]))
    candidates = defaultdict(list)
    for row in payload["candidates"]:
        candidates[row["taskId"]].append(row)
    incoming = defaultdict(list)
    for row in payload["constraints"]:
        incoming[row["toTaskId"]].append(row)

    pending = defaultdict(dict)
    omissions = []
    for task in payload["tasks"]:
        task_id, visit_id = task["taskId"], task["visitId"]
        if task["selectionDecision"] == "SELECTED":
            pending[visit_id][task_id] = roles[task["examDefId"]]
        else:
            omissions.append({"taskId": task_id, "reason": "OPTIONAL_" + task["selectionDecision"]})

    routes = defaultdict(list)
    reservations = defaultdict(list)
    assigned = {}
    while any(pending.values()):
        best = None
        for visit_id, remaining in pending.items():
            visit = visits[visit_id]
            arrival = visit["initialObservation"]
            route = routes[visit_id]
            route_end, location = ((route[-1]["endSec"], route[-1]["locationId"]) if route
                                   else (arrival["atSec"], arrival["locationId"]))
            first_pending = "FIRST" in remaining.values()
            for task_id, role in remaining.items():
                if first_pending and role != "FIRST" or role == "LAST" and len(remaining) > 1:
                    continue
                rules = incoming[task_id]
                if any(rule["fromTaskId"] not in assigned for rule in rules):
                    continue
                for candidate in candidates[task_id]:
                    station = candidate["checkpointId"]
                    start = candidate_start(candidate, route_end, location, visit["mobilityProfile"],
                                            travel, rules, assigned, windows[station], reservations[station])
                    if start is None:
                        continue
                    end = start + candidate["durationSec"]
                    rank = (start, arrival["atSec"], visit_id, end, task_id, station, candidate["candidateId"])
                    if best is None or rank < best[0]:
                        best = (rank, candidate)
        if best is None:
            break
        (start, _, visit_id, end, task_id, station, _), candidate = best
        row = {field: candidate[field] for field in BINDING_FIELDS}
        row.update(startSec=start, endSec=end, orderNo=str(len(routes[visit_id]) + 1))
        routes[visit_id].append(row)
        reservations[station].append((start, end, candidate["resourceDemand"]))
        assigned[task_id] = row
        del pending[visit_id][task_id]

    unassigned = sorted(task_id for remaining in pending.values() for task_id in remaining)
    return {
        "status": "INCOMPLETE" if unassigned else "COMPLETE",
        "assignments": [row for visit in sorted(routes) for row in routes[visit]],
        "omissions": sorted(omissions, key=lambda row: row["taskId"]),
        "unassignedTaskIds": unassigned,
    }


def main():
    raw = sys.stdin.buffer.read(MAX_INPUT_BYTES + 1)
    if len(raw) > MAX_INPUT_BYTES or validate_json(raw).status != ValidationStatus.VALID:
        sys.stdout.write(json.dumps({"status": "INPUT_REJECTED"}))
        return
    envelope = loads_strict(raw, max_bytes=MAX_INPUT_BYTES)
    result = dispatch(envelope["payload"])
    result["inputHash"] = envelope["inputHash"]
    sys.stdout.write(json.dumps(result, ensure_ascii=True))


if __name__ == "__main__":
    main()

"""Strict wire validation and preflight for the synthetic dynamic profile."""
from collections import defaultdict
from dataclasses import dataclass, field
import re

from hc_sched.v02.canonical import H
from hc_sched.v02.timebase import parse_timestamp, region_offset_sec
from hc_sched.v02.wire import loads_strict

from strategy import STRATEGIES

VERSION = "hc-scheduler-dynamic/0.1"
PROFILE = "hc-scheduler-dynamic-facts/0.1"
HASH_PROFILE = "JCS-SHA256"
# Explicit synthetic ceilings, shared with Java DynamicReplanFlow.
MAX_BYTES = 2_000_000
MAX_VISITS = 100
MAX_TASKS = 800
MAX_OFFERINGS = 500
MAX_CANDIDATES = 2_000
MAX_WALL_TIME_SEC = 30
# V2.2 runs one CP-SAT worker; the V2.3 replan (dynamic_replan_v23.py) raises this for its own calls only.
MAX_WORKERS = 1
REVISIONS = "baseline session ruleset calendar demands executions observations locks travel policy scope"
ENVELOPE = "contractVersion hashProfile correlationId snapshotId snapshotHash inputHash payload"
ID = re.compile(r"[A-Za-z0-9_.:-]{1,128}")
DIGEST = re.compile(r"[0-9a-f]{64}")
TERMINAL = {"COMPLETED", "CANCELLED", "SKIPPED"}


class ReplanError(ValueError):
    def __init__(self, code="INPUT_INVALID", reason="NOT_STARTED"):
        super().__init__(code)
        self.reason = reason


def check(condition, code="INPUT_INVALID", reason="NOT_STARTED"):
    if not condition:
        raise ReplanError(code, reason)


def shape(node, keys):
    required = set(keys.split())
    check(type(node) is dict and node.keys() <= required)
    check(required <= node.keys(), "DATA_INCOMPLETE")


def identifier(value):
    check(type(value) is str and ID.fullmatch(value))
    return value


def integer(value, low, high):
    check(type(value) is int and low <= value <= high)
    return value


def digest(value):
    check(type(value) is str and DIGEST.fullmatch(value))
    return value


def rows(node, keys, limit=2_000):
    check(type(node) is list and len(node) <= limit)
    for item in node:
        shape(item, keys)
    return node


def indexed(items, key):
    result = {}
    for item in items:
        item_id = identifier(item[key])
        check(item_id not in result)
        result[item_id] = item
    return result


def bounds(row, horizon):
    start = integer(row["startSec"], 0, horizon)
    end = integer(row["endSec"], 0, horizon)
    check(start < end)
    return start, end


def merge(windows):
    merged = []
    for start, end in sorted(windows):
        if merged and merged[-1][1] >= start:
            merged[-1] = (merged[-1][0], max(merged[-1][1], end))
        else:
            merged.append((start, end))
    return merged


def envelopes(raw):
    try:
        request = loads_strict(raw, max_bytes=MAX_BYTES)
    except ValueError as error:
        # The pinned parser can also raise Python's integer digit-limit error.
        raise ReplanError() from error
    shape(request, ENVELOPE)
    check(request["contractVersion"] == VERSION and request["hashProfile"] == HASH_PROFILE,
          "UNSUPPORTED_CONTRACT")
    identifier(request["correlationId"])
    identifier(request["snapshotId"])
    shape(request["payload"], "executionMode baseline facts effectiveOfferWindows candidates run strategy objectivePolicy")
    payload = request["payload"]
    check(payload["executionMode"] == "DYNAMIC_REPLAN", "UNSUPPORTED_CAPABILITY")
    shape(payload["baseline"], "baselineRunId baselineRevision baselineResultHash baselineKind sessionId time assignments")
    baseline = payload["baseline"]
    shape(payload["facts"], "dataClass capturedAt time replanAtSec sessionId rulesetRevision calendarRevision visits "
          "tasks observations fixedOccupancies locks offerings capacityWindows offerWindows travelEdges constraints "
          "revisionVector sources")
    facts = payload["facts"]
    check(facts["dataClass"] == "SYNTHETIC" and baseline["baselineKind"] == "SYNTHETIC_REFERENCE",
          "ACCESS_DENIED")
    check(digest(request["snapshotHash"]) == H({
        "snapshotProfile": PROFILE, "baseline": baseline, "facts": facts,
    }))
    check(digest(request["inputHash"]) == H({k: v for k, v in request.items() if k != "inputHash"}))
    check(digest(baseline["baselineResultHash"]) == H(baseline["assignments"]))
    return request


@dataclass(frozen=True)
class Problem:
    tasks: dict
    visits: dict
    offerings: dict
    capacity: dict
    visit_observations: dict
    history: dict
    fixed: dict
    candidates: dict
    edges: dict
    constraints: list
    horizon: int
    cutoff: int
    run: dict
    strategy: str
    due: dict
    baseline: dict = field(default_factory=dict)  # verified baseline slots, used only as a solver hint


def source_facts(facts, baseline, horizon, captured):
    vector = facts["revisionVector"]
    shape(vector, REVISIONS)
    for revision in vector.values():
        identifier(revision)
    check(vector["baseline"] == baseline["baselineRevision"] and
          vector["ruleset"] == facts["rulesetRevision"] and vector["calendar"] == facts["calendarRevision"],
          "STALE_SNAPSHOT")
    sources = indexed(rows(facts["sources"], "kind sourceRef revision contentHash sessionId validFromSec "
                           "validUntilSec complete revocationRef"), "kind")
    check(sources.keys() == vector.keys(), "DATA_INCOMPLETE")
    for kind, source in sources.items():
        identifier(source["sourceRef"])
        identifier(source["revocationRef"])
        digest(source["contentHash"])
        check(source["sessionId"] == facts["sessionId"], "ACCESS_DENIED")
        check(source["complete"] is True, "DATA_INCOMPLETE")
        valid_from = integer(source["validFromSec"], 0, horizon)
        valid_until = integer(source["validUntilSec"], 1, horizon + 1)
        check(valid_from < valid_until)
        check(source["revision"] == vector[kind] and valid_from <= captured < valid_until, "STALE_SNAPSHOT")
    return vector


def read_tasks(facts, horizon):
    visits = indexed(rows(facts["visits"], "visitId subjectRef mobilityProfile releaseSec deadlineSec", MAX_VISITS),
                     "visitId")
    subjects = set()
    for visit in visits.values():
        subject = identifier(visit["subjectRef"])
        check(subject not in subjects)
        subjects.add(subject)
        identifier(visit["mobilityProfile"])
        check(integer(visit["releaseSec"], 0, horizon) <= integer(visit["deadlineSec"], 0, horizon))
    tasks = indexed(rows(facts["tasks"], "taskId visitId examDefId occurrenceNo status variantCode required "
                         "selectionDecision earliestSec latestEndSec", MAX_TASKS), "taskId")
    natural_keys = set()
    for task in tasks.values():
        check(identifier(task["visitId"]) in visits)
        key = task["visitId"], identifier(task["examDefId"]), integer(task["occurrenceNo"], 1, 2**31 - 1)
        check(key not in natural_keys)
        natural_keys.add(key)
        identifier(task["variantCode"])
        check(task["status"] in ("PENDING", "QUEUED", "IN_PROGRESS", *TERMINAL), "UNSUPPORTED_CAPABILITY")
        check(task["status"] != "QUEUED", "POLICY_UNRESOLVED")
        check(type(task["required"]) is bool and task["selectionDecision"] in ("SELECTED", "NOT_SELECTED"))
        check(task["selectionDecision"] == "SELECTED" or
              (not task["required"] and task["status"] in ("PENDING", "CANCELLED", "SKIPPED")))
        check(integer(task["earliestSec"], 0, horizon) <= integer(task["latestEndSec"], 0, horizon))
    return visits, tasks


def resources(facts, horizon):
    offerings = indexed(rows(facts["offerings"], "offeringId examDefId checkpointId locationId durationSec resourceDemand",
                             MAX_OFFERINGS), "offeringId")
    station_locations = {}
    for offer in offerings.values():
        identifier(offer["examDefId"])
        station = identifier(offer["checkpointId"])
        location = identifier(offer["locationId"])
        check(station_locations.setdefault(station, location) == location)
        integer(offer["durationSec"], 1, horizon)
        integer(offer["resourceDemand"], 1, 10_000)
    capacity = defaultdict(list)
    for row in rows(facts["capacityWindows"], "checkpointId startSec endSec capacity"):
        station = identifier(row["checkpointId"])
        check(station in station_locations)
        capacity[station].append((*bounds(row, horizon), integer(row["capacity"], 1, 10_000)))
    for segments in capacity.values():
        segments.sort()
        check(all(first[1] <= second[0] for first, second in zip(segments, segments[1:])))
    raw_windows = defaultdict(list)
    for row in rows(facts["offerWindows"], "offeringId startSec endSec"):
        offer = identifier(row["offeringId"])
        check(offer in offerings)
        check(offerings[offer]["checkpointId"] in capacity, "DATA_INCOMPLETE")
        raw_windows[offer].append(bounds(row, horizon))
    windows = {}
    for offer_id, spans in raw_windows.items():
        opened = merge([(start, end) for start, end, _ in capacity[offerings[offer_id]["checkpointId"]]])
        windows[offer_id] = [(max(start, cp_start), min(end, cp_end))
                             for start, end in merge(spans) for cp_start, cp_end in opened
                             if max(start, cp_start) < min(end, cp_end)]
    return offerings, capacity, windows


def slots(items, tasks, offerings, horizon):
    for task_id, slot in items.items():
        offer = offerings.get(identifier(slot["offeringId"]))
        check(task_id in tasks and offer is not None and offer["examDefId"] == tasks[task_id]["examDefId"])
        bounds(slot, horizon)


def observations(facts, visits, tasks, offerings, cutoff, horizon):
    raw = facts["observations"]
    shape(raw, "visits tasks")
    visit_obs = indexed(rows(raw["visits"], "visitId locationId observedAtSec availableAtSec", MAX_VISITS), "visitId")
    for visit_id, obs in visit_obs.items():
        check(visit_id in visits)
        check(all(obs[field] is not None for field in ("locationId", "observedAtSec", "availableAtSec")),
              "DATA_INCOMPLETE")
        identifier(obs["locationId"])
        observed = integer(obs["observedAtSec"], 0, cutoff)
        integer(obs["availableAtSec"], observed, horizon)
    history = indexed(rows(raw["tasks"], "taskId attemptId observedAtSec actualStartSec actualEndSec expectedEndSec "
                           "offeringId reason", MAX_TASKS), "taskId")
    attempts = set()
    for task_id, obs in history.items():
        check(task_id in tasks and tasks[task_id]["status"] != "PENDING")
        attempt = obs["attemptId"]
        if attempt is not None:
            identifier(attempt)
            check(attempt not in attempts)
            attempts.add(attempt)
        observed = integer(obs["observedAtSec"], 0, cutoff)
        start, end, expected = (obs[field] for field in ("actualStartSec", "actualEndSec", "expectedEndSec"))
        if start is not None:
            integer(start, 0, observed)
        if end is not None:
            integer(end, 0 if start is None else start + 1, observed)
        if expected is not None:
            integer(expected, observed + 1, horizon)
        if obs["offeringId"] is not None:
            offer = offerings.get(identifier(obs["offeringId"]))
            check(offer is not None and offer["examDefId"] == tasks[task_id]["examDefId"])
        status = tasks[task_id]["status"]
        if status == "IN_PROGRESS":
            check(attempt is not None and start is not None and expected is not None
                  and obs["offeringId"] is not None, "DATA_INCOMPLETE")
            check(expected > cutoff, "STALE_SNAPSHOT")
            check(end is None)
        elif status == "COMPLETED":
            check(end is not None, "DATA_INCOMPLETE")
            check(expected is None)
        else:
            check(obs["reason"] is not None, "DATA_INCOMPLETE")
            identifier(obs["reason"])
            # An execution with an unresolved stop/continuation cannot be discarded.
            check(expected is None and (start is None or end is not None), "FIXED_ASSIGNMENT_CONFLICT")
    for task_id, task in tasks.items():
        if task["status"] != "PENDING":
            check(task_id in history, "DATA_INCOMPLETE")
    return visit_obs, history


def fixed_slots(facts, baseline, tasks, offerings, windows, history, cutoff, horizon, revision):
    fixed = indexed(rows(facts["fixedOccupancies"], "taskId offeringId startSec endSec lockKind", MAX_TASKS), "taskId")
    slots(fixed, tasks, offerings, horizon)
    locks = indexed(rows(facts["locks"], "taskId baselineRunId offeringId startSec endSec lockRevision "
                         "validFromSec validUntilSec", MAX_TASKS), "taskId")
    slots(locks, tasks, offerings, horizon)
    for task_id, lock in locks.items():
        check(lock["baselineRunId"] == baseline["baselineRunId"])
        check(lock["lockRevision"] == revision, "STALE_SNAPSHOT")
        valid_from = integer(lock["validFromSec"], 0, horizon)
        valid_until = integer(lock["validUntilSec"], 1, horizon + 1)
        check(valid_from < valid_until)
        check(valid_from <= cutoff < valid_until, "STALE_SNAPSHOT")
        prior = baseline["slots"].get(task_id)
        check(prior is not None and same_slot(prior, lock), "FIXED_ASSIGNMENT_CONFLICT")
    for task_id, task in tasks.items():
        status = task["status"]
        occupancy, lock, obs = fixed.get(task_id), locks.get(task_id), history.get(task_id)
        if status == "IN_PROGRESS":
            check(occupancy is not None, "DATA_INCOMPLETE")
            check(occupancy["lockKind"] == "ACTUAL" and occupancy["offeringId"] == obs["offeringId"] and
                  occupancy["startSec"] == obs["actualStartSec"] and occupancy["endSec"] == obs["expectedEndSec"],
                  "FIXED_ASSIGNMENT_CONFLICT")
            if lock is not None:
                check(same_slot(occupancy, lock), "FIXED_ASSIGNMENT_CONFLICT")
        elif status == "PENDING" and lock is not None:
            check(task["selectionDecision"] == "SELECTED", "FIXED_ASSIGNMENT_CONFLICT")
            check(occupancy is not None, "DATA_INCOMPLETE")
            check(occupancy["lockKind"] == "MANUAL" and same_slot(occupancy, lock) and
                  occupancy["startSec"] >= cutoff, "FIXED_ASSIGNMENT_CONFLICT")
            check(occupancy["endSec"] - occupancy["startSec"] == offerings[lock["offeringId"]]["durationSec"],
                  "FIXED_ASSIGNMENT_CONFLICT")
        else:
            check(occupancy is None, "FIXED_ASSIGNMENT_CONFLICT")
            if lock is not None:
                check(status == "COMPLETED" and lock["offeringId"] == obs["offeringId"] and
                      lock["startSec"] == obs["actualStartSec"] and lock["endSec"] == obs["actualEndSec"],
                      "FIXED_ASSIGNMENT_CONFLICT")
        if occupancy is not None:
            check(any(start <= max(cutoff, occupancy["startSec"]) and occupancy["endSec"] <= end
                      for start, end in windows.get(occupancy["offeringId"], ())), "FIXED_ASSIGNMENT_CONFLICT")
    return fixed


def same_slot(left, right):
    return all(left[key] == right[key] for key in ("offeringId", "startSec", "endSec"))


def capacity_segments(capacity, station, cutoff, horizon):
    cursor = cutoff
    for start, end, amount in capacity.get(station, ()):
        if end <= cutoff:
            continue
        if cursor < start:
            yield cursor, start, 0
        yield max(cutoff, start), end, amount
        cursor = end
    if cursor < horizon:
        yield cursor, horizon, 0


def fixed_capacity(fixed, offerings, capacity, cutoff, horizon):
    by_station = defaultdict(list)
    for row in fixed.values():
        offer = offerings[row["offeringId"]]
        by_station[offer["checkpointId"]].append((max(cutoff, row["startSec"]), row["endSec"],
                                                  offer["resourceDemand"]))
    for station, spans in by_station.items():
        for start, end, amount in capacity_segments(capacity, station, cutoff, horizon):
            points = {start, *(a for a, _, _ in spans if start < a < end)}
            check(all(sum(weight for a, b, weight in spans if a <= point < b) <= amount for point in points),
                  "FIXED_ASSIGNMENT_CONFLICT")


def read_constraints(facts, tasks, history, horizon):
    constraints = []
    seen = set()
    for constraint in rows(facts["constraints"], "fromTaskId toTaskId fromAnchor toAnchor minLagSec maxLagSec"):
        left, right = (identifier(constraint[key]) for key in ("fromTaskId", "toTaskId"))
        check(left in tasks and right in tasks and left != right and tasks[left]["visitId"] == tasks[right]["visitId"])
        check(all(tasks[key]["selectionDecision"] == "SELECTED" for key in (left, right)))
        low = integer(constraint["minLagSec"], 0, horizon)
        high = constraint["maxLagSec"]
        if high is not None:
            integer(high, low, horizon)
        anchors = constraint["fromAnchor"], constraint["toAnchor"]
        check(all(value in ("START", "END") for value in anchors))
        key = left, right, *anchors, low, high
        check(key not in seen)
        seen.add(key)
        if tasks[right]["status"] in ("CANCELLED", "SKIPPED"):
            continue
        check(tasks[left]["status"] not in ("CANCELLED", "SKIPPED"), "POLICY_UNRESOLVED")
        for task_id, anchor in zip((left, right), anchors, strict=True):
            if tasks[task_id]["status"] == "COMPLETED":
                check(history[task_id]["actualStartSec" if anchor == "START" else "actualEndSec"] is not None,
                      "DATA_INCOMPLETE")
        constraints.append(constraint)
    return constraints


def validate_windows_and_candidates(payload, tasks, visits, offerings, windows, fixed, cutoff, horizon):
    actual_windows = []
    for row in rows(payload["effectiveOfferWindows"], "offeringId startSec endSec"):
        actual_windows.append((identifier(row["offeringId"]), *bounds(row, horizon)))
    expected_windows = [(offer_id, start, end) for offer_id, spans in windows.items() for start, end in spans]
    check(sorted(actual_windows) == sorted(expected_windows))
    pending = {task_id: task for task_id, task in tasks.items()
               if task["status"] == "PENDING" and task["selectionDecision"] == "SELECTED" and task_id not in fixed}
    expected = set()
    for task_id, task in pending.items():
        visit = visits[task["visitId"]]
        matching = [offer for offer in offerings.values() if offer["examDefId"] == task["examDefId"]]
        check(matching, "DATA_INCOMPLETE")
        for offer in matching:
            for start, end in windows.get(offer["offeringId"], ()):
                earliest = max(start, cutoff, task["earliestSec"], visit["releaseSec"])
                latest = min(end, task["latestEndSec"], visit["deadlineSec"])
                if earliest + offer["durationSec"] <= latest:
                    expected.add((task_id, offer["offeringId"], earliest, latest))
    actual = set()
    by_task = defaultdict(list)
    candidate_rows = indexed(rows(payload["candidates"], "candidateId taskId offeringId earliestSec latestEndSec",
                                  MAX_CANDIDATES), "candidateId")
    for row in candidate_rows.values():
        key = (identifier(row["taskId"]), identifier(row["offeringId"]), integer(row["earliestSec"], 0, horizon),
               integer(row["latestEndSec"], 0, horizon))
        check(key not in actual)
        actual.add(key)
        by_task[row["taskId"]].append(row)
    check(actual == expected)
    check(by_task.keys() == pending.keys(), "INFEASIBLE", "HARD_WINDOW_EMPTY")
    return by_task


def read_edges(facts, horizon):
    edges = {}
    for edge in rows(facts["travelEdges"], "fromLocationId toLocationId mobilityProfile selectedSec", 10_000):
        key = tuple(identifier(edge[field]) for field in ("fromLocationId", "toLocationId", "mobilityProfile"))
        check(key not in edges)
        edges[key] = integer(edge["selectedSec"], 0, horizon)
    return edges


def check_fixed_relations(problem):
    fixed_routes = defaultdict(list)
    movable = defaultdict(list)
    for task_id, row in problem.fixed.items():
        fixed_routes[problem.tasks[task_id]["visitId"]].append(row)
    for task_id, choices in problem.candidates.items():
        movable[problem.tasks[task_id]["visitId"]].extend(choices)

    for visit_id, route in fixed_routes.items():
        route.sort(key=lambda row: row["startSec"])
        profile = problem.visits[visit_id]["mobilityProfile"]
        observation = problem.visit_observations.get(visit_id)
        previous_end = observation["availableAtSec"] if observation is not None else None
        previous_location = observation["locationId"] if observation is not None else None
        for row in route:
            location = problem.offerings[row["offeringId"]]["locationId"]
            if row["lockKind"] == "MANUAL":
                check(previous_end is not None and previous_end <= row["startSec"], "FIXED_ASSIGNMENT_CONFLICT")
                # If a movable service could fit, the fixed pair may not be adjacent.
                # Do not assume a triangle inequality for the directed matrix.
                could_intervene = any(
                    max(previous_end, choice["earliestSec"]) + problem.offerings[choice["offeringId"]]["durationSec"]
                    <= min(choice["latestEndSec"], row["startSec"]) for choice in movable[visit_id]
                )
                if not could_intervene:
                    edge = problem.edges.get((previous_location, location, profile))
                    check(edge is not None, "DATA_INCOMPLETE")
                    check(previous_end + edge <= row["startSec"], "FIXED_ASSIGNMENT_CONFLICT")
            previous_end = row["endSec"]
            previous_location = location

    for edge in problem.constraints:
        left, right = edge["fromTaskId"], edge["toTaskId"]
        if left in problem.candidates or right in problem.candidates:
            continue
        delta = fixed_anchor(problem, right, edge["toAnchor"]) - fixed_anchor(problem, left, edge["fromAnchor"])
        check(delta >= edge["minLagSec"] and (edge["maxLagSec"] is None or delta <= edge["maxLagSec"]),
              "FIXED_ASSIGNMENT_CONFLICT")


def fixed_anchor(problem, task_id, anchor):
    if task_id in problem.fixed:
        return problem.fixed[task_id]["startSec" if anchor == "START" else "endSec"]
    return problem.history[task_id]["actualStartSec" if anchor == "START" else "actualEndSec"]


def check_departure_observations(active_visits, in_progress_visits, visit_obs, tasks, history):
    departing = active_visits - in_progress_visits
    check(departing <= visit_obs.keys(), "DATA_INCOMPLETE")
    for task_id, row in history.items():
        task = tasks[task_id]
        visit_id = task["visitId"]
        if task["status"] == "COMPLETED" and visit_id in departing:
            check(visit_obs[visit_id]["observedAtSec"] >= row["actualEndSec"], "DATA_INCOMPLETE")


def read_problem(request):
    payload = request["payload"]
    baseline = payload["baseline"]
    facts = payload["facts"]
    shape(facts["time"], "epochAt timezoneRegion horizonSec")
    time = facts["time"]
    horizon = integer(time["horizonSec"], 1, 14_400)
    cutoff = integer(facts["replanAtSec"], 0, horizon)
    epoch = parse_timestamp(time["epochAt"])
    captured = parse_timestamp(facts["capturedAt"])
    region = time["timezoneRegion"]
    check(type(region) is str and 0 < len(region) <= 128)
    try:
        offsets_match = all(ts.offset_sec == region_offset_sec(region, ts) for ts in (epoch, captured))
    except OverflowError as error:
        raise ReplanError() from error
    check(offsets_match)
    captured_sec = epoch.seconds_until(captured)
    check(cutoff <= captured_sec <= horizon)
    session = identifier(facts["sessionId"])
    check(baseline["sessionId"] == session and baseline["time"] == time)
    identifier(baseline["baselineRunId"])
    source_facts(facts, baseline, horizon, captured_sec)
    shape(payload["run"], "runId parentRunId capabilities solverLimits")
    run = payload["run"]
    check(identifier(run["runId"]) != baseline["baselineRunId"] and run["parentRunId"] == baseline["baselineRunId"])
    check(run["capabilities"] == ["DYNAMIC_REPLAN"], "UNSUPPORTED_CAPABILITY")
    limits = run["solverLimits"]
    shape(limits, "wallTimeSec numWorkers randomSeed")
    integer(limits["wallTimeSec"], 1, MAX_WALL_TIME_SEC)
    integer(limits["numWorkers"], 1, MAX_WORKERS)
    integer(limits["randomSeed"], 0, 2**31 - 1)
    check(type(payload["strategy"]) is str and payload["strategy"] in STRATEGIES, "UNSUPPORTED_CAPABILITY")
    policy = payload["objectivePolicy"]
    shape(policy, "visitDueSec acceptFeasible")
    check(type(policy["acceptFeasible"]) is bool)
    visits, tasks = read_tasks(facts, horizon)
    offerings, capacity, windows = resources(facts, horizon)
    baseline_slots = indexed(rows(baseline["assignments"], "taskId offeringId startSec endSec", MAX_TASKS), "taskId")
    slots(baseline_slots, tasks, offerings, horizon)
    selected = {task_id for task_id, task in tasks.items() if task["selectionDecision"] == "SELECTED"}
    check(baseline_slots.keys() == selected, "DATA_INCOMPLETE")
    for row in baseline_slots.values():
        check(row["endSec"] - row["startSec"] == offerings[row["offeringId"]]["durationSec"])
    visit_obs, history = observations(facts, visits, tasks, offerings, cutoff, horizon)
    fixed = fixed_slots(facts, dict(baseline, slots=baseline_slots), tasks, offerings, windows,
                        history, cutoff, horizon, facts["revisionVector"]["locks"])
    in_progress_visits = set()
    for task_id, row in fixed.items():
        task = tasks[task_id]
        visit = visits[task["visitId"]]
        check(row["startSec"] >= max(visit["releaseSec"], task["earliestSec"]) and
              row["endSec"] <= min(visit["deadlineSec"], task["latestEndSec"]), "FIXED_ASSIGNMENT_CONFLICT")
        if row["lockKind"] == "ACTUAL":
            check(task["visitId"] not in in_progress_visits, "FIXED_ASSIGNMENT_CONFLICT")
            in_progress_visits.add(task["visitId"])
    fixed_capacity(fixed, offerings, capacity, cutoff, horizon)
    constraints = read_constraints(facts, tasks, history, horizon)
    active_visits = {tasks[task_id]["visitId"] for task_id in selected
                     if tasks[task_id]["status"] in ("PENDING", "IN_PROGRESS")}
    check_departure_observations(active_visits, in_progress_visits, visit_obs, tasks, history)
    candidates = validate_windows_and_candidates(payload, tasks, visits, offerings, windows, fixed, cutoff, horizon)
    due = policy["visitDueSec"]
    check(type(due) is dict and due.keys() <= visits.keys())
    for value in due.values():
        integer(value, 0, horizon)
    if payload["strategy"] == "MIN_TOTAL_TARDINESS":
        check(active_visits <= due.keys(), "DATA_INCOMPLETE")
    problem = Problem(tasks, visits, offerings, capacity, visit_obs, history, fixed, candidates,
                      read_edges(facts, horizon), constraints, horizon, cutoff, run, payload["strategy"], due,
                      baseline_slots)
    check_fixed_relations(problem)
    return problem

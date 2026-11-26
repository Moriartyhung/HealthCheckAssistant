"""Offline CP-SAT stdio entry point for hc-scheduler-dynamic/0.1."""
from collections import defaultdict
from dataclasses import dataclass
import json
from pathlib import Path
import sys

from ortools.sat.python import cp_model
from hc_sched.v02.canonical import CanonicalError, H
from hc_sched.v02.timebase import TimeError

if __name__ == "__main__":
    # The pinned Windows embeddable runtime omits the script directory from sys.path.
    sys.path.insert(0, str(Path(__file__).resolve().parent))

from dynamic_contract import (HASH_PROFILE, MAX_BYTES, VERSION, ReplanError, capacity_segments,
                              check, envelopes, fixed_anchor, read_problem)
from strategy import exact_max


@dataclass
class Service:
    task_id: str
    start: object
    end: object
    offers: list
    locations: dict
    duration: object
    lock_kind: str


def make_services(model, problem):
    services = {}
    resources = defaultdict(list)
    for task_id, fixed in problem.fixed.items():
        offer = problem.offerings[fixed["offeringId"]]
        occupied_from = max(problem.cutoff, fixed["startSec"])
        interval = model.new_fixed_size_interval_var(
            occupied_from, fixed["endSec"] - occupied_from, f"occupied:{task_id}")
        resources[offer["checkpointId"]].append((interval, offer["resourceDemand"]))
        services[task_id] = Service(
            task_id, fixed["startSec"], fixed["endSec"], [(None, offer, None)],
            {offer["locationId"]: model.new_constant(1)}, fixed["endSec"] - fixed["startSec"],
            fixed["lockKind"],
        )
    for task_id, rows in problem.candidates.items():
        start = model.new_int_var(problem.cutoff, problem.horizon, f"start:{task_id}")
        end = model.new_int_var(problem.cutoff, problem.horizon, f"end:{task_id}")
        choices = []
        by_location = defaultdict(list)
        for row in rows:
            offer = problem.offerings[row["offeringId"]]
            chosen = model.new_bool_var(f"choose:{row['candidateId']}")
            interval = model.new_optional_interval_var(start, offer["durationSec"], end, chosen,
                                                       f"service:{row['candidateId']}")
            resources[offer["checkpointId"]].append((interval, offer["resourceDemand"]))
            model.add(start >= row["earliestSec"]).only_enforce_if(chosen)
            model.add(end <= row["latestEndSec"]).only_enforce_if(chosen)
            by_location[offer["locationId"]].append(chosen)
            choices.append((row, offer, chosen))
        model.add_exactly_one(chosen for _, _, chosen in choices)
        locations = {}
        for location, options in by_location.items():
            present = model.new_bool_var(f"location:{task_id}:{location}")
            model.add(sum(options) == present)
            locations[location] = present
        services[task_id] = Service(task_id, start, end, choices, locations, end - start, "NONE")
    return services, resources


def add_capacity(model, problem, resources):
    for station, resource in resources.items():
        segments = list(capacity_segments(problem.capacity, station, problem.cutoff, problem.horizon))
        peak = max((amount for _, _, amount in segments), default=0)
        intervals, demands = map(list, zip(*resource, strict=True))
        for start, end, amount in segments:
            if amount < peak:
                intervals.append(model.new_fixed_size_interval_var(start, end - start, f"capacity:{station}:{start}"))
                demands.append(peak - amount)
        model.add_cumulative(intervals, demands, peak)


def add_precedence(model, problem, services):
    def anchor(task_id, kind):
        if task_id in services:
            service = services[task_id]
            return service.start if kind == "START" else service.end
        return fixed_anchor(problem, task_id, kind)

    for edge in problem.constraints:
        delta = anchor(edge["toTaskId"], edge["toAnchor"]) - anchor(edge["fromTaskId"], edge["fromAnchor"])
        model.add(delta >= edge["minLagSec"])
        if edge["maxLagSec"] is not None:
            model.add(delta <= edge["maxLagSec"])


def add_route(model, problem, visit_id, services):
    visit = problem.visits[visit_id]
    progressing = next((service for service in services if service.lock_kind == "ACTUAL"), None)
    obs = problem.visit_observations.get(visit_id)
    if progressing is not None:
        anchor = progressing.end
        pending = [service for service in services if service is not progressing]
    else:
        anchor = obs["availableAtSec"]
        pending = services
    if not pending:
        return 0, anchor

    # Node zero is a depot with a known departure point. The return arc carries no travel.
    origin = progressing.locations if progressing is not None else {obs["locationId"]: model.new_constant(1)}
    circuit = []
    travel = []
    for before_index, before in enumerate([None, *pending]):
        for after_index, after in enumerate([None, *pending]):
            if before_index == after_index:
                continue
            arc = model.new_bool_var(f"route:{visit_id}:{before_index}:{after_index}")
            circuit.append((before_index, after_index, arc))
            if after is None:
                continue
            previous_end = anchor if before is None else before.end
            left_locations = origin if before is None else before.locations
            for left, left_lit in left_locations.items():
                for right, right_lit in after.locations.items():
                    edge = problem.edges.get((left, right, visit["mobilityProfile"]))
                    check(edge is not None, "DATA_INCOMPLETE")
                    conditions = [arc, left_lit, right_lit]
                    model.add(after.start >= previous_end + edge).only_enforce_if(conditions)
                    if edge:
                        traversed = model.new_bool_var(f"travel:{visit_id}:{before_index}:{after_index}:{left}:{right}")
                        for condition in conditions:
                            model.add_implication(traversed, condition)
                        model.add(traversed >= sum(conditions) - 2)
                        travel.append(edge * traversed)
    model.add_circuit(circuit)
    finish = exact_max(model, [service.end for service in pending], problem.horizon, f"finish:{visit_id}")
    wait = model.new_int_var(0, problem.horizon, f"wait:{visit_id}")
    model.add(wait == finish - anchor - sum(service.duration for service in pending) - sum(travel))
    return wait, finish


# Large synthetic cohorts start from the previous verified plan. Smaller cases keep the original search.
WARM_START_MIN_TASKS = 250


def add_baseline_hint(model, problem, services):
    """Hint the verified baseline shifted past the replan time. A uniform shift keeps the baseline's capacity,
    precedence and route feasibility, so CP-SAT starts from a solution; constraints and objective are unchanged."""
    pending = [problem.baseline[task_id] for task_id in problem.candidates if task_id in problem.baseline]
    if len(problem.candidates) < WARM_START_MIN_TASKS or len(pending) != len(problem.candidates):
        return False
    shift = max(0, problem.cutoff - min(slot["startSec"] for slot in pending))
    for task_id in problem.candidates:
        service, slot = services[task_id], problem.baseline[task_id]
        start = slot["startSec"] + shift
        model.add_hint(service.start, start)
        model.add_hint(service.end, start + slot["endSec"] - slot["startSec"])
        for row, _, chosen in service.offers:
            model.add_hint(chosen, row["offeringId"] == slot["offeringId"])
    return True


def optimize(problem):
    model = cp_model.CpModel()
    services, resources = make_services(model, problem)
    add_baseline_hint(model, problem, services)
    add_capacity(model, problem, resources)
    add_precedence(model, problem, services)
    by_visit = defaultdict(list)
    for task_id, service in services.items():
        by_visit[problem.tasks[task_id]["visitId"]].append(service)
    waits, finishes, tardiness = [], [], []
    for visit_id, route in by_visit.items():
        wait, finish = add_route(model, problem, visit_id, route)
        waits.append(wait)
        finishes.append(finish)
        if problem.strategy == "MIN_TOTAL_TARDINESS":
            tardiness.append(exact_max(model, [0, finish - problem.due[visit_id]], problem.horizon,
                                       f"tardiness:{visit_id}"))
    if problem.strategy == "MIN_TOTAL_WAITING_TIME":
        objective = sum(waits)
    elif problem.strategy == "MIN_MAX_WAITING_TIME":
        objective = exact_max(model, waits, problem.horizon, "maximum_wait")
    elif problem.strategy == "MIN_MAKESPAN":
        objective = exact_max(model, finishes, problem.horizon, "makespan")
    else:
        objective = sum(tardiness)
    model.minimize(objective)
    solver = cp_model.CpSolver()
    limits = problem.run["solverLimits"]
    solver.parameters.max_time_in_seconds = limits["wallTimeSec"]
    solver.parameters.num_workers = limits["numWorkers"]
    solver.parameters.random_seed = limits["randomSeed"]
    status = solver.solve(model)
    if status == cp_model.INFEASIBLE:
        return "INFEASIBLE", "INFEASIBLE", "PROVEN_INFEASIBLE", []
    if status == cp_model.UNKNOWN:
        return "UNKNOWN", "UNKNOWN", "UNSPECIFIED", []
    if status == cp_model.MODEL_INVALID:
        return "SOLVER_ERROR", "MODEL_INVALID", "MODEL_REJECTED", []
    check(status in (cp_model.OPTIMAL, cp_model.FEASIBLE), "SOLVER_ERROR")
    assignments = []
    for visit_id, route in sorted(by_visit.items()):
        for order, service in enumerate(sorted(route, key=lambda item: solver.value(item.start)), 1):
            row, offer, _ = next(choice for choice in service.offers
                                 if choice[2] is None or solver.value(choice[2]))
            task = problem.tasks[service.task_id]
            assignments.append({
                "taskId": service.task_id, "visitId": visit_id, "occurrenceNo": task["occurrenceNo"],
                "candidateId": row["candidateId"] if row is not None else None,
                "offeringId": offer["offeringId"], "checkpointId": offer["checkpointId"],
                "startSec": solver.value(service.start), "endSec": solver.value(service.end),
                "orderNo": order, "lockKind": service.lock_kind,
            })
    return ("CANDIDATE_READY", solver.status_name(status),
            "PROVEN_OPTIMAL" if status == cp_model.OPTIMAL else "UNSPECIFIED", assignments)


def solve(raw: bytes) -> dict:
    result = dict.fromkeys(("correlationId", "snapshotId", "snapshotHash", "inputHash", "baseRevisionHash",
                            "baselineRunId", "baselineRevision", "runId"))
    result.update(contractVersion=VERSION, hashProfile=HASH_PROFILE, publicationStatus="NOT_PUBLISHED")
    try:
        request = envelopes(raw)
        payload = request["payload"]
        baseline = payload["baseline"]
        result.update({key: request[key] for key in ("correlationId", "snapshotId", "snapshotHash", "inputHash")})
        result.update(baselineRunId=baseline["baselineRunId"], baselineRevision=baseline["baselineRevision"])
        if isinstance(payload["run"], dict):
            result["runId"] = payload["run"].get("runId")
        if "revisionVector" in payload["facts"]:
            result["baseRevisionHash"] = H(payload["facts"]["revisionVector"])
        problem = read_problem(request)
        if problem.candidates or problem.fixed:
            outcome, status, reason, assignments = optimize(problem)
        else:
            outcome, status, reason, assignments = "NO_REMAINING_TASKS", "NOT_RUN", "NOT_STARTED", []
    except ReplanError as error:
        outcome, status, reason, assignments = str(error), "NOT_RUN", error.reason, []
    except (TimeError, CanonicalError, RecursionError):
        outcome, status, reason, assignments = "INPUT_INVALID", "NOT_RUN", "NOT_STARTED", []
    result.update(outcome=outcome, solverStatus=status, terminationReason=reason, assignments=assignments)
    return result


if __name__ == "__main__":
    reply = solve(sys.stdin.buffer.read(MAX_BYTES + 1))
    print(json.dumps(reply, ensure_ascii=True, separators=(",", ":"), allow_nan=False))

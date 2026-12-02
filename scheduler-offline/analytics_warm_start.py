"""Private offline analytics adapter for CP-SAT solution hints."""

import json
import sys

from hc_sched.v02 import canonical
from hc_sched.v02.solve import solve_bytes
from hc_sched.v02.validate import ValidationStatus, validate_json
from hc_sched.v02.wire import WireError, loads_strict
from strategy import MAX_REQUEST_BYTES, VERSION, Policy, PolicyError, fields, require

MAX_EXPERIMENT_BYTES = 2_000_000


def add_dispatch_hint(built, rows):
    by_task = {row["taskId"]: row for row in rows}
    require(len(by_task) == len(rows) and by_task.keys() == built.tasks.keys(), "HINT_COVERAGE")
    hints = {}
    routes = {}

    def hint(variable, value):
        old = hints.setdefault(variable.index, (variable, int(value)))
        require(old[1] == value, "HINT_CONFLICT")

    for task_id, task in built.tasks.items():
        row = by_task[task_id]
        candidate = row["candidateId"]
        location = row["locationId"]
        require(candidate in task.presence and location in task.location_lits, "HINT_CANDIDATE")
        start = built.scale.to_model(row["startSec"])
        end = built.scale.to_model(row["endSec"])
        hint(task.start, start)
        hint(task.end, end)
        if not isinstance(task.duration, int):
            hint(task.duration, end - start)
        for key, var in task.presence.items():
            hint(var, key == candidate)
        for key, var in task.location_lits.items():
            hint(var, key == location)
        routes.setdefault(row["visitId"], []).append((start, task_id))

    require(routes.keys() == built.route_arcs.keys(), "HINT_ROUTE")
    for visit_id, arcs in built.route_arcs.items():
        order = [None, *(task_id for _, task_id in sorted(routes[visit_id])), None]
        active = set(zip(order, order[1:]))
        require(active <= {(before, after) for before, after, _ in arcs}, "HINT_ROUTE")
        for before, after, var in arcs:
            hint(var, (before, after) in active)

    for variable, value in hints.values():
        built.model.add_hint(variable, value)


class HintedPolicy:
    def __init__(self, policy, assignments):
        self.policy = policy
        self.assignments = assignments

    def build(self, built):
        self.policy.build(built)
        add_dispatch_hint(built, self.assignments)

    def evaluate(self, env, assignments):
        return self.policy.evaluate(env, assignments)


def solve_experiment(raw):
    response = {"contractVersion": VERSION, "publishStatus": "NOT_PUBLISHED"}
    try:
        outer = loads_strict(raw, max_bytes=MAX_EXPERIMENT_BYTES)
        fields(outer, {"request", "assignments"}, "INVALID_EXPERIMENT")
        request = outer["request"]
        fields(request, {"contractVersion", "input", "policy", "requestHash"}, "INVALID_REQUEST")
        require(request["contractVersion"] == VERSION, "UNSUPPORTED_CONTRACT")
        require(request["policy"]["strategy"] in {"MIN_TOTAL_WAITING_TIME", "MIN_MAX_WAITING_TIME"},
                "UNSUPPORTED_EXPERIMENT_STRATEGY")
        request_hash = canonical.H({key: value for key, value in request.items() if key != "requestHash"})
        require(request_hash == request["requestHash"], "REQUEST_HASH_MISMATCH")
        response["requestHash"] = request_hash
        base = canonical.canonical_bytes(request["input"])
        require(len(base) <= MAX_REQUEST_BYTES and validate_json(base).status == ValidationStatus.VALID,
                "BASE_INPUT_REJECTED")
        policy = Policy.read(request["policy"], request["input"]["payload"])
        require(type(outer["assignments"]) is list, "INVALID_HINT")
        outcome = solve_bytes(base, scale_mode="none", objective_policy=HintedPolicy(policy, outer["assignments"]))
        require(outcome.exit_code == 0 and outcome.result is not None, "SOLVER_FAILED")
        response["result"] = outcome.result
    except (PolicyError, WireError, canonical.CanonicalError) as error:
        response["code"] = getattr(error, "code", str(error))
    except (ValueError, TypeError, KeyError, RecursionError):
        response["code"] = "INVALID_EXPERIMENT"
    return response


if __name__ == "__main__":
    raw = sys.stdin.buffer.read(MAX_EXPERIMENT_BYTES + 1)
    sys.stdout.write(json.dumps(solve_experiment(raw), ensure_ascii=True, allow_nan=False))

"""Versioned synthetic-only objectives over the pinned v0.2 CP-SAT model."""
from dataclasses import dataclass
import json
import sys

from hc_sched.v02 import canonical
from hc_sched.v02.solve import solve_bytes
from hc_sched.v02.validate import validate_json, ValidationStatus
from hc_sched.v02.wire import WireError, loads_strict

VERSION = "hc-scheduler-offline/0.3"
STRATEGIES = {"MIN_TOTAL_WAITING_TIME", "MIN_MAKESPAN", "MIN_MAX_WAITING_TIME", "MIN_TOTAL_TARDINESS"}
FASTING_EXAMS = {"BLOOD_DRAW", "ABDOMINAL_US", "PET", "CORONARY_CT"}
SAFE_INTEGER = 2**53 - 1
MAX_REQUEST_BYTES = 2_000_000


class PolicyError(ValueError):
    pass


def require(condition, code):
    if not condition:
        raise PolicyError(code)


def fields(value, keys, code):
    require(type(value) is dict and value.keys() == keys, code)


def seconds(value, horizon):
    return type(value) is int and 0 <= value <= horizon


@dataclass(frozen=True)
class Policy:
    strategy: str
    due: dict[str, int]
    fasting_cutoffs: dict[str, int]
    fasting_weight: int

    @classmethod
    def read(cls, raw, payload):
        fields(raw, {"strategy", "visitDueSec", "fasting"}, "INVALID_POLICY")
        strategy = raw["strategy"]
        require(type(strategy) is str and strategy in STRATEGIES, "UNSUPPORTED_STRATEGY")
        horizon = payload["time"]["horizonSec"]
        selected = [task for task in payload["tasks"] if task["selectionDecision"] == "SELECTED"]
        visits = {task["visitId"] for task in selected}
        due = raw["visitDueSec"]
        require(type(due) is dict and all(visit in visits and seconds(at, horizon) for visit, at in due.items()),
                "INVALID_VISIT_DUE")
        if strategy == "MIN_TOTAL_TARDINESS":
            require(due.keys() == visits, "VISIT_DUE_MISSING")
        cutoffs = {}
        weight = 0
        fasting = raw["fasting"]
        if fasting is not None:
            fields(fasting, {"strength", "weight", "events"}, "INVALID_FASTING_POLICY")
            require(fasting["strength"] == "SOFT", "UNSUPPORTED_FASTING_POLICY")
            weight = fasting["weight"]
            require(type(weight) is int and 1 <= weight <= SAFE_INTEGER, "INVALID_FASTING_WEIGHT")
            codes = {exam["examDefId"]: exam["examCode"] for exam in payload["exams"]}
            relevant = {task["taskId"]: task["visitId"] for task in selected
                        if codes[task["examDefId"]] in FASTING_EXAMS
                        or (codes[task["examDefId"]] == "MRI" and task["variantCode"] == "ABDOMEN")}
            events = fasting["events"]
            require(type(events) is dict and events.keys() <= set(relevant.values()), "INVALID_FOOD_EVENT")
            require(events.keys() == set(relevant.values()), "FOOD_EVENT_MISSING")
            for event in events.values():
                fields(event, {"eventType", "atSec", "sourceRef"}, "INVALID_FOOD_EVENT")
                ref = event["sourceRef"]
                require(event["eventType"] == "FOOD_INTAKE" and seconds(event["atSec"], horizon)
                        and type(ref) is str and 4 < len(ref) <= 128 and ref.startswith("SYN-")
                        and all(c.isascii() and (c.isalnum() or c in "-_") for c in ref), "INVALID_FOOD_EVENT")
            cutoffs = {task: events[visit]["atSec"] for task, visit in relevant.items()}
        require(horizon * (max(1, len(visits)) + weight * len(cutoffs)) <= SAFE_INTEGER, "OBJECTIVE_OVERFLOW")
        return cls(strategy, due, cutoffs, weight)

    def build(self, built):
        model, horizon = built.model, built.horizon
        visits = {v.visit_id: v for v in built.env.payload.visits}
        if self.strategy == "MIN_MAKESPAN":
            primary = exact_max(model, [task.end for task in built.tasks.values()], horizon, "makespan")
        else:
            grouped = {}
            for task in built.tasks.values():
                grouped.setdefault(task.task.visit_id, []).append(task)
            contributions = []
            edges = {edge.key: edge.selected_sec for edge in built.env.payload.travel_edges}
            for visit_id, tasks in grouped.items():
                complete = exact_max(model, [task.end for task in tasks], horizon, f"complete:{visit_id}")
                if self.strategy == "MIN_TOTAL_TARDINESS":
                    term = exact_max(model, [0, complete - self.due[visit_id]], horizon, f"late:{visit_id}")
                else:
                    visit = visits[visit_id]
                    travel = route_travel(built, visit, edges)
                    term = model.new_int_var(0, horizon, f"wait:{visit_id}")
                    model.add(term == complete - visit.initial_observation.at_sec
                              - sum(task.duration for task in tasks) - travel)
                contributions.append(term)
            primary = (exact_max(model, contributions, horizon, "max_wait")
                       if self.strategy == "MIN_MAX_WAITING_TIME" else sum(contributions))
        fasting = sum(exact_max(model, [0, built.tasks[task].end - cutoff], horizon, f"food_order:{task}")
                      for task, cutoff in self.fasting_cutoffs.items())
        model.minimize(primary + self.fasting_weight * fasting)

    def evaluate(self, env, assignments):
        payload = env.payload
        routes = {}
        for row in assignments.values():
            routes.setdefault(row["visitId"], []).append(row)
        visit_by_id = {v.visit_id: v for v in payload.visits}
        edges = {edge.key: edge.selected_sec for edge in payload.travel_edges}
        waits = []
        late = []
        for visit_id, route in routes.items():
            visit = visit_by_id[visit_id]
            end = visit.initial_observation.at_sec
            loc = visit.initial_observation.location_id
            wait = 0
            for row in sorted(route, key=lambda a: a["startSec"]):
                wait += row["startSec"] - end - edges[(loc, row["locationId"], visit.mobility_profile)]
                end, loc = row["endSec"], row["locationId"]
            waits.append(wait)
            if self.strategy == "MIN_TOTAL_TARDINESS":
                late.append(max(0, end - self.due[visit_id]))
        value = {
            "MIN_TOTAL_WAITING_TIME": sum(waits), "MIN_MAX_WAITING_TIME": max(waits, default=0),
            "MIN_MAKESPAN": max((a["endSec"] for a in assignments.values()), default=0),
            "MIN_TOTAL_TARDINESS": sum(late),
        }[self.strategy]
        result = [(self.strategy, value, 1, value)]
        if self.fasting_weight:
            offset = sum(max(0, assignments[task]["endSec"] - cutoff)
                         for task, cutoff in self.fasting_cutoffs.items())
            result.append(("FASTING_PRIORITY", offset, self.fasting_weight, offset * self.fasting_weight))
        return result


def exact_max(model, terms, horizon, name):
    if len(terms) <= 1:
        return terms[0] if terms else 0
    # An explicit equality to one of the terms preserves every feasible incumbent's score.
    # This formulation avoids the lin_max cost-target rewrite in the pinned solver.
    peak = model.new_int_var(0, horizon, name)
    witnesses = [model.new_bool_var(f"{name}:at:{i}") for i in range(len(terms))]
    model.add_exactly_one(witnesses)
    for term, witness in zip(terms, witnesses, strict=True):
        model.add(peak >= term)
        model.add(peak == term).only_enforce_if(witness)
    return peak


def route_travel(built, visit, edges):
    model = built.model
    terms = []
    for before, after, arc in built.route_arcs[visit.visit_id]:
        if after is None:  # Return to the dummy node carries no travel.
            continue
        origins = (built.tasks[before].location_lits if before is not None
                   else {visit.initial_observation.location_id: model.new_constant(1)})
        destinations = built.tasks[after].location_lits
        for origin, left in origins.items():
            for destination, right in destinations.items():
                time = edges[(origin, destination, visit.mobility_profile)]
                if time:
                    active = model.new_bool_var(f"trip:{visit.visit_id}:{before}:{after}:{origin}:{destination}")
                    condition = [arc, left, right]
                    model.add_bool_and(condition).only_enforce_if(active)
                    model.add_bool_or([literal.Not() for literal in condition]).only_enforce_if(active.Not())
                    terms.append(active * time)
    return sum(terms)


def solve_request(data, *, selection_evidence=None):
    response = dict(contractVersion=VERSION, publishStatus="NOT_PUBLISHED")
    try:
        try:
            envelope = loads_strict(data, max_bytes=MAX_REQUEST_BYTES)
        except WireError:
            raise
        except ValueError as error:
            raise PolicyError("INVALID_JSON") from error
        fields(envelope, {"contractVersion", "input", "policy", "requestHash"}, "INVALID_REQUEST")
        require(envelope["contractVersion"] == VERSION, "UNSUPPORTED_CONTRACT")
        request_hash = canonical.H({k: v for k, v in envelope.items() if k != "requestHash"})
        require(envelope["requestHash"] == request_hash, "REQUEST_HASH_MISMATCH")
        response["requestHash"] = request_hash
        base = canonical.canonical_bytes(envelope["input"])
        report = validate_json(base, selection_evidence=selection_evidence)
        require(report.status == ValidationStatus.VALID, "BASE_INPUT_REJECTED")
        policy = Policy.read(envelope["policy"], envelope["input"]["payload"])
        outcome = solve_bytes(base, scale_mode="none", objective_policy=policy,
                              selection_evidence=selection_evidence)
        require(outcome.exit_code == 0 and outcome.result is not None, "SOLVER_FAILED")
        response["result"] = outcome.result
    except PolicyError as error:
        response["code"] = str(error)
    except (WireError, canonical.CanonicalError) as error:
        response["code"] = error.code
    except RecursionError:
        response["code"] = "RESOURCE_LIMIT"
    return response


if __name__ == "__main__":
    reply = solve_request(sys.stdin.buffer.read(MAX_REQUEST_BYTES + 1))
    sys.stdout.buffer.write(json.dumps(reply, ensure_ascii=False, allow_nan=False).encode("utf-8"))

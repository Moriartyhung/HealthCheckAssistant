"""Compare CP-SAT response scores with their own solution vectors on synthetic models."""
import argparse
import json
from pathlib import Path
import sys

import ortools
from ortools.sat.python import cp_model

sys.path.insert(0, str(Path(__file__).resolve().parent))
from benchmark import generate, read_json
from hc_sched.v02.model import build_model, choose_scale
from hc_sched.v02.objective import build_objective
from hc_sched.v02.validate import validate_json
from hc_sched.v02.canonical import canonical_bytes


def score(objective, values):
    # Both reproduction models use a positive unit scale and direct variable references.
    assert objective.scaling_factor == 1 and all(i >= 0 for i in objective.vars)
    return objective.offset + sum(values(i) * c for i, c in zip(objective.vars, objective.coeffs, strict=True))


class Observer(cp_model.CpSolverSolutionCallback):
    def __init__(self, model):
        super().__init__()
        self.objective = model.proto.objective
        self.count = 0
        self.mismatches = 0

    def on_solution_callback(self):
        self.count += 1
        self.mismatches += self.objective_value != score(self.objective, self.response_proto.solution.__getitem__)


def small_model():
    # Equivalent to the three-variable example in https://github.com/google/or-tools/issues/5453.
    model = cp_model.CpModel()
    a, b, peak = (model.new_int_var(0, upper, name) for name, upper in (("a", 10), ("b", 10), ("peak", 30)))
    model.add_max_equality(peak, [a, 2 * b])
    model.add(a + b <= 10)
    model.minimize(peak - a - 2 * b)
    model.add_decision_strategy([peak, a, b], cp_model.CHOOSE_FIRST, cp_model.SELECT_MAX_VALUE)
    return model


def observe(model, unit, workers, presolve, callback, reduced):
    solver = cp_model.CpSolver()
    solver.parameters.num_workers = workers
    solver.parameters.random_seed = 1
    solver.parameters.max_time_in_seconds = 5
    solver.parameters.cp_model_presolve = presolve
    if reduced:
        solver.parameters.search_branching = cp_model.FIXED_SEARCH
        solver.parameters.stop_after_first_solution = True
    observer = Observer(model) if callback else None
    status = solver.status_name(solver.solve(model, observer))
    response = solver.response_proto
    actual = score(model.proto.objective, response.solution.__getitem__) if response.solution else None
    return {
        "ortools": ortools.__version__, "case": "reduced" if reduced else "synthetic-100",
        "workers": workers, "presolve": presolve, "callback": callback, "status": status, "unit": unit,
        "reportedTicks": response.objective_value if actual is not None else None,
        "vectorTicks": actual, "boundTicks": response.best_objective_bound, "wallSec": response.wall_time,
        "deterministicTime": response.deterministic_time,
        "callbackCount": observer.count if observer else None,
        "callbackMismatches": observer.mismatches if observer else None,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--full", action="store_true", help="also run the pinned 100-person fixture")
    options = parser.parse_args()
    for presolve in (True, False):
        print(json.dumps(observe(small_model(), 1, 1, presolve, True, True)))
    if options.full:
        root = Path(__file__).resolve().parents[4]
        template = read_json(root / "shared-contract-fixtures/hc-scheduler-0.2/F01/normal.json")
        envelope = validate_json(canonical_bytes(generate(template, "normal", 100, 5))).envelope
        scale = choose_scale(envelope, "gcd")
        for workers, presolve, callback in ((1, True, False), (1, True, True), (2, True, False), (1, False, False)):
            built = build_model(envelope, cp_model, scale)
            build_objective(built)
            print(json.dumps(observe(built.model, scale.unit, workers, presolve, callback, False)))


if __name__ == "__main__":
    main()

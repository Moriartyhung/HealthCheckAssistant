"""Generate the bundled synthetic scheduler demo fixtures with the pinned R1 generator."""

import argparse
import json
from pathlib import Path
import sys


ROOT = Path(__file__).resolve().parents[1]
BACKEND = ROOT / "backend"
DESTINATION = BACKEND / "src/main/resources/scheduler-demo-fixtures"
DUE_SEC = 2700
BUDGET_SEC = 5
INTEGRATED_DUE_SEC = 7200


def fixtures():
    sys.path.insert(0, str(BACKEND / "src/test/benchmark"))
    from benchmark import INTEGRATED_SIZES, VERSION, generate, generate_integrated, read_json
    from hc_sched.v02.canonical import input_hash

    if VERSION != "SYN-BENCH-R1":
        raise ValueError(f"expected SYN-BENCH-R1, found {VERSION}")

    three_visits = read_json(BACKEND / "src/test/resources/scheduler-demo/strategy-input.json")
    three_visits["payload"]["run"]["solverLimits"]["wallTimeSec"] = BUDGET_SEC
    three_visits["inputHash"] = input_hash(three_visits)
    yield "three-visits", {"input": three_visits, "visitDueSec": {"3": 75, "4": 450, "5": 450}}

    template = read_json(ROOT / "shared-contract-fixtures/hc-scheduler-0.2/F01/normal.json")
    cohorts = [(f"cohort-{size}", "normal", size) for size in (5, 20, 50)]
    for name, scenario, size in [*cohorts, ("infeasible", "infeasible", 5),
                                 ("integrated-cohort-10", "integrated-cohort", 10)]:
        envelope = generate(template, scenario, size, BUDGET_SEC)
        due = {
            task["visitId"]: DUE_SEC
            for task in envelope["payload"]["tasks"]
            if task["selectionDecision"] == "SELECTED"
        }
        yield name, {"input": envelope, "visitDueSec": due}

    # Integrated R2 scale fixtures: five to eight required exams per visit on shared capacity.
    for size in sorted(INTEGRATED_SIZES):
        envelope = generate_integrated(template, size)
        due = {
            task["visitId"]: INTEGRATED_DUE_SEC
            for task in envelope["payload"]["tasks"]
            if task["selectionDecision"] == "SELECTED"
        }
        yield f"integrated-scale-{size:03}", {"input": envelope, "visitDueSec": due}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="compare the bundled files with regenerated fixtures")
    args = parser.parse_args()
    if not args.check:
        DESTINATION.mkdir(parents=True, exist_ok=True)

    mismatches = []
    for name, fixture in fixtures():
        path = DESTINATION / f"{name}.json"
        contents = json.dumps(fixture, indent=2, ensure_ascii=False, allow_nan=False) + "\n"
        if args.check:
            if not path.is_file() or path.read_text(encoding="utf-8") != contents:
                mismatches.append(path.relative_to(ROOT).as_posix())
        else:
            path.write_text(contents, encoding="utf-8", newline="\n")

    if mismatches:
        print("Missing or changed fixtures:\n" + "\n".join(mismatches), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

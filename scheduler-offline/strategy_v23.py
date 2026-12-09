"""V2.3 drop-in for strategy.py / analytics_warm_start.py (same hc-scheduler-offline/0.3 contract).

stdin: a strategy request, or {"request": <request>, "assignments": <verified baseline rows>} (warm start).
stdout: the same reply shape as strategy.py. Engine options come from environment variables, never from the
wire, so the request hash and Java's pinned request stay exactly those of V2.2.
"""
import json
import os
from pathlib import Path
import sys

if __name__ == "__main__":
    # The pinned Windows embeddable runtime omits the script directory from sys.path.
    sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.setrecursionlimit(10000)

from hc_sched.v02 import canonical  # noqa: E402
from hc_sched.v02.validate import ValidationStatus, validate_json  # noqa: E402
from hc_sched.v02.wire import WireError, loads_strict  # noqa: E402

from strategy import MAX_REQUEST_BYTES, VERSION, Policy, PolicyError, fields, require  # noqa: E402
from hc23.solve import Options, solve_validated  # noqa: E402

MAX_BYTES = 2_000_000


def options_from_env(limits, hint_rows=None):
    env = os.environ
    return Options(
        wall=float(limits["wallTimeSec"]),
        workers=int(limits["numWorkers"]),
        seed=int(limits["randomSeed"]),
        secondary_share=float(env.get("V23_SECONDARY_SHARE", "0")),
        lns_rounds=int(env.get("V23_LNS", "-1")),
        lns_main_share=float(env.get("V23_LNS_MAIN_SHARE", "0.4")),
        hint_rows=hint_rows,
        greedy=env.get("V23_GREEDY", "1") == "1",
        # research switches for the ablation study (report §3.3); the product never sets them
        pooling=env.get("V23_POOLING", "1") == "1",
        scale=env.get("V23_SCALE", "1") == "1",
        tighten=env.get("V23_TIGHTEN", "1") == "1",
        prune_arcs=env.get("V23_PRUNE", "1") == "1",
        lb_cut=env.get("V23_LB_CUT", "1") == "1",
        tiebreak=env.get("V23_TIEBREAK", "0") == "1",
    )


def solve(raw, *, selection_evidence=None):
    response = {"contractVersion": VERSION, "publishStatus": "NOT_PUBLISHED"}
    try:
        outer = loads_strict(raw, max_bytes=MAX_BYTES)
        hint = None
        if type(outer) is dict and outer.keys() == {"request", "assignments"}:
            request, hint = outer["request"], outer["assignments"]
            require(type(hint) is list, "INVALID_HINT")
        else:
            request = outer
        fields(request, {"contractVersion", "input", "policy", "requestHash"}, "INVALID_REQUEST")
        require(request["contractVersion"] == VERSION, "UNSUPPORTED_CONTRACT")
        request_hash = canonical.H({k: v for k, v in request.items() if k != "requestHash"})
        require(request["requestHash"] == request_hash, "REQUEST_HASH_MISMATCH")
        response["requestHash"] = request_hash
        base = canonical.canonical_bytes(request["input"])
        require(len(base) <= MAX_REQUEST_BYTES, "BASE_INPUT_REJECTED")
        report = validate_json(base, selection_evidence=selection_evidence)
        require(report.status == ValidationStatus.VALID, "BASE_INPUT_REJECTED")
        policy = Policy.read(request["policy"], request["input"]["payload"])
        opt = options_from_env(request["input"]["payload"]["run"]["solverLimits"], hint)
        result, diags = solve_validated(base, policy, opt, selection_evidence=selection_evidence)
        require(result is not None, "SOLVER_FAILED")
        response["result"] = result
        if os.environ.get("V23_DIAGNOSTICS_STDERR"):
            sys.stderr.write(json.dumps(diags, default=str) + "\n")
    except PolicyError as error:
        response["code"] = str(error)
    except (WireError, canonical.CanonicalError) as error:
        response["code"] = error.code
    except RecursionError:
        response["code"] = "RESOURCE_LIMIT"
    return response


if __name__ == "__main__":
    reply = solve(sys.stdin.buffer.read(MAX_BYTES + 1))
    sys.stdout.buffer.write(json.dumps(reply, ensure_ascii=False, allow_nan=False).encode("utf-8"))

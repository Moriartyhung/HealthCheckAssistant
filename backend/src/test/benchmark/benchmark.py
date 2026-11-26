"""Synthetic benchmark fixture generator and instrumented v0.2 runner."""
from collections import Counter
from copy import deepcopy
from datetime import datetime, timedelta
import json
import os
from pathlib import Path
import platform
import random
import sys

from hc_sched.v02 import canonical
from hc_sched.v02.solve import SolverRun, solve_bytes

VERSION = "SYN-BENCH-R1"
DATA_SEED = 20261118
SOLVER_SEED = 1
SCALES = {5: (8, 6), 10: (14, 10), 20: (22, 15), 30: (30, 20), 50: (43, 28), 100: (43, 28)}
SCENARIOS = ("normal", "clustered", "popular", "tight", "infeasible", "integrated-cohort")
HORIZON = 14400


def read_json(path):
    return json.loads(Path(path).read_bytes())


def source(ref, facts):
    return dict(reference=f"{VERSION}-{ref}", revision="1", generation="1",
                contentHash=canonical.H(facts), approvalStatus="SYNTHETIC_TEST_ONLY")


def station_facts(payload, station_count, exam_count, scenario, rng, parents):
    # In the capacity stress case exam 0 has exactly one offering.
    alternate_exams = tuple(range(1, exam_count)) + (0,)
    offered_exams = list(range(exam_count)) + list(alternate_exams[:station_count - exam_count])
    for index, exam_index in enumerate(offered_exams):
        checkpoint = str(300 + index)
        offering = str(400 + index)
        location = str(10 + (index + index // exam_count) % len(payload["locations"]))
        window = str(500 + index)
        station = dict(checkpointId=checkpoint, rulesetId=parents["rulesetId"], locationId=location)
        duration = 420 if index == 0 else rng.choice((180, 240, 315, 390, 480))
        fact = dict(offeringId=offering, rulesetId=parents["rulesetId"], examDefId=str(200 + exam_index),
                    checkpointId=checkpoint, durationSec=duration, resourceDemand=1, sourceMinutes=None)
        start, end, capacity = (0, HORIZON, 2)
        if scenario == "tight" and index % 3 == 0:
            start, end = 900, 6300
        if scenario in ("popular", "infeasible", "integrated-cohort") and index == 0:
            capacity = 1
        if scenario == "infeasible":
            end = 840
        cap = dict(parents, cpWindowId=window, checkpointId=checkpoint, calRev="1",
                   startSec=start, endSec=end, capacity=capacity)
        payload["stations"].append(dict(station, source=source(f"STATION-{checkpoint}", station)))
        payload["offerings"].append(dict(fact, source=source(f"OFFERING-{offering}", fact)))
        payload["capacityWindows"].append(dict(cap, source=source(f"WINDOW-{window}", cap)))
        payload["effectiveOfferWindows"].append(dict(offeringId=offering, windowNo="1",
                                                     startSec=start, endSec=end, sourceWindowRefs=[window]))


def add_visit(payload, template, index, exam_indices, release, location, catalog_hash, parents):
    visit_id = str(1000 + index)
    ids = [str(2000 + index * 10 + slot) for slot in range(len(exam_indices))]
    demand_facts = [{"taskId": task, "examDefId": str(200 + exam), "required": True}
                    for task, exam in zip(ids, exam_indices, strict=True)]
    observed = dict(locationId=location, atSec=release)
    demand = dict(source(f"DEMAND-{visit_id}", demand_facts), catalogHash=catalog_hash,
                  policyRef=f"{VERSION}-DEMAND", policyHash=canonical.H("SYNTHETIC_REQUIRED"))
    payload["visits"].append(dict(template["visit"], visitId=visit_id,
                                   subjectRef=f"{VERSION}-SUBJECT-{visit_id}", releaseSec=release,
                                   dueSec=HORIZON, initialObservation=dict(observed,
                                   source=source(f"OBS-{visit_id}", observed)), demandSource=demand))

    for fact in demand_facts:
        payload["tasks"].append(dict(template["task"], **fact, visitId=visit_id,
                                     earliestStartSec=release, latestEndSec=HORIZON))
        for offer, window in zip(payload["offerings"], payload["effectiveOfferWindows"], strict=True):
            if offer["examDefId"] != fact["examDefId"]:
                continue
            station = payload["stations"][int(offer["checkpointId"]) - 300]
            earliest = max(release, window["startSec"])
            end = window["endSec"]
            if end - earliest >= offer["durationSec"]:
                payload["candidates"].append(dict(
                    parents, candidateId=str(5000 + len(payload["candidates"])), runId=payload["run"]["runId"],
                    taskId=fact["taskId"], visitId=visit_id, examDefId=fact["examDefId"],
                    offeringId=offer["offeringId"], checkpointId=station["checkpointId"],
                    locationId=station["locationId"], windowNo="1", earliestSec=earliest, latestEndSec=end,
                    durationSec=offer["durationSec"], resourceDemand=offer["resourceDemand"]))

    for start, end in ((0, 1), (2, 3)):
        if end >= len(ids):
            continue
        rule_id = str(7000 + 2 * index + start // 2)
        fact = dict(constraintId=rule_id, type="PRECEDENCE", strength="HARD", fromTaskId=ids[start],
                    toTaskId=ids[end], fromAnchor="END", toAnchor="START", minLagSec=30, maxLagSec=None)
        payload["constraints"].append(dict(fact, source=source(f"PRECEDENCE-{rule_id}", fact)))
    return ids[-1]


def generate(template, scenario, size, budget):
    if scenario not in SCENARIOS or size not in SCALES or budget not in (5, 10, 30, 60):
        raise ValueError("unsupported scenario, cohort size or benchmark budget")
    if scenario == "integrated-cohort" and size != 10:
        raise ValueError("the integrated fixture is fixed at ten synthetic visits")
    facts = template["payload"]
    if facts["dataClass"] != "SYNTHETIC" or facts["executionMode"] != "INITIAL_PENDING_ONLY":
        raise ValueError("a synthetic INITIAL_PENDING_ONLY fixture is required")
    rng = random.Random(DATA_SEED)
    envelope = deepcopy(template)
    scenario_id = f"{VERSION}-{scenario.upper()}-{size:03}"
    envelope.update(correlationId=f"{scenario_id}-B{budget}", snapshotId=scenario_id)
    p = envelope["payload"]
    p["scenarioId"] = scenario_id
    parents = {key: p["session"][key] for key in ("sessionId", "rulesetId")}
    epoch = datetime.fromisoformat(p["time"]["epochAt"])
    p["session"]["endsAt"] = (epoch + timedelta(seconds=HORIZON)).isoformat()
    p["time"]["horizonSec"] = HORIZON
    p["run"]["solverLimits"].update(wallTimeSec=budget, numWorkers=1, randomSeed=SOLVER_SEED)
    templates = dict(visit=p["visits"][0], task=p["tasks"][0])
    stations, exams = (1, 1) if scenario == "infeasible" else SCALES[size]
    if scenario == "integrated-cohort":
        stations, exams = 8, 8  # No alternative for the mandatory capacity-one shared station.
    p["exams"] = [dict(p["exams"][0], examDefId=str(200 + i), examCode=f"{VERSION}-EXAM-{i:02}",
                       kind="SERVICE" if i % 7 == 0 else "EXAM") for i in range(exams)]
    catalog_hash = canonical.H(p["exams"])
    p["ruleset"].update(versionCode=VERSION, source=source("CATALOG", p["exams"]))
    p["locations"] = [dict(locationId=str(10 + i), rulesetId=parents["rulesetId"]) for i in range(4)]
    for key in ("stations", "offerings", "capacityWindows", "effectiveOfferWindows",
                "travelEdges", "visits", "tasks", "candidates", "constraints"):
        p[key] = []
    station_facts(p, stations, exams, scenario, rng, parents)
    p["calendar"]["source"] = source("CALENDAR", p["capacityWindows"])

    for i, left in enumerate(p["locations"]):
        for j, right in enumerate(p["locations"]):
            seconds = 0 if i == j else 45 + 30 * abs(i - j) + (15 if i > j else 0)
            tid = str(600 + i * 4 + j)
            edge = dict(travelId=tid, fromLocationId=left["locationId"], toLocationId=right["locationId"],
                        mobilityProfile="WALK", selectedSec=seconds, minSec=seconds, maxSec=seconds)
            p["travelEdges"].append(dict(edge, source=source(f"TRAVEL-{tid}", edge)))

    finish_ids = []
    arrivals = random.Random(DATA_SEED + 1)
    for i in range(size):
        draw = arrivals.randrange(0, 15)
        release = i * 30 + (draw % 5) * 15
        if scenario in ("clustered", "popular"):
            release = (draw % 3) * 15
        if scenario == "infeasible":
            release, exam_indices = 0, [0]
        elif scenario == "integrated-cohort":
            release = (draw % 3) * 15
            exam_indices = [0, *rng.sample(range(1, exams), 2 + i % 3)]
        elif scenario == "popular":
            exam_indices = [0] + [1 + (i * 3 + k) % (exams - 1) for k in range(3)]
        else:
            exam_indices = [(i * 3 + k) % exams for k in range(4)]
            rng.shuffle(exam_indices)
        finish_ids.append(add_visit(p, templates, i, exam_indices, release, str(10 + i % 4), catalog_hash, parents))

    pref = dict(preferenceId="81", type="END_BY", taskIds=finish_ids, targetSec=2700)
    p["softPreferences"] = [dict(pref, source=source("END-BY", pref))]
    p["objective"]["policyRef"] = f"{VERSION}-OBJECTIVE"
    p["policies"]["objective"] = source("OBJECTIVE", p["objective"])
    p["policies"]["scheduling"] = source("SCHEDULING", dict(generator=VERSION, seed=DATA_SEED, scenario=scenario))
    p["policies"]["travel"] = source("TRAVEL", p["travelEdges"])
    envelope["snapshotHash"] = canonical.snapshot_hash(p)
    envelope["inputHash"] = canonical.input_hash(envelope)
    return envelope



# Integrated cohort profile R2: each visit has five to eight required exams and one declined optional exam.
INTEGRATED_VERSION = "SYN-INTEGRATED-R2"
# visits -> fixed initial CP-SAT wall-time budget. With one deterministic worker the 100-visit model needed about
# 60 s for its first incumbent on the reference Windows machine, so its ceiling is 90 s.
INTEGRATED_SIZES = {10: 5, 30: 10, 50: 20, 100: 90}
# Name, service seconds. The first four exams are required for every synthetic visit.
INTEGRATED_EXAMS = (("BLOOD", 420), ("VISION", 180), ("BODY", 180), ("PRESSURE", 180), ("ECG", 240),
                    ("IMAGING", 240), ("ULTRASOUND", 480), ("HEARING", 240), ("URINE", 180), ("BONE", 315))
INTEGRATED_CORE = (0, 1, 2, 3)
INTEGRATED_UTILIZATION = 0.45  # target share of the four-hour horizon used by each exam's capacity
INTEGRATED_STATION_CAPACITY = 3


def generate_integrated(template, size):
    """Deterministic shared-capacity cohort. Optional exams are EXCLUDED because the solver has no trusted
    selection-evidence port; scheduled tasks are therefore all required."""
    if size not in INTEGRATED_SIZES:
        raise ValueError("unsupported integrated cohort size")
    facts = template["payload"]
    if facts["dataClass"] != "SYNTHETIC" or facts["executionMode"] != "INITIAL_PENDING_ONLY":
        raise ValueError("a synthetic INITIAL_PENDING_ONLY fixture is required")
    rng = random.Random(DATA_SEED + 2 * size)
    envelope = deepcopy(template)
    scenario_id = f"{INTEGRATED_VERSION}-COHORT-{size:03}"
    envelope.update(correlationId=scenario_id, snapshotId=scenario_id)
    p = envelope["payload"]
    p["scenarioId"] = scenario_id
    parents = {key: p["session"][key] for key in ("sessionId", "rulesetId")}
    epoch = datetime.fromisoformat(p["time"]["epochAt"])
    p["session"]["endsAt"] = (epoch + timedelta(seconds=HORIZON)).isoformat()
    p["time"]["horizonSec"] = HORIZON
    p["run"]["solverLimits"].update(wallTimeSec=INTEGRATED_SIZES[size], numWorkers=1, randomSeed=SOLVER_SEED)
    p["exams"] = [dict(p["exams"][0], examDefId=str(200 + i), examCode=f"{INTEGRATED_VERSION}-EXAM-{code}",
                       kind="EXAM") for i, (code, _) in enumerate(INTEGRATED_EXAMS)]
    catalog_hash = canonical.H(p["exams"])
    p["ruleset"].update(versionCode=INTEGRATED_VERSION, source=source("CATALOG", p["exams"]))
    p["locations"] = [dict(locationId=str(10 + i), rulesetId=parents["rulesetId"]) for i in range(4)]
    templates = dict(visit=p["visits"][0], task=p["tasks"][0])
    for key in ("stations", "offerings", "capacityWindows", "effectiveOfferWindows",
                "travelEdges", "visits", "tasks", "candidates", "constraints"):
        p[key] = []

    # Exam packages are drawn first so station capacity follows the cohort's actual load.
    packages = []
    for _ in range(size):
        extras = rng.sample(range(len(INTEGRATED_CORE), len(INTEGRATED_EXAMS)), rng.randint(1, 4))
        declined = rng.choice([i for i in range(len(INTEGRATED_CORE), len(INTEGRATED_EXAMS)) if i not in extras])
        selected = [*INTEGRATED_CORE, *sorted(extras)]
        packages.append((selected, declined))
    load = Counter()
    for selected, _ in packages:
        for exam in selected:
            load[exam] += INTEGRATED_EXAMS[exam][1]

    checkpoint = 0
    for exam, (_, duration) in enumerate(INTEGRATED_EXAMS):
        units = max(1, -(-load[exam] // int(INTEGRATED_UTILIZATION * HORIZON)))
        lanes = -(-units // INTEGRATED_STATION_CAPACITY)
        for lane in range(lanes):
            capacity = units // lanes + (1 if lane < units % lanes else 0)
            cid, offering, window = str(300 + checkpoint), str(400 + checkpoint), str(500 + checkpoint)
            station = dict(checkpointId=cid, rulesetId=parents["rulesetId"], locationId=str(10 + exam % 4))
            fact = dict(offeringId=offering, rulesetId=parents["rulesetId"], examDefId=str(200 + exam),
                        checkpointId=cid, durationSec=duration, resourceDemand=1, sourceMinutes=None)
            cap = dict(parents, cpWindowId=window, checkpointId=cid, calRev="1",
                       startSec=0, endSec=HORIZON, capacity=capacity)
            p["stations"].append(dict(station, source=source(f"I-STATION-{cid}", station)))
            p["offerings"].append(dict(fact, source=source(f"I-OFFERING-{offering}", fact)))
            p["capacityWindows"].append(dict(cap, source=source(f"I-WINDOW-{window}", cap)))
            p["effectiveOfferWindows"].append(dict(offeringId=offering, windowNo="1", startSec=0,
                                                   endSec=HORIZON, sourceWindowRefs=[window]))
            checkpoint += 1
    p["calendar"]["source"] = source("I-CALENDAR", p["capacityWindows"])

    for i, left in enumerate(p["locations"]):
        for j, right in enumerate(p["locations"]):
            seconds = 0 if i == j else 45 + 30 * abs(i - j) + (15 if i > j else 0)
            tid = str(600 + i * 4 + j)
            edge = dict(travelId=tid, fromLocationId=left["locationId"], toLocationId=right["locationId"],
                        mobilityProfile="WALK", selectedSec=seconds, minSec=seconds, maxSec=seconds)
            p["travelEdges"].append(dict(edge, source=source(f"I-TRAVEL-{tid}", edge)))

    finish_ids = []
    for i, (selected, declined) in enumerate(packages):
        visit_id = str(1000 + i)
        release = i * 30 + rng.randrange(0, 5) * 15
        location = str(10 + i % 4)
        order = [*selected, declined]
        ids = {exam: str(2000 + i * 10 + slot) for slot, exam in enumerate(order)}
        demand_facts = [{"taskId": ids[exam], "examDefId": str(200 + exam), "required": exam != declined}
                        for exam in order]
        observed = dict(locationId=location, atSec=release)
        demand = dict(source(f"I-DEMAND-{visit_id}", demand_facts), catalogHash=catalog_hash,
                      policyRef=f"{INTEGRATED_VERSION}-DEMAND", policyHash=canonical.H("SYNTHETIC_PACKAGE"))
        p["visits"].append(dict(templates["visit"], visitId=visit_id,
                                subjectRef=f"{INTEGRATED_VERSION}-SUBJECT-{visit_id}", releaseSec=release,
                                dueSec=HORIZON, initialObservation=dict(observed,
                                source=source(f"I-OBS-{visit_id}", observed)), demandSource=demand))
        for fact in demand_facts:
            chosen = fact["required"]
            p["tasks"].append(dict(templates["task"], **fact, visitId=visit_id,
                                   selectionDecision="SELECTED" if chosen else "EXCLUDED",
                                   earliestStartSec=release, latestEndSec=HORIZON))
            if not chosen:
                continue
            for offer in p["offerings"]:
                if offer["examDefId"] != fact["examDefId"]:
                    continue
                station = next(s for s in p["stations"] if s["checkpointId"] == offer["checkpointId"])
                p["candidates"].append(dict(
                    parents, candidateId=str(5000 + len(p["candidates"])), runId=p["run"]["runId"],
                    taskId=fact["taskId"], visitId=visit_id, examDefId=fact["examDefId"],
                    offeringId=offer["offeringId"], checkpointId=station["checkpointId"],
                    locationId=station["locationId"], windowNo="1", earliestSec=release, latestEndSec=HORIZON,
                    durationSec=offer["durationSec"], resourceDemand=offer["resourceDemand"]))
        # Body measurement precedes blood pressure; ECG, when selected, follows blood pressure.
        for rule, (before, after) in enumerate(((2, 3), (3, 4))):
            if after not in selected:
                continue
            rule_id = str(7000 + 2 * i + rule)
            fact = dict(constraintId=rule_id, type="PRECEDENCE", strength="HARD", fromTaskId=ids[before],
                        toTaskId=ids[after], fromAnchor="END", toAnchor="START", minLagSec=30, maxLagSec=None)
            p["constraints"].append(dict(fact, source=source(f"I-PRECEDENCE-{rule_id}", fact)))
        finish_ids.append(ids[selected[-1]])

    pref = dict(preferenceId="81", type="END_BY", taskIds=finish_ids, targetSec=HORIZON // 2)
    p["softPreferences"] = [dict(pref, source=source("I-END-BY", pref))]
    p["objective"]["policyRef"] = f"{INTEGRATED_VERSION}-OBJECTIVE"
    p["policies"]["objective"] = source("I-OBJECTIVE", p["objective"])
    p["policies"]["scheduling"] = source("I-SCHEDULING", dict(generator=INTEGRATED_VERSION,
                                                              seed=DATA_SEED + 2 * size, visits=size))
    p["policies"]["travel"] = source("I-TRAVEL", p["travelEdges"])
    envelope["snapshotHash"] = canonical.snapshot_hash(p)
    envelope["inputHash"] = canonical.input_hash(envelope)
    return envelope

def measure_solver(data):
    metrics = {}

    def runner(cp, built):
        class FirstFeasible(cp.CpSolverSolutionCallback):
            first_seconds = None

            def on_solution_callback(self):
                if self.first_seconds is None:
                    self.first_seconds = self.wall_time

        solver = cp.CpSolver()
        limits = built.env.payload.run.solver_limits
        solver.parameters.max_time_in_seconds = float(limits.wall_time_sec)
        solver.parameters.num_workers = limits.num_workers
        solver.parameters.random_seed = limits.random_seed
        solver.parameters.log_search_progress = False
        if limits.max_deterministic_time is not None:
            solver.parameters.max_deterministic_time = float(limits.max_deterministic_time)
        callback = FirstFeasible()
        result = solver.solve(built.model, callback)
        status = solver.status_name(result)
        has_solution = status in ("FEASIBLE", "OPTIMAL")
        proto = built.model.proto
        locations = Counter(len(task.location_lits) for task in built.tasks.values())
        candidates = Counter(len(task.candidates) for task in built.tasks.values())
        by_visit = {}
        for task in built.tasks.values():
            by_visit.setdefault(task.task.visit_id, []).append(task)
        pair_travel = sum(len(a.location_lits) * len(b.location_lits) for tasks in by_visit.values()
                          for a in tasks for b in tasks if a is not b)
        metrics.update(built.stats, modelVariables=len(proto.variables), modelConstraints=len(proto.constraints),
                       taskCandidateCounts=candidates, taskLocationCounts=locations,
                       adjacentTravelConstraints=built.stats.get("adjacentTravelConstraints", pair_travel),
                       firstFeasibleSec=callback.first_seconds, domainTicks=built.horizon + 1,
                       rawUnknownBoundSec=(solver.best_objective_bound * built.scale.unit
                                           if status == "UNKNOWN" else None),
                       conflicts=solver.num_conflicts, branches=solver.num_branches)
        return SolverRun(status, (lambda variable: int(solver.value(variable))) if has_solution else None,
                         solver.objective_value if has_solution else None,
                         solver.best_objective_bound if has_solution else None,
                         solver.wall_time, solver.response_proto.deterministic_time)

    outcome = solve_bytes(data, runner=runner)
    if outcome.exit_code or outcome.result is None:
        raise ValueError(f"unbound v0.2 input: {outcome.diagnostics}")
    for diagnostic in outcome.diagnostics:
        if diagnostic["code"] == "MODEL_BUILT":
            metrics["buildSec"] = diagnostic["buildSec"]
        if diagnostic["code"] == "SOLVER_OBJECTIVE_DIFFERS":
            metrics["objectiveMismatch"] = {
                key: diagnostic[key] for key in ("solverObjective", "recomputed")
            }
    metrics["diagnosticCodes"] = [d["code"] for d in outcome.diagnostics]
    return dict(result=outcome.result, metrics=metrics)


def environment():
    import ortools
    cpu = platform.processor()
    memory_bytes = None
    if sys.platform == "win32":
        import ctypes
        import winreg

        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"HARDWARE\DESCRIPTION\System\CentralProcessor\0") as key:
            cpu = winreg.QueryValueEx(key, "ProcessorNameString")[0].strip()
        class MemoryStatus(ctypes.Structure):
            _fields_ = [("length", ctypes.c_uint32), ("load", ctypes.c_uint32),
                        ("physical", ctypes.c_uint64), ("remainder", ctypes.c_uint64 * 6)]

        status = MemoryStatus()
        status.length = ctypes.sizeof(status)
        if ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(status)):
            memory_bytes = status.physical
    return dict(cpu=cpu, logicalCpu=os.cpu_count(), visiblePhysicalMemoryBytes=memory_bytes,
                os=platform.platform(), arch=platform.machine(), python=platform.python_version(),
                ortools=ortools.__version__)


def main():
    data = sys.stdin.buffer.read()
    request = json.loads(data)
    if request.get("action") == "generate":
        output = generate(request["template"], request["scenario"], request["visits"], request["budgetSec"])
    elif request.get("action") == "environment":
        output = environment()
    elif request.get("payload", {}).get("dataClass") == "SYNTHETIC":
        output = measure_solver(data)
    else:
        raise ValueError("only synthetic benchmark inputs are supported")
    sys.stdout.buffer.write(json.dumps(output, separators=(",", ":"), allow_nan=False).encode("utf-8"))


if __name__ == "__main__":
    main()

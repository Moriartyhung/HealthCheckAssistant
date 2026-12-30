"""Synthetic-only V3 catalogue cases. Never load or update a running session."""
from __future__ import annotations

from collections import Counter
from datetime import datetime, timedelta
import json
from pathlib import Path

from hc_sched.v02 import canonical

from hc23.catalog import Station
from strategy import VERSION

TEMPLATE = Path(__file__).resolve().parents[1] / "shared-contract-fixtures/hc-scheduler-0.2/F01/normal.json"
GENERATOR = "SYN-V3-CATALOG"
HORIZON = 12 * 3600
SIZES = (8, 14, 15, 20, 28)
FIRST, LAST = "REGISTRATION", "CHECKOUT"
SHORT = "package-28-four-hours"
PARALLEL = "cohort-parallel"
SCALES = {PARALLEL: 10, "cohort-30": 30, "cohort-50": 50, "cohort-100": 100}
# Isolated fictional location for the missing PET location, never substituted in the source catalogue.
LOCATION_IDS = {"HC_10F": "10", "HC_11F": "11", "HC_7F": "12", "HC_8F": "13",
                "RADIOLOGY": "14", "SYN-PET": "15"}

# Synthetic appointments in minutes since the session opened. The first four visitors
# exercise every parallel station. Each has all eligible candidates, never a pinned station.
APPOINTMENTS = {FIRST: 0, "ANTHROPOMETRY_BP": 10, "VISION": 18, "BONE_DENSITY": 28,
                "XRAY": 38, "ECG": 48, "ABDOMINAL_US": 63, LAST: 78}
PARALLEL_PACKAGES = (
    ("ANTHROPOMETRY_BP", "VISION", "BONE_DENSITY", "XRAY", "ECG", "ABDOMINAL_US"),
    ("ANTHROPOMETRY_BP", "VISION", "BONE_DENSITY", "XRAY", "ECG", "ABDOMINAL_US"),
    ("ANTHROPOMETRY_BP", "VISION", "ABDOMINAL_US"),
    ("ANTHROPOMETRY_BP", "VISION"),
    ("ENT", "GYNECOLOGY", "CT", "CAROTID_US"),
    ("OPHTHALMOLOGY", "INTERNAL_SURGERY", "BLOOD_DRAW", "CORONARY_CT"),
    ("DENTAL", "ARTERIAL_STIFFNESS", "PULMONARY_FUNCTION", "ECHO"),
    ("HEARING", "BREAST_US", "MRI"),
    ("BODY_FAT", "THYROID_US", "BREAKFAST", "SEDATED_GI_ENDOSCOPY"),
    ("PET",),
)


def _source(ref, facts):
    return dict(reference=f"{GENERATOR}-{ref}", revision="1", generation="1",
                contentHash=canonical.H(facts), approvalStatus="SYNTHETIC_TEST_ONLY")


def _sourced(ref, **facts):
    return dict(facts, source=_source(ref, facts))


def _supply(p, stations, parents, capacities, cross_sec, same_sec, travel_overrides):
    """Only supplied stations are open. Their capacities are constant throughout the session."""
    horizon = p["time"]["horizonSec"]
    exams = {s.exam_code: s for s in stations}
    exam_template = p["exams"][0]
    p["exams"] = [dict(exam_template, examDefId=str(200 + i), examCode=code, kind=s.kind,
                       flowRole={FIRST: "FIRST", LAST: "LAST"}.get(code, "NORMAL"))
                  for i, (code, s) in enumerate(exams.items())]
    p["ruleset"].update(versionCode=GENERATOR, source=_source("CATALOG", p["exams"]))
    exam_ids = {e["examCode"]: e["examDefId"] for e in p["exams"]}
    ruleset = parents["rulesetId"]
    for s in stations:
        # In this fixture only, station codes double as synthetic checkpoint IDs.
        place = "SYN-PET" if s.exam_code == "PET" and s.location is None else s.location
        location = LOCATION_IDS[place]
        p["stations"].append(_sourced(f"STATION-{s.code}", checkpointId=s.code,
                                      rulesetId=ruleset, locationId=location))
        p["offerings"].append(_sourced(f"OFFER-{s.code}", offeringId=s.code, rulesetId=ruleset,
                                       examDefId=exam_ids[s.exam_code], checkpointId=s.code,
                                       durationSec=s.duration_sec, resourceDemand=1, sourceMinutes=None))
        p["capacityWindows"].append(_sourced(f"WINDOW-{s.code}", **parents, cpWindowId=s.code,
                                             checkpointId=s.code, calRev="1", startSec=0,
                                             endSec=horizon, capacity=capacities.get(s.code, 1)))
        p["effectiveOfferWindows"].append(dict(offeringId=s.code, windowNo="1", startSec=0,
                                               endSec=horizon, sourceWindowRefs=[s.code]))
    p["calendar"]["source"] = _source("CALENDAR", p["capacityWindows"])
    locations = sorted({s["locationId"] for s in p["stations"]} | {LOCATION_IDS["HC_10F"]})
    codes = {value: key for key, value in LOCATION_IDS.items() if value in locations}
    if travel_overrides.keys() - {(a, b) for a in codes.values() for b in codes.values()}:
        raise ValueError("travel_overrides must use ordered pairs of supplied location codes")
    p["locations"] = [dict(locationId=loc, rulesetId=ruleset) for loc in locations]
    for a in locations:
        for b in locations:
            seconds = travel_overrides.get((codes[a], codes[b]), same_sec if a == b else cross_sec)
            tid = str(600 + len(p["travelEdges"]))
            p["travelEdges"].append(_sourced(f"EDGE-{tid}", travelId=tid, fromLocationId=a, toLocationId=b,
                                             mobilityProfile="WALK", selectedSec=seconds,
                                             minSec=seconds, maxSec=seconds))
    return exam_ids


def _visit(p, parents, visit_template, task_template, exam_ids, selected, appointments, arrival):
    """Add one task per selected class. Include a declined control when a spare class exists."""
    horizon = p["time"]["horizonSec"]
    vid = str(1000 + len(p["visits"]))
    excluded = next((code for code in exam_ids if code not in selected), None)
    classes = [*selected, *([excluded] if excluded else [])]
    if not selected or len(set(classes)) != len(classes):
        raise ValueError("empty or duplicate package")
    ids = {code: str(2000 + len(p["tasks"]) + i) for i, code in enumerate(classes)}
    facts = [dict(taskId=ids[code], examDefId=exam_ids[code], required=code != excluded) for code in classes]
    obs = dict(locationId=LOCATION_IDS["HC_10F"], atSec=arrival)
    demand = dict(_source(f"DEMAND-{vid}", facts), catalogHash=canonical.H(p["exams"]),
                  policyRef=f"{GENERATOR}-DEMAND", policyHash=canonical.H("SYNTHETIC_PACKAGE"))
    p["visits"].append(dict(visit_template, visitId=vid, subjectRef=f"{GENERATOR}-SUBJECT-{vid}",
                            releaseSec=arrival, dueSec=horizon,
                            initialObservation=dict(obs, source=_source(f"OBS-{vid}", obs)),
                            demandSource=demand))
    for code, task in zip(classes, facts, strict=True):
        start, end = appointments.get(code, (0, horizon)) if task["required"] else (0, horizon)
        p["tasks"].append(dict(task_template, **task, visitId=vid, earliestStartSec=start, latestEndSec=end,
                               selectionDecision="SELECTED" if task["required"] else "EXCLUDED"))
        if not task["required"]:
            continue
        earliest = max(start, arrival)
        for station, offer in zip(p["stations"], p["offerings"], strict=True):
            if offer["examDefId"] == task["examDefId"]:
                if earliest + offer["durationSec"] > end:
                    raise ValueError(f"visit {vid}: arrival or appointment leaves too little time for {code}")
                p["candidates"].append(dict(
                    parents, candidateId=str(5000 + len(p["candidates"])), runId=p["run"]["runId"],
                    taskId=task["taskId"], visitId=vid, examDefId=task["examDefId"],
                    offeringId=offer["offeringId"], checkpointId=station["checkpointId"],
                    locationId=station["locationId"], windowNo="1", earliestSec=earliest, latestEndSec=end,
                    durationSec=offer["durationSec"], resourceDemand=1))
    for before in selected:
        for after in selected:
            if before != after and (before == FIRST or after == LAST):
                cid = str(7000 + len(p["constraints"]))
                p["constraints"].append(_sourced(f"ORDER-{cid}", constraintId=cid, type="PRECEDENCE",
                                                 strength="HARD", fromTaskId=ids[before], toTaskId=ids[after],
                                                 fromAnchor="END", toAnchor="START", minLagSec=0, maxLagSec=None))


def make_request(name: str, stations: tuple[Station, ...], packages: list[list[str]], *,
                 horizon=HORIZON, appointments=None, wall=3, arrivals=None, capacities=None,
                 cross_sec=300, same_sec=0, travel_overrides=None):
    """Build an offline/0.3 request. Arrivals follow package order, travel overrides are directional."""
    arrivals = [0] * len(packages) if arrivals is None else arrivals
    if (not isinstance(arrivals, (list, tuple)) or len(arrivals) != len(packages)
            or any(type(t) is not int or not 0 <= t < horizon for t in arrivals)):
        raise ValueError("arrivals must give each visit a second within the session")
    capacities = {} if capacities is None else capacities
    if (not isinstance(capacities, dict) or capacities.keys() - {s.code for s in stations}
            or any(type(c) is not int or not 1 <= c <= 2**53 - 1 for c in capacities.values())):
        raise ValueError("capacities must map supplied station codes to positive integers")
    travel_overrides = {} if travel_overrides is None else travel_overrides
    if (not isinstance(travel_overrides, dict) or any(type(t) is not int or not 0 <= t <= 2**53 - 1
            for t in (cross_sec, same_sec, *travel_overrides.values()))):
        raise ValueError("travel times must be nonnegative integer seconds")
    env = json.loads(TEMPLATE.read_bytes())
    p = env["payload"]
    if p["dataClass"] != "SYNTHETIC" or p["executionMode"] != "INITIAL_PENDING_ONLY":
        raise ValueError("expected a synthetic, initial-only template")
    scenario = f"{GENERATOR}-{name.upper()}"
    env.update(correlationId=scenario, snapshotId=scenario)
    p["scenarioId"] = scenario
    p["time"]["horizonSec"] = horizon
    epoch = datetime.fromisoformat(p["time"]["epochAt"])
    p["session"]["endsAt"] = (epoch + timedelta(seconds=horizon)).isoformat()
    p["run"]["solverLimits"].update(wallTimeSec=wall, numWorkers=1, randomSeed=1)
    visit, task = p["visits"][0], p["tasks"][0]
    for key in ("stations", "offerings", "capacityWindows", "effectiveOfferWindows", "travelEdges",
                "visits", "tasks", "candidates", "constraints", "softPreferences"):
        p[key] = []
    parents = {k: p["session"][k] for k in ("sessionId", "rulesetId")}
    exam_ids = _supply(p, stations, parents, capacities, cross_sec, same_sec, travel_overrides)
    for index, selected in enumerate(packages):
        windows = appointments.get(index, {}) if appointments else {}
        _visit(p, parents, visit, task, exam_ids, selected, windows, arrivals[index])
    p["objective"].update(policyRef=f"{GENERATOR}-OBJECTIVE",
                          components=[dict(componentId="MAKESPAN", unit="SECOND", weight="1")])
    p["policies"].update(objective=_source("OBJECTIVE", p["objective"]),
                         scheduling=_source("SCHEDULING", dict(generator=GENERATOR, scenario=scenario)),
                         travel=_source("TRAVEL", p["travelEdges"]))
    env["snapshotHash"] = canonical.snapshot_hash(p)
    env["inputHash"] = canonical.input_hash(env)
    request = dict(contractVersion=VERSION, input=env,
                   policy=dict(strategy="MIN_MAKESPAN", visitDueSec={}, fasting=None))
    return dict(request, requestHash=canonical.H(request))


def cases(stations: tuple[Station, ...]):
    middle = list(dict.fromkeys(s.exam_code for s in stations if s.exam_code not in (FIRST, LAST)))
    for size in SIZES:
        name = f"package-{size:02}"
        selected = [FIRST, *middle[:size - 2], LAST]
        yield name, make_request(name, stations, [selected])
    # First/last are shared. The four disjoint sets of middle tasks cover every other class.
    mixed = [[FIRST, *middle[i::4], LAST] for i in range(4)]
    yield "cohort-mixed", make_request("cohort-mixed", stations, mixed)

    # There are three desks at each end and four parallel lanes for vision and measurements.
    duration = {s.exam_code: s.duration_sec for s in stations}
    appointments = {
        i: {code: (minute * 60, minute * 60 + duration[code]) for code, minute in APPOINTMENTS.items()
            if i < 3 or code not in (FIRST, LAST)}
        for i in range(4)
    }
    # Keep the first ten packages intact. Rotate pairs of short, single-station classes
    # among additional visitors to test input size and congestion in one four-hour session.
    counts = Counter(s.exam_code for s in stations)
    short = [code for code, n in counts.items() if n == 1 and duration[code] <= 15 * 60]
    base = [[FIRST, *part, LAST] for part in PARALLEL_PACKAGES]
    for name, size in SCALES.items():
        extra = [[FIRST, short[i % len(short)], short[(i + 5) % len(short)], LAST]
                 for i in range(size - len(base))]
        yield name, make_request(name, stations, base + extra, horizon=4 * 3600,
                                 appointments=appointments, wall=10)
    for s in stations:
        name = f"station-{s.code}"
        yield name, make_request(name, (s,), [[s.exam_code]])
    yield SHORT, make_request(SHORT, stations, [[FIRST, *middle, LAST]], horizon=4 * 3600)

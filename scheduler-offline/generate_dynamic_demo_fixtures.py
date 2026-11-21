"""Build the immutable, synthetic-only Stage 05D classpath catalog."""
import argparse
import json
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))
from hc_sched.v02.canonical import H
from test_dynamic_replan import fixture, rehash

TARGET = Path(__file__).resolve().parents[1] / "backend/src/main/resources/scheduler-demo-dynamic.json"
CATALOG = (
    ("routine", "合成動態排程", (
        ("after-first", "完成一筆同類檢查", "S11"),
        ("manual-lock", "保留人工鎖", "S03"),
        ("in-progress", "保留執行中占用", "S02"),
        ("capacity-drop", "站點容量下降", "S04"),
        ("late-arrival", "受檢者延遲到場", "S05"),
    )),
    ("edge-cases", "合成拒絕案例", (
        ("missing-location", "缺少可信位置", "S05_MISSING_LOCATION"),
        ("queue-policy", "排入後規則待核定", "S06"),
        ("occupancy-conflict", "固定占用超出容量", "S04_FIXED_CONFLICT"),
        ("infeasible", "硬約束無解", "S10_NATIVE"),
        ("expired-observation", "觀測效期已過", "S09"),
    )),
)


def step(scene, step_id, label, case):
    request = fixture(case)
    payload = request["payload"]
    facts = payload["facts"]
    baseline = "SYN-BASE-" + scene + "-" + step_id
    payload["baseline"]["baselineRunId"] = baseline
    payload["run"]["parentRunId"] = baseline
    for lock in facts["locks"]:
        lock["baselineRunId"] = baseline
    companion = None
    if step_id == "after-first":
        # Leave enough time to read the historical next station after the real subprocess returns.
        payload["baseline"]["assignments"][1].update(startSec=75, endSec=95)
        facts["tasks"][1]["variantCode"] = "ABDOMEN"
        codes = {"E1": "MRI"}
        events = [
            dict(visitId="V1", type="MEAL_PICKUP", atSec=35, sourceRef="SYN-MEAL-PICKUP"),
            dict(visitId="V1", type="FOOD_INTAKE", atSec=40, sourceRef="SYN-FOOD-INTAKE"),
        ]
        digests = {
            "ruleset": H(dict(profile="synthetic-t11-exams/0.1", examCodes=codes)),
            "observations": H(dict(profile="synthetic-t11-observations/0.1",
                                   observations=facts["observations"], foodEvents=events)),
        }
        for source in facts["sources"]:
            if source["kind"] in digests:
                source["contentHash"] = digests[source["kind"]]
        companion = dict(examCodes=codes, events=events)
    return dict(id=step_id, label=label, input=rehash(request), t11=companion)


def generated():
    scenes = [dict(id=scene, label=label, steps=[step(scene, *item) for item in items])
              for scene, label, items in CATALOG]
    # Keep one fixed resource per catalog; compact individual step snapshots.
    lines = ["["]
    for scene in scenes:
        prefix = json.dumps({"id": scene["id"], "label": scene["label"]}, ensure_ascii=False)
        lines.append("  " + prefix[:-1] + ', "steps": [')
        lines.extend("    " + json.dumps(item, ensure_ascii=False, separators=(",", ":")) + ","
                     for item in scene["steps"])
        lines[-1] = lines[-1].removesuffix(",")
        lines.append("  ]},")
    lines[-1] = lines[-1].removesuffix(",")
    return ("\n".join(lines + ["]", ""])).encode("utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    expected = generated()
    if args.check:
        if TARGET.read_bytes() != expected:
            parser.exit(1, "Bundled dynamic demo fixtures differ from the generator\n")
        print("Dynamic demo fixtures match the generator")
    else:
        TARGET.write_bytes(expected)

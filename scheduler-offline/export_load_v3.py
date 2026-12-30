"""Export the solved A2 exchanges for inspection after Java replay. No real visit identifiers."""
from collections import defaultdict
import csv
import json
from pathlib import Path

from hc23.catalog import load_catalog

TARGET = Path(__file__).resolve().parents[1] / "backend/target"


def export(record, stations):
    name = record["case"]
    result = record["response"]["result"]
    if result["resultStatus"] not in ("FEASIBLE", "OPTIMAL"):
        return
    p = record["request"]["input"]["payload"]
    ids = {v["visitId"]: f"P{i:03}" for i, v in enumerate(p["visits"], 1)}
    last = {v["visitId"]: (0, v["initialObservation"]["locationId"]) for v in p["visits"]}
    edges = {(e["fromLocationId"], e["toLocationId"]): e["selectedSec"] for e in p["travelEdges"]}
    occupied = defaultdict(list)
    rows = []
    for a in sorted(result["assignments"], key=lambda a: (a["visitId"], a["startSec"])):
        vid, code = a["visitId"], a["checkpointId"]
        start, end = a["startSec"], a["endSec"]
        prev, origin = last[vid]
        travel = edges[origin, a["locationId"]]
        wait = start - prev - travel
        if wait < 0 or end - start != stations[code].duration_sec or end > p["time"]["horizonSec"]:
            raise ValueError(f"{name}: invalid times for {vid} at {code}")
        occupied[code].append((start, end))
        last[vid] = end, a["locationId"]
        rows.append([ids[vid], a["orderNo"], code, stations[code].name, stations[code].exam_name,
                     start // 60, end // 60, travel // 60, wait // 60])
    for code, intervals in occupied.items():
        times = sorted(intervals)
        if any(a[1] > b[0] for a, b in zip(times, times[1:])):
            raise ValueError(f"{name}: overlapping service at {code}")
    if occupied.keys() != stations.keys() or len(rows) != int(name.split("-")[1]):
        raise ValueError(f"{name}: missing station or task")
    path = TARGET / f"v3-{name}.csv"
    with path.open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.writer(stream)
        writer.writerow(["模擬受檢者", "順序", "站碼", "站名", "項目", "開始（第幾分鐘）", "結束（第幾分鐘）",
                         "移動（分）", "等待（分，含報到前）"])
        writer.writerows(rows)
    print(path.name, len(rows))


if __name__ == "__main__":
    catalog = {s.code: s for s in load_catalog()}
    with (TARGET / "v3-load.jsonl").open(encoding="utf-8") as source:
        for line in source:
            export(json.loads(line), catalog)

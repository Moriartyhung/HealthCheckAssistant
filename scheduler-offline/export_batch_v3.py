"""Create human-readable CSVs from a batch replay after Java verification."""
import argparse
from collections import Counter
import csv
import json
from pathlib import Path

from hc23.catalog import load_catalog
from run_batch_v3 import TARGET, measure


def write_csv(path, data):
    with path.open("w", encoding="utf-8-sig", newline="") as stream:
        csv.writer(stream).writerows(data)


def export(source):
    stations = {s.code: s for s in load_catalog()}
    summary = [["案例", "求解狀態", "人數", "純檢查", "含服務應做數", "同時服務總容量", "到場批數", "使用站數", "完工（分）",
                "平均報到前等待（分）", "平均報到後等待（分）", "平均總等待（分）", "總等待第95百分位（分）",
                "最長等待（分）", "總等待超過60分鐘人數", "平均移動（分）", "平均在場（分）"]]
    for line in source.read_text(encoding="utf-8").splitlines():
        record = json.loads(line)
        name = record["case"]
        p = record["request"]["input"]["payload"]
        result = record["response"]["result"]
        rows = result["assignments"]
        m = measure(p, rows)
        row = [name, result["resultStatus"], m["visits"], m["exams"], m["selected"], m["slots"],
               len(m["arrivalWaves"])]
        if not rows:
            summary.append(row + [""] * (len(summary[0]) - len(row)))
            continue
        waits = Counter()
        arrivals = {v["visitId"]: v["initialObservation"] for v in p["visits"]}
        ids = {v: f"P{i:03}" for i, v in enumerate(arrivals, 1)}
        last = {vid: (obs["atSec"], obs["locationId"]) for vid, obs in arrivals.items()}
        travel = {(e["fromLocationId"], e["toLocationId"]): e["selectedSec"] for e in p["travelEdges"]}
        schedule = [["模擬受檢者", "預約到場（分）", "順序", "站碼", "站名", "項目", "開始（分）",
                     "結束（分）", "移動（分）", "本項開始前等待（分）"]]
        for a in sorted(rows, key=lambda x: (arrivals[x["visitId"]]["atSec"], x["visitId"], x["startSec"])):
            v, st = a["visitId"], stations[a["checkpointId"]]
            end, loc = last[v]
            move = travel[loc, a["locationId"]]
            wait = a["startSec"] - end - move
            waits[v] += wait
            schedule.append([ids[v], arrivals[v]["atSec"] / 60, a["orderNo"], st.code, st.name, st.exam_name,
                             a["startSec"] / 60, a["endSec"] / 60, move / 60, wait / 60])
            last[v] = a["endSec"], a["locationId"]
        denominator = 60 * m["visits"]
        summary.append(row + [m["usedStations"], m["endSec"] / 60,
                              round(m["preWaitSec"] / denominator, 2), round(m["postWaitSec"] / denominator, 2),
                              round((m["preWaitSec"] + m["postWaitSec"]) / denominator, 2),
                              m["p95WaitSec"] / 60, m["maxWaitSec"] / 60, sum(t > 3600 for t in waits.values()),
                              round(m["travelSec"] / denominator, 2), round(m["staySec"] / denominator, 2)])
        write_csv(source.with_name(f"{source.stem}-{name}.csv"), schedule)
    write_csv(source.with_suffix(".csv"), summary)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", nargs="?", type=Path, default=TARGET / "v3-batch.jsonl")
    export(parser.parse_args().source)

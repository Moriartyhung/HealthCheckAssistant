"""Builds the report tables (markdown) from the raw JSONL records in docs/v2.3-scheduler-experiments/.

usage: summarize.py <experiment dir>   -> prints markdown; nothing is edited by hand.
"""
import json
import os
import statistics
import sys
from collections import defaultdict

D = sys.argv[1]
S = ["MIN_TOTAL_WAITING_TIME", "MIN_MAKESPAN", "MIN_MAX_WAITING_TIME", "MIN_TOTAL_TARDINESS"]
SN = {"MIN_TOTAL_WAITING_TIME": "總等待", "MIN_MAKESPAN": "場次完工", "MIN_MAX_WAITING_TIME": "最長等待",
      "MIN_TOTAL_TARDINESS": "總逾期"}
EN = {"v22warm": "V2.2", "v23warm": "V2.3"}
SCORE = {"MIN_TOTAL_WAITING_TIME": "totalWaitingSec", "MIN_MAKESPAN": "makespanSec",
         "MIN_MAX_WAITING_TIME": "maxWaitingSec", "MIN_TOTAL_TARDINESS": "totalTardinessSec"}


def base_score(r):
    return r["baselineMetrics"][SCORE[r["strategy"]]]
ST = {"OPTIMAL": "最佳", "FEASIBLE": "可行", "UNKNOWN": "無解", None: "—"}


def load(name):
    p = os.path.join(D, name)
    return [json.loads(l) for l in open(p)] if os.path.exists(p) else []


def fmt(x):
    return "—" if x is None else f"{x:,}"


def pct(a, b):
    return "—" if a is None or not b else f"{(b - a) / b * 100:+.1f}%".replace("+", "−", 1) if a <= b else f"+{(a - b) / b * 100:.1f}%"


def initial_tables():
    rows = load("initial-matrix.jsonl") + load("initial-extra.jsonl") + load("initial-quiet.jsonl") + load("initial-r3.jsonl")
    out = []
    # 100 people, 90 s, 3 seeds
    quiet = [r for r in rows if r.get("tag") == "quiet"]
    core = quiet or [r for r in rows if r["fixture"] == "integrated-scale-100.json" and r["wall"] == 90
                     and r["workers"] == 2 and not r.get("tag")]
    out.append("### 100 人、90 秒、2 workers、三次（seed 1/2/3）" + ("（無其他負載時重跑）" if quiet else "") + "\n")
    out.append("| 策略 | 一般派工 | V2.2 最佳／中位／最差 | V2.3 最佳／中位／最差 | V2.3 Best Bound | V2.3 Gap（中位） | V2.3 狀態 | 驗算 |")
    out.append("|---|---:|---|---|---:|---:|---|---|")
    for s in S:
        rs = {e: sorted([r for r in core if r["strategy"] == s and r["engine"] == e], key=lambda r: r["seed"])
              for e in EN}
        base = base_score((rs["v23warm"] or rs["v22warm"])[0]) if (rs["v23warm"] or rs["v22warm"]) else None
        cells = []
        for e in EN:
            sc = [r.get("score") for r in rs[e] if r.get("score") is not None]
            cells.append(f"{fmt(min(sc))}／{fmt(int(statistics.median(sc)))}／{fmt(max(sc))}" if sc else "—")
        v = rs["v23warm"]
        bounds = sorted({r.get("bound") for r in v})
        gaps = [float(r["gap"]) for r in v if r.get("gap")]
        status = "、".join(ST.get(r.get("status"), r.get("status")) for r in v)
        times = "、".join(f"{r['seconds']}s" for r in v)
        ok = all(r.get("pythonCheck") == "PASSED" and r.get("objectiveMatches") for r in rs["v22warm"] + v)
        out.append(f"| {SN[s]} | {fmt(base)} | {cells[0]} | {cells[1]} | {'/'.join(bounds)} | "
                   f"{statistics.median(gaps) * 100:.2f}% | {status}（{times}） | {'通過' if ok else '未通過'} |")
    # every size and budget
    out.append("\n### 各人數、各時間預算（seed 1，2 workers）\n")
    out.append("| 情境 | 預算 | 策略 | 一般派工 | V2.2 | V2.3 | V2.3 狀態 | V2.3 Gap | V2.3 相對 V2.2 |")
    out.append("|---|---:|---|---:|---:|---:|---|---:|---:|")
    fixtures = ["integrated-cohort-10.json", "integrated-scale-010.json", "integrated-scale-030.json",
                "integrated-scale-050.json", "integrated-scale-100.json"]
    for fx in fixtures:
        for w in (5, 30, 90):
            for s in S:
                def find(e, tags):
                    for tag in tags:
                        for r in rows:
                            if (r["fixture"] == fx and r["wall"] == w and r["strategy"] == s and r["engine"] == e
                                    and r["seed"] == 1 and r["workers"] == 2 and (r.get("tag") or "") == tag):
                                return r
                    return None
                # V2.3 rows re-run after the lower-bound speed fix (report §9) replace the first run ("r2")
                pick = {"v22warm": find("v22warm", ["", "quiet"]), "v23warm": find("v23warm", (["r3"] if w < 60 else []) + ["r2", "", "quiet"])}
                if not all(pick.values()):
                    continue
                a, b = pick["v22warm"], pick["v23warm"]
                out.append(f"| {fx.replace('.json', '').replace('integrated-', '')} | {w} | {SN[s]} | "
                           f"{fmt(base_score(b))} | {fmt(a.get('score'))} | {fmt(b.get('score'))} | "
                           f"{ST.get(b.get('status'), b.get('status'))} | "
                           f"{float(b['gap']) * 100:.1f}% | {pct(b.get('score'), a.get('score'))} |"
                           if b.get('gap') else f"{a.get('status')}/{b.get('status')} | — | — |")
    # ablation
    abl = [r for r in rows if (r.get("tag") and r["tag"] not in ("r2", "r3", "quiet")) or r["workers"] == 1]
    if abl:
        out.append("\n### 消融與 worker 數（100 人、90 秒、seed 1）\n")
        out.append("| 設定 | 策略 | 目標值 | 狀態 | Bound |")
        out.append("|---|---|---:|---|---:|")
        for r in abl:
            if r["fixture"] != "integrated-scale-100.json":
                continue
            name = r.get("tag") or f"{r['workers']} worker"
            out.append(f"| {name} | {SN[r['strategy']]} | {fmt(r.get('score'))} | {ST.get(r.get('status'))} | "
                       f"{r.get('bound')} |")
    return "\n".join(out)


def dynamic_tables():
    rows = load("dynamic.jsonl")
    out = []
    names = {"A": "A 規則式順延", "B1": "B1 V2.2 整合流程", "B2": "B2 V2.2 模型（每次完成都重排）",
             "C": "C V2.3"}
    by = defaultdict(list)
    for r in rows:
        by[(r["size"], r["scenario"])].append(r)
    for (size, sc), rs in sorted(by.items()):
        rs = [r for r in rs if r.get("seed", 1) == 1]
        out.append(f"\n#### {int(size)} 人－{sc}\n")
        out.append("| 方法 | 完工 | 總等待 | 最長等待 | 逾期人數／秒 | 重排（套用） | 下一站變更 | 順序變更 | ≥5 分鐘移動 | 單次平均／最長 | 累積運算 | 驗算 |")
        out.append("|---|---:|---:|---:|---|---|---:|---:|---:|---|---:|---|")
        order = {"A": 0, "B1": 1, "B2": 2, "C": 3}
        for r in sorted(rs, key=lambda r: (order[r["policy"]], r["wall"], -r["workers"], r.get("tag") or "")):
            m, c = r["metrics"], r["changes"]
            label = names[r["policy"]]
            if r["policy"] in ("B1", "B2", "C"):
                label += (f"（{r['wall']} 秒" + (f"、{r['workers']} workers" if r["policy"] == "C" else "")
                          + ("、無穩定機制" if r.get("tag") == "raw" else "")
                          + ("、產品設定" if r.get("tag") == "product" else "")
                          + ("、多目標" if r.get("tag") == "wait2" else "")
                          + ("、產品設定＋多目標（現行產品）" if r.get("tag") == "product2" else "") + "）")
            out.append(f"| {label} | {fmt(m['makespanSec'])} | {fmt(m['totalWaitingSec'])} | {fmt(m['maxWaitingSec'])} | "
                       f"{m['tardyVisits']}／{fmt(m['totalTardinessSec'])} | {r['replans']}（{r['appliedReplans']}） | "
                       f"{c['nextStationChanged']} | {c['orderChanged']} | {c['tasksMoved5min']} | "
                       f"{r['solveSecMean']}／{r['solveSecMax']} 秒 | {r['solveSecTotal']} 秒 | "
                       f"{'通過' if not r['check'] else '未通過'} |")
    return "\n".join(out)


def time_to_quality_table():
    """Q7: the shortest V2.3 budget that already matches V2.2's 90-second result (same fixture, strategy, seed 1, 2 workers)."""
    rows = load("initial-matrix.jsonl") + load("initial-r3.jsonl") + load("initial-quiet.jsonl")

    def find(fx, e, w, s):
        tags = (["r3"] if e == "v23warm" and w < 60 else []) + ["r2", ""]
        for tag in tags:
            for r in rows:
                if (r["fixture"] == fx and r["engine"] == e and r["wall"] == w and r["strategy"] == s and r["seed"] == 1
                        and r["workers"] == 2 and (r.get("tag") or "") == tag and r.get("score") is not None):
                    return r
        return None
    out = ["| 情境 | 策略 | V2.2（90 秒） | V2.3 5 秒 | V2.3 30 秒 | V2.3 90 秒 | V2.3 達到 V2.2 90 秒品質所需預算 |",
           "|---|---|---:|---:|---:|---:|---|"]
    for fx in ["integrated-scale-010.json", "integrated-scale-030.json", "integrated-scale-050.json", "integrated-scale-100.json"]:
        for s in S:
            ref = find(fx, "v22warm", 90, s)
            quiet = sorted(r["score"] for r in rows if r.get("tag") == "quiet" and r["fixture"] == fx
                           and r["engine"] == "v22warm" and r["strategy"] == s and r.get("score") is not None)
            if quiet:   # 100 people: the first matrix ran under CPU contention, so use the quiet three-run median
                ref = {"score": int(statistics.median(quiet)), "status": "FEASIBLE"}
            if ref is None:
                continue
            got = {w: find(fx, "v23warm", w, s) for w in (5, 30, 90)}
            need = next((f"{w} 秒" + (f"（實際 {got[w]['seconds']} 秒，已證明最佳）" if got[w].get("status") == "OPTIMAL" else "")
                         for w in (5, 30, 90) if got[w] and got[w]["score"] <= ref["score"]), "90 秒內未達到")
            cell = lambda r: "—" if r is None else f"{r['score']:,}" + ("＊" if r.get("status") == "OPTIMAL" else "")
            out.append(f"| {fx[11:-5]} | {SN[s]} | {cell(ref)} | {cell(got[5])} | {cell(got[30])} | {cell(got[90])} | {need} |")
    out.append("\n＊＝已證明最佳（OPTIMAL）；—＝該預算內未回傳可行解（UNKNOWN）。同一台雲端 2 vCPU、2 workers、seed 1；V2.3 取修正下界計算後的重跑紀錄（5／30 秒優先 r3，其次 r2）；100 人的 V2.2 參考值為無其他負載時三次重跑的中位數。")
    return "\n".join(out)


def dynamic_final_table():
    """Every scenario, seed 1, one row per method (A, B1, B2 1 s, C research 3 s, C product), change against A."""
    rows = [r for r in load("dynamic.jsonl") if r["seed"] == 1]
    methods = [("B1", None, 10, None, "B1 V2.2 整合流程"), ("B2", None, 1, None, "B2 V2.2 每次完成都重排"),
               ("C", None, 3, 2, "C V2.3 研究設定"), ("C", "product2", 10, 2, "C V2.3 產品設定")]
    names = {"single_delay": "單一延誤", "multi_delay": "多項延誤", "station_pause": "瓶頸站暫停",
             "late_arrival": "遲到", "no_show": "缺席", "combined": "混合事件"}
    out = ["| 情境 | 方法 | 完工（相對 A） | 總等待（相對 A） | 最長等待 | 逾期人數 | 重排（套用） | 下一站變更 | 累積運算 |",
           "|---|---|---:|---:|---:|---:|---|---:|---:|"]
    for size in ("030", "100"):
        for sc in names:
            a = next((r for r in rows if r["size"] == size and r["scenario"] == sc and r["policy"] == "A"), None)
            if a is None:
                continue
            am = a["metrics"]
            out.append(f"| {int(size)} 人／{names[sc]} | A 規則式順延 | {am['makespanSec']:,} | {am['totalWaitingSec']:,} | "
                       f"{am['maxWaitingSec']:,} | {am['tardyVisits']} | 0（0） | 0 | 0 秒 |")
            for pol, tag, wall, workers, label in methods:
                r = next((r for r in rows if r["size"] == size and r["scenario"] == sc and r["policy"] == pol
                          and r.get("tag") == tag and r["wall"] == wall and (workers is None or r["workers"] == workers)), None)
                if r is None:
                    out.append(f"| | {label} | 未執行 | | | | | | |")
                    continue
                m = r["metrics"]
                rel = lambda k: f"{m[k]:,}（{(m[k] - am[k]) / am[k] * 100:+.1f}%）"
                out.append(f"| | {label}（{wall} 秒） | {rel('makespanSec')} | {rel('totalWaitingSec')} | {m['maxWaitingSec']:,} | "
                           f"{m['tardyVisits']} | {r['replans']}（{r['appliedReplans']}） | {r['changes']['nextStationChanged']} | "
                           f"{r['solveSecTotal']:.0f} 秒 |")
    return "\n".join(out)


def dynamic_seed_table():
    """Three disruption seeds for the two multi-event scenarios: change against A of the same seed."""
    rows = load("dynamic.jsonl")
    label = {("A", ""): "A 規則式順延", ("B1", ""): "B1 V2.2 整合流程", ("B2", ""): "B2 V2.2 模型（每次完成都重排，1 秒）",
             ("C", ""): "C V2.3（3 秒，只最佳化完工）",
             ("C", "product"): "C V2.3 產品設定（10 秒，只最佳化完工）", ("C", "wait2"): "C V2.3 多目標（10 秒）",
             ("C", "product2"): "C V2.3 產品設定＋多目標（10 秒，現行產品）"}  # noqa
    out = ["| 情境 | 方法 | 種子數 | 完工（相對 A，平均） | 總等待（相對 A，平均） | 每次套用的下一站變更（平均） |",
           "|---|---|---:|---:|---:|---:|"]
    for size in ("030", "100"):
        for sc in ("multi_delay", "combined"):
            base = {r["seed"]: r["metrics"] for r in rows if r["size"] == size and r["scenario"] == sc
                    and r["policy"] == "A"}
            for (pol, tag), name in label.items():
                pick = [r for r in rows if r["size"] == size and r["scenario"] == sc and r["policy"] == pol
                        and (r.get("tag") or "") == tag and r["seed"] in base
                        and (pol != "C" or tag or (r["wall"] == 3 and r["workers"] == 2))
                        and (pol != "B2" or r["wall"] == 1)]
                if not pick or pol == "A":
                    continue
                dm = [(r["metrics"]["makespanSec"] - base[r["seed"]]["makespanSec"]) / base[r["seed"]]["makespanSec"] for r in pick]
                dw = [(r["metrics"]["totalWaitingSec"] - base[r["seed"]]["totalWaitingSec"]) / base[r["seed"]]["totalWaitingSec"] for r in pick]
                ch = [r["changes"]["nextStationChanged"] / max(1, r["appliedReplans"]) for r in pick]
                out.append(f"| {int(size)} 人／{sc} | {name} | {len(pick)} | {sum(dm) / len(dm) * 100:+.1f}% | "
                           f"{sum(dw) / len(dw) * 100:+.1f}% | {sum(ch) / len(ch):.1f} |")
    return "\n".join(out)


def summary_json(conclusions):
    """Data file of the Admin Web panel (frontend/public/v23-research-summary.json)."""
    rows = load("initial-matrix.jsonl") + load("initial-extra.jsonl") + load("initial-quiet.jsonl")
    lbs = json.load(open(os.path.join(D, "lower-bounds.json")))
    best = defaultdict(lambda: None)
    for r in rows:
        # Default V2.3 configuration only: ablation runs (noscale, nopool, ...) are a different model setting.
        if r.get("score") is None or r["strategy"] != "MIN_MAKESPAN" or r["engine"] != "v23warm" \
                or r.get("tag") not in (None, "", "quiet", "r2", "r3"):
            continue
        fx = r["fixture"].replace(".json", "")
        best[fx] = r["score"] if best[fx] is None else min(best[fx], r["score"])
    lower = []
    for lb in lbs:
        b = best[lb["fixture"]]
        lower.append({"fixture": lb["fixture"].replace("integrated-", ""), "visits": lb["visits"],
                      "makespanLowerBoundSec": lb["makespanLowerBoundSec"], "bestMakespanSec": b,
                      "gapPercent": None if b is None else round((b - lb["makespanLowerBoundSec"]) / b * 100, 1)})
    quiet = [r for r in rows if r.get("tag") == "quiet"]
    core = quiet or [r for r in rows if r["fixture"] == "integrated-scale-100.json" and r["wall"] == 90
                     and r["workers"] == 2 and not r.get("tag")]
    init = []
    for s in S:
        trip = {}
        for e in EN:
            sc = sorted(r["score"] for r in core if r["strategy"] == s and r["engine"] == e and r.get("score") is not None)
            trip[e] = {"best": sc[0], "median": int(statistics.median(sc)), "worst": sc[-1]} if sc else None
        v = [r for r in core if r["strategy"] == s and r["engine"] == "v23warm"]
        init.append({"strategy": s, "label": SN[s], "baseline": base_score(v[0]) if v else 0,
                     "v22": trip["v22warm"], "v23": trip["v23warm"], "v23Bound": max((r.get("bound") or "0" for r in v),
                                                                                    key=float) if v else None,
                     "v23Status": "、".join(ST.get(r.get("status"), r.get("status")) for r in v)})
    # One fixed event sequence (combined scenario, seed 1, 2 workers); one row per method so nothing is mixed.
    wanted = [("A", 0, None, "A 規則式順延"), ("B1", 10, None, "B1 V2.2 整合流程（10 秒）"),
              ("B2", 1, None, "B2 V2.2 每次完成都重排（1 秒）"), ("B2", 10, None, "B2 V2.2 每次完成都重排（10 秒）"),
              ("C", 3, None, "C V2.3 研究設定（3 秒）"), ("C", 10, "product2", "C V2.3 產品參數模擬（10 秒）")]
    runs = {(r["size"], r["policy"], r["wall"], r.get("tag")): r for r in load("dynamic.jsonl")
            if r["scenario"] == "combined" and r["seed"] == 1 and (r["policy"] != "C" or r["workers"] == 2)}
    dyn = []
    for size in ("030", "100"):
        for policy, wall, tag, label in wanted:
            r = runs.get((size, policy, wall, tag))
            if r is None:
                continue
            m, c = r["metrics"], r["changes"]
            dyn.append({"size": size, "scenario": "混合事件", "label": label, "makespanSec": m["makespanSec"],
                        "totalWaitingSec": m["totalWaitingSec"], "maxWaitingSec": m["maxWaitingSec"],
                        "tardyVisits": m["tardyVisits"], "replans": r["replans"], "appliedReplans": r["appliedReplans"],
                        "nextStationChanged": c["nextStationChanged"], "solveSecTotal": r["solveSecTotal"]})
    return {"generatedAt": __import__("datetime").date.today().isoformat(),
            "environment": "雲端工作區 2 vCPU、OR-Tools 9.15.6755、2 workers（初排 90 秒）",
            "lowerBounds": lower, "initial100": init, "dynamic": dyn, "conclusions": conclusions}


if __name__ == "__main__":
    if len(sys.argv) > 2 and sys.argv[2] == "--json":
        conclusions = json.load(open(sys.argv[3]))
        print(json.dumps(summary_json(conclusions), ensure_ascii=False, indent=1))
    else:
        print(initial_tables())
        print(dynamic_tables())
        print(dynamic_seed_table())

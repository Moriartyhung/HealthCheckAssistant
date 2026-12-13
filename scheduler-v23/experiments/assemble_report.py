"""Assemble docs/V2.3_SCHEDULER_RESEARCH_REPORT.md from docs/v2.3-report-parts/*.md and the generated tables."""
import io
import json
import os
import sys
from contextlib import redirect_stdout

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "../.."))
D = os.path.join(ROOT, "docs/v2.3-scheduler-experiments")
sys.argv = [sys.argv[0], D]
import summarize as S  # noqa: E402

parts = sorted(os.listdir(os.path.join(ROOT, "docs/v2.3-report-parts")))
body = "\n\n".join(open(os.path.join(ROOT, "docs/v2.3-report-parts", p)).read().strip() for p in parts
                   if p[0].isdigit() and not p.startswith("00-") and not p.startswith("07b"))
summary = open(os.path.join(ROOT, "docs/v2.3-report-parts/00-summary.md")).read().strip()
head = open(os.path.join(ROOT, "docs/v2.3-report-parts/head.md")).read().strip()

init = S.initial_tables()
core, rest = init.split("### 各人數", 1)
sizes, abl = ("### 各人數" + rest).split("### 消融", 1) if "### 消融" in rest else ("### 各人數" + rest, "")
abl_table = abl.split("\n", 1)[1].strip() if abl else ""

ms = json.load(open(os.path.join(D, "model-size.json")))
lines = ["| 人數 | 策略 | V2.2 變數／布林／限制 | V2.3 變數／布林／限制 |", "|---|---|---|---|"]
for r in ms:
    if r["size"] in ("010", "030", "050", "100"):
        a, b = r["v22"], r["v23"]
        lines.append(f"| {int(r['size'])} | {S.SN[r['strategy']]} | {a['variables']:,}／{a['booleans']:,}／{a['constraints']:,} | "
                     f"{b['variables']:,}／{b['booleans']:,}／{b['constraints']:,} |")
lines.append("\nV2.3 每種策略共用同一個模型（四種指標都建立，只是最小化不同的一項）；開始時間定義域 14,401→961。")
model_size = "\n".join(lines)

lb = json.load(open(os.path.join(D, "lower-bounds.json")))
best = {}
rows = S.load("initial-matrix.jsonl") + S.load("initial-quiet.jsonl") + S.load("initial-extra.jsonl") + S.load("initial-r3.jsonl")
for r in rows:
    # Default configuration only; ablation runs (noscale, nopool, ...) use a different model setting.
    if r["strategy"] == "MIN_MAKESPAN" and r.get("score") is not None and r.get("tag") in (None, "", "quiet", "r2", "r3"):
        k = (r["fixture"].replace(".json", ""), r["engine"])
        best[k] = min(best.get(k, 10 ** 9), r["score"])
t = ["| 情境 | 人數 | 個人下界 B1 | 瓶頸資源（容量） | 能量下界 B2 | ERD 精確下界 B3 | **場次完工下界** | V2.3 最佳 | V2.2 最佳 | 一般派工 | V2.3 距下界 |",
     "|---|---:|---:|---|---:|---:|---:|---:|---:|---:|---:|"]
t_note = "「V2.3 最佳」「V2.2 最佳」取預設設定在所有預算、所有重複中的最佳值，不含 §6 的消融實驗；距下界以 (解－界)/解 計算。"
for x in lb:
    g = max(x["groups"], key=lambda g: max(g["energyBound"], g["erdBound"] or 0))
    fx = x["fixture"]
    b3, b2 = best.get((fx, "v23warm")), best.get((fx, "v22warm"))
    base = next((r["baselineMetrics"]["makespanSec"] for r in rows if r["fixture"] == fx + ".json"), None)
    gap = "—" if b3 is None else ("**已證明最佳**" if b3 == x["makespanLowerBoundSec"] else f"{(b3 - x['makespanLowerBoundSec']) / b3 * 100:.1f}%")
    t.append(f"| {fx.replace('integrated-', '')} | {x['visits']} | {x['personBoundSec']:,} | {'+'.join(g['stations'])}（{g['capacity']}） | "
             f"{g['energyBound']:,} | {S.fmt(g['erdBound'])} | **{x['makespanLowerBoundSec']:,}** | {S.fmt(b3)} | {S.fmt(b2)} | {S.fmt(base)} | {gap} |")
lb_table = "\n".join(t) + "\n\n" + t_note
joint = S.load("lower-bound-joint.jsonl")
if joint:
    lb_table += "\n\n聯合放鬆（身體測量、血壓、心電圖三站＋前後順序＋每人不重疊，300 秒）：\n\n| 情境 | 放鬆問題的可行解 | 證明的界 |\n|---|---:|---:|\n" + \
        "\n".join(f"| {j['fixture'].replace('.json', '')} | {j['relaxationIncumbentSec']:,.0f} | {j['provenBoundSec']:,.0f} |" for j in joint)

dyn = S.dynamic_tables() + "\n\n#### 三種事件種子（多項延誤、混合事件），相對同一種子的 A\n\n" + S.dynamic_seed_table()
pareto = S.load("pareto.jsonl")
if pareto:
    pt = ["| 條件 | 狀態 | 場次完工 | 總等待 | 平均等待 | 最長等待 | 總逾期 |", "|---|---|---:|---:|---:|---:|---:|"]
    for p in pareto:
        cap = "、".join(f"{'完工' if k == 'makespan' else '總等待'} ≤ {v:,}" for k, v in p["cap"].items())
        goal = "最小化總等待" if p["primary"] == "totalWaiting" else "最小化完工"
        m = p.get("metrics")
        pt.append(f"| {goal}，{cap} | {p['status']} | " + (f"{m['makespan']:,} | {m['totalWaiting']:,} | {m['totalWaiting'] / 100 / 60:.1f} 分 | {m['maxWaiting']:,} | {m['totalTardiness']:,} |" if m else "— | — | — | — | — |"))
    pareto_table = "\n".join(pt)
else:
    pareto_table = "（尚無資料）"

report = head + "\n\n" + summary + "\n\n" + body
for key, val in (("<!-- TIME-TO-QUALITY -->", S.time_to_quality_table()), ("<!-- INITIAL-TABLES -->", core.strip() + "\n\n" + sizes.strip()), ("<!-- ABLATION -->", abl_table),
                 ("<!-- MODEL-SIZE -->", model_size), ("<!-- LB-TABLE -->", lb_table),
                 ("<!-- DYNAMIC-RESULTS -->", "### 7.5 結果\n\n" + dyn + "\n\n" + open(os.path.join(ROOT, "docs/v2.3-report-parts/07b-dynamic-reading.md")).read().strip() if os.path.exists(os.path.join(ROOT, "docs/v2.3-report-parts/07b-dynamic-reading.md")) else dyn),
                 ("<!-- PARETO -->", pareto_table)):
    report = report.replace(key, val)
open(os.path.join(ROOT, "docs/V2.3_SCHEDULER_RESEARCH_REPORT.md"), "w").write(report + "\n")
print("ok", len(report))

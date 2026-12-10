"""Product-path acceptance tables (V22SchedulingAcceptanceTest records): V2.2 vs V2.3 on the same machine.

usage: acceptance_tables.py <v22 results.jsonl> <v23 results.jsonl>   -> markdown on stdout
Every number comes from the records; the Java column is the product's own independent verification.
"""
import json
import statistics
import sys

S = ["MIN_TOTAL_WAITING_TIME", "MIN_MAKESPAN", "MIN_MAX_WAITING_TIME", "MIN_TOTAL_TARDINESS"]
SN = {"MIN_TOTAL_WAITING_TIME": "總等待", "MIN_MAKESPAN": "場次完工", "MIN_MAX_WAITING_TIME": "最長等待",
      "MIN_TOTAL_TARDINESS": "總逾期"}
ST = {"OPTIMAL": "最佳", "FEASIBLE": "可行", "UNKNOWN": "無解", "COMPLETE": "完成"}


def load(p):
    return [json.loads(l) for l in open(p, encoding="utf-8-sig") if l.strip()]


def pct(base, value, relative=False):
    if base is None or value is None:
        return "—"
    if relative and base == value:
        return "相同"
    if base == 0:
        return "基準已為 0" if value == 0 else f"+{value:,}"
    d = (base - value) / base * 100
    return f"−{d:.1f}%" if d > 0 else ("0%" if d == 0 else f"+{-d:.1f}%")


def gap(r):
    g = r.get("relativeGap")
    return "—" if g in (None, "") else f"{float(g) * 100:.1f}%"


def secs(r):
    v = r.get("solverRuntimeSec")
    return f"{float(v):.1f}" if v not in (None, "") else f"{r['elapsedMs'] / 1000:.1f}"


def row(rows, size, run, strategy):
    return next((r for r in rows if r["cohort"] == size and r["run"] == run and r["strategy"] == strategy), None)


def main(p22, p23):
    a, b = load(p22), load(p23)
    out = ["| 人數 | 策略 | 一般派工 | V2.2 | V2.2 改善 | V2.2 秒 | V2.2 狀態／界限／Gap | V2.3 | V2.3 改善 | V2.3 秒 | V2.3 狀態／界限／Gap | V2.3 相對 V2.2 | Java（V2.2／V2.3） | 可套用 |",
           "|---:|---|---:|---:|---:|---:|---|---:|---:|---:|---|---:|---|---|"]
    for size in (10, 30, 50, 100):
        for s in S:
            x, y = row(a, size, 1, s), row(b, size, 1, s)
            if x is None or y is None:
                continue
            base = y["baselineObjectiveValue"]
            out.append(
                f"| {size} | {SN[s]} | {base:,} | {x['objectiveScore']:,} | {pct(base, x['objectiveScore'])} | {secs(x)} | "
                f"{ST.get(x['status'], x['status'])}／{x.get('bestBound') or '—'}／{gap(x)} | {y['objectiveScore']:,} | "
                f"{pct(base, y['objectiveScore'])} | {secs(y)} | {ST.get(y['status'], y['status'])}／{y.get('bestBound') or '—'}／{gap(y)} | "
                f"{pct(x['objectiveScore'], y['objectiveScore'], True)} | {x['javaValidation']}／{y['javaValidation']} | "
                f"{'是' if x['selectable'] else '否'}／{'是' if y['selectable'] else '否'} |")
    out.append("\n100 人三次（最佳／中位／最差；秒數為三次的求解秒數）：\n")
    out.append("| 策略 | 一般派工 | V2.2 | V2.2 狀態 | V2.2 秒 | V2.3 | V2.3 狀態 | V2.3 秒 | V2.3 界限 | V2.3 Gap（中位） | 中位數相對 V2.2 | Java |")
    out.append("|---|---:|---|---|---|---|---|---|---:|---:|---:|---|")
    for s in S:
        xs = [r for r in a if r["cohort"] == 100 and r["strategy"] == s]
        ys = [r for r in b if r["cohort"] == 100 and r["strategy"] == s]
        if not xs or not ys:
            continue
        tri = lambda rs: "／".join(f"{v:,}" for v in (min(r["objectiveScore"] for r in rs),
                                                      int(statistics.median(r["objectiveScore"] for r in rs)),
                                                      max(r["objectiveScore"] for r in rs)))
        st = lambda rs: "、".join(ST.get(r["status"], r["status"]) for r in sorted(rs, key=lambda r: r["run"]))
        sc = lambda rs: "、".join(secs(r) for r in sorted(rs, key=lambda r: r["run"]))
        mx = statistics.median(r["objectiveScore"] for r in xs)
        my = statistics.median(r["objectiveScore"] for r in ys)
        gaps = [float(r["relativeGap"]) for r in ys if r.get("relativeGap") not in (None, "")]
        java = "全部通過" if all(r["javaValidation"] == "PASSED" for r in xs + ys) else "有未通過"
        out.append(f"| {SN[s]} | {ys[0]['baselineObjectiveValue']:,} | {tri(xs)} | {st(xs)} | {sc(xs)} | {tri(ys)} | {st(ys)} | {sc(ys)} | "
                   f"{max((r.get('bestBound') or '0' for r in ys), key=float)} | "
                   f"{statistics.median(gaps) * 100:.1f}% | {pct(mx, my, True)} | {java} |")
    worse = [r for r in a + b if r.get("errorCode") == "WORSE_THAN_BASELINE"]
    out.append(f"\n保底機制觸發（WORSE_THAN_BASELINE）：{len(worse)} 列。")
    print("\n".join(out))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])

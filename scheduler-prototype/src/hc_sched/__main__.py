"""命令列：
  python -m hc_sched generate --patients 20 --seed 20261110 -o data/synthetic/x.json
  python -m hc_sched solve data/synthetic/x.json -o out/x.result.json
  python -m hc_sched check data/synthetic/x.json out/x.result.json
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from .checker import check_result
from .solve import solve
from .synthetic import DEFAULT_SEED, generate, write_scenario


def _load(p: str) -> dict:
    return json.loads(Path(p).read_text(encoding="utf-8"))


def _dump(obj: dict, out: str | None) -> None:
    text = json.dumps(obj, ensure_ascii=False, indent=2) + "\n"
    if out:
        Path(out).parent.mkdir(parents=True, exist_ok=True)
        Path(out).write_text(text, encoding="utf-8", newline="\n")
    else:
        sys.stdout.write(text)


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(prog="hc_sched")
    sub = ap.add_subparsers(dest="cmd", required=True)
    g = sub.add_parser("generate")
    g.add_argument("--patients", type=int, required=True)
    g.add_argument("--seed", type=int, default=DEFAULT_SEED)
    g.add_argument("-o", "--out")
    s = sub.add_parser("solve")
    s.add_argument("input")
    s.add_argument("-o", "--out")
    c = sub.add_parser("check")
    c.add_argument("input")
    c.add_argument("result")
    a = ap.parse_args(argv)

    if a.cmd == "generate":
        data = generate(a.patients, a.seed)
        if a.out:
            write_scenario(a.out, data)
        else:
            _dump(data, None)
        return 0
    if a.cmd == "solve":
        res = solve(_load(a.input))
        _dump(res, a.out)
        print(f"status={res['status']} time={res['timing'].get('totalSec')}s", file=sys.stderr)
        return 0 if res["status"] in ("OPTIMAL", "FEASIBLE") else 2
    rep = check_result(_load(a.input), _load(a.result))
    _dump(rep.to_dict(), None)
    return 0 if rep.ok else 1


if __name__ == "__main__":
    raise SystemExit(main())

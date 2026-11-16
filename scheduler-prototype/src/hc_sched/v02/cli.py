"""v0.2 求解 CLI（Java SolverAdapter 的程序邊界）。

  stdin   一份完整 UTF-8 v0.2 input JSON（原始 bytes，不做任何轉換）
  stdout  一份完整 UTF-8 v0.2 result JSON；只在 exit 0 時輸出，且一次寫完，不混入任何其他文字
  stderr  診斷，每行一個 JSON 物件（驗證／checker 代碼、模型統計等）
  exit 0  已產生完整 result（任何 resultStatus 都是 0；不代表 Java 驗收通過）
  exit 1  程序異常（stdout 空白）
  exit 2  輸入無法綁定成 result（無法解析或缺 envelope／run 等必要欄位；stdout 空白）

用法：
  python -m hc_sched.v02.cli < input.json > result.json 2> diagnostics.jsonl
  --synthetic-selection-evidence FILE   測試用非 wire 選做核實 port（JSON：{"taskId": "ref"}）
  --scale gcd|none                       無損 GCD 縮放（預設 gcd）或不縮放
"""
from __future__ import annotations

import argparse
import json
import sys
import traceback
from typing import BinaryIO, TextIO

from .solve import EXIT_INTERNAL, EXIT_OK, solve_bytes
from .validate import SyntheticSelectionEvidence


def _err(stream: TextIO, obj: dict) -> None:
    stream.write(json.dumps(obj, ensure_ascii=False, separators=(",", ":")) + "\n")


def run(argv: list[str], stdin: BinaryIO, stdout: BinaryIO, stderr: TextIO) -> int:
    ap = argparse.ArgumentParser(prog="hc_sched.v02.cli", add_help=True)
    ap.add_argument("--synthetic-selection-evidence", metavar="FILE")
    ap.add_argument("--scale", choices=("gcd", "none"), default="gcd")
    args = ap.parse_args(argv)
    try:
        evidence = None
        if args.synthetic_selection_evidence:
            with open(args.synthetic_selection_evidence, encoding="utf-8") as fh:
                evidence = SyntheticSelectionEvidence(json.load(fh))
        data = stdin.read()
        outcome = solve_bytes(data, selection_evidence=evidence, scale_mode=args.scale)
        for d in outcome.diagnostics:
            _err(stderr, d)
        if outcome.exit_code != EXIT_OK or outcome.result is None:
            _err(stderr, {"stage": "cli", "code": "RESULT_NOT_PRODUCED", "exitCode": outcome.exit_code})
            return outcome.exit_code
        payload = json.dumps(outcome.result, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        _err(stderr, {"stage": "cli", "code": "RESULT_WRITTEN", "resultStatus": outcome.result["resultStatus"],
                      "bytes": len(payload)})
        stdout.write(payload)
        stdout.flush()
        return EXIT_OK
    except Exception as exc:  # noqa: BLE001 — 任何例外都不得寫出半個 stdout
        _err(stderr, {"stage": "cli", "code": "INTERNAL_ERROR", "type": type(exc).__name__,
                      "trace": traceback.format_exc(limit=5)})
        return EXIT_INTERNAL


def main() -> int:
    return run(sys.argv[1:], sys.stdin.buffer, sys.stdout.buffer, sys.stderr)


if __name__ == "__main__":
    raise SystemExit(main())

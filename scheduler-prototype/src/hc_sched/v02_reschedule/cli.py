"""實驗性重新排程 CLI（不是 v0.2 CLI；Java SolverAdapter 不應呼叫）。

  stdin   UTF-8 JSON：{"base": <v0.2 input 物件>, "overlay": <hc-reschedule/0.1-experimental 物件>}
  stdout  一份 hc-reschedule-result/0.1-experimental JSON（只在 exit 0 時輸出）
  stderr  每行一個 JSON 診斷
  exit 0 已產生結果；1 程序異常；2 外層 JSON 無法解析或缺 base／overlay
用法：python -m hc_sched.v02_reschedule.cli < request.json > result.json
"""
from __future__ import annotations

import json
import sys
import traceback

from .solve import reschedule


def run(stdin, stdout, stderr) -> int:
    try:
        req = json.loads(stdin.read().decode("utf-8"))
        if not isinstance(req, dict) or set(req) != {"base", "overlay"}:
            raise ValueError("request 必須恰為 {base, overlay}")
    except Exception as exc:  # noqa: BLE001
        stderr.write(json.dumps({"code": "REQUEST_UNBINDABLE", "type": type(exc).__name__}) + "\n")
        return 2
    try:
        o = reschedule(json.dumps(req["base"], ensure_ascii=False).encode("utf-8"), req["overlay"])
        for d in o.diagnostics:
            stderr.write(json.dumps(d, ensure_ascii=False) + "\n")
        stdout.write(json.dumps(o.result, ensure_ascii=False, separators=(",", ":")).encode("utf-8"))
        stdout.flush()
        return 0
    except Exception as exc:  # noqa: BLE001
        stderr.write(json.dumps({"code": "INTERNAL_ERROR", "type": type(exc).__name__,
                                 "trace": traceback.format_exc(limit=5)}) + "\n")
        return 1


if __name__ == "__main__":
    raise SystemExit(run(sys.stdin.buffer, sys.stdout.buffer, sys.stderr))

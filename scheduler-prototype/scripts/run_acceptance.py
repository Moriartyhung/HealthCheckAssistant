"""第一階段實際求解驗收：環境資訊、pytest（JUnit XML）、套件鎖定、效能紀錄。

用法（Windows PowerShell，在 scheduler-prototype 目錄）：
    .\\.venv\\Scripts\\python.exe scripts\\run_acceptance.py
輸出到 out/（不進 Git）：acceptance_env.json、pytest_output.txt、pytest_junit.xml、benchmark.json；
另更新 requirements-lock.txt。
"""
import json
import platform
import struct
import subprocess
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "out"
OUT.mkdir(exist_ok=True)
py = sys.executable

env = {
    "startedAtUtc": datetime.now(timezone.utc).isoformat(timespec="seconds"),
    "python": sys.version,
    "executable": py,
    "machine": platform.machine(),
    "pointerBits": struct.calcsize("P") * 8,
    "gilEnabled": getattr(sys, "_is_gil_enabled", lambda: True)(),
    "platform": platform.platform(),
}
try:
    import ortools
    from ortools.sat.python import cp_model  # noqa: F401
    env["ortools"] = ortools.__version__
except Exception as exc:  # 記錄實際錯誤，不假裝成功
    env["ortools"] = None
    env["ortoolsError"] = repr(exc)
(OUT / "acceptance_env.json").write_text(json.dumps(env, ensure_ascii=False, indent=2), encoding="utf-8")
print(json.dumps(env, ensure_ascii=False, indent=2))

freeze = subprocess.run([py, "-m", "pip", "freeze"], capture_output=True, text=True)
(ROOT / "requirements-lock.txt").write_text(freeze.stdout, encoding="utf-8", newline="\n")

t0 = time.perf_counter()
proc = subprocess.run([py, "-m", "pytest", "-rA", "-p", "no:cacheprovider", "--durations=0",
                       f"--junitxml={OUT / 'pytest_junit.xml'}"],
                      cwd=ROOT, capture_output=True, text=True, encoding="utf-8", errors="replace")
elapsed = time.perf_counter() - t0
(OUT / "pytest_output.txt").write_text(proc.stdout + "\n--- stderr ---\n" + proc.stderr +
                                       f"\n--- exit={proc.returncode} wall={elapsed:.1f}s ---\n",
                                       encoding="utf-8")
print(proc.stdout[-3000:])
print(f"pytest exit={proc.returncode} wall={elapsed:.1f}s")

bench = subprocess.run([py, str(ROOT / "scripts" / "run_benchmark.py")], cwd=ROOT,
                       capture_output=True, text=True, encoding="utf-8", errors="replace")
(OUT / "benchmark_output.txt").write_text(bench.stdout + "\n--- stderr ---\n" + bench.stderr +
                                          f"\n--- exit={bench.returncode} ---\n", encoding="utf-8")
print(bench.stdout[-2000:])
print("完成：結果在 out\\ 目錄")

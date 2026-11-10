"""產生 Java／Python 共用 fixture 逐案比較表：out/v02_shared_fixture_report.json。

Java 欄位取自 manifest（Codex 記錄的 Java 預期），本腳本只實際執行 Python。
"""
import json
import platform
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "src"))
sys.path.insert(0, str(ROOT / "tests" / "v02"))

from shared_fixtures import SOURCE_COMMIT, manifest, run_case  # noqa: E402

rows = [run_case(c).to_dict() for c in manifest()["cases"]]
summary = Counter(r["classification"] for r in rows)
out = {"sourceCommit": SOURCE_COMMIT, "python": sys.version, "platform": platform.platform(),
       "summary": dict(summary), "cases": rows}
(ROOT / "out").mkdir(exist_ok=True)
(ROOT / "out" / "v02_shared_fixture_report.json").write_text(json.dumps(out, ensure_ascii=False, indent=2),
                                                             encoding="utf-8")
for r in rows:
    print(f"{r['classification']:16s} {r['caseId']:42s} java={r['javaExpected']['status']}/{r['javaExpected']['code']}"
          f" python={r['python']['status']} {r['python']['contractCodes']}")
print(dict(summary))

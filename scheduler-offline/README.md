# 固定原型的第三階段覆蓋層

原型基準為 `daed618c771807c2d51896226f9ced43f5cca4b9`。下例從 Git 根目錄執行，使用新的測試目錄。原始 41 點的重跑使用乾淨匯出，03B 比較使用套用模型變更的匯出。

```powershell
$dest = 'backend/target/scheduler-stage03'
New-Item -ItemType Directory $dest
git -c core.autocrlf=false archive --format=tar "--output=$dest/prototype.tar" daed618 scheduler-prototype docs/v2/reference/checkpoint_utf8.txt
tar -xf "$dest/prototype.tar" -C $dest
git -c core.autocrlf=false apply --unidiff-zero "--directory=$dest" scheduler-offline/stage03b-model.patch
```

使用原型的鎖定依賴。一般 CPython 可將新匯出的 `scheduler-prototype/src` 設為 `PYTHONPATH`。Windows embeddable Python 使用獨立 runtime 的 `python314._pth` 指向該目錄及既有鎖定套件。令 `$py` 指向這個專用執行檔，從根目錄執行新模型測試，再從 backend 重跑歷史比較。

```powershell
& $py -B backend/src/test/benchmark/test_stage03_model.py
Set-Location backend
mvn -o "-Dtest=SyntheticCpsatBenchmarkTest" "-Dscheduler.benchmark=comparison" "-Dscheduler.cpsat.python=$py" test
```

比較結果預設寫至 `backend/target/synthetic-cpsat-benchmark.jsonl`，只包含合成彙總量測。建議指定獨立輸出，例如 `-Dscheduler.benchmark.output=target/stage03b-comparison.jsonl`，以保留原始效能基線。

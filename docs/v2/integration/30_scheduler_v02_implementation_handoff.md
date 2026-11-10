# v0.2 離線實作 Handoff

日期：2026-11-10。基底996e1e5；未核定正式業務／部署。此文件列下一階段建議新增／修改檔案，**本輪未建立任何程式、fixture或API**。A技術語意依28已收斂；B模型由Claude確認；C營運／醫療政策繼續待核定。27保留現有程式證據，28是新profile唯一規範，29是30組fixture驗收計畫。

## 1. 實作邊界與順序

1. 先由兩端獨立閱讀28，建立shared-contract-fixtures/hc-scheduler-0.2/下schema/input.schema.json、schema/result.schema.json、manifest.json，及F01～F30各自input.json／expected.json／必要candidate-result.json。schema與fixture是提議檔名，實作時以相同版本review凍結，不能各自修改golden湊結果。
2. Codex先Java strict parse、source completeness testport、Hash projections／raw timestamp lexical／L-U／candidate reference及獨立result validator；Claude平行做Python同schema/hash/parser/checker。兩端fixture-only，沒有transport／Oracle。
3. Claude先確認B類AddCircuit或等價successor與capacity編碼，完成秒級多occurrence／不同位置候選的model＋model-independent checker，再小型合成求解。F27不得被全pairs travel誤判無解，F29不得被capacity邊界錯切candidate。
4. 各端獨立跑F01～F30子案，保存工具版本、fixture raw hash、三層canonical bytes/hash、case結果、命令/log。比較normalized facts與結果接受判定，不要求非唯一solver assignment完全相同；不得只比較Pythonchecker.ok。
5. 任一端失敗先修schema／adapter或程式，不隨意改fixture。全部通過僅宣稱SYNTHETIC INITIAL_PENDING_ONLY子集，仍無正式身份、讀寫、scheduler服務或發布。

## 2. Codex：Java建議檔案與責任

在backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/新增（下一階段）以下獨立v0.2類別，保留既有draft1 public DTO及V1/V2流程：

| 建議檔案 | 責任 |
|---|---|
| UnifiedSchedulingInput.java / UnifiedSchedulingResult.java | 七key input envelope、facts/run/candidate、result diagnostics及分層status；不代表HTTP contract已開放 |
| StrictSchedulerJsonReader.java | duplicate key、UTF-8、lexical integer／bool、raw timestamp小數<=6、未知欄位、大小上限 |
| SchedulerContractHashes.java | RFC8785相容canonical、snapshot facts白名單、完整input projection、baseRevision hash，保存bytes供golden比較 |
| SchedulerTimeBounds.java | Instant無損秒轉換、offset/region、L/U、null與缺facts差別，candidate完整交集 |
| SyntheticSchedulingSnapshotFactory.java（放test source而非production provider） | 僅明確合成facts與test evidence；禁止Oracle／PATIENT fallback |
| SchedulerCandidateValidator.java | 初版subject唯一、Task自然鍵、Offering/windows/capacity／coverage，校驗Java提供candidate，不偷偷prune可行選擇 |
| SchedulerIndependentResultValidator.java | 全envelope／parents／exactly-once／route順序／首程／相鄰travel／NoOverlap／capacity掃描／HARD／objective／live testport |

backend/src/test/java/com/healthcheckassistant/v2/scheduling/contract/建議：SharedFixtureContractTest.java、SchedulerHashUnicodeTest.java、SchedulerBoundsAndTravelTest.java、SchedulerResultRejectionTest.java。測試端各自計算F01下界與270可行解，不能以Python匯出checker當獨立驗收依據。正式可信provider／DB writer／發布驗證另案，不在本次實作範圍。

## 3. Claude：Python建議檔案與責任

由Claude在其feature/v2-ortools-prototype管理scheduler-prototype，不由Codex改它。以下均為待實作建議：

| 建議檔案 | 責任 |
|---|---|
| src/hc_sched/contract_v02.py | strict JSON與0.2 schema adapter，獨立Task/candidate ID與全parent，保留0.1入口與SYNTHETIC guard |
| src/hc_sched/contract_hash.py | 同JCS profile／Unicode與分層hash；驗算不自授trusted snapshot |
| src/hc_sched/time_bounds.py | lexical精度／整數秒／L-U與initialObservation；不得捨入 |
| src/hc_sched/model_v02.py | 每Visit exact successor/NoOverlap、候選位置、首程、有向相鄰travel、跨段容量與HARD；solver模型選擇需B確認 |
| src/hc_sched/checker_v02.py | 不讀CP變數，獨立從input/result全binding與容量/route/目標驗算 |
| src/hc_sched/solve_v02.py | solver原生status保留；可靠停止證據／diagnostics；checker失敗CHECK_FAILED並移除可接受assignments |
| tests/test_contract_v02.py / test_hash_unicode.py / test_checker_v02.py / test_model_v02.py | 共享F01～F30＋stub故障注入；不依賴偶然UNKNOWN；不自行生成正式Task ID |

B確認紀錄需說明：dummy route不加回程、candidate-location條件與successor arc聯動、無子迴圈／漏task、capacity變動跨段的等價編碼、overflow/capabilities拒絕。可選其他檔名組織但不得改28語意；若語意不同先review文件及fixture版本。

## 4. 可開始與不可宣稱

可立即開始：A類schema、30組合成fixture、Hash/時間/ID、兩端獨立checker與adapter，不必等老師提供正式營運資料。Python模型整合要先確認B類編碼，這是實作選擇而非未決wire衝突。
C待核定：個人醫療需求、選做核定者／流程、variant、首末例外、HARD臨床與觀察、真實duration/capacity/resource/travel、目標政策、實際任務鎖／更正、身份／writer fence／發布權限。只在synthetic fixture給明確測試值，不提升為正式default。
報告在F31處中斷，F31/F32未知，不能猜補。本輪無Git Commit／Push／PR、無正式API、無Oracle與Migration、無Java/Python/前端修改。

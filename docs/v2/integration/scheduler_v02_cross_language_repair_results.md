# v0.2 first cross-language repair: implementation and verification

日期：2026-11-10。基底2f38ee9488432b90c76f49417fc13f008079d968，feature/v2-phase02f4c-demand-import。只修Java v0.2／共用fixture／契約28與29，不改draft1、Python、Oracle、前端、正式API或發布。Python4d644bd...未Push／336 tests及原30案8接受22拒絕、4 canonical vectors一致為使用者提供紀錄，本輪未直接驗該Python程式。

## Raw-byte repair

修前：原30 input cases中24個manifest.rawSha256符合Windows CRLF工作檔，卻不符HEAD Git LF blob；工作檔對manifest為0 mismatch，blob對manifest24 mismatch。已先取每個HEAD blob原始bytes還原fixture子樹，再直接對blob算SHA256，修正24個raw digest；未使用任何換行normalize函式來算digest。
修後：原30 input Git bytes、業務內容、expectedStatus/code與canonical hashes逐一證明不變；原4 golden vector與手工result bytes亦同HEAD。新增20 input後共50 cases，原案仍8接受/22拒絕，全部則12接受/38拒絕。全50 raw digest及56個artifact digest皆0 mismatch。
fixture目錄內.gitattributes設定`* -text`；root .gitattributes只新增runtime schema mirrors的精確json -text路徑，既有SQL/wrapper規則不變。manifest.artifacts完整涵蓋fixture樹除manifest自己，無自我引用。
已先Stage精確修補路徑，再實際用Git checkout-index --prefix到全新backend/target/scheduler-v02-byte-checkout-*目錄（不切branch、不覆寫工作檔）。**57個fixture檔＋2個runtime schema共59檔，Windows checkout/index blob/工作檔bytes完全一致，0 mismatch**；50case與56artifact digest在新checkout亦全通過。git check-attr逐檔text=unset。這是Git實際checkout驗證，不是口頭假設所有平台EOL相同；raw hash依然對LF/CRLF敏感，-text使Git不自動改bytes。

## Six decisions / code changes

1. Ruleset精確APPROVED、Calendar精確PUBLISHED；source approvalStatus精確APPROVED或SYNTHETIC_TEST_ONLY，只在dataClass=SYNTHETIC parser使用。其他非空字串DATA_INCOMPLETE/SOURCE_UNAPPROVED；型別/控制/空白先schema拒絕。wire接受不是來源可信，正式deny不變。
2. Candidate必等於不含candidate自身的Visit/Task/horizon/effectiveWindow交集，不接受變窄；修正文28舊公式的自我引用措辭，既有Java equality檢查保留。
3. 缺candidate一般DATA_INCOMPLETE/CANDIDATE_MISSING；只有明列HARD時間界線可證明無任何正時長，或所有匹配Offering皆有已明列有效窗且逐一都放不下時，前處理INFEASIBLE/HARD_WINDOW_EMPTY。缺Offering、缺有效窗／排除證據、單純缺candidate都不能當無解。新增SchedulerCandidateAvailability，非solver／正式source核定。
4. optional ref的wire presence與non-wire可信驗證分開：缺ref為SELECTION_EVIDENCE_MISSING，有ref但default unavailable port為SELECTION_EVIDENCE_UNVERIFIED；皆DATA_INCOMPLETE。manifest evidence僅合成test harness，不接受payload自授權。
5. scenarioId可省略/null/合法字串；只影響inputHash，不影響snapshotHash，不互補值。shared/runtime input schema一致更新。
6. 新SchedulerWireStrings拒C0、DEL/C1、純固定Unicode White_Space；長度按Unicode scalar計，512 emoji接受513拒絕。不trim/normalize。JCS canonicalizer及4個golden不變，wire限制不污染canonical字串escape。

讀入順序明訂strict parse→schema/profile/time→hash→parent/source/selection/candidate，保證前處理分類前已核對輸入digest。全部Java contractCode與status分類列28第11節；沒有擅自新增跨語言failure object shape。

## Fixtures / tests

新增20子案完整檔名及狀態列29第8節與manifest：F12 source狀態／候選缺漏原因；F04 candidate縮窄；F30兩種已知HARD空窗；F03有ref無可信驗證；F01 scenario null/omitted；F22控制、空白與512/513 scalar。沒有擴新F編號，也沒有重寫原30案預期。原canonical golden bytes完全保留。
TDD：新增fixture與raw tests先得到RED（raw digest、scenario null、UTF16誤算、控制/空白、HARD分類均被抓出），修正後GREEN；fresh reviewer未發現Critical/Important問題。
最終Java17/cached Maven3.9.11離線命令：
`mvn -o -Dtest=SharedFixtureContractTest,CrossLanguageRepairTest,SchedulerBoundaryTest,SchedulingContractTest,V2VisitScopeConfigurationTest package`
133 tests，0 failures、0 errors、0 skipped；BUILD SUCCESS（2026-11-10T17:29:59+08:00）。

| suite | tests |
|---|---:|
| SharedFixtureContractTest | 53 |
| CrossLanguageRepairTest | 5 |
| SchedulerBoundaryTest | 36 |
| SchedulingContractTest（draft1未改） | 26 |
| V2VisitScopeConfigurationTest（未改） | 13 |
| total | 133 |

backend/target/scheduler-v02-cross-language-final.log及Surefire XML為本輪本機證據；沒有跑Python、OR-Tools、OracleIT或全部歷史suite。子程序資料庫URL為不可用127.0.0.1:1/OFFLINE；V2 test/local scope/draft write flags=false。target所有JAR/checkout/log不加入Git。

## Python follow-up and remaining limits

Python下輪需用修復後Git bytes／-text驗raw，跑原30＋新增20及4個未變vector；同步scenario nullable、Unicode scalar/控制/固定空白、精確L/U、SOURCE_UNAPPROVED與候選缺漏/前處理無解分類，對shared contractCode/status一致回報；wire-only通過不得宣稱Java來源核定。optional selected測試需明確trusted synthetic harness，沒有外部evidence則拒絕。
未實作正式可信source exporter/registry/IdP、solver呼叫、完整結果驗收、Oracle writer、writer fence或發布。未核定醫療需求、duration/capacity/travel/variant/選做／臨床政策仍待老師／使用者核定；沒有把合成資格擴大到正式。

## Changed files / Git

本輪本機Commit可包含下列精確檔案，不Push/Merge/PR，不改main：
- .gitattributes
- backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/SchedulerCandidateAvailability.java
- backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/SchedulerCandidateValidator.java
- backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/SchedulerSchema.java
- backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/SchedulerWireStrings.java
- backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/StrictSchedulerJsonReader.java
- backend/src/main/resources/scheduler-v02/input.schema.json
- backend/src/test/java/com/healthcheckassistant/v2/scheduling/contract/CrossLanguageRepairTest.java
- docs/v2/integration/28_scheduler_unified_contract_proposal.md
- docs/v2/integration/29_scheduler_shared_fixture_plan.md
- shared-contract-fixtures/hc-scheduler-0.2/.gitattributes
- shared-contract-fixtures/hc-scheduler-0.2/F01/scenario-null.json
- shared-contract-fixtures/hc-scheduler-0.2/F01/scenario-omitted.json
- shared-contract-fixtures/hc-scheduler-0.2/F03/selected-reference-unverified.json
- shared-contract-fixtures/hc-scheduler-0.2/F04/candidate-narrower-than-intersection.json
- shared-contract-fixtures/hc-scheduler-0.2/F12/approval-revoked.json
- shared-contract-fixtures/hc-scheduler-0.2/F12/approved-metadata-synthetic-only.json
- shared-contract-fixtures/hc-scheduler-0.2/F12/calendar-draft.json
- shared-contract-fixtures/hc-scheduler-0.2/F12/calendar-unrecognized-status.json
- shared-contract-fixtures/hc-scheduler-0.2/F12/matching-offering-absent.json
- shared-contract-fixtures/hc-scheduler-0.2/F12/missing-window-exclusion-evidence.json
- shared-contract-fixtures/hc-scheduler-0.2/F12/ruleset-draft.json
- shared-contract-fixtures/hc-scheduler-0.2/F12/ruleset-unrecognized-status.json
- shared-contract-fixtures/hc-scheduler-0.2/F12/selected-task-no-candidate.json
- shared-contract-fixtures/hc-scheduler-0.2/F22/c1-control-character.json
- shared-contract-fixtures/hc-scheduler-0.2/F22/escaped-control-character.json
- shared-contract-fixtures/hc-scheduler-0.2/F22/unicode-512-scalars.json
- shared-contract-fixtures/hc-scheduler-0.2/F22/unicode-513-scalars.json
- shared-contract-fixtures/hc-scheduler-0.2/F22/whitespace-only.json
- shared-contract-fixtures/hc-scheduler-0.2/F30/all-known-windows-too-short.json
- shared-contract-fixtures/hc-scheduler-0.2/F30/known-hard-window-empty.json
- shared-contract-fixtures/hc-scheduler-0.2/README.md
- shared-contract-fixtures/hc-scheduler-0.2/manifest.json
- shared-contract-fixtures/hc-scheduler-0.2/schema/input.schema.json
- docs/v2/integration/scheduler_v02_cross_language_repair_results.md

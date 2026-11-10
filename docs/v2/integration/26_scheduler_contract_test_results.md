# 後端排程契約草案：實作與離線驗證結果

日期：2026-11-10（Asia/Taipei）。
專案：D:\HealthCheckAssistant_Git_Integration。
分支：feature/v2-phase02f4c-demand-import。

## 1. F4-C 已保存

本輪先核對實際branch／HEAD／工作目錄：原HEAD2a44e50、只有預期17份新增F4-C檔案。
15份Java／測試與先前442測試的隔離副本hash一致；兩份22／23文件完整。秘密／個資樣式及產物路徑檢查無命中，既有授權與writer預設拒絕未變。

以17個精確路徑建立本機Commit：
933b2774bce1a234fae93f141e5122cda5d6fb03
feat(v2): add offline patient demand import and validation

git diff --cached --check曾提示6份F4-C檔案的檔尾空白行；保留原內容與已測試副本一致，未作程式修改。
Commit含17檔、1152 insertions；沒有混入後續排程新功能。
本輪未Push／建立PR／修改GitHub main。

## 2. 本輪新增純Java及文件

新增9份，全部保持未暫存／未提交。沒有修改既有程式、POM、Schema、前端、F4-C檔案或原型。

| 檔案 | 職責 |
|---|---|
| backend/src/main/java/com/healthcheckassistant/v2/scheduling/SchedulingInput.java | Schema-grounded draft records、nullable未知值、不可變集合、source／版本欄位 |
| backend/src/main/java/com/healthcheckassistant/v2/scheduling/SchedulingResult.java | V2.1 design-only Run／Candidate／Assignment／status／nullable objective／safe error詞彙 |
| backend/src/main/java/com/healthcheckassistant/v2/scheduling/SchedulingValidationEvidence.java | 非wire可信caller interface、精確snapshot與metadata綁定、coverage／policy／locks／observations attestation；無正式provider |
| backend/src/main/java/com/healthcheckassistant/v2/scheduling/SchedulingValidationResult.java | STRUCTURALLY_VALID_DRAFT／DATA_INCOMPLETE／INVALID_INPUT及有界code／field診斷 |
| backend/src/main/java/com/healthcheckassistant/v2/scheduling/SchedulingInputValidator.java | 純結構／已知Schema domain／parent／來源與缺件檢查，不是solver或publish guard |
| backend/src/test/java/com/healthcheckassistant/v2/scheduling/SchedulingContractTest.java | 26個合成測試方法，實際分支案例含多組欄位／數值變異 |
| docs/v2/integration/24_formal_data_flow_prerequisites.md | A–D正式流程來源／journal／ownership／identity缺口與提案 |
| docs/v2/integration/25_scheduler_backend_contract_draft.md | 後端來源、input／output JSON、DATA_INCOMPLETE、Python與未來發布邊界、未核定欄位 |
| docs/v2/integration/26_scheduler_contract_test_results.md | 本文件：Git、實作、驗證與限制 |

## 3. 最終測試與建置證據

Java17與cached Maven3.9.11、離線-o。
隔離目錄：
backend/target/scheduler-contract-verify-9e70e291fb784a8eb2e78f0771696b77

最終log：上述目錄/verification-final.log。
193個來源／POM輸入逐檔SHA-256與正式專案一致，0 mismatch。
**190 tests、0 failures、0 errors、0 skipped；Maven package及Spring Boot repackage BUILD SUCCESS。**
最終完成時間：2026-11-10T14:22:22+08:00。

| 範圍 | 測試數 |
|---|---:|
| SchedulingContractTest（新增） | 26 |
| F4-C：importer／hash／source／planner／revision／整合 | 54 |
| F4-A：RegistrationPlanner／Boundary | 77 |
| V2DraftSessionSettingsTest | 14 |
| V2VisitScopeConfigurationTest | 13 |
| ApplicationSmokeTest | 6 |
| 合計 | 190 |

未無條件重跑全部歷史測試；先前F4-C 442項結果作保存前的既有證據，本輪並非再跑442項。
沒有OracleIT、真實後端HTTP、Python solver、前端或原型測試。
所有JAR、logs及Surefire XML在既有忽略target目錄，不加入Git。

實際選擇：
```text
SchedulingContractTest,PatientDemand*Test,Catalog*Test,DemandCatalogRevisionGuardTest,Registration*Test,V2VisitScopeConfigurationTest,V2DraftSessionSettingsTest,ApplicationSmokeTest
```
以此-Dtest及cached Mockito5.17.0 javaagent執行mvn -o package。
測試子程序DB_URL／SPRING_DATASOURCE_URL為不可用的127.0.0.1:1/OFFLINE，帳密OFFLINE測試佔位、SQL init never。
V2_TEST_AUTH_ENABLED／V2_LOCAL_VISIT_SCOPE_ENABLED／V2_DRAFT_SESSION_WRITE_ENABLED均false；移除外部Spring config／profile與Java／Maven額外選項，沒有改全域OS設定。
既有6個smoke與13個scope configuration／14個draft settings案例驗證預設拒絕；沒有安裝新正式授權provider。

## 4. 新26項覆蓋與red／green

覆蓋：
- 合成結構完整案例與default沒有可信Evidence時阻擋。
- correlation／snapshot／claimed inputHash不符；exact verifiedSnapshot缺失或內容變動，即使沿用同hash仍拒絕。
- duration／demand／capacity／location／endsAt／required等null不變預設；正值範圍、明確travel0合法。
- Ruleset／需求未核定或撤銷、calendar／policy資料不完整、未知contract／tick。
- 必要EDGE方向／mobility、HINT不得滿足EDGE、必要選值缺失／policy或wire/evidence不符／超出區間。
- 顯式空override合法，未用offering的未知duration不誤報必須值。
- HARD／SOFT不混用、unknown penalty不補0、Schema rule shape。
- 重複ID、leading-zero invalid、Task natural key、跨父資源、NUMBER10 occurrence及NUMBER19 revision。
- calendar正區間／horizon、Visit／Task可相等bounds、TS(6)共同微秒epoch與相對整數秒；不捨入。
- fasting metadata符合現有CHECK，未做臨床充分性判定。
- 不可變集合／caller原list更動不影響DTO、null list／row、resource limit與128項診斷上限、敏感值遮蔽。
- Result只測設計DTO：UNKNOWN不等於timeout，nullable objectives／assignments保留，不可變結果集合。
- 所有已提供selectedSec不因requiredEdges為空就漏驗；EDGE／HINT負值、超range／NUMBER10皆拒絕，未用null選值保持未知。

觀察到的修正前失敗：
- 初始DATA_INCOMPLETE stub無法滿足合成完整案例及domain assertions，後續實作才通過。
- explicit travel選值漏件、snapshot實體內容綁定等新增回歸抓出缺失後補強。
- 獨立review確認P2：unused EDGE selectedSec=-1在空required集合曾回STRUCTURALLY_VALID_DRAFT。新增第26項案例先失敗，再將所有非null wire選值的domain/range檢查移至travelRecords row loop後通過；review已唯讀確認修正，沒有剩餘P1/P2 finding。

## 5. 不可誤認為已完成的事項

- STRUCTURALLY_VALID_DRAFT不是formal schedule readiness、feasibility、G01/G08、核定、身份或write grant。
- Evidence只由可信Java caller提供，沒有正式provider；JSON中的APPROVED字樣不能自授權。
- 目前不計算跨語言inputHash／baseRevisionHash canonical演算法，也不推導必要路徑或travel取值policy。
- 沒有詳細actual/manual lock與初始觀察provenance wire資料、candidate/window生成、capacity timeline union、完整臨床／fasting判定、objective語意／溢位或結果獨立驗證器。
- Result DTO來自V2.1設計詞彙，production Schema沒有PR／PC／PT表；沒有建立solver HTTP／client／publish API、Oracle repository、DDL／DML或Migration。
- 不存在與同學原型的實際介接／編譯依賴；未讀取或修改scheduler-prototype。
- 正式主檔mapping、來源核定／撤銷registry、request journal、V1／V2 DB fence、正式IdP／scope與V2 writer仍需24文件列出的人工決策與後續工作。
- 沒有更改現行F3 default deny、F4C occurrence1／root null、F4A DRAFT拒絕／無auto-first-last等行為。

## 6. 暫存位置失誤與已完成復原

子任務起初誤在D:\HealthCheckAssistant_V1_Latest\scheduling-work建立暫存backend複本與5份骨架。
已立即停止；核對目錄新建時間、474個已知複製／生成檔案，非target的內容均與正式backend相同或為本輪5份新骨架，沒有無關檔案。
經核准以原生PowerShell Move-Item將整個誤建目錄移回正式專案.integration-private/scheduling-recovery-51785aadb914458fbaa6de000ab101b3。
參考專案下該暫存目錄已不存在；未修改其既有檔案。之後所有編輯／建置均在正式專案私有／target目錄，並透過必要權限。
此為作業失誤與復原紀錄，不是額外修改範圍；復原暫存目錄受既有Git ignore保護，沒有加入F4C Commit或後續變更。

## 7. 下一階段

先與Python組員／老師共同確認25文件的draft JSON、合成fixtures與待決政策，再做不寫Oracle的trusted exporter／response validator及contract integration tests。
正式HTTP、來源provider、資料庫writer與發布須另案核定，不因本次純Java測試成功就開啟。
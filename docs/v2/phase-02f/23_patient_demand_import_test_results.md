# Phase 02F-4C：離線需求匯入測試結果

日期：2026-11-08，Asia/Taipei。
分支：feature/v2-phase02f4c-demand-import；HEAD／本機main基底為2a44e50ea87cb8f77093754991a07b2da6569f79。
本輪新增程式／測試／文件，未Commit、Push或建立PR。

## 1. 最終執行證據

Java 17、cached Maven 3.9.11、-o離線執行。
以git tracked＋untracked來源建立隔離副本，不含舊target產物；副本為：
backend/target/phase02f4c-verify-d8a6e74b51a244b2848a9e5c3ea21cb3

最終log：上述目錄/verification-final.log。
最終結果：**442 tests、0 failures、0 errors、0 skipped，BUILD SUCCESS**。
Maven package已完成JAR及Spring Boot repackage；最後完成時間2026-11-08T17:44:48+08:00。
所有產物與logs在既有忽略的target內，不加入Git。

```text
mvn -o -Dtest=PatientDemand*Test,Catalog*Test,DemandCatalogRevisionGuardTest,Registration*Test,LocalVisitScope*Test,V2VisitScopeConfigurationTest,VisitRead*Test,V2LocalIdentitySourceTest,V2DraftSessionSettingsTest,ApplicationSmokeTest,Admin*Test,Patient*Test,NextExam*Test,Ws1*Test,Ws2*Test -DargLine=-javaagent:<cached Mockito 5.17.0 jar> package
```

實際使用完整cached Maven與Mockito jar路徑，沒有下載新依賴。
測試程序DB_URL／SPRING_DATASOURCE_URL指向不可用的127.0.0.1:1/OFFLINE，帳密為OFFLINE測試佔位值，SQL init為never。
V2_TEST_AUTH_ENABLED、V2_LOCAL_VISIT_SCOPE_ENABLED、V2_DRAFT_SESSION_WRITE_ENABLED均為false。
已移除可能干擾測試的SPRING_CONFIG／profiles／application JSON與Java／Maven額外選項，未設定空字串config location。
未使用正式Oracle連線、匯入／Migration／正式場次或任何正式資料；V1 SQL／HTTP錯誤案例使用mock。

## 2. 新增54項測試

| 測試類別 | 項數 | 重點 |
|---|---:|---|
| PatientDemandImporterTest | 20 | JSON／CSV格式、UTF8／BOM、quoted multiline、fixed-path IO、empty／header-only、主檔與版本、不同人不同需求、requiredfalse、MRI政策、FIRST／LAST、HARD／SOFT、時間與資源上限 |
| PatientDemandImporterHashTest | 6 | audit hash、duplicate row定位、revision結構、UTC canonical、診斷上限、mutable輸入防禦性複製 |
| CatalogDemandSourceTest | 13 | default deny、未核定／撤銷／被取代、fresh evidence、hash／context綁定、全部entry與主檔／編碼、generation競態 |
| CatalogRegistrationPlannerTest | 5 | approved合成來源到純Plan、預設拒絕、root欄位／occurrence、需求不得被request替換、規劃中撤銷、不可變結果 |
| DemandCatalogRevisionGuardTest | 7 | 初版／明確無歷史、同版no-op／衝突、新版前版關聯、scope變動、outer／entry digest損壞 |
| PatientDemandCatalogIntegrationTest | 3 | 實際parser→Catalog→合成可信port→Planner；兩人不同需求、未核定／撤銷／跨病人、DRAFT仍禁止計畫 |
| 合計 | 54 | 全部通過 |

另有388項受影響既有測試通過，包含F4-A77項、F3／F2 scope與授權／讀取、預設安全設定、V1病人／安排／NextExam／WS1／WS2及smoke。
未無條件重跑全部歷史測試；OracleIT不在執行選擇內，前端本輪未變更且未重跑。

## 3. 修正前失敗與修正後成功

- Adapter拒絕預設骨架無法滿足成功案例，後續18個focused案例通過。
- 純revision guard初始7個測試有6個assertion失敗，完成實作後7個通過。
- evidence讀取期間觸發撤銷、非所選entry內容損壞，分別觀察到失敗後補強重驗。
- 共享metadata byte[]在patient charset驗證時被測試callback改動，原程式raw hash斷言失敗；先複製有界輸入後通過。
- 加入audit／精確重複列定位／revision／canonical／診斷上限案例後執行focused與最終整合回歸。

## 4. 本機驗收方式

必要條件是cached Java17／Maven／依賴，資料只用測試fixture。
只驗純新功能可使用test selection：
PatientDemand*Test,Catalog*Test,DemandCatalogRevisionGuardTest
並加Registration*Test確認F4-A不變。
完整本輪選擇與離線環境見第1節；不要改成OracleIT或指向真庫。

程式內dry-run：
1. 以獨立可信來源建立DemandImportModel.Evidence；正式provider目前不存在，驗收使用合成fixture。
2. 呼叫new PatientDemandImporter().dryRun(packageDirectory,evidence)。
3. 只輸出Issue.code／message／field／recordNo／startLine／endLine與count，不dump完整Catalog或患者名冊。
4. 任一error時catalog必空；成功時Catalog是不可變的未核定來源，仍有SOURCE_NOT_APPROVED。
5. 使用DemandCatalogRevisionGuard比較可信歷史；unknown history不得當作沒有歷史。
6. 只有測試專用SyntheticAccess／Registry會提供合成APPROVED狀態，以驗證CatalogRegistrationPlanner。不得將測試approval移入產品composition。
7. 改為REVOKED／SUPERSEDED或更換generation／hash後，下一次resolve／plan必須拒絕，不fallback。

## 5. review、範圍與限制

獨立唯讀review已確認全Catalog驗證、audit hashing、duplicate定位、revision結構、診斷容量及最後registry重讀，未發現剩餘阻擋問題；最後輸入陣列複製另由確定性回歸與最終package驗證。
所有新增業務檔案均為純Java，沒有Spring註冊、HTTP或JDBC；既有檔案未修改，前端與Schema保持原樣。

限制：
- Windows沒有實際建立symlink測試；檢測與NOFOLLOW_LINKS程式路徑已靜態核對，目錄ACL與防惡意替換仍需外部受控環境。
- 沒有正式主檔／policy／需求核定provider、持久化registry／index／publisher或人工核定UI；外部port不可用時預設拒絕。
- Catalog只驗證來源內容，不等於來源臨床核定、Ruleset核可或Session開場。
- 撤銷不會消滅已取得的immutablePlan；離線前後重驗不是交易原子保證，未來writer必須交易內重驗。
- 每人實際需求、FIRST／LAST政策、MRIvariant、角色／保存／重訪與root欄位擴充仍待人工核定，詳22文件。
- 未進行真實後端HTTP或Oracle驗收，未啟用任何V2正式讀寫。
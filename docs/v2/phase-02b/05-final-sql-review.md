# Phase 02B Migration SQL 最終審查

審查日期：2026-10-18（Asia/Taipei）。基準：[02A最終字典／ERD](../phase-02a/02-v2-schema-and-erd.md)、[02A完整約束登錄](../phase-02a/07-final-design-validation.md)。**本輪未連線Oracle，未執行任何SQL／Migration；只修訂Phase 02B的SQL及文件。**

## 1. 判定與範圍

修正下列靜態問題後，未發現尚未處理的明確阻斷性字典／鍵引用／保留字問題，可提交人工確認並進入**另行授權的獨立環境實際建表驗證**。這不是Oracle 19c編譯通過、正式Schema驗證或上線批准。

本包固定owner HEALTH_CHECK，測試應用隔離database／PDB內同名owner的V1副本。若「獨立測試Schema」指同一database的HEALTH_CHECK_TEST等其他owner，目前SQL**不能直接使用**；須先核可完整owner映射版，不能只改登入／CURRENT_SCHEMA或一處字串，更不能連到正式HEALTH_CHECK。沒有本輪自動連線或建測試Schema的授權。

22張新增表＋保留6張V1＝28張。新增欄共291（02A本階段289＋CW／OW各一UTC虛擬欄），唯一變更為Oracle物理語法映射；沒有偷偷新增排程表、容量、結束時刻、移動路徑或業務預設。

## 2. 本輪問題及修改前後差異

| 編號／等級 | 修改前問題 | 本輪實際修正 | 核對與剩餘限制 |
| --- | --- | --- | --- |
| R01 高 | SE／CS宣告及CHECK／診斷使用未引號MODE；Oracle保留字不能作未引號識別字 | 建表改為`"MODE" VARCHAR2(24 CHAR)`；CHECK及診斷改為`"MODE"`、`s."MODE"`等 | catalog欄名仍MODE，型別／NULL／語意不變；驗證器literal中的MODE保留原字串，norm移除identifier引號後比較。後續程式SQL亦須引用此欄，本輪不改程式 |
| R02 高 | precheck兩行白名單長7098／7112字元，超過SQL*Plus常見輸入界線 | 所有超長固定白名單按逗號折行；未減少防重跑名稱 | 全12SQL最大輸入行633字元；未實際啟動SQL*Plus。SP2客戶端錯誤不由WHENEVER SQLERROR完整捕捉，未來spool有SP2即停止 |
| R03 中 | verifier單一匿名區塊超過100KB、約1100行，存在client buffer／行數相容風險 | 同檔拆為5個匿名批次，重複本地helper及owner guard，共用原唯讀交易，僅最後ROLLBACK | 每批不建stored object；完整assert呼叫數不減，最大413行／32577 UTF-8 bytes。這是保守降低風險，實際client仍待測 |
| R04 中 | 索引只比VALID／UNIQUENESS與欄名或expression，未查方向與FBI是否disabled | 每個顯式索引確認所有欄ASC，函數索引確認FUNCIDX_STATUS=ENABLED | PK／UK支援索引由constraint連結查VALID；不假定固定自動索引總數 |
| R05 低 | diagnostics未像其他驗證檔限制owner | 增加SESSION_USER／CURRENT_SCHEMA的NVL拒絕檢查 | 只讀不變；guard不證明所連DB為隔離副本 |
| R06 文件 | 「獨立Schema」易被理解成改登入就可跑，與硬編碼owner不符 | 更新01／03及本文，明示隔離同名owner與異名測試Schema的準備差別、DDL trigger／client錯誤待核對 | 沒有自動改owner、建user、GRANT、disable trigger或修改正式環境 |

R01依[Oracle 19c保留字清單](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/Oracle-SQL-Reserved-Words.html)。R02／R03依SQL*Plus client限制採保守拆分；[Oracle SQL*Plus限制表](https://docs.oracle.com/en/database/oracle/oracle-database/21/sqpug/SQL-Plus-limits.html)為公開client參考，**不能以21版client文件冒稱已驗證本機19c client**，未來須固定並實測核可client版本。

保留既有D01：TSTZ不直接作普通UK，CW／OW使用SYS_EXTRACT_UTC衍生的UTC欄做UK，保留原含時區欄位；依[Oracle 19c約束限制](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/constraint.html)、[SYS_EXTRACT_UTC](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/SYS_EXTRACT_UTC.html)及[虛擬欄規格](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/CREATE-TABLE.html)。實際虛擬型別、nullable、metadata文字與跨offset同一瞬間的唯一性仍須在隔離Oracle實測。

## 3. 全12份SQL逐檔結論

| SQL | 本輪處理 | 審查重點／結果 |
| --- | --- | --- |
| 00_driver_DRAFT.sql | 保留 | 六版本順序正確、預設拒絕、先guard再前置；非已批准執行版 |
| 00_execution_guard.sql | 保留 | owner／schema／非DBA、DB／container、TRIM/NVL空值拒絕；不能代替隔離證明 |
| 10_precheck_readonly.sql | 修訂 | 六表／20欄／鍵／P6R6C17及筆數基準，候選名稱防重跑；拆短兩行超長白名單 |
| V2000_001_tables.sql | 修訂 | 22表291欄與NN，兩個MODE加雙引號；無seed／FK，UTC虛擬欄保留 |
| V2000_002_keys.sql | 保留 | 22PK、37UK，UTC鍵無直接TSTZ；全部在FK之前 |
| V2000_003_checks.sql | 修訂 | 193單列CHECK與字典分支相符，MODE識別字加引號；白名單折行 |
| V2000_004_foreign_keys.sql | 保留 | 46FK含F_TK_04；對應父鍵與型別／欄序正確，F_SE_02最後 |
| V2000_005_indexes.sql | 保留 | 8條件唯一／35普通FK索引，46個FK全有普通索引前導支援 |
| V2000_006_sequences.sql | 保留 | 20sequence與單欄數字PK對應；CA複合PK／CS病人PK不用新sequence，無NEXTVAL |
| 20_validate_schema_readonly.sql | 修訂 | 5個同一唯讀交易的匿名批次；291欄／526約束／43索引／20sequence登錄完整；加DESCEND與FUNCIDX_STATUS |
| 30_reconcile_v1_readonly.sql | 保留 | 六表逐列key／row hash與default／索引欄序／expression證據；需前後停寫對比及人工完整spool覆核 |
| 40_guard_diagnostics_readonly.sql | 修訂 | 所有MODE引用加引號，補owner guard；診斷仍不是G01～G08交易守衛實作 |

V2000_004的順序為CA→SE及其他一般FK先建，最後SE→CA；先前001所有表、002所有PK／UK均已建立，不靠假session／calendar或DISABLE約束解決依賴。

V2.1的HC_PLAN_RUN／HC_PLAN_CANDIDATE／HC_PLAN_TASK、ACTIVE_PLAN_RUN_ID及其FK皆不在DDL；驗證腳本提到它們僅用於確認不存在。

## 4. 七項要求與靜態核對證據

| 要求 | 靜態結論 | 實際資料庫證據 |
| --- | --- | --- |
| 22表及所有欄 | 從02A原文重新解析22表；欄集合／Oracle型別／CHAR-BYTE／NN／預設逐欄相符，僅已列UTC增欄及MODE引號映射 | 未取得 |
| 全部宣告式約束／索引／sequence | 22PK／37UK／46FK對照07封閉清單；父鍵／欄序／型別相符。193CHECK＋228NN＝421 C，總526。43索引逐expression／欄序對驗證清單，20sequence相符 | 未編譯、未做正負例或效能測試 |
| V1六表及資料 | 12SQL無指向V1的DDL／DML，唯讀對帳保留；有新表→V1 FK引用 | 未重查Oracle；DDL triggers及外部writer可能性待DBA核對 |
| 循環FK | F_SE_02最後、父鍵已存在 | 未實際建置 |
| Oracle 19c語法與時間 | 修正明確保留字問題；保留TSTZ時間值＋UTC虛擬UK；CLOB不加不支援的普通CHECK／UK，無native JSON假設 | 不等於parser／compiler認證；區域時區、虛擬欄及REGEXP_LIKE CHECK須測 |
| 重跑／驗證／失敗回復 | 預設拒絕、既有名稱即停、無ORA-00955吞錯；驗證物件與逐列／metadata對帳齊備；03涵蓋備份還原／局部DDL提交／新連線／單executor | 沒有備份／還原演練、SCN或失敗注入證據 |
| 排除V2.1 | 三表與指標不建立 | 目標是否已有殘留物件尚未查驗 |

本機只讀Python文字核對退出碼0：

- 來源獨立解析：Tables=22、Columns=291、PK=22、UK=37、FK=46、Errors=[]；FK每個父鍵存在、型別／欄數一致，全部具普通索引前導支援。
- SQL／驗證對照：ChecksAndNN=421、ConstraintsVerified=526；assert_column=291、assert_constraint=526、assert_index=43、assert_sequence=20；Errors=[]。
- 索引／sequence登錄對照：IndexDefinitionsMatched=43、SequencesMatched=20、Errors=[]。
- token／括號／quote、保留字、DDL目標、防重跑白名單與include路徑等靜態掃描；無DML／DROP／GRANT／動態DDL／NEXTVAL，MODE識別字全部加引號。這不是Oracle parser，也未將SQL送給任何引擎。
- verifier跨5批仍在同一READ ONLY交易中，沒有中間COMMIT／ROLLBACK；任一Oracle SQLERROR即EXIT。最後空表驗收只適用尚未載入fixture／業務資料的新Schema。
- Phase 02B以外受檢檔案799個，摘要仍為`C69A0486EA6E34F4209DAC25D6FF4DF712DD2F06515F381A9F3816D736D17A01`；與首次草案前基準一致，Phase 02A／reference／既有程式未改。

CHECK為單列規格落地；G01～G08的不可變、發布、容量重疊、真實站點授權、雙寫互斥及交易鎖序仍未實作，不能以本DDL或空表診斷取代。NUMBER(p,0)會按scale處理儲存值，原始輸入整數契約仍須服務驗證。

## 5. 全12份SQL修訂前後SHA-256

以下「前」為本輪開始時的Phase 02B草案，「後」為本輪修正版本；不是Oracle部署歷史。這些版本從未由本任務執行，既有檔名保留。真正發布時必須對最新SQL與launch副本重新簽核，不沿用舊hash。

| 檔案 | 修改前SHA-256 | 修改後SHA-256 | 結果 |
| --- | --- | --- | --- |
| 00_driver_DRAFT.sql | `9C7E9E8FC1C3DF3B8F741406B56FD4BAED22353A2A3CD66D672D141540FF4E21` | `9C7E9E8FC1C3DF3B8F741406B56FD4BAED22353A2A3CD66D672D141540FF4E21` | 未變 |
| 00_execution_guard.sql | `F0523F9989E08D3BA4E9D3255EDBFA500A43253A0CF3F4A16B13FDEA344E956A` | `F0523F9989E08D3BA4E9D3255EDBFA500A43253A0CF3F4A16B13FDEA344E956A` | 未變 |
| 10_precheck_readonly.sql | `E75166FE947EFC580A8040AABBB21C6E55F73DCB7DC8070EB1DDCCA4E4505E41` | `6A3D907B33916BB6102840ED5034CBE4FF8DC62056BE5303FFFDC477798C6772` | 已修訂 |
| 20_validate_schema_readonly.sql | `98218F568049C41819067F4D6BB13610672B277E31F7F6A85EDB26399A803055` | `5E3A7354AC31BD9817B8758D00820154FDE6C786A7D5BEF488863224B1A08F85` | 已修訂 |
| 30_reconcile_v1_readonly.sql | `801A8EE71A3D45AF5529CFF57D647D1C433973A3F6111EDA7A404B6E323D870C` | `801A8EE71A3D45AF5529CFF57D647D1C433973A3F6111EDA7A404B6E323D870C` | 未變 |
| 40_guard_diagnostics_readonly.sql | `D8C575CB986E732624ACD08CE85A9C53B687920E6A44181BAE7338A4F697A6F3` | `FDF33531589456B2021F659CFD63EEA16C0011776B1E9D545C8988F1AE574400` | 已修訂 |
| V2000_001_tables.sql | `AF356FB17926944259088FC22FC2461DF8084344A319BB7AA187DF0B78FB2301` | `4B3F5EA21647F9470EBA4316EC752B51B405B02C5B39793690FE3779FB05722D` | 已修訂 |
| V2000_002_keys.sql | `7A471DE064AC60C93ECDD3D902D054D97C4DD23CD085D64C70917022696CCC6A` | `7A471DE064AC60C93ECDD3D902D054D97C4DD23CD085D64C70917022696CCC6A` | 未變 |
| V2000_003_checks.sql | `DEC990CBC03E43EE0867F7773CF9555FA03E675FD63872FC77854A2A8D4376DE` | `D67FBBBC48DCEDE9D89DC41C336FAFCBED9F048AFDA4518111D05B52C417E470` | 已修訂 |
| V2000_004_foreign_keys.sql | `EFDD766F4AFD33E694C5BB1F8A4C7172A1D18E9498CC4ABF6EF335C3D31FE051` | `EFDD766F4AFD33E694C5BB1F8A4C7172A1D18E9498CC4ABF6EF335C3D31FE051` | 未變 |
| V2000_005_indexes.sql | `1DB871AC22BE1C11B0A241CFC71B4323A11E80BF86404DF2152CD4030DBD12DA` | `1DB871AC22BE1C11B0A241CFC71B4323A11E80BF86404DF2152CD4030DBD12DA` | 未變 |
| V2000_006_sequences.sql | `17C849DF6B61E92F739AA3367B3176A887EA05763F9F8B4F4FDD886D9934DF22` | `17C849DF6B61E92F739AA3367B3176A887EA05763F9F8B4F4FDD886D9934DF22` | 未變 |

文件另更新README、01、02、03、04，新增本文；沒有其他目錄修改。完整原有SQL語意差異限本節R01～R05及白名單折行；鍵／索引／sequence數量未改，前次已補的F_TK_04與guard空值防護本輪保留。

## 6. 進入獨立環境實際建表驗證的條件與停止點

**靜態審查：可進入人工確認後的獨立環境驗證；正式Migration不可放行。**

人工須先確認：獨立DB／PDB與owner範圍、可還原V1副本及停寫窗口、實際19c／compatible／client版本、quota／權限、完整metadata與DDL trigger副作用、最新SQL與launch hash。若使用異名Schema，先完成另審owner映射版本；目前草案不能在該Schema直接跑。

得到後續執行授權後才可前置唯讀盤點→001～006實際建表→新session完整Schema與V1對帳→另核可fixtures正負例（含NULL、UTC、模式隔離）→中斷重跑與還原演練。開放／容量／結束時間／路徑缺件不妨礙空表編譯測試，但仍阻止對應現場功能或排程啟用；不得為了通過測試造業務資料。

本輪沒有Oracle連線、SQL執行、Migration、fixture、user／Schema建立或應用修改。**審查修訂完成後停止，等待人工確認；不自動開始測試。**


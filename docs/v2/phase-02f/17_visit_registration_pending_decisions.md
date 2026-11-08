# Phase 02F-4：待決策清單與分階段實作順序

日期：2026-11-08（Asia/Taipei）。本輪設計完成後停止，等待人工確認；沒有核可業務政策、變更Schema、連Oracle或開啟writer。基底F3 commit a34e3bb保留。

文件分工：[14 登記流程／狀態](14_visit_registration_design.md)；[15 API／DTO／交易／來源／測試](15_visit_task_transaction_plan.md)；[16 writer盤點／隔離／部署](16_v1_v2_writer_isolation.md)。本表中的「建議」不是已獲使用者／老師同意，未決時採拒絕／保留未知，不製造資料補缺。

## A. Codex 可根據現有程式與 Schema 處理

下列可在下一輪明確授權後實作，不需要老師重新決定技術細節；本輪只把方案寫成文件。

| ID | 可立即處理的內容 | 依據／交付與驗收 |
|---|---|---|
| A01 | 保留F2 DTO、字串ID/revision/occurrence、boolean required、null時間、same-RS exam解析 | VI/TA production欄位與UK/FK；不擴張Task至已選Offering，不改現有兩GET |
| A02 | 純 CreateVisit／AppendDemand validator與不可變 RegistrationPlan | UNKNOWN不變成ABDOMEN，clinical需求不擴張28類；首末／預登記等策略透過policy interface，未核定回blocked |
| A03 | source registry interface、具版本manifest adapter規格、canonical payload/hash與synthetic fixtures | 不讀真庫、不抓任意URL；校驗pair與exam項目來源，missing source fail closed |
| A04 | WriteAccess／writer ownership／grant／command journal port與拒絕預設 | F3 READ不能轉WRITE；正式adapter未接通，僅fake repositories驗證流程 |
| A05 | requestKey重送與CAS測試設計、transaction call plan | key/payload不符409；同key同payload回原結果；自然鍵不自動加occurrence；不宣稱mock證明Oracle鎖 |
| A06 | exact-source回歸保留檢查與合成模型測試 | V1、F1～F3、React／Android／SQL／舊GET不變；所有寫入相關路徑仍關閉 |
| A07 | 設計完成後再細化DDL審查稿 | 可以準備欄位／keys/check/index依賴圖，但是否新增表／改CS、權限切流屬B03，不能自行部署Migration |

A02～A05 能先落地為 **無 JDBC DML／無 HTTP command 開放** 的核心邏輯。沒有B/C政策時回具體blockers，不拿demo政策預填當正式核可。尚未列入本輪任何程式修改。

## B. 需要使用者確認（含安排維運／DBA）

| ID／問題 | 建議選項與影響 | 替代選項與影響 | 未確認時 |
|---|---|---|---|
| B01 是否允許開放前登記 | **APPROVED RS + DRAFT/OPEN SE 可建PLANNED；DRAFT需PREVIEW；CLOSED不改**。可把需求準備與calendar/開場解耦，符合02E設計 | OPEN-only與現有Web一致，但所有登記都被尚未完成的開場資料阻擋；未來需明確取代舊02E提案 | 保留目前canRegister=false，不替現有場次開放 |
| B02 首末需求如何送入UI／來源 | **老師核定後由server依版本政策補首末各一，UI明示加項與來源**；client重列一致才合併，不能暗中加入其他項 | 全由來源manifest明列；較透明但每列資料都需完整，漏首末則422 | FIRST_LAST_POLICY_UNCONFIRMED，不能自行填服務 |
| B03 是否接受持久化與DB權限改造 | **新command／demand rev+item／write grant表，擴充CS ADVANCED，加窄package＋不同runtime帳號，停寫drain後切換**；能提供來源、原子命令與舊版繞過防線 | 不改schema／權限：只交付驗證器與只讀，不能開真寫；新writer registry替代CS會增加移交與真相同步成本 | V1仍唯一writer，V2 Visit writes關閉；DBA權限／維護窗口由使用者安排 |
| B04 需求更正範圍 | **首個寫入MVP僅Create＋PLANNED批次增補**；更正／撤回PUT另一期。當時若開W05，正式撤回required時以來源修訂記before、current required=false + CANCELLED，保留歷史 | 首期就做完整PUT，需較多Task版本／來源diff／UI進度語意驗收；或保留cancelled required=true，但需新增有效需求read model才能避免進度誤算 | 只規劃，不開放更正；CHECKED_IN/FINISHED/CANCELLED拒絕改需求 |
| B05 受檢者主檔與姓名顯示 | **引用既有PATIENT，V2以授權單筆lookup或手動ID，不列全域名冊**；lookup可顯示最小姓名供人工核對 | 若需要V2新增主檔，必另做單一主檔writer與owner管理，不把V1 examIds流程偷包進CreateVisit | 不能以病歷號或前端顯示姓名當授權；不複製主檔 |
| B06 初版移交病人範圍 | **只選完全無V1安排與確認碼者，所有人都要CS／DB fence；同人最多一個active ADVANCED Visit** | 允許V1已完成／歷史者：須先核對當次／歷史界線、碼處理與legacy mapping；V1無Session不可自動分類 | 有PE/CC／CS缺列／不明ownership皆拒絕，不刪資料通關 |
| B07 取消／結束與owner釋放 | **首期不開Visit取消／FINISHED／回LEGACY；terminal也不自動釋放CS，另案移交下一次Visit** | 立即自動釋放較方便，但舊CODE1可能復活，跨場與歷史一致性需另做完整方案 | 不接受status PATCH或回舊JAR當回滾 |
| B08 命令資料保存與操作界限 | **來源最少必要快照、受權讀取／稽核；request body暫定256KiB、有效Task<=256；依組織核定保存與冪等期限** | 只存hash／短期刪journal：無法還原來源／永久去重；必對外明示不支援後續回放，不能稱exactly-once | 不開真寫；不以運行日誌替代持久audit |
| B09 正式write身分與撤權排序 | **核可identity broker／可信actor context，DB write-grant交易鎖；撤權先commit則新命令拒絕，已先取得鎖的命令可完成** | 僅F3檔案grant／長效client token不能提供同樣交易排序，只適用既有本機read驗證，不能直接開writer | 正式deny-all；READ角色不自動授WRITE，Android仍不串正式command |

B03需要核可「資料庫結構＋權限部署＋V1 writer改造」這一整包；只同意新增HC_VISIT表資料、但不允許修改舊writer權限，無法達到本任務要求的防雙寫。B09的actor broker可分期，但未驗證前正式feature不得true。

## C. 需要指導老師提供資料或決定

| ID／資料或政策 | 建議選項與影響 | 替代選項與影響／未提供時 |
|---|---|---|
| C01 每位受檢者實際需求 | **版本化個人manifest：合成patientId／授權主檔ID、適用場次與RS、examCode/occurrence、required、variant、來源列與核定人／時間**；若有套組，必展開為該人的明確項目並保存套組版本 | 只有28類目錄／43站清單不夠；不能填全做。缺個人來源時422 DEMAND_SOURCE_UNRESOLVED；測試可用合成manifest但不代表真來源 |
| C02 FIRST／LAST適用人群 | **確認每位ADVANCED Visit是否必須首末各一required、是哪兩個同版SERVICE、次數與例外**；建議固定流程服務的政策獨立版本化 | 可能部分人免除或服務有不同定義，需例外條件與來源；未核定不由Codex挑examCode或把所有SERVICE都加入 |
| C03 MRI與個人variant | **提供每人GENERAL/ABDOMEN來源及適用其他exam的variant規則；建議未知可留PLANNED但不執行／排程受影響Task** | 若老師要求登記時必確認，則MRI UNKNOWN直接422。不能將UNKNOWN當GENERAL／ABDOMEN，不能從T11偏好推定個人要做腹部MRI |
| C04 required與硬前置的關係 | **核對個人需求如何滿足已核可HARD前置；缺件回報人工補來源，不自動增加臨床檢查** | 若允許按明確套組／政策自動補前置，須提供核可版本、required語意與例外；仍不把SOFT偏好變hard |
| C05 Ruleset核可與時間政策 | **明確誰有權核可老師規則及來源一致性；實際日期／必要硬窗另提供** | 純預登記可保留未知起訖，但不能借此核可RS或開場；老師版本若仍DRAFT，真CreateVisit仍阻擋 |
| C06 capacity／demand／PET／路徑等 | 先提供與實際選取檢查相關的資料；**不要求全28類都備齊才能規劃單人需求** | 不足會阻擋相應開場／執行／排程，而非讓Codex填容量=1、假站點或假移動時間。純登記與solver資料門檻分開 |

可請老師先提供最小合成樣本：3位不同需求者、1位MRI變體未知者、1個缺前置案例，以及首末服務政策。不需要在Git或聊天放真實姓名、證號、醫療資訊；正式來源透過核可受控管道提供，設計／測試只用合成ID。

## 具體實作順序與每階段出口

| 順序 | 範圍 | 依賴與完成條件 |
|---|---|---|
| 0（本輪） | 完成14～17四文件，人工審核 | HEAD/branch不變，沒有程式／DB修改 |
| 1：F4-A | 純DTO/validator、source/writeGrant/writer/journal ports、RegistrationPlan與合成測試 | 可直接做A01～A06；不新增可呼叫的正式寫入route、不接真DB DML，未決政策清楚blocked |
| 2：政策鎖定 | B01/B02/B04/B05/B06及C01～C05最小資料 | 確認首期Create+Append，固定source contract與首末／UNKNOWN政策；不能拿Demo當核定 |
| 3：F4-B設計/隔離實作 | 核可精確Migration稿、DB packages／runtime grants、全部V1 writer改造與grant管理 | B03/B09、隔離Oracle多連線試驗、舊帳號直寫失敗；本輪不提前執行 |
| 4：F4-C後端命令 | W03/W04、command journal、source audit、CAS／transaction／完整預設關閉security chain | 所有失敗整筆rollback，來源與owner同交易；仍不向正式環境開flag |
| 5：驗收／前端 | contract adapter、DRAFT政策同步、單筆lookup/context與斷線重送 | 另案允許修改React/Android；先離線合成E2E，再經人工授權的隔離DB |
| 6：正式啟用 | 維護窗口、credential drain、權限對帳、G01/需求核可、逐筆驗收 | 必須另有明確操作授權；不能因單元測試通過就啟用V2 |
| 7：後續功能 | W05更正撤回、報到／Execution／取消與結束、ADAPTER／歷史移交 | 各自新範圍，不能順便開啟；F4首期不做solver／叫號 |

### 建議下一步

最合理下一輪是 **F4-A：無DML的登記需求驗證與計畫器**。它能具體驗證DTO、少數項目需求、來源關聯、首末策略、variant與狀態矩陣，並以fake ports驗拒絕預設，不需要修改Oracle或現有V1/前端。

開始真正寫入實作前，優先請使用者選 B01（DRAFT預登記）、B02（核可後server補首末）、B03（接受schema/DB fence整包）、B04（首期只Create+Append），再向老師取得C01/C02/C03/C04資料。未確認的正式grant與DB權限不以程式猜測補齊。

## 本輪證據界線

只對照版本庫程式與production交付SQL、F1～F3文件及Web/Android DTO。未重新讀真庫、未跑新後端測試、未執行Migration、未建/改VI/TA、未核可RS或開場、未啟用writes、未commit/push/PR。F3既有測試／commit保留，不能把本設計當F4功能已完成。

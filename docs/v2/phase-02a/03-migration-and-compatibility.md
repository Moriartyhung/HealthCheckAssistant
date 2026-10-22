# V1／V2 遷移、相容與回復計畫（最終修訂）

2026-10-17，Phase 02A Final。這是設計文件；以下資料庫及程式步驟均未執行，沒有可執行 Migration 交付。Oracle 正式環境仍未驗證。規則／22 表資料字典與 ERD 見 [02](02-v2-schema-and-erd.md)，完整約束及人工閘門見 [07](07-final-design-validation.md)。

## 1. 保留與寫入責任

V1 六表結構及原資料均保留，PATIENT 仍為共用身分。新增 V2.0 22 表含 HC_CAL_REV，並非21表；六表加新增共28表，連同V2.1三表共31表。舊欄位不改名、原PK不重編、原確認碼不刪除，不用V2進階狀態擴張舊enum。

| 範圍／模式 | 唯一業務真相 | 唯一 writer／投影 |
| --- | --- | --- |
| 尚未切流 legacy | PATIENT_EXAM、CHECK_CONFIRMATION及V1目錄 | 原V1；shadow只能在隔離副本，不能拿舊快照回寫生產 |
| ADAPTER相容visit | HC_VISIT_EXAM決定業務狀態；HC_TOKEN是該scope授權狀態 | 同一adapter在單一Oracle transaction更新task／token／事件與V1兩態投影；失敗全部回滾，舊表不是另一個決策者 |
| ADVANCED visit | V2 task／attempt／token／事件 | 新版入口；不可經原WS1／WS2，也不投影成舊PENDING |
| 身分資料 | PATIENT | 統一管理入口，依病人模式授權；不得建立第二個姓名主檔 |
| 規則／日曆 | 固定ruleset與已發布CAL_REV | 專用發布流程；既有版本不改，更新建新版本 |
| ARCHIVE | 保真快照＋來源映射 | 唯讀；不參與現場、adapter或solver |

CS只是模式資料，原V1完全不讀它；必須先統一部署入口、禁止原V1 instance／批次直接寫已切流scope，才能把MODE改ADAPTER。不能以新增scope列宣稱已防雙寫。對帳不一致時將scope FROZEN並停寫，不以「取較新時間／COMPLETED優先」自行修資料。V1與進階模式若共享實際資源，必須有統一占用資料或隔離時段；缺資料不可宣稱進階排程已避免全場資源衝突。

## 2. 來源映射與不造假原則

| V1來源 | 目標與規則 |
| --- | --- |
| PATIENT | 原主檔保留，VISIT引用原PATIENT_ID；沒有關聯／需求者不自動製造visit |
| CHECK_STATION | legacy版本的CP.LEGACY_STATION_ID；老師43站另有來源，須人工核對才跨目錄對照 |
| EXAM_ITEM | legacy ED／OF與EM；不從HH:mm開放時刻相減取得處理時間，不把V1五項直接當正式28類 |
| EXAM_PREREQUISITE | legacy ER.PRECEDENCE：required→exam，END→START，min lag=0，保留既有AND語意；與老師新版本分開 |
| PATIENT_EXAM | 已分類資料才映射TA與PM；原STATUS／COMPLETED_AT保留，SOURCE_GENERATION與row hash防重複；不從PENDING判定是否歷史 |
| CHECK_CONFIRMATION | 原CODE1與時間全留；需要對照時TK.ORIGIN=LEGACY，hash＋LEGACY_CODE1，不設定新期限、不以新碼規則淘汰舊碼 |

### 2.1 現行待辦、歷史、未知三分流（M10）

1. **已證明歷史**：建立MODE=ARCHIVE的容器／FLOW_MODE=ARCHIVE的visit；真實場次日期缺失可NULL，不能用匯入日替代。TA保留來源狀態，不製造報到／開始／排隊時間；只讀。PM.IS_CURRENT=N表示不擁有現行legacy寫入權，ENDED_AT是映射記錄時間，不是臨床時間。
2. **已證明現行且場次／規則映射齊全**：在明確LIVE場次建LEGACY_COMPAT visit，停寫對帳後才切ADAPTER；不能直接將archive visit改LIVE。若之前曾保留archive快照，建立新的現行task／PM世代，保留舊映射且僅一current。
3. **PENDING但場次／現行性未知**：維持V1原模式，不強制封存、不猜日期、不掛adapter、不排程。MB/MI記待人工分類；隔離副本可保存快照，不能冒充可寫live task。
4. **完成時間／狀態不合法或時區未知**：保留來源與異常，阻擋對應列的現場切流；不填入現在時間修正。無法可靠轉成TS時只保留原快照，不能宣稱已完成V2時間遷移。

### 2.2 執行歷史與確認碼（M05/M06）

WS1.CREATED_AT不是實際開始；USED_AT−CREATED_AT不是檢查時間。V1目錄站點不證明歷史實際站點。預設不替歷史建立attempt；有可信來源時可建LEGACY_IMPORT且STARTED_AT=NULL、ENDED_AT=已知完成時間。

adapter舊WS2只有完成操作：EE.TASK_COMPLETED、EXECUTION_ID=NULL，並完成TA；不為了滿足LIVE約束造STARTED_AT。HC_EXEC_EVENT的TASK_ID必填，attempt FK可空，已實際反映在02／07。

legacy碼依原次序判斷不存在404、已用409、檢查已完成409；多個unused碼全部保留，失敗方claim回滾，其他unused碼不改used。ORIGIN=LEGACY不得用於進階API授權。

新V2碼由可信工作站context核准AUTHORIZED_OFFERING_ID，FK保證同task、同exam、同ruleset、同session。有attempt時還須同一授權站；WS2必須驗證可信站點身份及該context，不能只信任request自報stationId。發碼不等於實際開始，實際STARTED事件另記。新碼期限由後續核可的操作政策提供，未定時不可啟用新碼，不預設5分鐘等數值。

## 3. 相容API與狀態隔離（M03/M04）

保留既有11個method/path、JSON欄位／null、HTTP code、message、排序與HH:mm邊界（01有清單）。完整V2另用版本路徑與visitId。相容scope每人明確一visit、legacy exam固定站，同人同站最多一項，task只允許PENDING／COMPLETED。

| 操作 | 相容規格 |
| --- | --- |
| 舊GET exams/progress/next | 只讀該scope／legacy資料；NEXT仍EXAM_ID升冪，不以solver改舊排序；不得跨場聚合進度 |
| 舊WS1 | 原拒絕／成功與多unused碼語意保留；發legacy碼時在同交易建立需要的TK映射，不改task進階狀態 |
| 舊WS2 | 同交易鎖／claim舊碼和TK、條件完成TA、更新PATIENT_EXAM、記事件，任一步失敗皆回滾 |
| 安排PUT | omitted/null保留、[]要求移除；已完成或任意碼禁止移除。合法移除刪舊pending投影、TA轉CANCELLED並PM.current=N，不再對舊WS1可見。重加建新task／generation，不復用取消歷史 |
| 病人DELETE | 舊關聯照舊阻擋；V2歷史FK也會增加阻擋，這個保留歷史政策須人工接受；不能聲稱可刪個案集合完全不變 |
| 進階狀態 | QUEUED/IN_PROGRESS/CANCELLED/SKIPPED不可一律映射為舊PENDING；同一active task不混用兩種入口。需要進階流程時新建明確ADVANCED visit與新需求，舊碼處理／停用政策先核可，不偷切既有scope |

PM故意不引用原PATIENT_EXAM的FK，以免原本合法pending移除被新FK擋住；來源鍵由快照、hash及世代保證。PM的task／visit／病人仍有實體複合FK，不放棄新模型的完整性。

鎖序統一：SE → PATIENT（病歷號排序）→ VI → TA（TASK_ID排序）→ PATIENT_EXAM（EXAM_ID排序）→ TK／CHECK_CONFIRMATION → CS。規則／日曆發布持SE鎖；相同請求的payload hash不一致回衝突。不能讓未改造的舊服務與這套鎖序並行切流。

## 4. 正式規則與資料載入計畫（M01/M02/M08）

- 老師來源以新RS保留txt hash與07列出的11條規則原文。43列解析為28個ED、43個CP、43個OF，分鐘×60；本次未匯入，這是核對後的映射數。顯示名稱與原代碼保留，不新增假的老師類別碼（應用EXAM_CODE是內部穩定識別）。
- T02同類擇一是HARD；T03/T04分別ER.FIRST/LAST HARD，在ADVANCED需求生成時確保首末各一required task。對每位受檢者只產生實際所需項目，不能要求全做28類。
- T05位置10F是已知事實，中午完成是SOFT；T10 08:00是場次開始基準，09:30是腹超SOFT目標；T11是SOFT排序，不能新增硬性空腹時間／餐飲限制。跨人FIFO不是這11條的內容，RS的arrival policy=NONE，不擅自加入先到先做。
- MRI只在TA.VARIANT_CODE=ABDOMEN時套腹部MRI優先；GENERAL／UNKNOWN不套。PET的CP.LOCATION_ID=NULL。老師未提供capacity、resource demand、ends、token期限；保持NULL或不建日曆，不填預設1／16:00等假值。
- T06–T09區間只建立TR.HINT並保留未確定來源點／mobility。已核實路徑才建EDGE；不以10F為當然起點、不推反向／站對站矩陣。必要路徑缺失時排程輸入阻擋。
- V2使用[start,end)及最晚完成anchor；連續容量區段可跨越但必須全程滿足容量，關閉缺口不可跨。預估duration不代表實際占用，實際開始／完成另記。

## 5. 版本、發布與建表依賴（M07/M09）

RS已核可內容不可變；新老師規則建新RS，原SESSION綁定不漂移。CA為每次日曆的完整revision父紀錄，CW/OW含同session、同RS、同revision複合FK。修改建立DRAFT revision，確認容量／起訖來源與不重疊後發布；保留舊版本，SE.ACTIVE_CAL_REV交易切換並STATE_REV+1。ALLOW/BLOCK服務覆寫按02運算，無覆寫繼承站點，不把無列當24小時開放或停用。

每個會影響solver的task／需求／觀察／執行／手動鎖定變更持SE鎖並加STATE_REV。CS切換GENERATION+1，VE.SCOPE_CHANGED在同交易記from/to、操作者、request及payload hash；初始無visit的LEGACY設定不用偽造visit。

後續DDL依賴順序（尚未執行）：
1. MB → RS → ED/LO → CP/OF/ER/TR；EM在其父皆存在後。
2. SE先以active指標NULL建立 → CA（同場parent FK可延後同批核對）→ CW/OW → 回補SE active-calendar FK。
3. VI → TA → EX → EE/TK/VE → PM/CS → MI；涉及V1父表先核實原owner及型別。
4. V2.1才建PR → PC → PT及其鍵，再加入SE.ACTIVE_PLAN_RUN_ID與同session FK；V2.0不建立指向不存在PR的FK。
5. 函數唯一索引及07的交易守衛一起驗證，不以普通CHECK代替跨表條件。Oracle DDL不能靠一個應用transaction整批rollback，分階段記錄／復原；本次不提供或執行DDL。

## 6. 遷移階段、驗收與停寫門檻

| 階段 | 後續授權後才可做 | 通過／停止條件 |
| --- | --- | --- |
| G0 人工審核 | 核可02／07、Oracle只讀盤點、補環境／容量／日曆／路徑／個人需求與時區來源 | 檔案設計完成不代替真庫驗證；本次停在此之前等待審核 |
| G1 可恢復副本 | 備份SCN／時間／hash，實際還原隔離副本 | 還原與核對成功才寫副本；不能只有備份聲明 |
| G2 空模型 | 另行撰寫versioned DDL，按第5節依賴建立22表／鍵／索引／權限 | 六表不改；metadata逐項對02／07；失敗保留逐步紀錄，不drop舊表 |
| G3 分類匯入 | 一致來源快照；歷史／現行／未知分流；MB記來源與轉換版本 | 每列恰有對照或MI；同batch重跑不重複，來源hash變則阻擋覆蓋，現場完成不能被舊快照回寫 |
| G4 正式老師模型 | 43／28映射、11規則硬軟核對；資料完整度與核可分開 | 規則可核可不代表日曆可發布；PET未知／缺路徑與容量等仍阻擋對應LIVE排程 |
| G5 契約／競爭演練 | 副本adapter／進階隔離、同碼雙送、不同碼同task、移除與發碼競爭、事件／版本CAS | 11 API契約、一次成功、失敗全回滾、無開始時間造假、無跨場／站token；0未解切流BLOCKER |
| G6 最終切流 | 停寫drain、一致最終快照與對帳、所有writer切統一入口、CS切換並記事件 | 來源六表鍵／status／時間／所有碼保真；一個scope一個決策者；失敗不半切 |
| G7 觀察／回復 | 核對投影、token、完成數、鎖等待與錯誤；保留全部歷史 | 發生差異FROZEN停寫修復，不取較新狀態自動蓋掉 |

逐表COUNT、PK集合、規範化row hash、原姓名位元組、STATUS／COMPLETED_AT、CODE1／used、來源與對照筆數、constraint VALIDATED都要核對。兩份相同seed不重跑；正式來源row count不能用檔案INSERT數量冒充。中文編碼／Oracle charset核實前不轉寫原seed。

## 7. 回復策略

切流前：原V1仍為writer，停用新功能即可；保留新表／MB/MI供診斷，不刪六表。DDL失敗以已記錄階段修復，不假稱可SQL rollback整個schema。

ADAPTER切流後：先FROZEN並drain，確認所有可表達業務變更已同交易投影、沒有進階狀態或V2-only需求、token與完成狀態0差異，再用統一入口切回LEGACY並記VE歷史。若已存在V2訪視FK，舊版DELETE語意可能受限；回舊JAR前也必須接受該限制，不能用刪新表解除保護。沒有可信visit的原LEGACY不變，無需造切換事件。

ADVANCED、跨場、站點擇一或進階實際事件產生後：不能直接回舊JAR／壓平舊PK；停寫保存結果，採修復前進或人工現場流程。不得丟V2完成／重新開啟已完成task救火。歷史archive不接受反向寫回live。

## 8. V2.1 排程資料契約

PR固定RS、CA、STATE_REV、完整INPUT_JSON及hash、solver版本與參數、travel政策與所選有向EDGE秒數、目標各分量；PC固定候選與實際容量／服務日曆；PT不取代EX實際紀錄。沒有容量、結束時間、必要路徑、適用檢查／variant或初始位置時，標DATA_INCOMPLETE，不呼叫solver。

硬約束：每個必做task恰選一站；首末關、已核可前置；個人及站點全時線容量、已知移動／實際鎖定、場次開始、實際硬窗。軟項：10F中午目標、腹超09:30、明列的空腹優先；違反軟項須顯示偏離，不變成「不可完成」。權重／多目標順序未提供，只存規則建議；正式求解發布前核可政策，不填任意係數。

發布持SE鎖核對ACTIVE_CAL_REV、STATE_REV、BASE_REVISION_HASH及當前事實；每場最多一個PUBLISHED PR，ACTIVE_PLAN_RUN_ID必屬同場。UNKNOWN/MODEL_INVALID/INFEASIBLE不覆蓋舊有效計畫；FEASIBLE不標最優。跨站共享設備／人員若另有來源證實，需先擴充模型，不在此虛設數量。

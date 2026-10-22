# V1 相容性、完整性與主要阻礙

本文件區分已觀察到的程式行為與規劃中的控制；新建表與匯入完成不代表控制已實作。現況依01、實體欄位依02B/production，G01～G08依02A/07。規則版本 `TCHR2026_608BA873D2379FB0B04A` 為DRAFT。

## 1. 來源與寫入責任

|目前／未來模式|唯一真相與writer|不可做的捷徑|
|---|---|---|
|目前未切流V1|V1 PATIENT_EXAM／CHECK_CONFIRMATION，原服務writer|不能只把scope寫ADAPTER就稱已切流；原碼不讀scope|
|目前V2定義|七表152筆，DRAFT，人工匯入版本；應用尚未讀寫|不能用最新ID或資料完整筆數當發布核准|
|未來ADVANCED|明確新場次／visit，TA／EX／TK／事件由V2命令服務管理|不能把同一現行V1需求複製進V2再由兩套WS各自完成；不能把進階狀態投影為PENDING|
|未來ADAPTER|TA業務狀態為準；一個adapter同Oracle交易更新TK／事件及V1兩態投影|不能拆成兩個交易／排程補同步／採較新時間覆蓋|
|共用身分PATIENT|沿用唯一病人主檔及統一管理入口|不能新增V2姓名主檔或在V2 request偷偷更新姓名|
|ARCHIVE|只讀快照／映射，不持有current寫權|不能把未知PENDING封存，或把archive直接轉LIVE|

讀取先行不需切動V1 writer，這是第一階段可控制的範圍。V2寫入前，需證明同病人的現場工作不受舊API另行改動；CS只是一張資料表，不是資料庫權限防線。若暫無法統一所有writer，維持唯讀並關閉visit／現場命令。FROZEN的停寫也必須由所有入口遵守，不是寫列就會生效。

## 2. 風險與阻擋點

|編號／程度|實際證據與影響|設計處理／驗收閘門|
|---|---|---|
|R01 阻擋現場|HC_RULESET.STATUS=DRAFT；原程式沒有G01或發布服務|只允許授權預覽；無APPROVED時候選列表空。不提供任意PATCH status，需完整G01及來源核對|
|R02 阻擋寫入|pom／程式未有認證／角色／可信站授權；舊WS2只收code1|選定真實身份供應方式、server principal／資源權限後才開寫；body/header自報站不算授權，新token需同offering|
|R03 阻擋切流|舊Service／Repository直接寫V1，不查CS；管理PUT也會改需求|drain、統一入口、mode policy、映射／0差異對帳；所有writer改造到位前不切ADAPTER|
|R04 阻擋場次OPEN|152筆不含場次日曆；結束、capacity、resource demand未提供|可存DRAFT部分資料，缺件明示；不設16:00、容量1、demand1；G02/G03完整才OPEN。無日曆不算全天可用|
|R05 阻擋相應排程|TR四筆HINT，沒有核實起點／方向／mobility；PET位置NULL|只顯示提示；不推10F起點、反向／同樓零秒，未知必要路徑回缺件。solver在V2.1，這輪不實作|
|R06 阻擋新發碼|RS.TOKEN_TTL_SEC=NULL，未有可信站context|G05期限核可與授權機制完成前D06關閉；不為legacy碼新增到期、不接受LEGACY origin走進階端點|
|R07 阻擋需求寫入|HC_VISIT／HC_VISIT_EXAM無需求文件SOURCE_REF，只有審計／SOURCE_KIND|先核可來源文件不可變索引及關聯保存，或另提模型修訂；不造欄位、不錯用EE的事件型別，不把暫存log當完整證據|
|R08 高|V1 GET／admin依PATIENT_ID全域聚合，沒有session；跨場複製會混進度|V2全部以visit/session查詢；V1未切流不讀V2。ADAPTER限定唯一selected visit及兩態|
|R09 高|V1 PATIENT_EXAM PK僅(patient,exam)，相容狀態僅兩態|不可把多場、替代站、多次occurrence、QUEUED等壓回舊鍵；現場ADVANCED走獨立入口|
|R10 高|V1 WS1發碼不等於開始，歷史TIMESTAMP無時區|歷史不造STARTED_AT；可信來源時才轉OffsetDateTime；舊WS2完成可用無attempt的TASK_COMPLETED事件；新LIVE完成必有真實開始|
|R11 高|同人多unused舊碼、並送及不同碼同task|保留舊claim／complete次序與交易回滾；新服務統一鎖序與條件CAS、唯一active/success索引，Oracle競爭需另實測|
|R12 高|NAME／CODE的V2 CHAR與V1 BYTE語意不同，NUMBER(19)亦可超long|V1字串限制不擴張；V2 ID用BigInteger／JSON字串，NUMBER(10)不縮int；null不轉0，語系／字元集另核實|
|R13 高|V1 HH:mm邊界含end，V2資源區間[start,end)；TSTZ與local timestamp不同|保留原eligibility與JSON，不直接共用同一時間判定器。V2 timezone／offset、秒精度及跨offset唯一性需測|
|R14 中高|新HC_VISIT、CS等FK可能阻擋舊DELETE；目前舊SQL只顧V1兩表|舊DataIntegrityViolationException會回409但文案可能不足；保留歷史接受拒刪範圍增加。不要為向下相容刪V2列或cascade|
|R15 高|已發布內容不可變、同場同revision、STATE_REV尚無應用守衛|發布服務持鎖與CAS，日曆建立新rev；所有影響現場/排程狀態的變動STATE_REV+1。不能把ROW_VERSION與STATE_REV混為同一概念|
|R16 中高|EE/VE僅特定事件enum；沒有叫號ticket、CALLED、建立命令冪等表|僅QUEUED介面；新建重複409、事件命令依現有request/hash回放，發碼不保證取回舊明碼。完整叫號另審，不改enum湊功能|
|R17 中高|GlobalExceptionHandler對新body錯誤可能套WS1訊息|V2限定advice＋優先順序測試；V1所有message/null/status保持；scope外不改原錯誤格式|
|R18 高|目前測試多mock、歷史README通過數不同；三個OracleIT有DML|不把mock交易順序等同Oracle競爭；普通測試與可寫IT分流，不能在本輪執行或誤用正式庫|
|R19 中高|02A預留ACTIVE_PLAN_RUN_ID，但02B實體已延後；MODE有引號，CW/OW有UTC虛擬欄|DAO嚴格依實體DDL；寫`"MODE"`、不INSERT OPENS_AT_UTC，不SELECT ACTIVE_PLAN_RUN_ID／三張PLAN表|
|R20 高|跨場若共用同一站資源，單場模型不自動防全場碰撞|先核可物理資源隔離或共享占用政策；未具備前不能宣稱多場同時安全執行／全場無衝突|

## 3. V1契約不可退化的具體項目

WS1業務拒絕200／allowed=false，examId／examName省略而code1=null；remainingExams排序及排除本項語意不變。WS2不存在404、已用409優先於已完成409，失敗不消耗別的unused碼；不追補新期限或再檢關站。Next仍依EXAM_ID最小可行項，不能偷偷改成新的優先權／solver排序。

管理PUT的examIds omitted/null保留、[]要求移除；已完成或有任何碼都不可移除；同站最多一項及所有前置的AND語意保留。ADAPTER合法移除須同交易取消V2 task、撤current映射並刪V1合法pending投影；重新加入建新task/generation，不能復用已取消歷史。V2新規則不直接替換V1 EXAM_PREREQUISITE。

V1現有React及Android使用原api路徑與欄位；本階段不改API client。V2預覽是新增能力，不增加舊client必填欄位、不擴張舊ExamStatus enum、不回傳19位數字讓JS四捨五入。

## 4. 發布與回復邊界

規則來源已確認與核可狀態不同；G01核可不代表場次日曆／容量／需求／必要路徑全部齊備，不能一個isReady布林掩蓋。核可前不讀DRAFT來執行；核可後內容不可改，新增規則政策建新版本。SOFT違反只回偏離，不因超過09:30／中午而拒完成；MIN_FAST_SEC不可因建議補造。

唯讀階段可停用新路由回原V1，資料不需反向同步。DRAFT容器／需求已寫入後要保存供追溯，不能靠回舊JAR刪除結果；V2 FK會繼續保護資料。ADAPTER切回先FROZEN／drain及兩態投影0差異；ADVANCED產生後不保證可無損回V1，採停寫、保留事件及修復前進。這是後續計畫，不在本輪執行切換、備份或回復。

## 5. 仍須人工決定的輸入

身份／角色／站點授權供應方式、需求來源持久化、可進ADVANCED病人範圍、G01發布人與policy、場次真實日期與結束、開放／休息日曆與容量／demand、token期限、MRI個人變體、PET地點、必要有向路徑、共享資源及叫號需求。這些資料不能從152筆定義推算。

Phase 02B／02C已成功由使用者確認，無需重建或重匯；本輪未檢驗當前真庫欄位、權限、索引執行計畫、連線時區、觸發器、鎖與效能。既有文件的歷史「未部署」保留為當時紀錄，不可推翻本輪已提供現況，也不能把人工回報擴張成新API已測通。

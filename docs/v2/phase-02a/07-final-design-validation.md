# Phase 02A 最終設計驗證與人工審核

日期：2026-10-17（Asia/Taipei）。狀態：**文件修訂可供人工審核；未驗證 Oracle，未進入 Phase 02B。**

本文件與 [02 資料字典／ERD](02-v2-schema-and-erd.md)、[03 遷移／回復](03-migration-and-compatibility.md) 為現行候選規格。06 是歷史審查與缺口依據，其「單位未知／規則未提供／21表」等當時結論已由本輪正式規則與最終模型取代。下述「完成」只指設計修訂，不指DB／應用實作或驗證通過。

## 1. M01～M10 修正結果

| 項目 | 實際反映至設計的修正 | 核對位置 |
| --- | --- | --- |
| M01 | 第三欄確定分鐘；43列×60換算；28類與同名編號擇一正式採用；來源txt與本輪11條規則分開留證；不再全部列缺件 | 02§3、06§2補註、04、本文§2 |
| M02 | 移除含混的REPORT_ORDER型別；ER.FIRST/LAST是同人首末硬規則；RS跨人arrival政策獨立，NONE表示未提供／不啟用FIFO，沒有自造先到先做 | 02的RS/ER、03§4、本文ER約束 |
| M03 | 分模式唯一業務真相；ADAPTER由TA決策、六表同transaction投影，原writer切斷；有差異FROZEN，不取較新狀態覆蓋 | 02§7、03§1/3/6 |
| M04 | 相容active task僅兩態；進階狀態不偽裝PENDING；合法移除CANCELLED須同時解除current映射；新碼不替舊碼加期限 | 03§3、本文G04 |
| M05 | TK加入visit/session/ruleset/exam及授權offering，與attempt同站複合FK；ORIGIN分V2/LEGACY；新API核可信工作站context，不接受舊碼繞過 | 02 TK欄位／ERD、TK FK及G05 |
| M06 | EE.TASK_ID必填、EXECUTION_ID可NULL，舊WS2可記事件而無attempt；歷史不造STARTED_AT；LIVE attempt仍驗真實開始／完成 | 02 EE/EX／ERD、03§2.2 |
| M07 | 新增HC_CAL_REV父表；CW/OW引用同版日曆；SE固定active revision／STATE_REV，PR凍結CAL_REV；CS世代＋VE切換事件完整留史 | 02 SE/CA/CW/OW/VE/PR及ERD、03§5 |
| M08 | 硬上界改名LATEST_END_AT；V2[start,end)，V1邊界保留；容量連續變化可跨，關閉間隙不可跨；老師建議不塞硬窗 | 02§2/3、03§4、本文G03/G08 |
| M09 | 本文逐表登錄完整PK/UK/FK/單列CHECK；跨表發布、同病人、同場次、同授權站、同parent run另有明確鎖與守衛 | 本文§4/5，不再只寫「未來補複合鍵」 |
| M10 | 明分歷史／現行／未知：archive只讀不可ADAPTER，未知現行待辦留V1；核實LIVE另建visit/current映射，不能把archive改現場 | 02 VI/CS/PM、03§2.1/7 |

## 2. 正式來源、11條規則與已知映射

### 2.1 來源證據

- [checkpoint_utf8.txt](../reference/checkpoint_utf8.txt)：749 bytes，SHA-256 `0460494096178B1E0A3D86339E76EC534E9D78FD79BB854CAC4C909FDA926683`；43個非空白列、43唯一代碼、28類，逐列原文見06§2。
- 本輪使用者訊息明確補充第三欄單位及以下11條正式規則；其原文保存在本節，之後RS.RULES_TEXT保存同一版本。訊息規則未被冒充為txt內欄位，reference原件不改。
- 原始來源是「預估所需分鐘」，乘60所得是估計秒數；不宣稱實測精度，也不將每個替代站的時間全加成一位受檢者總工時。

### 2.2 老師規則原文（T01～T11）

1. 格式為：名稱;編號;預估所需分鐘。
2. 有數字的 checkpoint 為擇一，同類檢查只需完成其中一站。
3. 第一關為櫃檯，先報到。
4. 最後一關為後櫃檯，核對完成。
5. 編號 299 以前項目位於 10F 健檢中心，建議中午前完成。
6. 腹部超音波、腸胃鏡位於 11F，移動需 5～10 分鐘。
7. CT、MRI 位於檢驗大樓放射科，移動需 5～15 分鐘。
8. 心超位於 7F，移動需 5～10 分鐘。
9. 頸動脈超音波位於 8F，移動需 5～10 分鐘。
10. 08:00 開始健檢，腹部超音波建議 09:30 前完成。
11. 空腹項目建議優先：抽血、腹部超音波、腹部 MRI、PET、冠狀動脈 CT。

強制部分：格式／分鐘、同類擇一、櫃檯先、後櫃檯最後、已提供地點事實、08:00開始基準。建議部分：10F中午前、腹超09:30前、五類空腹優先。移動範圍是來源區間，尚非已確定起終點／方向的硬路徑矩陣。所有老師「建議」只設SOFT，不因超過建議時間拒絕完成。

### 2.3 28 類、站點、分鐘與秒數

本表類別名不是新增老師代碼；內部EXAM_CODE另依穩定命名規範產生，需人工核對。多站組各站皆相同估時。

| 類別 | checkpoint代碼 | 每站分鐘 | 每站秒 | 位置／特殊適用 |
| --- | --- | --- | --- | --- |
| 櫃檯 | 11、12、13 | 5 | 300 | 10F；FIRST |
| 骨密度 | 21、22 | 10 | 600 | 10F |
| X光 | 31、32 | 10 | 600 | 10F |
| 耳鼻喉科 | 41 | 10 | 600 | 10F |
| 眼科 | 51 | 10 | 600 | 10F |
| 牙科 | 61 | 10 | 600 | 10F |
| 聽力 | 42 | 10 | 600 | 10F |
| 體脂肪 | 71 | 10 | 600 | 10F |
| 婦產科 | 81 | 15 | 900 | 10F |
| 內外科 | 91 | 10 | 600 | 10F |
| 動脈硬化 | 111 | 10 | 600 | 10F |
| 乳超 | 121 | 15 | 900 | 10F |
| 甲超 | 131 | 10 | 600 | 10F |
| 後櫃檯 | 141、142、143 | 5 | 300 | 10F；LAST，中午為軟目標不壓過末關 |
| 身高體重血壓 | 151、152、153、154 | 8 | 480 | 10F |
| 視力 | 161、162、163、164 | 10 | 600 | 10F |
| 抽血 | 171 | 5 | 300 | 10F；空腹SOFT |
| 肺功能 | 181 | 10 | 600 | 10F |
| 心電圖 | 191、192 | 10 | 600 | 10F |
| 領早餐 | 201 | 3 | 180 | 10F；領取不等於已進食 |
| 腹部超音波 | 301、302、303 | 10 | 600 | 11F；09:30與空腹SOFT |
| 麻醉腸胃鏡 | 311 | 90 | 5400 | 11F；對應老師腸胃鏡，不拆造額外服務 |
| CT | 401 | 10 | 600 | 檢驗大樓放射科，樓層NULL |
| 冠狀動脈CT | 402 | 60 | 3600 | 檢驗大樓放射科；空腹SOFT |
| MRI | 501 | 30 | 1800 | 檢驗大樓放射科；僅ABDOMEN variant套空腹SOFT |
| 心超 | 601 | 25 | 1500 | 7F，建物未提供 |
| 頸動脈超音波 | 701 | 30 | 1800 | 8F，建物未提供 |
| PET | 801 | 180 | 10800 | 地點NULL；空腹SOFT |

10F有33個checkpoint（20類），11F有4個（2類），放射科3個（3類），7F／8F／PET各1個，共43個。中午目標表達為當地12:00，09:30目標以當地該時刻表達；軟偏離採正逾時秒數，等於目標視為零偏離，這是V2表示約定而非新增硬門檻。未提供任何關站時刻／容量。

## 3. 最終候選表清單與數量

| 群組 | 表名 | 數量 |
| --- | --- | --- |
| 保留V1 | PATIENT、CHECK_STATION、EXAM_ITEM、EXAM_PREREQUISITE、PATIENT_EXAM、CHECK_CONFIRMATION | 6 |
| 定義／規則 | HC_RULESET、HC_EXAM_DEF、HC_LOCATION、HC_CHECKPOINT、HC_OFFERING、HC_EXAM_RULE、HC_TRAVEL_TIME | 7 |
| 場次／日曆／visit | HC_SESSION、**HC_CAL_REV**、HC_CP_WINDOW、HC_OFFER_WINDOW、HC_VISIT | 5 |
| task／執行／授權／事件 | HC_VISIT_EXAM、HC_EXECUTION、HC_EXEC_EVENT、HC_TOKEN、HC_VISIT_EVENT | 5 |
| 相容／匯入 | HC_LEGACY_EXAM_MAP、HC_LEGACY_PE_MAP、HC_COMPAT_SCOPE、HC_MIG_BATCH、HC_MIG_ISSUE | 5 |
| V2.0新增合計 | 上述新增各群組 | **22** |
| V2.0保留期總計 | 6＋22；PATIENT只算一次 | **28** |
| V2.1預留 | HC_PLAN_RUN、HC_PLAN_CANDIDATE、HC_PLAN_TASK | 3 |
| 全部候選 | 6＋22＋3 | **31** |

比06的21表基線多1個HC_CAL_REV，是M07需要的版本父實體，避免無法用FK保證revision存在。兩種window分別表示站點容量與服務ALLOW/BLOCK覆寫，無重複複製需求；兩種事件分task／visit，保留。沒有證據需要增加人員／設備表或OR前置群組，這些不是隱藏的已支援功能。

## 4. 完整 PK、FK、UNIQUE、CHECK 登錄

### 4.1 記法與共通規格

表短稱及每欄型別、N/Y在02§4/5完整定義。以下 **PK、U、F清單為封閉清單**；每列各類按列出順序命名PK_短稱、U_短稱_01起、F_短稱_01起；每表CHECK依下列條件由左至右命名C_短稱_01起。條件唯一索引用X_短稱_用途命名。N欄均NOT NULL，未另列的欄位不增加推測預設。NUMBER整數型別限制小數，所有秒／分鐘／數量欄另受下列正值或非負條件約束。

以下符號是精確規格簡記，不是已執行SQL。FK右側只寫短稱（例如RULESET_ID→RS）時，明確表示引用該父表PK的同名欄；所有複合引用皆逐欄列出。

- POS(x)：x>0；NONNEG(x)：x≥0；OPT_POS(x)：x IS NULL OR x>0；OPT_NONNEG(x)：x IS NULL OR x≥0。
- TIME(x)：x為NULL或嚴格HH:mm（00:00～23:59），格式以24小時驗證；HASH(x)為64個十六進位字元。全表非NULL的HASH型別欄套此CHECK，CLOB內容／hash一致性用發布守衛，不能用普通CHECK跨表驗。
- ORDER(a,b)：a IS NULL OR b IS NULL OR b≥a；嚴格區間單獨寫b>a。
- FLAGS：所有FLAG欄限制Y/N。每表共通ROW_VERSION（如有）NONNEG；ID（PK/FK及revision）非NULL時POS，ARRIVAL_SEQ/GENERATION等若允許0會另列例外。CREATED_BY不可空字串（Oracle空字串即NULL），其他N字串同理。
- SOFT的PENALTY可以NULL表示未核可數字；非NULL必須>0。HARD的PENALTY必須NULL。未核可權重不阻止記錄正式建議，但阻止需該權重的計畫發布。不能把NULL改0默默忽略建議。
- 複合FK的可空欄位分支由CHECK明確限制；Oracle遇NULL可略過複合FK檢查，因此還有不含可空欄位的FK驗證task／visit／版本。
- 任何FK均無ON DELETE CASCADE；不使用延後任意違反約束。V1既有PK/FK/CHECK完整清單仍在01§2，本次不修改它們。

### 4.2 定義／規則七表

| 表 | PK | UNIQUE（依序） | FK（依序，左欄→父表欄） |
| --- | --- | --- | --- |
| RS | RULESET_ID | VERSION_CODE | 無 |
| ED | EXAM_DEF_ID | (RULESET_ID,EXAM_CODE)；(RULESET_ID,EXAM_DEF_ID) | RULESET_ID→RS.RULESET_ID |
| LO | LOCATION_ID | (RULESET_ID,LOCATION_CODE)；(RULESET_ID,LOCATION_ID) | RULESET_ID→RS.RULESET_ID |
| CP | CHECKPOINT_ID | (RULESET_ID,CHECKPOINT_CODE)；(RULESET_ID,CHECKPOINT_ID) | RULESET_ID→RS；(RULESET_ID,LOCATION_ID)→LO.(RULESET_ID,LOCATION_ID)；LEGACY_STATION_ID→CHECK_STATION.STATION_ID |
| OF | OFFERING_ID | (RULESET_ID,EXAM_DEF_ID,CHECKPOINT_ID)；(RULESET_ID,OFFERING_ID)；(RULESET_ID,EXAM_DEF_ID,OFFERING_ID) | (RULESET_ID,EXAM_DEF_ID)→ED.(RULESET_ID,EXAM_DEF_ID)；(RULESET_ID,CHECKPOINT_ID)→CP.(RULESET_ID,CHECKPOINT_ID) |
| ER | RULE_ID | (RULESET_ID,RULE_CODE) | RULESET_ID→RS；(RULESET_ID,FROM_EXAM_ID)→ED.(RULESET_ID,EXAM_DEF_ID)；(RULESET_ID,TO_EXAM_ID)→ED.(RULESET_ID,EXAM_DEF_ID) |
| TR | TRAVEL_ID | (RULESET_ID,TRAVEL_CODE) | RULESET_ID→RS；(RULESET_ID,FROM_LOCATION_ID)→LO.(RULESET_ID,LOCATION_ID)；(RULESET_ID,TO_LOCATION_ID)→LO.(RULESET_ID,LOCATION_ID) |

CHECK：

- RS：STATUS IN(DRAFT,APPROVED,RETIRED,ARCHIVE)；TIME(DEFAULT_START_LOCAL)；ARRIVAL_ORDER_SCOPE IN(NONE,SESSION,STATION)，ARRIVAL_ORDER_STRENGTH IN(NONE,HARD,SOFT)；SCOPE=NONE iff STRENGTH=NONE；NONE/HARD時PENALTY=NULL，SOFT時OPT_POS；OPT_POS(TOKEN_TTL_SEC)；APPROVED/RETIRED須APPROVED_AT與APPROVED_BY非NULL，DRAFT/ARCHIVE兩者皆NULL。SOURCE_HASH、SOURCE_REF、RULES_TEXT必填；核可內容hash由G01確認。
- ED：KIND IN(EXAM,SERVICE)；FLOW_ROLE IN(FIRST,NORMAL,LAST)；FASTING_MODE IN(UNKNOWN,NONE,REQUIRED)；REQUIRED時MIN_FAST_SEC非NULL且NONNEG，其他模式MIN_FAST_SEC=NULL。本輪所有老師類別不據T11啟用REQUIRED。
- LO：除共通ID／NN／HASH規則外無額外CHECK；樓層與建物可NULL，不驗代碼為樓層。
- CP：OPT_POS(SOURCE_LINE)。X_CP_LEG對LEGACY_STATION_ID非NULL列的(RULESET_ID,LEGACY_STATION_ID)唯一，NULL列兩個索引表達式都回NULL，避免誤擋未映射老師站。
- OF：OPT_POS(SOURCE_MINUTES)、OPT_POS(DURATION_SEC)、OPT_POS(RESOURCE_DEMAND)、OPT_POS(SOURCE_LINE)；SOURCE_MINUTES非NULL時DURATION_SEC必須非NULL且=SOURCE_MINUTES×60，SOURCE_MINUTES=NULL時DURATION_SEC可NULL或已核實正秒數。無capacity／demand預設。
- ER：RULE_TYPE IN(PRECEDENCE,FIRST,LAST,LOCAL_END_PREF,PRIORITY_PREF)；APPLIES_VARIANT IN(ANY,ABDOMEN)；STRENGTH IN(HARD,SOFT)及上述penalty條件。PRECEDENCE iff FROM_EXAM_ID非NULL，且FROM≠TO、兩anchor IN(START,END)、MIN_LAG非NULL且NONNEG、MAX_LAG可NULL或≥MIN、LOCAL_TIME=NULL、APPLIES_VARIANT=ANY。其餘型別FROM/anchors/MIN/MAX皆NULL。FIRST/LAST強制HARD、VARIANT=ANY、LOCAL_TIME=NULL；LOCAL_END_PREF強制SOFT、TIME(LOCAL_TIME)且非NULL；PRIORITY_PREF強制SOFT且LOCAL_TIME=NULL。T11 MRI一列VARIANT=ABDOMEN，其餘優先列ANY。
- TR：RECORD_KIND IN(HINT,EDGE)；NONNEG(MIN_SEC)、MAX_SEC≥MIN_SEC；EDGE須FROM_LOCATION_ID及MOBILITY_PROFILE非NULL、FROM≠TO，HINT允許未知來源／profile，不能拿HINT當EDGE。X_TR_EDGE限制EDGE列(RULESET_ID,FROM_LOCATION_ID,TO_LOCATION_ID,MOBILITY_PROFILE)唯一，HINT索引表達式全部NULL。相同位置的內部走動另需核實，不以同點EDGE或零值臆造。

另有X_ED_ROLE：FLOW_ROLE為FIRST/LAST時(RULESET_ID,FLOW_ROLE)唯一，NORMAL兩表達式NULL；確保一個規則版本最多各一類首末，發布時再確認各一類存在且與ER一致。SOFT權重待核可不阻止單位／正式規則的已確認狀態。

### 4.3 場次／日曆五表

| 表 | PK | UNIQUE（依序） | FK（依序） |
| --- | --- | --- | --- |
| SE | SESSION_ID | SESSION_CODE；(SESSION_ID,RULESET_ID) | RULESET_ID→RS；(SESSION_ID,ACTIVE_CAL_REV,RULESET_ID)→CA.(SESSION_ID,CAL_REV,RULESET_ID)；V2.1才加(ACTIVE_PLAN_RUN_ID,SESSION_ID)→PR.(RUN_ID,SESSION_ID) |
| CA | (SESSION_ID,CAL_REV) | (SESSION_ID,CAL_REV,RULESET_ID) | (SESSION_ID,RULESET_ID)→SE.(SESSION_ID,RULESET_ID)；(SESSION_ID,PARENT_REV)→CA.(SESSION_ID,CAL_REV) |
| CW | CP_WINDOW_ID | (SESSION_ID,CAL_REV,CHECKPOINT_ID,OPENS_AT) | (SESSION_ID,CAL_REV,RULESET_ID)→CA.(SESSION_ID,CAL_REV,RULESET_ID)；(RULESET_ID,CHECKPOINT_ID)→CP.(RULESET_ID,CHECKPOINT_ID) |
| OW | OFFER_WINDOW_ID | (SESSION_ID,CAL_REV,OFFERING_ID,WINDOW_KIND,OPENS_AT) | (SESSION_ID,CAL_REV,RULESET_ID)→CA.(SESSION_ID,CAL_REV,RULESET_ID)；(RULESET_ID,OFFERING_ID)→OF.(RULESET_ID,OFFERING_ID) |
| VI | VISIT_ID | (SESSION_ID,PATIENT_ID,OCCURRENCE_NO)；(VISIT_ID,RULESET_ID)；(VISIT_ID,PATIENT_ID)；(VISIT_ID,SESSION_ID,RULESET_ID) | (SESSION_ID,RULESET_ID)→SE.(SESSION_ID,RULESET_ID)；PATIENT_ID→PATIENT.PATIENT_ID |

CHECK：

- SE：MODE IN(LIVE,ARCHIVE)；STATUS IN(DRAFT,OPEN,CLOSED,ARCHIVED)；NONNEG(STATE_REV)；ORDER(STARTS_AT,ENDS_AT)，兩者都有值時ENDS_AT>STARTS_AT；ARCHIVE須STATUS=ARCHIVED且ACTIVE_CAL_REV／ACTIVE_PLAN_RUN_ID=NULL；LIVE不得STATUS=ARCHIVED，且OPEN/CLOSED須STARTS_AT、ENDS_AT、ACTIVE_CAL_REV非NULL。TIMEZONE_REGION必填；region有效性與08:00依RS的跨表規則由G01/G02驗證。V2.0未啟用ACTIVE_PLAN_RUN_ID，部署時延後新增該欄與FK。
- CA：CAL_REV>0；PARENT_REV為NULL或0<PARENT_REV<CAL_REV；STATUS IN(DRAFT,PUBLISHED,RETIRED)；DRAFT時PUBLISHED_AT=NULL，其他非NULL；CONTENT_HASH合法。引用已存在更小revision，不能用parent自己指向自己。
- CW：CLOSES_AT>OPENS_AT；POS(CAPACITY)。相鄰時段不視為重疊，區間完整性由G03驗證。
- OW：WINDOW_KIND IN(ALLOW,BLOCK)；CLOSES_AT>OPENS_AT；同kind區間不可重疊，跨kind可重疊且BLOCK優先；由G03驗證跨列條件。
- VI：POS(OCCURRENCE_NO)；FLOW_MODE IN(ADVANCED,LEGACY_COMPAT,ARCHIVE)；STATUS IN(PLANNED,CHECKED_IN,FINISHED,CANCELLED,ARCHIVED)；OPT_POS(ARRIVAL_SEQ)；ORDER(RELEASE_AT,DUE_AT)。FLOW_MODE=ARCHIVE iff STATUS=ARCHIVED，且ARRIVAL_SEQ／CHECKED_IN_AT／RELEASE_AT／DUE_AT皆NULL；非ARCHIVE的CHECKED_IN／FINISHED須CHECKED_IN_AT與ARRIVAL_SEQ皆非NULL。X_VI_ARR：ARRIVAL_SEQ非NULL列的(SESSION_ID,ARRIVAL_SEQ)唯一，其餘全NULL，允許多位未報到者。

VI.FINISHED需所有required需求完成及後櫃檯核對由G02/G04驗證。未知歷史不得因上列CHECK而補報到時間；應使用ARCHIVE分支或留V1。

### 4.4 task／執行／授權／事件五表

| 表 | PK | UNIQUE（依序） | FK（依序） |
| --- | --- | --- | --- |
| TA | TASK_ID | (VISIT_ID,EXAM_DEF_ID,OCCURRENCE_NO)；(TASK_ID,VISIT_ID,SESSION_ID,RULESET_ID,EXAM_DEF_ID)；(TASK_ID,VISIT_ID) | (VISIT_ID,SESSION_ID,RULESET_ID)→VI.(VISIT_ID,SESSION_ID,RULESET_ID)；(RULESET_ID,EXAM_DEF_ID)→ED.(RULESET_ID,EXAM_DEF_ID) |
| EX | EXECUTION_ID | (TASK_ID,ATTEMPT_NO)；(EXECUTION_ID,TASK_ID)；(EXECUTION_ID,TASK_ID,OFFERING_ID) | (TASK_ID,VISIT_ID,SESSION_ID,RULESET_ID,EXAM_DEF_ID)→TA.(TASK_ID,VISIT_ID,SESSION_ID,RULESET_ID,EXAM_DEF_ID)；(RULESET_ID,EXAM_DEF_ID,OFFERING_ID)→OF.(RULESET_ID,EXAM_DEF_ID,OFFERING_ID) |
| EE | EVENT_ID | (REQUEST_KEY,TASK_ID,EVENT_TYPE) | TASK_ID→TA；(EXECUTION_ID,TASK_ID)→EX.(EXECUTION_ID,TASK_ID) |
| TK | TOKEN_ID | TOKEN_HASH；LEGACY_CODE1 | (TASK_ID,VISIT_ID,SESSION_ID,RULESET_ID,EXAM_DEF_ID)→TA.(TASK_ID,VISIT_ID,SESSION_ID,RULESET_ID,EXAM_DEF_ID)；(RULESET_ID,EXAM_DEF_ID,AUTHORIZED_OFFERING_ID)→OF.(RULESET_ID,EXAM_DEF_ID,OFFERING_ID)；(EXECUTION_ID,TASK_ID,AUTHORIZED_OFFERING_ID)→EX.(EXECUTION_ID,TASK_ID,OFFERING_ID)；LEGACY_CODE1→CHECK_CONFIRMATION.CODE1 |
| VE | VISIT_EVENT_ID | (REQUEST_KEY,VISIT_ID,EVENT_TYPE) | (VISIT_ID,RULESET_ID)→VI.(VISIT_ID,RULESET_ID)；(RULESET_ID,LOCATION_ID)→LO.(RULESET_ID,LOCATION_ID) |

CHECK：

- TA：POS(OCCURRENCE_NO)；VARIANT_CODE IN(UNKNOWN,GENERAL,ABDOMEN)；REQUIRED IN(Y,N)；STATUS IN(PENDING,QUEUED,IN_PROGRESS,COMPLETED,CANCELLED,SKIPPED)；SOURCE_KIND IN(LIVE,LEGACY_IMPORT)；STATUS=COMPLETED iff COMPLETED_AT非NULL；ORDER(EARLIEST_START_AT,LATEST_END_AT)。BODY區域／MRI對應是G04發布與需求守衛，不用不存在的臨床事實補variant。
- EX：POS(ATTEMPT_NO)；STATUS IN(QUEUED,IN_PROGRESS,COMPLETED,ABORTED)；SOURCE_KIND IN(LIVE,LEGACY_IMPORT)；ORDER(QUEUED_AT,STARTED_AT)、ORDER(STARTED_AT,ENDED_AT)、ORDER(QUEUED_AT,ENDED_AT)。LIVE且QUEUED須QUEUED_AT非NULL、STARTED_AT/ENDED_AT=NULL；LIVE且IN_PROGRESS須OFFERING_ID與STARTED_AT非NULL、ENDED_AT=NULL；LIVE且COMPLETED須OFFERING_ID、STARTED_AT、ENDED_AT非NULL；LIVE且ABORTED須ENDED_AT非NULL（可在真正開始前中止）。LEGACY_IMPORT僅允許STATUS=COMPLETED、ENDED_AT非NULL，其他時間／offering只填可靠已知值。跨表成功task一致性用G04。
- X_EX_ACTIVE：STATUS為QUEUED/IN_PROGRESS時TASK_ID唯一，其他NULL。X_EX_SUCCESS：STATUS=COMPLETED時TASK_ID唯一，其他NULL；每task最多一次成功、最多一個active attempt。
- EE：EVENT_TYPE IN(QUEUED,STARTED,TASK_COMPLETED,ABORTED,LEGACY_IMPORTED,ASSIGNMENT_REMOVED)；SOURCE_KIND IN(V2,LEGACY_WS2,LEGACY_IMPORT)；RECORDED_AT非NULL，OCCURRED_AT可NULL僅SOURCE_KIND=LEGACY_IMPORT；LEGACY_WS2須EXECUTION_ID=NULL且EVENT_TYPE=TASK_COMPLETED；V2的STARTED/QUEUED/ABORTED須EXECUTION_ID非NULL；TASK_COMPLETED允許無attempt以支援舊WS2。PAYLOAD_HASH合法；同request不同hash拒絕（G06），重送相同payload回原結果。
- TK：ORIGIN IN(V2,LEGACY)；ORDER(ISSUED_AT,EXPIRES_AT/USED_AT/REVOKED_AT)各別成立；USED_AT與REVOKED_AT不能同時非NULL。V2 iff LEGACY_CODE1=NULL，且AUTHORIZED_OFFERING_ID與EXPIRES_AT必須非NULL、EXPIRES_AT>ISSUED_AT；LEGACY必須LEGACY_CODE1非NULL，且AUTHORIZED_OFFERING_ID／EXECUTION_ID／EXPIRES_AT皆NULL。V2的EXECUTION_ID可NULL（發碼不代表開始），一旦指定不得換站。Token時效檢查是G05的交易規則，不能用動態現在時間CHECK。
- VE：EVENT_TYPE IN(ARRIVED,LOCATION_OBSERVED,FASTING_STARTED,FOOD_INTAKE,FASTING_REPORTED,SCOPE_CHANGED)；FASTING_REPORTED時VALUE_STATE IN(FASTING,NOT_FASTING,UNKNOWN)且非NULL，其他VALUE_STATE=NULL；LOCATION_OBSERVED須LOCATION_ID非NULL；SCOPE_CHANGED iff SCOPE_GENERATION非NULL且>0、FROM_MODE/TO_MODE IN(LEGACY,ADAPTER,FROZEN)皆非NULL且兩者不同，其他類型這三欄皆NULL；ACTOR_REF／REQUEST_KEY／PAYLOAD_HASH必填。X_VE_SCOPE限制SCOPE_CHANGED列(VISIT_ID,SCOPE_GENERATION)唯一，其他表達式全NULL。FOOD_INTAKE只記實際觀察，領早餐不自動產生。

### 4.5 相容／匯入五表

| 表 | PK | UNIQUE（依序） | FK（依序） |
| --- | --- | --- | --- |
| EM | MAP_ID | (RULESET_ID,LEGACY_EXAM_ID) | RULESET_ID→RS；LEGACY_EXAM_ID→EXAM_ITEM.EXAM_ID；(RULESET_ID,EXAM_DEF_ID)→ED.(RULESET_ID,EXAM_DEF_ID)；(RULESET_ID,EXAM_DEF_ID,OFFERING_ID)→OF.(RULESET_ID,EXAM_DEF_ID,OFFERING_ID)；BATCH_ID→MB |
| PM | MAP_ID | (LEGACY_PATIENT_ID,LEGACY_EXAM_ID,SOURCE_GENERATION)；TASK_ID | (VISIT_ID,LEGACY_PATIENT_ID)→VI.(VISIT_ID,PATIENT_ID)；(TASK_ID,VISIT_ID)→TA.(TASK_ID,VISIT_ID)；BATCH_ID→MB |
| CS | PATIENT_ID | VISIT_ID | PATIENT_ID→PATIENT；(VISIT_ID,PATIENT_ID)→VI.(VISIT_ID,PATIENT_ID) |
| MB | BATCH_ID | BATCH_CODE | 無 |
| MI | ISSUE_ID | (BATCH_ID,SOURCE_TABLE,SOURCE_KEY,ISSUE_CODE) | BATCH_ID→MB |

CHECK：

- EM：共通正ID、NN、SOURCE_ROW_HASH合法；不新增同名自動合併CHECK。目錄來源版本由RS／batch快照驗證。
- PM：POS(SOURCE_GENERATION)；IS_CURRENT IN(Y,N)；IS_CURRENT=Y iff ENDED_AT=NULL。X_PM_CURRENT：IS_CURRENT=Y時(LEGACY_PATIENT_ID,LEGACY_EXAM_ID)唯一，其餘兩表達式全NULL。不對PATIENT_EXAM／EXAM_ITEM加來源鍵FK；SOURCE_KEY可對照已合法移除的歷史，來源存在與來源exam到task的核可映射由G07驗證；病人及新task已有實體FK。
- CS：MODE IN(LEGACY,ADAPTER,FROZEN)；GENERATION≥0（本欄例外允許0）；MODE=ADAPTER須VISIT_ID非NULL且GENERATION>0；MODE=FROZEN須VISIT_ID非NULL；初始LEGACY可VISIT_ID=NULL/GENERATION=0，切回LEGACY保留最後VISIT_ID供追溯。CS.MODE與VI/SE不可用單表CHECK互驗，依G04/G06。
- MB：STATUS IN(PLANNED,RUNNING,VALIDATING,ACCEPTED,FAILED)；ORDER(STARTED_AT,ENDED_AT)；ACCEPTED/FAILED須ENDED_AT非NULL，其他ENDED_AT=NULL。SOURCE_DIGEST合法；COUNTS_JSON格式、計數一致性由G07。
- MI：SEVERITY IN(BLOCKER,WARNING)；STATUS IN(OPEN,RESOLVED,ACCEPTED_ARCHIVE)；非OPEN須RESOLUTION_REF非NULL，OPEN時可NULL；歸檔接受不解除LIVE gate。

### 4.6 V2.1 預留三表

| 表 | PK | UNIQUE（依序） | FK（依序） |
| --- | --- | --- | --- |
| PR | RUN_ID | (RUN_ID,SESSION_ID,RULESET_ID)；(RUN_ID,SESSION_ID) | (SESSION_ID,CAL_REV,RULESET_ID)→CA.(SESSION_ID,CAL_REV,RULESET_ID)；(PARENT_RUN_ID,SESSION_ID)→PR.(RUN_ID,SESSION_ID) |
| PC | CANDIDATE_ID | (RUN_ID,TASK_ID,OFFERING_ID,WINDOW_NO)；(CANDIDATE_ID,RUN_ID,TASK_ID,VISIT_ID) | (RUN_ID,SESSION_ID,RULESET_ID)→PR.(RUN_ID,SESSION_ID,RULESET_ID)；(TASK_ID,VISIT_ID,SESSION_ID,RULESET_ID,EXAM_DEF_ID)→TA.(TASK_ID,VISIT_ID,SESSION_ID,RULESET_ID,EXAM_DEF_ID)；(RULESET_ID,EXAM_DEF_ID,OFFERING_ID)→OF.(RULESET_ID,EXAM_DEF_ID,OFFERING_ID) |
| PT | PLAN_TASK_ID | (RUN_ID,TASK_ID)；(RUN_ID,VISIT_ID,ORDER_NO) | (CANDIDATE_ID,RUN_ID,TASK_ID,VISIT_ID)→PC.(CANDIDATE_ID,RUN_ID,TASK_ID,VISIT_ID)；(TASK_ID,VISIT_ID)→TA.(TASK_ID,VISIT_ID) |

CHECK：

- PR：POS(HORIZON_SEC)、TICK_SEC=1（本候選統一整數秒制）、NONNEG(BASE_STATE_REV)；PARENT_RUN_ID=NULL或<RUN_ID；SOLVE_STATUS IN(NOT_RUN,OPTIMAL,FEASIBLE,INFEASIBLE,MODEL_INVALID,UNKNOWN)；PUBLISH_STATUS IN(DRAFT,PUBLISHED,SUPERSEDED,REJECTED)；PUBLISHED/SUPERSEDED須SOLVE_STATUS為FEASIBLE/OPTIMAL且PUBLISHED_AT非NULL，其餘PUBLISHED_AT=NULL；JSON／TRAVEL_POLICY的內容由G08驗證，不預填權重。X_PR_PUBLISHED：PUBLISH_STATUS=PUBLISHED時SESSION_ID唯一，其餘NULL。
- PC：POS(WINDOW_NO)、NONNEG(EARLIEST_SEC)、LATEST_END_SEC≥EARLIEST_SEC+DURATION_SEC、POS(DURATION_SEC)、POS(DEMAND)；IS_ALLOWED IN(Y,N)，N須EXCLUSION_REASON非NULL，Y則NULL。資料不完整時不造N候選用假duration；在輸入驗證階段阻擋即可。
- PT：POS(ORDER_NO)、NONNEG(START_SEC)、END_SEC>START_SEC、LOCK_KIND IN(NONE,ACTUAL,MANUAL)。END−START等於candidate duration、candidate allowed、END≤HORIZON不是跨表CHECK，明定G08驗證。

PR／PC／PT是預留，不在V2.0建立；SE指向PR的欄／FK延後到V2.1。約束登錄沒有省略這個部署邊界。

### 4.7 V1 六表保留規格（檔案證據，非正式庫實測）

| 表 | PK／UNIQUE | FK | CHECK／NOT NULL |
| --- | --- | --- | --- |
| PATIENT | PK(PATIENT_ID)，匯出未指定約束名稱；無其他UK | 無 | PATIENT_ID因PK非NULL，PATIENT_NAME非NULL |
| CHECK_STATION | PK(STATION_ID)，匯出未指定名稱；無其他UK | 無 | STATION_ID因PK非NULL，STATION_NAME非NULL |
| EXAM_ITEM | PK(EXAM_ID)，匯出未指定名稱；無其他UK | FK_EXAM_STATION：STATION_ID→CHECK_STATION.STATION_ID | EXAM_ID因PK非NULL，EXAM_NAME/STATION_ID/START_TIME/END_TIME皆非NULL；無時刻格式／先後CHECK |
| EXAM_PREREQUISITE | PK_EXAM_PREREQUISITE(EXAM_ID,REQUIRED_EXAM_ID)，無其他UK | FK_PREREQ_EXAM：EXAM_ID→EXAM_ITEM.EXAM_ID；FK_PREREQ_REQUIRED_EXAM：REQUIRED_EXAM_ID→EXAM_ITEM.EXAM_ID | 兩欄非NULL；CK_PREREQ_NOT_SELF：EXAM_ID<>REQUIRED_EXAM_ID，無間接循環CHECK |
| PATIENT_EXAM | PK_PATIENT_EXAM(PATIENT_ID,EXAM_ID)，無其他UK | FK_PE_PATIENT：PATIENT_ID→PATIENT.PATIENT_ID；FK_PE_EXAM：EXAM_ID→EXAM_ITEM.EXAM_ID | PATIENT_ID/EXAM_ID/STATUS非NULL；CK_PE_STATUS限定PENDING/COMPLETED；CK_PE_COMPLETED_AT限定(PENDING且時間NULL)或(COMPLETED且時間非NULL) |
| CHECK_CONFIRMATION | PK(CODE1)，匯出未指定名稱；無其他UK | FK_CONFIRM_PATIENT_EXAM：(PATIENT_ID,EXAM_ID)→PATIENT_EXAM同欄 | CODE1因PK非NULL，PATIENT_ID/EXAM_ID/CREATED_AT皆非NULL；USED_AT可NULL；沒有期限／時序CHECK |

共6PK、6FK、3具名CHECK，全部無cascade；不增加新CHECK至舊表。兩個複合PK的唯一索引在DDL顯式宣告，四個單欄PK另有支援索引；沒有證據可宣稱正式庫的索引名稱／VALIDATED或額外物件已核實。01保留原型別與預設值，這些都不因本次文件而改動。

## 5. 單列 CHECK 無法處理的完整性與交易守衛

| 編號 | 必須成立的跨列／跨表條件 | 鎖定／失敗處理 |
| --- | --- | --- |
| G01 規則核可 | RS來源hash與原文／逐列對照一致；FIRST/LAST定義與ER對應各一；HARD前置無循環；T05/T10/T11始終SOFT；MRI variant不得泛化；HINT不得成EDGE | 鎖RS；失敗保留DRAFT、回明確資料錯誤，不改已核可內容。規則已確認與容量／路徑資料完整度分開，不因PET未知捏造位置 |
| G02 現場與需求 | VI/SE的ARCHIVE一致；LIVE只用核可RS；ADVANCED required首末各一；個人需求有來源；FIRST前不執行其他，LAST前所有required已完成；教師版本場次日期已知且08:00當地開始 | 先鎖SE→PATIENT→VI→TA；不符拒建立／轉狀態。進階LIVE可先DRAFT保存部分已知，但不能OPEN或發布未齊輸入 |
| G03 日曆 | active CA屬同SE/RS且PUBLISHED；所有CW/OW在已提供SE起訖內；同CP同revision無重疊容量區間；OW同kind無重疊；容量已核實、無服務可用時間則不執行 | 鎖SE與CA；新建完整DRAFT revision，發布時驗hash與來源，成功切active/STATE_REV+1；失敗不改舊active。容量變動可跨連續區段，關閉間隙不可跨 |
| G04 模式／狀態 | ADAPTER只能指向同病人、非ARCHIVE、LEGACY_COMPAT VI；current task只兩態、V1映射單站不衝突；進階attempt成功與TA.completed_at一致；必做取消／跳過不能自動滿足前置 | 用03統一鎖序；投影與canon不一致FROZEN停寫。合法移除同交易取消task／撤current／刪可移除投影；不提供進階狀態假PENDING |
| G05 授權與完成 | 新TK同task/授權站/可用attempt，可信工作站身份符合；RS.TOKEN_TTL_SEC已核可非NULL，EXPIRES_AT=ISSUED_AT＋該秒數；新碼未用未撤銷且未過期；task只有一次成功。LEGACY碼只走相容分支，不猜歷史站點 | 鎖SE/VI/TA及token；conditional claim後在同交易完成、記事件、投影；任一步失敗rollback。不同碼同task競爭失敗方不得留USED_AT，expiry只屬新碼 |
| G06 模式史／冪等 | CS每次變更GENERATION+1與VE的from/to/actor/hash一致；切回LEGACY／FROZEN也留在最後visit的事件。相同request/target/type只能同payload；不同hash不能覆寫；禁止ADAPTER同模式直接換visit，必須先FROZEN再明確切換 | 同交易鎖CS與父VI，且依SE鎖序；初始沒有visit的LEGACY只保留原模式，之後切換才記事件；範圍切換先drain所有writer |
| G07 遷移 | EM的來源版本與exam映射一致；PM來源快照列或歷史來源鍵可追溯、task exam對核可映射、病人FK一致；archive PM不擁有現行current；每接受列一對照或MI | 一致來源快照＋batch/row hash；同batch重跑不重複，hash改拒覆寫。未知現行列留V1；ACCEPTED前counts／issues對帳，無法轉時區不得塞現在時間 |
| G08 計畫 | PC與PR已由FK同場同版；僅allowed可選，task duration/variant正確；每必做task恰一結果，首末／前置、個人不重疊、容量全時線／路徑／實際固定、hard窗成立；SOFT偏離明示 | 鎖SE，核對PR.BASE_STATE_REV=SE.STATE_REV、CA active與hash、資料完整度／核可目標及travel政策；發布切PR狀態與SE.ACTIVE_PLAN同交易。未知容量／ends／必要EDGE／PET位置阻擋相應排程輸入，無解或UNKNOWN不覆蓋既有計畫 |

所有排程相關需求、實際事件、人工鎖定及日曆指標更新都使SE.STATE_REV+1；這是明確可比較的CAS來源，不只憑一個未定義hash。全模型以單一場次為排程域；多場次若共用同時段資源，必須先核實隔離／共用占用方案，否則不發布跨場競爭下的現場計畫。

## 6. 遷移與回復驗證結論

完整操作設計在03，這裡列人工審核需確認的不可違反條件：

1. 保留V1六表、原鍵／原碼／完成狀態與時間；不重跑seed、不刪歷史，不以名稱推斷老師映射。
2. 歷史、已核實現行、未知現行三分流；archive只讀，未知PENDING維持V1，核實LIVE另建visit與current世代。
3. 停寫drain及最終快照／對帳後才切adapter；禁止原writer與新服務各自更新同task。相容兩態與進階分開。
4. 新token授權站、legacy token原語意、無開始的完成事件都在資料模型中可表達；同交易claim／完成／事件／投影與rollback設計清楚。
5. CA父版本及循環FK採分階段建置；V2.1 FK不提前指向不存在的PR。DDL未執行，不能假稱可一個rollback回復整批schema。
6. 切流前可保留原V1；adapter切流後先FROZEN／對帳，僅可表達資料0差異且無進階狀態才可切回；新FK對DELETE的保護仍可能影響舊版，需接受此限制。完整V2後不可直接回舊JAR，採修復前進／人工降級並保留全部結果。

上述都只是已修訂的策略，備份還原、Migration冪等、並行WS1/WS2、鎖等待、切流與回復尚無執行證據。

## 7. 已確認、待確認與 Oracle 未驗證

已確認：43筆、28類、分鐘／秒換算、同類擇一、首末關、指定地點資訊、08:00基準、各項建議的軟性質；T06–T09時間區間作HINT保存。10F為健檢中心；11F／7F／8F的建物未另明示，放射科樓層及PET位置未明確，不補猜測。

仍待確認：實際場次日期／結束時間、各站容量與resource demand、開放／休息日曆、必要有向站對站路徑及mobility、PET地點、MRI個人variant、每人所需項目／資格、跨場共享資源、V1→老師映射及現行／歷史分類、歷史時區／來源編碼、token期限及可信工作站身份政策、目標順序／權重、保留期與人工核可人。沒有把空腹建議升級成未提供的醫療門檻；未額外要求老師沒說的強制空腹時數。

**Oracle正式環境全部仍未驗證**：實際owner／版本／字元集／時區；六表是否存在及欄位型別／NN／預設；PK/FK/CHECK名稱與VALIDATED；全部索引／trigger／sequence／權限；六表COUNT(*)、孤兒／不合法狀態與時間；真實鎖序、交易／效能、備份還原。01目前仍只代表本機DDL／程式證據。本輪禁止修改Oracle，沒有連線／SELECT／DDL／DML／測試套件，文件驗證不能代替Oracle驗證。

## 8. Phase 02B 進入條件

| 層級 | 本輪判定 |
| --- | --- |
| Phase 02A文件修訂 | M01–M10已反映至欄位、ERD、鍵／CHECK、交易守衛及遷移計畫，可供人工審核 |
| 無條件進入02B | **不具備**：尚未人工核可、Oracle正式Schema／筆數未驗證，現場關鍵輸入仍缺；本次不得啟動02B |
| 後續隔離環境實作準備 | 人工核可本候選規格及22表變動，完成授權唯讀真庫盤點／差異處理，核可實作與副本範圍後，才可另行開始；缺容量等可作可空DRAFT資料，不可編數字假裝可用 |
| Migration／現場／solver啟用 | 另須備份還原、副本契約／競爭／約束測試、資料補齊、0切流BLOCKER、正式切流授權；不能由「文件完成」自動推導 |

## 9. 文件驗證與範圍證據

本輪修改前後，排除node_modules、target、build、dist、.gradle、.tools、.git及整個phase-02a目錄，依FullName排序的792個受檢範圍外檔案，其path＋SHA-256 JSON彙總均為 `07A24387A7FEBF43B5DF173B715C5C93F3EABD38AA681A243FB32830C75378C6`。reference原件包含在此基線且hash一致。

實際靜態核對：本目錄7份Markdown，0失效本機連結，反引號／波浪號圍欄皆成對；資料字典25張新表＝22張V2.0＋3張V2.1，對應25組PK、43組普通UNIQUE及53組FK設計（含V2.1預留）。所有引用欄位存在、FK左右欄數與型別一致，父表有匹配的已列PK／UK，0錯誤；另列條件唯一索引與跨表守衛，未假稱在Oracle執行過。V1六表保留約束另列4.7，不混算進上述新表鍵數。

43筆來源逐code核對類別、分鐘、秒數，28組與分鐘×60全部一致、0錯誤；M01～M10共10項都有修正結果。連結／圍欄／來源檢查命令退出碼0；結構與換算檢查錯誤數0。這是文字規格的一致性驗證，不是SQL解析器、Mermaid渲染、Oracle constraint實測、Migration／應用／solver測試；尚未實施的各層驗證仍依第7／8節保留未驗證標記。

完成本次Phase 02A文件修訂後停止，等待人工審核；沒有自動續行Phase 02B或Migration。

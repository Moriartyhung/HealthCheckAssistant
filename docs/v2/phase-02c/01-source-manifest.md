# Phase 02C 固定來源、對照清單與匯入筆數

版本鍵：`TCHR2026_608BA873D2379FB0B04A`。這是本專案內部匯入版本／代碼，**不是老師另發的版本或檢查類別代碼**。所有新PK由既有sequence分配，原checkpoint編號保留在CHECKPOINT_CODE。

## 1. 來源與hash定義

| 來源 | 固定內容及hash |
| --- | --- |
| checkpoint_utf8.txt | 原檔749 bytes，UTF-8 BOM=3 bytes，LF=51、CRLF=0；SHA-256 `0460494096178B1E0A3D86339E76EC534E9D78FD79BB854CAC4C909FDA926683` |
| 老師11條規則 | 02A 07§2.2的1～11條逐字原文，以LF連接、無末尾換行，不含Markdown標題；UTF-8 SHA-256 `9DADD00DB42769273648C33FD90388120E9E16BE7344DA1B05EB341ECD67E0D6` |
| bundle hash | 上兩個**大寫hex**hash以ASCII冒號相接的SHA-256：`608BA873D2379FB0B04A62D2B241399D5B87637C030CE31335214E81033EA1E5` |
| VERSION_CODE | TCHR2026_＋bundle hash前20碼：`TCHR2026_608BA873D2379FB0B04A` |

RS.SOURCE_HASH只保存checkpoint原始bytes hash；RULES_TEXT保存11條原文，SOURCE_REF保存兩來源及兩hash。SQL以ASCII UNISTR包住Unicode，避免Script Runner檔案編碼誤讀中文字；轉換為資料庫VARCHAR2前驗證UTF-8 roundtrip，無法表示字元就停止，不存問號。BOM只參與原檔hash，不進入第一個checkpoint名稱。

SQL驗證的是**包內凍結快照**，不能讀取操作者本機txt檔；人工執行前另核對檔案hash，不能宣稱SQL已重新讀取本機來源。原檔改存換行／移除BOM都會改hash，不能隨意套舊版本。完整原文仍見[checkpoint原件](../reference/checkpoint_utf8.txt)、[11條規則](../phase-02a/07-final-design-validation.md)。

## 2. 預期新增152列，僅七張定義表

| 表 | 筆數 | 狀態／說明 |
| --- | --- | --- |
| HC_RULESET | 1 | DRAFT，08:00，NONE/NONE arrival，權重／TTL／approved欄空 |
| HC_EXAM_DEF | 28 | 25 EXAM＋3 SERVICE；同類多站共用一個定義 |
| HC_LOCATION | 5 | 只保留已確認位置，不建PET假Location |
| HC_CHECKPOINT | 43 | 原編號、原名、原實體行號，不對V1站點自動映射 |
| HC_OFFERING | 43 | 原分鐘×60，RESOURCE_DEMAND=NULL |
| HC_EXAM_RULE | 28 | 2 HARD首末＋20 SOFT中午＋1 SOFT09:30＋5 SOFT空腹優先 |
| HC_TRAVEL_TIME | 4 | 全部HINT，FROM與mobility未知；不是EDGE矩陣 |
| 合計 | **152** | 不建立場次、日曆、task、token、batch或legacy映射 |

CREATED_AT／UPDATED_AT是本批實際匯入的系統時間，CREATED_BY由人工填實際operator ID；不是病人檢查開始時間。ROW_VERSION=0僅為Schema既有初值。沒有為任何臨床／營運未知值補0、capacity=1、結束時刻或檢查日期。

## 3. 28類定義

| 內部EXAM_CODE | 名稱 | KIND | FLOW_ROLE | FASTING_MODE／MIN_FAST_SEC |
| --- | --- | --- | --- | --- |
| REGISTRATION | 櫃檯 | SERVICE | FIRST | UNKNOWN／NULL |
| BONE_DENSITY | 骨密度 | EXAM | NORMAL | UNKNOWN／NULL |
| XRAY | X光 | EXAM | NORMAL | UNKNOWN／NULL |
| ENT | 耳鼻喉科 | EXAM | NORMAL | UNKNOWN／NULL |
| OPHTHALMOLOGY | 眼科 | EXAM | NORMAL | UNKNOWN／NULL |
| DENTAL | 牙科 | EXAM | NORMAL | UNKNOWN／NULL |
| HEARING | 聽力 | EXAM | NORMAL | UNKNOWN／NULL |
| BODY_FAT | 體脂肪 | EXAM | NORMAL | UNKNOWN／NULL |
| GYNECOLOGY | 婦產科 | EXAM | NORMAL | UNKNOWN／NULL |
| INTERNAL_SURGERY | 內外科 | EXAM | NORMAL | UNKNOWN／NULL |
| ARTERIAL_STIFFNESS | 動脈硬化 | EXAM | NORMAL | UNKNOWN／NULL |
| BREAST_US | 乳超 | EXAM | NORMAL | UNKNOWN／NULL |
| THYROID_US | 甲超 | EXAM | NORMAL | UNKNOWN／NULL |
| CHECKOUT | 後櫃檯 | SERVICE | LAST | UNKNOWN／NULL |
| ANTHROPOMETRY_BP | 身高體重血壓 | EXAM | NORMAL | UNKNOWN／NULL |
| VISION | 視力 | EXAM | NORMAL | UNKNOWN／NULL |
| BLOOD_DRAW | 抽血 | EXAM | NORMAL | UNKNOWN／NULL |
| PULMONARY_FUNCTION | 肺功能 | EXAM | NORMAL | UNKNOWN／NULL |
| ECG | 心電圖 | EXAM | NORMAL | UNKNOWN／NULL |
| BREAKFAST | 領早餐 | SERVICE | NORMAL | UNKNOWN／NULL |
| ABDOMINAL_US | 腹部超音波 | EXAM | NORMAL | UNKNOWN／NULL |
| SEDATED_GI_ENDOSCOPY | 麻醉腸胃鏡 | EXAM | NORMAL | UNKNOWN／NULL |
| CT | CT | EXAM | NORMAL | UNKNOWN／NULL |
| CORONARY_CT | 冠狀動脈CT | EXAM | NORMAL | UNKNOWN／NULL |
| MRI | MRI | EXAM | NORMAL | UNKNOWN／NULL |
| ECHO | 心超 | EXAM | NORMAL | UNKNOWN／NULL |
| CAROTID_US | 頸動脈超音波 | EXAM | NORMAL | UNKNOWN／NULL |
| PET | PET | EXAM | NORMAL | UNKNOWN／NULL |

抽血／腹超等在本輪也不設REQUIRED空腹；T11僅是SOFT優先。MRI定義仍名為MRI，只有ABDOMEN variant套相應優先規則，GENERAL／UNKNOWN不泛化。

## 4. 五個Location

| 內部代碼 | LOCATION_NAME | BUILDING_NAME | FLOOR_LABEL |
| --- | --- | --- | --- |
| HC_10F | 10F健檢中心 | NULL | 10F |
| HC_11F | 11F | NULL | 11F |
| RADIOLOGY | 檢驗大樓放射科 | 檢驗大樓 | NULL |
| HC_7F | 7F | NULL | 7F |
| HC_8F | 8F | NULL | 8F |

10F「健檢中心」是已提供中心名稱，不推測成建築物名。11F／7F／8F的建物均未提供；放射科建物已知、樓層未知。PET的CP.LOCATION_ID=NULL，不是8F，也沒有可用移動路徑。

## 5. 43個checkpoint／offering原文對照

SOURCE_LINE為原檔實體行號，包含空白行的位置，與第幾筆非空資料不同。CP與OF各保留同一行號及帶hash來源參照。

| 原實體行 | 原編號 | 原名稱 | 共用EXAM_CODE | 原分鐘 | 秒 | Location |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | 11 | 櫃檯1 | REGISTRATION | 5 | 300 | HC_10F |
| 2 | 12 | 櫃檯2 | REGISTRATION | 5 | 300 | HC_10F |
| 3 | 13 | 櫃檯3 | REGISTRATION | 5 | 300 | HC_10F |
| 4 | 21 | 骨密度1 | BONE_DENSITY | 10 | 600 | HC_10F |
| 5 | 22 | 骨密度2 | BONE_DENSITY | 10 | 600 | HC_10F |
| 6 | 31 | X光1 | XRAY | 10 | 600 | HC_10F |
| 7 | 32 | X光2 | XRAY | 10 | 600 | HC_10F |
| 8 | 41 | 耳鼻喉科 | ENT | 10 | 600 | HC_10F |
| 9 | 51 | 眼科 | OPHTHALMOLOGY | 10 | 600 | HC_10F |
| 10 | 61 | 牙科 | DENTAL | 10 | 600 | HC_10F |
| 11 | 42 | 聽力 | HEARING | 10 | 600 | HC_10F |
| 12 | 71 | 體脂肪 | BODY_FAT | 10 | 600 | HC_10F |
| 13 | 81 | 婦產科 | GYNECOLOGY | 15 | 900 | HC_10F |
| 14 | 91 | 內外科 | INTERNAL_SURGERY | 10 | 600 | HC_10F |
| 15 | 111 | 動脈硬化 | ARTERIAL_STIFFNESS | 10 | 600 | HC_10F |
| 16 | 121 | 乳超 | BREAST_US | 15 | 900 | HC_10F |
| 17 | 131 | 甲超 | THYROID_US | 10 | 600 | HC_10F |
| 18 | 141 | 後櫃檯1 | CHECKOUT | 5 | 300 | HC_10F |
| 19 | 142 | 後櫃檯2 | CHECKOUT | 5 | 300 | HC_10F |
| 20 | 143 | 後櫃檯3 | CHECKOUT | 5 | 300 | HC_10F |
| 21 | 151 | 身高體重血壓1 | ANTHROPOMETRY_BP | 8 | 480 | HC_10F |
| 22 | 152 | 身高體重血壓2 | ANTHROPOMETRY_BP | 8 | 480 | HC_10F |
| 23 | 153 | 身高體重血壓3 | ANTHROPOMETRY_BP | 8 | 480 | HC_10F |
| 24 | 154 | 身高體重血壓4 | ANTHROPOMETRY_BP | 8 | 480 | HC_10F |
| 25 | 161 | 視力1 | VISION | 10 | 600 | HC_10F |
| 26 | 162 | 視力2 | VISION | 10 | 600 | HC_10F |
| 27 | 163 | 視力3 | VISION | 10 | 600 | HC_10F |
| 28 | 164 | 視力4 | VISION | 10 | 600 | HC_10F |
| 29 | 171 | 抽血 | BLOOD_DRAW | 5 | 300 | HC_10F |
| 30 | 181 | 肺功能 | PULMONARY_FUNCTION | 10 | 600 | HC_10F |
| 31 | 191 | 心電圖1 | ECG | 10 | 600 | HC_10F |
| 32 | 192 | 心電圖2 | ECG | 10 | 600 | HC_10F |
| 34 | 201 | 領早餐 | BREAKFAST | 3 | 180 | HC_10F |
| 36 | 301 | 腹部超音波1 | ABDOMINAL_US | 10 | 600 | HC_11F |
| 37 | 302 | 腹部超音波2 | ABDOMINAL_US | 10 | 600 | HC_11F |
| 38 | 303 | 腹部超音波3 | ABDOMINAL_US | 10 | 600 | HC_11F |
| 40 | 311 | 麻醉腸胃鏡 | SEDATED_GI_ENDOSCOPY | 90 | 5400 | HC_11F |
| 42 | 401 | CT | CT | 10 | 600 | RADIOLOGY |
| 43 | 402 | 冠狀動脈CT | CORONARY_CT | 60 | 3600 | RADIOLOGY |
| 45 | 501 | MRI | MRI | 30 | 1800 | RADIOLOGY |
| 47 | 601 | 心超 | ECHO | 25 | 1500 | HC_7F |
| 48 | 701 | 頸動脈超音波 | CAROTID_US | 30 | 1800 | HC_8F |
| 50 | 801 | PET | PET | 180 | 10800 | NULL（PET未知） |

同類數字站是替代offering，不把多站加總成病人必做項；沒有替每人建立43個task，也不預設人人需要28類。

## 6. 28條EXAM_RULE

所有PENALTY=NULL（老師未提供）；FROM_EXAM_ID、anchors、MIN／MAX_LAG均NULL，本來源未提供額外PRECEDENCE邊，不把V1前置複製成老師規則。

| RULE_CODE | RULE_TYPE | TO_EXAM | APPLIES_VARIANT | 強度 | LOCAL_TIME | 來源 |
| --- | --- | --- | --- | --- | --- | --- |
| FIRST_REGISTRATION | FIRST | REGISTRATION | ANY | HARD | NULL | T03 |
| LAST_CHECKOUT | LAST | CHECKOUT | ANY | HARD | NULL | T04 |
| NOON_REGISTRATION | LOCAL_END_PREF | REGISTRATION | ANY | SOFT | 12:00 | T05 |
| NOON_BONE_DENSITY | LOCAL_END_PREF | BONE_DENSITY | ANY | SOFT | 12:00 | T05 |
| NOON_XRAY | LOCAL_END_PREF | XRAY | ANY | SOFT | 12:00 | T05 |
| NOON_ENT | LOCAL_END_PREF | ENT | ANY | SOFT | 12:00 | T05 |
| NOON_OPHTHALMOLOGY | LOCAL_END_PREF | OPHTHALMOLOGY | ANY | SOFT | 12:00 | T05 |
| NOON_DENTAL | LOCAL_END_PREF | DENTAL | ANY | SOFT | 12:00 | T05 |
| NOON_HEARING | LOCAL_END_PREF | HEARING | ANY | SOFT | 12:00 | T05 |
| NOON_BODY_FAT | LOCAL_END_PREF | BODY_FAT | ANY | SOFT | 12:00 | T05 |
| NOON_GYNECOLOGY | LOCAL_END_PREF | GYNECOLOGY | ANY | SOFT | 12:00 | T05 |
| NOON_INTERNAL_SURGERY | LOCAL_END_PREF | INTERNAL_SURGERY | ANY | SOFT | 12:00 | T05 |
| NOON_ARTERIAL_STIFFNESS | LOCAL_END_PREF | ARTERIAL_STIFFNESS | ANY | SOFT | 12:00 | T05 |
| NOON_BREAST_US | LOCAL_END_PREF | BREAST_US | ANY | SOFT | 12:00 | T05 |
| NOON_THYROID_US | LOCAL_END_PREF | THYROID_US | ANY | SOFT | 12:00 | T05 |
| NOON_CHECKOUT | LOCAL_END_PREF | CHECKOUT | ANY | SOFT | 12:00 | T05 |
| NOON_ANTHROPOMETRY_BP | LOCAL_END_PREF | ANTHROPOMETRY_BP | ANY | SOFT | 12:00 | T05 |
| NOON_VISION | LOCAL_END_PREF | VISION | ANY | SOFT | 12:00 | T05 |
| NOON_BLOOD_DRAW | LOCAL_END_PREF | BLOOD_DRAW | ANY | SOFT | 12:00 | T05 |
| NOON_PULMONARY_FUNCTION | LOCAL_END_PREF | PULMONARY_FUNCTION | ANY | SOFT | 12:00 | T05 |
| NOON_ECG | LOCAL_END_PREF | ECG | ANY | SOFT | 12:00 | T05 |
| NOON_BREAKFAST | LOCAL_END_PREF | BREAKFAST | ANY | SOFT | 12:00 | T05 |
| ABDOMINAL_US_0930 | LOCAL_END_PREF | ABDOMINAL_US | ANY | SOFT | 09:30 | T10 |
| FASTING_PRIORITY_BLOOD_DRAW | PRIORITY_PREF | BLOOD_DRAW | ANY | SOFT | NULL | T11 |
| FASTING_PRIORITY_ABDOMINAL_US | PRIORITY_PREF | ABDOMINAL_US | ANY | SOFT | NULL | T11 |
| FASTING_PRIORITY_MRI | PRIORITY_PREF | MRI | ABDOMEN | SOFT | NULL | T11 |
| FASTING_PRIORITY_PET | PRIORITY_PREF | PET | ANY | SOFT | NULL | T11 |
| FASTING_PRIORITY_CORONARY_CT | PRIORITY_PREF | CORONARY_CT | ANY | SOFT | NULL | T11 |

08:00保存在RS.DEFAULT_START_LOCAL，不創造不存在的規則型別或假場次日期。12:00／09:30是已確認建議的本地表示，不是硬結束窗；後櫃檯的SOFT中午目標不能覆蓋HARD最後一關。首末的執行守衛仍屬G01／G02／服務責任。

## 7. 四個移動提示

| TRAVEL_CODE | FROM_LOCATION | TO_LOCATION | MOBILITY_PROFILE | MIN_SEC | MAX_SEC | 來源 |
| --- | --- | --- | --- | --- | --- | --- |
| HINT_11F | NULL | HC_11F | NULL | 300 | 600 | T06 |
| HINT_RADIOLOGY | NULL | RADIOLOGY | NULL | 300 | 900 | T07 |
| HINT_7F | NULL | HC_7F | NULL | 300 | 600 | T08 |
| HINT_8F | NULL | HC_8F | NULL | 300 | 600 | T09 |

老師未提供確定來源點／方向，不將FROM補成10F，不生成反向／跨外站／同點零時間EDGE；這4列不能供solver當作完整矩陣。沒有PET地點或PET路徑。

## 8. DRAFT與待確認

G01核可來源、不可變版本、首末一致與前置無環等發布守衛尚未實作；本包不更新APPROVED、APPROVED_AT／BY。保存來源不代表已完成發布，資料齊全與正式規則內容核可亦不同。

仍待確認：實際場次日期／結束時間、各站容量與resource demand、開放／休息日曆、必要有向站間EDGE／mobility、PET位置、個人MRI variant與所需項目、跨場共享資源、V1映射、token政策、SOFT權重與目標政策、發布守衛與人工核可人。本包不把這些缺件變成可排程狀態。


# Phase 02A 設計審查與來源資料補齊（前輪歷史記錄）

> 最終修訂說明（2026-10-17）：本輪使用者已正式確認分鐘、擇一及11條規則。以下保留前輪發現與43列原始行號，文中「單位未知／規則缺少／21表／必修未回填」均屬當時狀態，不是現行結論。M01～M10已實際納入[02資料字典與ERD](02-v2-schema-and-erd.md)、[03遷移計畫](03-migration-and-compatibility.md)；完整結果／約束見[07最終驗證](07-final-design-validation.md)。現行候選新增22表（加HC_CAL_REV），含V1共28表，含V2.1共31表；Oracle仍未驗證。

審查日期：2026-10-17（Asia/Taipei）。結論：**設計方向可保留，但有必須修正及待核實項目，尚不可進入 Phase 02B。**

前輪完整讀取本目錄原有 README、01、02、03、04 共 5 份設計文件，以及 reference 中唯一的 checkpoint_utf8.txt，並重新檢查 V1 WS1／WS2、管理 Repository 與時間判斷原始碼。沒有 05 文件，未為湊編號新增。以下保留當時的審查結論與修訂提案供追溯；最新結果以07為準，沒有建立資料表或改動程式。

## 1. 核對結果與證據界線

| 檢查項 | 實際結果 | 判定 |
| --- | --- | --- |
| checkpoint 原件 | [checkpoint_utf8.txt](../reference/checkpoint_utf8.txt)，749 bytes，SHA-256 `0460494096178B1E0A3D86339E76EC534E9D78FD79BB854CAC4C909FDA926683` | 原始檔已取得，04 舊稿的「完全未找到」已過時 |
| checkpoint 數量 | 43 個非空白列；每列 3 個分號分隔欄位；43 個不重複代碼 | 數量與格式核對通過 |
| 類別數量 | 移除名稱末尾阿拉伯數字後，有 28 個不同名稱 | 與預期數量吻合，但只是可重現的候選分組，原檔沒有獨立類別碼／核可表 |
| 各站服務時間 | 43 列均有正整數第三欄；同候選類別的數值一致 | 原值可核對；檔案無標題、單位與定義，尚不能確定為分鐘／純處理時間 |
| 站點擇一等老師規則 | 原檔只有名稱、代碼、數值；沒有另附規則文件 | 未驗證，不能以名稱分組、列順序或空白行當規則 |
| V2.0 表數 | 21 張**新增**表，不包含 V1 六表 | 保留期合計 27 張；含 V2.1 三張預留則 30 張 |
| Oracle | client 可用，但未具備可核實的連線憑證／指定唯讀連線 | 未連線；正式 Schema、索引與資料筆數仍未驗證 |

43 checkpoint 是來源資料列數，28 類是目前可重現的分組數，不是資料表數。新增 21 表也不是「系統只有 21 表」。規則發布、實際匯入及排程可行性均未獲驗證。

## 2. 43 個 checkpoint 逐列對照

「時間原值」逐字保留第三欄，不標成分鐘、不換成秒，也不將各站相加當作單一受檢者的總耗時。代碼保留為字串，不從百位／十位推定樓層。

| 來源行 | 原名稱 | checkpoint 代碼 | 時間原值 | 候選類別 |
| --- | --- | --- | --- | --- |
| 1 | 櫃檯1 | 11 | 5 | 櫃檯 |
| 2 | 櫃檯2 | 12 | 5 | 櫃檯 |
| 3 | 櫃檯3 | 13 | 5 | 櫃檯 |
| 4 | 骨密度1 | 21 | 10 | 骨密度 |
| 5 | 骨密度2 | 22 | 10 | 骨密度 |
| 6 | X光1 | 31 | 10 | X光 |
| 7 | X光2 | 32 | 10 | X光 |
| 8 | 耳鼻喉科 | 41 | 10 | 耳鼻喉科 |
| 9 | 眼科 | 51 | 10 | 眼科 |
| 10 | 牙科 | 61 | 10 | 牙科 |
| 11 | 聽力 | 42 | 10 | 聽力 |
| 12 | 體脂肪 | 71 | 10 | 體脂肪 |
| 13 | 婦產科 | 81 | 15 | 婦產科 |
| 14 | 內外科 | 91 | 10 | 內外科 |
| 15 | 動脈硬化 | 111 | 10 | 動脈硬化 |
| 16 | 乳超 | 121 | 15 | 乳超 |
| 17 | 甲超 | 131 | 10 | 甲超 |
| 18 | 後櫃檯1 | 141 | 5 | 後櫃檯 |
| 19 | 後櫃檯2 | 142 | 5 | 後櫃檯 |
| 20 | 後櫃檯3 | 143 | 5 | 後櫃檯 |
| 21 | 身高體重血壓1 | 151 | 8 | 身高體重血壓 |
| 22 | 身高體重血壓2 | 152 | 8 | 身高體重血壓 |
| 23 | 身高體重血壓3 | 153 | 8 | 身高體重血壓 |
| 24 | 身高體重血壓4 | 154 | 8 | 身高體重血壓 |
| 25 | 視力1 | 161 | 10 | 視力 |
| 26 | 視力2 | 162 | 10 | 視力 |
| 27 | 視力3 | 163 | 10 | 視力 |
| 28 | 視力4 | 164 | 10 | 視力 |
| 29 | 抽血 | 171 | 5 | 抽血 |
| 30 | 肺功能 | 181 | 10 | 肺功能 |
| 31 | 心電圖1 | 191 | 10 | 心電圖 |
| 32 | 心電圖2 | 192 | 10 | 心電圖 |
| 34 | 領早餐 | 201 | 3 | 領早餐 |
| 36 | 腹部超音波1 | 301 | 10 | 腹部超音波 |
| 37 | 腹部超音波2 | 302 | 10 | 腹部超音波 |
| 38 | 腹部超音波3 | 303 | 10 | 腹部超音波 |
| 40 | 麻醉腸胃鏡 | 311 | 90 | 麻醉腸胃鏡 |
| 42 | CT | 401 | 10 | CT |
| 43 | 冠狀動脈CT | 402 | 60 | 冠狀動脈CT |
| 45 | MRI | 501 | 30 | MRI |
| 47 | 心超 | 601 | 25 | 心超 |
| 48 | 頸動脈超音波 | 701 | 30 | 頸動脈超音波 |
| 50 | PET | 801 | 180 | PET |

### 2.1 28 類候選分組

下列審查序號不是老師的類別代碼。分組演算法只去掉尾端 `[0-9]+`，不做同義詞合併；CT 與冠狀動脈CT、眼科與視力、櫃檯與後櫃檯分開保留。

| 序 | 候選類別 | checkpoint 代碼 | 數量 | 每站時間原值 |
| --- | --- | --- | --- | --- |
| 1 | 櫃檯 | 11、12、13 | 3 | 5 |
| 2 | 骨密度 | 21、22 | 2 | 10 |
| 3 | X光 | 31、32 | 2 | 10 |
| 4 | 耳鼻喉科 | 41 | 1 | 10 |
| 5 | 眼科 | 51 | 1 | 10 |
| 6 | 牙科 | 61 | 1 | 10 |
| 7 | 聽力 | 42 | 1 | 10 |
| 8 | 體脂肪 | 71 | 1 | 10 |
| 9 | 婦產科 | 81 | 1 | 15 |
| 10 | 內外科 | 91 | 1 | 10 |
| 11 | 動脈硬化 | 111 | 1 | 10 |
| 12 | 乳超 | 121 | 1 | 15 |
| 13 | 甲超 | 131 | 1 | 10 |
| 14 | 後櫃檯 | 141、142、143 | 3 | 5 |
| 15 | 身高體重血壓 | 151、152、153、154 | 4 | 8 |
| 16 | 視力 | 161、162、163、164 | 4 | 10 |
| 17 | 抽血 | 171 | 1 | 5 |
| 18 | 肺功能 | 181 | 1 | 10 |
| 19 | 心電圖 | 191、192 | 2 | 10 |
| 20 | 領早餐 | 201 | 1 | 3 |
| 21 | 腹部超音波 | 301、302、303 | 3 | 10 |
| 22 | 麻醉腸胃鏡 | 311 | 1 | 90 |
| 23 | CT | 401 | 1 | 10 |
| 24 | 冠狀動脈CT | 402 | 1 | 60 |
| 25 | MRI | 501 | 1 | 30 |
| 26 | 心超 | 601 | 1 | 25 |
| 27 | 頸動脈超音波 | 701 | 1 | 30 |
| 28 | PET | 801 | 1 | 180 |

若確認這些確實是擇一服務，可對應 28 個 HC_EXAM_DEF、43 個 HC_CHECKPOINT 與 43 個 HC_OFFERING；目前只是映射提案，尚未核可或匯入。多站候選數不等於某一實際站點的 CAPACITY，多個編號站也不證明皆同時開放。櫃檯／領早餐等 KIND=SERVICE 的分類同樣須由原始需求核可。

## 3. 老師規則逐項核對與補件狀態

| 規則範圍 | 原件可證明 | 仍缺少／不得推論 |
| --- | --- | --- |
| 站點擇一 | 有同名加編號的多個站點 | 同類是否擇一、必做幾個、是否因病人／設備限制只能到特定站；名稱分組不是 ExactlyOne 規則證據 |
| 樓層與移動 | 無樓層／路徑欄位 | 樓層圖、起點、終點、有向耗時、mobility、電梯／禁行；不能用代碼 301／401 等推樓層 |
| 各站時間 | 43 個第三欄數值 | 單位、是否含等待／準備／恢復、是否為固定處理時間；未確認前不計算 DURATION_SEC=原值×60 |
| 開放／截止與跨日 | 無開始／結束或日期 | 每場可用日曆、休息、全程完成或只須截止前開始、跨日規則 |
| 報到與櫃檯順序 | 有櫃檯／後櫃檯名稱 | 初報到／結帳／回訪的定義、必須先後、FIFO 是場次／站內／全院範圍、硬或軟限制；檔案行序不當作執行序 |
| 空腹優先／早餐 | 有抽血、腹部超音波、領早餐等名稱 | 適用項目、空腹時數、領餐與實際進食區別、優先權、例外、規則原文；不依一般醫學常識補進老師規則 |
| 前置與間隔 | 無關係欄位 | AND/OR、START/END anchor、最短／最長間隔；V1 E005 的測試前置不能沿用成老師規則 |
| 容量與共享資源 | 每列是一個具名 checkpoint | 每站並行量、時段變動、人員／設備共用、個別資格；不預設每站容量 1 |
| 需求與版本 | 沒有受檢者／套組、作者版本欄位 | 哪些人需哪些檢查、類別碼、來源日期與老師核可版、與 V1 項目映射 |

需補的文件內容依序為：時間單位／處理時間定義與 28 類核可對照、站點擇一／前置／報到／空腹規則原文、容量及可用日曆、樓層與移動資料、場次／受檢者需求及 V1 映射。**目前未發現這些檔案的實際名稱**，不將建議名稱當作已知原檔。04 的建議格式仍可參考，但 checkpoint 名單本身已不再缺少。

## 4. 21 表逐項設計審查與總表數

### 4.1 表數口徑

| 範圍 | 表數 | 說明 |
| --- | --- | --- |
| 保留 V1 | 6 | PATIENT、CHECK_STATION、EXAM_ITEM、EXAM_PREREQUISITE、PATIENT_EXAM、CHECK_CONFIRMATION |
| V2.0 新增核心 | 16 | 規則／定義 7、場次／日曆／visit 4、task／執行／token／事件 5 |
| V2.0 新增相容／遷移 | 5 | EXAM_MAP、PE_MAP、COMPAT_SCOPE、MIG_BATCH、MIG_ISSUE |
| V2.0 新增小計 | 21 | 不含任何 V1 表；也不含 V2.1 三表 |
| V2.0 保留期合計 | 27 | 6＋21；PATIENT 共用，只算一次 |
| V2.1 預留新增 | 3 | PLAN_RUN、PLAN_CANDIDATE、PLAN_TASK |
| 含 V2.1 全部設計 | 30 | 6＋21＋3，並非已建立 30 表 |

目前**保留 21 張新增表作審查基線**，沒有足夠依據硬砍表或增加資源表；此數目不是凍結的最終 DDL 清單。已識別缺漏主要可透過欄位／約束／寫入政策補齊；若原件證實跨站共享資源或 OR 群組，再重新核算表數。

| 新增表 | 審查結論 | 理由／修正方向 |
| --- | --- | --- |
| HC_RULESET | 保留 | 必要的核可／歷史版本邊界；需補來源追溯粒度，單一全檔 hash 不能代替每欄對照 |
| HC_EXAM_DEF | 保留 | 區分 28 類與 43 實際點；正式類別碼與空腹欄位仍未核可 |
| HC_LOCATION | 保留 | 位置、樓層與行走路徑不等於站點；共用位置避免重複移動矩陣 |
| HC_CHECKPOINT | 保留 | 表示具名實際站；SOURCE code 應保留字串，不解碼成樓層 |
| HC_OFFERING | 保留 | 檢查與可做站點的關係及處理時間；不和 CHECKPOINT 重複，須補資格／時長適用條件的核可 |
| HC_EXAM_RULE | 必修 | PRECEDENCE 可保留；REPORT_ORDER 是同 visit 檢查先後或不同 visit FIFO 未釐清，不能用 exam pair 冒充跨人報到順序 |
| HC_TRAVEL_TIME | 保留 | 有向且依 mobility 的時間資料；缺值與同地點處理政策待核實 |
| HC_SESSION | 必修 | 場次綁 ruleset 可保留；需有日曆 revision／發布輸入版本，不能只有抽象 BASE_REVISION_HASH |
| HC_CP_WINDOW | 保留並必修 | 站點容量日曆；補 revision／替代關係與跨容量區段任務的連續性定義 |
| HC_OFFER_WINDOW | 條件保留 | 與 CP_WINDOW 是不同層級，不算重複；若所有服務永遠繼承站點日曆，可減少逐筆資料，以「無覆寫即繼承」簡化，不必先合併兩表 |
| HC_VISIT | 保留 | 身分不等於場次出席；arrival／release／起點欄位有必要 |
| HC_VISIT_EXAM | 保留 | 個人需求與狀態聚合，不等於某一次 attempt；補 deadline anchor、兼容狀態政策 |
| HC_EXECUTION | 保留 | 多次嘗試與實際時間有必要；舊 WS2 無 STARTED_AT，不可硬造 LIVE 完整 attempt |
| HC_EXEC_EVENT | 必修 | 現設強制 execution FK，無法記錄「只知 task 完成」的舊 WS2；須支援 task 級事件及可選 attempt |
| HC_TOKEN | 必修 | 新碼期限／hash 有用，但必須綁定授權站點／attempt context；不能只綁可在多站執行的 task |
| HC_VISIT_EVENT | 保留 | 地點／實際進食／空腹觀察是 visit 級，與 execution 事件不同，不建議合併成無型別的大事件表 |
| HC_LEGACY_EXAM_MAP | 保留 | 靜態目錄對照，不和逐人映射重複；同代碼不同來源版本需能追溯 |
| HC_LEGACY_PE_MAP | 保留 | 逐人安排世代／已移除歷史；邏輯來源鍵的選擇合理，需強制同病人與 current 唯一 |
| HC_COMPAT_SCOPE | 必修 | 模式閘門有必要；一個 switch timestamp 不足以稽核歷史切換，應有前後模式／generation／操作者事件 |
| HC_MIG_BATCH | 保留 | 外部匯入批次與一致快照證據，不是 HC_RULESET 的重複版本表 |
| HC_MIG_ISSUE | 保留 | 可重跑與逐列異常需要獨立記錄；不用把問題塞進狀態主表或 raw JSON |

對可能過度拆分的判定：LOCATION/CHECKPOINT、EXAM_DEF/OFFERING、SESSION/VISIT、TASK/EXECUTION、兩種事件都有不同生命週期，保留合理。兩種 window 的確可能造成重複資料，優先改善繼承語意；只有老師證實永遠同窗時才考慮合併。遷移／相容五表不屬於排程核心，但對安全升級有用途，不能為了把數字降低而刪除溯源。

## 5. 必須修正（M01–M10）

以下為進入任何實作前的設計門檻；「待確認」不是可直接套用的預設。這些項目尚未宣稱已完成實作或完整回填 02 資料字典。

| 編號 | 問題與可重現影響 | 必要設計修正／驗收 |
| --- | --- | --- |
| M01 | 原 02/04 將老師資料全部列為缺少；現在原件已取得但只有三欄，若直接宣稱完整會誤導匯入 | 以本文件的 43 列與 28 候選分類取代舊缺件結論；補時間單位與規則核可前禁止 APPROVED／LIVE。README、02、04 已加本次狀態說明 |
| M02 | 報到 FIFO 是不同 visit 的約束；HC_EXAM_RULE 的兩端卻只能指向 EXAM_DEF，無法表達跨人比較／適用隊列 | 將 REPORT_ORDER 明確限定為同 visit 服務先後；另在 HC_RULESET 增核可的 ARRIVAL_ORDER_SCOPE CODE、ARRIVAL_ORDER_STRENGTH STATE、ARRIVAL_ORDER_PENALTY I 等政策欄位，明定比較 checked_in/arrival_seq 及例外。未定前不開啟 FIFO；複雜多隊列政策再評估專表 |
| M03 | 同時寫 PATIENT_EXAM 與 HC_VISIT_EXAM 不代表有兩個真相，但若舊 WS2／新 API 各自更新就必然產生 stale status | 明定第 6 節唯一 writer／投影政策；COMPAT_SCOPE 不能只當建議。切流前封鎖原 instance／批次直接寫入；對帳不同步時停用該 scope 的寫入，不自動選 completed 蓋過 pending |
| M04 | 舊稿把進階狀態一律投影 PENDING，舊 WS1 會對已 IN_PROGRESS／CANCELLED／SKIPPED 項目再次發碼；舊碼無期限與新碼期限也可能衝突 | 相容 scope 僅允許原 V1 兩態流程；進階流程不得在同 task 混用舊 WS1／WS2。需要進階狀態的 visit 僅用新 API；不可用一律 PENDING 掩蓋差異。legacy token 無到期、錯誤順序與多未用碼保留 |
| M05 | HC_TOKEN 沒有核准的 OFFERING／CHECKPOINT；同 task 的 A 站發碼可能被拿到 B 站完成 | 新 V2 token 增授權 OFFERING_ID／RULESET_ID／EXAM_DEF_ID 或等價不可變 context，複合驗證其屬 task 的檢查、場次；有 attempt 時再綁同 TASK 的 EXECUTION_ID。legacy 不可推論實際站點，依原 code1 分支處理；新增新碼／legacy 的來源類別與期限約束 |
| M06 | 舊 WS2 只有完成動作，原稿卻要求 LIVE completed attempt 具開始時間，且事件強制 execution FK；照寫會造假或寫不下事件 | 保留 task 完成但不造 STARTED_AT。修訂 HC_EXEC_EVENT：TASK_ID ID/N、EXECUTION_ID ID/Y，已知 attempt 時用複合 FK(EXECUTION_ID,TASK_ID)；增 TASK_COMPLETED 等明確事件與來源類別。legacy WS2 可只記事件／完成 task；新 V2 真正開始／完成仍要求完整 LIVE attempt |
| M07 | 02 宣告所有日曆 append-only，但 03 允許臨時關閉／修改；SESSION 與 PLAN_RUN 未有具體日曆版本連結，舊輸入可能漂移 | 設計提案：SESSION.ACTIVE_CAL_REV NUMBER(19,0)、兩種 WINDOW.CAL_REV、SESSION.ACTIVE_PLAN_RUN_ID；每修日曆新建完整 revision，交易切指標，舊 revision 不覆寫；PLAN_RUN.CAL_REV 凍結版本。補同 session/ruleset FK／UK、revision 的可比較變動集合與 CAS 規則；COMPAT_SCOPE 模式切換也記事件。禁止空泛「有 hash 即有歷史」 |
| M08 | 欄位雖有 EARLIEST/LATEST、window，尚未定 LATEST 是最晚開始或最晚完成；若對每段容量窗各建候選，容量改變時可能錯誤禁止跨段處理 | 對 task 明定最早開始與最晚完成 anchor；V2 處理／容量區間建議採 [start,end)，V1 eligibility 仍保留原包含邊界。連續開放而僅 capacity 改變可跨段，以資源全時線驗證；有關閉間隙則不得跨越。這是待核可的 V2 政策，不是從老師三欄檔讀出的規則 |
| M09 | 21 表中的複合完整性仍有部分留給未定義驗證；token、task、plan 不同 session／同病人不同 visit 可能被誤接 | 定稿前列出父 UK／複合 FK 及交易驗證清單：token-task-offering 同檢查／ruleset／session；map-task 同病人；candidate-task-run 同場次；parent run 同場次；ACTIVE_PLAN 屬同場次；只有 approved ruleset 可用 LIVE。對不能用 FK 表達者明定鎖對象與失敗結果 |
| M10 | 03 將無場次的 V1 安排一律匯入 archive，但後面又規劃切 adapter 繼續操作；PENDING 不證明是歷史，也不證明是目前場次 | 明分唯讀歷史封存與目前待辦。LEGACY_ARCHIVE visit 不可登記為 V2_ADAPTER 或拿去排程；不能以切流時間替代健檢日期。未核實場次的現行 V1 待辦留在原 V1 模式；只有取得場次／核可規則映射後，才可在 LIVE 建立明確需求及唯一 current 映射。切流驗收逐筆確認，不靠 STATUS 自動分類 |

M02、M05–M09 的欄位提案不新增資料表，原新增數仍維持 21＋3 作候選方案；不得因列出欄位名稱就宣稱已有完整 DDL。若來源資料揭露需新增 OR 群組或跨站資源，必須先修改表數及 ERD 再定稿。

## 6. V1／V2 資料來源與雙寫風險

### 6.1 唯一真相／允許的寫入者

| 資料範圍／模式 | Canonical 真相來源 | 允許 writer | 另一邊如何使用 |
| --- | --- | --- | --- |
| 身分 | PATIENT | 該病人模式下的統一管理入口 | 不增第二份姓名主檔；模式切換不換病歷號 |
| 未切流 legacy | V1 六表 | 原 V1 服務 | V2 shadow 只在隔離副本，標明快照時間，不回寫 |
| 相容 scope 切流後 | HC_VISIT_EXAM 為業務狀態；舊表為相容投影 | 同一 adapter transaction；新入口若操作同 scope 也必經 adapter | PATIENT_EXAM／CHECK_CONFIRMATION 在相同交易受條件更新；legacy code 的 used 與新 token 一致，保留原錯誤判斷次序 |
| 完整 V2 visit | HC_VISIT_EXAM／HC_EXECUTION／事件 | 新 V2 流程服務 | 不投影無法表達的多場次／多站狀態；舊 API 不能誤指此 visit |
| 老師規則／時間 | 核可來源檔＋不可變 HC_RULESET 內容 | 規則版本發布流程 | 不從 V1 seed／最新目錄反向覆蓋已綁定版本 |

物理上在同一交易寫兩份表屬受控投影，仍須有唯一業務決策者；分開請求各自成功的雙 writer 才是必須禁止的模式。現有 V1 程式沒有讀 HC_COMPAT_SCOPE，因此只插一列 scope 不會產生任何隔離效果。

### 6.2 已識別的狀態不一致情境

| 情境 | 後果 | 設計防線 |
| --- | --- | --- |
| 匯入快照後原 WS2 繼續完成 | 舊 COMPLETED、新 PENDING | 生產最終停寫／drain 後一致快照與對帳，再部署全部 adapter |
| 新 V2 完成後原 WS1 仍讀舊 PENDING | 重複發碼／錯誤進站 | 同 scope 唯一入口，禁原 writer，兩態相容邊界 |
| adapter 先改 token、另一交易才改 task／投影 | 已耗碼但未完成，重試無法修復 | 相同 Oracle transaction；任一步失敗全回滾，保留 V1 conditional claim 行為 |
| 管理移除與 WS1 發碼競爭 | 映射歷史／token 指向已刪安排 | 統一鎖順序＋移除條件重查；map current generation 交易轉換，不用背景同步補救 |
| 同病人新場次被自動當 legacy scope | 歷史完成污染新場，或新場資料覆蓋舊場 | scope 指向固定 visit；切換須顯式核可與前後歷史，禁止選「最新一場」 |
| 直接編輯參考表／人工 SQL | 過去執行或計畫看到新參數 | 已核可 ruleset 不可變，權限／writer 閘門涵蓋批次工具；變更另建新版本 |

同一病人的不同模式 visit 不會因共用 PATIENT 就自動同步狀態；任何聚合都必須明確 session／scope。現有病人 DELETE 只查 V1 關聯，V2 新 FK 會增加阻擋；03 已揭露的刪除語意差異仍需核可，不得報告為完全透明相容。

## 7. V2.1 排程準備度

「有欄位」與「有經核實數據」分開判定。這次沒有安裝 solver 或跑排程。

| 資料需求 | 原設計已有 | 審查結論／缺口 |
| --- | --- | --- |
| task／場次／類別識別 | VISIT_EXAM、VISIT、SESSION、RULESET | 結構有；28 類核可與實際受檢者需求仍缺 |
| 站點擇一 | OFFERING、PLAN_CANDIDATE、PLAN_TASK | 結構有；同名分組的替代語意與 eligibility 未確認 |
| duration／demand | OFFERING.DURATION_SEC／RESOURCE_DEMAND，candidate 快照 | 43 時間原值有；單位／內容及 demand 未驗證，不能呼叫 solver |
| 站點容量 | CP_WINDOW.CAPACITY | 欄位有、數據無；每站 capacity 與共享跨站資源待補，不以 43 列直接給 43 個容量 1 資源 |
| 可用窗與截止 | CP_WINDOW、OFFER_WINDOW、task、visit 的上下界 | 欄位有、來源無；M07/M08 要補版本與 anchor／跨容量區段語意 |
| 移動與起點 | LOCATION、TRAVEL_TIME、VISIT_EVENT、MOBILITY_PROFILE | 欄位有、數據無；不能由 checkpoint 代碼推樓層、也不假設零移動 |
| 前置／lag | EXAM_RULE anchors、MIN/MAX_LAG | 結構有，老師規則無；OR 群組與重複 occurrence 對應尚未支援 |
| 報到／空腹 | ARRIVAL_SEQ、CHECKED_IN_AT、EXAM_DEF fasting 欄位、VISIT_EVENT | 觀察結構有；FIFO scope、規則及實際事實缺，M02 必修 |
| 已完成／進行中固定 | EXECUTION 時間與狀態、PLAN_TASK.LOCK_KIND | 結構有；只知完成的舊流程須按 M06 區分，不能造開始時間 |
| 不可變歷史版本 | ruleset、run input hash/json、parent run、solver params | 規則／run 快照方向可保留；日曆與切流歷史不完整，M07 必修；run 的 INPUT_*／candidate／結果發布後不可改 |
| 重排／發布 | BASE_REVISION_HASH、唯一 PUBLISHED、SESSION 鎖 | 方向有；需明確 revision 包含哪些 task、觀察、日曆及鎖定變化，避免舊解發布 |
| 目標／求解結果 | OBJECTIVE_POLICY_JSON、status、objective、bound | 欄位有；政策／權重沒有老師依據；多目標結果若使用詞典序須保存各項值，單一 NUMBER 不足 |

**準備度結論：欄位框架大致具備，但資料與部分完整性／版本語意不完整，不能稱為已具備可用 V2.1 排程輸入。** 缺資料應在輸入驗證階段阻擋，不用 INFEASIBLE 假裝求解過。

## 8. 建議改善（S01–S05）與可保留設計

| 編號 | 建議改善 | 是否必須新增表 |
| --- | --- | --- |
| S01 | CP_WINDOW 為必要站點日曆，OFFER_WINDOW 僅記服務覆寫；定義無覆寫的繼承、空集合的停用與例外規則，避免每站複製相同時段 | 否；若採用，須同步修改 02／03 的舊有雙窗必備語意 |
| S02 | 在核可對照中保留 source hash、line、raw code、raw value、unit、轉換版本；RULESET 全檔證據搭配每列映射，覆核可逐欄追溯 | 可先用本文件／版本化來源證據，不為此強制新增 staging 表 |
| S03 | REQUEST_KEY 定義為 client 冪等請求識別，事件唯一鍵用 (REQUEST_KEY,EVENT_TYPE,TASK_ID) 或對應 visit；同一交易多事件不能被單欄 UK REQUEST_KEY 誤擋 | 否，修改事件唯一鍵；同請求不同 payload 應拒絕 |
| S04 | PLAN_TASK.ORDER_NO 明定每 visit 或全域；詞典序目標增版本化 OBJECTIVE_COMPONENTS_JSON，保留每項分數／單位與比較順序；FEASIBLE 不標最優 | 否 |
| S05 | 依真庫現有 PK/UK 索引與查詢計畫去重，避免每個複合 FK 都機械式建新索引；來源完整後再討論跨站 RESOURCE 三表 | 尚無理由立即新增資源表 |

可保留的設計：保留 V1 六表與資料、PATIENT 共用身分；檢查定義／站點／個人需求／實際 attempt 分離；沒有事實的歷史用 archive／NULL；有向移動時間；規則核可後不可變；PLAN_RUN 保存完整輸入與參數；相同交易原子完成與 token 消耗；Migration 可重跑、保留異常、停寫對帳與不可回退邊界。這些方向有依據，不因尚缺老師規則而全數推翻。

## 9. Oracle 唯讀查核結果

本機可找到 sqlplus／SQLcl／Java，但環境變數 DB_URL、DB_USERNAME、DB_PASSWORD 均未設定；未找到根目錄或 backend 下的 .env／.env.local。只檢查存在性，不輸出憑證。application.yml 不是已核實的授權唯讀連線；沒有指定可用的受限帳號／wallet。未使用 OS authentication、SYSDBA、猜測密碼或啟動應用程式取得連線。

因此本次**沒有建立 Oracle session，執行的 DB SELECT、DDL、DML 均為 0 次**。不能將「client 已安裝」誤報為 Oracle 已連上，也不能把 seed 列數當資料庫 COUNT。

以下仍未驗證：正式 owner／版本／字元集／時區；六表是否實際存在；全部欄位、PK/FK/CHECK／VALIDATED、索引與 trigger；六表 COUNT(*)、孤兒鍵／不合法狀態及時間一致性。schema 及筆數均沿用 01 的檔案證據界線。

後續如提供核實的受限連線，只用隔離的唯讀 transaction 查 metadata 和明確白名單六表的聚合筆數，不使用應用服務、NEXTVAL、FOR UPDATE、寫入型測試、PL/SQL 或任意函式；不查出姓名／token 明文。這是尚未執行的查核約束，本次不新增可執行腳本。

## 10. 本次修改與靜態驗證

只更新 README／02／03／04 的審查指引與來源狀態，新增本文件；保留 01 的 V1 盤點。沒有修改 reference 原件、六表 SQL、後端、前端、Android、API snapshot 或任何 Phase 02B 內容。

本次以排除依賴／build 產物及整個 phase-02a 目錄的既有檔案清單，依 FullName 排序後計算 path＋SHA-256 JSON 彙總。修改前為 792 檔，彙總 `07A24387A7FEBF43B5DF173B715C5C93F3EABD38AA681A243FB32830C75378C6`；本次新加入工作區的 reference 原件已包含在這次基線，不能沿用上一輪的 791 檔數字。

本次實際靜態檢查結果：範圍外仍為 792 檔，彙總 SHA-256 與修改前完全一致。43 列逐欄對照（行號、原名、代碼、時間原值、候選類別）0 錯誤，28 組的代碼集合、數量及時間原值 0 錯誤；21 張新增表均有個別審查結論，資料字典仍為 21＋3 表。本目錄共 6 份 Markdown，檔案連結 0 失效、圍欄成對，靜態檢查退出碼 0。未執行 DB／solver／應用測試。

本次 Phase 02A 審查完成後停止，等待使用者確認；未獲准進入 Phase 02B。

# 健檢現場流程助手 2026 — V2.0 Phase 02A Final

日期：2026-10-17（Asia/Taipei）。狀態：最終候選設計供人工審核；未進入Phase 02B，未修改或驗證Oracle。

## 文件入口

| 文件 | 定位 |
| --- | --- |
| [01-v1-inventory.md](01-v1-inventory.md) | V1六表／欄位／鍵／索引與後端／11 API依賴，仍限本機檔案證據 |
| [02-v2-schema-and-erd.md](02-v2-schema-and-erd.md) | 最終候選22表＋V2.1三表的完整欄位字典、正式規則映射與更新ERD |
| [03-migration-and-compatibility.md](03-migration-and-compatibility.md) | 唯一真相／相容隔離／歷史分流、日曆版本、未執行的遷移與回復計畫 |
| [04-missing-inputs-and-risks.md](04-missing-inputs-and-risks.md) | 已確認與仍待補資料、Oracle未驗證與現場啟用限制 |
| [06-design-review.md](06-design-review.md) | 前輪審查歷史、43列來源行號／28類對照、M01～M10發現；舊判定由07取代 |
| [07-final-design-validation.md](07-final-design-validation.md) | 最終M01～M10修正、11條正式規則原文、分鐘／秒換算、完整PK/FK/UNIQUE/CHECK及交易守衛、人工閘門 |

## 最終候選決策

保留PATIENT、CHECK_STATION、EXAM_ITEM、EXAM_PREREQUISITE、PATIENT_EXAM、CHECK_CONFIRMATION六表及原資料／鍵；PATIENT共用，不新增第二個身分主檔。

V2.0新增22表（原21表加HC_CAL_REV日曆版本父表），保留期共28表；V2.1另預留PLAN_RUN／PLAN_CANDIDATE／PLAN_TASK三表，全部候選31表。完整清單及鍵規格在07，不是已建立表數。

43筆checkpoint、28類、分鐘單位與同類站擇一已確認；首關櫃檯、末關後櫃檯、08:00基準是強制部分，中午前、腹超09:30與空腹優先是SOFT。MRI只有ABDOMEN variant套腹部MRI建議；PET地點仍NULL；移動區間只作HINT，未形成完整矩陣。容量、開放結束時間、完整路徑及個人需求等仍缺，不填預設數據。

未切流V1以六表為真相；相容ADAPTER由V2 task決策、六表同交易投影；進階狀態不冒充PENDING。archive只讀，未知現行待辦留V1。新token綁實際授權站點；舊WS2只記完成事件，不造開始時間。

只異動Phase 02A文件；沒有DDL／DML／Migration／產品程式變更。Oracle正式metadata、資料筆數與交易皆未驗證，不能以文件修訂完成宣稱資料庫通過。完成後停止，等待人工審核；後續工作須另行授權。

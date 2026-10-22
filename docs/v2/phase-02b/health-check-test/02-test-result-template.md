# HEALTH_CHECK_TEST 人工測試結果範本

日期／操作者／DBA審核人：待人工填寫。**目前全部未執行；不能勾選「通過」代替Oracle證據。**

## 環境與執行副本

| 項目 | 實際結果／證據 |
| --- | --- |
| Oracle版本／compatible／SQL Developer版本 | 未驗證 |
| DB_UNIQUE_NAME／CON_NAME／service | 未驗證 |
| admin與test SESSION_USER／CURRENT_SCHEMA | 未驗證 |
| tablespace／TEMP／quota／profile（不填密碼） | 未驗證 |
| 最小權限／PUBLIC／proxy／DDL trigger審查 | 未驗證 |
| 核可SQL與settings執行副本hash／位置 | 未驗證 |
| test基線備份與可還原證據 | 未驗證 |
| 開始／結束時間、spool／錯誤輸出位置 | 未執行 |

## 順序與預期結果

| 步驟 | 預期 | 實際／證據／判定 |
| --- | --- | --- |
| admin inventory | DB／PDB正確；無正式授權或未排除trigger副作用 | 未執行 |
| create test user | 只有3個系統權限與有限quota；無role／ANY／正式物件授權 | 未執行 |
| V1 DDL／fixture | 六表自有，3/5/5/4/12/9；P6/R6/C17 | 未執行 |
| before30 | key／row hash與欄位default／鍵／index metadata完整保存 | 未執行 |
| V2000_001 | 22新增表／291可見欄，MODE引號及2個UTC虛擬欄可編譯 | 未執行 |
| V2000_002 | 22PK／37UK | 未執行 |
| V2000_003 | 193 CHECK／228 NN，單列分支正確 | 未執行 |
| V2000_004 | 46FK，F_SE_02最後，所有R_OWNER=HEALTH_CHECK_TEST | 未執行 |
| V2000_005 | 8條件唯一＋35 FK前導索引；方向與FBI enabled正常 | 未執行 |
| V2000_006 | 20 sequence初值、未消耗 | 未執行 |
| 20詳細驗證 | 所有assert通過，新增表全0，無V2.1三表／指標 | 未執行 |
| after30 | V1所有key／row hash及metadata與before完全相同 | 未執行 |
| 40診斷 | 結果需人工解讀，空表0不是守衛實作證據 | 未執行 |
| 50總體驗證 | 28表；P28/U37/R52/C438；20sequence；無invalid／跨ownerFK | 未執行 |
| 未批准設定／重跑防護 | 錯或空test旗標拒絕；第二次driver在DDL前停止 | 未執行 |
| 清理（可選、另核可） | 關閉test連線、無外部依賴、固定test owner移除，保存證據 | 未執行 |

不要求讀取正式業務表驗證本測試：本包以owner映射、最小權限、無跨Schema SQL、test前後對帳與DBA環境審查防止觸及正式資料。這不能憑空證明共享database沒有外部writer或trigger副作用。

## 尚待另案的行為驗證

空表建置通過後，另行準備V2正負例fixtures：UTC跨offset同瞬間UK、各CHECK NULL分支／複合FK、模式／token同站、capacity/window跨列交易守衛、雙寫互斥、DDL局部失敗／還原。此套件沒有V2 seed，不捏造老師未知容量、路徑、結束時刻，也沒有啟用服務／前後端／OR-Tools。

## 失敗或差異紀錄

| SQL／行號／ORA或SP2代碼 | 現存已提交物件 | 原因／處理裁決 | 修訂hash／人工複查 |
| --- | --- | --- | --- |
| 待填 | 待填 | 待填 | 待填 |

遇任何差異停止，不自動改基準或刪物件補數。實際Oracle結果未填回並審核前，只能稱「準備套件完成」，不能稱「Migration驗證完成」。


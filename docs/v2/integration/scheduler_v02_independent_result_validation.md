# Java v0.2 合成排程結果獨立驗收

2026-11-15。Java 基底為 `385adde`，Python 唯讀對照為 `19bf0a91daf711b318a872b18c79878bf387f0ac`。Python v0.2 分支現有結構驗證，README 所列獨立 checker 是 v0.1，文件 30 所列 v0.2 checker 尚未落地。

| 差異 | Java 決定與影響 |
|---|---|
| Candidate 集合 | 依文件 28 §3.2、§4，對每個選中 Task 檢查所有已列出的匹配 Offering／有效時窗。交集可放下正時長就必須有且只有一個對應 Candidate。部分漏列回 DATA_INCOMPLETE／CANDIDATE_MISSING，重複組合回 DUPLICATE_CANDIDATE。沒有列出時窗的 Offering 不視為關閉。保留原有無候選分類。 |
| HARD 端點 | 符合文件 28 的 task-bound PRECEDENCE 及未選 Task 不參與排程原則。端點未選中時回 INPUT_INVALID／CONSTRAINT_ON_UNSELECTED_TASK，與 Python 技術檢查一致。 |
| Visit 狀態 | 共同規格尚未定義 INITIAL_PENDING_ONLY 的 Visit 狀態白名單。Python wire 辨識 PLANNED、CHECKED_IN、FINISHED、CANCELLED、ARCHIVED。Java 保留既有 parser 行為，本輪獨立驗收只接受 PLANNED，其餘回 UNSUPPORTED_CAPABILITY。這是本機能力界線，CHECKED_IN 後續能否求解仍需共同確認。 |

驗收入口是 `SchedulerIndependentResultValidator.validate(inputBytes, resultBytes)`。Java 從原始 bytes 重新解析合成輸入、驗證 Hash，再把結果與原始 run／session／ruleset／calendar／state revision／Task／Candidate／Offering／站點／位置綁定。選做核對仍使用原本的非 wire port。回傳獨立 verdict，原始結果可保留作診斷。

選中 Task 必須恰有一筆指派。每個未選 Task 需要一筆匹配 omission，合成子集採 `OPTIONAL_UNDECIDED`（文件 28 範例）及 `OPTIONAL_EXCLUDED`（本地對稱映射，待 Python 結果介接確認）。按各 Visit 開始時刻驗 orderNo、半開時窗、正確時長、任務不重疊、首站及相鄰有向移動。按站點對容量及指派端點做 sweep，同時支援跨相鄰容量時段。PRECEDENCE 使用指定 START／END anchor 驗最小及最大 lag。FIRST／LAST 必須位於相應首尾，且已展開 END→START 約束能直接或間接覆蓋同 Visit 其他指派。未展開回 FIRST_LAST_UNEXPANDED。

目前重算 MINIMIZE／WEIGHTED_SUM 的 MAKESPAN 及 END_BY。MAKESPAN 取全體指派的最大 endSec，END_BY 對指定且已指派的各 Task 加總 max(0, endSec − targetSec)，再比較每項權重、分量、加權值及總值。這是合成結果驗收的明確解讀，多 Task 偏好及 omission 映射可供後續對接時確認。若提供 bestBound／relativeGap，依文件 28 的公式核對 gap，採 12 位 HALF_EVEN。Java 可核對 OPTIMAL 宣告的可行性及目標算術，最佳性證明仍來自 solver。

僅 FEASIBLE／OPTIMAL、狀態互相對應、Python checker 已通過、Java 尚未驗收、未發布的結果可進入驗算。驗收結論只對 supplied snapshot 有效。UNKNOWN、checker 失敗、版本不符、非空診斷或停止證據超出現有結果 schema、未支援 capability／規則、鎖定或動態重排、非 PLANNED Visit、選中項目需空腹規則或帶完成觀測時，皆明確拒絕。共享跨站資源、正式資料驗證與現場版本重查仍待後續介接。

測試用文件 28 的 F01 手工結果及 Java 記憶體內的合成變體。共用 fixture 內容與 manifest 保持原樣。測試執行不需要 Python、OR-Tools、Oracle 或網路。

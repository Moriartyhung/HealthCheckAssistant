# Phase 02F-3：可信身分與資料範圍實作

日期：2026-11-08（Asia/Taipei）。範圍：正式預設拒絕、本機合成資料 opt-in，不提供正式多使用者登入。

## 元件

| 檔案／元件 | 行為 |
|---|---|
| V2VisitScopeConfiguration | 唯一 VisitScopeResolver bean；非精確單一 local profile 一律 DenyAll，local flag 預設 false；只讀 OS 的啟用值與絕對檔案路徑 |
| LocalVisitScopeResolver | 驗 authenticated 本機 UserDetails／subject、即時帳號與角色；每次 bounded read 嚴格 JSON，解析限期成對 grant，無快取 |
| DenyAllVisitScopeResolver | 保留安全預設類別，由 configuration 選擇，不再 component scan 建立第二個 resolver |
| VisitReadAuthorization.verifyStillAuthorized | 回應前重新 require；角色／scope／preview 改變或來源失效時回 403，不傳舊查詢資料 |
| VisitReadController | 兩個 GET 均在 service 成功後二次授權，保持 no-store |

既有 V2LocalIdentitySource、Basic provider／stateless filter chain、remoteAddr 限制、V2_READ、V2_VISIT_READ、V2_PREVIEW 均保留。grant 檔不能授予角色；只有 READ/PREVIEW 也不能讀病人資料。沒有 anonymous bypass、header identity、request scope、wildcard 或全讀角色。

既有 Repository／Service 的相同場次／規則／病人 JOIN、bound predicates、父存在性判定及 SELECT-only 行為未修改。資料範圍是 exact (sessionId,patientId) pairs，不是兩個獨立 allowlist 的笛卡兒積。

## 設定與格式

額外兩個 OS 變數：V2_LOCAL_VISIT_SCOPE_ENABLED（預設 false）與 V2_LOCAL_VISIT_SCOPE_FILE（可信操作者配置的絕對路徑）。application.yml、命令列 application property、HTTP header/query 不作為來源。需要原有 local 認證全部條件，同時啟用 production 與 local 也不會安裝此 adapter。

```json
{
  "schemaVersion": 1,
  "subject": "synthetic-reader",
  "expiresAt": "2030-01-01T00:00:00Z",
  "grants": [
    {"sessionId": "9007199254740993", "patientId": "SYNTHETIC-A"},
    {"sessionId": "2", "patientId": "SYNTHETIC-B"}
  ]
}
```

上例僅說明 schema，不是正式資料或已寫入的授權檔；實際應設短效期。sessionId 維持既有正十進位字串；patientId 為 SYNTHETIC- 加 1～10 個 ASCII 英數／底線／減號，總長不超過 20。subject 必須等於已配置且仍有效的 local 帳號。檔案不得含密碼、token 或角色。64 KiB／256 pairs 為硬上限；錯誤或重複皆拒絕整份，不截斷。

## 撤銷與錯誤

刪除授權檔、移除 pair、改 subject、讓期限到期、壞檔或來源不可讀會立即影響下一次授權檢查；沒有 last-known-good 快取。帳號刪除／停用／鎖定／過期或角色與舊 authentication 不同也拒絕，舊 Spring authentication 不能沿用已撤權角色。

每次 GET 查詢前與回應前重新驗證；若查詢中 scope 縮減或撤角色，即使 JDBC 已回傳原資料也以 403 拒絕，不送出 items。第二次查核後已開始傳輸的資料不提供強制撤回保證，詳見 10 文件的競態邊界。

匿名 401；身份未綁定／無有效 grant 或角色不足 403；已授權場次的父 Session 不存在 404；直接 Visit 不存在或超出成對範圍統一 404。DRAFT 仍需 PREVIEW。GET 成功不授予登記／開場／執行權限。只有 page/size，不新增 patientId query。對外仍是原 code/message/requestId/details 錯誤契約。

## 保留界線

Visit／Task DTO、兩個 GET 的路由與集合 context 均未改；React／Android／Oracle SQL／Migration 未修改。V2_DRAFT_SESSION_WRITE_ENABLED 預設 false，Visit／Execution 寫入仍不存在。沒有啟動服務或改動正式執行環境；合成成功僅證明離線授權通路，不是 Oracle SQL／正式登入／部署驗收。

F1 人工 HTTP 200 與 JSON 尾端未核對限制保持原紀錄，本輪不擴張該證據。正式授權來源、稽核持久化、grant 管理介面與跨程序強撤權留待後續核定。

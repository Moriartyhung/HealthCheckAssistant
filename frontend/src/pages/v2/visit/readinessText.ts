// readiness 缺件碼的繁中說明（Web V2 受檢者作業頁與 Demo 共用）。內容與 pages/admin/V2SessionsPage.tsx 相同，
// 為了不修改正式頁面而在 Demo 另放一份；之後整合時可抽成共用模組。
export const blockerReasons: Record<string, string> = {
  RULESET_NOT_APPROVED: '規則版本尚未核可', SESSION_NOT_LIVE: '場次不是現行模式', SESSION_NOT_DRAFT: '場次不在準備狀態',
  SESSION_DATE_MISSING: '開始日期與時間未提供', SESSION_END_MISSING: '結束時間未提供', SESSION_TIME_RANGE_INVALID: '起訖時間不合法',
  START_POLICY_UNCONFIRMED: '開始時間政策尚未確認', SESSION_START_POLICY_MISMATCH: '開始時間不符合規則', TIME_POLICY_INVALID: '時間或時區政策不合法',
  CALENDAR_UNPUBLISHED: '營運日曆尚未發布', CAPACITY_UNCONFIRMED: '站點容量尚未確認', CAPACITY_NOT_FULLY_EVALUATED: '站點容量尚未完整評估',
  DEMAND_UNCONFIRMED: '檢查服務需求尚未確認', NOT_EVALUATED: '營運守衛尚未完整評估', WRITE_AUTH_UNAVAILABLE: '該操作的寫入授權尚不可用',
  CSRF_FLOW_UNAVAILABLE: '寫入CSRF流程尚不可用', DEMAND_SOURCE_UNRESOLVED: '檢查需求來源尚未釐清', WRITER_ISOLATION_UNAVAILABLE: '資料寫入責任尚未隔離',
  STATION_AUTH_UNAVAILABLE: '實際站點授權尚未具備', TOKEN_POLICY_UNAPPROVED: '叫號憑證政策尚未核可', SOLVER_NOT_IMPLEMENTED: '排程求解尚未實作（V2.1）',
}
export const blockerFeatures: Record<string, string> = {
  OPEN: '開場', REGISTER_VISIT: '正式受檢者登記', EXECUTE: '檢查執行', SCHEDULE: '排程', SAVE_DRAFT: '準備容器寫入',
}

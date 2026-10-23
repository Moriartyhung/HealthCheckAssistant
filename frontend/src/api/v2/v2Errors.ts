/**
 * V2 前端統一的錯誤模型：把 HTTP 狀態、後端 V2ErrorResponse、網路失敗與「API 尚未提供」轉成畫面可用的說明。
 * 只顯示安全訊息，不顯示 SQL、連線字串或後端例外內容。
 */
export type V2ErrorKind =
  | 'NOT_AVAILABLE' | 'UNAUTHENTICATED' | 'FORBIDDEN' | 'NOT_FOUND' | 'CONFLICT'
  | 'UNPROCESSABLE' | 'INVALID' | 'SERVER' | 'NETWORK' | 'RULE'

export class V2ApiError extends Error {
  constructor(
    public readonly kind: V2ErrorKind,
    message: string,
    public readonly status: number | null = null,
    public readonly code: string | null = null,
    public readonly requestId: string | null = null,
  ) {
    super(message)
    this.name = 'V2ApiError'
  }
}

/** 規劃中、後端尚未實作的端點；呼叫前直接拒絕，不送出請求、也不假裝成功。 */
export function notAvailable(endpoint: string, detail: string): V2ApiError {
  return new V2ApiError('NOT_AVAILABLE', `後端尚未提供此 API（${endpoint}：${detail}）；畫面與表單已完成，等待 Phase 02F-2／02F-3。`)
}

const messages: Record<Exclude<V2ErrorKind, 'NOT_AVAILABLE' | 'RULE'>, string> = {
  UNAUTHENTICATED: '尚未登入或認證已失效，請重新輸入本機測試帳密。',
  FORBIDDEN: '權限不足：目前帳號沒有執行此操作的權限。',
  NOT_FOUND: '找不到指定的資料，可能已被刪除或識別碼錯誤。',
  CONFLICT: '資料已被其他人更新或目前狀態不允許此操作，請重新整理後再試。',
  UNPROCESSABLE: '資料不完整或不符合目前的業務條件，請檢查後再送出。',
  INVALID: '輸入格式不正確，請檢查欄位內容。',
  SERVER: 'V2 服務暫時無法使用，請稍後再試。',
  NETWORK: '無法連線到 V2 服務，請確認網路、本機後端與代理設定。',
}

const record = (value: unknown): value is Record<string, unknown> => !!value && typeof value === 'object' && !Array.isArray(value)

/** 依 HTTP 狀態碼與（若有）V2ErrorResponse body 建立錯誤。 */
export function fromHttpStatus(status: number, body?: unknown): V2ApiError {
  const code = record(body) && typeof body.code === 'string' && /^[A-Z0-9_]{1,64}$/.test(body.code) ? body.code : null
  const requestId = record(body) && typeof body.requestId === 'string' && /^[0-9a-f-]{36}$/i.test(body.requestId) ? body.requestId : null
  const kind: Exclude<V2ErrorKind, 'NOT_AVAILABLE' | 'RULE'> =
    status === 0 ? 'NETWORK' : status === 400 ? 'INVALID' : status === 401 ? 'UNAUTHENTICATED' : status === 403 ? 'FORBIDDEN'
      : status === 404 ? 'NOT_FOUND' : status === 409 ? 'CONFLICT' : status === 422 ? 'UNPROCESSABLE' : 'SERVER'
  return new V2ApiError(kind, messages[kind], status === 0 ? null : status, code, requestId)
}

/** 轉成畫面上的標題與說明；未知錯誤一律用安全的一般訊息。 */
export function describeV2Error(error: unknown): {title: string; message: string} {
  if (error instanceof V2ApiError) {
    const title = {
      NOT_AVAILABLE: 'API 尚未提供', UNAUTHENTICATED: '尚未認證', FORBIDDEN: '權限不足', NOT_FOUND: '找不到資料', CONFLICT: '資料衝突',
      UNPROCESSABLE: '資料不符合條件', INVALID: '輸入錯誤', SERVER: '伺服器錯誤', NETWORK: '網路失敗', RULE: '操作被拒絕',
    }[error.kind]
    const extra = error.code ? `（${error.code}）` : ''
    return {title, message: `${error.message}${extra}`}
  }
  if (error instanceof Error && error.name === 'VisitRuleError') return {title: '操作被拒絕', message: error.message}
  if (error && typeof error === 'object' && 'status' in error && typeof (error as {status: unknown}).status === 'number')
    return describeV2Error(fromHttpStatus((error as {status: number}).status))
  return {title: '操作失敗', message: '操作失敗，請重新整理頁面後再試。'}
}

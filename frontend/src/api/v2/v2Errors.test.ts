import {expect, it} from 'vitest'
import {describeV2Error, fromHttpStatus, notAvailable, V2ApiError} from './v2Errors'
import {VisitRuleError} from './visitRepository'

it.each([
  [0, 'NETWORK', '網路失敗', '無法連線'], [400, 'INVALID', '輸入錯誤', '格式'], [401, 'UNAUTHENTICATED', '尚未認證', '重新輸入'],
  [403, 'FORBIDDEN', '權限不足', '沒有執行此操作的權限'], [404, 'NOT_FOUND', '找不到資料', '找不到'],
  [409, 'CONFLICT', '資料衝突', '其他人更新'], [422, 'UNPROCESSABLE', '資料不符合條件', '業務條件'], [500, 'SERVER', '伺服器錯誤', '暫時無法使用'],
  [503, 'SERVER', '伺服器錯誤', '暫時無法使用'],
])('maps HTTP %s to %s with a safe message', (status, kind, title, fragment) => {
  const error = fromHttpStatus(status)
  expect(error.kind).toBe(kind)
  expect(describeV2Error(error).title).toBe(title)
  expect(describeV2Error(error).message).toContain(fragment)
})

it('keeps only safe V2ErrorResponse fields and never reflects raw backend text', () => {
  const error = fromHttpStatus(409, {code: 'STALE_ROW_VERSION', message: 'ORA-00001 unique constraint (HEALTH_CHECK.SECRET)', requestId: '123e4567-e89b-12d3-a456-426614174000'})
  expect(error.code).toBe('STALE_ROW_VERSION')
  expect(error.requestId).toBe('123e4567-e89b-12d3-a456-426614174000')
  expect(describeV2Error(error).message).not.toContain('ORA-')
  expect(fromHttpStatus(422, {code: 'bad code; DROP'}).code).toBeNull()
})

it('describes not-yet-implemented APIs, demo rule rejections and unknown errors', () => {
  const missing = notAvailable('C02 GET /api/v2/sessions/{id}/visits', '受檢者列表')
  expect(missing).toBeInstanceOf(V2ApiError)
  expect(describeV2Error(missing).title).toBe('API 尚未提供')
  expect(describeV2Error(new VisitRuleError('FLOW_ORDER', '請先完成首站服務（暫定規則）。'))).toEqual({title: '操作被拒絕', message: '請先完成首站服務（暫定規則）。'})
  expect(describeV2Error({status: 403}).title).toBe('權限不足')
  expect(describeV2Error(new Error('stack trace with secrets')).message).not.toContain('secrets')
})

import {useState} from 'react'
import {useQuery} from '@tanstack/react-query'
import {useSearchParams} from 'react-router-dom'
import {canExecute, canRegisterVisit} from '../../../api/v2/sessionGates'
import {describeV2Error} from '../../../api/v2/v2Errors'
import {ENDPOINT_STATUS_TEXT, endpointStatus, V2_ENDPOINTS, type V2EndpointKey} from '../../../api/v2/plannedEndpoints'
import type {PatientOption, V2Session} from '../../../types/v2Visit'
import {sessionStatusText, showTime} from './labels'
import {blockerFeatures, blockerReasons} from './readinessText'
import {useVisitWorkspace, visitKey} from './visitContext'

/**
 * 以網址 ?session= 記住目前選擇的場次，各頁共用。
 * - 場次清單依後端分頁（items／total／page／size），使用者可翻頁選擇後續場次。
 * - 網址指定的場次不在目前頁面時，改用單筆查詢載入；查不到就顯示錯誤，不默默改選其他場次。
 * - 只有網址沒有指定場次時，才預設選目前頁面的第一筆。
 */
export function useSelectedSession() {
  const {repository, mode} = useVisitWorkspace()
  const [params, setParams] = useSearchParams()
  const [page, setPage] = useState(0)
  const sessions = useQuery({queryKey: visitKey(mode, 'sessions', String(page)), queryFn: () => repository.listSessions(page)})
  const list = sessions.data?.items ?? []
  const requested = params.get('session')
  const inPage = requested ? list.find(item => item.sessionId === requested) : undefined
  const direct = useQuery({
    queryKey: visitKey(mode, 'session', requested ?? ''), enabled: !!requested && !!sessions.data && !inPage,
    queryFn: () => repository.getSession(requested!),
  })
  const selected = requested ? inPage ?? (direct.data?.sessionId === requested ? direct.data : undefined) : list[0]
  const select = (sessionId: string) => setParams(previous => {
    const next = new URLSearchParams(previous)
    next.set('session', sessionId)
    return next
  })
  const pages = sessions.data && sessions.data.size > 0 ? Math.max(1, Math.ceil(sessions.data.total / sessions.data.size)) : 1
  const paging: SessionPaging = {page, pages, total: sessions.data?.total ?? 0, onChange: next => {
    // 翻頁只換清單，不換已選場次：沒有網址指定時，先把目前預設的場次寫入網址再翻頁。
    if (!requested && list[0]) select(list[0].sessionId)
    setPage(next)
  }}
  return {sessions, list, selected, select, paging, requested, lookup: direct}
}

export interface SessionPaging {page: number; pages: number; total: number; onChange: (page: number) => void}

/** 網址指定的場次：載入中或查不到時的說明（不會改選其他場次）。 */
export function SessionLookupNotice({requested, lookup}: {requested: string | null; lookup: {isFetching: boolean; error: unknown}}) {
  if (!requested) return null
  if (lookup.isFetching) return <p role="status">正在載入網址指定的場次…</p>
  if (!lookup.error) return null
  const {title, message} = describeV2Error(lookup.error)
  return <p className="v2-visit-error" role="alert"><strong>無法載入網址指定的場次（{requested}）—{title}：</strong>{message}請從場次清單重新選擇。</p>
}

/** 受檢者名冊（未核定來源）；取不到時只顯示病歷號，不猜姓名。 */
export function usePatients() {
  const {repository, mode} = useVisitWorkspace()
  const patients = useQuery({queryKey: visitKey(mode, 'patients'), queryFn: () => repository.listPatients()})
  const nameOf = (patientId: string) => patients.data?.find((item: PatientOption) => item.patientId === patientId)?.patientName ?? null
  return {patients, nameOf}
}

/** 「（模擬）」只在 Demo 模式加註。 */
export function useSimSuffix() {
  return useVisitWorkspace().mode === 'demo' ? '（模擬）' : ''
}

export function SessionPicker({list, selected, select, paging}: {list: V2Session[]; selected?: V2Session; select: (id: string) => void; paging?: SessionPaging}) {
  // 已選場次若不在目前頁面（例如網址指定或翻頁後），仍保留在選單中，避免選單顯示成別的場次。
  const options = selected && !list.some(item => item.sessionId === selected.sessionId) ? [selected, ...list] : list
  return <div className="v2-visit-row">
    <label className="v2-visit-field">選擇場次
      <select value={selected?.sessionId ?? ''} onChange={event => select(event.target.value)}>
        {!selected && <option value="" disabled>請選擇場次</option>}
        {options.map(item => <option key={item.sessionId} value={item.sessionId}>{item.sessionCode}（{item.status}）</option>)}
      </select>
    </label>
    {paging && paging.pages > 1 && <div className="v2-visit-actions" aria-label="場次分頁">
      <button type="button" className="v2-visit-chip" disabled={paging.page === 0} onClick={() => paging.onChange(paging.page - 1)}>上一頁場次</button>
      <span>場次第 {paging.page + 1} ／ {paging.pages} 頁（共 {paging.total} 筆）</span>
      <button type="button" className="v2-visit-chip" disabled={paging.page + 1 >= paging.pages} onClick={() => paging.onChange(paging.page + 1)}>下一頁場次</button>
    </div>}
  </div>
}

export function SessionNotice({session}: {session: V2Session}) {
  const {mode} = useVisitWorkspace()
  if (session.status === 'DRAFT') return <p className="v2-visit-warning" role="alert">此場次為 DRAFT（準備中）：不可登記受檢者，也不可執行檢查。</p>
  if (session.status === 'OPEN' && mode === 'demo') return <p className="v2-visit-warning">模擬開場場次，只供 Demo 展示流程，不代表 Oracle 中已有可營運場次。</p>
  if (session.status === 'OPEN' && session.readiness.rulesetStatus !== 'APPROVED')
    return <p className="v2-visit-warning" role="alert">場次狀態與規則狀態不一致，畫面一律視為不可登記、不可執行。</p>
  if (session.status !== 'OPEN') return <p className="v2-visit-warning">此場次不在開場狀態，不可登記或執行。</p>
  return null
}

export function SessionSummary({session}: {session: V2Session}) {
  const {mode} = useVisitWorkspace()
  const ready = session.readiness
  const capability = (value: boolean) => value ? (mode === 'demo' ? '可（模擬）' : '後端回報可（最終由伺服器判斷）') : '不可'
  return <div className="v2-visit-card">
    <h2>場次：{session.sessionCode}</h2>
    <p className="v2-visit-status">{sessionStatusText(session.status, mode === 'demo')}</p>
    <SessionNotice session={session}/>
    <dl className="v2-visit-dl">
      <dt>規則版本</dt><dd>{session.versionCode}（{ready.rulesetStatus}）</dd>
      <dt>資料模式</dt><dd>{session.mode}</dd>
      <dt>開始／結束</dt><dd>{showTime(session.startsAt)} ／ {showTime(session.endsAt)}</dd>
      <dt>可登記受檢者</dt><dd>{capability(canRegisterVisit(session))}</dd>
      <dt>可執行檢查</dt><dd>{capability(canExecute(session))}</dd>
      <dt>智慧排程</dt><dd>不提供（V2.1）</dd>
    </dl>
    {ready.blockers.length > 0 && <><h3>尚未具備的條件</h3><ul className="v2-visit-list">
      {ready.blockers.map((blocker, index) => <li key={`${blocker.code}-${index}`}>
        {blockerReasons[blocker.code] ?? `未識別條件：${blocker.code}`} — {blockerFeatures[blocker.feature] ?? blocker.feature}
        <small>（{blocker.code}）</small>
      </li>)}
    </ul></>}
  </div>
}

/** 統一的錯誤區塊：顯示標題（權限不足、API 尚未提供、資料衝突…）與安全說明。 */
export function ErrorMessage({error}: {error: unknown}) {
  if (!error) return null
  const {title, message} = describeV2Error(error)
  return <p className="v2-visit-error" role="alert"><strong>{title}：</strong>{message}</p>
}

/**
 * 正式模式下列出本頁停用的操作與原因（後端已實作但尚未啟用／尚未實作，V2.1 待完成）；Demo 模式不顯示。
 * 停用的按鈕不會送出請求。
 */
export function PendingNotice({keys, elsewhere = []}: {keys: V2EndpointKey[]; elsewhere?: V2EndpointKey[]}) {
  const {mode} = useVisitWorkspace()
  if (mode === 'demo') return null
  const closed = keys.map(key => V2_ENDPOINTS[key]).filter(item => !item.frontendAvailable)
  // V2.1 W1: opened for the Web, but operated on another page (this page has no P1 guard source).
  const moved = elsewhere.map(key => V2_ENDPOINTS[key]).filter(item => item.frontendAvailable)
  if (!closed.length && !moved.length) return null
  return <div className="v2-visit-hint" role="note" aria-label="尚未開放的操作"><strong>待完成：</strong>以下操作目前停用。
    <ul>{closed.map(item => <li key={item.id}>{item.note.split(/[；（]/)[0]}（{item.id}）：{ENDPOINT_STATUS_TEXT[endpointStatus(item)]}</li>)}
      {moved.map(item => <li key={item.id}>{item.note.split(/[；（]/)[0]}（{item.id}）：{ELSEWHERE_TEXT}</li>)}</ul>
  </div>
}
export const ELSEWHERE_TEXT = '此頁不提供，請在三角色工作人員頁操作'

/** 分頁控制（前端分頁；正式 API 若提供伺服器分頁再改接）。 */
export function Pager({page, pages, onChange}: {page: number; pages: number; onChange: (page: number) => void}) {
  if (pages <= 1) return null
  return <div className="v2-visit-actions" aria-label="分頁">
    <button type="button" className="v2-visit-chip" disabled={page === 0} onClick={() => onChange(page - 1)}>上一頁</button>
    <span>第 {page + 1} ／ {pages} 頁</span>
    <button type="button" className="v2-visit-chip" disabled={page + 1 >= pages} onClick={() => onChange(page + 1)}>下一頁</button>
  </div>
}

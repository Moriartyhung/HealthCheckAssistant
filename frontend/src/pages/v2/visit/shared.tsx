import {useQuery} from '@tanstack/react-query'
import {useSearchParams} from 'react-router-dom'
import {canExecute, canRegisterVisit} from '../../../api/v2/sessionGates'
import {describeV2Error} from '../../../api/v2/v2Errors'
import type {PatientOption, V2Session} from '../../../types/v2Visit'
import {sessionStatusText, showTime} from './labels'
import {blockerFeatures, blockerReasons} from './readinessText'
import {useVisitWorkspace, visitKey} from './visitContext'

/** 以網址 ?session= 記住目前選擇的場次，各頁共用。 */
export function useSelectedSession() {
  const {repository, mode} = useVisitWorkspace()
  const [params, setParams] = useSearchParams()
  const sessions = useQuery({queryKey: visitKey(mode, 'sessions'), queryFn: () => repository.listSessions()})
  const list = sessions.data ?? []
  const selected = list.find(item => item.sessionId === params.get('session')) ?? list[0]
  const select = (sessionId: string) => setParams(previous => {
    const next = new URLSearchParams(previous)
    next.set('session', sessionId)
    return next
  })
  return {sessions, list, selected, select}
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

export function SessionPicker({list, selected, select}: {list: V2Session[]; selected?: V2Session; select: (id: string) => void}) {
  return <label className="v2-visit-field">選擇場次
    <select value={selected?.sessionId ?? ''} onChange={event => select(event.target.value)}>
      {list.map(item => <option key={item.sessionId} value={item.sessionId}>{item.sessionCode}（{item.status}）</option>)}
    </select>
  </label>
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

/** 分頁控制（前端分頁；正式 API 若提供伺服器分頁再改接）。 */
export function Pager({page, pages, onChange}: {page: number; pages: number; onChange: (page: number) => void}) {
  if (pages <= 1) return null
  return <div className="v2-visit-actions" aria-label="分頁">
    <button type="button" className="v2-visit-chip" disabled={page === 0} onClick={() => onChange(page - 1)}>上一頁</button>
    <span>第 {page + 1} ／ {pages} 頁</span>
    <button type="button" className="v2-visit-chip" disabled={page + 1 >= pages} onClick={() => onChange(page + 1)}>下一頁</button>
  </div>
}

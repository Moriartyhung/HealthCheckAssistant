import {useQuery} from '@tanstack/react-query'
import {useSearchParams} from 'react-router-dom'
import {VisitRuleError} from '../../api/v2/visitRepository'
import {canExecute, canRegisterVisit} from '../../api/v2/sessionGates'
import type {V2Session} from '../../types/v2Visit'
import {demoKey, useDemoRepository} from './demoContext'
import {sessionStatusText, showTime} from './labels'
import {blockerFeatures, blockerReasons} from './readinessText'

/** 以網址 ?session= 記住目前選擇的 Demo 場次，三個頁面共用。 */
export function useSelectedSession() {
  const repository = useDemoRepository()
  const [params, setParams] = useSearchParams()
  const sessions = useQuery({queryKey: demoKey('sessions'), queryFn: () => repository.listSessions()})
  const list = sessions.data ?? []
  const selected = list.find(item => item.sessionId === params.get('session')) ?? list[0]
  const select = (sessionId: string) => setParams(previous => {
    const next = new URLSearchParams(previous)
    next.set('session', sessionId)
    return next
  })
  return {sessions, list, selected, select}
}

export function SessionPicker({list, selected, select}: {list: V2Session[]; selected?: V2Session; select: (id: string) => void}) {
  return <label className="v2-demo-field">選擇場次
    <select value={selected?.sessionId ?? ''} onChange={event => select(event.target.value)}>
      {list.map(item => <option key={item.sessionId} value={item.sessionId}>{item.sessionCode}（{item.status}）</option>)}
    </select>
  </label>
}

export function SessionNotice({session}: {session: V2Session}) {
  if (session.status === 'DRAFT') return <p className="v2-demo-warning" role="alert">此場次為 DRAFT（準備中）：不可登記受檢者，也不可執行檢查。</p>
  if (session.status === 'OPEN') return <p className="v2-demo-warning">模擬開場場次，只供 Demo 展示流程，不代表 Oracle 中已有可營運場次。</p>
  return null
}

export function SessionSummary({session}: {session: V2Session}) {
  const ready = session.readiness
  const capability = (value: boolean) => value ? '可（模擬）' : '不可'
  return <div className="v2-demo-card">
    <h2>場次：{session.sessionCode}</h2>
    <p className="v2-demo-status">{sessionStatusText(session.status)}</p>
    <SessionNotice session={session}/>
    <dl className="v2-demo-dl">
      <dt>規則版本</dt><dd>{session.versionCode}（{ready.rulesetStatus}）</dd>
      <dt>資料模式</dt><dd>{session.mode}</dd>
      <dt>開始／結束</dt><dd>{showTime(session.startsAt)} ／ {showTime(session.endsAt)}</dd>
      <dt>可登記受檢者</dt><dd>{capability(canRegisterVisit(session))}</dd>
      <dt>可執行檢查</dt><dd>{capability(canExecute(session))}</dd>
      <dt>智慧排程</dt><dd>不提供（V2.1）</dd>
    </dl>
    {ready.blockers.length > 0 && <><h3>尚未具備的條件</h3><ul className="v2-demo-list">
      {ready.blockers.map((blocker, index) => <li key={`${blocker.code}-${index}`}>
        {blockerReasons[blocker.code] ?? `未識別條件：${blocker.code}`} — {blockerFeatures[blocker.feature] ?? blocker.feature}
        <small>（{blocker.code}）</small>
      </li>)}
    </ul></>}
  </div>
}

export function ErrorMessage({error}: {error: unknown}) {
  if (!error) return null
  const message = error instanceof VisitRuleError ? error.message : 'Demo 操作失敗，請重新整理頁面後再試。'
  return <p className="v2-demo-error" role="alert">{message}</p>
}

import {useState} from 'react'
import {useMutation, useQuery, useQueryClient} from '@tanstack/react-query'
import {Link} from 'react-router-dom'
import {canRegisterVisit} from '../../../api/v2/sessionGates'
import {operable} from '../../../api/v2/plannedEndpoints'
import {Button} from '../../../components/ui/button'
import {VARIANT_CODES} from '../../../types/v2Visit'
import type {ExamRequirementInput, VariantCode, VisitDetail} from '../../../types/v2Visit'
import {flowRoleText, variantText} from './labels'
import {ErrorMessage, PendingNotice, SessionLookupNotice, SessionPicker, SessionSummary, usePatients, useSelectedSession, useSimSuffix} from './shared'
import {useVisitWorkspace, visitKey} from './visitContext'

interface Choice { selected: boolean; required: boolean; variantCode: VariantCode }
/** patientId 是 PATIENT 的不透明字串（VARCHAR2(20 BYTE)），不套數字 ID 規則。 */
const validPatientId = (value: string) => {
  const trimmed = value.trim()
  return trimmed.length > 0 && new TextEncoder().encode(trimmed).length <= 20 && !/[\u0000-\u001f]/.test(trimmed)
}

export function VisitRegisterPage() {
  const {repository, basePath, mode} = useVisitWorkspace()
  const sim = useSimSuffix()
  const client = useQueryClient()
  const {sessions, list, selected, select, paging, requested, lookup} = useSelectedSession()
  const {patients} = usePatients()
  const sessionId = selected?.sessionId ?? ''
  const allowed = !!selected && canRegisterVisit(selected)
  const definitions = useQuery({queryKey: visitKey(mode, 'definitions', sessionId), enabled: !!selected, queryFn: () => repository.listExamDefinitions(sessionId)})
  const [patientId, setPatientId] = useState('')
  const [occurrence, setOccurrence] = useState('1')
  const [mobility, setMobility] = useState('')
  const [choices, setChoices] = useState<Record<string, Choice>>({})
  const [confirming, setConfirming] = useState(false)
  const [created, setCreated] = useState<VisitDetail | null>(null)
  const normal = (definitions.data ?? []).filter(item => item.flowRole === 'NORMAL')
  const services = (definitions.data ?? []).filter(item => item.flowRole !== 'NORMAL')
  const choiceOf = (code: string): Choice => choices[code] ?? {selected: false, required: true, variantCode: 'UNKNOWN'}
  const update = (code: string, patch: Partial<Choice>) => setChoices(previous => ({...previous, [code]: {...choiceOf(code), ...patch}}))
  const requirements: ExamRequirementInput[] = normal.filter(item => choiceOf(item.examCode).selected).map(item => ({
    examCode: item.examCode, occurrenceNo: '1', variantCode: choiceOf(item.examCode).variantCode,
    required: choiceOf(item.examCode).required, earliestStartAt: null, latestEndAt: null,
  }))
  const register = useMutation({
    mutationFn: () => repository.createVisit(sessionId, {
      patientId: patientId.trim(), occurrenceNo: occurrence, releaseAt: null, dueAt: null,
      mobilityProfile: mobility.trim() || null, demandSourceRef: null, examRequirements: requirements,
    }),
    onSuccess: visit => {setCreated(visit); setConfirming(false); void client.invalidateQueries({queryKey: visitKey(mode)})},
  })
  const rosterAvailable = !!patients.data
  const patientName = patients.data?.find(item => item.patientId === patientId)?.patientName
  const ready = operable(mode, 'createVisit') && allowed && validPatientId(patientId) && requirements.length > 0 && /^[1-9][0-9]{0,8}$/.test(occurrence)
  function reset() {setCreated(null); setPatientId(''); setOccurrence('1'); setMobility(''); setChoices({}); register.reset()}

  return <>
    <div className="page-intro"><span className="eyebrow">{mode === 'demo' ? 'V2 DEMO' : 'V2 VISITS'}</span>
      <h1>{mode === 'demo' ? '受檢者登記（Demo）' : '受檢者登記'}</h1>
      <p>{mode === 'demo' ? '在模擬場次登記虛構受檢者與檢查需求；不會寫入資料庫。' : '登記受檢者與檢查需求；送出時由伺服器做最終驗證。'}</p></div>
    <ErrorMessage error={sessions.error}/>
    <SessionLookupNotice requested={requested} lookup={lookup}/>
    {(selected || list.length > 0) && <SessionPicker list={list} selected={selected} select={id => {select(id); reset()}} paging={paging}/>}
    {selected && !allowed && <SessionSummary session={selected}/>}
    {created ? <div className="v2-visit-card" role="status">
      <h2>登記成功{sim}</h2>
      <p>{patientName ?? created.patientId} 已登記，共 {created.tasks.length} 個檢查項目，狀態為「已登記」。{mode === 'demo' ? '資料只存在本頁記憶體。' : ''}</p>
      <div className="v2-visit-actions">
        <Button asChild><Link to={`${basePath}/visits/${encodeURIComponent(created.visitId)}?session=${created.sessionId}`}>查看檢查進度</Link></Button>
        <Button variant="outline" onClick={reset}>再登記一位</Button>
      </div>
    </div> : <form className="v2-visit-card" onSubmit={event => {event.preventDefault(); if (ready) setConfirming(true)}}>
      <fieldset disabled={!allowed || register.isPending}>
        <legend>{allowed ? '登記資料' : '此場次不可登記（DRAFT 或未就緒），表單已停用'}</legend>
        {rosterAvailable || patients.isPending
          ? <label className="v2-visit-field">受檢者
            <select value={patientId} onChange={event => {setPatientId(event.target.value); setConfirming(false)}} required>
              <option value="">{mode === 'demo' ? '請選擇虛構受檢者' : '請選擇受檢者'}</option>
              {(patients.data ?? []).map(item => <option key={item.patientId} value={item.patientId}>{item.patientId} {item.patientName}</option>)}
            </select>
          </label>
          : <label className="v2-visit-field">受檢者病歷號（名冊 API 尚未提供，請手動輸入）
            <input value={patientId} onChange={event => {setPatientId(event.target.value); setConfirming(false)}} maxLength={20} autoComplete="off"/>
          </label>}
        {patients.error ? <p className="v2-visit-hint">受檢者名冊無法取得，只能輸入病歷號；不顯示姓名。</p> : null}
        <label className="v2-visit-field">登記次序
          <input inputMode="numeric" value={occurrence} onChange={event => {setOccurrence(event.target.value); setConfirming(false)}} maxLength={9}/>
        </label>
        <label className="v2-visit-field">行動需求（選填，合法值待確認）
          <input value={mobility} onChange={event => {setMobility(event.target.value); setConfirming(false)}} maxLength={64}/>
        </label>
        <h3>檢查項目</h3>
        {definitions.isPending && selected && <p role="status">正在載入檢查項目…</p>}
        <ErrorMessage error={definitions.error}/>
        {definitions.data && !normal.length && <p role="status">此規則版本沒有可選的一般檢查項目。</p>}
        <ul className="v2-visit-list">{normal.map(item => {
          const choice = choiceOf(item.examCode)
          return <li key={item.examCode} className="v2-visit-exam">
            <label><input type="checkbox" checked={choice.selected} onChange={event => {update(item.examCode, {selected: event.target.checked}); setConfirming(false)}}/> {item.examName}</label>
            <label>必做<input type="checkbox" aria-label={`${item.examName} 必做`} checked={choice.required} disabled={!choice.selected} onChange={event => update(item.examCode, {required: event.target.checked})}/></label>
            <label>變體
              <select aria-label={`${item.examName} 變體`} value={choice.variantCode} disabled={!choice.selected} onChange={event => update(item.examCode, {variantCode: event.target.value as VariantCode})}>
                {VARIANT_CODES.map(code => <option key={code} value={code}>{variantText[code]}</option>)}
              </select>
            </label>
          </li>
        })}</ul>
        {services.length > 0 && <p className="v2-visit-hint">{mode === 'demo'
          ? `系統會自動加入：${services.map(item => `${item.examName}（${flowRoleText[item.flowRole] ?? item.flowRole}）`).join('、')}。此為暫定規則，尚未獲後端核定。`
          : `首站／末站服務（${services.map(item => item.examName).join('、')}）是否由伺服器自動補齊尚未核定，送出後以伺服器回應為準。`}</p>}
        <PendingNotice keys={['createVisit']}/>
        <Button type="submit" disabled={!ready}>下一步：確認登記內容</Button>
      </fieldset>
    </form>}
    {confirming && !created && <div className="v2-visit-card">
      <h2>確認登記內容</h2>
      <dl className="v2-visit-dl">
        <dt>場次</dt><dd>{selected?.sessionCode}</dd>
        <dt>受檢者</dt><dd>{patientId.trim()} {patientName ?? ''}</dd>
        <dt>登記次序</dt><dd>{occurrence}</dd>
        <dt>檢查項目</dt><dd>{requirements.map(item => {
          const name = normal.find(definition => definition.examCode === item.examCode)?.examName
          return `${name}（${item.required ? '必做' : '選做'}・${variantText[item.variantCode]}）`
        }).join('、')}</dd>
      </dl>
      <ErrorMessage error={register.error}/>
      <div className="v2-visit-actions">
        <Button onClick={() => register.mutate()} disabled={register.isPending}>{register.isPending ? '送出中…' : `確認登記${sim}`}</Button>
        <Button variant="outline" onClick={() => setConfirming(false)} disabled={register.isPending}>返回修改</Button>
      </div>
    </div>}
  </>
}

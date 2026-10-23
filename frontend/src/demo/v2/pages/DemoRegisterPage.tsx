import {useState} from 'react'
import {useMutation, useQuery, useQueryClient} from '@tanstack/react-query'
import {Link} from 'react-router-dom'
import {canRegisterVisit} from '../../../api/v2/sessionGates'
import {Button} from '../../../components/ui/button'
import type {ExamRequirementInput, VariantCode, VisitDetail} from '../../../types/v2Visit'
import {demoKey, useDemoRepository} from '../demoContext'
import {flowRoleText, variantText} from '../labels'
import {ErrorMessage, SessionPicker, SessionSummary, useSelectedSession} from '../shared'

interface Choice { selected: boolean; required: boolean; variantCode: VariantCode }

export function DemoRegisterPage() {
  const repository = useDemoRepository()
  const client = useQueryClient()
  const {list, selected, select} = useSelectedSession()
  const sessionId = selected?.sessionId ?? ''
  const allowed = !!selected && canRegisterVisit(selected)
  const patients = useQuery({queryKey: demoKey('patients'), queryFn: () => repository.listPatients()})
  const definitions = useQuery({queryKey: demoKey('definitions', sessionId), enabled: !!selected, queryFn: () => repository.listExamDefinitions(sessionId)})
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
    examCode: item.examCode, occurrenceNo: 1, variantCode: choiceOf(item.examCode).variantCode,
    required: choiceOf(item.examCode).required, earliestStartAt: null, latestEndAt: null,
  }))
  const register = useMutation({
    mutationFn: () => repository.createVisit(sessionId, {
      patientId, occurrenceNo: Number(occurrence), releaseAt: null, dueAt: null,
      mobilityProfile: mobility || null, demandSourceRef: null, examRequirements: requirements,
    }),
    onSuccess: visit => {setCreated(visit); setConfirming(false); void client.invalidateQueries({queryKey: demoKey()})},
  })
  const patientName = patients.data?.find(item => item.patientId === patientId)?.patientName
  const ready = allowed && !!patientId && requirements.length > 0 && /^[1-9][0-9]{0,8}$/.test(occurrence)
  function reset() {setCreated(null); setPatientId(''); setOccurrence('1'); setMobility(''); setChoices({}); register.reset()}

  return <>
    <div className="page-intro"><span className="eyebrow">V2 DEMO</span><h1>受檢者登記（Demo）</h1>
      <p>在模擬場次登記虛構受檢者與檢查需求；不會寫入資料庫。</p></div>
    {selected && <>
      <SessionPicker list={list} selected={selected} select={id => {select(id); reset()}}/>
      {!allowed && <SessionSummary session={selected}/>}
    </>}
    {created ? <div className="v2-demo-card" role="status">
      <h2>登記成功（模擬）</h2>
      <p>{created.patientName ?? created.patientId} 已登記，共 {created.tasks.length} 個檢查項目，狀態為「已登記」。資料只存在本頁記憶體。</p>
      <div className="v2-demo-actions">
        <Button asChild><Link to={`/demo/v2/visits/${created.visitId}?session=${created.sessionId}`}>查看檢查進度</Link></Button>
        <Button variant="outline" onClick={reset}>再登記一位</Button>
      </div>
    </div> : <form className="v2-demo-card" onSubmit={event => {event.preventDefault(); if (ready) setConfirming(true)}}>
      <fieldset disabled={!allowed || register.isPending}>
        <legend>{allowed ? '登記資料' : '此場次不可登記（DRAFT 或未就緒），表單已停用'}</legend>
        <label className="v2-demo-field">受檢者
          <select value={patientId} onChange={event => {setPatientId(event.target.value); setConfirming(false)}} required>
            <option value="">請選擇虛構受檢者</option>
            {(patients.data ?? []).map(item => <option key={item.patientId} value={item.patientId}>{item.patientId} {item.patientName}</option>)}
          </select>
        </label>
        <label className="v2-demo-field">登記次序
          <input inputMode="numeric" value={occurrence} onChange={event => {setOccurrence(event.target.value); setConfirming(false)}} maxLength={9}/>
        </label>
        <label className="v2-demo-field">行動需求（選填，合法值待確認）
          <input value={mobility} onChange={event => {setMobility(event.target.value); setConfirming(false)}} maxLength={64}/>
        </label>
        <h3>檢查項目</h3>
        <ul className="v2-demo-list">{normal.map(item => {
          const choice = choiceOf(item.examCode)
          return <li key={item.examCode} className="v2-demo-exam">
            <label><input type="checkbox" checked={choice.selected} onChange={event => {update(item.examCode, {selected: event.target.checked}); setConfirming(false)}}/> {item.examName}</label>
            <label>必做<input type="checkbox" aria-label={`${item.examName} 必做`} checked={choice.required} disabled={!choice.selected} onChange={event => update(item.examCode, {required: event.target.checked})}/></label>
            <label>變體
              <select aria-label={`${item.examName} 變體`} value={choice.variantCode} disabled={!choice.selected} onChange={event => update(item.examCode, {variantCode: event.target.value as VariantCode})}>
                {(Object.keys(variantText) as VariantCode[]).map(code => <option key={code} value={code}>{variantText[code]}</option>)}
              </select>
            </label>
          </li>
        })}</ul>
        <p className="v2-demo-hint">系統會自動加入：{services.map(item => `${item.examName}（${flowRoleText[item.flowRole]}）`).join('、')}。此為暫定規則，尚未獲後端核定。</p>
        <Button type="submit" disabled={!ready}>下一步：確認登記內容</Button>
      </fieldset>
    </form>}
    {confirming && !created && <div className="v2-demo-card">
      <h2>確認登記內容</h2>
      <dl className="v2-demo-dl">
        <dt>場次</dt><dd>{selected?.sessionCode}</dd>
        <dt>受檢者</dt><dd>{patientId} {patientName}</dd>
        <dt>登記次序</dt><dd>{occurrence}</dd>
        <dt>檢查項目</dt><dd>{requirements.map(item => {
          const name = normal.find(definition => definition.examCode === item.examCode)?.examName
          return `${name}（${item.required ? '必做' : '選做'}・${variantText[item.variantCode]}）`
        }).join('、')}</dd>
      </dl>
      <ErrorMessage error={register.error}/>
      <div className="v2-demo-actions">
        <Button onClick={() => register.mutate()} disabled={register.isPending}>確認登記（模擬）</Button>
        <Button variant="outline" onClick={() => setConfirming(false)}>返回修改</Button>
      </div>
    </div>}
  </>
}

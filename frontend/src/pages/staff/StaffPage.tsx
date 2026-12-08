
import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { CheckCircle2, ScanLine, UserRound, MapPin, ShieldCheck } from 'lucide-react'
import { checkStation, completeExam } from '../../api/staffApi'
import { usePatient, queryKeys } from '../../hooks/queries'
import type { CheckResponse } from '../../types/api'
import { Button } from '../../components/ui/button'
import { Input } from '../../components/ui/input'
import { Card, CardHeader, CardTitle, CardContent } from '../../components/ui/card'
import { Badge } from '../../components/ui/badge'
import { QrScannerInput } from '../../components/QrScanner'
import { Feedback } from '../../components/Feedback'
import { integratedCommandError, useIntegratedRole } from '../integrated/integratedRole'
import { PlanStoreStation } from '../integrated/PlanStoreStation'

const steps = [
  {title: '辨識受檢者', detail: '掃描 QR 或輸入病歷號', icon: UserRound},
  {title: '判斷站點', detail: '確認檢查資格與前置條件', icon: MapPin},
  {title: '確認完成', detail: '完成檢查並同步進度', icon: ShieldCheck},
]

function demoPatientHint(ids: string[]) {
  return ids.length > 10 ? ids[0] + '～' + ids[ids.length - 1] + '（共 ' + ids.length + ' 位）' : ids.join('、')
}

export function StaffPage() {
  const demo = useIntegratedRole()
  const [patientInput, setPatientInput] = useState('P001')
  const [patientId, setPatientId] = useState('P001')
  const [stationId, setStationId] = useState(demo ? '' : 'S002')
  const [confirmation, setConfirmation] = useState<{reply: CheckResponse; version: string | null; patientId: string; stationId: string} | null>(null)
  const [success, setSuccess] = useState('')
  const patient = usePatient(patientId, !demo)
  const client = useQueryClient()
  const currentVersion = demo?.view.status === 'ACTIVE' ? demo.view.planVersion : null
  const data = demo ? demo.view.patients.find(row => row.patientId === patientId) : patient.data
  const patientError = demo ? (patientId && !data ? new Error('找不到這位受檢者，請確認病歷號。') : null) : patient.error
  const result = !demo || (currentVersion && currentVersion === confirmation?.version) ? confirmation?.reply : null

  const check = useMutation({
    // 整合模式一律使用站點作業的開始／完成；確認碼流程只保留給未啟用整合的系統模式。
    mutationFn: ({patientId, stationId}: {patientId: string; stationId: string; version: string | null}) =>
      checkStation({patientId, stationId}),
    onSuccess: (reply, request) => setConfirmation({reply, ...request}),
    onError: () => demo?.refresh(),
  })
  const complete = useMutation({
    mutationFn: (code: string) => completeExam(code),
    onSuccess: async data => {
      setSuccess(data.message)
      setConfirmation(null)
      if (!demo) await Promise.all([
        client.invalidateQueries({queryKey: queryKeys.patients}), client.invalidateQueries({queryKey: queryKeys.admin}),
      ])
    },
    onSettled: () => demo?.refresh(),
  })
  const currentStep = success ? 3 : result?.allowed ? 2 : data ? 1 : 0
  const station = demo?.view.stations.find(item => item.id === stationId.trim())
  const busy = check.isPending || complete.isPending
  const commandError = check.error || complete.error

  function reset() {setConfirmation(null); setSuccess(''); check.reset(); complete.reset()}
  function selectPatient(value: string) {reset(); setPatientInput(value); setPatientId(value)}
  function selectStation(value: string) {reset(); setStationId(value)}

  return <>
    <div className="page-intro">
      <span className="eyebrow">STAFF WORKSPACE</span>
      <h1>工作人員作業</h1>
      <p>辨識受檢者與站點，確認資格後完成檢查。</p>
    </div>
    <div className="steps" aria-label="操作流程">{steps.map(({title, detail, icon: Icon}, index) =>
      <div className="step" key={title} data-state={index < currentStep ? 'done' : index === currentStep ? 'current' : undefined}
        aria-current={index === currentStep ? 'step' : undefined}>
        <span className="step-number"><Icon/></span>
        <div><strong><span className="step-index">0{index + 1}</span>{title}</strong><small>{detail}</small></div>
      </div>)}
    </div>
    <div className="staff-grid">
      <Card>
        <CardHeader><div className="card-heading">
          <span className="card-icon"><UserRound/></span>
          <div><CardTitle>受檢者辨識</CardTitle><p>確認身分，開始這次檢查</p></div>
        </div></CardHeader>
        <CardContent className="space-y-4">
          <form onSubmit={event => {event.preventDefault(); selectPatient(patientInput.trim().toUpperCase())}}>
            <label htmlFor="patient-id">病歷號</label>
            <div className="input-row">
              <Input id="patient-id" value={patientInput} disabled={busy} required placeholder="例如 P001"
                onChange={event => {reset(); setPatientId(''); setPatientInput(event.target.value)}}/>
              <Button disabled={busy || !patientInput.trim()}>查詢</Button>
            </div>
          </form>
          <QrScannerInput label="受檢者" disabled={busy} onScan={selectPatient}/>
          <Feedback loading={!demo && !!patientId && patient.isPending} error={patientError}
            retry={demo ? undefined : () => void patient.refetch()}/>
          {data && <div className="patient-identity">
            <div className="avatar">{data.patientName.slice(-1)}</div>
            <div><strong>{data.patientName}</strong><p>{data.patientId} · 已完成 {data.completedCount} / {data.totalCount} 項</p></div>
          </div>}
          <p className="hint">{demo ? '今日受檢者：' + demoPatientHint(demo.view.patients.map(person => person.patientId)) : '病歷號範例：P001、P002'}</p>
        </CardContent>
      </Card>
      <Card>
        <CardHeader><div className="card-heading">
          <span className="card-icon blue"><MapPin/></span>
          <div><CardTitle>檢查站點</CardTitle><p>選定站點，確認是否可以進行</p></div>
        </div></CardHeader>
        <CardContent className="space-y-4">
          <label htmlFor="station-id">站點代碼</label>
          <Input id="station-id" value={stationId} disabled={busy} placeholder="例如 S002"
            list={demo ? 'today-stations' : undefined} onChange={event => selectStation(event.target.value.toUpperCase())}/>
          <QrScannerInput label="站點" disabled={busy} onScan={selectStation}/>
          {demo ? <>
            <datalist id="today-stations">{demo.view.stations.map(station =>
              <option key={station.id} value={station.id}>{station.name}</option>)}</datalist>
            {station && <p className="station-chip"><MapPin aria-hidden="true"/>{station.name}</p>}
            {/* V2.2: one sign-in, one flow — start and complete always go through the plan store (P2／P3). */}
            {demo.planStore ? <PlanStoreStation view={demo.view} planStore={demo.planStore} refresh={demo.refresh}
              stationId={stationId.trim()} highlight={patientId}/>
              : <p className="hint" role="status">正在讀取今日健檢場次…</p>}
          </> : <p className="hint">S001 抽血 · S002 X光 · S003 心電圖<br/>S004 超音波 · S005 醫師總評</p>}
          {!demo && <Button className="w-full" disabled={busy || !data || !patientId || !stationId.trim()}
            onClick={() => {reset(); check.mutate({patientId, stationId: stationId.trim(), version: currentVersion})}}>
            <ScanLine/>{check.isPending ? '資格判斷中…' : '判斷是否可進行檢查'}
          </Button>}
        </CardContent>
      </Card>
    </div>
    <Feedback error={demo ? integratedCommandError(commandError) : commandError}/>
    {result && <Card className="result-card">
      <CardHeader><CardTitle className="flex items-center gap-3">
        <Badge variant={result.allowed ? 'default' : 'destructive'}>{result.allowed ? '允許檢查' : '暫不可檢查'}</Badge>
        {result.examName ?? '資格判斷結果'}
      </CardTitle></CardHeader>
      <CardContent className="space-y-4">
        <p role="status">{result.message}</p>
        {result.allowed && result.code1 && <>
          <p className="hint">確認碼 code1</p><code className="token">{result.code1}</code>
          <Button disabled={busy} onClick={() => {if(result.code1) complete.mutate(result.code1)}}>
            <CheckCircle2/>{complete.isPending ? '更新中…' : '確定完成此站點'}
          </Button>
        </>}
        {result.remainingExams.length > 0 && <p className="hint">其他待完成：{result.remainingExams.map(exam => exam.examName).join('、')}</p>}
      </CardContent>
    </Card>}
    {success && <div className="feedback success" role="status">
      <CheckCircle2/><span>{demo ? success : success + '，可繼續判斷下一站。'}</span>
    </div>}
  </>
}

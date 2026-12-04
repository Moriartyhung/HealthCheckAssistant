import {useEffect, useId, useRef, useState} from 'react'
import {BarChart3, Download, FolderOpen, Play, Save} from 'lucide-react'
import {Button} from '../../components/ui/button'
import {Card, CardContent} from '../../components/ui/card'
import type {AnalyticsJob, AnalyticsMode, AnalyticsReport, SchedulerAnalyticsApi} from '../../api/v2SchedulerAnalyticsApi'
import {SchedulerDemoError, strategyLabels} from '../../api/v2SchedulerDemoApi'
import type {SchedulerStrategy} from '../../api/v2SchedulerDemoApi'
import {SchedulerAnalyticsResults} from './SchedulerAnalyticsResults'
import {analyticsTimeLabels} from './schedulerAnalyticsTime'
import type {AnalyticsTimeUnit} from './schedulerAnalyticsTime'
import {analyticsCsv, downloadAnalyticsFile} from './schedulerAnalyticsExport'
import './schedulerAnalytics.css'

export const analyticsModeLabels: Record<AnalyticsMode, string> = {COLD: '冷啟動', WARM: '暖啟動'}
type Catalog = Awaited<ReturnType<SchedulerAnalyticsApi['catalog']>>

function phaseName(activity: string | null) {
  if (!activity) return '準備比較'
  if (activity === 'GENERAL_DISPATCH' || activity === 'BASELINE') return '一般派工'
  return strategyLabels[activity as SchedulerStrategy] ?? '正在執行比較'
}

function AnalyticsProgress({job}: {job: AnalyticsJob | null}) {
  const solver = job?.status === 'RUNNING' && job.activity !== null
  const label = job?.status === 'COMPLETED' ? '比較完成' : job?.status === 'FAILED' ? '比較失敗'
    : job ? phaseName(job.activity) : '正在送出工作'
  return <div className="analytics-progress" data-status={job?.status ?? 'QUEUED'}>
    <div className="analytics-progress-label" role="status">
      <strong>{label}</strong>
      {job && <span>已完成 {job.completedCount} / {job.totalCount}</span>}
    </div>
    {job && <progress className="analytics-batch-progress" aria-label="批次比較進度" value={job.completedCount} max={job.totalCount}/>}
    {job?.report?.elapsedSec != null && <p className="hint">實際完成時間 {job.report.elapsedSec.toFixed(1)} 秒</p>}
    {solver && <div className="analytics-phase">
      <progress aria-label="目前求解階段" className="analytics-phase-progress"/>
      <span>本階段已經過 {Math.floor(job.elapsedSec)} 秒{job.solverBudgetSec === null ? '' : ` · 預算 ${job.solverBudgetSec} 秒`}</span>
    </div>}
  </div>
}

export function SchedulerAnalyticsPanel({api, expire}: {
  api: SchedulerAnalyticsApi
  expire: (error: SchedulerDemoError) => void
}) {
  const heading = useId()
  const [opened, setOpened] = useState(false)
  return <section className="scheduler-analytics" aria-labelledby={heading}>
    <Card className="analytics-controls-card">
      <CardContent>
        <div className="analytics-section-head">
          <div className="analytics-section-title">
            <span className="analytics-title-icon" aria-hidden="true"><BarChart3 size={22}/></span>
            <div>
              <h2 id={heading}>最佳化成效分析</h2>
              <p className="hint">用同一組受檢資料與排程限制，比較一般派工與四種 CP-SAT 策略。</p>
            </div>
          </div>
          {!opened && <Button variant="outline" onClick={() => setOpened(true)}>開啟成效分析</Button>}
        </div>
        {opened && <AnalyticsWorkspace api={api} expire={expire}/>}
      </CardContent>
    </Card>
  </section>
}

function AnalyticsWorkspace({api, expire}: {api: SchedulerAnalyticsApi; expire: (error: SchedulerDemoError) => void}) {
  const [catalog, setCatalog] = useState<Catalog | null>(null)
  const [catalogError, setCatalogError] = useState<string | null>(null)
  const [reload, setReload] = useState(0)
  const [scenarioId, setScenarioId] = useState('')
  const [mode, setMode] = useState<AnalyticsMode>('WARM')
  const [savedId, setSavedId] = useState('')
  const [unit, setUnit] = useState<AnalyticsTimeUnit>('minutes')
  const [customBudget, setCustomBudget] = useState('')
  const [saveNotice, setSaveNotice] = useState<string | null>(null)
  const [report, setReport] = useState<AnalyticsReport | null>(null)
  const [recordLabel, setRecordLabel] = useState<string | null>(null)
  const [working, setWorking] = useState<'run' | 'load' | 'save' | null>(null)
  const [job, setJob] = useState<AnalyticsJob | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [exportingExcel, setExportingExcel] = useState(false)
  const [excelError, setExcelError] = useState(false)
  const current = useRef<AbortController | null>(null)

  useEffect(() => {
    const controller = new AbortController()
    void api.catalog(controller.signal).then(next => {
      if (controller.signal.aborted) return
      setCatalog(next)
      setScenarioId(next.scenarios[0]?.id ?? '')
      setSavedId(next.saved[0]?.id ?? '')
    }).catch(problem => {
      if (controller.signal.aborted) return
      if (problem instanceof SchedulerDemoError && problem.status === 401) expire(problem)
      else setCatalogError(problem instanceof SchedulerDemoError ? problem.message : '無法載入分析情境。')
    })
    return () => controller.abort()
  }, [api, expire, reload])

  useEffect(() => () => current.current?.abort(), [])

  const scenario = catalog?.scenarios.find(item => item.id === scenarioId)
  const savedRecord = catalog?.saved.find(item => item.id === savedId)
  const displayedScenario = catalog?.scenarios.find(item => item.id === report?.scenarioId)

  const effectiveBudget = customBudget ? Number(customBudget) : scenario?.solverBudgetSec
  const activeReportJob = job?.status === 'COMPLETED' && job.report === report ? job : null

  async function exportExcel() {
    if (!report || exportingExcel) return
    setExportingExcel(true)
    setExcelError(false)
    try {
      const {downloadSchedulingAnalyticsExcel} = await import('./schedulerAnalyticsExcel')
      await downloadSchedulingAnalyticsExcel(report, displayedScenario?.visitCount, recordLabel ?? undefined)
    } catch {
      setExcelError(true)
    } finally {
      setExportingExcel(false)
    }
  }

  async function saveReport() {
    if (!activeReportJob || current.current) return
    const controller = new AbortController()
    current.current = controller
    setWorking('save')
    setError(null)
    setSaveNotice(null)
    try {
      const saved = await api.save(activeReportJob.id, controller.signal)
      if (controller.signal.aborted) return
      setCatalog(existing => existing && ({...existing, saved: [saved, ...existing.saved.filter(item => item.id !== saved.id)]}))
      setSavedId(saved.id)
      setSaveNotice('已保存，可於先前實測紀錄重新載入。')
    } catch (problem) {
      if (controller.signal.aborted) return
      if (problem instanceof SchedulerDemoError && problem.status === 401) expire(problem)
      else setError(problem instanceof SchedulerDemoError ? problem.message : '無法保存實驗紀錄。')
    } finally {
      current.current = null
      if (!controller.signal.aborted) setWorking(null)
    }
  }

  async function request(type: 'run' | 'load') {
    if (current.current || (type === 'run' ? !scenario : !savedRecord)) return
    const controller = new AbortController()
    current.current = controller
    const {signal} = controller
    setWorking(type)
    setError(null)
    setSaveNotice(null)
    if (type === 'run') setJob(null)
    try {
      if (type === 'load' && savedRecord) {
        const saved = await api.load(savedRecord, signal)
        if (signal.aborted) return
        setReport(saved)
        setRecordLabel(savedRecord.label)
        setScenarioId(saved.scenarioId)
        setMode(saved.mode)
        setCustomBudget('')
        setJob(null)
      } else if (scenario) {
        const completed = await api.run(scenario.id, mode, signal, snapshot => {
          if (!signal.aborted) setJob(snapshot)
        }, customBudget ? Number(customBudget) : undefined)
        if (signal.aborted) return
        if (completed.report) {
          setReport(completed.report)
          setRecordLabel(null)
        }
        if (completed.status === 'FAILED') {
          setError(`比較工作未完成${completed.errorCode ? `（${completed.errorCode}）` : ''}。請重新執行。`)
        }
      }
    } catch (problem) {
      if (signal.aborted) return
      if (problem instanceof SchedulerDemoError && problem.status === 401) expire(problem)
      else setError(problem instanceof SchedulerDemoError ? problem.message : '無法完成分析操作。')
    } finally {
      current.current = null
      if (!signal.aborted) setWorking(null)
    }
  }

  if (catalogError) return <div className="analytics-catalog-error">
    <p className="v2-error" role="alert">{catalogError}</p>
    <Button variant="outline" onClick={() => {setCatalogError(null); setReload(value => value + 1)}}>重新載入分析情境</Button>
  </div>
  if (!catalog) return <p className="hint analytics-catalog-wait" role="status">正在載入分析情境與實測紀錄…</p>

  return <div className="analytics-workspace">
    <div className="analytics-controls">
      <div className="analytics-live-controls">
        <div className="analytics-control-fields">
          <label>受檢者規模
            <select disabled={working !== null} value={scenarioId} onChange={event => {setScenarioId(event.target.value); setCustomBudget('')}}>
              {!catalog.scenarios.length && <option value="">無可用情境</option>}
              {catalog.scenarios.map(item => <option key={item.id} value={item.id}>{item.visitCount} 人</option>)}
            </select>
          </label>
          <label>求解方式
            <select disabled={working !== null} value={mode} onChange={event => setMode(event.target.value as AnalyticsMode)}>
              {Object.entries(analyticsModeLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
            </select>
          </label>
        </div>
        <label>每種策略求解預算
          <select value={customBudget} disabled={!scenario || working !== null} onChange={event => setCustomBudget(event.target.value)}>
            <option value="">沿用規模預設{scenario ? `（${scenario.solverBudgetSec} 秒）` : ''}</option>
            {(scenario?.allowedSolverBudgetsSec ?? []).map(budget => <option key={budget} value={budget}>{budget} 秒</option>)}
          </select>
        </label>
        <div className="analytics-control-action">
          <Button disabled={!scenario || working !== null} onClick={() => void request('run')}><Play size={16} aria-hidden="true"/>執行即時比較</Button>
          {effectiveBudget !== undefined && <span className="hint">四種策略合計預算 {effectiveBudget * 4} 秒</span>}
        </div>
      </div>
      <div className="analytics-saved-controls">
        <label>先前實測紀錄
          <select disabled={working !== null || !catalog.saved.length} value={savedId} onChange={event => setSavedId(event.target.value)}>
            {!catalog.saved.length && <option value="">尚無已保存的紀錄</option>}
            {catalog.saved.map(item => <option key={item.id} value={item.id}>{item.label}</option>)}
          </select>
        </label>
        <Button variant="outline" disabled={!savedRecord || working !== null} onClick={() => void request('load')}><FolderOpen size={16} aria-hidden="true"/>載入實測結果</Button>
      </div>
    </div>
    {(working === 'run' || job) && <AnalyticsProgress job={job}/>}
    {working === 'load' && <p className="hint" role="status">正在載入實測結果…</p>}
    {error && <p className="v2-error" role="alert">{error}</p>}
    <div className="analytics-result-controls">
      <label>分析時間單位
        <select value={unit} onChange={event => setUnit(event.target.value as AnalyticsTimeUnit)}>
          {Object.entries(analyticsTimeLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select>
      </label>
      {report && <div className="analytics-file-actions">
        {activeReportJob && <Button variant="outline" disabled={working !== null || saveNotice !== null}
          onClick={() => void saveReport()}><Save size={16} aria-hidden="true"/>保存實驗結果</Button>}
        <Button variant="outline" onClick={() => downloadAnalyticsFile(`${report.scenarioId}-${report.mode}.csv`,
          analyticsCsv(report), 'text/csv;charset=utf-8')}><Download size={16} aria-hidden="true"/>匯出 CSV</Button>
        <Button variant="outline" onClick={() => downloadAnalyticsFile(`${report.scenarioId}-${report.mode}.json`,
          JSON.stringify(report, null, 2), 'application/json;charset=utf-8')}><Download size={16} aria-hidden="true"/>匯出 JSON</Button>
        <Button variant="outline" disabled={exportingExcel} onClick={() => void exportExcel()}>
          <Download size={16} aria-hidden="true"/>{exportingExcel ? '正在產生 Excel…' : '匯出 Excel'}
        </Button>
      </div>}
    </div>
    {saveNotice && <p className="hint" role="status">{saveNotice}</p>}
    {excelError && <p className="v2-error" role="alert">無法匯出 Excel 報表。請再試一次。</p>}
    {report && <SchedulerAnalyticsResults key={`${report.source}:${report.recordedAt}:${recordLabel}`}
      report={report} visitCount={displayedScenario?.visitCount} recordLabel={recordLabel} unit={unit}/>}
  </div>
}

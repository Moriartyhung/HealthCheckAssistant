import {useEffect, useRef, useState} from 'react'
import {SchedulerDemoError, strategyLabels} from '../../api/v2SchedulerDemoApi'
import type {createSchedulerDemoApi, SchedulerStrategy} from '../../api/v2SchedulerDemoApi'
import type {DynamicNext, DynamicResult, DynamicScenario} from '../../api/v2SchedulerDynamicDemoApi'
import {Button} from '../../components/ui/button'
import {Card, CardContent} from '../../components/ui/card'
import {DynamicDemoResult, NextStation, dynamicOutcome} from './V2SchedulerDynamicResult'

type Api = ReturnType<typeof createSchedulerDemoApi>['dynamic']
type Props = {api: Api; strategies: SchedulerStrategy[]; expire: (error: SchedulerDemoError) => void}
type Work = 'baseline' | 'submit' | 'poll'
type Review = Awaited<ReturnType<Api['run']>>['review']

function errorMessage(error: unknown) {
  if (!(error instanceof SchedulerDemoError)) return '動態排程操作失敗。'
  if (error.status === 403 && error.operation === 'submit') return '提交遭拒（403）。CSRF token 可能已失效，或帳號沒有提交權限。確認連線後可手動重新提交。'
  if (error.status === 404) return '找不到情境或工作，工作可能已到期。請重新載入動態情境。'
  if (error.status === 409) return '快照版本已變更（STALE_SNAPSHOT）。請重新載入動態情境。'
  if (error.status === 429) return '排程服務正忙（429 SCHEDULER_BUSY）。請稍後手動重新提交。'
  return error.message
}

export function V2SchedulerDynamicDemo(props: Props) {
  const [opened, setOpened] = useState(false)
  return <section aria-labelledby="scheduler-dynamic-title" className="scheduler-dynamic">
    <Card className="scheduler-card">
      <CardContent>
        <div className="scheduler-section-heading">
          <h2 id="scheduler-dynamic-title">動態重排</h2>
          <Button variant="outline" aria-expanded={opened} aria-controls="scheduler-dynamic-controls" onClick={() => setOpened(value => !value)}>
            {opened ? '收合動態重排' : '開啟動態重排'}
          </Button>
        </div>
        <p className="hint">模擬資料／尚未發布</p>
      </CardContent>
    </Card>
    <div id="scheduler-dynamic-controls">{opened && <DynamicControls {...props}/>}</div>
  </section>
}

function DynamicControls({api, strategies, expire}: Props) {
  const [catalog, setCatalog] = useState<DynamicScenario[] | null>(null)
  const [catalogError, setCatalogError] = useState<unknown>(null)
  const [revision, setRevision] = useState(0)
  const [scenarioId, setScenarioId] = useState('')
  const [stepId, setStepId] = useState('')
  const [visitAlias, setVisitAlias] = useState('')
  const [strategy, setStrategy] = useState<SchedulerStrategy | ''>(strategies[0] ?? '')
  const [work, setWork] = useState<Work | null>(null)
  const [baseline, setBaseline] = useState<DynamicNext | null>(null)
  const [result, setResult] = useState<DynamicResult | null>(null)
  const [review, setReview] = useState<Review | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [refreshRequired, setRefreshRequired] = useState(false)
  const active = useRef<AbortController | null>(null)
  const activeReview = useRef<AbortController | null>(null)

  useEffect(() => {
    const controller = new AbortController()
    void api.catalog(controller.signal).then(scenarios => {
      if (controller.signal.aborted) return
      setCatalog(scenarios)
      setScenarioId(scenarios[0]?.id ?? '')
      setStepId(scenarios[0]?.steps[0]?.id ?? '')
      setVisitAlias(scenarios[0]?.steps[0]?.visitAliases[0] ?? '')
    }).catch((failure: unknown) => {
      if (controller.signal.aborted) return
      if (failure instanceof SchedulerDemoError && failure.status === 401) expire(failure)
      else setCatalogError(failure)
    })
    return () => controller.abort()
  }, [api, expire, revision])
  useEffect(() => () => active.current?.abort(), [])
  useEffect(() => {
    if (!review) return
    const controller = new AbortController()
    activeReview.current = controller
    let timer: number
    const check = async () => {
      try {
        const reply = await review(AbortSignal.any([controller.signal, AbortSignal.timeout(5000)]))
        if (controller.signal.aborted) return
        setResult(reply)
        if (reply.outcome === 'CANDIDATE_READY') timer = window.setTimeout(check, 5000)
        else {
          setReview(null)
          setBaseline(null)
          if (reply.outcome === 'STALE_SNAPSHOT') setRefreshRequired(true)
        }
      } catch (failure) {
        if (controller.signal.aborted) return
        setReview(null)
        setResult(null)
        setBaseline(null)
        if (failure instanceof SchedulerDemoError && failure.status === 401) expire(failure)
        else {
          setError(`無法重新確認候選有效性。 ${errorMessage(failure)}`)
          if (failure instanceof SchedulerDemoError && [404, 409].includes(failure.status)) setRefreshRequired(true)
        }
      }
    }
    timer = window.setTimeout(check, 5000)
    return () => {
      controller.abort()
      window.clearTimeout(timer)
      if (activeReview.current === controller) activeReview.current = null
    }
  }, [review, expire])

  const scenario = catalog?.find(item => item.id === scenarioId)
  const step = scenario?.steps.find(item => item.id === stepId)
  const ready = step?.visitAliases.includes(visitAlias) && !refreshRequired

  function clearSelection() {
    active.current?.abort()
    active.current = null
    activeReview.current?.abort()
    setReview(null)
    setBaseline(null)
    setResult(null)
    setWork(null)
    setError(null)
  }

  function reload() {
    clearSelection()
    setRefreshRequired(false)
    setCatalog(null)
    setCatalogError(null)
    setRevision(value => value + 1)
  }

  async function run(mode: 'baseline' | 'submit') {
    if (!ready || !scenario || !step || active.current || (mode === 'submit' && !strategy)) return
    const controller = new AbortController()
    active.current = controller
    setWork(mode)
    setError(null)
    if (mode === 'submit') {
      activeReview.current?.abort()
      setReview(null)
      setResult(null)
    } else setBaseline(null)
    const timeout = window.setTimeout(() => controller.abort('timeout'), 35_000)
    try {
      if (mode === 'baseline') {
        const response = await api.baseline(scenario.id, step, visitAlias, controller.signal)
        if (!controller.signal.aborted) {
          setBaseline(response.next)
          if (response.next.status === 'STALE_SNAPSHOT') {
            activeReview.current?.abort()
            setReview(null)
            setResult(null)
            setRefreshRequired(true)
          }
        }
      } else if (strategy) {
        const {result: response, review: verify} = await api.run(scenario.id, step, visitAlias, strategy, controller.signal, status => {
          if (!controller.signal.aborted && status === 'RUNNING') setWork('poll')
        })
        if (!controller.signal.aborted) {
          setResult(response)
          setBaseline(null)
          if (response.outcome === 'CANDIDATE_READY') setReview(() => verify)
          if (response.outcome === 'STALE_SNAPSHOT') {
            setRefreshRequired(true)
          }
        }
      }
    } catch (failure) {
      if (controller.signal.aborted && controller.signal.reason !== 'timeout') return
      if (failure instanceof SchedulerDemoError && failure.status === 401) expire(failure)
      else if (active.current === controller) {
        setError(controller.signal.aborted ? '等待服務回應逾時。可重新載入情境；伺服器工作可能仍在執行。' : errorMessage(failure))
        if (failure instanceof SchedulerDemoError && [404, 409].includes(failure.status)) {
          activeReview.current?.abort()
          setReview(null)
          setBaseline(null)
          setResult(null)
          setRefreshRequired(true)
        }
      }
    } finally {
      window.clearTimeout(timeout)
      if (active.current === controller) {
        active.current = null
        setWork(null)
      }
    }
  }

  const baselineNext = baseline ?? result?.baselineNext
  return <>
    <Card className="scheduler-card">
      <CardContent>
        <h3>合成情境與事件</h3>
        {catalogError !== null ? <p className="v2-error" role="alert">{errorMessage(catalogError)}</p>
          : catalog === null ? <p role="status">載入動態情境…</p> : <>
            <div className="scheduler-selects">
              <label>動態合成情境<select value={scenarioId} disabled={!catalog.length} onChange={event => {
                clearSelection()
                const selected = catalog.find(item => item.id === event.target.value)
                setScenarioId(event.target.value)
                setStepId(selected?.steps[0]?.id ?? '')
                setVisitAlias(selected?.steps[0]?.visitAliases[0] ?? '')
              }}>
                {catalog.map(item => <option key={item.id} value={item.id}>{item.label}</option>)}
              </select></label>
              <label>現場事件步驟<select value={stepId} disabled={!scenario?.steps.length} onChange={event => {
                clearSelection()
                setStepId(event.target.value)
                const aliases = scenario?.steps.find(item => item.id === event.target.value)?.visitAliases ?? []
                setVisitAlias(aliases.includes(visitAlias) ? visitAlias : aliases[0] ?? '')
              }}>
                {scenario?.steps.map(item => <option key={item.id} value={item.id}>{item.label}</option>)}
              </select></label>
              <label>Visit alias<select value={visitAlias} disabled={!step?.visitAliases.length} onChange={event => {
                clearSelection()
                setVisitAlias(event.target.value)
              }}>
                {step?.visitAliases.map(alias => <option key={alias} value={alias}>{alias}</option>)}
              </select></label>
              <label>動態最佳化策略<select value={strategy} disabled={!strategies.length} onChange={event => {
                clearSelection()
                setStrategy(strategies.find(item => item === event.target.value) ?? '')
              }}>
                {strategies.map(item => <option key={item} value={item}>{strategyLabels[item]}</option>)}
              </select></label>
            </div>
            {step && <dl className="scheduler-details scheduler-dynamic-context">
              <div><dt>重排時點</dt><dd>{step.replanAtSec} 秒</dd></div>
              <div><dt>場次起點</dt><dd>{step.epochAt}（{step.timezoneRegion}）</dd></div>
              <div><dt>基準版本</dt><dd>{step.baselineRunId} / {step.baselineRevision}</dd></div>
              <div><dt>觀測／政策版本</dt><dd>{step.observationRevision} / {step.policyRevision}</dd></div>
            </dl>}
            <div className="scheduler-actions">
              <Button variant="outline" disabled={!ready || work !== null} onClick={() => void run('baseline')}>查看基準下一站</Button>
              <Button disabled={!ready || !strategy || work !== null} onClick={() => void run('submit')}>執行動態重排</Button>
            </div>
          </>}
        {(catalog !== null || catalogError !== null) && <Button className="scheduler-dynamic-reload" variant="outline" onClick={reload}>重新載入動態情境</Button>}
        {work !== null && <p className="scheduler-status" role="status">
          {work === 'baseline' ? '正在讀取基準下一站…' : work === 'submit' ? '等待工作受理…' : '工作執行中，等待求解與 Java 驗算…'}
        </p>}
        {error !== null && <p className="v2-error" role="alert">{error}</p>}
        {refreshRequired && <p role="status">請重新載入動態情境後再執行。</p>}
      </CardContent>
    </Card>
    {baselineNext && <NextStation title="基準計畫下一站" next={baselineNext}/>}
    {result && (result.outcome === 'CANDIDATE_READY' && result.comparison && result.candidateNext && step
      ? <DynamicDemoResult result={result} comparison={result.comparison} candidate={result.candidateNext} horizon={step.horizonSec}/>
      : <Card className="scheduler-card"><CardContent>
        <h3>動態重排結果</h3>
        <p role="status">{dynamicOutcome(result.outcome)}（{result.outcome}）</p>
        {result.solverStatus && <p>求解狀態 {result.solverStatus} · Java 驗算 {result.javaValidation}</p>}
        {result.terminationReason && <p>結束原因 {result.terminationReason}</p>}
        {result.capacityConflict && <p>固定占用衝突 {result.capacityConflict.checkpointId} · {result.capacityConflict.startSec}–{result.capacityConflict.endSec} 秒</p>}
      </CardContent></Card>)}
  </>
}

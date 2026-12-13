import {useEffect, useId, useState} from 'react'
import {FlaskConical} from 'lucide-react'
import {Button} from '../../components/ui/button'
import {Card, CardContent} from '../../components/ui/card'
import {Table, TableBody, TableCell, TableHead, TableHeader, TableRow} from '../../components/ui/table'

/** V2.3 research evidence shown on the analysis page. The data file is generated from the raw experiment records
 * (scheduler-v23/experiments/summarize.py --json); nothing here is computed or edited by hand. */
export interface V23ResearchSummary {
  generatedAt: string
  environment: string
  lowerBounds: {fixture: string; visits: number; makespanLowerBoundSec: number; bestMakespanSec: number | null; gapPercent: number | null}[]
  initial100: {strategy: string; label: string; baseline: number; v22: Triple | null; v23: Triple | null; v23Bound: string | null; v23Status: string}[]
  dynamic: {size: string; scenario: string; label: string; makespanSec: number; totalWaitingSec: number; maxWaitingSec: number
    tardyVisits: number; replans: number; appliedReplans: number; nextStationChanged: number; solveSecTotal: number}[]
  conclusions: string[]
}
type Triple = {best: number; median: number; worst: number}

const minutes = (sec: number) => `${(sec / 60).toFixed(1)} 分`
const triple = (t: Triple | null, unit: (n: number) => string) =>
  t === null ? '—' : `${unit(t.best)}／${unit(t.median)}／${unit(t.worst)}`

export function isSummary(value: unknown): value is V23ResearchSummary {
  if (typeof value !== 'object' || value === null) return false
  const v = value as Record<string, unknown>
  return typeof v.generatedAt === 'string' && Array.isArray(v.lowerBounds) && Array.isArray(v.initial100)
    && Array.isArray(v.dynamic) && Array.isArray(v.conclusions)
}

export function V23ResearchPanel({source = '/v23-research-summary.json'}: {source?: string}) {
  const heading = useId()
  const [open, setOpen] = useState(false)
  return <section className="scheduler-analytics v23-research" aria-labelledby={heading}>
    <Card className="analytics-controls-card">
      <CardContent>
        <div className="analytics-section-head">
          <div className="analytics-section-title">
            <span className="analytics-title-icon" aria-hidden="true"><FlaskConical size={22}/></span>
            <div>
              <h2 id={heading}>V2.3 排程核心研究成果</h2>
              <p className="hint">理論下界、V2.2 與 V2.3 的固定預算比較，以及動態重排模擬結果。</p>
            </div>
          </div>
          {!open && <Button variant="outline" onClick={() => setOpen(true)}>顯示 V2.3 研究成果</Button>}
        </div>
        {open && <V23ResearchContent source={source}/>}
      </CardContent>
    </Card>
  </section>
}

function V23ResearchContent({source}: {source: string}) {
  const [data, setData] = useState<V23ResearchSummary | null>(null)
  const [error, setError] = useState(false)
  useEffect(() => {
    let alive = true
    fetch(source).then(r => r.ok ? r.json() : Promise.reject(new Error(String(r.status))))
      .then(json => { if (alive) { if (isSummary(json)) setData(json); else setError(true) } })
      .catch(() => { if (alive) setError(true) })
    return () => { alive = false }
  }, [source])
  if (error) return <p className="hint">尚未產生研究摘要。</p>
  if (!data) return <p role="status">正在載入研究摘要…</p>
  const unitFor = (strategy: string) => strategy === 'MIN_TOTAL_WAITING_TIME' || strategy === 'MIN_TOTAL_TARDINESS'
    ? (n: number) => n.toLocaleString('zh-TW') + ' 秒' : minutes
  return <div className="v23-research-body" aria-label="V2.3 研究摘要內容">
    <p className="hint">{data.environment}；產生時間 {data.generatedAt}。初排表為雲端研究紀錄，通過 Python 檢查；Windows 產品路徑的 Java 驗算結果見最終驗收報告。</p>
    <ul>{data.conclusions.map(c => <li key={c}>{c}</li>)}</ul>
    <h3>場次完工時間：理論下界與最佳可行解</h3>
    <Table aria-label="理論下界">
      <TableHeader><TableRow><TableHead>情境</TableHead><TableHead>人數</TableHead><TableHead>已證明下界</TableHead>
        <TableHead>V2.3 最佳可行解</TableHead><TableHead>距下界</TableHead></TableRow></TableHeader>
      <TableBody>{data.lowerBounds.map(r => <TableRow key={r.fixture}>
        <TableCell>{r.fixture}</TableCell><TableCell>{r.visits}</TableCell><TableCell>{minutes(r.makespanLowerBoundSec)}</TableCell>
        <TableCell>{r.bestMakespanSec === null ? '—' : minutes(r.bestMakespanSec)}</TableCell>
        <TableCell>{r.gapPercent === null ? '—' : r.gapPercent === 0 ? '已證明最佳' : `${r.gapPercent.toFixed(1)}%`}</TableCell>
      </TableRow>)}</TableBody>
    </Table>
    <h3>100 人初排（90 秒，三次：最佳／中位／最差）</h3>
    <Table aria-label="100 人初排比較">
      <TableHeader><TableRow><TableHead>策略</TableHead><TableHead>一般派工</TableHead><TableHead>V2.2</TableHead>
        <TableHead>V2.3</TableHead><TableHead>V2.3 下界</TableHead><TableHead>V2.3 狀態</TableHead></TableRow></TableHeader>
      <TableBody>{data.initial100.map(r => <TableRow key={r.strategy}>
        <TableCell>{r.label}</TableCell><TableCell>{unitFor(r.strategy)(r.baseline)}</TableCell>
        <TableCell>{triple(r.v22, unitFor(r.strategy))}</TableCell><TableCell>{triple(r.v23, unitFor(r.strategy))}</TableCell>
        <TableCell>{r.v23Bound ?? '—'}</TableCell><TableCell>{r.v23Status}</TableCell>
      </TableRow>)}</TableBody>
    </Table>
    <h3>動態重排（合成事件模擬，同一初始排程與事件序列）</h3>
    <Table aria-label="動態重排比較">
      <TableHeader><TableRow><TableHead>情境</TableHead><TableHead>方法</TableHead><TableHead>完工</TableHead>
        <TableHead>總等待</TableHead><TableHead>最長等待</TableHead><TableHead>逾期人數</TableHead><TableHead>重排（套用）</TableHead>
        <TableHead>下一站變更</TableHead><TableHead>累積運算</TableHead></TableRow></TableHeader>
      <TableBody>{data.dynamic.map(r => <TableRow key={`${r.size}-${r.scenario}-${r.label}`}>
        <TableCell>{Number(r.size)} 人／{r.scenario}</TableCell><TableCell>{r.label}</TableCell>
        <TableCell>{minutes(r.makespanSec)}</TableCell><TableCell>{r.totalWaitingSec.toLocaleString('zh-TW')} 秒</TableCell>
        <TableCell>{minutes(r.maxWaitingSec)}</TableCell><TableCell>{r.tardyVisits}</TableCell>
        <TableCell>{r.replans}（{r.appliedReplans}）</TableCell><TableCell>{r.nextStationChanged}</TableCell>
        <TableCell>{r.solveSecTotal.toFixed(1)} 秒</TableCell>
      </TableRow>)}</TableBody>
    </Table>
  </div>
}

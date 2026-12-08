import './jobProgress.css'

/**
 * 共用的工作進度條。只顯示後端回報的事實：階段、目前處理的項目、已完成數與已經過時間。
 * 後端同時提供完成數與總數時顯示確定進度；否則使用不定進度動畫，不捏造百分比或剩餘時間。
 */
export function JobProgress({title, stage, detail, done, total, elapsedMs, label}: {
  title: string
  stage: string
  detail?: string | null
  done?: number | null
  total?: number | null
  elapsedMs?: number | null
  /** 進度條的無障礙名稱；預設為 title。 */
  label?: string
}) {
  const determinate = typeof done === 'number' && typeof total === 'number' && total > 0
  const percent = determinate ? Math.min(100, (done / total) * 100) : null
  return <section className="job-progress" aria-label={label ?? title} aria-live="polite">
    <p className="job-progress-title">{title}</p>
    <div className={`job-progress-track${determinate ? '' : ' is-indeterminate'}`} role="progressbar"
      aria-label={label ?? title} aria-valuemin={determinate ? 0 : undefined} aria-valuemax={determinate ? total : undefined}
      aria-valuenow={determinate ? done : undefined}>
      <div className="job-progress-fill" style={percent === null ? undefined : {width: `${percent}%`}}/>
    </div>
    <p>目前階段：{stage}{detail ? `：${detail}` : ''}</p>
    {determinate && <p>已完成策略：{done} / {total}</p>}
    {typeof elapsedMs === 'number' && <p className="hint">已經過時間：{Math.floor(elapsedMs / 1000)} 秒 · 無法預估剩餘時間</p>}
  </section>
}

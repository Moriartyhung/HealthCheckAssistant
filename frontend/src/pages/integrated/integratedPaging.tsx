import { useState } from 'react'
import { Button } from '../../components/ui/button'

/** Client-side paging for the synthetic cohort lists, so 100 visits do not render as one long list. */
export function usePaged<T>(rows: T[], size: number) {
  const [requested, setPage] = useState(0)
  const pages = Math.max(1, Math.ceil(rows.length / size))
  const page = Math.min(requested, pages - 1)
  return {page, pages, setPage, rows: rows.slice(page * size, page * size + size), total: rows.length}
}

export function Pager({page, pages, total, setPage, label}: {
  page: number; pages: number; total: number; setPage: (page: number) => void; label: string
}) {
  if (pages <= 1) return null
  return <nav className="integrated-pager" aria-label={label + '分頁'}>
    <Button type="button" variant="outline" disabled={page === 0} onClick={() => setPage(page - 1)}>上一頁</Button>
    <span>第 {page + 1} / {pages} 頁 · 共 {total} 筆</span>
    <Button type="button" variant="outline" disabled={page + 1 >= pages} onClick={() => setPage(page + 1)}>下一頁</Button>
  </nav>
}

const solverLabels: Record<string, string> = {
  OPTIMAL: 'OPTIMAL（已證明最佳）',
  FEASIBLE: 'FEASIBLE（可行解，未證明最佳）',
  INFEASIBLE: 'INFEASIBLE（無可行解）',
  UNKNOWN: 'UNKNOWN（時間內未取得可用解）',
}

export function solverLabel(status: string | null) {
  return status ? solverLabels[status] ?? status : '—'
}

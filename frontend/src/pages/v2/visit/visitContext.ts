import {createContext, useContext} from 'react'
import type {VisitRepository} from '../../../api/v2/visitRepository'

/**
 * 受檢者作業頁面的執行環境。
 * - mode='demo'：資料來自記憶體 Demo Repository，按鈕與訊息加註「（模擬）」。
 * - mode='official'：資料來自正式 HTTP Repository；尚未有後端 API 的功能會顯示「API 尚未提供」，不會改用 Demo 資料。
 */
export interface VisitWorkspace { repository: VisitRepository; basePath: string; mode: 'demo' | 'official' }

export const VisitWorkspaceContext = createContext<VisitWorkspace | null>(null)

export function useVisitWorkspace(): VisitWorkspace {
  const value = useContext(VisitWorkspaceContext)
  if (!value) throw new Error('VisitWorkspace is not provided')
  return value
}

/** TanStack Query key：依模式分開，Demo 與正式資料絕不共用快取。 */
export const visitKey = (mode: VisitWorkspace['mode'], ...parts: string[]) => ['v2-visit', mode, ...parts]

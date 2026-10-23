import {createContext, useContext} from 'react'
import type {VisitRepository} from '../../api/v2/visitRepository'

export const DemoRepositoryContext = createContext<VisitRepository | null>(null)

export function useDemoRepository(): VisitRepository {
  const repository = useContext(DemoRepositoryContext)
  if (!repository) throw new Error('V2 Demo repository is not provided')
  return repository
}

/** Demo 專用的 TanStack Query key 前綴；與正式頁面的快取完全分開。 */
export const demoKey = (...parts: string[]) => ['demo-v2', ...parts]

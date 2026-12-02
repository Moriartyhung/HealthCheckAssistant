
import {useEffect, useState} from 'react'
import type {FormEvent} from 'react'
import {QueryClient, QueryClientProvider, useQuery} from '@tanstack/react-query'
import {Outlet} from 'react-router-dom'
import {createSchedulerDemoApi} from '../../api/v2SchedulerDemoApi'
import type {IntegratedDemoApi, IntegratedDemoStatus} from '../../api/v2SchedulerIntegratedDemoApi'
import type {IntegratedRoleContext} from './integratedRole'
import {Feedback} from '../../components/Feedback'
import {Button} from '../../components/ui/button'
import {Card, CardContent} from '../../components/ui/card'
import {Input} from '../../components/ui/input'
import {SchedulingProgress} from './SchedulingProgress'
import './integratedDemo.css'

const statusTone: Record<IntegratedDemoStatus, 'idle' | 'busy' | 'ok' | 'error'> = {
  NEW:'idle', INITIAL_RUNNING:'busy', INITIAL_FAILED:'error', INITIAL_READY:'idle',
  ACTIVE:'ok', REPLANNING:'busy', REPLAN_FAILED:'error', COMPLETE:'ok',
}

const statusLabel: Record<IntegratedDemoStatus, string> = {
  NEW:'待產生初始排程',
  INITIAL_RUNNING:'正在產生初始排程',
  INITIAL_FAILED:'初始排程失敗',
  INITIAL_READY:'初始排程已驗算，等待套用',
  ACTIVE:'展示排程已套用',
  REPLANNING:'正在重排，暫停下一站指引。',
  REPLAN_FAILED:'重排失敗，暫停下一站指引。',
  COMPLETE:'所有展示檢查已完成',
}

export default function IntegratedDemoWorkspace() {
  const [connection, setConnection] = useState<{api: IntegratedDemoApi; queryClient: QueryClient} | null>(null)
  const [error, setError] = useState<Error | null>(null)
  useEffect(() => {
    const disconnect = () => setConnection(null)
    window.addEventListener('pagehide', disconnect)
    return () => window.removeEventListener('pagehide', disconnect)
  }, [])

  function connect(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const account = String(fields.get('account') ?? '').trim()
    const password = String(fields.get('password') ?? '')
    event.currentTarget.reset()
    if (!account || account.includes(':') || !password) {
      setError(new Error('請輸入本機展示帳號與密碼。'))
      return
    }
    try {
      const api = createSchedulerDemoApi(account, password).integrated
      setConnection({api, queryClient:new QueryClient({defaultOptions:{queries:{retry:false, gcTime:0}}})})
      setError(null)
    } catch (failure) {
      setError(failure instanceof Error ? failure : new Error('無法連線至本機展示服務。'))
    }
  }

  return <section aria-label="三角色排程展示" className="space-y-5">
    <div className="integrated-demo-bar">
      <p className="hint">本機合成場次 · SYNTHETIC / NOT_PUBLISHED</p>
      {connection && <Button variant="outline" onClick={() => setConnection(null)}>斷開展示連線</Button>}
    </div>
    {connection ? <QueryClientProvider client={connection.queryClient}>
      <ConnectedWorkspace api={connection.api}/>
    </QueryClientProvider> : <Card><CardContent className="space-y-3">
      <h1>連線至本機合成展示</h1>
      <form autoComplete="off" onSubmit={connect} className="space-y-3">
        <label className="block">測試帳號<Input name="account" autoComplete="off" maxLength={64} required/></label>
        <label className="block">測試密碼<Input name="password" type="password" autoComplete="off" required/></label>
        <Button>連線至展示服務</Button>
      </form>
      <Feedback error={error}/>
    </CardContent></Card>}
  </section>
}

function ConnectedWorkspace({api}: {api: IntegratedDemoApi}) {
  const query = useQuery({queryKey:['integrated-scheduler-demo'], queryFn:({signal}) => api.view(signal), refetchInterval:1_000})
  const refresh = async () => { await query.refetch() }
  const view = query.isError ? undefined : query.data

  return <>
    <Feedback error={query.error} loading={query.isPending} retry={() => void refresh()}/>
    {view && <>
      <div className="integrated-plan-status" data-tone={statusTone[view.status]}>
        <p role="status">{statusLabel[view.status]} {view.errorCode && <code>{view.errorCode}</code>}</p>
        <p>目前排程版本 <code>{view.planVersion ?? '尚未套用'}</code></p>
      </div>
      <SchedulingProgress progress={view.progress}/>
      <Outlet context={{api, view, refresh, fetching:query.isFetching, fetchedAt:query.dataUpdatedAt} satisfies IntegratedRoleContext}/>
    </>}
  </>
}

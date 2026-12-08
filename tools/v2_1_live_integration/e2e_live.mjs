// V2.1 E: three-client integration against one live local synthetic backend (no Oracle).
// It calls exactly the paths the three clients use: the Web paths (Origin http://127.0.0.1:5173), the Android paths
// (X-HC-Demo-Client, no Origin) and P1–P6. Credentials come from the environment and are never printed or written.
import {writeFileSync} from 'node:fs'
import {randomUUID} from 'node:crypto'

const BASE = process.env.HC_BASE ?? 'http://127.0.0.1:8080'
const COHORT = Number(process.env.HC_COHORT ?? '10')
const OUT = process.env.HC_OUT ?? '.'
const env = name => { const v = process.env[name]; if (!v) throw new Error('missing ' + name); return v }
const READ = 'Basic ' + Buffer.from(env('HC_READ_USER') + ':' + env('HC_READ_PASS')).toString('base64')
const WRITE = 'Basic ' + Buffer.from(env('HC_WRITE_USER') + ':' + env('HC_WRITE_PASS')).toString('base64')
const PATIENT_PASS = env('HC_PATIENT_PASS')
const patientAuth = (id, pass = PATIENT_PASS) => 'Basic ' + Buffer.from(id + ':' + pass).toString('base64')
const ORIGIN = 'http://127.0.0.1:5173'
const DEMO = '/api/v2/scheduler-demo'
const pid = n => 'P' + String(n).padStart(3, '0')

const results = []
const timings = {}
const progress = []
const solverStatus = {}
function check(step, ok, detail) {
  results.push({step, ok: !!ok, detail})
  console.log(`${ok ? 'PASS' : 'FAIL'} [${step}] ${detail}`)
}
const sleep = ms => new Promise(r => setTimeout(r, ms))

async function call(method, path, {auth, headers = {}, mobile = false, origin = false} = {}) {
  const h = {Accept: 'application/json', ...headers}
  if (auth) h.Authorization = auth
  if (mobile) h['X-HC-Demo-Client'] = 'android-synthetic'
  if (origin) h.Origin = ORIGIN
  const res = await fetch(BASE + path, {method, headers: h})
  const text = await res.text()
  let body = null
  try { body = text ? JSON.parse(text) : null } catch { body = null }
  return {status: res.status, body, headers: res.headers}
}
const cookieOf = (res, name) => (res.headers.getSetCookie?.() ?? []).map(c => c.split(';')[0]).find(c => c.startsWith(name + '='))

// Web admin commands: scheduler-demo CSRF (cookie + header) and the local Web Origin.
async function webPost(path, extra = {}) {
  const csrf = await call('GET', DEMO + '/csrf', {auth: READ})
  const cookie = cookieOf(csrf, 'HC_V2_SCHEDULER_CSRF') ?? (csrf.headers.getSetCookie?.() ?? []).map(c => c.split(';')[0])[0]
  return call('POST', DEMO + path, {auth: READ, origin: true,
    headers: {'X-HC-SCHEDULER-CSRF': csrf.body?.token, ...(cookie ? {Cookie: cookie} : {}), ...extra}})
}
// P2／P3／P5／P6: write account, plan-store CSRF (cookie + header).
async function planPost(path, headers) {
  const csrf = await call('GET', '/api/v2/plan-store/csrf', {auth: WRITE})
  const cookie = cookieOf(csrf, 'HC_V2_PLANSTORE_CSRF')
  return call('POST', path, {auth: WRITE, headers: {'X-HC-V2-CSRF': csrf.body?.token, Cookie: cookie, ...headers}})
}
const view = async () => (await call('GET', DEMO + '/integrated', {auth: READ})).body
const p1 = async sid => (await call('GET', `/api/v2/sessions/${sid}/plan-state`, {auth: READ})).body
const command = (sid, taskId, action, state, key = randomUUID()) => planPost(`/api/v2/sessions/${sid}/tasks/${taskId}/${action}`,
  {'Idempotency-Key': key, 'X-HC-State-Rev': String(state.revision), 'X-HC-Plan-Version': state.active.version})

async function waitFor(label, predicate, timeoutMs) {
  const start = Date.now()
  let last = null
  while (Date.now() - start < timeoutMs) {
    last = await view()
    if (last?.progress) {
      const key = `${last.progress.kind}/${last.progress.phase}`
      if (!progress.some(p => p.key === key)) progress.push({key, elapsedMs: last.progress.elapsedMs, solver: last.progress.solverStatus, java: last.progress.javaValidation, outcome: last.progress.outcome, errorCode: last.errorCode})
    }
    if (predicate(last)) return {view: last, ms: Date.now() - start}
    await sleep(250)
  }
  throw new Error(`${label}: timed out, last status ${last?.status} ${last?.errorCode ?? ''}`)
}

async function main() {
  const v0 = await view()
  const sid = v0?.sessionId
  check('0 後端', v0?.dataClass === 'SYNTHETIC' && /^[1-9][0-9]{0,18}$/.test(sid ?? ''), `狀態 ${v0?.status}、場次 ${sid}、${v0?.patients?.length} 位、${v0?.totalCount} 項`)
  check('0 規模', v0?.patients?.length === COHORT, `受檢者 ${v0?.patients?.length}，預期 ${COHORT}`)

  // 1. Admin: initial plan, Java verification, apply.
  const t0 = Date.now()
  const initial = await webPost('/integrated/initial')
  check('1 初排送出（Web）', initial.status === 200 || initial.status === 202, `HTTP ${initial.status}`)
  const ready = await waitFor('初排', v => v?.status === 'INITIAL_READY' || v?.status === 'INITIAL_FAILED', 600_000)
  timings.initialSolveMs = Date.now() - t0
  check('1 初排驗算', ready.view.status === 'INITIAL_READY' && ready.view.javaValidation === 'PASSED',
    `${ready.view.status}，Solver ${ready.view.solverStatus}、Java ${ready.view.javaValidation}，${(timings.initialSolveMs / 1000).toFixed(1)} 秒`)
  const applied = await webPost('/integrated/apply', {'X-HC-Demo-Plan-Version': ready.view.candidateVersion})
  const v1 = await view()
  check('1 初排套用', applied.status === 200 && v1.status === 'ACTIVE' && v1.planVersion === ready.view.candidateVersion, `版本 ${v1.planVersion}`)
  const plan1 = await p1(sid)
  const originalSlot = new Map(plan1.active.slots.map(s => [s.taskId, s]))
  check('1 P1 一致', plan1.active.version === v1.planVersion, `P1 版本 ${plan1.active.version}、revision ${plan1.revision}`)

  // 2. Patients log in with their own accounts on the Web path and the App path.
  const meWeb = await call('GET', DEMO + '/integrated/me', {auth: patientAuth('P001')})
  const meApp = await call('GET', DEMO + '/integrated/mobile/me', {auth: patientAuth('P001'), mobile: true})
  check('2 P001 Web 登入', meWeb.status === 200 && meWeb.body.patientId === 'P001', `HTTP ${meWeb.status}，下一站 ${meWeb.body?.next?.stationName}`)
  check('2 P001 App 登入', meApp.status === 200 && meApp.body.patientId === 'P001', `HTTP ${meApp.status}`)
  check('2 Web 與 App 同一份資料', meWeb.body?.planVersion === meApp.body?.planVersion && meWeb.body?.next?.taskId === meApp.body?.next?.taskId,
    `版本 ${meWeb.body?.planVersion}／${meApp.body?.planVersion}，下一項 ${meWeb.body?.next?.taskId}／${meApp.body?.next?.taskId}`)
  let logins = 0
  for (let n = 1; n <= COHORT; n++) {
    const r = await call('GET', DEMO + '/integrated/mobile/me', {auth: patientAuth(pid(n)), mobile: true})
    if (r.status === 200 && r.body.patientId === pid(n)) logins++
  }
  check('2 全部帳號', logins === COHORT, `${logins}／${COHORT} 位受檢者以自己的帳號登入，各自只拿到自己的資料`)

  // 3–4. Staff: P2 start (P001 and P002), protections, P3 complete.
  const p002 = (await call('GET', DEMO + '/integrated/mobile/me', {auth: patientAuth('P002'), mobile: true})).body
  const a = meWeb.body.next.taskId, b = p002.next.taskId
  let s = await p1(sid)
  const startA = await command(sid, a, 'start', s)
  s = await p1(sid)
  const startB = await command(sid, b, 'start', s)
  s = await p1(sid)
  check('3 P2 開始（工作人員）', startA.status === 200 && startB.status === 200 && s.inProgress.length === 2,
    `P001 ${a}、P002 ${b}：HTTP ${startA.status}／${startB.status}，進行中 ${s.inProgress.length} 項，revision ${s.revision}`)
  const notNext = (await p1(sid)).active.slots.find(x => x.taskId !== a && x.taskId !== b && !s.inProgress.some(i => i.taskId === x.taskId)
    && meWeb.body.exams.some(e => e.taskId === x.taskId))
  if (notNext) {
    const r = await command(sid, notNext.taskId, 'start', s)
    check('3 不是下一項不能開始', r.status === 409, `HTTP ${r.status} ${r.body?.code}`)
  }
  // V2.1 F1: by default the later-ending task is completed first (the reverse of the planned end order), the case that
  // made the deferred replan fail before F1. HC_COMPLETION_ORDER=planned completes in planned end order instead.
  const endOf = id => originalSlot.get(id)?.endSec ?? 0
  const outOfOrder = (process.env.HC_COMPLETION_ORDER ?? 'reverse') !== 'planned'
  const [first, second] = (endOf(a) <= endOf(b)) !== outOfOrder ? [a, b] : [b, a]
  check('4 完成順序', true, `先完成 ${first}（計畫結束 ${endOf(first)} 秒），再完成 ${second}（${endOf(second)} 秒）${outOfOrder ? '：刻意與計畫結束順序相反' : ''}`)
  const stale = await command(sid, first, 'complete', {...s, revision: s.revision - 1})
  check('3 過期 revision', stale.status === 409 && stale.body?.code === 'STALE_PLAN', `HTTP ${stale.status} ${stale.body?.code}`)
  const key = randomUUID()
  const doneA = await command(sid, first, 'complete', s, key)
  const sAfterA = await p1(sid)
  const replay = await command(sid, first, 'complete', s, key)
  const again = await command(sid, first, 'complete', sAfterA)
  check('4 P3 完成（工作人員）', doneA.status === 200 && doneA.body.outcome === 'APPLIED', `HTTP ${doneA.status} ${doneA.body?.outcome}`)
  check('4 重複送出', replay.body?.outcome === 'REPLAYED' && again.status === 409 && again.body?.code === 'ALREADY_COMPLETED',
    `同一冪等鍵 ${replay.status} ${replay.body?.outcome}；新鍵 ${again.status} ${again.body?.code}`)
  const wip = await planPost(`/api/v2/sessions/${sid}/replans`, {'X-HC-State-Rev': String(sAfterA.revision)})
  check('8 進行中時 P5 被拒', wip.status === 409 && wip.body?.code === 'WORK_IN_PROGRESS', `已有完成紀錄、另一項進行中：HTTP ${wip.status} ${wip.body?.code}`)
  const vHold = await view()
  check('8 有檢查進行中時重排延後', sAfterA.replanPending === true && vHold.planVersion === v1.planVersion && vHold.status === 'ACTIVE',
    `replanPending ${sAfterA.replanPending}，版本仍為 ${vHold.planVersion}`)

  // 5. Completing the last task in progress triggers the automatic replan (server-side, with Java verification).
  const tr = Date.now()
  const doneB = await command(sid, second, 'complete', sAfterA)
  check('4 P3 完成第二項', doneB.status === 200, `HTTP ${doneB.status}`)
  check('4 模擬時間不倒退', doneB.body?.actualSec >= doneA.body?.actualSec,
    `模擬完成時間（合成，非臨床量測）${doneA.body?.actualSec} → ${doneB.body?.actualSec} 秒`)
  const replanned = await waitFor('自動重排', v => (v.status === 'ACTIVE' && v.planVersion !== v1.planVersion) || v.status === 'REPLAN_FAILED', 600_000)
  timings.autoReplanMs = Date.now() - tr
  solverStatus.initial = ready.view.solverStatus
  solverStatus.autoReplan = replanned.view.solverStatus
  check('5 自動重排', replanned.view.status === 'ACTIVE', `${replanned.view.status}（${replanned.view.errorCode ?? '—'}／${replanned.view.progress?.outcome ?? '—'}），新版本 ${replanned.view.planVersion}，${(timings.autoReplanMs / 1000).toFixed(1)} 秒`)
  const plan2 = await p1(sid)
  const keptDone = plan2.completed.every(e => e.plannedSlot && originalSlot.get(e.taskId)?.startSec === e.plannedSlot.startSec
    && originalSlot.get(e.taskId)?.offeringId === e.plannedSlot.offeringId)
  check('8 已完成時段保留', plan2.completed.length === 2 && keptDone, `已完成 ${plan2.completed.length} 項，計畫時段與原排程相同：${keptDone}`)
  const recorded = new Map(plan2.completed.map(e => [e.taskId, JSON.stringify(e)]))

  // 5b. V2.1 F1: three more visits work concurrently on the new plan and finish interleaved (middle, latest, earliest
  // planned end); the deferred replan must still be solved, verified and activated.
  const trio = []
  for (const n of [3, 4, 5]) {
    const me = (await call('GET', DEMO + '/integrated/mobile/me', {auth: patientAuth(pid(n)), mobile: true})).body
    if (me?.next?.taskId) trio.push({patient: pid(n), taskId: me.next.taskId, endSec: me.next.endSec})
  }
  let s3 = plan2
  let startedTrio = 0
  for (const t of trio) {
    const r = await command(sid, t.taskId, 'start', s3)
    if (r.status === 200) startedTrio++
    s3 = await p1(sid)
  }
  check('3b 三位受檢者同時檢查', trio.length === 3 && startedTrio === 3 && s3.inProgress.length === 3,
    `${trio.map(t => t.patient + ' ' + t.taskId).join('、')}：開始 ${startedTrio}／3，進行中 ${s3.inProgress.length} 項`)
  trio.sort((x, y) => x.endSec - y.endSec)
  const interleaved = trio.length === 3 ? [trio[1], trio[2], trio[0]] : trio
  const times = []
  let allDone = true
  for (const t of interleaved) {
    const r = await command(sid, t.taskId, 'complete', s3)
    allDone &&= r.status === 200
    times.push(r.body?.actualSec)
    s3 = await p1(sid)
  }
  const monotonic = times.every((t, i) => i === 0 || t >= times[i - 1])
  check('4b 交錯完成', allDone && monotonic, `完成順序 ${interleaved.map(t => t.taskId + '（計畫結束 ' + t.endSec + '）').join(' → ')}；模擬時間 ${times.join(' → ')}`)
  const tr2 = Date.now()
  const replanned2 = await waitFor('交錯完成後自動重排', v => (v.status === 'ACTIVE' && v.planVersion !== plan2.active.version) || v.status === 'REPLAN_FAILED', 600_000)
  timings.interleavedReplanMs = Date.now() - tr2
  solverStatus.interleavedReplan = replanned2.view.solverStatus
  check('5b 交錯完成後自動重排', replanned2.view.status === 'ACTIVE' && replanned2.view.javaValidation === 'PASSED',
    `${replanned2.view.status}（${replanned2.view.errorCode ?? '—'}），Solver ${replanned2.view.solverStatus}、Java ${replanned2.view.javaValidation}，${(timings.interleavedReplanMs / 1000).toFixed(1)} 秒`)
  const plan2b = await p1(sid)
  const untouched = [...recorded].every(([id, row]) => JSON.stringify(plan2b.completed.find(e => e.taskId === id)) === row)
  check('8b 既有完成紀錄不變', plan2b.completed.length === 5 && untouched, `已完成 ${plan2b.completed.length} 項；先前 2 筆的開始／完成時間與計畫時段不變：${untouched}`)
  const plan2Revision = plan2b.revision

  // 6. Admin: P5 candidate (watch the U2 progress while the server solves), then P6.
  const tc = Date.now()
  const pending = planPost(`/api/v2/sessions/${sid}/replans`, {'X-HC-State-Rev': String(plan2Revision)})
  let sawCandidate = false
  for (let i = 0; i < 400; i++) {
    const v = await view()
    if (v.progress?.kind === 'CANDIDATE') {
      sawCandidate = true
      const k = `CANDIDATE/${v.progress.phase}`
      if (!progress.some(p => p.key === k)) progress.push({key: k, elapsedMs: v.progress.elapsedMs, solver: v.progress.solverStatus, java: v.progress.javaValidation})
    }
    if (await Promise.race([pending.then(() => true), sleep(250).then(() => false)])) break
  }
  const cand = await pending
  timings.candidateMs = Date.now() - tc
  solverStatus.candidate = cand.body?.solverStatus
  check('6 P5 候選', cand.status === 200 && cand.body.javaValidation === 'PASSED' && cand.body.publicationStatus === 'NOT_PUBLISHED',
    `HTTP ${cand.status} ${cand.body?.code ?? ''}，候選 ${cand.body?.candidateVersion}，Solver ${cand.body?.solverStatus}，${(timings.candidateMs / 1000).toFixed(1)} 秒`)
  check('9 候選求解進度', sawCandidate, `重排候選期間看到 U2 進度：${sawCandidate}`)
  if (cand.status === 200) {
    const candSlot = new Map(cand.body.slots.map(x => [x.taskId, x]))
    const kept = plan2b.completed.every(e => candSlot.get(e.taskId)?.startSec === e.plannedSlot.startSec)
    check('8 候選保留已完成時段', kept, `已完成項目在候選中的時段不變：${kept}`)
    const guidance = await view()
    check('6 候選不影響現行排程', guidance.planVersion === plan2b.active.version, `套用前版本仍為 ${guidance.planVersion}`)
    const act = await planPost(`/api/v2/sessions/${sid}/plans/${encodeURIComponent(cand.body.candidateVersion)}/activate`, {'X-HC-State-Rev': String(plan2Revision)})
    check('6 P6 套用', act.status === 200 && act.body.version === cand.body.candidateVersion, `HTTP ${act.status}，版本 ${act.body?.version}（前一版 ${act.body?.parentVersion}）`)
    const reuse = await planPost(`/api/v2/sessions/${sid}/plans/${encodeURIComponent(cand.body.candidateVersion)}/activate`, {'X-HC-State-Rev': String(plan2Revision)})
    check('6 重複套用被拒', reuse.status >= 400, `HTTP ${reuse.status} ${reuse.body?.code}`)
  }

  // 7. Every client path sees the same version and the same results.
  const vEnd = await view()
  const pEnd = await p1(sid)
  const webEnd = (await call('GET', DEMO + '/integrated/me', {auth: patientAuth('P001')})).body
  const appEnd = (await call('GET', DEMO + '/integrated/mobile/me', {auth: patientAuth('P001'), mobile: true})).body
  const station = vEnd.assignments[0]?.stationId ?? vEnd.stations[0].id
  const staffEnd = (await call('GET', `${DEMO}/integrated/mobile/stations/${station}`, {auth: READ, mobile: true})).body
  const versions = [vEnd.planVersion, pEnd.active?.version, webEnd.planVersion, appEnd.planVersion, staffEnd.planVersion]
  check('7 三端版本一致', new Set(versions).size === 1, `管理端／P1／受檢者 Web／受檢者 App／工作人員 App：${versions.join('、')}`)
  const p001 = vEnd.patients.find(x => x.patientId === 'P001')
  check('7 完成結果一致', p001.completedCount === 1 && webEnd.completedCount === 1 && appEnd.completedCount === 1 && vEnd.completedCount === 5,
    `P001 完成 ${p001.completedCount}／${webEnd.completedCount}／${appEnd.completedCount}，全場 ${vEnd.completedCount}`)

  // 10. Isolation.
  const iso = {
    overview: (await call('GET', DEMO + '/integrated', {auth: patientAuth('P001')})).status,
    other: (await call('GET', DEMO + '/integrated/mobile/patients/P002', {auth: patientAuth('P001'), mobile: true})).status,
    directory: (await call('GET', DEMO + '/integrated/mobile/directory', {auth: patientAuth('P001'), mobile: true})).status,
    station: (await call('GET', `${DEMO}/integrated/mobile/stations/${station}`, {auth: patientAuth('P001'), mobile: true})).status,
    planState: (await call('GET', `/api/v2/sessions/${sid}/plan-state`, {auth: patientAuth('P001')})).status,
    wrongPassword: (await call('GET', DEMO + '/integrated/me', {auth: patientAuth('P001', PATIENT_PASS + 'x')})).status,
    lowercase: (await call('GET', DEMO + '/integrated/me', {auth: patientAuth('p001')})).status,
    staffAsPatient: (await call('GET', DEMO + '/integrated/me', {auth: READ})).status,
    readerWrites: (await call('POST', `/api/v2/sessions/${sid}/replans`, {auth: READ, headers: {'X-HC-State-Rev': '0'}})).status,
  }
  const own = webEnd.exams.every(e => p001.exams.some(x => x.taskId === e.taskId)) && webEnd.exams.length === p001.totalCount
  check('10 資料隔離', iso.overview === 403 && iso.other === 403 && iso.directory === 403 && iso.station === 403
    && [401, 403].includes(iso.planState) && iso.wrongPassword === 401 && iso.lowercase === 401 && iso.staffAsPatient === 403
    && iso.readerWrites === 403 && own, JSON.stringify(iso) + `，P001 只含自己的 ${webEnd.exams.length} 項`)

  const finalRecorded = [...recorded].every(([id, row]) => JSON.stringify(pEnd.completed.find(e => e.taskId === id)) === row)
  check('8c 套用候選後完成紀錄不變', finalRecorded, `最早 2 筆完成紀錄在 P6 之後仍相同：${finalRecorded}`)
  check('11 求解狀態', Object.values(solverStatus).every(v => v === 'OPTIMAL' || v === 'FEASIBLE'),
    Object.entries(solverStatus).map(([k, v]) => `${k}=${v}`).join('，') + '（FEASIBLE 表示在時間上限內找到可行解，未證明最佳）')
  check('9 進度提示', progress.some(p => p.key.startsWith('INITIAL/')) && progress.some(p => p.key.startsWith('REPLAN/')),
    progress.map(p => p.key).join(' → '))
}

main().catch(e => check('ERROR', false, e.message)).finally(() => {
  const failed = results.filter(r => !r.ok).length
  writeFileSync(`${OUT}/e2e_result_${COHORT}.json`, JSON.stringify({cohort: COHORT, at: new Date().toISOString(), completionOrder: process.env.HC_COMPLETION_ORDER ?? 'reverse', timings, solverStatus, progress, results}, null, 2))
  console.log(`SUMMARY cohort=${COHORT} pass=${results.length - failed} fail=${failed}`)
  process.exit(failed ? 1 : 0)
})

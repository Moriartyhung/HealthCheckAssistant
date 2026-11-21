// Run against the local Vite proxy and packaged Spring Boot with synthetic test authentication.
import assert from 'node:assert/strict'
import {spawn} from 'node:child_process'
import {mkdtemp, readFile, realpath, rm} from 'node:fs/promises'
import {tmpdir} from 'node:os'
import {dirname, join} from 'node:path'
import {setTimeout as delay} from 'node:timers/promises'

const {SCHEDULER_CHROME, SCHEDULER_TEST_USER, SCHEDULER_TEST_PASSWORD} = process.env
assert(SCHEDULER_CHROME && SCHEDULER_TEST_USER && SCHEDULER_TEST_PASSWORD, 'Set the Chrome path and local synthetic credentials')
const origin = 'http://127.0.0.1:5173'
const tempRoot = await realpath(tmpdir())
const profile = await mkdtemp(join(tempRoot, 'scheduler-chrome-'))
const chrome = spawn(SCHEDULER_CHROME, ['--headless', '--no-first-run', '--no-default-browser-check',
  '--disable-background-networking', '--remote-debugging-port=0', `--user-data-dir=${profile}`, 'about:blank'],
{stdio: 'ignore', windowsHide: true})
const exited = new Promise(resolve => chrome.once('close', resolve))
let socket

async function until(check, description, timeout = 18_000) {
  const end = Date.now() + timeout
  do {
    const value = await check()
    if (value) return value
    await delay(100)
  } while (Date.now() < end)
  throw new Error(description)
}

try {
  const port = await until(async () => {
    const contents = await readFile(join(profile, 'DevToolsActivePort'), 'utf8').catch(() => '')
    return contents.match(/^\d+/)?.[0]
  }, 'Chrome debugging endpoint did not open')
  const targets = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json()
  socket = new WebSocket(targets.find(target => target.type === 'page').webSocketDebuggerUrl)
  await new Promise((resolve, reject) => {
    socket.addEventListener('open', resolve, {once: true})
    socket.addEventListener('error', reject, {once: true})
  })
  let sequence = 0
  const pending = new Map()
  const traffic = []
  const http = new Map()
  socket.addEventListener('message', event => {
    const {id, result, error, method, params} = JSON.parse(event.data)
    if (id && pending.has(id)) {
      const {resolve, reject} = pending.get(id)
      pending.delete(id)
      if (error) reject(new Error(error.message))
      else resolve(result)
    }
    if (method === 'Network.requestWillBeSent' && params.request.url.startsWith(`${origin}/api/v2/scheduler-demo`)) {
      traffic.push({id: params.requestId, method: params.request.method, path: new URL(params.request.url).pathname})
    }
    if (method === 'Network.responseReceived') http.set(params.requestId, params.response.status)
  })
  function command(method, params = {}) {
    return new Promise((resolve, reject) => {
      const id = ++sequence
      pending.set(id, {resolve, reject})
      socket.send(JSON.stringify({id, method, params}))
    })
  }
  async function evaluate(expression) {
    const response = await command('Runtime.evaluate', {expression, returnByValue: true, awaitPromise: true})
    if (response.exceptionDetails) throw new Error(response.exceptionDetails.exception?.description ?? 'Browser evaluation failed')
    return response.result.value
  }
  const hasText = (selector, value) => evaluate(
    `document.querySelector(${JSON.stringify(selector)})?.innerText.includes(${JSON.stringify(value)}) ?? false`)
  async function contains(selector, value, timeout) {
    try {
      await until(() => hasText(selector, value), `Missing "${value}" in ${selector}`, timeout)
    } catch (error) {
      console.error(await evaluate(`document.querySelector('.scheduler-dynamic')?.innerText.slice(-1600)`))
      console.error(traffic.map(item => [item.method, item.path, http.get(item.id)]))
      throw error
    }
  }
  const button = text => `Array.from(document.querySelectorAll('button')).find(el => el.textContent.trim() === ${JSON.stringify(text)})`
  async function click(text) {
    assert(await evaluate(`(() => { const el = ${button(text)}; if (!el || el.disabled) return false; el.click(); return true })()`),
      `Cannot click "${text}"`)
  }
  async function select(index, value) {
    assert(await evaluate(`(() => {
      const el = document.querySelectorAll('.scheduler-dynamic select')[${index}];
      el.value = ${JSON.stringify(value)}; el.dispatchEvent(new Event('change', {bubbles:true})); return el.value === ${JSON.stringify(value)};
    })()`))
  }
  async function width(width) {
    await command('Emulation.setDeviceMetricsOverride', {width, height: 900, deviceScaleFactor: 1, mobile: false})
  }

  await command('Network.enable')
  await width(1280)
  await command('Page.navigate', {url: `${origin}/admin/v2/scheduler-demo`})
  await contains('h1', 'V2 排程展示')
  await evaluate(`(() => {
    const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
    const user = document.querySelector('input[name="username"]');
    const password = document.querySelector('input[name="password"]');
    setter.call(user, ${JSON.stringify(SCHEDULER_TEST_USER)}); setter.call(password, ${JSON.stringify(SCHEDULER_TEST_PASSWORD)});
    user.form.requestSubmit();
  })()`)
  await until(() => evaluate(`Boolean(${button('開啟動態重排')})`), 'Cannot connect to packaged scheduler')
  await click('開啟動態重排')
  await contains('.scheduler-dynamic select', '合成動態排程')
  await select(3, 'MIN_MAKESPAN')
  await click('查看基準下一站')
  await contains('[aria-label="基準計畫下一站"]', 'S2 / L2')
  assert(!traffic.some(item => item.method === 'POST'), 'Reading the baseline must not submit a job')
  assert(await evaluate(`(async () => {
    const submit = ${button('執行動態重排')};
    if (!submit || submit.disabled) return false;
    submit.click();
    await new Promise(requestAnimationFrame);
    return submit.disabled;
  })()`), 'Repeat submission must be disabled during the real job')
  await contains('.scheduler-dynamic', 'Java 驗算通過')
  await contains('[aria-label="動態候選下一站"]', 'S1 / L1')
  await contains('.scheduler-dynamic', 'NOT_PUBLISHED')
  await contains('.scheduler-dynamic', 'FOOD_INTAKE_OBSERVED')
  for (const label of ['受檢者・原始排程時間軸', '受檢者・動態候選排程時間軸']) {
    assert(await evaluate(`!!document.querySelector('[aria-label="${label}"] .scheduler-interval button')`))
  }
  await contains('[aria-label="Task occurrence 路線差異"]', '已完成')
  assert.equal(await evaluate(`[...document.querySelector('[aria-label="重排前後指標"]').tBodies[0].rows]
    .find(row => row.cells[0].innerText === '策略 Objective Score').cells[2].innerText`), '70')
  const submit = traffic.findIndex(item => item.method === 'POST' && item.path.includes('/replans/'))
  assert(submit > 0 && traffic[submit - 1].path.endsWith('/csrf'))
  assert.equal(http.get(traffic[submit].id), 202)
  assert(traffic.some(item => item.path.includes('/dynamic/jobs/') && http.get(item.id) === 200))
  console.log('PASS 1280 px: baseline S2, candidate S1, Java score 70, NOT_PUBLISHED, T11 evidence, adjacent CSRF/POST 202, poll 200')

  await width(390)
  const layout = await evaluate(`(() => {
    const region = document.querySelector('[aria-label="路線差異表捲動區"]');
    region.scrollLeft = region.scrollWidth;
    const controls = [...document.querySelectorAll('.scheduler-dynamic select, .scheduler-dynamic .scheduler-actions button')];
    return {width: innerWidth, pageWidth: document.documentElement.scrollWidth,
      controlFits: controls.every(control => control.getBoundingClientRect().right <= innerWidth),
      tableWidth: region.scrollWidth, visibleWidth: region.clientWidth, scrollLeft: region.scrollLeft};
  })()`)
  assert.equal(layout.width, 390)
  assert(layout.controlFits && layout.pageWidth <= 390, JSON.stringify(layout))
  assert(layout.tableWidth > layout.visibleWidth && layout.scrollLeft === layout.tableWidth - layout.visibleWidth, JSON.stringify(layout))
  console.log('PASS 390 px:', layout)

  await select(1, 'capacity-drop')
  await select(2, 'SYN-V2')
  assert.equal(await hasText('.scheduler-dynamic', '動態候選下一站'), false)
  await click('執行動態重排')
  await contains('.scheduler-dynamic', '基準排程在目前快照下不可行')
  await contains('[aria-label="基準違反條件"]', 'CAPACITY')
  assert.equal(await hasText('[aria-label="重排前後指標"]', '候選 − 基準'), false)
  console.log('PASS capacity drop: old plan preserved with capacity diagnostics, no improvement delta')

  await select(0, 'edge-cases')
  await select(1, 'missing-location')
  await click('執行動態重排')
  await contains('.scheduler-dynamic', 'DATA_INCOMPLETE')
  assert.equal(await hasText('.scheduler-dynamic', '動態候選下一站'), false)
  await select(1, 'infeasible')
  await click('執行動態重排')
  await contains('.scheduler-dynamic', 'INFEASIBLE')
  assert.equal(await hasText('.scheduler-dynamic', '動態候選下一站'), false)
  await select(1, 'expired-observation')
  await click('執行動態重排')
  await contains('.scheduler-dynamic', 'STALE_SNAPSHOT')
  assert.equal(await hasText('.scheduler-dynamic', '動態候選下一站'), false)
  await click('重新載入動態情境')
  await contains('.scheduler-dynamic select', '合成動態排程')
  await select(0, 'edge-cases')
  await select(1, 'expired-observation')
  const priorSubmissions = traffic.filter(item => item.method === 'POST').length
  await click('查看基準下一站')
  await contains('.scheduler-dynamic', '尚未通過版本驗證')
  assert.equal(traffic.filter(item => item.method === 'POST').length, priorSubmissions)
  console.log('PASS refusal: incomplete, infeasible and stale snapshots show no candidate')

  await click('比較四種策略')
  await contains('[aria-label="排程策略比較"]', '0.00%')
  const legacy = await evaluate(`(() => {
    const table = document.querySelector('[aria-label="排程策略比較"]');
    const region = table.closest('[data-slot="table-container"]');
    region.scrollLeft = region.scrollWidth;
    const singleLine = selector => [...table.querySelectorAll(selector)].every(el => {
      const range = document.createRange();
      range.selectNodeContents(el);
      return range.getClientRects().length === 1 && range.getBoundingClientRect().width <= el.getBoundingClientRect().width;
    });
    return {rows: table.tBodies[0].rows.length, statuses: [...table.querySelectorAll('.scheduler-status-code')].map(el => el.innerText),
      fullStatusAndGap: singleLine('.scheduler-status-code') && singleLine('.scheduler-gap'),
      maxScroll: region.scrollWidth - region.clientWidth, scrollLeft: region.scrollLeft};
  })()`)
  assert.equal(legacy.rows, 4)
  assert(legacy.statuses.every(status => status === 'OPTIMAL'))
  assert(legacy.fullStatusAndGap)
  assert(legacy.maxScroll > 0 && legacy.scrollLeft === legacy.maxScroll)
  console.log('PASS Stage 04 at 390 px:', legacy)

  if (process.argv.includes('--wait-for-expiry')) {
    // Each real job progresses from 40 s to the catalog evidence deadline of 180 s.
    await click('重新載入動態情境')
    await contains('.scheduler-dynamic select', '合成動態排程')
    await select(3, 'MIN_TOTAL_WAITING_TIME')
    const started = performance.now()
    await click('執行動態重排')
    await contains('.scheduler-dynamic', 'Java 驗算通過')
    await contains('[aria-label="動態候選下一站"]', '預計時段')
    console.log('Waiting for the real job evidence to expire with the same selection open…')
    await contains('.scheduler-dynamic', 'STALE_SNAPSHOT', 165_000)
    assert.equal(await hasText('.scheduler-dynamic', '動態候選下一站'), false)
    assert.equal(await hasText('.scheduler-dynamic', '動態候選排程時間軸'), false)
    assert(await evaluate(`${button('執行動態重排')}.disabled`))
    console.log(`PASS live snapshot expiry: candidate withdrawn after ${((performance.now() - started) / 1000).toFixed(1)} s, without a selection change`)
  }
} finally {
  socket?.close()
  chrome.kill()
  await Promise.race([exited, delay(3000)])
  const target = await realpath(profile)
  assert.equal(dirname(target), tempRoot)
  await rm(target, {recursive: true, force: true, maxRetries: 5, retryDelay: 200})
}

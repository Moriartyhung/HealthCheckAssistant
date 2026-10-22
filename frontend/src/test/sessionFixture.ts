// Synthetic fixtures for isolated tests only; never used by the application.
export const sessionReadiness = {
  sessionId: '9007199254740993', rulesetStatus: 'DRAFT', stateRev: '0', rowVersion: '0', activeCalRev: null,
  evaluatedAt: '2026-10-20T16:00:00+08:00', canSaveDraft: false, canRegisterVisit: false,
  canOpen: false, canExecute: false, schedulingReady: false, assessmentStatus: 'PARTIALLY_EVALUATED',
  blockers: [{code: 'RULESET_NOT_APPROVED', feature: 'OPEN', field: 'rulesetStatus', severity: 'BLOCKER'},
    {code: 'CAPACITY_UNCONFIRMED', feature: 'OPEN', field: 'capacityWindows', severity: 'BLOCKER'}],
}
export const sessionFixture = {
  sessionId: sessionReadiness.sessionId, sessionCode: 'FIXTURE-DRAFT', rulesetId: '99', versionCode: 'FIXTURE-RULESET',
  mode: 'LIVE', status: 'DRAFT', startsAt: null, endsAt: null, timezoneRegion: 'Asia/Taipei',
  activeCalRev: null, stateRev: '0', rowVersion: '0', localDate: null, readiness: sessionReadiness,
}
export function sessionResponse(url: string) {
  const body = url.includes('?') ? {items: [sessionFixture], total: 1, page: 0, size: 20}
    : url.endsWith('/readiness') ? sessionReadiness : sessionFixture
  return new Response(JSON.stringify(body), {headers: {'Content-Type': 'application/json'}})
}

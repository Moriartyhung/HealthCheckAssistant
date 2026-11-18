import { createHash } from 'node:crypto';

export const sha256 = (text) => createHash('sha256').update(text, 'utf8').digest('hex').toUpperCase();
export const batchCode = 'SYNTH-02F4C-R1';
export const source = 'synthetic:02f4c/r1';
export const actor = 'SYNTH_02F4C';
export const time = (hourMinute, day = '15') => '2035-01-' + day + 'T' + hourMinute + ':00.000000+08:00';
export const created = time('07:00');
export const id = (suffix) => 904400000 + suffix;
export const mainSession = id(501);
export const gapSession = id(502);
export const ruleset = id(101);
export const patient = ['SYN02F4C-P01', 'SYN02F4C-P02', 'SYN02F4C-P03'];
export const aliases = Object.fromEntries(patient.map((key, i) => [key, 'synthetic-subject-' + (i + 1)]));
const version = { RULESET_ID: ruleset };
const ref = (name) => source + '/' + name;
const reference = (name) => ({ SOURCE_REF: ref(name) });

const ruleText = 'SYNTHETIC ONLY: BASE before FOLLOW; minimum lag 60 seconds; no arrival order policy.';
const location = (n) => id(200 + n);
const checkpoint = (n) => id(210 + n);
const exam = (n) => id(300 + n);
const offering = (n) => id(310 + n);
const visit = (n) => id(600 + n);
const task = (n) => id(700 + n);
const legacyStation = (n) => 'F4CS' + n;
const legacyExam = (n) => 'F4CE' + n;
const completedAt = time('08:16');

function session(sessionId, suffix, status, stateRev, rowVersion, start, end, activeCalRev) {
    return { SESSION_ID: sessionId, SESSION_CODE: 'SYN-02F4C-' + suffix, ...version,
        MODE: 'LIVE', STATUS: status, TIMEZONE_REGION: 'Asia/Taipei',
        STARTS_AT: start, ENDS_AT: end, STATE_REV: stateRev, ROW_VERSION: rowVersion, ACTIVE_CAL_REV: activeCalRev };
}

function capacity(n, rev, station, seats, open, close) {
    return { CP_WINDOW_ID: id(800 + n), SESSION_ID: mainSession, ...version,
        CAL_REV: rev, CHECKPOINT_ID: checkpoint(station), CAPACITY: seats,
        OPENS_AT: time(open), CLOSES_AT: time(close), ...reference('capacity/' + n) };
}

function offeringWindow(n, offer, kind, open, close) {
    return { OFFER_WINDOW_ID: id(820 + n), SESSION_ID: mainSession, ...version, CAL_REV: 2,
        OFFERING_ID: offering(offer), WINDOW_KIND: kind, OPENS_AT: time(open), CLOSES_AT: time(close),
        ...reference('offering-window/' + n) };
}

function calendar(sessionId, revision, parent, status) {
    // Filled after the capacity and offering-window declarations to hash their exact source rows.
    return { SESSION_ID: sessionId, CAL_REV: revision, PARENT_REV: parent, ...version, STATUS: status,
        PUBLISHED_AT: status === 'DRAFT' ? null : time(revision === 1 ? '07:10' : '07:20'),
        ROW_VERSION: revision, ...reference('calendar/' + sessionId + '/' + revision) };
}

function checkin(n, subject, status, checkedIn, arrival, sessionId = mainSession) {
    return { VISIT_ID: visit(n), SESSION_ID: sessionId, ...version, PATIENT_ID: patient[subject - 1],
        OCCURRENCE_NO: 1, FLOW_MODE: 'ADVANCED', STATUS: status, ARRIVAL_SEQ: arrival,
        CHECKED_IN_AT: checkedIn, RELEASE_AT: checkedIn, DUE_AT: checkedIn ? time('10:00') : null,
        MOBILITY_PROFILE: 'SYN-WALK', ROW_VERSION: checkedIn ? 2 : 0 };
}

function demand(n, visitN, examN, status, required, finish = null) {
    return { TASK_ID: task(n), VISIT_ID: visit(visitN), SESSION_ID: mainSession, ...version,
        EXAM_DEF_ID: exam(examN), OCCURRENCE_NO: 1, VARIANT_CODE: 'GENERAL', REQUIRED: required,
        STATUS: status, SOURCE_KIND: 'LIVE', COMPLETED_AT: finish,
        EARLIEST_START_AT: status === 'PENDING' ? time('08:17') : null,
        LATEST_END_AT: status === 'PENDING' ? time('09:45') : null, ROW_VERSION: finish ? 3 : 0 };
}

function event(n, visitN, kind, at, loc, value = null) {
    const payload = { VISIT_ID: visit(visitN), EVENT_TYPE: kind, OCCURRED_AT: at, LOCATION_ID: loc, VALUE_STATE: value };
    return { VISIT_EVENT_ID: id(900 + n), ...version, ...payload, ACTOR_REF: actor, REQUEST_KEY: 'SYN-EVT-' + n,
        PAYLOAD_HASH: sha256(JSON.stringify(payload)), ...reference('event/' + n) };
}

export const rows = {
    PATIENT: patient.map((key, i) => ({ PATIENT_ID: key, PATIENT_NAME: 'SYNTHETIC SUBJECT ' + (i + 1) })),
    CHECK_STATION: [1, 2].map((n) => ({ STATION_ID: legacyStation(n), STATION_NAME: 'SYNTHETIC STATION ' + n })),
    EXAM_ITEM: [1, 2].map((n) => ({ EXAM_ID: legacyExam(n), EXAM_NAME: 'SYNTHETIC EXAM ' + n,
        STATION_ID: legacyStation(n), START_TIME: '08:00', END_TIME: '10:00' })),
    EXAM_PREREQUISITE: [{ EXAM_ID: legacyExam(2), REQUIRED_EXAM_ID: legacyExam(1) }],
    PATIENT_EXAM: [
        { PATIENT_ID: patient[0], EXAM_ID: legacyExam(1), STATUS: 'COMPLETED', COMPLETED_AT: completedAt.slice(0, -6) },
        { PATIENT_ID: patient[0], EXAM_ID: legacyExam(2), STATUS: 'PENDING' },
        { PATIENT_ID: patient[1], EXAM_ID: legacyExam(1), STATUS: 'PENDING' },
    ],
    CHECK_CONFIRMATION: [],
    HC_RULESET: [{ ...version, VERSION_CODE: batchCode, STATUS: 'APPROVED',
        SOURCE_HASH: sha256(ruleText), RULES_TEXT: ruleText, ...reference('rules'),
        ARRIVAL_ORDER_SCOPE: 'NONE', ARRIVAL_ORDER_STRENGTH: 'NONE', APPROVED_AT: time('07:05'),
        APPROVED_BY: actor, ROW_VERSION: 3 }],
    HC_EXAM_DEF: ['BASE', 'FOLLOW', 'AUX'].map((name, i) => ({ EXAM_DEF_ID: exam(i + 1), ...version,
        EXAM_CODE: 'SYN-' + name, EXAM_NAME: 'SYNTHETIC ' + name,
        KIND: 'EXAM', FLOW_ROLE: 'NORMAL', FASTING_MODE: 'UNKNOWN' })),
    HC_LOCATION: [1, 2].map((n) => ({ LOCATION_ID: location(n), ...version, LOCATION_CODE: 'SYN-L' + n,
        LOCATION_NAME: 'SYNTHETIC LOCATION ' + n })),
    HC_CHECKPOINT: [1, 2].map((n) => ({ CHECKPOINT_ID: checkpoint(n), ...version, CHECKPOINT_CODE: 'SYN-CP' + n,
        CHECKPOINT_NAME: 'SYNTHETIC CHECKPOINT ' + n, LOCATION_ID: location(n),
        LEGACY_STATION_ID: legacyStation(n), SOURCE_LINE: n, ...reference('checkpoint/' + n) })),
    HC_OFFERING: [[1, 1, 5], [1, 2, 7], [2, 2, 10], [3, 1, 4]].map(([examN, station, minutes], i) => ({
        OFFERING_ID: offering(i + 1), ...version, EXAM_DEF_ID: exam(examN), CHECKPOINT_ID: checkpoint(station),
        SOURCE_MINUTES: minutes, DURATION_SEC: minutes * 60, RESOURCE_DEMAND: 1, SOURCE_LINE: i + 1,
        ...reference('offering/' + (i + 1)) })),
    HC_EXAM_RULE: [{ RULE_ID: id(401), ...version, RULE_CODE: 'SYN-BASE-BEFORE-FOLLOW',
        RULE_TYPE: 'PRECEDENCE', APPLIES_VARIANT: 'ANY', FROM_EXAM_ID: exam(1), TO_EXAM_ID: exam(2),
        FROM_ANCHOR: 'END', TO_ANCHOR: 'START', MIN_LAG_SEC: 60, STRENGTH: 'HARD', ...reference('precedence') }],
    HC_TRAVEL_TIME: [[1, 2, 'EDGE', 30, 60], [2, 1, 'EDGE', 40, 70], [null, 2, 'HINT', 20, 90]]
        .map(([from, to, kind, min, max], i) => ({ TRAVEL_ID: id(420 + i), ...version,
            TRAVEL_CODE: 'SYN-TR-' + (i + 1), RECORD_KIND: kind, FROM_LOCATION_ID: from ? location(from) : null,
            TO_LOCATION_ID: location(to), MOBILITY_PROFILE: 'SYN-WALK', MIN_SEC: min, MAX_SEC: max,
            ...reference('travel/' + (i + 1)) })),
    HC_SESSION: [
        session(mainSession, 'MAIN', 'OPEN', 9, 7, time('08:00'), time('10:00'), 2),
        session(gapSession, 'GAP', 'DRAFT', 0, 0, null, null, 1),
    ],
    HC_CAL_REV: [calendar(mainSession, 1, null, 'RETIRED'), calendar(mainSession, 2, 1, 'PUBLISHED'),
        calendar(mainSession, 3, 2, 'DRAFT'), calendar(gapSession, 1, null, 'PUBLISHED')],
    HC_CP_WINDOW: [capacity(1, 1, 1, 3, '08:00', '10:00'), capacity(2, 2, 1, 2, '08:00', '10:00'),
        capacity(3, 2, 2, 1, '08:00', '10:00'), capacity(4, 3, 1, 4, '08:00', '10:00')],
    HC_OFFER_WINDOW: [offeringWindow(1, 1, 'ALLOW', '08:00', '10:00'),
        offeringWindow(2, 2, 'ALLOW', '08:00', '10:00'), offeringWindow(3, 2, 'BLOCK', '08:30', '09:00'),
        offeringWindow(4, 3, 'ALLOW', '08:15', '09:45'), offeringWindow(5, 4, 'ALLOW', '08:00', '10:00')],
    HC_VISIT: [checkin(1, 1, 'CHECKED_IN', time('08:05'), 1), checkin(2, 2, 'CHECKED_IN', time('08:08'), 2),
        checkin(3, 3, 'CANCELLED', null, null), checkin(4, 2, 'PLANNED', null, null, gapSession)],
    HC_VISIT_EXAM: [demand(1, 1, 1, 'COMPLETED', 'Y', completedAt), demand(2, 1, 2, 'PENDING', 'Y'),
        demand(3, 2, 1, 'PENDING', 'Y'), demand(4, 2, 3, 'SKIPPED', 'N'), demand(5, 3, 2, 'CANCELLED', 'Y')],
    HC_VISIT_EVENT: [event(1, 1, 'ARRIVED', time('08:05'), null),
        event(2, 1, 'LOCATION_OBSERVED', time('08:06'), location(1)),
        event(3, 2, 'ARRIVED', time('08:08'), null),
        event(4, 2, 'LOCATION_OBSERVED', time('08:09'), location(2)),
        event(5, 1, 'FASTING_REPORTED', time('08:07'), null, 'UNKNOWN')],
    HC_LEGACY_EXAM_MAP: [1, 2].map((n) => ({ MAP_ID: id(950 + n), ...version, LEGACY_EXAM_ID: legacyExam(n),
        EXAM_DEF_ID: exam(n), OFFERING_ID: offering(n === 1 ? 1 : 3), BATCH_ID: id(980) })),
    HC_LEGACY_PE_MAP: [[1, 1, 1], [1, 2, 2], [2, 1, 3]].map(([subject, examN, taskN], i) => ({
        MAP_ID: id(960 + i), LEGACY_PATIENT_ID: patient[subject - 1], LEGACY_EXAM_ID: legacyExam(examN),
        SOURCE_GENERATION: 1, TASK_ID: task(taskN), VISIT_ID: visit(subject), IS_CURRENT: 'Y', BATCH_ID: id(980), ROW_VERSION: 1 })),
};

for (const row of rows.HC_CAL_REV) {
    const sameRevision = (item) => item.SESSION_ID === row.SESSION_ID && item.CAL_REV === row.CAL_REV;
    row.CONTENT_HASH = sha256(JSON.stringify({ source: row.SOURCE_REF,
        capacity: rows.HC_CP_WINDOW.filter(sameRevision), offering: rows.HC_OFFER_WINDOW.filter(sameRevision) }));
}
for (const row of rows.HC_LEGACY_EXAM_MAP) {
    row.SOURCE_ROW_HASH = sha256(JSON.stringify(rows.EXAM_ITEM.find((item) => item.EXAM_ID === row.LEGACY_EXAM_ID)));
}
for (const row of rows.HC_LEGACY_PE_MAP) {
    row.SOURCE_ROW_HASH = sha256(JSON.stringify(rows.PATIENT_EXAM.find((item) =>
        item.PATIENT_ID === row.LEGACY_PATIENT_ID && item.EXAM_ID === row.LEGACY_EXAM_ID)));
}
export const sourceDigest = sha256(JSON.stringify({ batchCode, source, aliases, rows }));
rows.HC_MIG_BATCH = [{ BATCH_ID: id(980), BATCH_CODE: batchCode, SOURCE_DIGEST: sourceDigest,
    TRANSFORM_VERSION: 'SYNTHETIC_FIXTURE_R1', SOURCE_SNAPSHOT_REF: ref('manifest'),
    STARTED_AT: created, ENDED_AT: time('07:30'), STATUS: 'ACCEPTED',
    COUNTS_JSON: JSON.stringify(Object.fromEntries(Object.entries(rows).map(([name, entries]) => [name, entries.length]))),
    ROW_VERSION: 1 }];

import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { DatabaseSync } from 'node:sqlite';
import { deepStrictEqual, ok, throws } from 'node:assert/strict';
import { actor, aliases, batchCode, created, gapSession, id, mainSession, patient, rows,
    ruleset, sha256, source, sourceDigest } from './fixture-data.mjs';

const OWNER = 'HEALTH_CHECK_TEST';
const ownerFile = (name) => readFileSync(new URL('../' + name, import.meta.url), 'utf8');
const requireMatch = (array, message) => { ok(array, message); return array; };
const insertOrder = [
    'PATIENT', 'CHECK_STATION', 'EXAM_ITEM', 'EXAM_PREREQUISITE', 'PATIENT_EXAM',
    'HC_MIG_BATCH', 'HC_RULESET', 'HC_EXAM_DEF', 'HC_LOCATION', 'HC_CHECKPOINT', 'HC_OFFERING',
    'HC_EXAM_RULE', 'HC_TRAVEL_TIME', 'HC_SESSION', 'HC_CAL_REV', 'HC_CP_WINDOW', 'HC_OFFER_WINDOW',
    'HC_VISIT', 'HC_VISIT_EXAM', 'HC_VISIT_EVENT', 'HC_LEGACY_EXAM_MAP', 'HC_LEGACY_PE_MAP',
];
const ddl = ownerFile('11_v1_schema_TEST.sql') + '\n' + ownerFile('V2000_001_tables.sql');
const tables = new Map([...ddl.matchAll(/CREATE TABLE HEALTH_CHECK_TEST\.(\w+) \([ \t]*\r?\n([\s\S]*?)\r?\n\);/g)]
    .map(([, name, definition]) => [name, { name, definition, constraints: [] }]));
deepStrictEqual(tables.size, 28);
for (const file of ['V2000_002_keys.sql', 'V2000_003_checks.sql', 'V2000_004_foreign_keys.sql']) {
    for (const [, table, name, definition] of ownerFile(file)
        .matchAll(/ALTER TABLE HEALTH_CHECK_TEST\.(\w+) ADD CONSTRAINT (\w+)\s+([\s\S]*?) ENABLE VALIDATE;/g)) {
        tables.get(table).constraints.push([name, definition]);
    }
}

const tsFormat = "YYYY-MM-DD\"T\"HH24:MI:SS.FF6";
const tsOffsetFormat = tsFormat + 'TZH:TZM';
const numericFormat = "'TM9', 'NLS_NUMERIC_CHARACTERS=''.,'''";
const q = (value) => "'" + value.replaceAll("'", "''") + "'";
const col = (name) => name === 'MODE' || name === 'REQUIRED' ? '"' + name + '"' : name;
const qualified = (table) => OWNER + '.' + table;
const types = /^(NUMBER\(\d+,0\)|VARCHAR2\(\d+ (?:CHAR|BYTE)\)|CHAR\(\d+ BYTE\)|TIMESTAMP\(6\)(?: WITH TIME ZONE)?|CLOB)(?=\s|,|$)/;

function inferColumn(line) {
    const match = line.match(/^ {2}("?)([A-Z_0-9]+)\1\s+(.*)$/);
    if (!match || match[2] === 'CONSTRAINT' || match[3].startsWith('GENERATED ALWAYS')) return null;
    const [, , name, spec] = match;
    const type = requireMatch(spec.match(types), 'Unrecognized DDL: ' + line)[0];
    return { name, type, width: Number(type.match(/\((\d+)/)?.[1]), required: spec.includes('NOT NULL') };
}

for (const table of tables.values()) {
    table.columns = table.definition.split(/\r?\n/).map(inferColumn).filter(Boolean);
    const primaryKey = requireMatch((table.definition + '\n' + table.constraints.map(([, def]) => def).join('\n'))
        .match(/\bPRIMARY KEY\s*\(([^)]+)\)/), 'Missing primary key: ' + table.name)[1];
    table.key = primaryKey.split(/,\s*/);
    const allowed = new Set(table.columns.map(({ name }) => name));
    table.rows = (rows[table.name] ?? []).map((values) => {
        for (const name of Object.keys(values)) ok(allowed.has(name), 'Unknown column: ' + table.name + '.' + name);
        return Object.fromEntries(table.columns.map(({ name, type, width, required }) => {
            const defaultValue = { CREATED_AT: created, CREATED_BY: actor, UPDATED_AT: created }[name];
            const value = values[name] ?? defaultValue ?? null;
            if (value === null) ok(!required && !table.key.includes(name), 'Missing ' + table.name + '.' + name);
            else if (type.startsWith('NUMBER')) {
                ok(Number.isSafeInteger(value) && String(Math.abs(value)).length <= width, 'Invalid NUMBER ' + name);
            } else {
                ok(typeof value === 'string' && /^[\x20-\x7E]+$/.test(value), 'Expected nonempty ASCII ' + name);
                if (type.includes('CHAR')) ok(value.length <= width, 'Text too long: ' + name);
                if (type.startsWith('TIMESTAMP')) {
                    const zoned = type.includes('TIME ZONE');
                    ok(/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{6}$/.test(zoned ? value.slice(0, -6) : value)
                        && (!zoned || value.endsWith('+08:00')), 'Invalid fixture timestamp: ' + name);
                    ok(Number.isFinite(Date.parse(zoned ? value : value + '+08:00')), 'Invalid calendar date ' + name);
                }
                if (type === 'CLOB') ok(value.length < 1000, 'CLOB exceeds fixture verifier limit');
            }
            return [name, value];
        }));
    });
}

deepStrictEqual([...tables.values()].filter((table) => table.rows.length).map((table) => table.name).sort(),
    [...insertOrder].sort(), 'Insert order must cover all populated tables');

function sqlValue(type, value) {
    if (value === null) return 'NULL';
    if (type.startsWith('NUMBER')) return String(value);
    if (type.includes('TIME ZONE')) return 'TO_TIMESTAMP_TZ(' + q(value) + ', ' + q(tsOffsetFormat) + ')';
    if (type.startsWith('TIMESTAMP')) return 'TO_TIMESTAMP(' + q(value) + ', ' + q(tsFormat) + ')';
    return q(value);
}

// The canonical hash packet is an unambiguous sequence of null markers or character-length-prefixed values.
function digest(entries, names) {
    const hashes = entries.map((entry) => sha256(names.map((name) => {
        const value = entry[name];
        ok(value !== undefined, 'Missing hash field ' + name);
        return value === null ? '-:' : String(value).length + ':' + value;
    }).join('')));
    return hashes.length ? sha256(hashes.sort().join('')) : null;
}

const hashes = Object.fromEntries([...tables.values()].map((table) => [table.name, {
    count: table.rows.length,
    sha256: digest(table.rows, table.columns.map(({ name }) => name)),
}]));

function canonicalSql(column, type) {
    if (type.startsWith('NUMBER')) return 'TO_CHAR(' + column + ', ' + numericFormat + ')';
    if (type.startsWith('TIMESTAMP')) {
        return 'TO_CHAR(' + column + ', ' + q(type.includes('TIME ZONE') ? tsOffsetFormat : tsFormat) + ')';
    }
    if (type === 'CLOB') return 'DBMS_LOB.SUBSTR(' + column + ', 1000, 1)';
    return column;
}

function hashField(alias, { name, type }) {
    const column = alias + '.' + col(name);
    const value = canonicalSql(column, type);
    const length = type === 'CLOB' ? 'DBMS_LOB.GETLENGTH(' + column + ')' : 'LENGTH(' + value + ')';
    return "CASE WHEN " + column + " IS NULL THEN '-:' ELSE TO_CHAR(" + length + ', ' + numericFormat
        + ") || ':' || " + value + ' END';
}

function hashSql(statement, columns) {
    return '    SELECT COUNT(*), RAWTOHEX(STANDARD_HASH(LISTAGG(row_hash) WITHIN GROUP\n'
        + "      (ORDER BY NLSSORT(row_hash, 'NLS_SORT=BINARY')), 'SHA256')) INTO n, actual_hash\n"
        + "    FROM (SELECT RAWTOHEX(STANDARD_HASH(\n      " + columns.map((column) => hashField('q', column)).join(' ||\n      ')
        + ", 'SHA256')) row_hash\n    FROM (" + statement + ') q);';
}

const db = new DatabaseSync(':memory:');
db.function('REGEXP_LIKE', { deterministic: true }, (value, pattern, flags) =>
    value === null ? null : Number(new RegExp(pattern, flags === 'i' ? 'i' : '').test(value)));
db.function('SYS_EXTRACT_UTC', { deterministic: true }, (value) =>
    value === null ? null : new Date(value).toISOString());
db.function('TO_CHAR', { deterministic: true }, (value, _format) => value);

function localDdl(sql) {
    return sql.replaceAll(OWNER + '.', '').replace(/NUMBER\(\d+,0\)/g, 'INTEGER')
        .replace(/(?:VARCHAR2|CHAR)\(\d+ (?:BYTE|CHAR)\)|TIMESTAMP\(6\)(?: WITH TIME ZONE)?|CLOB/g, 'TEXT')
        .replaceAll('DEFAULT SYSTIMESTAMP', "DEFAULT 'OFFLINE_DEFAULT'");
}

db.exec('PRAGMA foreign_keys = ON');
for (const table of tables.values()) {
    const constraints = table.constraints.map(([name, definition]) => ',\nCONSTRAINT ' + name + ' ' + definition).join('');
    db.exec(localDdl('CREATE TABLE ' + table.name + ' (\n' + table.definition + constraints + '\n)'));
}
for (const [index] of ownerFile('V2000_005_indexes.sql').matchAll(/CREATE UNIQUE INDEX HEALTH_CHECK_TEST\.[\s\S]*?;/g)) {
    db.exec(localDdl(index));
}

function initialRow(table, row) {
    if (table !== 'HC_SESSION') return row;
    return { ...row, ACTIVE_CAL_REV: null, STATUS: 'DRAFT' };
}

const updateCalendar = (cleanup) => rows.HC_SESSION.map((row) =>
    '  UPDATE ' + qualified('HC_SESSION') + ' SET ACTIVE_CAL_REV = ' + (cleanup ? 'NULL' : row.ACTIVE_CAL_REV)
    + ', STATUS = ' + q(cleanup ? 'DRAFT' : row.STATUS) + ' WHERE SESSION_ID = ' + row.SESSION_ID + ' AND ACTIVE_CAL_REV '
    + (cleanup ? '= ' + row.ACTIVE_CAL_REV : 'IS NULL') + ';\n'
    + "  IF SQL%ROWCOUNT <> 1 THEN RAISE_APPLICATION_ERROR(-20713, 'FAIL: calendar pointer row count'); END IF;\n"
).join('');

const insertSql = insertOrder.map((name) => {
    const table = tables.get(name);
    return table.rows.map((row) => initialRow(name, row)).map((row) => '  INSERT INTO ' + qualified(name) + ' (\n    '
        + table.columns.map(({ name }) => col(name)).join(', ') + '\n  ) VALUES (\n    '
        + table.columns.map(({ name, type }) => sqlValue(type, row[name])).join(', ')
        + '\n  );\n').join('');
}).join('');

const deletes = [...insertOrder].reverse().map((name) => {
    const table = tables.get(name);
    return [...table.rows].reverse().map((row) => '  DELETE FROM ' + qualified(name) + ' WHERE ' + whereKeys(table, row) + ';\n'
        + "  IF SQL%ROWCOUNT <> 1 THEN RAISE_APPLICATION_ERROR(-20714, 'FAIL: cleanup row count in " + name + "'); END IF;\n").join('');
}).join('');
function localDml(sql) {
    return sql.replaceAll(OWNER + '.', '')
        .replace(/TO_TIMESTAMP(?:_TZ)?\(('(?:''|[^'])*'), '[^']+'\)/g, '$1')
        .replace(/^  IF SQL%ROWCOUNT[^\n]+\n/gm, '');
}

function loadFixtureLocally() {
    db.exec(localDml(insertSql + updateCalendar(false)));
}

function assertAllTablesLocal(expected) {
    for (const table of tables.values()) {
        const names = table.columns.map(({ name }) => name);
        const actual = db.prepare('SELECT ' + names.map(col).join(',') + ' FROM ' + table.name).all();
        deepStrictEqual(actual.length, expected ? hashes[table.name].count : 0, table.name + ' count');
        deepStrictEqual(digest(actual, names), expected ? hashes[table.name].sha256 : null, table.name + ' content');
    }
    deepStrictEqual(db.prepare('PRAGMA foreign_key_check').all(), []);
}

db.exec('BEGIN');
loadFixtureLocally();
assertAllTablesLocal(true);
throws(() => db.exec('UPDATE HC_OFFERING SET DURATION_SEC = 1'), /C_OF_09/);
db.exec('ROLLBACK');
assertAllTablesLocal(false);
db.exec('BEGIN');
loadFixtureLocally();
db.exec('COMMIT');
assertAllTablesLocal(true);

const repository = readFileSync(new URL(
    '../../../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java',
    import.meta.url), 'utf8');
function javaTextBlock(name) {
    return requireMatch(repository.match(new RegExp('String ' + name + ' = """\\s*([\\s\\S]+?)\\s*"""')),
        'Missing Java SQL block ' + name)[1];
}

const projectionSql = new Map([['SESSION', javaTextBlock('SESSION')]]);
const visitsWhere = javaTextBlock('VISIT_SCOPE');
const relationSource = requireMatch(repository.match(/public enum Relation \{([\s\S]+?)(?:private )?final String sql/),
    'Cannot find Repository relation declarations')[1];
for (const [, key, args] of relationSource.matchAll(/^ {8}([A-Z_]+)\(([\s\S]*?)\)(,|;)[ \t]*\r?$/gm)) {
    const javaTokens = /"(?:\\.|[^"\\])*"|VISIT_SCOPE(?:\.stripTrailing\(\))?|[,+]/g;
    ok(!args.replace(javaTokens, '').trim(), 'Unrecognized Java relation SQL for ' + key);
    const parts = [''];
    for (const token of args.matchAll(javaTokens)) {
        const next = token[0];
        if (next === ',') parts.push('');
        else if (next !== '+') parts[parts.length - 1] += next.startsWith('"') ? JSON.parse(next) : visitsWhere;
    }
    const [alias, columns, from, where] = parts.length === 2
        ? ['d', parts[0], parts[1] + ' d', 'WHERE d.RULESET_ID = :ruleset'] : parts;
    ok(parts.length === 2 || parts.length === 4, 'Unexpected Relation constructor');
    const names = columns.split(' ');
    const select = names.map((name) => {
        const column = alias + '.' + name;
        return name.endsWith('_AT') ? 'TO_CHAR(' + column + ', ' + q(tsOffsetFormat) + ') AS ' + name : column;
    });
    projectionSql.set(key, 'SELECT ' + select.join(', ') + '\nFROM @OWNER@.' + from + ' ' + where
        + '\nORDER BY ' + alias + '.' + names[0]);
}
deepStrictEqual(projectionSql.size, 12);
deepStrictEqual([...new Set([...projectionSql.values()].flatMap((sql) =>
    [...sql.matchAll(/@OWNER@\.(HC_\w+)/g)].map((match) => match[1])))].length, 14);

function queryFor(template, { session, principals, rev }) {
    const values = { session, patients: principals.map(q).join(', '), ruleset, calendar: rev };
    return template.replaceAll('@OWNER@', OWNER).replace(/:(session|patients|ruleset|calendar)\b/g,
        (_full, name) => String(values[name]));
}

const scenarios = {
    MAIN_AB: { session: mainSession, principals: patient.slice(0, 2), rev: 2,
        version: { rulesetId: String(ruleset), sessionRowVersion: '7', stateRev: '9', calendarRev: '2',
            calendarRowVersion: '2', rulesetRowVersion: '3' } },
    MAIN_ABC: { session: mainSession, principals: patient, rev: 2 },
    GAP_A: { session: gapSession, principals: patient.slice(0, 1), rev: 1,
        version: { rulesetId: String(ruleset), sessionRowVersion: '0', stateRev: '0', calendarRev: '1',
            calendarRowVersion: '1', rulesetRowVersion: '3' } },
};
scenarios.MAIN_ABC.version = scenarios.MAIN_AB.version;
function project(scenario) {
    return new Map([...projectionSql].map(([key, template]) => {
        const sql = queryFor(template, scenario);
        const query = db.prepare(sql.replaceAll(OWNER + '.', ''));
        const names = query.columns().map((column) => column.name);
        ok(new Set(names).size === names.length, 'Duplicate projection label in ' + key);
        const results = query.all();
        const javaRows = key === 'VISITS'
            ? results.map(({ PATIENT_ID: patientId, ...result }) => ({ ...result, SUBJECT_REF: aliases[patientId] }))
            : results;
        const javaNames = key === 'VISITS' ? names.filter((name) => name !== 'PATIENT_ID').concat('SUBJECT_REF') : names;
        const columns = names.map((name) => {
            const value = results.find((result) => result[name] !== null)?.[name];
            // All numeric columns in the AB projection can be identified from returned values,
            // except the optional all-NULL columns explicitly listed here.
            const number = typeof value === 'number' || ['SCOPE_GENERATION', 'ARRIVAL_ORDER_PENALTY',
                'MIN_FAST_SEC', 'MAX_LAG_SEC', 'PENALTY'].includes(name);
            return { name, type: number ? 'NUMBER' : 'VARCHAR2' };
        });
        return [key, { sql, columns, results, javaNames, javaRows,
            rawDigest: digest(results, names), javaDigest: digest(javaRows, javaNames) }];
    }));
}

const projections = Object.fromEntries(Object.entries(scenarios).map(([name, scenario]) => [name, project(scenario)]));
const ab = projections.MAIN_AB;
const valuesFor = (fixture, relation, key) => fixture.get(relation).results.map((row) => row[key]);
deepStrictEqual(Object.fromEntries([...ab].map(([relation, result]) => [relation, result.results.length])), {
    SESSION: 1, VISITS: 2, TASKS: 4, EVENTS: 4, STATIONS: 2, LOCATIONS: 2, EXAMS: 3, OFFERINGS: 4,
    CAPACITY_WINDOWS: 2, OFFERING_WINDOWS: 5, TRAVEL: 2, RULES: 1,
});
deepStrictEqual(valuesFor(ab, 'VISITS', 'VISIT_ID'), [id(601), id(602)]);
deepStrictEqual(valuesFor(ab, 'TASKS', 'STATUS'), ['COMPLETED', 'PENDING', 'PENDING', 'SKIPPED']);
deepStrictEqual(valuesFor(ab, 'EVENTS', 'EVENT_TYPE'), ['ARRIVED', 'LOCATION_OBSERVED', 'ARRIVED', 'LOCATION_OBSERVED']);
deepStrictEqual(valuesFor(ab, 'OFFERING_WINDOWS', 'WINDOW_KIND'), ['ALLOW', 'ALLOW', 'BLOCK', 'ALLOW', 'ALLOW']);
deepStrictEqual(valuesFor(ab, 'CAPACITY_WINDOWS', 'CAPACITY'), [2, 1]);
deepStrictEqual(valuesFor(ab, 'TRAVEL', 'RECORD_KIND'), ['EDGE', 'EDGE']);
deepStrictEqual(valuesFor(projections.MAIN_ABC, 'VISITS', 'VISIT_ID'), [id(601), id(602), id(603)]);
deepStrictEqual(valuesFor(projections.MAIN_ABC, 'TASKS', 'STATUS').at(-1), 'CANCELLED');
for (const relation of ['VISITS', 'TASKS', 'EVENTS', 'CAPACITY_WINDOWS', 'OFFERING_WINDOWS']) {
    deepStrictEqual(projections.GAP_A.get(relation).results.length, 0);
}
deepStrictEqual(projections.GAP_A.get('SESSION').results[0].STARTS_AT, null);
deepStrictEqual(ab.get('VISITS').javaRows.map((row) => row.SUBJECT_REF), ['synthetic-subject-1', 'synthetic-subject-2']);

function whereKeys(table, row) {
    return table.key.map((name) => col(name) + ' = ' + sqlValue(
        table.columns.find((column) => column.name === name).type, row[name])).join(' AND ');
}
function clearLocally() {
    db.exec(localDml(updateCalendar(true) + deletes));
}

db.exec('BEGIN');
clearLocally();
assertAllTablesLocal(false);
db.exec('ROLLBACK');
assertAllTablesLocal(true);
db.exec('BEGIN');
clearLocally();
db.exec('COMMIT');
assertAllTablesLocal(false);
db.close();

const names = [...tables.keys()].sort();
const startSql = (approval) => '-- Generated by prepare.mjs from fixture-data.mjs and the test DDL.\n'
    + '-- Run only after separate approval in a fresh, dedicated worksheet or SQL*Plus session.\n'
    + 'WHENEVER OSERROR EXIT FAILURE ROLLBACK\nWHENEVER SQLERROR EXIT FAILURE ROLLBACK\n'
    + 'SET AUTOCOMMIT OFF\nSET SERVEROUTPUT ON\nSET SQLBLANKLINES ON\nSET VERIFY OFF\nSET DEFINE ON\n'
    + (approval ? 'DEFINE HC_SYNTHETIC_APPROVAL = NOT_APPROVED\n' : '') + '\n';

function requireContext(account) {
    return "  IF NVL(UPPER(SYS_CONTEXT('USERENV','DB_NAME')), '#') <> 'ORCL'\n"
        + "     OR NVL(LOWER(SYS_CONTEXT('USERENV','DB_UNIQUE_NAME')), '#') <> 'orcl'\n"
        + "     OR NVL(LOWER(SYS_CONTEXT('USERENV','CON_NAME')), '#') <> 'orcl'\n"
        + "     OR NVL(UPPER(SYS_CONTEXT('USERENV','SERVICE_NAME')), '#') NOT IN ('ORCL','SYS$USERS')\n"
        + "     OR NVL(SYS_CONTEXT('USERENV','ISDBA'), '#') <> 'FALSE'\n"
        + "     OR SYS_CONTEXT('USERENV','PROXY_USER') IS NOT NULL\n"
        + "     OR NVL(SYS_CONTEXT('USERENV','SESSION_USER'), '#') <> " + q(account) + '\n'
        + "     OR NVL(SYS_CONTEXT('USERENV','CURRENT_SCHEMA'), '#') <> " + q(account) + " THEN\n"
        + "    RAISE_APPLICATION_ERROR(-20700, 'STOP: wrong database, owner or account');\n  END IF;\n"
        + "  SELECT COUNT(*) INTO n FROM NLS_SESSION_PARAMETERS WHERE PARAMETER = 'NLS_CALENDAR' AND VALUE = 'GREGORIAN';\n"
        + "  IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20701, 'STOP: Gregorian NLS_CALENDAR required'); END IF;\n"
        + "  SELECT RAWTOHEX(STANDARD_HASH('abc', 'SHA256')) INTO actual_hash FROM DUAL;\n"
        + '  IF actual_hash <> ' + q(sha256('abc')) + " THEN\n"
        + "    RAISE_APPLICATION_ERROR(-20702, 'STOP: incompatible fixture hash encoding');\n  END IF;\n";
}

const nameList = (list) => Array.from({ length: Math.ceil(list.length / 6) }, (_, group) =>
    list.slice(group * 6, group * 6 + 6).map(q).join(', ')).join(',\n      ');

const ownerGuard = ownerFile('00_execution_guard.sql');
const ownerIsolation = requireMatch(ownerGuard.match(/  SELECT COUNT\(\*\) INTO n FROM SESSION_PRIVS[\s\S]*?(?=\r?\nEND;\r?\n\/)/),
    'Cannot locate established owner isolation checks')[0].replace(/\r/g, '') + '\n';

function ensureShape() {
    return "  SELECT COUNT(*) INTO n FROM USER_TABLES;\n"
        + "  IF n <> 28 THEN RAISE_APPLICATION_ERROR(-20703, 'STOP: unexpected number of test tables'); END IF;\n"
        + '  SELECT COUNT(*) INTO n FROM USER_TABLES WHERE TABLE_NAME IN (\n      ' + nameList(names) + ');\n'
        + "  IF n <> 28 THEN RAISE_APPLICATION_ERROR(-20704, 'STOP: unexpected test table names'); END IF;\n"
        + '  SELECT COUNT(*) INTO n FROM USER_CONSTRAINTS;\n'
        + "  IF n <> 555 THEN RAISE_APPLICATION_ERROR(-20705, 'STOP: unexpected test constraint count'); END IF;\n"
        + "  SELECT COUNT(*) INTO n FROM USER_CONSTRAINTS WHERE STATUS <> 'ENABLED' OR VALIDATED <> 'VALIDATED'\n"
        + "    OR (CONSTRAINT_TYPE = 'R' AND NVL(R_OWNER, '#') <> 'HEALTH_CHECK_TEST');\n"
        + "  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20706, 'STOP: invalid constraint or external FK'); END IF;\n"
        + '  SELECT COUNT(*) INTO n FROM USER_INDEXES;\n'
        + "  IF n <> 111 THEN RAISE_APPLICATION_ERROR(-20707, 'STOP: unexpected test index count'); END IF;\n"
        + "  SELECT COUNT(*) INTO n FROM USER_INDEXES WHERE STATUS <> 'VALID';\n"
        + "  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20708, 'STOP: invalid test index'); END IF;\n"
        + "  SELECT COUNT(*) INTO n FROM USER_TAB_PRIVS_MADE WHERE PRIVILEGE = 'REFERENCES';\n"
        + "  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20715, 'STOP: test table REFERENCES grant'); END IF;\n"
        + "  SELECT COUNT(*) INTO n FROM USER_COL_PRIVS_MADE WHERE PRIVILEGE = 'REFERENCES';\n"
        + "  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20716, 'STOP: test column REFERENCES grant'); END IF;\n"
        + "  SELECT COUNT(*) INTO n FROM ALL_CONSTRAINTS WHERE CONSTRAINT_TYPE = 'R' AND OWNER <> USER AND R_OWNER = USER;\n"
        + "  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20717, 'STOP: visible incoming foreign key'); END IF;\n"
        + "  SELECT COUNT(*) INTO n FROM ALL_TRIGGERS WHERE TABLE_OWNER = 'HEALTH_CHECK_TEST';\n"
        + "  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20718, 'STOP: trigger on a test table'); END IF;\n"
        + "  SELECT COUNT(*) INTO n FROM ALL_POLICIES WHERE OBJECT_OWNER = 'HEALTH_CHECK_TEST';\n"
        + "  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20719, 'STOP: row access policy on a test object'); END IF;\n"
        + ownerIsolation;
}

function lockTables() {
    return '  LOCK TABLE\n    ' + names.map(qualified).join(',\n    ') + '\n  IN EXCLUSIVE MODE NOWAIT;\n';
}

const commonDeclarations = '  n NUMBER;\n  actual_hash VARCHAR2(64);\n';
const expect = "  PROCEDURE expect(p_name VARCHAR2, p_count NUMBER, p_hash VARCHAR2) IS\n"
    + "  BEGIN\n    IF n <> p_count OR NVL(actual_hash, '-') <> NVL(p_hash, '-') THEN\n"
    + "      RAISE_APPLICATION_ERROR(-20711, 'FAIL: count or SHA-256 mismatch for ' || p_name);\n"
    + '    END IF;\n  END;\n';

const empty = '  PROCEDURE verify_empty IS\n  BEGIN\n' + names.map((name) =>
    '    SELECT COUNT(*) INTO n FROM ' + qualified(name) + ' WHERE ROWNUM = 1;\n'
    + "    IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20710, 'STOP: test table is not empty: " + name + "'); END IF;\n"
).join('') + '  END;\n';

function checkScope(label, statement, columns, count, hash) {
    if (count === 0) {
        return '    SELECT COUNT(*), CAST(NULL AS VARCHAR2(64)) INTO n, actual_hash\n'
            + '    FROM (' + statement + ') q;\n    expect(' + q(label) + ', 0, NULL);\n';
    }
    return hashSql(statement, columns) + '\n    expect(' + q(label) + ', ' + count + ', '
        + (hash ? q(hash) : 'NULL') + ');\n';
}

const populated = '  PROCEDURE verify_fixture IS\n  BEGIN\n' + names.map((name) => {
    const table = tables.get(name);
    const expected = hashes[name];
    if (!expected.count) {
        return '    SELECT COUNT(*) INTO n FROM ' + qualified(name) + ' WHERE ROWNUM = 1;\n'
            + '    actual_hash := NULL;\n    expect(' + q(name) + ', 0, NULL);\n';
    }
    return checkScope(name, 'SELECT ' + table.columns.map(({ name }) => col(name)).join(', ')
        + '\n      FROM ' + qualified(name), table.columns, expected.count, expected.sha256);
}).join('') + '  END;\n';

const approvalCheck = (operation) => "  IF NVL(TRIM('&&HC_SYNTHETIC_APPROVAL'), '#') <> " + q(operation + '_' + batchCode) + " THEN\n"
    + "    RAISE_APPLICATION_ERROR(-20712, 'STOP: synthetic batch operation not approved');\n  END IF;\n";

const onError = 'EXCEPTION\n  WHEN OTHERS THEN\n    ROLLBACK;\n    RAISE;\nEND;\n/\n';
const ownerBegin = (mutating) => 'BEGIN\n  SET TRANSACTION ' + (mutating ? 'READ WRITE' : 'READ ONLY') + ';\n'
    + requireContext(OWNER) + ensureShape() + (mutating ? lockTables() : '');
const finish = (message, commit = false) => (commit ? '  COMMIT;\n' : '  ROLLBACK;\n')
    + '  DBMS_OUTPUT.PUT_LINE(' + q('PASS: ' + message) + ');\n' + onError;

const artifacts = new Map();
artifacts.set('01_preflight.sql', startSql(false) + 'DECLARE\n' + commonDeclarations + empty
    + ownerBegin(false) + '  verify_empty;\n' + finish('isolated owner, validated schema and 28 empty tables'));

const ownerWriteBegin = (operation) => 'BEGIN\n  SET TRANSACTION READ WRITE;\n' + approvalCheck(operation)
    + requireContext(OWNER) + lockTables() + ensureShape();

artifacts.set('02_import.sql', startSql(true) + 'DECLARE\n' + commonDeclarations + expect + empty + populated
    + ownerWriteBegin('IMPORT') + '  verify_empty;\n' + insertSql + updateCalendar(false)
    + '  verify_fixture;\n' + finish(batchCode + ' imported, verified and committed', true)
    + 'UNDEFINE HC_SYNTHETIC_APPROVAL\n');
artifacts.set('03_verify_owner.sql', startSql(false) + 'DECLARE\n' + commonDeclarations + expect + populated
    + ownerBegin(false) + '  verify_fixture;\n' + finish(batchCode + ' table counts and hashes'));

const verifyOldReader = ownerFile('scheduler-readiness/04_verify_reader.sql');
const grantChecks = requireMatch(verifyOldReader.match(/SET TRANSACTION READ ONLY;\s*DECLARE\s+n NUMBER;\s*BEGIN\s*([\s\S]*?)\nEND;\s*\/\s*SELECT/),
    'Cannot locate the existing test reader privilege checks')[1];
const sqlChecks = Object.entries(projections).map(([scope, relations]) => {
    const queries = [...relations].map(([key, { sql, results, rawDigest }]) =>
        checkScope(scope + '.' + key, sql.replace(/\s*\r?\n\s*/g, '\n      '),
            ab.get(key).columns, results.length, rawDigest));
    return queries.join('') + "  DBMS_OUTPUT.PUT_LINE('PASS: " + scope + " (12 Repository queries)');\n";
}).join('');
artifacts.set('04_verify_reader.sql', startSql(false) + 'DECLARE\n' + commonDeclarations + expect
    + 'BEGIN\n  SET TRANSACTION READ ONLY;\n' + requireContext('HC_SCHED_TEST_RO')
    + '  ' + grantChecks.replace(/\r/g, '') + '\n' + sqlChecks
    + finish(batchCode + ' 36 Repository SQL assertions across 3 scopes; production probe denied'));

artifacts.set('05_cleanup.sql', startSql(true) + 'DECLARE\n' + commonDeclarations + expect + empty + populated
    + ownerWriteBegin('CLEANUP') + '  verify_fixture;\n' + updateCalendar(true) + deletes
    + '  verify_empty;\n' + finish(batchCode + ' removed and committed after verifying 28 empty tables', true)
    + 'UNDEFINE HC_SYNTHETIC_APPROVAL\n');

const readerChecks = [...artifacts.get('04_verify_reader.sql').matchAll(/expect\('([A-Z_]+\.[A-Z_]+)'/g)]
    .map(([, label]) => label);
const expectedReaderChecks = Object.entries(projections)
    .flatMap(([scope, relations]) => [...relations.keys()].map((relation) => scope + '.' + relation));
deepStrictEqual(readerChecks, expectedReaderChecks, 'Reader SQL must verify every scoped Repository projection');

const expected = { batch: batchCode, source, sourceDigest, tableCounts: hashes, scenarios: {} };
for (const [scenario, relations] of Object.entries(projections)) {
    expected.scenarios[scenario] = {
        sessionId: String(scenarios[scenario].session),
        version: scenarios[scenario].version,
        syntheticAliases: Object.fromEntries(scenarios[scenario].principals.map((principal) => [principal, aliases[principal]])),
        projections: Object.fromEntries([...relations].map(([key, result]) => [key, {
            count: result.results.length,
            rawSqlSha256: result.rawDigest,
            javaFields: result.javaNames,
            javaSha256: result.javaDigest,
        }])),
    };
}
artifacts.set('expected.json', JSON.stringify(expected, null, 2) + '\n');

const write = process.argv.length === 3 && process.argv[2] === '--write';
ok(process.argv.length === 2 || write, 'Run prepare.mjs with no arguments or --write');
for (const [name, contents] of artifacts) {
    const target = fileURLToPath(new URL(name, import.meta.url));
    if (name.endsWith('.sql')) {
        ok(!/^\s*(CREATE|ALTER|DROP|TRUNCATE|GRANT|REVOKE)\s/im.test(contents), name + ' contains DDL or a grant');
        const mutating = ['02_import.sql', '05_cleanup.sql'].includes(name);
        const targets = [...contents.matchAll(/^\s*(?:INSERT INTO|UPDATE|DELETE FROM)\s+([^\s(]+)/gim)]
            .map(([, target]) => target);
        ok(targets.every((target) => target.startsWith(OWNER + '.') && tables.has(target.split('.')[1])),
            name + ' has a mutation outside the expected test tables');
        deepStrictEqual(targets.length > 0, mutating, name + ' mutation scope');
        deepStrictEqual(contents.includes('DEFINE HC_SYNTHETIC_APPROVAL = NOT_APPROVED'), mutating);
        deepStrictEqual([...contents.matchAll(/^  COMMIT;/gm)].length, mutating ? 1 : 0);
        ok(contents.includes('WHEN OTHERS THEN\n    ROLLBACK;\n    RAISE;'));
        ok(contents.split('\n').every((line) => line.length <= 2000), 'SQL client line size exceeded');
    }
    if (write) writeFileSync(target, contents, 'utf8');
    else deepStrictEqual(readFileSync(target, 'utf8').replace(/\r\n/g, '\n'), contents, 'Stale artifact: ' + name);
}
const count = [...tables.values()].reduce((sum, table) => sum + table.rows.length, 0);
console.log('PASS: ' + count + ' rows, ' + insertOrder.length + ' populated tables, 28 table digests, '
    + projectionSql.size + ' Repository queries x ' + Object.keys(projections).length + ' scopes; load/cleanup rollback and regeneration.');

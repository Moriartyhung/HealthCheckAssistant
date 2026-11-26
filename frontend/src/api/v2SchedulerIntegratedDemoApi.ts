import type {CheckResponse, CompleteResponse} from '../types/api'

const statuses = [
  'NEW', 'INITIAL_RUNNING', 'INITIAL_FAILED', 'INITIAL_READY', 'ACTIVE', 'REPLANNING', 'REPLAN_FAILED', 'COMPLETE',
] as const
export type IntegratedDemoStatus = typeof statuses[number]

export interface IntegratedExam {
  taskId: string
  examId: string
  examName: string
}

export interface IntegratedAssignment extends IntegratedExam {
  patientId: string
  occurrenceNo: number
  offeringId: string
  stationId: string
  stationName: string
  startSec: number
  endSec: number
}

export interface IntegratedPatient {
  patientId: string
  patientName: string
  completedCount: number
  totalCount: number
  exams: IntegratedExam[]
  /** Optional exams the synthetic visit declined. They are never scheduled. */
  declinedOptional?: IntegratedExam[]
}

export interface IntegratedDemoView {
  dataClass: 'SYNTHETIC'
  publicationStatus: 'NOT_PUBLISHED'
  epochAt: string
  status: IntegratedDemoStatus
  errorCode: string | null
  planVersion: string | null
  candidateVersion: string | null
  completedCount: number
  totalCount: number
  patients: IntegratedPatient[]
  stations: {id: string; name: string}[]
  assignments: IntegratedAssignment[]
  candidate: IntegratedAssignment[]
  completed: {assignment: IntegratedAssignment; completedSec: number}[]
  solverStatus: string | null
  javaValidation: string | null
}

type Request = (path: string, signal: AbortSignal, headers?: HeadersInit) => Promise<unknown>
const record = (value: unknown): value is Record<string, unknown> => !!value && typeof value === 'object' && !Array.isArray(value)
const string = (value: unknown): value is string => typeof value === 'string' && value.length > 0
const integer = (value: unknown): value is number => typeof value === 'number' && Number.isSafeInteger(value) && value >= 0
const nullableText = (value: unknown) => value === null || string(value)
const assignments = (value: unknown) => Array.isArray(value) && value.every(assignment)

function exam(value: unknown): value is IntegratedExam {
  return record(value) && string(value.taskId) && string(value.examId) && string(value.examName)
}

function patient(value: unknown): value is IntegratedPatient {
  return record(value) && string(value.patientId) && string(value.patientName)
    && integer(value.completedCount) && integer(value.totalCount) && value.completedCount <= value.totalCount
    && Array.isArray(value.exams) && value.exams.length === value.totalCount && value.exams.every(exam)
    && (value.declinedOptional === undefined || (Array.isArray(value.declinedOptional)
      && value.declinedOptional.every(exam)))
}

function assignment(value: unknown): value is IntegratedAssignment {
  return record(value) && ['patientId', 'taskId', 'offeringId', 'examId', 'examName', 'stationId', 'stationName']
    .every(key => string(value[key])) && integer(value.occurrenceNo) && value.occurrenceNo > 0
    && integer(value.startSec) && integer(value.endSec) && value.startSec < value.endSec
}

export function createIntegratedDemoApi(request: Request, submit: Request, invalidResponse: () => Error) {
  function readView(value: unknown): IntegratedDemoView {
    if (!record(value) || value.dataClass !== 'SYNTHETIC' || value.publicationStatus !== 'NOT_PUBLISHED'
      || !string(value.epochAt)
      || !Number.isFinite(Date.parse(value.epochAt)) || !statuses.some(status => status === value.status)
      || !['errorCode', 'planVersion', 'candidateVersion', 'solverStatus', 'javaValidation']
        .every(key => nullableText(value[key]))
      || !integer(value.completedCount) || !integer(value.totalCount) || value.completedCount > value.totalCount
      || !Array.isArray(value.patients) || value.patients.length === 0 || !value.patients.every(patient)
      || !Array.isArray(value.stations) || !value.stations.every(station => record(station) && string(station.id) && string(station.name))
      || !assignments(value.assignments) || !assignments(value.candidate)
      || !Array.isArray(value.completed) || value.completed.length !== value.completedCount
      || !value.completed.every(row => record(row) && assignment(row.assignment) && integer(row.completedSec))) {
      throw invalidResponse()
    }
    const view = value as unknown as IntegratedDemoView
    const owners = new Map(view.patients.flatMap(person => person.exams.map(item => [item.taskId, person.patientId])))
    const completed = view.completed.map(row => row.assignment)
    if (new Set(view.patients.map(person => person.patientId)).size !== view.patients.length
      || view.patients.reduce((sum, person) => sum + person.totalCount, 0) !== view.totalCount
      || owners.size !== view.totalCount
      || new Set(completed.map(item => item.taskId)).size !== view.completedCount
      || view.patients.some(person => completed.filter(item => item.patientId === person.patientId).length !== person.completedCount)
      || [...view.assignments, ...view.candidate, ...completed].some(item => owners.get(item.taskId) !== item.patientId)) {
      throw invalidResponse()
    }
    return view
  }
  const base = '/integrated'
  return {
    async view(signal: AbortSignal) {
      return readView(await request(base, signal))
    },
    async initial(signal: AbortSignal) {
      return readView(await submit(base + '/initial', signal))
    },
    async apply(version: string, signal: AbortSignal) {
      return readView(await submit(base + '/apply', signal, {'X-HC-Demo-Plan-Version':version}))
    },
    async retry(signal: AbortSignal) {
      return readView(await submit(base + '/retry', signal))
    },
    async check(patient: string, station: string, version: string, signal: AbortSignal) {
      const value = await submit(base + '/ws1', signal, {
        'X-HC-Demo-Patient':patient, 'X-HC-Demo-Station':station, 'X-HC-Demo-Plan-Version':version,
      })
      if (!record(value) || typeof value.allowed !== 'boolean' || !string(value.message)
        || !Array.isArray(value.remainingExams) || !value.remainingExams
          .every(exam => record(exam) && string(exam.examId) && string(exam.examName))
        || (value.allowed ? !string(value.code1) : value.code1 !== null)) throw invalidResponse()
      return value as unknown as CheckResponse
    },
    async complete(code1: string, patient: string, station: string, version: string, signal: AbortSignal) {
      const value = await submit(base + '/ws2', signal, {
        'X-HC-Demo-Code':code1, 'X-HC-Demo-Patient':patient, 'X-HC-Demo-Station':station,
        'X-HC-Demo-Plan-Version':version,
      })
      if (!record(value) || value.success !== true || !string(value.message)) throw invalidResponse()
      return value as unknown as CompleteResponse
    },
  }
}

export type IntegratedDemoApi = ReturnType<typeof createIntegratedDemoApi>

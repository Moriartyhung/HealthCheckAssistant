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
  occurrenceNo: number
  offeringId: string
  stationId: string
  stationName: string
  startSec: number
  endSec: number
}

export interface IntegratedDemoView {
  dataClass: 'SYNTHETIC'
  publicationStatus: 'NOT_PUBLISHED'
  patientId: string
  patientName: string
  epochAt: string
  status: IntegratedDemoStatus
  errorCode: string | null
  planVersion: string | null
  candidateVersion: string | null
  completedCount: number
  totalCount: number
  exams: IntegratedExam[]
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

function assignment(value: unknown): value is IntegratedAssignment {
  return record(value) && ['taskId', 'offeringId', 'examId', 'examName', 'stationId', 'stationName']
    .every(key => string(value[key])) && integer(value.occurrenceNo) && value.occurrenceNo > 0
    && integer(value.startSec) && integer(value.endSec) && value.startSec < value.endSec
}

export function createIntegratedDemoApi(request: Request, submit: Request, invalidResponse: () => Error) {
  function readView(value: unknown): IntegratedDemoView {
    if (!record(value) || value.dataClass !== 'SYNTHETIC' || value.publicationStatus !== 'NOT_PUBLISHED'
      || !string(value.patientId) || !string(value.patientName) || !string(value.epochAt)
      || !Number.isFinite(Date.parse(value.epochAt)) || !statuses.some(status => status === value.status)
      || !['errorCode', 'planVersion', 'candidateVersion', 'solverStatus', 'javaValidation']
        .every(key => nullableText(value[key]))
      || !integer(value.completedCount) || !integer(value.totalCount) || value.completedCount > value.totalCount
      || !Array.isArray(value.exams) || value.exams.length !== value.totalCount
      || !value.exams.every(exam => record(exam) && string(exam.taskId) && string(exam.examId) && string(exam.examName))
      || new Set(value.exams.map(exam => exam.taskId)).size !== value.totalCount
      || !Array.isArray(value.stations) || !value.stations.every(station => record(station) && string(station.id) && string(station.name))
      || !assignments(value.assignments) || !assignments(value.candidate)
      || !Array.isArray(value.completed) || value.completed.length !== value.completedCount
      || !value.completed.every(row => record(row) && assignment(row.assignment) && integer(row.completedSec))) {
      throw invalidResponse()
    }
    return value as unknown as IntegratedDemoView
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
    async complete(code1: string, signal: AbortSignal) {
      const value = await submit(base + '/ws2', signal, {'X-HC-Demo-Code':code1})
      if (!record(value) || value.success !== true || !string(value.message)) throw invalidResponse()
      return value as unknown as CompleteResponse
    },
  }
}

export type IntegratedDemoApi = ReturnType<typeof createIntegratedDemoApi>

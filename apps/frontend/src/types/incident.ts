export const INCIDENT_STATUSES = ['NEW', 'TRIAGED', 'INVESTIGATING', 'COMPLETED', 'FAILED'] as const
export type IncidentStatus = (typeof INCIDENT_STATUSES)[number]

export const INCIDENT_SEVERITIES = ['high', 'medium', 'low'] as const
export type IncidentSeverity = (typeof INCIDENT_SEVERITIES)[number]

export const INCIDENT_SOURCES = ['pagerduty', 'manual', 'webhook', 'mock'] as const
export type IncidentSource = (typeof INCIDENT_SOURCES)[number]

export const ALERT_STATUSES = ['firing', 'resolved'] as const
export type AlertStatus = (typeof ALERT_STATUSES)[number]

/** 紧急度/优先级后端取值未完全固定，用可扩展字符串并保留常用字面量提示。 */
export type IncidentUrgency = 'immediate' | 'high' | 'medium' | 'low' | (string & {})
export type IncidentPriority = 'P0' | 'P1' | 'P2' | 'P3' | (string & {})

export interface Incident {
  id: number
  title: string
  severity: IncidentSeverity
  urgency: IncidentUrgency
  priority: IncidentPriority
  serviceName: string
  status: IncidentStatus
  source: IncidentSource
  /** 事故组键（GRP-<最小事故 id>）；未成组为 null。 */
  incidentGroup?: string | null
  /** 症状事故指向根因事故 id；根因/未成组为 null。 */
  parentIncidentId?: number | null
  fingerprint: string
  summary: string | null
  rootCause: string | null
  nextSteps: string | null
  runbookLink: string | null
  startedAt: string
  resolvedAt: string | null
  reviewStatus: string | null
  reviewNote: string | null
  reviewer: string | null
  reviewedAt: string | null
  createdAt: string
  updatedAt: string
}

export interface Alert {
  id: number
  incidentId: number
  source: string
  alertName: string
  rawPayload: string
  status: AlertStatus
  receivedAt: string
  resolvedAt: string | null
  fingerprint: string
}

export type IncidentGroupMap = Record<IncidentStatus, Incident[]>

export interface IncidentListResult {
  total: number
  groups: IncidentGroupMap
}

export interface IncidentDetailResult {
  incident: Incident
  alerts: Alert[]
}

export interface AlertListResult {
  alerts: Alert[]
}

export interface CreateIncidentPayload {
  title: string
  severity: IncidentSeverity
  urgency?: string
  priority?: string
  serviceName: string
  summary?: string
}

export interface UpdateIncidentStatusPayload {
  status: IncidentStatus
}

export interface UpdateIncidentSummaryPayload {
  summary: string
  rootCause?: string
  nextSteps?: string
}

/** 人工复核结论：accepted=采纳（结论正确）/ deviated=有偏差。 */
export type ReviewDecision = 'accepted' | 'deviated'

export interface SubmitReviewPayload {
  decision: ReviewDecision
  note?: string
  reviewer?: string
}

export const REVIEW_STATUS_LABELS: Record<string, string> = {
  pending: '待复核',
  accepted: '已采纳',
  deviated: '有偏差'
}

export interface WebhookAck {
  incidentId: number
  incident: Incident
  alertCount: number
}

export interface IncidentFilters {
  status?: IncidentStatus
  service?: string
}

export const INCIDENT_STATUS_LABELS: Record<IncidentStatus, string> = {
  NEW: '待诊断',
  TRIAGED: '待分诊',
  INVESTIGATING: '诊断中',
  COMPLETED: '已完成',
  FAILED: '已失败'
}

export const INCIDENT_SEVERITY_LABELS: Record<IncidentSeverity, string> = {
  high: '高',
  medium: '中',
  low: '低'
}

export const INCIDENT_SOURCE_LABELS: Record<IncidentSource, string> = {
  pagerduty: 'PagerDuty',
  manual: '手动录入',
  webhook: 'Webhook',
  mock: '模拟数据'
}

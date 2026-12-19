import type {
  AlertListResult,
  Incident,
  CreateIncidentPayload,
  IncidentDetailResult,
  IncidentFilters,
  IncidentListResult,
  ReviewDecision,
  SubmitReviewPayload,
  UpdateIncidentStatusPayload,
  UpdateIncidentSummaryPayload,
  WebhookAck
} from '@/types/incident'
import type {
  Connector,
  DataQueryResult,
  LogsQueryPayload,
  MetricsQueryPayload
} from '@/types/connector'
import type {
  DiagnosisReport,
  DiagnosisStep,
  EvidenceItem,
  FunnelView,
  TopologyView
} from '@/types/forensics'
import type { NotificationListResult } from '@/types/notification'
import type { DiagnosisMethod, DiagnosisTaskView } from '@/types/diagnosis'
import type {
  TopologyCurrentView,
  TopologySavePayload,
  TopologySyncResult,
  TopologyVersionView
} from '@/types/topology'

export type {
  Alert,
  AlertListResult,
  CreateIncidentPayload,
  Incident,
  IncidentDetailResult,
  IncidentFilters,
  IncidentGroupMap,
  IncidentListResult,
  IncidentSeverity,
  IncidentSource,
  IncidentStatus,
  ReviewDecision,
  SubmitReviewPayload,
  UpdateIncidentStatusPayload,
  UpdateIncidentSummaryPayload,
  WebhookAck
} from '@/types/incident'
export type {
  Connector,
  ConnectorCategory,
  ConnectorStatus,
  DataQueryResult,
  LogsQueryPayload,
  MetricsQueryPayload
} from '@/types/connector'
export type {
  DiagnosisReport,
  DiagnosisStep,
  EvidenceItem,
  FunnelView,
  TopologyView
} from '@/types/forensics'
export type {
  NotificationChannel,
  NotificationListResult,
  NotificationRecord,
  NotificationStatus
} from '@/types/notification'
export type { DiagnosisMethod, DiagnosisTaskView } from '@/types/diagnosis'
export type {
  TopologyCurrentView,
  TopologyEdgeView,
  TopologyNodeView,
  TopologySaveEdge,
  TopologySaveNode,
  TopologySavePayload,
  TopologySyncResult,
  TopologySyncState,
  TopologyVersionView
} from '@/types/topology'

export interface ApiEnvelope<T> {
  code: number
  message: string
  data: T | null
}

/** 统一请求封装：解包 {code,message,data}，code !== 0 或 HTTP 失败一律抛错。 */
export async function apiRequest<T>(method: string, path: string, body?: unknown): Promise<T> {
  const init: RequestInit = { method, headers: { 'Content-Type': 'application/json' } }
  if (body !== undefined) {
    init.body = JSON.stringify(body)
  }
  const res = await fetch(path, init)
  let envelope: ApiEnvelope<T> | null = null
  try {
    envelope = (await res.json()) as ApiEnvelope<T>
  } catch {
    envelope = null
  }
  if (!res.ok || !envelope || envelope.code !== 0) {
    throw new Error(envelope?.message || 'HTTP ' + res.status)
  }
  return envelope.data as T
}

export async function apiGet<T>(path: string): Promise<T> {
  return apiRequest<T>('GET', path)
}

export async function apiPost<T>(path: string, body?: unknown): Promise<T> {
  return apiRequest<T>('POST', path, body)
}

export async function apiPut<T>(path: string, body?: unknown): Promise<T> {
  return apiRequest<T>('PUT', path, body)
}

export async function apiPatch<T>(path: string, body?: unknown): Promise<T> {
  return apiRequest<T>('PATCH', path, body)
}

/** 把未知异常转成可展示的文案。 */
export function toMessage(err: unknown): string {
  return err instanceof Error ? err.message : String(err)
}

export interface HealthData {
  status: string
  service: string
  dbConfigured: boolean
  agentReachable: boolean
  agentBaseUrl: string
}

function buildQuery(filters?: IncidentFilters): string {
  const params = new URLSearchParams()
  if (filters?.status) params.set('status', filters.status)
  if (filters?.service) params.set('service', filters.service)
  const qs = params.toString()
  return qs ? '?' + qs : ''
}

export const api = {
  health: () => apiGet<HealthData>('/api/health'),
  incidents: {
    list: (filters?: IncidentFilters) => apiGet<IncidentListResult>('/api/incidents' + buildQuery(filters)),
    detail: (id: number | string) => apiGet<IncidentDetailResult>('/api/incidents/' + id),
    create: (payload: CreateIncidentPayload) => apiPost<{ incident: Incident }>('/api/incidents', payload),
    updateStatus: (id: number | string, status: UpdateIncidentStatusPayload['status']) =>
      apiPatch<{ incident: Incident }>('/api/incidents/' + id + '/status', { status }),
    updateSummary: (id: number | string, payload: UpdateIncidentSummaryPayload) =>
      apiPatch<{ incident: Incident }>('/api/incidents/' + id + '/summary', payload),
    /** 提交人工复核结论；失败时后端返回 400 + message（如「有偏差时必须填写备注」）。 */
    review: (id: number | string, payload: SubmitReviewPayload) =>
      apiPost<{ incident: Incident }>('/api/incidents/' + id + '/review', payload),
    /** 提交诊断任务；Python 不可达时接口仍返回 200，但任务 status=FAILED 且 error 有原因。 */
    diagnose: (id: number | string, method: DiagnosisMethod = 'agent') =>
      apiPost<DiagnosisTaskView>('/api/incidents/' + id + '/diagnoses', { method })
  },
  alerts: {
    list: (incidentId: number | string) => apiGet<AlertListResult>('/api/alerts?incidentId=' + incidentId)
  },
  notifications: {
    /** 通知记录倒序列表；传 incidentId 时只返回该事故的记录。 */
    list: (incidentId?: number | string) =>
      apiGet<NotificationListResult>(
        '/api/notifications' + (incidentId !== undefined ? '?incidentId=' + incidentId : '')
      )
  },
  webhook: {
    alertmanager: (payload: unknown) => apiPost<WebhookAck>('/api/webhook/alertmanager', payload)
  },
  connectors: {
    list: () => apiGet<Connector[]>('/api/connectors'),
    detail: (id: number | string) => apiGet<Connector>('/api/connectors/' + id),
    /** config 是 JSON 字符串，不是对象；原样回传后端即可。 */
    updateConfig: (id: number | string, config: string) =>
      apiPut<Connector>('/api/connectors/' + id + '/config', { config }),
    connect: (id: number | string) => apiPost<Connector>('/api/connectors/' + id + '/connect'),
    disconnect: (id: number | string) => apiPost<Connector>('/api/connectors/' + id + '/disconnect'),
    queryMetrics: (payload: MetricsQueryPayload) =>
      apiPost<DataQueryResult>('/api/connectors/metrics/query', payload),
    searchLogs: (payload: LogsQueryPayload) =>
      apiPost<DataQueryResult>('/api/connectors/logs/search', payload)
  },
  topology: {
    /** 当前受管拓扑版本与最近一次部署同步状态。 */
    current: () => apiGet<TopologyCurrentView>('/api/topology/current'),
    /** 保存人工编辑草稿，生成 source=manual 新版本。 */
    save: (payload: TopologySavePayload) => apiPut<TopologyCurrentView>('/api/topology/current', payload),
    /** 历史版本倒序（含节点与边）。 */
    versions: () => apiGet<TopologyVersionView[]>('/api/topology/versions'),
    /** 手动触发服务器部署发现同步；失败后端返回 400 + 可读 message。 */
    sync: () => apiPost<TopologySyncResult>('/api/topology/sync'),
    /** 回滚到目标版本（复制生成新版本）。 */
    rollback: (id: number | string) =>
      apiPost<TopologyCurrentView>('/api/topology/versions/' + id + '/rollback')
  },
  forensics: {
    /** 最新诊断报告；无报告时后端返回 null（不是错误）。 */
    report: (id: number | string) => apiGet<DiagnosisReport | null>('/api/incidents/' + id + '/report'),
    /** 证据账本：扁平列表，每条带 supports 立场（support / rule_out / not_obtained）。 */
    evidence: (id: number | string) => apiGet<EvidenceItem[]>('/api/incidents/' + id + '/evidence'),
    /** 事故服务拓扑（受管拓扑版本 + 根因/告警叠加）；available=false 时 error 给出原因。 */
    topology: (id: number | string) => apiGet<TopologyView>('/api/incidents/' + id + '/topology'),
    /** 告警漏斗：同簇告警的次生剥离与候选归并。 */
    funnel: (id: number | string) => apiGet<FunnelView>('/api/incidents/' + id + '/funnel'),
    /** 调查步骤：实时诊断工具调用或由历史报告还原的步骤时间线。 */
    steps: (id: number | string) => apiGet<DiagnosisStep[]>('/api/incidents/' + id + '/steps')
  }
}

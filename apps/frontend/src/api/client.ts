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
  CreateConnectorPayload,
  DataQueryResult,
  LogsQueryPayload,
  MetricsQueryPayload,
  RoutePreflightPayload,
  RoutePreflightView,
  RoutesView
} from '@/types/connector'
import type { OnboardingView } from '@/types/onboarding'
import type {
  LabelMappingView,
  SaveLabelMappingPayload,
  ServiceCatalogView
} from '@/types/serviceCatalog'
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
  AcceptInviteResult,
  CreatedInviteView,
  InvitePreview,
  OrgInviteView,
  RegisterPayload
} from '@/types/auth'
import type {
  CandidateConfirmPayload,
  CandidateConfirmResult,
  CandidateImportPayload,
  TopologyCandidateView,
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
  ConnectorConfigField,
  ConnectorStatus,
  DataQueryResult,
  LogsQueryPayload,
  MetricsQueryPayload,
  RoutePreflightPayload,
  RoutePreflightQuery,
  RoutePreflightSample,
  RoutePreflightTarget,
  RoutePreflightProbe,
  RoutePreflightView,
  RoutesView
} from '@/types/connector'
export type {
  ConnectorStep,
  OnboardingView,
  TopologyStep
} from '@/types/onboarding'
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
  CandidateConfirmPayload,
  CandidateConfirmResult,
  CandidateImportPayload,
  TopologyCandidateView,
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

/** 请求头注入的认证信息；由 auth store 维护，401 时触发回调。 */
export interface AuthHeaders {
  token: string
  orgId: number | null
}

let authHeaders: AuthHeaders = { token: '', orgId: null }
let onUnauthorized: (() => void) | null = null

export function setAuthSession(headers: AuthHeaders) {
  authHeaders = { token: headers.token || '', orgId: headers.orgId ?? null }
}

export function setUnauthorizedHandler(handler: (() => void) | null) {
  onUnauthorized = handler
}

function buildHeaders(extra?: Record<string, string>): Record<string, string> {
  const headers: Record<string, string> = { 'Content-Type': 'application/json', ...(extra || {}) }
  if (authHeaders.token) {
    headers['Authorization'] = 'Bearer ' + authHeaders.token
  }
  if (authHeaders.orgId !== null) {
    headers['X-Org-Id'] = String(authHeaders.orgId)
  }
  return headers
}

/** 统一请求封装：解包 {code,message,data}，code !== 0 或 HTTP 失败一律抛错；40101 触发登出跳转。 */
export async function apiRequest<T>(method: string, path: string, body?: unknown): Promise<T> {
  const init: RequestInit = { method, headers: buildHeaders() }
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
  if (res.status === 401 || envelope?.code === 40101) {
    if (onUnauthorized) onUnauthorized()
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

export async function apiDelete<T>(path: string): Promise<T> {
  return apiRequest<T>('DELETE', path)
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
  auth: {
    login: (username: string, password: string) =>
      apiPost<import('@/types/auth').LoginResult>('/api/auth/login', { username, password }),
    register: (payload: RegisterPayload) =>
      apiPost<import('@/types/auth').LoginResult>('/api/auth/register', payload),
    logout: () => apiPost<{ ok: boolean }>('/api/auth/logout'),
    me: () => apiGet<import('@/types/auth').MeResult>('/api/auth/me'),
    orgs: () => apiGet<import('@/types/auth').OrgView[]>('/api/orgs'),
    createOrg: (name: string) => apiPost<{ id: number; name: string; slug: string }>('/api/orgs', { name }),
    members: (orgId: number | string) =>
      apiGet<import('@/types/auth').OrgMemberView[]>('/api/orgs/' + orgId + '/members'),
    addMember: (orgId: number | string, username: string, role: string) =>
      apiPost<import('@/types/auth').OrgMemberView>('/api/orgs/' + orgId + '/members', { username, role }),
    updateMemberRole: (orgId: number | string, userId: number | string, role: string) =>
      apiPatch<{ userId: number; role: string }>('/api/orgs/' + orgId + '/members/' + userId, { role }),
    removeMember: (orgId: number | string, userId: number | string) =>
      apiDelete<{ ok: boolean }>('/api/orgs/' + orgId + '/members/' + userId),
    invites: (orgId: number | string) =>
      apiGet<OrgInviteView[]>('/api/orgs/' + orgId + '/invites'),
    createInvite: (orgId: number | string, role: string, expiresInDays: number) =>
      apiPost<CreatedInviteView>('/api/orgs/' + orgId + '/invites', { role, expiresInDays }),
    revokeInvite: (orgId: number | string, inviteId: number | string) =>
      apiDelete<{ ok: boolean }>('/api/orgs/' + orgId + '/invites/' + inviteId),
    previewInvite: (code: string) =>
      apiGet<InvitePreview>('/api/invites/' + encodeURIComponent(code.trim())),
    acceptInvite: (code: string) =>
      apiPost<AcceptInviteResult>('/api/invites/' + encodeURIComponent(code.trim()) + '/accept')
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
    /** 创建连接器实例（同适配器类型可多实例）；需要管理员角色。 */
    create: (payload: CreateConnectorPayload) => apiPost<Connector>('/api/connectors', payload),
    queryMetrics: (payload: MetricsQueryPayload) =>
      apiPost<DataQueryResult>('/api/connectors/metrics/query', payload),
    searchLogs: (payload: LogsQueryPayload) =>
      apiPost<DataQueryResult>('/api/connectors/logs/search', payload),
    /** 当前组织各能力的数据源路由与可选适配器。 */
    routes: () => apiGet<RoutesView>('/api/connectors/routes'),
    /** 切换当前组织路由（能力 -> 适配器类型或 auto）；需要管理员角色。 */
    updateRoutes: (routes: Record<string, string>) =>
      apiPut<RoutesView>('/api/connectors/routes', routes),
    /** 路由切换预检（只读）：目标探测 + 当前/目标试查对比；需要管理员角色。 */
    preflightRoutes: (payload: RoutePreflightPayload) =>
      apiPost<RoutePreflightView>('/api/connectors/routes/preflight', payload)
  },
  onboarding: {
    /** 首次引导状态（只读，按当前登录组织）。 */
    status: () => apiGet<OnboardingView>('/api/onboarding')
  },
  serviceCatalog: {
    /** 服务目录（来自受管拓扑 active 节点，含映射摘要与来源版本）。 */
    catalog: () => apiGet<ServiceCatalogView>('/api/service-catalog'),
    /** 某服务的全部标签映射（跨适配器）。 */
    mappings: (serviceName: string) =>
      apiGet<LabelMappingView[]>('/api/service-catalog/services/' + encodeURIComponent(serviceName) + '/mappings'),
    /** 保存映射（upsert；admin/editor）。 */
    save: (payload: SaveLabelMappingPayload) =>
      apiPost<LabelMappingView>('/api/service-catalog/mappings', payload),
    /** 删除映射（仅管理员）。 */
    remove: (id: number | string) => apiDelete<null>('/api/service-catalog/mappings/' + id)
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
      apiPost<TopologyCurrentView>('/api/topology/versions/' + id + '/rollback'),
    /** 导入外部候选拓扑（admin/editor），返回候选与与当前版本的差异。 */
    importCandidate: (payload: CandidateImportPayload) =>
      apiPost<TopologyCandidateView>('/api/topology/candidates', payload),
    /** 候选列表（status 可选：pending/applied/discarded）。 */
    candidates: (status?: string) =>
      apiGet<TopologyCandidateView[]>(
        '/api/topology/candidates' + (status ? '?status=' + encodeURIComponent(status) : '')
      ),
    /** 候选详情（差异按当前最新版本重算）。 */
    candidate: (id: number | string) => apiGet<TopologyCandidateView>('/api/topology/candidates/' + id),
    /** 确认应用候选并生成 candidate 新版本。 */
    confirmCandidate: (id: number | string, payload: CandidateConfirmPayload) =>
      apiPost<CandidateConfirmResult>('/api/topology/candidates/' + id + '/confirm', payload),
    /** 丢弃候选（仅待确认状态）。 */
    discardCandidate: (id: number | string) =>
      apiPost<TopologyCandidateView>('/api/topology/candidates/' + id + '/discard')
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

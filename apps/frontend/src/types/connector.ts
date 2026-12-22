export const CONNECTOR_CATEGORIES = [
  'Monitoring',
  'Log',
  'Incident',
  'Orchestration',
  'Code',
  'Communication'
] as const
export type ConnectorCategory = (typeof CONNECTOR_CATEGORIES)[number]

export const CONNECTOR_STATUSES = ['connected', 'mock', 'disconnected'] as const
export type ConnectorStatus = (typeof CONNECTOR_STATUSES)[number]

/** 连接器配置表单字段元数据（后端只返回字段描述，不含配置值）。 */
export interface ConnectorConfigField {
  key: string
  label: string
  type: string
  required: boolean
  secret: boolean
  placeholder?: string
  help?: string
}

/** 路由可选的连接器实例（默认实例 value 为适配器类型，非默认实例为 instance:<id>）。 */
export interface RouteInstanceView {
  connectorId: number
  value: string
  name: string
  adapterType: string
  environment: string
  status: string
  isDefault: boolean
}

/** 当前组织各能力路由、可选适配器与可选实例。 */
export interface RoutesView {
  routes: Record<string, string>
  available: Record<string, string[]>
  /** 旧响应可能缺少该字段；缺失时按空对象处理。 */
  instances?: Record<string, RouteInstanceView[]>
}

/** 创建连接器实例请求。 */
export interface CreateConnectorPayload {
  name: string
  adapterType: string
  environment?: string
  config?: string
}

/** 路由切换预检请求：示例字段可选，缺省由后端使用受控小样本默认值。 */
export interface RoutePreflightPayload {
  capability: string
  source: string
  service?: string
  metric?: string
  keywords?: string[]
  limit?: number
}

/** 查询溯源：实际使用的实例、下发的查询条件、时间窗与耗时（不含配置值）。 */
export interface QueryProvenance {
  adapterType: string
  connectorId?: number | null
  connectorName?: string | null
  environment?: string | null
  query?: string | null
  timeRange?: string | null
  timeRangeDefaulted?: boolean
  latencyMs?: number
  partial?: boolean
  partialReason?: string | null
  fetchedAt?: string | null
}

/** 预检解析到的目标适配器与连接器状态（不含配置值）。 */
export interface RoutePreflightTarget {
  adapterType: string
  name: string
  provider: string
  connectorStatus: string
  mock: boolean
  configured: boolean
  /** 目标连接器实例 ID；未配置或解析不到实例时为 null。 */
  connectorId?: number | null
  /** 目标实例环境标识；未配置时为 null。 */
  environment?: string | null
}

/** 预检目标连通性探测结果。 */
export interface RoutePreflightProbe {
  available: boolean
  error?: string | null
  elapsedMs: number
}

/** 预检试查摘要（当前或目标路由）。 */
export interface RoutePreflightQuery {
  routeSource: string
  source: string
  mock: boolean
  ok: boolean
  error?: string | null
  itemCount: number
  matchCount: number
  truncated: boolean
  durationMs: number
  /** 溯源信息（旧后端可能缺失）。 */
  provenance?: QueryProvenance | null
}

/** 预检实际使用的示例参数。 */
export interface RoutePreflightSample {
  service: string
  metric?: string | null
  limit: number
}

/** 路由切换预检结果（只读）。 */
export interface RoutePreflightView {
  capability: string
  currentSource: string
  targetSource: string
  target: RoutePreflightTarget
  targetProbe: RoutePreflightProbe
  current: RoutePreflightQuery
  candidate: RoutePreflightQuery
  sample: RoutePreflightSample
  switchable: boolean
  blockingReason?: string | null
}

export interface Connector {
  id: number
  name: string
  category: ConnectorCategory
  provider: string
  status: ConnectorStatus
  description: string
  adapterType: string
  /** 环境标识（缺省 default）；同一适配器类型的多个实例靠它区分。 */
  environment?: string
  capabilities: string[]
  /** JSON 字符串，可能包含 *** 掩码；原样回传后端，后端会保留被掩码字段的原值。 */
  config: string
  createdAt: string
  updatedAt: string
  /** 仅 connect 接口返回：探测失败原因。 */
  probeError?: string
  /** 仅 connect 接口返回：探测耗时（毫秒）。 */
  probeElapsedMs?: number
  /** 配置表单元数据；没有结构化字段的适配器为空数组或缺失。 */
  configSchema?: ConnectorConfigField[]
}

/**
 * 数据源查询返回结构。
 * series / logs / traces / serviceStates 的具体形状随连接器实现不同，
 * 这里统一按 unknown 接收，展示层用 countEntries 统一取条目数。
 */
export interface DataQueryResult {
  source: string
  mock: boolean
  series: unknown
  logs: unknown
  traces: unknown
  serviceStates: unknown
  matchCount: number
  truncated: boolean
  error?: string
}

export interface MetricsQueryPayload {
  service: string
  metric: string
  start?: string
  end?: string
  limit?: number
}

export interface LogsQueryPayload {
  service: string
  keywords?: string[]
  start?: string
  end?: string
  limit?: number
}

export const CONNECTOR_STATUS_LABELS: Record<ConnectorStatus, string> = {
  connected: '已连接',
  mock: 'Mock',
  disconnected: '未连接'
}

export const CONNECTOR_CATEGORY_LABELS: Record<ConnectorCategory, string> = {
  Monitoring: '监控',
  Log: '日志',
  Incident: '事故',
  Orchestration: '编排',
  Code: '代码',
  Communication: '通知'
}

/** 能力中文标签（未知能力回退为原始标识）。 */
export const CAPABILITY_LABELS: Record<string, string> = {
  'metrics.query': '指标查询',
  'logs.search': '日志检索',
  'trace.query': '调用链查询',
  'service.state': '服务状态',
  'deploy.history': '部署历史',
  'alerts.query': '告警查询',
  'service.topology': '拓扑与服务目录'
}

/** 尚无真实适配器的能力（骨架/占位，界面需如实标注）。 */
export const SKELETON_CAPABILITIES = new Set(['alerts.query', 'service.topology'])

export function isSkeletonCapability(capability: string): boolean {
  return SKELETON_CAPABILITIES.has(capability)
}

export function capabilityLabel(capability: string): string {
  return CAPABILITY_LABELS[capability] || capability
}

/** 连接器页用户域（与后端 category 枚举解耦，仅前端信息架构使用）。 */
export const CONNECTOR_DOMAINS = [
  { key: 'metrics', label: '指标监控' },
  { key: 'logs', label: '日志' },
  { key: 'trace', label: '调用链与运行状态' },
  { key: 'incident', label: '告警' },
  { key: 'deploy', label: '发布与代码' },
  { key: 'notify', label: '通知' },
  { key: 'orchestration', label: '编排' }
] as const

export type ConnectorDomainKey = (typeof CONNECTOR_DOMAINS)[number]['key']

/** 已知的模拟/骨架适配器类型（不在内置连接器列表中以 connected 呈现）。 */
const MOCK_ADAPTER_TYPES = new Set([
  'trace',
  'service-state',
  'deploy-history',
  'pagerduty',
  'orchestrator',
  'github',
  'feishu'
])

export function isKnownMockAdapter(adapterType: string | undefined | null): boolean {
  return MOCK_ADAPTER_TYPES.has((adapterType || '').trim().toLowerCase())
}

/** 未接入真实源的骨架适配器类型（界面需标注「未接真实源」）。 */
const SKELETON_ADAPTER_TYPES = new Set([
  'alert-source',
  'service-catalog',
  'trace',
  'service-state',
  'deploy-history'
])

export function isSkeletonAdapter(adapterType: string | undefined | null): boolean {
  return SKELETON_ADAPTER_TYPES.has((adapterType || '').trim().toLowerCase())
}

/** 按适配器/能力/category 推断用户域，保证每个连接器只归入一个域。 */
export function connectorDomain(c: {
  adapterType?: string
  category?: string
  capabilities?: string[]
}): ConnectorDomainKey {
  const type = (c.adapterType || '').trim().toLowerCase()
  const category = c.category || ''
  const caps = Array.isArray(c.capabilities) ? c.capabilities : []

  if (category === 'Incident' || type === 'pagerduty') return 'incident'
  if (category === 'Orchestration' || type === 'orchestrator') return 'orchestration'
  if (category === 'Communication' || type === 'feishu') return 'notify'
  if (
    category === 'Code' ||
    caps.includes('deploy.history') ||
    ['docker-deploy', 'github', 'deploy-history'].includes(type)
  ) {
    return 'deploy'
  }
  if (
    category === 'Log' ||
    caps.includes('logs.search') ||
    ['loki', 'logfile', 'ssh-log'].includes(type)
  ) {
    return 'logs'
  }
  if (caps.includes('metrics.query') || type === 'prometheus') return 'metrics'
  if (
    caps.includes('trace.query') ||
    caps.includes('service.state') ||
    ['log-trace', 'trace', 'docker-state', 'service-state'].includes(type)
  ) {
    return 'trace'
  }
  if (category === 'Monitoring') return 'metrics'
  if (category === 'Log') return 'logs'
  return 'metrics'
}

export function connectorDomainLabel(c: {
  adapterType?: string
  category?: string
  capabilities?: string[]
}): string {
  const key = connectorDomain(c)
  return CONNECTOR_DOMAINS.find((d) => d.key === key)?.label || key
}

/** 兼容后端可能返回的未知状态 / 类别，避免页面出现空白标签。 */
export function connectorStatusLabel(status: string): string {
  return CONNECTOR_STATUS_LABELS[status as ConnectorStatus] || status
}

export function connectorCategoryLabel(category: string): string {
  return CONNECTOR_CATEGORY_LABELS[category as ConnectorCategory] || category
}

/** 统计任意形状返回值的条目数：数组取长度，对象取键数量，其余按 0 处理。 */
export function countEntries(value: unknown): number {
  if (Array.isArray(value)) return value.length
  if (value && typeof value === 'object') return Object.keys(value).length
  return 0
}

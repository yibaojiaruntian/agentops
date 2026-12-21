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

/** 当前组织各能力路由与可选适配器。 */
export interface RoutesView {
  routes: Record<string, string>
  available: Record<string, string[]>
}

export interface Connector {
  id: number
  name: string
  category: ConnectorCategory
  provider: string
  status: ConnectorStatus
  description: string
  adapterType: string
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

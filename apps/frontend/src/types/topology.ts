/** 受管服务拓扑：版本、节点、依赖边与同步状态（与后端接口 camelCase 一致）。 */

export interface TopologyNodeView {
  serviceName: string
  displayName?: string | null
  kind?: string | null
  source?: string | null
  locked: boolean
  active: boolean
  firstSeenAt?: string | null
  lastSeenAt?: string | null
}

export interface TopologyEdgeView {
  fromService: string
  toService: string
  source?: string | null
  locked: boolean
}

export interface TopologyVersionView {
  id: number
  versionNo: number
  effectiveFrom: string
  source: string
  note?: string | null
  createdAt: string
  nodes: TopologyNodeView[]
  edges: TopologyEdgeView[]
}

export interface TopologySyncState {
  lastAttemptAt?: string | null
  lastSuccessAt?: string | null
  lastStatus?: string | null
  lastMessage?: string | null
}

export interface TopologyCurrentView {
  version: TopologyVersionView
  sync: TopologySyncState
}

export interface TopologySaveNode {
  serviceName: string
  displayName?: string | null
  kind?: string
  locked?: boolean
  active?: boolean
}

export interface TopologySaveEdge {
  fromService: string
  toService: string
  locked?: boolean
}

export interface TopologySavePayload {
  nodes: TopologySaveNode[]
  edges: TopologySaveEdge[]
  note?: string
  effectiveFrom?: string
}

export interface TopologySyncResult {
  changed: boolean
  added: number
  deactivated: number
  reactivated: number
  discovered: string[]
  message: string
}

export const VERSION_SOURCE_LABELS: Record<string, string> = {
  seed: '初始种子',
  manual: '人工维护',
  deploy_sync: '部署同步',
  rollback: '版本回滚'
}

export const NODE_KIND_LABELS: Record<string, string> = {
  business: '业务服务',
  middleware: '中间件',
  external: '外部依赖'
}

export const NODE_SOURCE_LABELS: Record<string, string> = {
  seed: '种子',
  manual: '人工',
  discovered: '部署发现'
}

export const EDGE_SOURCE_LABELS: Record<string, string> = {
  seed: '种子',
  manual: '人工',
  trace: '遥测'
}

export const SYNC_STATUS_LABELS: Record<string, string> = {
  success: '成功',
  failed: '失败'
}

export function versionSourceLabel(source?: string | null): string {
  if (!source) return '未知'
  return VERSION_SOURCE_LABELS[source] ?? source
}

export function nodeKindLabel(kind?: string | null): string {
  if (!kind) return '未知类型'
  return NODE_KIND_LABELS[kind] ?? kind
}

export function nodeSourceLabel(source?: string | null): string {
  if (!source) return '待保存'
  return NODE_SOURCE_LABELS[source] ?? source
}

export function edgeSourceLabel(source?: string | null): string {
  if (!source) return '未知'
  return EDGE_SOURCE_LABELS[source] ?? source
}

export function syncStatusLabel(status?: string | null): string {
  if (!status) return '尚未同步'
  return SYNC_STATUS_LABELS[status] ?? status
}

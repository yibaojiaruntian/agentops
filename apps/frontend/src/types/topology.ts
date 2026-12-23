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

/** 外部候选拓扑：导入节点输入（与后端 CandidateNodeInput 一致）。 */
export interface CandidateNodeInput {
  serviceName: string
  displayName?: string | null
  kind?: string | null
}

/** 外部候选拓扑：导入依赖边输入。 */
export interface CandidateEdgeInput {
  fromService: string
  toService: string
}

/** 导入外部候选请求体。 */
export interface CandidateImportPayload {
  source: string
  note?: string
  nodes: CandidateNodeInput[]
  edges: CandidateEdgeInput[]
}

/** 差异中的节点项。 */
export interface CandidateNodeDiff {
  serviceName: string
  displayName?: string | null
  kind?: string | null
  baselineKind?: string | null
  reason?: string | null
}

/** 差异中的依赖边项。 */
export interface CandidateEdgeDiff {
  fromService: string
  toService: string
  key?: string
}

/** 候选与当前最新版本的差异分组。 */
export interface CandidateDiff {
  addedNodes: CandidateNodeDiff[]
  reactivatedNodes: CandidateNodeDiff[]
  changedNodes: CandidateNodeDiff[]
  deactivatedNodes: CandidateNodeDiff[]
  blockedNodes: CandidateNodeDiff[]
  addedEdges: CandidateEdgeDiff[]
  retainedEdges: CandidateEdgeDiff[]
}

/** 候选视图（含差异与状态）。 */
export interface TopologyCandidateView {
  id: number
  source: string
  note?: string | null
  status: string
  appliedVersionId?: number | null
  createdAt: string
  diff: CandidateDiff
  baselineVersionNo?: number | null
}

/** 确认应用候选请求体（字段可选，缺省由后端按全接受处理）。 */
export interface CandidateConfirmPayload {
  applyAddedNodes?: boolean
  applyReactivatedNodes?: boolean
  applyDeactivatedNodes?: boolean
  applyChangedNodes?: boolean
  applyAddedEdges?: boolean
  excludeNodes?: string[]
  excludeEdges?: string[]
  note?: string
}

/** 确认应用候选响应：候选（已应用）+ 新版本。 */
export interface CandidateConfirmResult {
  candidate: TopologyCandidateView
  version: TopologyVersionView
}

export const CANDIDATE_STATUS_LABELS: Record<string, string> = {
  pending: '待确认',
  applied: '已应用',
  discarded: '已丢弃'
}

export function candidateStatusLabel(status?: string | null): string {
  if (!status) return '未知'
  return CANDIDATE_STATUS_LABELS[status] ?? status
}

export const VERSION_SOURCE_LABELS: Record<string, string> = {
  seed: '初始种子',
  manual: '人工维护',
  deploy_sync: '部署同步',
  rollback: '版本回滚',
  candidate: '候选确认'
}

export const NODE_KIND_LABELS: Record<string, string> = {
  business: '业务服务',
  middleware: '中间件',
  external: '外部依赖'
}

export const NODE_SOURCE_LABELS: Record<string, string> = {
  seed: '种子',
  manual: '人工',
  discovered: '部署发现',
  external: '外部候选'
}

export const EDGE_SOURCE_LABELS: Record<string, string> = {
  seed: '种子',
  manual: '人工',
  trace: '遥测',
  external: '外部候选'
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

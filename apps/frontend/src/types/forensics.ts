/**
 * M2.5 取证视图数据类型。
 * 字段名与后端 M2.5 接口返回的 JSON 严格一致（camelCase）。
 */

/** 诊断结论等级：likely=可能成立 / possible=存疑 / unlikely=不太可能 / abstain=无法判定。 */
export type Verdict = 'likely' | 'possible' | 'unlikely' | 'abstain' | (string & {})

/** 置信等级（模型自报，非校准概率）。 */
export type Confidence = 'strong' | 'moderate' | 'weak' | (string & {})

/** 证据立场：support=支持性证据 / rule_out=排除项 / not_obtained=未获取项。 */
export type EvidenceSupport = 'support' | 'rule_out' | 'not_obtained' | (string & {})

export const VERDICT_LABELS: Record<string, string> = {
  likely: '可能成立',
  possible: '存疑',
  unlikely: '不太可能',
  abstain: '无法判定'
}

export const CONFIDENCE_LABELS: Record<string, string> = {
  strong: '强',
  moderate: '中等',
  weak: '弱'
}

export const EVIDENCE_SUPPORT_LABELS: Record<string, string> = {
  support: '支持性证据',
  rule_out: '排除项',
  not_obtained: '未获取项'
}

export const FAULT_TYPE_LABELS: Record<string, string> = {
  cpu: 'CPU 占用',
  memory: '内存',
  network: '网络',
  mq: '消息队列',
  slow_sql: '慢 SQL',
  disk: '磁盘',
  exception: '异常'
}

/** 取证视图用到的故障类型中文名，未知类型原样返回。 */
export function faultTypeLabel(faultType?: string | null): string {
  if (!faultType) return '—'
  return FAULT_TYPE_LABELS[faultType] ?? faultType
}

/** 单条证据。id 形如 E01（支持）、X1（排除）、N1（未获取）。 */
export interface EvidenceItem {
  id: string
  evidenceType: string
  source: string
  locator: string
  observation: string
  supports: EvidenceSupport
}

/** 排除项（模型主动排除的假设）。 */
export interface RuledOutItem {
  item: string
  basis: string
}

/** 诊断报告。 */
export interface DiagnosisReport {
  id: number
  incidentId: number
  method: string
  verdict: Verdict
  confidence: Confidence
  rootCauseService: string | null
  faultType: string | null
  explanation: string
  nextSteps: string | null
  model: string | null
  cost: number | null
  durationMs: number | null
  evidence: EvidenceItem[]
  ruledOut: RuledOutItem[]
  notObtained: string[]
  createdAt: string
}

/** 调查步骤（实时诊断工具调用，或由历史诊断报告还原）。 */
export interface DiagnosisStep {
  id: number
  round: number
  title: string
  tool: string | null
  summary: string | null
  evidenceRefs: string | null
  origin: string
  createdAt: string
}

/** 步骤来源标签：agent=实时诊断工具调用，reconstructed=由历史诊断报告还原。 */
export const STEP_ORIGIN_LABELS: Record<string, string> = {
  agent: '实时工具调用',
  reconstructed: '由历史报告还原'
}

/** 步骤来源中文名，未知来源原样返回。 */
export function stepOriginLabel(origin?: string | null): string {
  if (!origin) return '—'
  return STEP_ORIGIN_LABELS[origin] ?? origin
}

/** 把逗号分隔的证据引用串（如 "E01,E02"）拆成去空数组。 */
export function parseEvidenceRefs(refs?: string | null): string[] {
  if (!refs) return []
  return refs
    .split(',')
    .map((s) => s.trim())
    .filter((s) => s.length > 0)
}

/** 拓扑节点状态：root=根因 / affected=根因直接下游 / suspect=有告警但非根因 / healthy=其他。 */
export type TopologyNodeStatus = 'root' | 'affected' | 'suspect' | 'healthy' | 'unknown'

export const TOPOLOGY_STATUS_LABELS: Record<TopologyNodeStatus, string> = {
  root: '根因',
  affected: '受影响',
  suspect: '告警线索',
  healthy: '健康',
  unknown: '未知'
}

/** 拓扑节点（受管拓扑下 spanCount/selfDurationMs 恒为 0，展示类型与显示名）。 */
export interface TopologyNode {
  service: string
  status: TopologyNodeStatus
  spanCount: number
  selfDurationMs: number
  displayName?: string | null
  kind?: string | null
  active?: boolean
}

/** 拓扑依赖边（受管拓扑下调用统计字段为 0，source 标记来源）。 */
export interface TopologyEdge {
  from: string
  to: string
  callCount: number
  totalDurationMs: number
  avgDurationMs: number
  source?: string | null
}

/** 服务拓扑视图。available=false 时 nodes/edges 为空，error 给出不可用原因。 */
export interface TopologyView {
  available: boolean
  sampleDir: string | null
  root: string | null
  nodes: TopologyNode[]
  edges: TopologyEdge[]
  error: string | null
  versionNo?: number | null
  versionSource?: string | null
  effectiveFrom?: string | null
}

/** 漏斗判定：candidate=根因候选 / stripped=次生剥离 / pending=待核查。 */
export type FunnelDecision = 'candidate' | 'stripped' | 'pending'

export const FUNNEL_DECISION_LABELS: Record<FunnelDecision, string> = {
  candidate: '根因候选',
  stripped: '次生剥离',
  pending: '待核查'
}

/** 单条告警在漏斗中的判定。 */
export interface FunnelItem {
  id: number
  service: string
  metric: string
  value: number | null
  threshold: number | null
  status: string
  receivedAt: string
  decision: FunnelDecision
  reason: string | null
}

/** 漏斗各级数量。 */
export interface FunnelStages {
  raw: number
  stripped: number
  candidate: number
  candidateServices: number
  pending: number
}

/** 告警漏斗视图。 */
export interface FunnelView {
  stages: FunnelStages
  items: FunnelItem[]
  conserved: boolean
}

/** 空白漏斗，供面板在数据缺失时兜底。 */
export function emptyFunnelStages(): FunnelStages {
  return { raw: 0, stripped: 0, candidate: 0, candidateServices: 0, pending: 0 }
}

/** 服务目录与标签映射：目录来自受管拓扑 active 节点，映射按适配器分组。 */

export interface LabelMappingView {
  id: number
  serviceName: string
  adapterType: string
  labelKey: string
  labelValue: string
  updatedAt?: string | null
}

export interface ServiceCatalogEntry {
  serviceName: string
  displayName?: string | null
  kind?: string | null
  source?: string | null
  locked: boolean
  firstSeenAt?: string | null
  lastSeenAt?: string | null
  mappings: LabelMappingView[]
}

export interface ServiceCatalogView {
  versionNo?: number | null
  versionSource?: string | null
  effectiveFrom?: string | null
  services: ServiceCatalogEntry[]
  availableAdapters: string[]
}

export interface SaveLabelMappingPayload {
  serviceName: string
  adapterType: string
  labelKey: string
  labelValue: string
}

/** 服务名/kind 的中文标签（未知回退原值）。 */
export const NODE_KIND_LABELS: Record<string, string> = {
  business: '业务服务',
  middleware: '中间件',
  external: '外部依赖'
}

export function nodeKindLabel(kind: string | null | undefined): string {
  return NODE_KIND_LABELS[(kind || '').trim()] || (kind || '—')
}

export const NODE_SOURCE_LABELS: Record<string, string> = {
  seed: '初始种子',
  manual: '人工维护',
  discovered: '部署发现'
}

export function nodeSourceLabel(source: string | null | undefined): string {
  return NODE_SOURCE_LABELS[(source || '').trim()] || (source || '—')
}

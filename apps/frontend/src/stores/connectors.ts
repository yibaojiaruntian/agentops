import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { api, toMessage } from '@/api/client'
import type {
  Connector,
  DataQueryResult,
  LogsQueryPayload,
  MetricsQueryPayload,
  RoutePreflightPayload,
  RoutePreflightView,
  RoutesView
} from '@/types/connector'

function isRoutesView(value: unknown): value is RoutesView {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return false
  const v = value as Record<string, unknown>
  return (
    !!v.routes &&
    typeof v.routes === 'object' &&
    !Array.isArray(v.routes) &&
    !!v.available &&
    typeof v.available === 'object' &&
    !Array.isArray(v.available)
  )
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value)
}

/** 预检响应形状校验：字段缺失或类型不符时抛出可读错误，不渲染半截结果。 */
function isRoutePreflightView(value: unknown): value is RoutePreflightView {
  if (!isRecord(value)) return false
  if (
    typeof value.capability !== 'string' ||
    typeof value.currentSource !== 'string' ||
    typeof value.targetSource !== 'string' ||
    typeof value.switchable !== 'boolean'
  ) {
    return false
  }
  const target = value.target
  if (!isRecord(target) || typeof target.adapterType !== 'string' || typeof target.configured !== 'boolean') {
    return false
  }
  const probe = value.targetProbe
  if (!isRecord(probe) || typeof probe.available !== 'boolean') return false
  for (const key of ['current', 'candidate'] as const) {
    const q = value[key]
    if (!isRecord(q) || typeof q.ok !== 'boolean' || typeof q.routeSource !== 'string') return false
  }
  const sample = value.sample
  if (!isRecord(sample) || typeof sample.service !== 'string' || typeof sample.limit !== 'number') {
    return false
  }
  return true
}

export const useConnectorsStore = defineStore('connectors', () => {
  const items = ref<Connector[]>([])
  const listLoading = ref(false)
  const listError = ref('')

  /** 正在执行连接 / 断开 / 配置写入的连接器 id，用于按钮 loading。 */
  const busyId = ref<number | null>(null)

  const metricsResult = ref<DataQueryResult | null>(null)
  const logsResult = ref<DataQueryResult | null>(null)
  const queryLoading = ref(false)
  const queryError = ref('')

  /** 当前组织数据源路由；返回形状异常时保持 null（不渲染切换卡片）。 */
  const routes = ref<RoutesView | null>(null)
  const routesLoading = ref(false)
  const routesError = ref('')
  const routeBusyCap = ref<string | null>(null)

  const isEmpty = computed(
    () => !listLoading.value && !listError.value && items.value.length === 0
  )

  async function fetchConnectors(): Promise<void> {
    listLoading.value = true
    listError.value = ''
    try {
      const result = await api.connectors.list()
      items.value = Array.isArray(result) ? result : []
    } catch (e) {
      listError.value = toMessage(e)
      items.value = []
    } finally {
      listLoading.value = false
    }
  }

  async function fetchRoutes(): Promise<void> {
    routesLoading.value = true
    routesError.value = ''
    try {
      const result = await api.connectors.routes()
      routes.value = isRoutesView(result) ? result : null
    } catch (e) {
      routesError.value = toMessage(e)
      routes.value = null
    } finally {
      routesLoading.value = false
    }
  }

  /**
   * 提交路由切换：只有后端返回合法 RoutesView 才更新本地路由；
   * 失败或响应形状异常一律抛错且保持原路由（不做本地乐观覆盖）。
   */
  async function updateRoute(capability: string, source: string): Promise<RoutesView> {
    routeBusyCap.value = capability
    try {
      const updated = await api.connectors.updateRoutes({ [capability]: source })
      if (!isRoutesView(updated)) {
        throw new Error('路由响应格式异常')
      }
      routes.value = updated
      return updated
    } finally {
      routeBusyCap.value = null
    }
  }

  /** 路由切换预检（只读）：校验响应形状后返回对比结果，不修改本地路由。 */
  async function preflightRoute(payload: RoutePreflightPayload): Promise<RoutePreflightView> {
    const result = await api.connectors.preflightRoutes(payload)
    if (!isRoutePreflightView(result)) {
      throw new Error('预检响应格式异常')
    }
    return result
  }

  /** 用接口返回的最新连接器覆盖列表中的同一条记录。 */
  function replaceItem(connector: Connector): void {
    const idx = items.value.findIndex((c) => c.id === connector.id)
    if (idx >= 0) {
      items.value.splice(idx, 1, connector)
    } else {
      items.value.push(connector)
    }
  }

  async function connect(id: number): Promise<Connector> {
    busyId.value = id
    try {
      const connector = await api.connectors.connect(id)
      replaceItem(connector)
      return connector
    } finally {
      busyId.value = null
    }
  }

  async function disconnect(id: number): Promise<Connector> {
    busyId.value = id
    try {
      const connector = await api.connectors.disconnect(id)
      replaceItem(connector)
      return connector
    } finally {
      busyId.value = null
    }
  }

  async function updateConfig(id: number, config: string): Promise<Connector> {
    busyId.value = id
    try {
      const connector = await api.connectors.updateConfig(id, config)
      replaceItem(connector)
      return connector
    } finally {
      busyId.value = null
    }
  }

  async function queryMetrics(payload: MetricsQueryPayload): Promise<DataQueryResult> {
    queryLoading.value = true
    queryError.value = ''
    try {
      const result = await api.connectors.queryMetrics(payload)
      metricsResult.value = result
      return result
    } catch (e) {
      queryError.value = toMessage(e)
      metricsResult.value = null
      throw e
    } finally {
      queryLoading.value = false
    }
  }

  async function searchLogs(payload: LogsQueryPayload): Promise<DataQueryResult> {
    queryLoading.value = true
    queryError.value = ''
    try {
      const result = await api.connectors.searchLogs(payload)
      logsResult.value = result
      return result
    } catch (e) {
      queryError.value = toMessage(e)
      logsResult.value = null
      throw e
    } finally {
      queryLoading.value = false
    }
  }

  return {
    items,
    listLoading,
    listError,
    busyId,
    metricsResult,
    logsResult,
    queryLoading,
    queryError,
    routes,
    routesLoading,
    routesError,
    routeBusyCap,
    isEmpty,
    fetchConnectors,
    fetchRoutes,
    updateRoute,
    preflightRoute,
    connect,
    disconnect,
    updateConfig,
    queryMetrics,
    searchLogs
  }
})

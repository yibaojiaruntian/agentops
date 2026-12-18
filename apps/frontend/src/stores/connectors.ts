import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { api, toMessage } from '@/api/client'
import type {
  Connector,
  DataQueryResult,
  LogsQueryPayload,
  MetricsQueryPayload
} from '@/types/connector'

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
    isEmpty,
    fetchConnectors,
    connect,
    disconnect,
    updateConfig,
    queryMetrics,
    searchLogs
  }
})

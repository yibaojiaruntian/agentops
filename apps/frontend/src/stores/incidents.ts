import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { api, toMessage } from '@/api/client'
import {
  INCIDENT_STATUSES,
  type Alert,
  type CreateIncidentPayload,
  type Incident,
  type IncidentFilters,
  type IncidentGroupMap,
  type IncidentStatus,
  type SubmitReviewPayload,
  type UpdateIncidentSummaryPayload
} from '@/types/incident'

export interface IncidentGroup {
  status: IncidentStatus
  items: Incident[]
}

function emptyGroups(): IncidentGroupMap {
  const groups = {} as IncidentGroupMap
  for (const status of INCIDENT_STATUSES) {
    groups[status] = []
  }
  return groups
}

/** 后端未返回某些状态分组时补空数组，前端不做二次分组判断。 */
function normalizeGroups(groups?: Partial<IncidentGroupMap> | null): IncidentGroupMap {
  const result = emptyGroups()
  for (const status of INCIDENT_STATUSES) {
    const items = groups?.[status]
    result[status] = Array.isArray(items) ? items : []
  }
  return result
}

export const useIncidentsStore = defineStore('incidents', () => {
  const groups = ref<IncidentGroupMap>(emptyGroups())
  const total = ref(0)
  const listLoading = ref(false)
  const listError = ref('')

  const detail = ref<Incident | null>(null)
  const alerts = ref<Alert[]>([])
  const detailLoading = ref(false)
  const detailError = ref('')

  const groupList = computed<IncidentGroup[]>(() =>
    INCIDENT_STATUSES.map((status) => ({ status, items: groups.value[status] }))
  )

  /** 空态以「实际没有可展示的事故」为准，不依赖后端 total 字段。 */
  const isEmpty = computed(
    () => !listLoading.value && !listError.value && groupList.value.every((g) => g.items.length === 0)
  )

  async function fetchIncidents(filters?: IncidentFilters): Promise<void> {
    listLoading.value = true
    listError.value = ''
    try {
      const result = await api.incidents.list(filters)
      groups.value = normalizeGroups(result?.groups)
      total.value = typeof result?.total === 'number' ? result.total : 0
    } catch (e) {
      listError.value = toMessage(e)
      groups.value = emptyGroups()
      total.value = 0
    } finally {
      listLoading.value = false
    }
  }

  /**
   * 拉取事故详情。silent=true 用于诊断中轮询：不清空当前数据、不切换 loading，
   * 失败时保留上次成功结果。
   */
  async function fetchIncidentDetail(
    id: number | string,
    options: { silent?: boolean } = {}
  ): Promise<void> {
    const silent = options.silent === true
    if (!silent) {
      detailLoading.value = true
      detailError.value = ''
      detail.value = null
      alerts.value = []
    }
    try {
      const result = await api.incidents.detail(id)
      detail.value = result?.incident ?? null
      alerts.value = Array.isArray(result?.alerts) ? result.alerts : []
      if (silent) detailError.value = ''
    } catch (e) {
      if (!silent) detailError.value = toMessage(e)
    } finally {
      if (!silent) detailLoading.value = false
    }
  }

  async function createIncident(
    payload: CreateIncidentPayload,
    filters?: IncidentFilters
  ): Promise<Incident> {
    const result = await api.incidents.create(payload)
    const incident = result?.incident as Incident
    await fetchIncidents(filters)
    return incident
  }

  async function updateIncidentStatus(
    id: number | string,
    status: IncidentStatus,
    filters?: IncidentFilters
  ): Promise<Incident> {
    const result = await api.incidents.updateStatus(id, status)
    const incident = result?.incident as Incident
    if (detail.value && detail.value.id === incident.id) {
      detail.value = incident
    }
    await fetchIncidents(filters)
    return incident
  }

  async function updateIncidentSummary(
    id: number | string,
    payload: UpdateIncidentSummaryPayload
  ): Promise<Incident> {
    const result = await api.incidents.updateSummary(id, payload)
    const incident = result?.incident as Incident
    if (detail.value && detail.value.id === incident.id) {
      detail.value = incident
    }
    return incident
  }

  /** 提交人工复核；失败时抛出错误（由调用方展示后端的 message）。 */
  async function submitReview(id: number | string, payload: SubmitReviewPayload): Promise<Incident> {
    const result = await api.incidents.review(id, payload)
    const incident = result?.incident as Incident
    if (incident && detail.value && detail.value.id === incident.id) {
      detail.value = incident
    }
    return incident
  }

  return {
    groups,
    total,
    listLoading,
    listError,
    detail,
    alerts,
    detailLoading,
    detailError,
    groupList,
    isEmpty,
    fetchIncidents,
    fetchIncidentDetail,
    createIncident,
    updateIncidentStatus,
    updateIncidentSummary,
    submitReview
  }
})

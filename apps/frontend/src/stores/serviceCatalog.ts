import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { api, toMessage } from '@/api/client'
import type { LabelMappingView, SaveLabelMappingPayload, ServiceCatalogView } from '@/types/serviceCatalog'

function isRecord(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value)
}

/** 目录响应形状校验：字段缺失或类型不符时视为异常，不渲染半截结果。 */
function isCatalogView(value: unknown): value is ServiceCatalogView {
  if (!isRecord(value)) return false
  if (!Array.isArray(value.services)) return false
  if (!Array.isArray(value.availableAdapters)) return false
  for (const s of value.services) {
    if (!isRecord(s) || typeof s.serviceName !== 'string') return false
    if (!Array.isArray(s.mappings)) return false
  }
  return true
}

export const useServiceCatalogStore = defineStore('serviceCatalog', () => {
  const catalog = ref<ServiceCatalogView | null>(null)
  const loading = ref(false)
  const error = ref('')
  const saving = ref(false)
  const removingId = ref<number | null>(null)

  const isEmpty = computed(
    () => !loading.value && !error.value && (catalog.value?.services?.length ?? 0) === 0
  )

  async function fetchCatalog(): Promise<void> {
    loading.value = true
    error.value = ''
    try {
      const result = await api.serviceCatalog.catalog()
      catalog.value = isCatalogView(result) ? result : null
      if (!catalog.value) {
        error.value = '服务目录响应格式异常'
      }
    } catch (e) {
      error.value = toMessage(e)
      catalog.value = null
    } finally {
      loading.value = false
    }
  }

  /** 保存映射：成功后刷新目录（摘要需要同步更新）。失败抛错，由页面展示可读原因。 */
  async function saveMapping(payload: SaveLabelMappingPayload): Promise<LabelMappingView> {
    saving.value = true
    try {
      const saved = await api.serviceCatalog.save(payload)
      await fetchCatalog()
      return saved
    } finally {
      saving.value = false
    }
  }

  async function removeMapping(id: number): Promise<void> {
    removingId.value = id
    try {
      await api.serviceCatalog.remove(id)
      await fetchCatalog()
    } finally {
      removingId.value = null
    }
  }

  return { catalog, loading, error, saving, removingId, isEmpty, fetchCatalog, saveMapping, removeMapping }
})

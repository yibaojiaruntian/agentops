import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { api } from '@/api/client'
import type {
  DiagnosisReport,
  DiagnosisStep,
  EvidenceItem,
  FunnelView,
  TopologyView
} from '@/types/forensics'

/** 把未知异常转成可展示文案。 */
function toMessage(err: unknown): string {
  return err instanceof Error ? err.message : String(err)
}

/** 五个取证接口的中文名称，用于聚合错误信息（顺序固定）。 */
const ENDPOINT_LABELS = ['诊断报告', '证据账本', '服务拓扑', '告警漏斗', '调查步骤'] as const

export const useForensicsStore = defineStore('forensics', () => {
  const loading = ref(false)
  /** 聚合后的错误文案，多个接口同时失败时以「；」连接。 */
  const error = ref('')
  /** 每个接口的独立错误，便于面板局部提示。 */
  const partialErrors = ref<string[]>([])

  const report = ref<DiagnosisReport | null>(null)
  const evidence = ref<EvidenceItem[]>([])
  const topology = ref<TopologyView | null>(null)
  const funnel = ref<FunnelView | null>(null)
  const steps = ref<DiagnosisStep[]>([])

  const hasReport = computed(() => !!report.value)

  const supportItems = computed(() => evidence.value.filter((e) => e.supports === 'support'))
  const ruleOutItems = computed(() => evidence.value.filter((e) => e.supports === 'rule_out'))
  const notObtainedItems = computed(() => evidence.value.filter((e) => e.supports === 'not_obtained'))

  const evidenceCount = computed(
    () => supportItems.value.length || (report.value?.evidence?.length ?? 0)
  )
  const ruledOutCount = computed(
    () => ruleOutItems.value.length || (report.value?.ruledOut?.length ?? 0)
  )
  const notObtainedCount = computed(
    () => notObtainedItems.value.length || (report.value?.notObtained?.length ?? 0)
  )

  /**
   * 并发拉取 report / evidence / topology / funnel / steps 五类取证数据。
   * 单个接口失败不影响其余接口的结果，失败信息聚合到 error。
   */
  async function loadForensics(
    incidentId: number,
    options: { silent?: boolean } = {}
  ): Promise<void> {
    const silent = options.silent === true
    if (!silent) {
      loading.value = true
      error.value = ''
      partialErrors.value = []
      report.value = null
      evidence.value = []
      topology.value = null
      funnel.value = null
      steps.value = []
    }

    const failures: string[] = []

    const tasks: Array<Promise<void>> = [
      api.forensics
        .report(incidentId)
        .then((data) => {
          report.value = data ?? null
        })
        .catch((e: unknown) => {
          failures.push(ENDPOINT_LABELS[0] + '加载失败：' + toMessage(e))
        }),
      api.forensics
        .evidence(incidentId)
        .then((data) => {
          evidence.value = Array.isArray(data) ? data : []
        })
        .catch((e: unknown) => {
          failures.push(ENDPOINT_LABELS[1] + '加载失败：' + toMessage(e))
        }),
      api.forensics
        .topology(incidentId)
        .then((data) => {
          topology.value = data ?? null
        })
        .catch((e: unknown) => {
          failures.push(ENDPOINT_LABELS[2] + '加载失败：' + toMessage(e))
        }),
      api.forensics
        .funnel(incidentId)
        .then((data) => {
          funnel.value = data ?? null
        })
        .catch((e: unknown) => {
          failures.push(ENDPOINT_LABELS[3] + '加载失败：' + toMessage(e))
        }),
      api.forensics
        .steps(incidentId)
        .then((data) => {
          steps.value = Array.isArray(data) ? data : []
        })
        .catch((e: unknown) => {
          failures.push(ENDPOINT_LABELS[4] + '加载失败：' + toMessage(e))
        })
    ]

    await Promise.all(tasks)

    // 失败顺序按接口顺序固定，避免并发导致文案顺序抖动。
    const ordered: string[] = []
    for (const label of ENDPOINT_LABELS) {
      const hit = failures.find((f) => f.startsWith(label))
      if (hit) ordered.push(hit)
    }
    partialErrors.value = ordered
    error.value = ordered.join('；')
    if (!silent) loading.value = false
  }

  /** 清空所有取证状态（切换事故或离开详情页时调用）。 */
  function clear(): void {
    loading.value = false
    error.value = ''
    partialErrors.value = []
    report.value = null
    evidence.value = []
    topology.value = null
    funnel.value = null
    steps.value = []
  }

  return {
    loading,
    error,
    partialErrors,
    report,
    evidence,
    topology,
    funnel,
    steps,
    hasReport,
    evidenceCount,
    ruledOutCount,
    notObtainedCount,
    loadForensics,
    clear
  }
})

export type ForensicsStore = ReturnType<typeof useForensicsStore>

/**
 * 组件里安全获取取证 store：没有激活的 Pinia 时返回 null，
 * 让纯 props 驱动的组件在无 Pinia 环境下也能正常挂载。
 */
export function useForensicsStoreSafe(): ForensicsStore | null {
  try {
    return useForensicsStore()
  } catch {
    return null
  }
}

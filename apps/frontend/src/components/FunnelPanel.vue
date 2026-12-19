<script setup lang="ts">
import { computed, ref } from 'vue'
import type { FunnelItem, FunnelView } from '@/types/forensics'
import { FUNNEL_DECISION_LABELS } from '@/types/forensics'
import { useForensicsStoreSafe } from '@/stores/forensics'

/** 漏斗视图；未传 props 时回退到全局取证 store。 */
const props = defineProps<{ funnel?: FunnelView | null; hasReport?: boolean }>()

const store = useForensicsStoreSafe()

const funnel = computed<FunnelView | null>(() =>
  props.funnel !== undefined ? props.funnel : (store?.funnel ?? null)
)

const hasReport = computed(() =>
  props.hasReport !== undefined ? props.hasReport : (store?.hasReport ?? false)
)

const open = ref(false)

const stages = computed(() =>
  funnel.value?.stages ?? { raw: 0, stripped: 0, candidate: 0, candidateServices: 0, pending: 0 }
)

const items = computed<FunnelItem[]>(() => funnel.value?.items ?? [])

const conserved = computed(() => funnel.value?.conserved !== false)

/** 数量守恒说明：按告警条数逐级拆分，根因候选另计服务数。 */
const conservationText = computed(() => {
  const s = stages.value
  const tail =
    s.candidateServices > 0 ? '；根因候选归并为 ' + s.candidateServices + ' 个服务。' : '。'
  return (
    '数量守恒（按告警条数）：' +
    s.raw +
    ' = 剥离 ' +
    s.stripped +
    ' + 候选 ' +
    s.candidate +
    ' + 待核查 ' +
    s.pending +
    tail
  )
})

function decisionLabel(decision: string) {
  return FUNNEL_DECISION_LABELS[decision as keyof typeof FUNNEL_DECISION_LABELS] ?? decision
}

/** 判定 chip 配色：candidate 蓝、stripped 灰、pending 橙。 */
function decisionType(decision: string): 'primary' | 'info' | 'warning' {
  if (decision === 'candidate') return 'primary'
  if (decision === 'stripped') return 'info'
  return 'warning'
}

function fmtValue(value: number | null) {
  return value === null || value === undefined ? '—' : Number(value).toFixed(2)
}

function fmtThreshold(threshold: number | null) {
  return threshold === null || threshold === undefined ? '—' : String(threshold)
}
</script>

<template>
  <section class="panel funnel-panel">
    <div class="panel-head">
      <h2 class="panel-title">
        <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 4h18l-7 8v6l-4 2v-8z"/></svg>
        告警漏斗 <span class="sub">· 次生告警剥离</span>
      </h2>
      <button class="link-btn" type="button" @click="open = !open">
        {{ open ? '收起剥离详情 ↑' : '展开剥离详情 ↓' }}
      </button>
    </div>

    <div class="panel-body">
      <div v-if="!funnel" class="empty">尚未加载告警漏斗数据。</div>
      <template v-else>
        <div class="funnel-stages">
          <div class="stage raw">
            <div class="k">原始告警（同簇 ±5 分钟）</div>
            <div class="v">{{ stages.raw }}<small>条</small></div>
          </div>
          <div class="stage stripped">
            <div class="k">剥离下游受害</div>
            <div class="v">{{ stages.stripped }}<small>条</small></div>
          </div>
          <div class="stage candidate">
            <div class="k">根因候选</div>
            <div class="v">
              {{ stages.candidate }}<small>条<template v-if="stages.candidate > 0"> · {{ stages.candidateServices }} 个服务</template></small>
            </div>
          </div>
          <div class="stage pending">
            <div class="k">待核查</div>
            <div class="v">{{ stages.pending }}<small>条</small></div>
          </div>
        </div>

        <div v-if="!hasReport" class="rule-note">
          尚未执行诊断：只统计原始告警，不做剥离与候选判定。
        </div>
        <div class="rule-note" :class="{ 'is-broken': !conserved }">
          {{ conservationText }}
          <span v-if="!conserved" class="chip chip-warn">数量未守恒</span>
        </div>

        <div v-if="open" class="funnel-detail">
          <div v-if="!items.length" class="empty">没有同簇告警。</div>
          <div v-for="item in items" :key="item.id" class="funnel-row">
            <span class="num">#{{ item.id }}</span>
            <span class="svc">{{ item.service }}</span>
            <span class="num">
              {{ item.metric }} {{ fmtValue(item.value) }} / {{ fmtThreshold(item.threshold) }}
            </span>
            <span class="why">{{ item.reason || '—' }}</span>
            <el-tag :type="decisionType(item.decision)" size="small" effect="dark">
              {{ decisionLabel(item.decision) }}
            </el-tag>
          </div>
        </div>
      </template>
    </div>
  </section>
</template>

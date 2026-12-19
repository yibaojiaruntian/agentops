<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import type { DiagnosisReport, EvidenceItem } from '@/types/forensics'
import { useForensicsStoreSafe } from '@/stores/forensics'

/** 证据账本；未传 props 时回退到全局取证 store。 */
const props = defineProps<{
  evidence?: EvidenceItem[] | null
  report?: DiagnosisReport | null
  highlightId?: string | null
}>()

const store = useForensicsStoreSafe()
const rootEl = ref<HTMLElement | null>(null)

function isHighlighted(id: string): boolean {
  return !!props.highlightId && props.highlightId === id
}

/** 高亮条目变化时滚动到对应证据（jsdom 可能没有 scrollIntoView，先判断存在）。 */
watch(
  () => props.highlightId,
  async (id) => {
    if (!id) return
    await nextTick()
    const el = rootEl.value?.querySelector('[data-evidence-id="' + id + '"]') as HTMLElement | null
    if (el && typeof el.scrollIntoView === 'function') {
      el.scrollIntoView({ block: 'nearest' })
    }
  },
  { immediate: true }
)

const evidenceList = computed<EvidenceItem[]>(() =>
  props.evidence !== undefined
    ? props.evidence ?? []
    : (store?.evidence ?? [])
)

const report = computed<DiagnosisReport | null>(() =>
  props.report !== undefined ? props.report : (store?.report ?? null)
)

type EntryKind = 'support' | 'rule_out' | 'not_obtained'

interface LedgerEntry {
  id: string
  kind: EntryKind
  source: string
  locator: string
  observation: string
}

const KIND_LABELS: Record<EntryKind, string> = {
  support: '支持性证据',
  rule_out: '排除项',
  not_obtained: '未获取'
}

function pad2(n: number) {
  return String(n).padStart(2, '0')
}

/**
 * 账本条目来源优先级：
 * 1）证据接口（E01/X1/N1 已带编号与立场）；
 * 2）诊断报告回退（自行补编号）。
 */
const entries = computed<LedgerEntry[]>(() => {
  const list = evidenceList.value
  if (list.length) {
    return list.map((item) => {
      const kind: EntryKind =
        item.supports === 'rule_out'
          ? 'rule_out'
          : item.supports === 'not_obtained'
            ? 'not_obtained'
            : 'support'
      return {
        id: item.id,
        kind,
        source: item.source,
        locator: item.locator,
        observation: item.observation
      }
    })
  }
  const rep = report.value
  if (!rep) return []
  const out: LedgerEntry[] = []
  rep.evidence.forEach((item, i) => {
    out.push({
      id: 'E' + pad2(i + 1),
      kind: 'support',
      source: item.source,
      locator: item.locator,
      observation: item.observation
    })
  })
  rep.ruledOut.forEach((item, i) => {
    out.push({
      id: 'X' + (i + 1),
      kind: 'rule_out',
      source: '—',
      locator: item.item,
      observation: item.basis
    })
  })
  rep.notObtained.forEach((item, i) => {
    out.push({
      id: 'N' + (i + 1),
      kind: 'not_obtained',
      source: '—',
      locator: '—',
      observation: item
    })
  })
  return out
})

const supportEntries = computed(() => entries.value.filter((e) => e.kind === 'support'))
const ruleOutEntries = computed(() => entries.value.filter((e) => e.kind === 'rule_out'))
const notObtainedEntries = computed(() => entries.value.filter((e) => e.kind === 'not_obtained'))

/** 整体折叠开关，默认展开（信息可见）。 */
const collapsed = ref(false)

const EMPTY_TEXT = '尚未执行诊断，暂无证据。没有数据支撑的推断不会显示证据徽章。'
</script>

<template>
  <section ref="rootEl" class="panel evidence-panel">
    <div class="panel-head">
      <h2 class="panel-title">
        <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 5a2 2 0 0 1 2-2h12v18H6a2 2 0 0 1-2-2z"/><path d="M8 7h8M8 11h8M8 15h5"/></svg>
        证据账本 <span class="sub">· 每一条结论都有依据</span>
      </h2>
      <div class="evidence-tools">
        <span class="chip chip-stripped">证据 {{ supportEntries.length }}</span>
        <span class="chip chip-stripped">排除 {{ ruleOutEntries.length }}</span>
        <span class="chip chip-stripped">未获取 {{ notObtainedEntries.length }}</span>
        <button class="link-btn" type="button" @click="collapsed = !collapsed">
          {{ collapsed ? '展开证据 ↓' : '折叠证据 ↑' }}
        </button>
      </div>
    </div>

    <div v-show="!collapsed" class="panel-body">
      <div v-if="!entries.length" class="empty">{{ EMPTY_TEXT }}</div>
      <template v-else>
        <div v-if="supportEntries.length" class="evidence-group">
          <div class="group-head">支持性证据（{{ supportEntries.length }}）</div>
          <div
            v-for="e in supportEntries"
            :key="e.id"
            class="ev"
            :class="{ 'is-active': isHighlighted(e.id) }"
            :data-evidence-id="e.id"
            :data-active="isHighlighted(e.id) ? 'true' : null"
          >
            <span class="ev-id">{{ e.id }}</span>
            <div class="ev-main">
              <div class="ev-meta">
                <span class="ev-kind">{{ KIND_LABELS.support }}</span>
                <span class="ev-source mono">{{ e.source }}</span>
              </div>
              <div class="ev-loc mono">{{ e.locator }}</div>
              <div class="ev-obs">{{ e.observation }}</div>
            </div>
          </div>
        </div>

        <div v-if="ruleOutEntries.length" class="evidence-group">
          <div class="group-head">排除项（{{ ruleOutEntries.length }}）</div>
          <div
            v-for="e in ruleOutEntries"
            :key="e.id"
            class="ev"
            :class="{ 'is-active': isHighlighted(e.id) }"
            :data-evidence-id="e.id"
            :data-active="isHighlighted(e.id) ? 'true' : null"
          >
            <span class="ev-id ev-id-out">{{ e.id }}</span>
            <div class="ev-main">
              <div class="ev-meta">
                <span class="ev-kind">{{ KIND_LABELS.rule_out }}</span>
                <span class="ev-source mono">{{ e.source }}</span>
              </div>
              <div class="ev-loc mono">{{ e.locator }}</div>
              <div class="ev-obs">{{ e.observation }}</div>
            </div>
          </div>
        </div>

        <div v-if="notObtainedEntries.length" class="evidence-group">
          <div class="group-head">未获取的信息（{{ notObtainedEntries.length }}）· 证据不足</div>
          <div
            v-for="e in notObtainedEntries"
            :key="e.id"
            class="ev"
            :class="{ 'is-active': isHighlighted(e.id) }"
            :data-evidence-id="e.id"
            :data-active="isHighlighted(e.id) ? 'true' : null"
          >
            <span class="ev-id ev-id-none">{{ e.id }}</span>
            <div class="ev-main">
              <div class="ev-meta">
                <span class="ev-kind">{{ KIND_LABELS.not_obtained }}</span>
              </div>
              <div class="ev-obs">{{ e.observation }}</div>
            </div>
          </div>
        </div>
      </template>
    </div>
  </section>
</template>

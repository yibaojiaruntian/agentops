<script setup lang="ts">
import { computed } from 'vue'
import type { DiagnosisReport } from '@/types/forensics'
import { CONFIDENCE_LABELS, VERDICT_LABELS, faultTypeLabel } from '@/types/forensics'
import { useForensicsStoreSafe } from '@/stores/forensics'

/** 诊断报告；未传 props 时回退到全局取证 store。 */
const props = defineProps<{ report?: DiagnosisReport | null }>()
const emit = defineEmits<{ (e: 'select-evidence', id: string): void }>()

const store = useForensicsStoreSafe()

const report = computed<DiagnosisReport | null>(() =>
  props.report !== undefined ? props.report : (store?.report ?? null)
)

const verdictLabel = computed(() => {
  const v = report.value?.verdict
  if (!v) return '—'
  return VERDICT_LABELS[v] ?? v
})

const confidenceLabel = computed(() => {
  const c = report.value?.confidence
  if (!c) return '—'
  return CONFIDENCE_LABELS[c] ?? c
})

function verdictType(v?: string | null): 'success' | 'warning' | 'info' | 'danger' {
  if (v === 'likely') return 'success'
  if (v === 'possible') return 'warning'
  if (v === 'unlikely') return 'danger'
  return 'info'
}

/**
 * 来源标注：必须显式说明这是哪一天的哪次真实诊断，
 * 不能让历史报告看起来像「刚刚诊断完」。
 */
const sourceText = computed(() => {
  const rep = report.value
  if (!rep) return ''
  const date = rep.createdAt ? String(rep.createdAt).slice(0, 10) : '未知日期'
  const model = rep.model || '未知模型'
  const cost = rep.cost !== null && rep.cost !== undefined ? '，费用 ' + Number(rep.cost).toFixed(4) + ' 元' : ''
  return '来自 ' + date + ' 的真实诊断（' + model + cost + '）'
})

const durationText = computed(() => {
  const ms = report.value?.durationMs
  if (ms === null || ms === undefined) return ''
  return (ms / 1000).toFixed(1) + 's'
})

const rootCauseService = computed(() => report.value?.rootCauseService || '')

interface PreviewChip {
  id: string
  kind: 'support' | 'rule_out' | 'not_obtained'
}

function pad2(n: number): string {
  return String(n).padStart(2, '0')
}

/**
 * 证据编号胶囊：编号规则与证据账本一致——
 * 优先用证据接口数据，缺失时由诊断报告回退补号（E01 / X1 / N1）。
 */
const evidenceChips = computed<PreviewChip[]>(() => {
  const list = store?.evidence ?? []
  if (list.length) {
    return list.map((item) => ({
      id: item.id,
      kind:
        item.supports === 'rule_out'
          ? 'rule_out'
          : item.supports === 'not_obtained'
            ? 'not_obtained'
            : 'support'
    }))
  }
  const rep = report.value
  if (!rep) return []
  const out: PreviewChip[] = []
  rep.evidence.forEach((_item, i) => out.push({ id: 'E' + pad2(i + 1), kind: 'support' }))
  rep.ruledOut.forEach((_item, i) => out.push({ id: 'X' + (i + 1), kind: 'rule_out' }))
  rep.notObtained.forEach((_item, i) => out.push({ id: 'N' + (i + 1), kind: 'not_obtained' }))
  return out
})

type HighlightKind = 'svc' | 'term'
interface TextPart {
  text: string
  hit: boolean
  kind: HighlightKind | null
}

function escapeRegExp(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

/**
 * 把正文按术语切分为普通段与高亮段（不使用 v-html）。
 * 术语按长度倒序去重，正则一次匹配，不会产生嵌套或重复匹配。
 */
function buildParts(text: string, terms: Array<{ term: string; kind: HighlightKind }>): TextPart[] {
  if (!text) return []
  const unique: Array<{ term: string; kind: HighlightKind }> = []
  const seen = new Set<string>()
  const sorted = [...terms].filter((t) => !!t.term && t.term.length > 0).sort((a, b) => b.term.length - a.term.length)
  for (const t of sorted) {
    if (seen.has(t.term)) continue
    seen.add(t.term)
    unique.push(t)
  }
  if (!unique.length) return [{ text, hit: false, kind: null }]

  const pattern = new RegExp('(' + unique.map((t) => escapeRegExp(t.term)).join('|') + ')', 'g')
  const kindByTerm = new Map(unique.map((t) => [t.term, t.kind]))
  const parts: TextPart[] = []
  let lastIndex = 0
  let match: RegExpExecArray | null
  while ((match = pattern.exec(text)) !== null) {
    if (match.index > lastIndex) {
      parts.push({ text: text.slice(lastIndex, match.index), hit: false, kind: null })
    }
    const matched = match[0]
    parts.push({ text: matched, hit: true, kind: kindByTerm.get(matched) ?? 'term' })
    lastIndex = match.index + matched.length
    if (!matched.length) pattern.lastIndex += 1
  }
  if (lastIndex < text.length) {
    parts.push({ text: text.slice(lastIndex), hit: false, kind: null })
  }
  return parts.length ? parts : [{ text, hit: false, kind: null }]
}

/** 需要高亮的术语：根因服务名 + 故障类型中文名/原值。 */
const highlightTerms = computed<Array<{ term: string; kind: HighlightKind }>>(() => {
  const rep = report.value
  if (!rep) return []
  const terms: Array<{ term: string; kind: HighlightKind }> = []
  if (rep.rootCauseService) terms.push({ term: rep.rootCauseService, kind: 'svc' })
  if (rep.faultType) {
    const label = faultTypeLabel(rep.faultType)
    if (label && label !== '—') terms.push({ term: label, kind: 'term' })
    terms.push({ term: rep.faultType, kind: 'term' })
  }
  return terms
})

const explanationParts = computed(() =>
  buildParts(report.value?.explanation || '', highlightTerms.value)
)

const nextStepsParts = computed(() =>
  buildParts(report.value?.nextSteps || '', highlightTerms.value)
)
</script>

<template>
  <section class="panel report-panel">
    <div class="panel-head">
      <h2 class="panel-title">
        <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z"/><path d="M14 3v5h5M9 13h6M9 17h4"/></svg>
        诊断结论
      </h2>
      <el-tag v-if="report" type="success" size="small" effect="dark">Analysis Complete</el-tag>
      <el-tag v-else type="info" size="small">尚未诊断</el-tag>
    </div>

    <div class="panel-body">
      <div v-if="!report" class="report-card">
        <div class="report-status">
          <span class="chip chip-open"><i class="chip-dot"></i>尚未执行诊断</span>
        </div>
        <div class="report-root">根因待确认</div>
        <p class="report-explain">尚未执行诊断，暂无结论。</p>
      </div>

      <div v-else class="report-card">
        <div class="report-status">
          <el-tag :type="verdictType(report.verdict)" size="small" effect="dark">
            {{ verdictLabel }}
          </el-tag>
          <span class="chip chip-stripped mono">{{ report.verdict }}</span>
          <span class="chip chip-stripped">置信 {{ confidenceLabel }}</span>
          <span class="chip chip-stripped mono">{{ report.confidence }}</span>
        </div>

        <p class="report-source">{{ sourceText }}</p>

        <div class="report-kv">
          <span>故障类型 <b>{{ faultTypeLabel(report.faultType) }}</b></span>
          <span v-if="durationText">耗时 <b>{{ durationText }}</b></span>
          <span>证据 <b>{{ report.evidence.length }}</b> · 排除 <b>{{ report.ruledOut.length }}</b></span>
        </div>

        <div v-if="evidenceChips.length" class="report-ev-refs">
          <span class="report-ev-refs-label">证据编号</span>
          <button
            v-for="chip in evidenceChips"
            :key="chip.id"
            type="button"
            class="ev-ref mono"
            :class="'ev-ref-' + chip.kind"
            :data-evidence-ref="chip.id"
            @click="emit('select-evidence', chip.id)"
          >
            {{ chip.id }}
          </button>
        </div>

        <div class="report-block">
          <div class="report-block-title">Incident Summary <span class="sub">· 事故摘要</span></div>
          <p class="report-explain">
            <template v-for="(part, i) in explanationParts" :key="i">
              <strong v-if="part.hit" :class="part.kind === 'svc' ? 'hl-svc' : 'hl-term'">{{ part.text }}</strong>
              <template v-else>{{ part.text }}</template>
            </template>
          </p>
        </div>

        <div class="report-block">
          <div class="report-block-title">Root Cause <span class="sub">· 根因</span></div>
          <div class="report-root">
            <strong v-if="rootCauseService" class="hl-svc mono">{{ rootCauseService }}</strong>
            <span v-else class="muted">未定位到根因服务</span>
            <span class="report-root-type">故障类型：{{ faultTypeLabel(report.faultType) }}</span>
          </div>
        </div>

        <div class="report-block">
          <div class="report-block-title">Suggested Next Steps <span class="sub">· 处置建议</span></div>
          <p v-if="report.nextSteps" class="report-explain">
            <template v-for="(part, i) in nextStepsParts" :key="i">
              <strong v-if="part.hit" :class="part.kind === 'svc' ? 'hl-svc' : 'hl-term'">{{ part.text }}</strong>
              <template v-else>{{ part.text }}</template>
            </template>
          </p>
          <p v-else class="report-explain">原始诊断产物未包含处置建议字段。</p>
        </div>

        <div class="report-note">
          置信为模型自报等级（{{ report.verdict }} / {{ report.confidence }}），不是校准后的概率值。
        </div>
      </div>
    </div>
  </section>
</template>

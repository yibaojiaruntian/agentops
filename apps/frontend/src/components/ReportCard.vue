<script setup lang="ts">
import { computed } from 'vue'
import type { DiagnosisReport } from '@/types/forensics'
import { CONFIDENCE_LABELS, VERDICT_LABELS, faultTypeLabel } from '@/types/forensics'
import { useForensicsStoreSafe } from '@/stores/forensics'

/** 诊断报告；未传 props 时回退到全局取证 store。 */
const props = defineProps<{ report?: DiagnosisReport | null }>()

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

/** 把根因服务名在正文里高亮出来（不使用 v-html，避免注入风险）。 */
const explanationParts = computed(() => {
  const text = report.value?.explanation || ''
  const svc = rootCauseService.value
  if (!text) return []
  if (!svc || !text.includes(svc)) return [{ text, hit: false }]
  const segments = text.split(svc)
  const parts: Array<{ text: string; hit: boolean }> = []
  segments.forEach((seg, i) => {
    if (seg) parts.push({ text: seg, hit: false })
    if (i < segments.length - 1) parts.push({ text: svc, hit: true })
  })
  return parts
})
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

        <div class="report-block">
          <div class="report-block-title">Incident Summary <span class="sub">· 事故摘要</span></div>
          <p class="report-explain">
            <template v-for="(part, i) in explanationParts" :key="i">
              <strong v-if="part.hit" class="hl-svc">{{ part.text }}</strong>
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
          <p class="report-explain">{{ report.nextSteps || '原始诊断产物未包含处置建议字段。' }}</p>
        </div>

        <div class="report-note">
          置信为模型自报等级（{{ report.verdict }} / {{ report.confidence }}），不是校准后的概率值。
        </div>
      </div>
    </div>
  </section>
</template>

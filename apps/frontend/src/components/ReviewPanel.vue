<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { Incident, ReviewDecision } from '@/types/incident'
import { REVIEW_STATUS_LABELS } from '@/types/incident'
import { api, toMessage } from '@/api/client'
import { useIncidentsStore } from '@/stores/incidents'
import { useAuthStore } from '@/stores/auth'

const props = withDefaults(
  defineProps<{ incident?: Incident | null; hasReport?: boolean }>(),
  { incident: null, hasReport: false }
)
const emit = defineEmits<{ (e: 'submitted', incident: Incident): void }>()
const auth = useAuthStore()

/** 尽量复用 incidents store；无 Pinia 环境时退回直接调 API。 */
const incidentsStore = (() => {
  try {
    return useIncidentsStore()
  } catch {
    return null
  }
})()

const decision = ref<ReviewDecision>('accepted')
const note = ref('')
const reviewer = ref('')
const submitting = ref(false)
const validationError = ref('')
const submitError = ref('')
/** 接口返回的最新事故；prop 未及时刷新时用于本地回显。 */
const localIncident = ref<Incident | null>(null)

const currentIncident = computed<Incident | null>(() => localIncident.value ?? props.incident)

const statusKey = computed(() => currentIncident.value?.reviewStatus || 'pending')
const statusLabel = computed(() => REVIEW_STATUS_LABELS[statusKey.value] ?? statusKey.value)
const statusTagType = computed<'info' | 'success' | 'danger'>(() => {
  if (statusKey.value === 'accepted') return 'success'
  if (statusKey.value === 'deviated') return 'danger'
  return 'info'
})
const isReviewed = computed(
  () => statusKey.value !== 'pending' || !!currentIncident.value?.reviewedAt
)

function resetForm(): void {
  decision.value = 'accepted'
  note.value = ''
  reviewer.value = ''
  validationError.value = ''
  submitError.value = ''
}

watch(
  () => props.incident?.id,
  () => {
    localIncident.value = null
    resetForm()
  }
)

// 父级把最新的复核字段回写到 incident prop 后，放弃本地回显。
watch(
  () => props.incident
    ? [props.incident.id, props.incident.reviewStatus, props.incident.reviewedAt].join('|')
    : '',
  () => {
    const local = localIncident.value
    const prop = props.incident
    if (!local || !prop) return
    if (prop.id !== local.id) return
    if (
      prop.reviewStatus === local.reviewStatus &&
      prop.reviewedAt === local.reviewedAt &&
      prop.reviewNote === local.reviewNote
    ) {
      localIncident.value = null
    }
  }
)

watch([decision, note], () => {
  if (validationError.value && !(decision.value === 'deviated' && !note.value.trim())) {
    validationError.value = ''
  }
})

async function submit(): Promise<void> {
  if (!props.hasReport) return
  const inc = currentIncident.value
  if (!inc) return
  submitError.value = ''
  if (decision.value === 'deviated' && !note.value.trim()) {
    validationError.value = '有偏差时必须填写备注'
    return
  }
  validationError.value = ''
  const payload: { decision: ReviewDecision; note?: string; reviewer?: string } = {
    decision: decision.value
  }
  if (note.value.trim()) payload.note = note.value.trim()
  if (reviewer.value.trim()) payload.reviewer = reviewer.value.trim()

  submitting.value = true
  try {
    let updated: Incident
    if (incidentsStore) {
      updated = await incidentsStore.submitReview(inc.id, payload)
    } else {
      const res = await api.incidents.review(inc.id, payload)
      updated = res.incident
    }
    if (updated) localIncident.value = updated
    submitError.value = ''
    validationError.value = ''
    emit('submitted', updated)
  } catch (e) {
    submitError.value = toMessage(e)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <section class="panel review-panel">
    <div class="panel-head">
      <h2 class="panel-title">
        <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M9 11l3 3L22 4"/><path d="M21 12v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11"/></svg>
        人工复核 <span class="sub">· 采纳结论或标记偏差</span>
      </h2>
      <el-tag size="small" effect="dark" :type="statusTagType">{{ statusLabel }}</el-tag>
    </div>

    <div class="panel-body">
      <div class="review-current">
        <div class="review-current-head">
          <span class="review-current-title">当前复核结论</span>
          <el-tag size="small" effect="dark" :type="statusTagType">{{ statusLabel }}</el-tag>
        </div>
        <template v-if="isReviewed && currentIncident">
          <div class="review-meta">
            <span>备注：<b>{{ currentIncident.reviewNote || '—' }}</b></span>
            <span>复核人：<b>{{ currentIncident.reviewer || '—' }}</b></span>
            <span>复核时间：<b>{{ currentIncident.reviewedAt || '—' }}</b></span>
          </div>
        </template>
        <div v-else class="review-pending-desc">尚未提交人工复核。</div>
      </div>

      <el-alert
        v-if="!hasReport"
        class="review-tip"
        type="info"
        show-icon
        :closable="false"
        title="尚无诊断报告，完成诊断后可提交人工复核"
      />
      <el-alert
        v-if="submitError"
        class="review-error"
        type="error"
        show-icon
        :closable="false"
        :title="submitError"
      />

      <div class="review-form" :class="{ 'is-disabled': !hasReport }">
        <div class="review-field">
          <div class="review-label">复核结论</div>
          <el-radio-group v-model="decision" :disabled="!hasReport">
            <el-radio value="accepted">采纳（结论正确）</el-radio>
            <el-radio value="deviated">有偏差</el-radio>
          </el-radio-group>
        </div>
        <div class="review-field">
          <div class="review-label">备注（有偏差时必填）</div>
          <el-input
            v-model="note"
            type="textarea"
            :rows="2"
            :disabled="!hasReport"
            placeholder="填写判断依据或偏差说明"
          />
          <div v-if="validationError" class="field-error">{{ validationError }}</div>
        </div>
        <div class="review-field">
          <div class="review-label">复核人</div>
          <el-input v-model="reviewer" :disabled="!hasReport" placeholder="默认 console" />
        </div>
        <div class="review-actions">
          <el-button type="primary" :loading="submitting" :disabled="!hasReport" @click="submit">
            提交复核
          </el-button>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import type { DiagnosisStep } from '@/types/forensics'
import { parseEvidenceRefs, stepOriginLabel } from '@/types/forensics'
import { useForensicsStoreSafe } from '@/stores/forensics'

/** 调查步骤时间线；未传 props 时回退到全局取证 store。 */
const props = defineProps<{ steps?: DiagnosisStep[] | null }>()
const emit = defineEmits<{ (e: 'select-evidence', id: string): void }>()

const store = useForensicsStoreSafe()

const stepsList = computed<DiagnosisStep[]>(() =>
  props.steps !== undefined ? props.steps ?? [] : (store?.steps ?? [])
)

const total = computed(() => stepsList.value.length)

/** 是否处于「回放」模式；默认展示全部步骤。 */
const replaying = ref(false)
const visibleCount = ref(0)
const playing = ref(false)
let timer: ReturnType<typeof setInterval> | null = null

const shownCount = computed(() => {
  const n = total.value
  if (!n) return 0
  if (!replaying.value) return n
  return Math.min(Math.max(visibleCount.value, 0), n)
})

/** 按后端返回顺序渲染，不自行重排。 */
const visibleSteps = computed(() => stepsList.value.slice(0, shownCount.value))

const progressText = computed(() => '第 ' + shownCount.value + ' / ' + total.value + ' 步')

function originTagType(origin: string): 'success' | 'info' {
  return origin === 'agent' ? 'success' : 'info'
}

function stopTimer(): void {
  if (timer !== null) {
    clearInterval(timer)
    timer = null
  }
  playing.value = false
}

function replayFromStart(): void {
  stopTimer()
  if (!total.value) return
  replaying.value = true
  visibleCount.value = 1
}

function nextStep(): void {
  if (!total.value) return
  stopTimer()
  replaying.value = true
  visibleCount.value = Math.min(total.value, shownCount.value + 1)
}

function expandAll(): void {
  stopTimer()
  replaying.value = false
  visibleCount.value = total.value
}

function togglePlay(): void {
  if (!total.value) return
  if (playing.value) {
    stopTimer()
    return
  }
  if (!replaying.value || visibleCount.value >= total.value) {
    replaying.value = true
    visibleCount.value = 1
  }
  playing.value = true
  timer = setInterval(() => {
    if (visibleCount.value >= total.value) {
      stopTimer()
      return
    }
    visibleCount.value += 1
    if (visibleCount.value >= total.value) {
      stopTimer()
    }
  }, 900)
}

// 步骤数据切换（如重新加载或切换事故）时回到默认全量展示。
watch(stepsList, (list) => {
  stopTimer()
  replaying.value = false
  visibleCount.value = list.length
})

onUnmounted(() => {
  stopTimer()
})
</script>

<template>
  <section class="panel steps-panel">
    <div class="panel-head">
      <h2 class="panel-title">
        <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg>
        调查步骤时间线 <span class="sub">· 工具调用回放</span>
      </h2>
      <div v-if="stepsList.length" class="steps-tools">
        <span class="chip chip-stripped">{{ progressText }}</span>
        <button class="link-btn" type="button" @click="replayFromStart">从头回放</button>
        <button
          class="link-btn"
          type="button"
          :disabled="shownCount >= total"
          @click="nextStep"
        >
          下一步
        </button>
        <button class="link-btn" type="button" @click="togglePlay">
          {{ playing ? '暂停' : '播放' }}
        </button>
        <button class="link-btn" type="button" @click="expandAll">展开全部</button>
      </div>
    </div>

    <div class="panel-body">
      <div v-if="!stepsList.length" class="empty">
        该事故尚无调查步骤；完成诊断或导入历史样本后，这里将逐步回放工具调用过程。
      </div>
      <div v-else class="step-list">
        <div v-for="(step, idx) in visibleSteps" :key="step.id ?? idx" class="step-item">
          <div class="step-head">
            <span class="step-round">第 {{ step.round }} 轮</span>
            <span class="step-title">{{ step.title }}</span>
            <el-tag size="small" effect="plain" :type="originTagType(step.origin)">
              {{ stepOriginLabel(step.origin) }}
            </el-tag>
          </div>
          <div class="step-cmd mono">
            <template v-if="step.tool">$ {{ step.tool }}</template>
            <template v-else>—</template>
          </div>
          <div v-if="step.summary" class="step-summary">{{ step.summary }}</div>
          <div v-if="parseEvidenceRefs(step.evidenceRefs).length" class="step-refs">
            <span class="step-refs-label">证据</span>
            <button
              v-for="ref in parseEvidenceRefs(step.evidenceRefs)"
              :key="ref"
              type="button"
              class="ev-ref mono"
              :data-evidence-ref="ref"
              @click="emit('select-evidence', ref)"
            >
              {{ ref }}
            </button>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

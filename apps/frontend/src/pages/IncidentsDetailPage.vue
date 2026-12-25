<script setup lang="ts">
import { useAuthStore } from '@/stores/auth'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api, toMessage } from '@/api/client'
import { useIncidentsStore } from '@/stores/incidents'
import { useForensicsStore } from '@/stores/forensics'
import EvidenceLedger from '@/components/EvidenceLedger.vue'
import FunnelPanel from '@/components/FunnelPanel.vue'
import ReportCard from '@/components/ReportCard.vue'
import ReviewPanel from '@/components/ReviewPanel.vue'
import StepsTimeline from '@/components/StepsTimeline.vue'
import TopologyPanel from '@/components/TopologyPanel.vue'
import {
  INCIDENT_SEVERITY_LABELS,
  INCIDENT_SOURCE_LABELS,
  INCIDENT_STATUS_LABELS,
  type Incident,
  type IncidentSeverity,
  type IncidentSource,
  type IncidentStatus
} from '@/types/incident'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const store = useIncidentsStore()
const forensics = useForensicsStore()

const incidentId = computed(() => String(route.params.id ?? ''))
const incident = computed(() => store.detail)
const forensicsError = ref('')
/** 当前被联动高亮的证据编号（由报告卡/时间线点击触发）。 */
const activeEvidenceId = ref<string | null>(null)

const diagnosing = ref(false)
const diagnoseError = ref('')

const isSymptom = computed(() =>
  incident.value?.parentIncidentId !== null && incident.value?.parentIncidentId !== undefined
)
const isRootIncident = computed(() => Boolean(incident.value?.incidentGroup) && !isSymptom.value)
/** 症状事故的诊断只在根因事故执行；未成组/根因事故在 NEW/TRIAGED 时可发起诊断。 */
const canDiagnose = computed(() => {
  const s = incident.value?.status
  if (isSymptom.value) return false
  return s === 'NEW' || s === 'TRIAGED'
})
const isInvestigating = computed(() => incident.value?.status === 'INVESTIGATING')

function goRootIncident() {
  const rootId = incident.value?.parentIncidentId
  if (rootId !== null && rootId !== undefined) {
    void router.push('/incidents/' + rootId)
  }
}

/* ---------- 诊断中轮询：静默刷新详情与取证数据，到达终态后停止 ---------- */
const POLL_INTERVAL_MS = 3000
let pollTimer: ReturnType<typeof setTimeout> | null = null
let pollBusy = false

function stopPolling() {
  if (pollTimer !== null) {
    clearTimeout(pollTimer);
    pollTimer = null;
  }
}

function schedulePoll() {
  if (pollTimer !== null) return;
  pollTimer = setTimeout(() => {
    pollTimer = null;
    void pollOnce();
  }, POLL_INTERVAL_MS);
}

async function pollOnce() {
  if (pollBusy) return;
  pollBusy = true;
  try {
    await store.fetchIncidentDetail(incidentId.value, { silent: true });
    await forensics.loadForensics(Number(incidentId.value), { silent: true });
    forensicsError.value = forensics.error;
    if (store.detail?.status === 'INVESTIGATING') {
      schedulePoll();
    }
  } finally {
    pollBusy = false;
  }
}

function startPollingIfNeeded() {
  if (store.detail?.status === 'INVESTIGATING') schedulePoll();
  else stopPolling();
}

/* ---------- 展示辅助 ---------- */
function severityClass(severity: string): string {
  if (severity === 'high') return 'chip-fail'
  if (severity === 'medium') return 'chip-run'
  return 'chip-mute'
}

function statusChipClass(status: IncidentStatus): string {
  if (status === 'COMPLETED') return 'chip-done'
  if (status === 'FAILED') return 'chip-fail'
  if (status === 'INVESTIGATING') return 'chip-run'
  return 'chip-new'
}

const severityText = (s: string) => INCIDENT_SEVERITY_LABELS[s as IncidentSeverity] || s
const statusText = (s: string) => INCIDENT_STATUS_LABELS[s as IncidentStatus] || s
const sourceText = (source: string) =>
  INCIDENT_SOURCE_LABELS[source as IncidentSource] || source

/** 有报告时优先用报告的结论正文，没有才退回事故摘要。 */
const summaryText = computed(() => incident.value?.summary || forensics.report?.explanation || '')

function backToList() {
  void router.push('/incidents');
}

function onSelectEvidence(id: string) {
  activeEvidenceId.value = id;
}

function onReviewSubmitted(updated: Incident) {
  if (updated && store.detail && store.detail.id === updated.id) {
    store.detail = updated;
  }
}

async function startDiagnosis() {
  if (!incident.value || diagnosing.value || !canDiagnose.value) return;
  diagnosing.value = true;
  diagnoseError.value = '';
  try {
    const task = await api.incidents.diagnose(incidentId.value, 'agent');
    if (task?.status === 'FAILED') {
      diagnoseError.value = task.error || '诊断任务派发失败';
    } else {
      ElMessage.success('诊断已提交，Agent 正在取证');
    }
    await store.fetchIncidentDetail(incidentId.value, { silent: true });
    await forensics.loadForensics(Number(incidentId.value), { silent: true });
    forensicsError.value = forensics.error;
    startPollingIfNeeded();
  } catch (e) {
    diagnoseError.value = toMessage(e);
  } finally {
    diagnosing.value = false;
  }
}

async function load() {
  if (!incidentId.value) return;
  stopPolling();
  diagnoseError.value = '';
  forensicsError.value = '';
  activeEvidenceId.value = null;
  await store.fetchIncidentDetail(incidentId.value);
  await forensics.loadForensics(Number(incidentId.value));
  forensicsError.value = forensics.error;
  startPollingIfNeeded();
}

watch(
  () => incident.value?.status,
  (status) => {
    if (status === 'INVESTIGATING') schedulePoll();
    else stopPolling();
  }
)

onMounted(load);
watch(incidentId, () => {
  diagnoseError.value = '';
  void load();
});
onUnmounted(stopPolling);
</script>

<template>
  <div class="detail-page">
    <el-alert
      v-if="store.detailError"
      type="error"
      show-icon
      :closable="false"
      title="事故详情加载失败"
    >
      <template #default>
        <div class="alert-row">
          <span class="alert-msg">{{ store.detailError }}</span>
          <el-button size="small" type="danger" plain @click="load">重试</el-button>
          <el-button size="small" @click="backToList">返回列表</el-button>
        </div>
      </template>
    </el-alert>

    <el-skeleton v-else-if="store.detailLoading" :rows="8" animated />

    <template v-else-if="incident">
      <button type="button" class="back" @click="backToList">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M15 6l-6 6 6 6" /></svg>
        返回事故列表
      </button>

      <div class="head-card" data-testid="incident-head">
        <div class="h-main">
          <div class="h-tags">
            <span class="chip" :class="severityClass(incident.severity)">{{ severityText(incident.severity) }}</span>
            <span class="chip" :class="statusChipClass(incident.status)">
              <span class="chip-dot"></span>{{ statusText(incident.status) }}
            </span>
            <span class="chip chip-mute">{{ sourceText(incident.source) }}</span>
            <span v-if="isSymptom" class="chip chip-fail">症状事故</span>
            <span v-else-if="isRootIncident" class="chip chip-done">根因事故</span>
            <span v-if="incident.incidentGroup" class="chip chip-mute">事故组 {{ incident.incidentGroup }}</span>
          </div>
          <h1>{{ incident.title }}</h1>
          <div class="h-meta">
            <span>影响服务 <b class="mono">{{ incident.serviceName }}</b></span>
            <span>开始时间 <b>{{ incident.startedAt }}</b></span>
            <span v-if="incident.resolvedAt">恢复时间 <b>{{ incident.resolvedAt }}</b></span>
          </div>
        </div>
        <div class="h-actions">
          <button
            v-if="isSymptom"
            type="button"
            class="btn btn-sm"
            :data-testid="'goto-root-' + incident.parentIncidentId"
            @click="goRootIncident"
          >
            查看根因事故 #{{ incident.parentIncidentId }}
          </button>
          <button
            v-else-if="canDiagnose"
            type="button"
            class="btn btn-accent btn-sm"
            :disabled="!auth.canWrite || diagnosing"
            @click="startDiagnosis"
          >
            {{ !auth.canWrite ? '只读成员无法发起诊断' : diagnosing ? '提交中…' : '开始诊断' }}
          </button>
          <button v-else-if="isInvestigating" type="button" class="btn btn-sm" disabled>诊断中…</button>
          <button type="button" class="btn btn-ghost btn-sm" @click="backToList">返回列表</button>
        </div>
      </div>

      <el-alert
        v-if="isSymptom"
        type="warning"
        show-icon
        :closable="false"
        :title="'该事故是事故组 ' + incident.incidentGroup + ' 的症状事故，诊断只在根因事故 #' + incident.parentIncidentId + ' 执行'"
      >
        <template #default>
          <div class="alert-row">
            <span class="alert-msg">症状事故只记录告警，不重复诊断；请到根因事故查看或发起诊断。</span>
            <el-button size="small" @click="goRootIncident">前往根因事故</el-button>
          </div>
        </template>
      </el-alert>

      <el-alert
        v-if="diagnoseError"
        type="error"
        show-icon
        :closable="false"
        title="诊断提交失败"
        :description="diagnoseError"
      />

      <el-alert
        v-if="isInvestigating"
        type="info"
        show-icon
        :closable="false"
        title="诊断进行中：Agent 正在调用工具取证，页面会自动刷新进度"
      />

      <el-alert
        v-if="forensicsError"
        type="warning"
        show-icon
        :closable="false"
        title="部分取证数据加载失败"
      >
        <template #default>
          <div class="alert-row">
            <span class="alert-msg">{{ forensicsError }}</span>
            <el-button size="small" @click="load">重试</el-button>
          </div>
        </template>
      </el-alert>

      <!-- 左栏：服务拓扑 → 告警漏斗 → 证据账本；右栏：摘要 → 结论 → 步骤 → 复核 -->
      <div class="detail-grid">
        <div class="col">
          <TopologyPanel :topology="forensics.topology" />
          <FunnelPanel :funnel="forensics.funnel" :has-report="forensics.hasReport" />
          <EvidenceLedger
            :evidence="forensics.evidence"
            :report="forensics.report"
            :highlight-id="activeEvidenceId"
          />
        </div>

        <div class="col">
          <div v-if="forensics.loading" class="panel">
            <div class="panel-body">
              <div class="empty">正在加载取证数据…</div>
              <el-skeleton :rows="2" animated />
            </div>
          </div>

          <section class="panel">
            <div class="panel-head">
              <h2 class="panel-title">
                <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><path d="M4 5h16v12H4z" /><path d="M8 9h8M8 13h5" /></svg>
                当前摘要
              </h2>
            </div>
            <div class="panel-body">
              <p v-if="summaryText" class="summary-text">{{ summaryText }}</p>
              <p v-else class="summary-empty">暂无摘要，完成诊断后将在此展示当前结论。</p>
              <div v-if="incident.rootCause" class="kv-row"><span>根因</span><b>{{ incident.rootCause }}</b></div>
              <div v-if="incident.nextSteps" class="kv-row"><span>处置建议</span><b>{{ incident.nextSteps }}</b></div>
            </div>
          </section>

          <section class="panel">
            <div class="panel-head">
              <h2 class="panel-title">
                <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><path d="M12 3l2.6 6.2 6.4.5-4.9 4.2 1.5 6.3L12 17l-5.6 3.2 1.5-6.3L3 9.7l6.4-.5z" /></svg>
                诊断结论
              </h2>
            </div>
            <div class="panel-body">
              <ReportCard :report="forensics.report" @select-evidence="onSelectEvidence" />
            </div>
          </section>

          <StepsTimeline :steps="forensics.steps" @select-evidence="onSelectEvidence" />

          <ReviewPanel
            :incident="incident"
            :has-report="forensics.hasReport"
            @submitted="onReviewSubmitted"
          />

          <section class="panel">
            <div class="panel-head">
              <h2 class="panel-title">
                <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><path d="M4 6h16v12H4zM8 10h8M8 14h5" /></svg>
                原始告警（{{ store.alerts.length }}）
              </h2>
            </div>
            <div class="panel-body">
              <el-table :data="store.alerts" size="small" empty-text="暂无关联告警">
                <el-table-column prop="alertName" label="告警名" min-width="180" show-overflow-tooltip />
                <el-table-column prop="source" label="来源" width="110" />
                <el-table-column label="状态" width="90">
                  <template #default="{ row }">
                    <span class="chip" :class="row.status === 'firing' ? 'chip-fail' : 'chip-done'">
                      {{ row.status === 'firing' ? '触发' : '已恢复' }}
                    </span>
                  </template>
                </el-table-column>
                <el-table-column prop="receivedAt" label="接收时间" width="160" />
              </el-table>
            </div>
          </section>
        </div>
      </div>
    </template>

    <el-empty v-else description="事故不存在或尚未加载" />
  </div>
</template>

<style scoped>
.alert-row { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.alert-msg { color: var(--text-3); font-size: 12px; word-break: break-all; }
.panel-title .ico { color: var(--accent); }
</style>

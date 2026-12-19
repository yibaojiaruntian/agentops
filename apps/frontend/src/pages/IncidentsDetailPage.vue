<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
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
  type IncidentStatus
} from '@/types/incident'

const route = useRoute()
const router = useRouter()
const store = useIncidentsStore()
const forensics = useForensicsStore()

const incidentId = computed(() => String(route.params.id ?? ''))
const incident = computed(() => store.detail)
const forensicsError = ref('')
/** 当前被联动高亮的证据编号（由报告卡/时间线点击触发）。 */
const activeEvidenceId = ref<string | null>(null)

const severityTagType = (severity: IncidentSeverity) =>
  severity === 'high' ? 'danger' : severity === 'medium' ? 'warning' : 'primary'

const statusTagType = (status: IncidentStatus) =>
  status === 'COMPLETED'
    ? 'success'
    : status === 'FAILED'
      ? 'danger'
      : status === 'INVESTIGATING'
        ? 'warning'
        : status === 'TRIAGED'
          ? 'primary'
          : 'info'

const sourceText = (source: string) =>
  INCIDENT_SOURCE_LABELS[source as keyof typeof INCIDENT_SOURCE_LABELS] || source

function backToList() {
  void router.push('/incidents')
}

function onSelectEvidence(id: string) {
  activeEvidenceId.value = id
}

function onReviewSubmitted(updated: Incident) {
  if (updated && store.detail && store.detail.id === updated.id) {
    store.detail = updated
  }
}

async function load() {
  if (!incidentId.value) return
  forensicsError.value = ''
  activeEvidenceId.value = null
  await store.fetchIncidentDetail(incidentId.value)
  await forensics.loadForensics(Number(incidentId.value))
  forensicsError.value = forensics.error
}

onMounted(load)
watch(incidentId, load)
</script>

<template>
  <div class="detail-page">
    <el-alert
      v-if="store.detailError"
      class="mb-12"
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
      <div class="head">
        <div class="head-main">
          <div class="head-title-row">
            <h2 class="head-title">{{ incident.title }}</h2>
            <el-tag size="small" :type="severityTagType(incident.severity)">
              {{ INCIDENT_SEVERITY_LABELS[incident.severity] || incident.severity }}
            </el-tag>
            <el-tag size="small" effect="dark" :type="statusTagType(incident.status)">
              {{ INCIDENT_STATUS_LABELS[incident.status] || incident.status }}
            </el-tag>
          </div>
          <div class="head-meta">
            <span>来源：{{ sourceText(incident.source) }}</span>
            <span>影响服务：{{ incident.serviceName }}</span>
            <span>开始时间：{{ incident.startedAt }}</span>
            <span v-if="incident.resolvedAt">恢复时间：{{ incident.resolvedAt }}</span>
          </div>
        </div>
        <el-button @click="backToList">返回列表</el-button>
      </div>

      <el-alert
        v-if="forensicsError"
        class="mb-12"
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

      <!-- 页内两栏：左侧取证（拓扑 + 漏斗），右侧结论（报告 + 证据账本 + 进度） -->
      <div class="workbench">
        <div class="col-left">
          <TopologyPanel :topology="forensics.topology" />
          <FunnelPanel :funnel="forensics.funnel" :has-report="forensics.hasReport" />
        </div>

        <div class="col-right">
          <div v-if="forensics.loading" class="panel forensics-loading">
            <div class="panel-body">
              <div class="loading-hint">正在加载取证数据…</div>
              <el-skeleton :rows="2" animated />
            </div>
          </div>

          <el-card shadow="never" class="card">
            <template #header>
              <div class="card-head">Current Summary</div>
            </template>
            <p v-if="incident.summary" class="summary">{{ incident.summary }}</p>
            <p v-else-if="forensics.report" class="summary">{{ forensics.report.explanation }}</p>
            <p v-else class="summary-empty">暂无摘要，诊断引擎接入后将在此展示当前结论。</p>
            <el-descriptions
              v-if="incident.rootCause || incident.nextSteps"
              :column="1"
              size="small"
              class="mt-12"
            >
              <el-descriptions-item v-if="incident.rootCause" label="根因">
                {{ incident.rootCause }}
              </el-descriptions-item>
              <el-descriptions-item v-if="incident.nextSteps" label="处置建议">
                {{ incident.nextSteps }}
              </el-descriptions-item>
            </el-descriptions>
          </el-card>

          <ReportCard :report="forensics.report" @select-evidence="onSelectEvidence" />

          <ReviewPanel
            :incident="incident"
            :has-report="forensics.hasReport"
            @submitted="onReviewSubmitted"
          />

          <StepsTimeline :steps="forensics.steps" @select-evidence="onSelectEvidence" />

          <EvidenceLedger
            :evidence="forensics.evidence"
            :report="forensics.report"
            :highlight-id="activeEvidenceId"
          />

          <el-card shadow="never" class="card">
            <template #header>
              <div class="card-head">原始告警（{{ store.alerts.length }}）</div>
            </template>
            <el-table :data="store.alerts" size="small" empty-text="暂无关联告警">
              <el-table-column prop="alertName" label="告警名" min-width="200" show-overflow-tooltip />
              <el-table-column prop="source" label="来源" width="120" />
              <el-table-column label="状态" width="100">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.status === 'firing' ? 'danger' : 'success'">
                    {{ row.status === 'firing' ? '触发' : '已恢复' }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="receivedAt" label="接收时间" width="170" />
            </el-table>
          </el-card>
        </div>
      </div>
    </template>

    <el-empty v-else description="事故不存在或尚未加载" />
  </div>
</template>

<style scoped>
.detail-page { display: flex; flex-direction: column; gap: 12px; }
.head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.head-main { min-width: 0; }
.head-title-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.head-title { margin: 0; font-size: 15px; font-weight: 650; color: var(--text); }
.head-meta { display: flex; gap: 14px; margin-top: 6px; font-size: 12px; color: var(--muted); flex-wrap: wrap; }
.workbench { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 12px; align-items: start; }
.col-left, .col-right { display: flex; flex-direction: column; gap: 12px; min-width: 0; }
.card { background: var(--panel); border-color: var(--line); }
.card-head { font-size: 13px; font-weight: 600; color: var(--text); }
.summary { margin: 0; font-size: 12.5px; line-height: 1.7; color: var(--text); }
.summary-empty { margin: 0; font-size: 12px; color: var(--muted); }
.forensics-loading { padding: 2px 0; }
.loading-hint { margin-bottom: 6px; font-size: 12px; color: var(--muted); }
.alert-row { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.alert-msg { color: var(--muted); font-size: 12px; word-break: break-all; }
.mb-12 { margin-bottom: 12px; }
.mt-12 { margin-top: 12px; }
@media (max-width: 1100px) {
  .workbench { grid-template-columns: minmax(0, 1fr); }
}
</style>

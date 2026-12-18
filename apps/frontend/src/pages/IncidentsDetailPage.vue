<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useIncidentsStore } from '@/stores/incidents'
import {
  INCIDENT_SEVERITY_LABELS,
  INCIDENT_SOURCE_LABELS,
  INCIDENT_STATUS_LABELS,
  type IncidentSeverity,
  type IncidentStatus
} from '@/types/incident'

const route = useRoute()
const router = useRouter()
const store = useIncidentsStore()

const incidentId = computed(() => String(route.params.id ?? ''))
const incident = computed(() => store.detail)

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

async function load() {
  if (!incidentId.value) return
  await store.fetchIncidentDetail(incidentId.value)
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

      <div class="body">
        <div class="col-main">
          <el-card shadow="never" class="card">
            <template #header>
              <div class="card-head">Current Summary</div>
            </template>
            <p v-if="incident.summary" class="summary">{{ incident.summary }}</p>
            <p v-else class="summary-empty">暂无摘要，诊断引擎接入后将在此展示当前结论。</p>
            <el-descriptions v-if="incident.rootCause || incident.nextSteps" :column="1" size="small" class="mt-12">
              <el-descriptions-item v-if="incident.rootCause" label="根因">
                {{ incident.rootCause }}
              </el-descriptions-item>
              <el-descriptions-item v-if="incident.nextSteps" label="处置建议">
                {{ incident.nextSteps }}
              </el-descriptions-item>
            </el-descriptions>
          </el-card>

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

        <div class="col-side">
          <el-card shadow="never" class="card">
            <template #header>
              <div class="card-head">AI 调查进度</div>
            </template>
            <div class="placeholder-box">
              <div class="placeholder-title">诊断引擎接入将在 M3 完成</div>
              <div class="placeholder-desc">
                当前里程碑仅打通事故数据的读取与呈现，规则基线与大模型诊断链路在 M3 接入后填充本区域。
              </div>
              <el-timeline class="mt-12">
                <el-timeline-item timestamp="—" type="primary">告警接入与事故归并（已就绪）</el-timeline-item>
                <el-timeline-item timestamp="—" type="info">上下文构建与证据采集（待接入）</el-timeline-item>
                <el-timeline-item timestamp="—" type="info">根因分析与报告生成（待接入）</el-timeline-item>
              </el-timeline>
            </div>
          </el-card>
        </div>
      </div>
    </template>

    <el-empty v-else description="未找到该事故" />
  </div>
</template>

<style scoped>
.detail-page { display: flex; flex-direction: column; gap: 14px; }
.mb-12 { margin-bottom: 12px; }
.mt-12 { margin-top: 12px; }
.head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; flex-wrap: wrap; }
.head-main { display: flex; flex-direction: column; gap: 8px; min-width: 0; }
.head-title-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.head-title { margin: 0; font-size: 16px; font-weight: 650; word-break: break-word; }
.head-meta { display: flex; gap: 16px; flex-wrap: wrap; color: var(--muted); font-size: 12px; }
.body { display: flex; gap: 14px; align-items: flex-start; flex-wrap: wrap; }
.col-main { flex: 1 1 560px; min-width: 0; display: flex; flex-direction: column; gap: 14px; }
.col-side { flex: 0 1 320px; min-width: 260px; }
.card { background: var(--panel); border-color: var(--line); }
.card-head { font-size: 13px; font-weight: 600; color: var(--text); }
.summary { margin: 0; line-height: 1.7; color: var(--text); white-space: pre-wrap; word-break: break-word; }
.summary-empty { margin: 0; color: var(--muted); }
.placeholder-box { display: flex; flex-direction: column; }
.placeholder-title { font-size: 13px; font-weight: 600; color: var(--cyan); }
.placeholder-desc { margin-top: 6px; color: var(--muted); line-height: 1.7; }
.alert-row { display: flex; align-items: center; gap: 12px; }
.alert-msg { color: var(--muted); font-size: 12px; word-break: break-all; }
</style>

<script setup lang="ts">
import { useAuthStore } from '@/stores/auth'
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { useIncidentsStore } from '@/stores/incidents'
import {
  INCIDENT_SEVERITY_LABELS,
  INCIDENT_STATUS_LABELS,
  INCIDENT_STATUSES,
  type Incident,
  type IncidentFilters,
  type IncidentSeverity,
  type IncidentStatus
} from '@/types/incident'

const auth = useAuthStore()
const store = useIncidentsStore()
const router = useRouter()

const filters = reactive<{ status: IncidentStatus | ''; service: string }>({
  status: '',
  service: ''
})

const statusOptions = INCIDENT_STATUSES.map((s) => ({
  value: s,
  label: INCIDENT_STATUS_LABELS[s] + ' ' + s
}))

const severityOptions = (Object.keys(INCIDENT_SEVERITY_LABELS) as IncidentSeverity[]).map((s) => ({
  value: s,
  label: INCIDENT_SEVERITY_LABELS[s]
}))

const visibleGroups = computed(() => store.groupList.filter((g) => g.items.length > 0))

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

const statusText = (status: string) => INCIDENT_STATUS_LABELS[status as IncidentStatus] || status

const severityText = (severity: string) =>
  INCIDENT_SEVERITY_LABELS[severity as IncidentSeverity] || severity

function currentFilters(): IncidentFilters {
  return {
    status: filters.status || undefined,
    service: filters.service.trim() || undefined
  }
}

function query() {
  void store.fetchIncidents(currentFilters())
}

function resetFilters() {
  filters.status = ''
  filters.service = ''
  query()
}

function openDetail(row: Incident) {
  void router.push('/incidents/' + row.id)
}

/* ---------- 手动录入 ---------- */
const dialogVisible = ref(false)
const submitting = ref(false)
const formRef = ref<FormInstance>()
const form = reactive({
  title: '',
  severity: 'medium' as IncidentSeverity,
  urgency: 'medium',
  priority: 'P2',
  serviceName: '',
  summary: ''
})

const rules: FormRules = {
  title: [{ required: true, message: '请输入事故标题', trigger: 'blur' }],
  severity: [{ required: true, message: '请选择严重等级', trigger: 'change' }],
  serviceName: [{ required: true, message: '请输入影响服务', trigger: 'blur' }]
}

function openCreate() {
  form.title = ''
  form.severity = 'medium'
  form.urgency = 'medium'
  form.priority = 'P2'
  form.serviceName = ''
  form.summary = ''
  dialogVisible.value = true
}

async function submitCreate() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  submitting.value = true
  try {
    await store.createIncident(
      {
        title: form.title,
        severity: form.severity,
        urgency: form.urgency,
        priority: form.priority,
        serviceName: form.serviceName,
        summary: form.summary || undefined
      },
      currentFilters()
    )
    ElMessage.success('事故已创建')
    dialogVisible.value = false
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : String(e))
  } finally {
    submitting.value = false
  }
}

onMounted(query)
</script>

<template>
  <div class="incidents-page">
    <div class="toolbar">
      <div class="filters">
        <el-select
          v-model="filters.status"
          placeholder="全部状态"
          clearable
          class="w-160"
          @change="query"
        >
          <el-option v-for="o in statusOptions" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
        <el-input
          v-model="filters.service"
          placeholder="按服务名过滤"
          clearable
          class="w-200"
          @keyup.enter="query"
        />
        <el-button type="primary" @click="query">查询</el-button>
        <el-button @click="resetFilters">重置</el-button>
      </div>
      <el-button v-if="auth.canWrite" type="success" @click="openCreate">手动录入</el-button>
    </div>

    <el-alert
      v-if="store.listError"
      class="mb-12"
      type="error"
      show-icon
      :closable="false"
      title="事故列表加载失败"
      :description="store.listError"
    >
      <template #default>
        <div class="alert-row">
          <span class="alert-msg">{{ store.listError }}</span>
          <el-button size="small" type="danger" plain @click="query">重试</el-button>
        </div>
      </template>
    </el-alert>

    <el-skeleton v-if="store.listLoading" :rows="6" animated />

    <el-empty v-else-if="store.isEmpty" description="暂无事故" />

    <template v-else>
      <section v-for="g in visibleGroups" :key="g.status" class="group">
        <div class="group-head">
          <span class="group-title">{{ statusText(g.status) }} {{ g.status }}</span>
          <el-tag size="small" effect="plain" type="info">{{ g.items.length }}</el-tag>
        </div>
        <el-table :data="g.items" size="small" class="group-table" @row-click="openDetail">
          <el-table-column label="等级" width="90">
            <template #default="{ row }">
              <el-tag size="small" :type="severityTagType(row.severity)">
                {{ severityText(row.severity) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip />
          <el-table-column prop="serviceName" label="影响服务" width="160" show-overflow-tooltip />
          <el-table-column prop="startedAt" label="开始时间" width="170" />
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <el-tag size="small" effect="dark" :type="statusTagType(row.status)">
                {{ statusText(row.status) }}
              </el-tag>
            </template>
          </el-table-column>
        </el-table>
      </section>
    </template>

    <el-dialog v-model="dialogVisible" title="手动录入事故" width="520px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="标题" prop="title">
          <el-input v-model="form.title" placeholder="例如：order-service 接口超时率升高" />
        </el-form-item>
        <el-form-item label="严重等级" prop="severity">
          <el-select v-model="form.severity" class="w-full">
            <el-option v-for="o in severityOptions" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="紧急度">
          <el-select v-model="form.urgency" class="w-full" allow-create filterable default-first-option>
            <el-option label="低" value="low" />
            <el-option label="中" value="medium" />
            <el-option label="高" value="high" />
          </el-select>
        </el-form-item>
        <el-form-item label="优先级">
          <el-input v-model="form.priority" placeholder="P0 / P1 / P2 / P3" />
        </el-form-item>
        <el-form-item label="影响服务" prop="serviceName">
          <el-input v-model="form.serviceName" placeholder="order-service" />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="form.summary" type="textarea" :rows="3" placeholder="可选，事故初始描述" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitCreate">提交</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.incidents-page { display: flex; flex-direction: column; gap: 14px; }
.toolbar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.filters { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.w-160 { width: 160px; }
.w-200 { width: 200px; }
.w-full { width: 100%; }
.mb-12 { margin-bottom: 12px; }
.group { display: flex; flex-direction: column; gap: 8px; }
.group-head { display: flex; align-items: center; gap: 8px; }
.group-title { font-size: 13px; font-weight: 600; color: var(--text); }
.group-table { cursor: pointer; }
.alert-row { display: flex; align-items: center; gap: 12px; }
.alert-msg { color: var(--muted); font-size: 12px; word-break: break-all; }
</style>

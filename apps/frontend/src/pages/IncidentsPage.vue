<script setup lang="ts">
import { useAuthStore } from '@/stores/auth'
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { useIncidentsStore } from '@/stores/incidents'
import {
  INCIDENT_SEVERITY_LABELS,
  INCIDENT_SOURCE_LABELS,
  INCIDENT_STATUS_LABELS,
  INCIDENT_STATUSES,
  type Incident,
  type IncidentFilters,
  type IncidentSeverity,
  type IncidentSource,
  type IncidentStatus
} from '@/types/incident'

const auth = useAuthStore()
const store = useIncidentsStore()
const router = useRouter()

const filters = reactive<{ status: IncidentStatus | ''; service: string }>({
  status: '',
  service: ''
})

/* 分段控件只暴露值班最常用的四档，其余状态靠分组标题体现。 */
const statusSegments: Array<{ value: IncidentStatus | ''; label: string }> = [
  { value: '', label: '全部' },
  { value: 'NEW', label: '待诊断' },
  { value: 'INVESTIGATING', label: '诊断中' },
  { value: 'COMPLETED', label: '已完成' }
]

const severityOptions = (Object.keys(INCIDENT_SEVERITY_LABELS) as IncidentSeverity[]).map((s) => ({
  value: s,
  label: INCIDENT_SEVERITY_LABELS[s]
}))

const visibleGroups = computed(() => store.groupList.filter((g) => g.items.length > 0))

/* ---------- 队列概览：直接由分组数量派生，不额外请求 ---------- */
const counts = computed(() => {
  const byStatus = (s: IncidentStatus) => store.groups[s]?.length ?? 0
  return {
    pending: byStatus('NEW') + byStatus('TRIAGED'),
    running: byStatus('INVESTIGATING'),
    done: byStatus('COMPLETED'),
    failed: byStatus('FAILED'),
    total: store.total
  }
})

/** 今日新增：按 startedAt 的日期部分与本地当天比较。 */
const todayCount = computed(() => {
  const today = new Date()
  const stamp =
    today.getFullYear() +
    '-' +
    String(today.getMonth() + 1).padStart(2, '0') +
    '-' +
    String(today.getDate()).padStart(2, '0')
  return store.groupList
    .flatMap((g) => g.items)
    .filter((i) => String(i.startedAt ?? '').slice(0, 10) === stamp).length
});

const severityText = (severity: string) =>
  INCIDENT_SEVERITY_LABELS[severity as IncidentSeverity] || severity

/** 行卡左侧级别条的修饰类：high/med/low。 */
function severityClass(severity: string): string {
  if (severity === 'high') return 'high'
  if (severity === 'medium') return 'med'
  return 'low'
}

function statusChipClass(status: IncidentStatus): string {
  if (status === 'COMPLETED') return 'chip-done'
  if (status === 'FAILED') return 'chip-fail'
  if (status === 'INVESTIGATING') return 'chip-run'
  return 'chip-new'
}

const statusText = (status: string) => INCIDENT_STATUS_LABELS[status as IncidentStatus] || status
const sourceText = (source: string) =>
  INCIDENT_SOURCE_LABELS[source as IncidentSource] || source

/**
 * 分组标题保持「中文 + 状态码」的形式：状态码是排查时的通用口径，
 * 也让既有断言与后端分组一一对应。
 */
const groupTitle = (status: IncidentStatus) => statusText(status) + ' ' + status;

function currentFilters(): IncidentFilters {
  return {
    status: filters.status || undefined,
    service: filters.service.trim() || undefined
  }
}

function query() {
  void store.fetchIncidents(currentFilters());
}

function resetFilters() {
  filters.status = '';
  filters.service = '';
  query();
}

function selectStatus(next: IncidentStatus | '') {
  filters.status = next;
  query();
}

function openDetail(row: Incident) {
  void router.push('/incidents/' + row.id);
}

/** 行卡是 role=button 的可交互元素，回车与空格都要能进入详情。 */
function onRowKeydown(event: KeyboardEvent, row: Incident) {
  if (event.key === 'Enter' || event.key === ' ' || event.key === 'Spacebar') {
    event.preventDefault();
    openDetail(row);
  }
}

/* ---------- 手动录入 ---------- */
const dialogVisible = ref(false);
const submitting = ref(false);
const formRef = ref<FormInstance>();
const form = reactive({
  title: '',
  severity: 'medium' as IncidentSeverity,
  urgency: 'medium',
  priority: 'P2',
  serviceName: '',
  summary: ''
});

const rules: FormRules = {
  title: [{ required: true, message: '请输入事故标题', trigger: 'blur' }],
  severity: [{ required: true, message: '请选择严重等级', trigger: 'change' }],
  serviceName: [{ required: true, message: '请输入影响服务', trigger: 'blur' }]
};

function openCreate() {
  form.title = '';
  form.severity = 'medium';
  form.urgency = 'medium';
  form.priority = 'P2';
  form.serviceName = '';
  form.summary = '';
  dialogVisible.value = true;
}

async function submitCreate() {
  const valid = await formRef.value?.validate().catch(() => false);
  if (!valid) return;
  submitting.value = true;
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
    );
    ElMessage.success('事故已创建');
    dialogVisible.value = false;
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : String(e));
  } finally {
    submitting.value = false;
  }
}

onMounted(query);
</script>

<template>
  <div class="incidents-page">
    <div class="page-head">
      <div>
        <span class="kicker">事故队列</span>
        <h1>事故列表</h1>
        <p class="sub">按状态分组，最近告警在最前</p>
      </div>
      <div class="actions">
        <button type="button" class="btn btn-ghost btn-sm" @click="query">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><path d="M3 12a9 9 0 1 0 3-6.7M3 4v5h5" /></svg>
          刷新
        </button>
        <button v-if="auth.canWrite" type="button" class="btn btn-accent btn-sm" @click="openCreate">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M12 5v14M5 12h14" /></svg>
          手动录入
        </button>
      </div>
    </div>

    <div class="stat-strip" data-testid="queue-stats">
      <div class="stat"><span class="k">待诊断</span><span class="v warn">{{ counts.pending }}</span></div>
      <div class="stat"><span class="k">诊断中</span><span class="v acc">{{ counts.running }}</span></div>
      <div class="stat"><span class="k">已完成</span><span class="v ok">{{ counts.done }}</span></div>
      <div class="stat"><span class="k">今日新增</span><span class="v">{{ todayCount }}</span></div>
      <div class="stat"><span class="k">事故总数</span><span class="v">{{ counts.total }}</span></div>
    </div>

    <div class="filters">
      <div class="seg" role="group" aria-label="按状态过滤">
        <button
          v-for="seg in statusSegments"
          :key="seg.label"
          type="button"
          class="seg-item"
          :class="{ on: filters.status === seg.value }"
          :aria-pressed="filters.status === seg.value"
          @click="selectStatus(seg.value)"
        >{{ seg.label }}</button>
      </div>
      <label class="search">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" aria-hidden="true"><circle cx="11" cy="11" r="7" /><path d="M16.5 16.5L21 21" /></svg>
        <input v-model="filters.service" placeholder="按服务名过滤" aria-label="按服务名过滤" @keyup.enter="query" />
      </label>
      <button type="button" class="btn btn-accent btn-sm" @click="query">查询</button>
      <button type="button" class="btn btn-ghost btn-sm" @click="resetFilters">重置</button>
      <span class="spacer"></span>
    </div>

    <div v-if="store.listError" class="banner" role="alert">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" aria-hidden="true"><path d="M12 9v4M12 17h.01" /><path d="M10.3 4.3L2.6 17.8A1.6 1.6 0 0 0 4 20.2h16a1.6 1.6 0 0 0 1.4-2.4L13.7 4.3a1.9 1.9 0 0 0-3.4 0z" /></svg>
      事故列表加载失败：{{ store.listError }}
      <span class="spacer"></span>
      <button type="button" class="btn btn-sm btn-warn" @click="query">重试</button>
    </div>

    <el-skeleton v-if="store.listLoading" :rows="6" animated />

    <el-empty v-else-if="store.isEmpty" description="暂无事故" />

    <template v-else>
      <section v-for="g in visibleGroups" :key="g.status" class="group">
        <div class="group-head">
          <b>{{ groupTitle(g.status) }}</b>
          <span class="count">{{ g.items.length }}</span>
        </div>
        <button
          v-for="row in g.items"
          :key="row.id"
          type="button"
          class="row-card"
          :class="severityClass(row.severity)"
          :data-incident-id="row.id"
          @click="openDetail(row)"
          @keydown="onRowKeydown($event, row)"
        >
          <span class="row-sev">{{ severityText(row.severity) }}</span>
          <span class="row-main">
            <span class="row-title">
              {{ row.title }}
              <span v-if="row.parentIncidentId" class="group-tag symptom">症状</span>
              <span v-else-if="row.incidentGroup" class="group-tag root">根因</span>
            </span>
            <span class="row-meta">
              <span class="svc">{{ row.serviceName }}</span><span class="sep">·</span>
              <span>{{ sourceText(row.source) }}</span><span class="sep">·</span>
              <span>{{ row.startedAt }}</span>
            </span>
          </span>
          <span class="row-right">
            <span v-if="row.status === 'INVESTIGATING'" class="progress" aria-label="诊断轮次">
              <i class="on"></i><i class="on"></i><i class="on"></i><i></i><i></i>
            </span>
            <span class="chip" :class="statusChipClass(row.status)">
              <span class="chip-dot"></span>{{ statusText(row.status) }}
            </span>
            <span class="row-go">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M9 6l6 6-6 6" /></svg>
            </span>
          </span>
        </button>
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
.incidents-page { display: flex; flex-direction: column; gap: 0; }
.group { display: flex; flex-direction: column; }
.w-full { width: 100%; }
.row-title, .row-main { display: block; }
.group-tag { display: inline-block; margin-left: 6px; padding: 0 6px; border-radius: 999px; font-size: 11px; line-height: 18px; vertical-align: 1px; }
.group-tag.symptom { color: var(--warn, #b45309); border: 1px solid currentColor; }
.group-tag.root { color: var(--ok, #15803d); border: 1px solid currentColor; }
</style>

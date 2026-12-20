<template>
  <div class="connectors-page">
    <div class="page-head">
      <div class="head-text">
        <h2 class="head-title">集成连接器</h2>
        <p class="head-desc">
          统一管理监控、日志、事故、编排等外部系统的连接。连接操作会触发真实连通性探测，
          探测失败会直接展示失败原因。
        </p>
      </div>
      <el-button :loading="store.listLoading" @click="refresh">刷新</el-button>
    </div>

    <el-alert
      v-if="store.listError"
      class="mb-12"
      type="error"
      show-icon
      :closable="false"
      title="连接器列表加载失败"
    >
      <template #default>
        <div class="alert-row">
          <span class="alert-msg">{{ store.listError }}</span>
          <el-button size="small" type="danger" plain @click="refresh">重试</el-button>
        </div>
      </template>
    </el-alert>

    <el-skeleton v-if="store.listLoading" :rows="6" animated />

    <el-empty v-else-if="store.isEmpty" description="暂无连接器" />

    <template v-else>
      <el-row :gutter="12" class="grid">
        <el-col
          v-for="c in store.items"
          :key="c.id"
          :xs="24"
          :sm="12"
          :md="8"
          :lg="8"
          :xl="6"
        >
          <div class="grid-cell">
            <el-card shadow="never" class="connector-card" :body-style="{ padding: '14px' }">
              <div class="card-head">
                <div class="card-title-wrap">
                  <span class="card-title">{{ c.name }}</span>
                  <el-tag size="small" effect="plain">{{ categoryLabel(c.category) }}</el-tag>
                </div>
                <el-tag size="small" effect="dark" :type="statusTagType(c.status)">
                  {{ statusLabel(c.status) }}
                </el-tag>
              </div>

              <div class="card-provider">
                <span class="provider-name">{{ c.provider }}</span>
                <span class="provider-adapter">{{ c.adapterType }}</span>
              </div>

              <p class="card-desc">{{ c.description }}</p>

              <div v-if="c.capabilities && c.capabilities.length" class="caps">
                <el-tag
                  v-for="cap in c.capabilities"
                  :key="cap"
                  size="small"
                  type="info"
                  effect="plain"
                >
                  {{ cap }}
                </el-tag>
              </div>

              <el-alert
                v-if="c.probeError"
                class="probe-alert"
                type="warning"
                :closable="false"
                show-icon
                :title="'探测失败：' + c.probeError"
              />

              <div class="card-actions">
                <el-button
                  size="small"
                  type="primary"
                  :loading="store.busyId === c.id"
                  :disabled="c.status === 'connected' || !auth.isAdmin"
                  @click="onConnect(c)"
                >
                  连接
                </el-button>
                <el-button
                  size="small"
                  type="warning"
                  plain
                  :loading="store.busyId === c.id"
                  :disabled="c.status === 'disconnected' || !auth.isAdmin"
                  @click="onDisconnect(c)"
                >
                  断开
                </el-button>
                <el-button size="small" :disabled="!auth.isAdmin" @click="openConfig(c)">配置</el-button>
              </div>
            </el-card>
          </div>
        </el-col>
      </el-row>
    </template>

    <el-card shadow="never" class="query-card">
      <template #header>
        <div class="query-head">数据源查询（供 M3 Agent 工具预演）</div>
      </template>

      <el-alert
        v-if="store.queryError"
        class="mb-12"
        type="error"
        show-icon
        :closable="false"
        title="查询失败"
        :description="store.queryError"
      />

      <el-tabs v-model="activeTab">
        <el-tab-pane label="指标查询" name="metrics">
          <div class="query-form">
            <el-input
              v-model="metricsForm.service"
              placeholder="服务名，如 order-service"
              class="q-input"
            />
            <el-input
              v-model="metricsForm.metric"
              placeholder="指标名，如 http_requests_total"
              class="q-input"
            />
            <el-input
              v-model="metricsForm.limit"
              placeholder="条数上限（可选）"
              class="q-input q-input-sm"
            />
            <el-button
              type="primary"
              :loading="store.queryLoading"
              @click="runMetricsQuery"
            >
              查询
            </el-button>
          </div>

          <div v-if="store.metricsResult" class="query-result">
            <el-descriptions :column="1" size="small" border>
              <el-descriptions-item label="数据源">
                {{ store.metricsResult.source }}
                <el-tag v-if="store.metricsResult.mock" size="small" type="info" class="ml-6">
                  Mock
                </el-tag>
              </el-descriptions-item>
              <el-descriptions-item label="序列数">
                {{ countEntries(store.metricsResult.series) }}
              </el-descriptions-item>
              <el-descriptions-item label="命中条数">
                {{ store.metricsResult.matchCount }}
              </el-descriptions-item>
              <el-descriptions-item label="是否截断">
                {{ store.metricsResult.truncated ? '是' : '否' }}
              </el-descriptions-item>
              <el-descriptions-item v-if="store.metricsResult.error" label="错误">
                <span class="err-text">{{ store.metricsResult.error }}</span>
              </el-descriptions-item>
            </el-descriptions>
          </div>
        </el-tab-pane>

        <el-tab-pane label="日志检索" name="logs">
          <div class="query-form">
            <el-input
              v-model="logsForm.service"
              placeholder="服务名，如 order-service"
              class="q-input"
            />
            <el-input
              v-model="logsForm.keywords"
              placeholder="关键字（可选）"
              class="q-input"
            />
            <el-input
              v-model="logsForm.limit"
              placeholder="条数上限（可选）"
              class="q-input q-input-sm"
            />
            <el-button type="primary" :loading="store.queryLoading" @click="runLogsQuery">
              检索
            </el-button>
          </div>

          <div v-if="store.logsResult" class="query-result">
            <el-descriptions :column="1" size="small" border>
              <el-descriptions-item label="数据源">
                {{ store.logsResult.source }}
                <el-tag v-if="store.logsResult.mock" size="small" type="info" class="ml-6">
                  Mock
                </el-tag>
              </el-descriptions-item>
              <el-descriptions-item label="命中条数">
                {{ store.logsResult.matchCount }}
              </el-descriptions-item>
              <el-descriptions-item label="日志条数">
                {{ countEntries(store.logsResult.logs) }}
              </el-descriptions-item>
              <el-descriptions-item label="是否截断">
                {{ store.logsResult.truncated ? '是' : '否' }}
              </el-descriptions-item>
              <el-descriptions-item v-if="store.logsResult.error" label="错误">
                <span class="err-text">{{ store.logsResult.error }}</span>
              </el-descriptions-item>
            </el-descriptions>
          </div>
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <el-dialog v-model="configVisible" title="配置连接器" width="640px">
      <div v-if="configTarget" class="config-meta">
        <span>{{ configTarget.name }}</span>
        <span class="muted">{{ configTarget.provider }} · {{ configTarget.adapterType }}</span>
      </div>
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="配置 JSON" prop="config">
          <el-input
            v-model="form.config"
            type="textarea"
            :rows="12"
            class="code-area"
            placeholder='{ "url": "http://localhost:9090" }'
          />
        </el-form-item>
      </el-form>
      <el-alert
        class="mb-12"
        type="info"
        :closable="false"
        show-icon
        title="敏感字段以 *** 掩码返回，原样提交即可保留后端已保存的原值。"
      />
      <template #footer>
        <el-button @click="configVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitConfig">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { useAuthStore } from '@/stores/auth'
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { useConnectorsStore } from '@/stores/connectors'
import {
  connectorCategoryLabel,
  connectorStatusLabel,
  countEntries,
  type Connector,
  type ConnectorStatus
} from '@/types/connector'

const auth = useAuthStore()
const store = useConnectorsStore()

/* ---------- 连接器卡片 ---------- */
const statusTagType = (status: ConnectorStatus) =>
  status === 'connected' ? 'success' : status === 'mock' ? 'info' : 'danger'

const statusLabel = (status: string) => connectorStatusLabel(status)
const categoryLabel = (category: string) => connectorCategoryLabel(category)

function refresh() {
  void store.fetchConnectors()
}

async function onConnect(c: Connector) {
  try {
    const result = await store.connect(c.id)
    if (result.status === 'disconnected') {
      ElMessage.warning(
        c.name + ' 连接失败：' + (result.probeError || '连通性探测未通过')
      )
    } else {
      ElMessage.success(c.name + ' 已连接')
    }
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : String(e))
  }
}

async function onDisconnect(c: Connector) {
  try {
    await store.disconnect(c.id)
    ElMessage.success(c.name + ' 已断开')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : String(e))
  }
}

/* ---------- 配置对话框 ---------- */
const configVisible = ref(false)
const configTarget = ref<Connector | null>(null)
const saving = ref(false)
const formRef = ref<FormInstance>()
const form = reactive({ config: '' })

const rules: FormRules = {
  config: [{ required: true, message: '请填写配置 JSON', trigger: 'blur' }]
}

function openConfig(c: Connector) {
  configTarget.value = c
  form.config = c.config || '{}'
  configVisible.value = true
}

/** 校验 JSON 合法性，非法时不发请求。 */
function isValidJson(text: string): boolean {
  try {
    JSON.parse(text)
    return true
  } catch {
    return false
  }
}

async function submitConfig() {
  const target = configTarget.value
  if (!target) return
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  const text = form.config.trim()
  if (!text) {
    ElMessage.error('配置不能为空')
    return
  }
  if (!isValidJson(text)) {
    ElMessage.error('配置不是合法的 JSON，请检查格式')
    return
  }
  saving.value = true
  try {
    await store.updateConfig(target.id, text)
    ElMessage.success('配置已保存')
    configVisible.value = false
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : String(e))
  } finally {
    saving.value = false
  }
}

/* ---------- 数据源查询 ---------- */
const activeTab = ref('metrics')

const metricsForm = reactive({ service: '', metric: '', limit: '' })
const logsForm = reactive({ service: '', keywords: '', limit: '' })

function parseLimit(text: string): number | undefined {
  const n = Number(text.trim())
  if (!text.trim() || !Number.isFinite(n) || n <= 0) return undefined
  return Math.floor(n)
}

async function runMetricsQuery() {
  if (!metricsForm.service.trim() || !metricsForm.metric.trim()) {
    ElMessage.warning('请填写服务名与指标名')
    return
  }
  try {
    await store.queryMetrics({
      service: metricsForm.service.trim(),
      metric: metricsForm.metric.trim(),
      limit: parseLimit(metricsForm.limit)
    })
  } catch {
    /* 错误已写入 store.queryError，由页面错误条展示 */
  }
}

async function runLogsQuery() {
  if (!logsForm.service.trim()) {
    ElMessage.warning('请填写服务名')
    return
  }
  try {
    await store.searchLogs({
      service: logsForm.service.trim(),
      keywords: logsForm.keywords.trim() ? [logsForm.keywords.trim()] : undefined,
      limit: parseLimit(logsForm.limit)
    })
  } catch {
    /* 错误已写入 store.queryError */
  }
}

onMounted(refresh)
</script>

<style scoped>
.connectors-page { display: flex; flex-direction: column; gap: 14px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.head-text { min-width: 0; }
.head-title { margin: 0 0 4px; font-size: 15px; font-weight: 650; color: var(--text); }
.head-desc { margin: 0; color: var(--muted); font-size: 12px; line-height: 1.6; max-width: 720px; }
.grid { margin: 0 !important; }
.grid-cell { height: 100%; padding-bottom: 12px; }
.connector-card { background: var(--panel); border-color: var(--line); height: 100%; }
.card-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.query-head { font-size: 13px; font-weight: 600; color: var(--text); }
.card-title-wrap { display: flex; align-items: center; gap: 8px; min-width: 0; flex-wrap: wrap; }
.card-title { font-size: 13.5px; font-weight: 650; color: var(--text); word-break: break-word; }
.card-provider { display: flex; align-items: center; gap: 8px; margin-top: 8px; flex-wrap: wrap; }
.provider-name { font-size: 12px; color: var(--cyan); }
.provider-adapter { font-size: 11px; color: var(--muted); }
.card-desc { margin: 8px 0 0; font-size: 12px; color: var(--muted); line-height: 1.6; word-break: break-word; }
.caps { display: flex; flex-wrap: wrap; gap: 4px; margin-top: 10px; }
.probe-alert { margin-top: 10px; }
.card-actions { display: flex; gap: 8px; margin-top: 12px; flex-wrap: wrap; }
.query-card { background: var(--panel); border-color: var(--line); }
.query-form { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.q-input { width: 240px; }
.q-input-sm { width: 150px; }
.query-result { margin-top: 12px; }
.err-text { color: var(--el-color-danger); word-break: break-all; }
.mb-12 { margin-bottom: 12px; }
.ml-6 { margin-left: 6px; }
.alert-row { display: flex; align-items: center; gap: 12px; }
.alert-msg { color: var(--muted); font-size: 12px; word-break: break-all; }
.config-meta { display: flex; gap: 10px; margin-bottom: 10px; font-size: 12px; color: var(--text); flex-wrap: wrap; }
.muted { color: var(--muted); }
.code-area :deep(textarea) { font-family: Consolas, "Courier New", monospace; font-size: 12px; }
</style>

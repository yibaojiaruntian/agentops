<script setup lang="ts">
import { useAuthStore } from '@/stores/auth'
import { computed, onMounted, ref } from 'vue'
import { api, toMessage } from '@/api/client'
import {
  edgeSourceLabel,
  nodeKindLabel,
  nodeSourceLabel,
  syncStatusLabel,
  versionSourceLabel,
  type TopologyCurrentView,
  type TopologySavePayload,
  type TopologySyncResult,
  type TopologyVersionView
} from '@/types/topology'

interface EditableNode {
  key: string
  serviceName: string
  displayName: string
  kind: string
  source: string
  locked: boolean
  active: boolean
  isNew: boolean
}

interface EditableEdge {
  key: string
  fromService: string
  toService: string
  source: string
  locked: boolean
}

let keySeq = 0

const auth = useAuthStore()
const loading = ref(false)
const saving = ref(false)
const syncing = ref(false)
const rollingId = ref<number | null>(null)
const error = ref('')
const actionError = ref('')
const actionMessage = ref('')
const current = ref<TopologyCurrentView | null>(null)
const versions = ref<TopologyVersionView[]>([])
const nodes = ref<EditableNode[]>([])
const edges = ref<EditableEdge[]>([])
const note = ref('')
const syncResult = ref<TopologySyncResult | null>(null)

const currentVersion = computed(() => current.value?.version ?? null)
const syncState = computed(() => current.value?.sync ?? {})
const syncTagType = computed(() => {
  const status = syncState.value.lastStatus
  if (status === 'success') return 'success'
  if (status === 'failed') return 'danger'
  return 'info'
})

function nextKey(prefix: string) {
  keySeq += 1
  return prefix + keySeq
}

function applyDraft(version: TopologyVersionView | null | undefined) {
  nodes.value = (version?.nodes ?? []).map((n) => ({
    key: nextKey('n'),
    serviceName: n.serviceName,
    displayName: n.displayName ?? '',
    kind: n.kind ?? 'business',
    source: n.source ?? '',
    locked: !!n.locked,
    active: n.active !== false,
    isNew: false
  }))
  edges.value = (version?.edges ?? []).map((e) => ({
    key: nextKey('e'),
    fromService: e.fromService,
    toService: e.toService,
    source: e.source ?? '',
    locked: !!e.locked
  }))
  note.value = ''
}

async function refreshVersions() {
  const list = await api.topology.versions()
  versions.value = list || []
}

async function refreshSyncStateOnly() {
  try {
    const cur = await api.topology.current()
    current.value = cur
  } catch {
    // 同步失败后的状态刷新失败不覆盖已展示的错误信息
  }
}

async function load(options: { resetDraft?: boolean; silent?: boolean } = {}) {
  if (!options.silent) {
    loading.value = true
  }
  error.value = ''
  try {
    const [cur, list] = await Promise.all([api.topology.current(), api.topology.versions()])
    current.value = cur
    versions.value = list || []
    if (options.resetDraft !== false) {
      applyDraft(cur?.version ?? null)
    }
  } catch (e) {
    error.value = toMessage(e)
  } finally {
    if (!options.silent) {
      loading.value = false
    }
  }
}

function addNode() {
  nodes.value.push({
    key: nextKey('n'),
    serviceName: '',
    displayName: '',
    kind: 'business',
    source: '',
    locked: false,
    active: true,
    isNew: true
  })
}

function removeNode(row: EditableNode) {
  nodes.value = nodes.value.filter((n) => n.key !== row.key)
  if (row.serviceName.trim()) {
    const name = row.serviceName.trim()
    edges.value = edges.value.filter((e) => e.fromService.trim() !== name && e.toService.trim() !== name)
  }
}

function addEdge() {
  edges.value.push({
    key: nextKey('e'),
    fromService: '',
    toService: '',
    source: '',
    locked: false
  })
}

function removeEdge(row: EditableEdge) {
  edges.value = edges.value.filter((e) => e.key !== row.key)
}

async function save() {
  actionError.value = ''
  actionMessage.value = ''
  if (!nodes.value.length) {
    actionError.value = '拓扑至少需要一个服务节点'
    return
  }
  saving.value = true
  try {
    const payload: TopologySavePayload = {
      nodes: nodes.value.map((n) => ({
        serviceName: n.serviceName.trim(),
        displayName: n.displayName.trim() || null,
        kind: n.kind,
        locked: n.locked,
        active: n.active
      })),
      edges: edges.value.map((e) => ({
        fromService: e.fromService.trim(),
        toService: e.toService.trim(),
        locked: e.locked
      })),
      note: note.value.trim() || undefined
    }
    const res = await api.topology.save(payload)
    current.value = res
    applyDraft(res.version)
    await refreshVersions()
    actionMessage.value = '已保存为新版本 v' + res.version.versionNo
  } catch (e) {
    actionError.value = toMessage(e)
  } finally {
    saving.value = false
  }
}

async function syncDeployment() {
  actionError.value = ''
  actionMessage.value = ''
  syncResult.value = null
  syncing.value = true
  try {
    const res = await api.topology.sync()
    syncResult.value = res
    current.value = await api.topology.current()
    applyDraft(current.value.version)
    await refreshVersions()
    actionMessage.value = res.message
  } catch (e) {
    actionError.value = toMessage(e)
    await refreshSyncStateOnly()
  } finally {
    syncing.value = false
  }
}

async function rollback(version: TopologyVersionView) {
  actionError.value = ''
  actionMessage.value = ''
  rollingId.value = version.id
  try {
    const res = await api.topology.rollback(version.id)
    current.value = res
    applyDraft(res.version)
    await refreshVersions()
    actionMessage.value = '已恢复到版本 v' + version.versionNo + '（生成新版本 v' + res.version.versionNo + '）'
  } catch (e) {
    actionError.value = toMessage(e)
  } finally {
    rollingId.value = null
  }
}

onMounted(() => {
  void load()
})
</script>

<template>
  <div class="topology-page">
    <div class="page-head">
      <div class="head-text">
        <h2 class="head-title">服务拓扑</h2>
        <p class="head-desc">
          受管服务拓扑是所有事故拓扑与告警漏斗的统一来源：每次人工保存、部署同步有变化或回滚都会生成不可变版本，
          事故按开始时间匹配当时生效的版本。部署同步通过只读 SSH 发现服务器容器，不向服务器新增组件。
        </p>
      </div>
      <div class="head-actions">
        <el-button type="primary" :loading="syncing" :disabled="!auth.canWrite" @click="syncDeployment">同步服务器部署</el-button>
        <el-button :loading="loading" @click="load({ resetDraft: true })">刷新</el-button>
      </div>
    </div>

    <el-alert
      v-if="error"
      class="mb-12"
      type="error"
      show-icon
      :closable="false"
      title="服务拓扑加载失败"
    >
      <template #default>
        <div class="alert-row">
          <span class="alert-msg">{{ error }}</span>
          <el-button size="small" type="danger" plain @click="load({ resetDraft: true })">重试</el-button>
        </div>
      </template>
    </el-alert>

    <el-alert
      v-if="actionMessage"
      class="mb-12 action-message"
      type="success"
      show-icon
      :closable="false"
      :title="actionMessage"
    >
      <template v-if="syncResult" #default>
        <span class="action-detail">
          发现 {{ syncResult.discovered.length }} 个服务（新增 {{ syncResult.added }}、下线
          {{ syncResult.deactivated }}、恢复 {{ syncResult.reactivated }}），
          {{ syncResult.changed ? '已生成新版本' : '拓扑结构无变化，未生成新版本' }}。
        </span>
      </template>
    </el-alert>

    <el-alert
      v-if="actionError"
      class="mb-12 action-error"
      type="error"
      show-icon
      :closable="false"
      title="操作失败"
      :description="actionError"
    />

    <el-skeleton v-if="loading" :rows="8" animated />

    <el-empty v-else-if="!error && !currentVersion" description="暂无服务拓扑版本" />

    <template v-else-if="!error && currentVersion">
      <section class="panel version-panel">
        <div class="panel-head">
          <h3 class="panel-title">当前版本 <span class="sub">· 事故按开始时间匹配生效版本</span></h3>
          <el-tag size="small" effect="dark" type="primary">v{{ currentVersion.versionNo }}</el-tag>
        </div>
        <div class="panel-body">
          <div class="version-meta">
            <div class="meta-item">
              <span class="meta-k">来源</span>
              <span class="meta-v">{{ versionSourceLabel(currentVersion.source) }}</span>
            </div>
            <div class="meta-item">
              <span class="meta-k">生效时间</span>
              <span class="meta-v mono">{{ currentVersion.effectiveFrom || '—' }}</span>
            </div>
            <div class="meta-item">
              <span class="meta-k">创建时间</span>
              <span class="meta-v mono">{{ currentVersion.createdAt || '—' }}</span>
            </div>
            <div class="meta-item">
              <span class="meta-k">规模</span>
              <span class="meta-v">{{ currentVersion.nodes.length }} 个节点 · {{ currentVersion.edges.length }} 条依赖边</span>
            </div>
            <div class="meta-item meta-wide">
              <span class="meta-k">备注</span>
              <span class="meta-v">{{ currentVersion.note || '—' }}</span>
            </div>
          </div>

          <div class="sync-box">
            <div class="sync-head">
              <span class="meta-k">部署同步状态</span>
              <el-tag size="small" :type="syncTagType" effect="plain">{{ syncStatusLabel(syncState.lastStatus) }}</el-tag>
              <span class="sync-times mono">
                最近尝试 {{ syncState.lastAttemptAt || '—' }} · 最近成功 {{ syncState.lastSuccessAt || '—' }}
              </span>
            </div>
            <div class="sync-msg">{{ syncState.lastMessage || '尚未执行过部署同步' }}</div>
          </div>
        </div>
      </section>

      <section class="panel editor-panel">
        <div class="panel-head">
          <h3 class="panel-title">编辑草稿 <span class="sub">· 保存后生成人工维护新版本</span></h3>
          <div class="editor-actions">
            <el-button size="small" :disabled="!auth.canWrite" @click="addNode">新增节点</el-button>
            <el-button size="small" :disabled="!auth.canWrite" @click="addEdge">新增依赖边</el-button>
            <el-button size="small" type="primary" :loading="saving" :disabled="!auth.canWrite" @click="save">保存为新版本</el-button>
          </div>
        </div>
        <div class="panel-body">
          <div class="note-row">
            <span class="meta-k">版本备注</span>
            <el-input v-model="note" size="small" placeholder="版本备注（可选）" maxlength="120" />
          </div>

          <h4 class="sub-title">服务节点（{{ nodes.length }}）</h4>
          <div class="table-wrap">
            <el-table v-if="nodes.length" :data="nodes" size="small" row-key="key" class="edit-table nodes-table">
              <el-table-column label="服务名" min-width="170">
                <template #default="{ row }">
                  <el-input
                    v-if="row.isNew"
                    v-model="row.serviceName"
                    size="small"
                    placeholder="服务名"
                  />
                  <span v-else class="mono">{{ row.serviceName }}</span>
                </template>
              </el-table-column>
              <el-table-column label="显示名" min-width="130">
                <template #default="{ row }">
                  <el-input v-model="row.displayName" size="small" placeholder="显示名" />
                </template>
              </el-table-column>
              <el-table-column label="类型" width="120">
                <template #default="{ row }">
                  <el-select v-model="row.kind" size="small">
                    <el-option label="业务服务" value="business" />
                    <el-option label="中间件" value="middleware" />
                    <el-option label="外部依赖" value="external" />
                  </el-select>
                </template>
              </el-table-column>
              <el-table-column label="来源" width="100">
                <template #default="{ row }">
                  <el-tag size="small" type="info" effect="plain">{{ nodeSourceLabel(row.source) }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="锁定" width="70">
                <template #default="{ row }">
                  <el-switch v-model="row.locked" size="small" />
                </template>
              </el-table-column>
              <el-table-column label="启用" width="70">
                <template #default="{ row }">
                  <el-switch v-model="row.active" size="small" />
                </template>
              </el-table-column>
              <el-table-column label="操作" width="80" fixed="right">
                <template #default="{ row }">
                  <el-button link type="danger" size="small" :disabled="!auth.canWrite" @click="removeNode(row)">删除</el-button>
                </template>
              </el-table-column>
            </el-table>
            <div v-else class="empty">暂无服务节点，点击「新增节点」添加，或刷新/同步恢复。</div>
          </div>

          <h4 class="sub-title">依赖边（{{ edges.length }}）</h4>
          <div class="table-wrap">
            <el-table v-if="edges.length" :data="edges" size="small" row-key="key" class="edit-table edges-table">
              <el-table-column label="来源服务" min-width="190">
                <template #default="{ row }">
                  <el-input v-model="row.fromService" size="small" placeholder="来源服务" />
                </template>
              </el-table-column>
              <el-table-column label="目标服务" min-width="190">
                <template #default="{ row }">
                  <el-input v-model="row.toService" size="small" placeholder="目标服务" />
                </template>
              </el-table-column>
              <el-table-column label="来源" width="100">
                <template #default="{ row }">
                  <el-tag size="small" type="info" effect="plain">{{ edgeSourceLabel(row.source) }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="锁定" width="70">
                <template #default="{ row }">
                  <el-switch v-model="row.locked" size="small" />
                </template>
              </el-table-column>
              <el-table-column label="操作" width="80" fixed="right">
                <template #default="{ row }">
                  <el-button link type="danger" size="small" :disabled="!auth.canWrite" @click="removeEdge(row)">删除</el-button>
                </template>
              </el-table-column>
            </el-table>
            <div v-else class="empty">暂无依赖边。部署同步只增减节点，不自动生成或删除依赖边。</div>
          </div>
        </div>
      </section>

      <section class="panel versions-panel">
        <div class="panel-head">
          <h3 class="panel-title">历史版本 <span class="sub">· 共 {{ versions.length }} 个</span></h3>
        </div>
        <div class="panel-body">
          <el-empty v-if="!versions.length" description="暂无历史版本" :image-size="60" />
          <div v-else class="table-wrap">
            <el-table :data="versions" size="small" row-key="id" class="versions-table">
              <el-table-column label="版本" width="80">
                <template #default="{ row }">
                  <span class="mono">v{{ row.versionNo }}</span>
                </template>
              </el-table-column>
              <el-table-column label="来源" width="110">
                <template #default="{ row }">
                  <el-tag size="small" effect="plain" :type="row.source === 'manual' ? 'primary' : 'info'">
                    {{ versionSourceLabel(row.source) }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="生效时间" min-width="160">
                <template #default="{ row }">
                  <span class="mono">{{ row.effectiveFrom }}</span>
                </template>
              </el-table-column>
              <el-table-column label="规模" width="120">
                <template #default="{ row }">{{ row.nodes.length }} 节点 / {{ row.edges.length }} 边</template>
              </el-table-column>
              <el-table-column label="备注" min-width="170" show-overflow-tooltip>
                <template #default="{ row }">{{ row.note || '—' }}</template>
              </el-table-column>
              <el-table-column label="操作" width="130" fixed="right">
                <template #default="{ row }">
                  <el-button
                    size="small"
                    link
                    type="primary"
                    :loading="rollingId === row.id"
                    :disabled="(rollingId !== null && rollingId !== row.id) || !auth.isAdmin"
                    @click="rollback(row)"
                  >
                    恢复此版本
                  </el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.topology-page {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}
.head-title {
  margin: 0 0 4px;
  font-size: 16px;
  font-weight: 650;
  color: var(--text);
}
.head-desc {
  margin: 0;
  max-width: 820px;
  font-size: 12px;
  line-height: 1.7;
  color: var(--muted);
}
.head-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.mb-12 {
  margin-bottom: 0;
}
.alert-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.alert-msg {
  flex: 1;
  min-width: 0;
  word-break: break-word;
}
.action-detail {
  font-size: 12px;
  line-height: 1.6;
}
.panel {
  background: var(--panel);
  border: 1px solid var(--line);
  border-radius: 12px;
  overflow: hidden;
}
.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 12px 14px 8px;
  flex-wrap: wrap;
}
.panel-title {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  font-size: 13px;
  font-weight: 650;
  color: var(--text);
}
.panel-title .sub {
  font-weight: 400;
  font-size: 11.5px;
  color: var(--muted);
}
.panel-body {
  padding: 0 14px 14px;
}
.version-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 22px;
  font-size: 12px;
}
.meta-item {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.meta-wide {
  flex-basis: 100%;
}
.meta-k {
  color: var(--muted);
  font-size: 11.5px;
  white-space: nowrap;
}
.meta-v {
  color: var(--text);
  word-break: break-word;
}
.sync-box {
  margin-top: 12px;
  padding: 10px 12px;
  border: 1px dashed var(--line);
  border-radius: 10px;
  background: rgba(22, 36, 58, 0.5);
}
.sync-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.sync-times {
  font-size: 11px;
  color: var(--muted);
}
.sync-msg {
  margin-top: 6px;
  font-size: 11.5px;
  color: var(--muted);
  word-break: break-word;
}
.editor-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.note-row {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}
.note-row .el-input {
  max-width: 420px;
}
.sub-title {
  margin: 12px 0 6px;
  font-size: 12px;
  font-weight: 650;
  color: var(--text);
}
.table-wrap {
  width: 100%;
  overflow-x: auto;
}
.edit-table,
.versions-table {
  width: 100%;
}
.empty {
  padding: 12px 4px;
  color: var(--muted);
  font-size: 12px;
  line-height: 1.7;
}
</style>

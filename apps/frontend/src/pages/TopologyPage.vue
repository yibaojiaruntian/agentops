<script setup lang="ts">
import { useAuthStore } from '@/stores/auth'
import { computed, onMounted, reactive, ref } from 'vue'
import { api, toMessage } from '@/api/client'
import {
  candidateStatusLabel,
  edgeSourceLabel,
  nodeKindLabel,
  nodeSourceLabel,
  syncStatusLabel,
  versionSourceLabel,
  type CandidateConfirmPayload,
  type CandidateDiff,
  type CandidateEdgeDiff,
  type CandidateNodeDiff,
  type TopologyCandidateView,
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

/* ---------- 外部候选拓扑：导入 → 差异 → 确认/丢弃 ---------- */
const candidates = ref<TopologyCandidateView[]>([])
const candidatesLoading = ref(false)
const candidateError = ref('')

const importVisible = ref(false)
const importSource = ref('')
const importNote = ref('')
const importJson = ref('')
const importError = ref('')
const importing = ref(false)

const detailVisible = ref(false)
const activeCandidate = ref<TopologyCandidateView | null>(null)
const detailLoading = ref(false)
const detailError = ref('')
const confirming = ref(false)
const discardingId = ref<number | null>(null)

const groupSwitches = reactive({
  addedNodes: true,
  reactivatedNodes: true,
  deactivatedNodes: true,
  changedNodes: true,
  addedEdges: true
})
const checkedNodes = ref<Record<string, boolean>>({})
const checkedEdges = ref<Record<string, boolean>>({})
const confirmNote = ref('')

const activeDiff = computed<CandidateDiff | null>(() => activeCandidate.value?.diff ?? null)
const canConfirmActive = computed(() => activeCandidate.value?.status === 'pending')

interface DiffNodeGroup {
  key: 'addedNodes' | 'reactivatedNodes' | 'changedNodes' | 'deactivatedNodes'
  title: string
  hint: string
  rows: CandidateNodeDiff[]
}

const selectableNodeGroups = computed<DiffNodeGroup[]>(() => {
  const d = activeDiff.value
  if (!d) return []
  return [
    { key: 'addedNodes', title: '新增服务', hint: '确认后写入 external 来源', rows: d.addedNodes },
    { key: 'reactivatedNodes', title: '建议恢复', hint: '基线中非活跃，确认后重新启用', rows: d.reactivatedNodes },
    { key: 'changedNodes', title: '属性变化', hint: '确认后更新节点类型', rows: d.changedNodes },
    { key: 'deactivatedNodes', title: '建议下线', hint: '候选未包含，确认后置为非活跃（依赖边保留）', rows: d.deactivatedNodes }
  ]
})

const blockedNodes = computed(() => diffOrEmpty().blockedNodes)
const addedEdges = computed(() => diffOrEmpty().addedEdges)
const retainedEdges = computed(() => diffOrEmpty().retainedEdges)

function diffOrEmpty(): CandidateDiff {
  return activeDiff.value ?? {
    addedNodes: [], reactivatedNodes: [], changedNodes: [], deactivatedNodes: [],
    blockedNodes: [], addedEdges: [], retainedEdges: []
  }
}

function candidateEdgeKey(e: CandidateEdgeDiff) {
  return e.key || e.fromService + '->' + e.toService
}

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

async function refreshCandidates() {
  candidatesLoading.value = true
  candidateError.value = ''
  try {
    const list = await api.topology.candidates()
    candidates.value = list || []
  } catch (e) {
    candidateError.value = toMessage(e)
  } finally {
    candidatesLoading.value = false
  }
}

function openImport() {
  importVisible.value = true
  importSource.value = ''
  importNote.value = ''
  importJson.value = ''
  importError.value = ''
}

function resetSelection() {
  groupSwitches.addedNodes = true
  groupSwitches.reactivatedNodes = true
  groupSwitches.deactivatedNodes = true
  groupSwitches.changedNodes = true
  groupSwitches.addedEdges = true
  confirmNote.value = ''
  const nodeSel: Record<string, boolean> = {}
  for (const g of selectableNodeGroupsRaw()) {
    for (const n of g.rows) nodeSel[n.serviceName] = true
  }
  checkedNodes.value = nodeSel
  const edgeSel: Record<string, boolean> = {}
  for (const e of diffOrEmpty().addedEdges) edgeSel[candidateEdgeKey(e)] = true
  checkedEdges.value = edgeSel
}

function selectableNodeGroupsRaw(): DiffNodeGroup[] {
  const d = activeDiff.value
  if (!d) return []
  return [
    { key: 'addedNodes', title: '新增服务', hint: '', rows: d.addedNodes },
    { key: 'reactivatedNodes', title: '建议恢复', hint: '', rows: d.reactivatedNodes },
    { key: 'changedNodes', title: '属性变化', hint: '', rows: d.changedNodes },
    { key: 'deactivatedNodes', title: '建议下线', hint: '', rows: d.deactivatedNodes }
  ]
}

async function submitImport() {
  importError.value = ''
  const source = importSource.value.trim()
  const note = importNote.value.trim()
  if (!source) {
    importError.value = '请填写候选来源（如 kubernetes / otel / cmdb）'
    return
  }
  let parsed: any
  try {
    parsed = JSON.parse(importJson.value)
  } catch {
    importError.value = '候选 JSON 解析失败，请检查格式'
    return
  }
  if (!parsed || typeof parsed !== 'object' || !Array.isArray(parsed.nodes) || !parsed.nodes.length) {
    importError.value = '候选 JSON 至少需要包含 nodes 数组且不能为空'
    return
  }
  if (parsed.edges !== undefined && !Array.isArray(parsed.edges)) {
    importError.value = '候选 JSON 的 edges 必须是数组'
    return
  }
  importing.value = true
  try {
    const view = await api.topology.importCandidate({
      source,
      note: note || undefined,
      nodes: parsed.nodes,
      edges: parsed.edges || []
    })
    importVisible.value = false
    await refreshCandidates()
    openDetail(view)
    actionMessage.value = '已导入候选（来源 ' + view.source + '），请查看差异后确认应用或丢弃'
  } catch (e) {
    importError.value = toMessage(e)
  } finally {
    importing.value = false
  }
}

async function openDetail(c: TopologyCandidateView) {
  detailVisible.value = true
  detailError.value = ''
  activeCandidate.value = c
  resetSelection()
  detailLoading.value = true
  try {
    const fresh = await api.topology.candidate(c.id)
    activeCandidate.value = fresh
    resetSelection()
  } catch (e) {
    detailError.value = toMessage(e)
    activeCandidate.value = null
  } finally {
    detailLoading.value = false
  }
}

async function confirmActive() {
  const c = activeCandidate.value
  if (!c) return
  confirming.value = true
  detailError.value = ''
  actionError.value = ''
  try {
    const excludeNodes = Object.entries(checkedNodes.value)
      .filter(([, checked]) => !checked)
      .map(([name]) => name)
    const excludeEdges = Object.entries(checkedEdges.value)
      .filter(([, checked]) => !checked)
      .map(([key]) => key)
    const payload: CandidateConfirmPayload = {
      applyAddedNodes: groupSwitches.addedNodes,
      applyReactivatedNodes: groupSwitches.reactivatedNodes,
      applyDeactivatedNodes: groupSwitches.deactivatedNodes,
      applyChangedNodes: groupSwitches.changedNodes,
      applyAddedEdges: groupSwitches.addedEdges,
      excludeNodes,
      excludeEdges,
      note: confirmNote.value.trim() || undefined
    }
    const res = await api.topology.confirmCandidate(c.id, payload)
    detailVisible.value = false
    activeCandidate.value = null
    current.value = { version: res.version, sync: current.value?.sync ?? {} }
    applyDraft(res.version)
    await Promise.all([refreshVersions(), refreshCandidates()])
    actionMessage.value = '已确认应用候选，生成新版本 v' + res.version.versionNo
  } catch (e) {
    detailError.value = toMessage(e)
  } finally {
    confirming.value = false
  }
}

async function discardCandidate(c: TopologyCandidateView) {
  discardingId.value = c.id
  candidateError.value = ''
  actionError.value = ''
  try {
    await api.topology.discardCandidate(c.id)
    if (detailVisible.value && activeCandidate.value?.id === c.id) {
      detailVisible.value = false
      activeCandidate.value = null
    }
    await refreshCandidates()
    actionMessage.value = '已丢弃候选 #' + c.id
  } catch (e) {
    candidateError.value = toMessage(e)
  } finally {
    discardingId.value = null
  }
}

onMounted(() => {
  void load()
  void refreshCandidates()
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
        <el-button :disabled="!auth.canWrite" @click="openImport">导入外部候选</el-button>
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

      <section class="panel candidates-panel">
        <div class="panel-head">
          <h3 class="panel-title">外部候选 <span class="sub">· 外部源只提候选，人做差异确认后落成版本</span></h3>
          <el-button size="small" :loading="candidatesLoading" @click="refreshCandidates">刷新候选</el-button>
        </div>
        <div class="panel-body">
          <el-alert
            v-if="candidateError"
            class="mb-12"
            type="error"
            show-icon
            :closable="false"
            title="候选列表加载失败"
            :description="candidateError"
          />
          <el-empty
            v-if="!candidatesLoading && !candidateError && !candidates.length"
            description="暂无外部候选"
            :image-size="60"
          />
          <div v-else class="table-wrap">
            <el-table :data="candidates" size="small" row-key="id" class="candidates-table">
              <el-table-column label="编号" width="70">
                <template #default="{ row }"><span class="mono">#{{ row.id }}</span></template>
              </el-table-column>
              <el-table-column label="来源" width="110">
                <template #default="{ row }"><span class="mono">{{ row.source }}</span></template>
              </el-table-column>
              <el-table-column label="状态" width="90">
                <template #default="{ row }">
                  <el-tag size="small" effect="plain" :type="row.status === 'pending' ? 'warning' : row.status === 'applied' ? 'success' : 'info'">
                    {{ candidateStatusLabel(row.status) }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="差异" min-width="180">
                <template #default="{ row }">
                  <span class="diff-summary">
                    新增 {{ row.diff.addedNodes.length }} · 恢复 {{ row.diff.reactivatedNodes.length }} ·
                    变化 {{ row.diff.changedNodes.length }} · 下线 {{ row.diff.deactivatedNodes.length }} ·
                    受保护 {{ row.diff.blockedNodes.length }} · 新增边 {{ row.diff.addedEdges.length }}
                  </span>
                </template>
              </el-table-column>
              <el-table-column label="基线" width="80">
                <template #default="{ row }">v{{ row.baselineVersionNo ?? '—' }}</template>
              </el-table-column>
              <el-table-column label="创建时间" min-width="150">
                <template #default="{ row }"><span class="mono">{{ row.createdAt }}</span></template>
              </el-table-column>
              <el-table-column label="备注" min-width="140" show-overflow-tooltip>
                <template #default="{ row }">{{ row.note || '—' }}</template>
              </el-table-column>
              <el-table-column label="操作" width="150" fixed="right">
                <template #default="{ row }">
                  <el-button link type="primary" size="small" @click="openDetail(row)">查看差异</el-button>
                  <el-button
                    v-if="row.status === 'pending'"
                    link
                    type="danger"
                    size="small"
                    :loading="discardingId === row.id"
                    :disabled="!auth.canWrite"
                    @click="discardCandidate(row)"
                  >
                    丢弃
                  </el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </div>
      </section>
    </template>

    <el-dialog v-model="importVisible" title="导入外部候选" width="620px">
      <el-form label-width="90px">
        <el-form-item label="来源" required>
          <el-input v-model="importSource" placeholder="如 kubernetes / otel / cmdb" autocomplete="off" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="importNote" placeholder="候选说明（可选）" maxlength="120" />
        </el-form-item>
        <el-form-item label="候选 JSON" required>
          <el-input
            v-model="importJson"
            type="textarea"
            :rows="10"
            class="import-json"
            placeholder='{"nodes":[{"serviceName":"gateway-service","kind":"business"}],"edges":[{"fromService":"gateway-service","toService":"product-service"}]}'
          />
        </el-form-item>
      </el-form>
      <el-alert
        v-if="importError"
        type="error"
        show-icon
        :closable="false"
        title="导入失败"
        :description="importError"
      />
      <template #footer>
        <el-button :disabled="importing" @click="importVisible = false">取消</el-button>
        <el-button type="primary" :loading="importing" @click="submitImport">提交候选</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="detailVisible" title="候选差异确认" width="840px">
      <el-skeleton v-if="detailLoading" :rows="6" animated />
      <template v-else-if="activeCandidate">
        <div class="candidate-meta">
          <div class="meta-item">
            <span class="meta-k">候选</span>
            <span class="meta-v mono">#{{ activeCandidate.id }} · {{ activeCandidate.source }}</span>
          </div>
          <div class="meta-item">
            <span class="meta-k">状态</span>
            <el-tag size="small" effect="plain" :type="activeCandidate.status === 'pending' ? 'warning' : activeCandidate.status === 'applied' ? 'success' : 'info'">
              {{ candidateStatusLabel(activeCandidate.status) }}
            </el-tag>
          </div>
          <div class="meta-item">
            <span class="meta-k">基线版本</span>
            <span class="meta-v mono">v{{ activeCandidate.baselineVersionNo ?? '—' }}</span>
          </div>
          <div v-if="activeCandidate.appliedVersionId" class="meta-item">
            <span class="meta-k">已应用版本</span>
            <span class="meta-v mono">#{{ activeCandidate.appliedVersionId }}</span>
          </div>
          <div class="meta-item">
            <span class="meta-k">备注</span>
            <span class="meta-v">{{ activeCandidate.note || '—' }}</span>
          </div>
        </div>

        <el-alert
          v-if="detailError"
          class="mb-12"
          type="error"
          show-icon
          :closable="false"
          title="操作失败"
          :description="detailError"
        />

        <template v-if="activeDiff">
          <div v-if="!canConfirmActive" class="muted-hint">
            该候选已处理（{{ candidateStatusLabel(activeCandidate.status) }}），仅供查看，不能再次确认或丢弃。
          </div>

          <div v-for="g in selectableNodeGroups" :key="g.key" class="diff-group">
            <template v-if="g.rows.length">
              <div class="diff-group-head">
                <div class="diff-group-title">
                  <span>{{ g.title }}（{{ g.rows.length }}）</span>
                  <span class="sub">{{ g.hint }}</span>
                </div>
                <el-switch
                  v-model="groupSwitches[g.key]"
                  size="small"
                  active-text="应用此组"
                  :disabled="!canConfirmActive || !auth.canWrite"
                />
              </div>
              <div class="diff-list">
                <div v-for="n in g.rows" :key="g.key + '-' + n.serviceName" class="diff-item">
                  <el-checkbox
                    v-model="checkedNodes[n.serviceName]"
                    :disabled="!groupSwitches[g.key] || !canConfirmActive || !auth.canWrite"
                  >
                    <span class="mono">{{ n.serviceName }}</span>
                    <span v-if="n.displayName" class="muted-soft">（{{ n.displayName }}）</span>
                    <span v-if="g.key === 'changedNodes'" class="muted-soft">
                      {{ nodeKindLabel(n.baselineKind) }} → {{ nodeKindLabel(n.kind) }}
                    </span>
                    <span v-else class="muted-soft">{{ nodeKindLabel(n.kind) }}</span>
                  </el-checkbox>
                  <span class="diff-reason">{{ n.reason }}</span>
                </div>
              </div>
            </template>
          </div>

          <div v-if="blockedNodes.length" class="diff-group">
            <div class="diff-group-head">
              <div class="diff-group-title">
                <span>受保护不可自动下线（{{ blockedNodes.length }}）</span>
                <span class="sub">锁定或人工维护节点，候选不会将其下线，需在拓扑页人工处理</span>
              </div>
            </div>
            <div class="diff-list">
              <div v-for="n in blockedNodes" :key="'blocked-' + n.serviceName" class="diff-item">
                <span class="mono">{{ n.serviceName }}</span>
                <span class="diff-reason">{{ n.reason }}</span>
              </div>
            </div>
          </div>

          <div v-if="addedEdges.length" class="diff-group">
            <div class="diff-group-head">
              <div class="diff-group-title">
                <span>新增依赖边（{{ addedEdges.length }}）</span>
                <span class="sub">确认后以 external 来源写入</span>
              </div>
              <el-switch
                v-model="groupSwitches.addedEdges"
                size="small"
                active-text="应用此组"
                :disabled="!canConfirmActive || !auth.canWrite"
              />
            </div>
            <div class="diff-list">
              <div v-for="e in addedEdges" :key="'edge-' + candidateEdgeKey(e)" class="diff-item">
                <el-checkbox
                  v-model="checkedEdges[candidateEdgeKey(e)]"
                  :disabled="!groupSwitches.addedEdges || !canConfirmActive || !auth.canWrite"
                >
                  <span class="mono">{{ e.fromService }} → {{ e.toService }}</span>
                </el-checkbox>
              </div>
            </div>
          </div>

          <div v-if="retainedEdges.length" class="diff-group">
            <div class="diff-group-head">
              <div class="diff-group-title">
                <span>保留的现有边（{{ retainedEdges.length }}）</span>
                <span class="sub">候选未包含，但既有依赖边不自动删除</span>
              </div>
            </div>
            <div class="diff-list">
              <div v-for="e in retainedEdges" :key="'retained-' + candidateEdgeKey(e)" class="diff-item">
                <span class="mono">{{ e.fromService }} → {{ e.toService }}</span>
              </div>
            </div>
          </div>

          <div
            v-if="!selectableNodeGroups.some((g) => g.rows.length) && !blockedNodes.length && !addedEdges.length && !retainedEdges.length"
            class="muted-hint"
          >
            候选与当前版本无差异，无需确认。
          </div>

          <div v-if="canConfirmActive" class="note-row confirm-note-row">
            <span class="meta-k">版本备注</span>
            <el-input v-model="confirmNote" size="small" placeholder="确认备注（可选，默认「确认外部候选：来源」）" maxlength="120" />
          </div>
        </template>
      </template>
      <template #footer>
        <el-button @click="detailVisible = false">取消</el-button>
        <el-button
          v-if="activeCandidate && activeCandidate.status === 'pending'"
          type="danger"
          plain
          :loading="discardingId === activeCandidate.id"
          :disabled="!auth.canWrite"
          @click="discardCandidate(activeCandidate)"
        >
          丢弃候选
        </el-button>
        <el-button
          type="primary"
          :loading="confirming"
          :disabled="!canConfirmActive || !auth.canWrite"
          @click="confirmActive"
        >
          确认应用
        </el-button>
      </template>
    </el-dialog>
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
  background: var(--tint);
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
.candidates-table {
  width: 100%;
}
.diff-summary {
  font-size: 11.5px;
  color: var(--muted);
}
.candidate-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 22px;
  margin-bottom: 10px;
}
.diff-group {
  margin-top: 10px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--tint);
  padding: 10px 12px;
}
.diff-group-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.diff-group-title {
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 12.5px;
  font-weight: 650;
  color: var(--text);
}
.diff-group-title .sub {
  font-weight: 400;
  font-size: 11px;
  color: var(--muted);
}
.diff-list {
  margin-top: 6px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.diff-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  font-size: 12px;
}
.diff-reason {
  font-size: 11px;
  color: var(--muted);
}
.muted-soft {
  color: var(--muted);
  font-size: 11.5px;
  margin-left: 4px;
}
.muted-hint {
  margin: 8px 0;
  font-size: 12px;
  color: var(--muted);
  line-height: 1.6;
}
.confirm-note-row {
  margin-top: 12px;
}
</style>

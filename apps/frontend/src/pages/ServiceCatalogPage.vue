<template>
  <div class="catalog-page">
    <div class="page-head">
      <div class="head-text">
        <h2 class="head-title">服务目录</h2>
        <p class="head-desc">
          服务身份以受管服务拓扑的 active 节点为准（不另存一份名单）。这里维护「规范服务名 → 各数据源实际标签」的映射，
          诊断查询会据此把服务名换算为 Prometheus/Loki 等源真正使用的标签。
        </p>
      </div>
      <el-button :loading="store.loading" @click="refresh">刷新</el-button>
    </div>

    <el-alert
      v-if="store.error"
      class="mb-12"
      type="error"
      show-icon
      :closable="false"
      title="服务目录加载失败"
    >
      <template #default>
        <div class="alert-row">
          <span class="alert-msg">{{ store.error }}</span>
          <el-button size="small" type="danger" plain @click="refresh">重试</el-button>
        </div>
      </template>
    </el-alert>

    <el-skeleton v-if="store.loading && !store.catalog" :rows="6" animated />

    <el-empty v-else-if="store.isEmpty" description="服务目录为空">
      <div class="empty-actions">
        <span class="muted">目录来自受管服务拓扑的 active 节点；请先在服务拓扑页维护或同步节点。</span>
        <el-button type="primary" @click="goTopology">前往服务拓扑</el-button>
        <el-button :loading="store.loading" @click="refresh">刷新</el-button>
      </div>
    </el-empty>

    <template v-else-if="store.catalog">
      <el-card shadow="never" class="version-card">
        <div class="version-row">
          <span class="section-title">目录来源</span>
          <span class="muted">
            拓扑版本
            <b class="mono">v{{ store.catalog.versionNo ?? '—' }}</b>
            （{{ nodeSourceLabel(store.catalog.versionSource) }}，生效于
            <span class="mono">{{ store.catalog.effectiveFrom || '—' }}</span>）
          </span>
          <el-tag size="small" effect="plain" type="info">{{ services.length }} 个服务</el-tag>
          <span v-if="!auth.canWrite" class="muted">仅管理员与编辑者可维护映射，当前为只读查看。</span>
        </div>
      </el-card>

      <div class="catalog-bar">
        <span class="section-title">服务列表</span>
        <el-input v-model="searchQuery" size="small" clearable class="search-input"
          placeholder="搜索服务名、显示名、kind 或标签..." />
      </div>

      <el-empty v-if="visibleServices.length === 0" description="没有匹配的服务" :image-size="56">
        <el-button size="small" @click="searchQuery = ''">清除搜索</el-button>
      </el-empty>

      <div v-else class="service-list">
        <el-card v-for="s in visibleServices" :key="s.serviceName" shadow="never" class="service-card">
          <div class="service-head">
            <div class="service-title">
              <span class="mono service-name">{{ s.serviceName }}</span>
              <el-tag size="small" effect="plain">{{ nodeKindLabel(s.kind) }}</el-tag>
              <el-tag size="small" type="info" effect="plain">{{ nodeSourceLabel(s.source) }}</el-tag>
              <el-tag v-if="s.locked" size="small" type="warning" effect="plain">已锁定</el-tag>
            </div>
            <span v-if="s.displayName" class="muted">{{ s.displayName }}</span>
          </div>

          <div class="mapping-table" v-if="s.mappings.length">
            <div class="mapping-head">
              <span>适配器</span>
              <span>标签键</span>
              <span>标签值</span>
              <span>更新时间</span>
              <span v-if="auth.isAdmin">操作</span>
            </div>
            <div v-for="m in s.mappings" :key="m.id" class="mapping-row">
              <span class="mono">{{ m.adapterType }}</span>
              <span class="mono">{{ m.labelKey }}</span>
              <span class="mono label-value">{{ m.labelValue }}</span>
              <span class="muted">{{ m.updatedAt || '—' }}</span>
              <span v-if="auth.isAdmin">
                <el-button
                  size="small"
                  type="danger"
                  plain
                  :loading="store.removingId === m.id"
                  @click="onRemove(s, m)"
                >
                  删除
                </el-button>
              </span>
            </div>
          </div>
          <div v-else class="muted no-mapping">该服务暂无标签映射，查询将使用各适配器的默认口径。</div>

          <div v-if="auth.canWrite" class="mapping-actions">
            <el-button size="small" type="primary" plain @click="openMapping(s)">新增/修改映射</el-button>
          </div>
        </el-card>
      </div>
    </template>

    <el-dialog v-model="mappingVisible" title="新增 / 修改标签映射" width="520px">
      <div v-if="mappingTarget" class="config-meta">
        <span class="mono">{{ mappingTarget.serviceName }}</span>
        <span class="muted">{{ mappingTarget.displayName || '' }}</span>
      </div>
      <el-alert
        class="mb-12"
        type="info"
        :closable="false"
        show-icon
        title="同一服务可对同一适配器配置多个标签（如 Kubernetes 的 namespace 与 app）；同键保存为覆盖更新。"
      />
      <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
        <el-form-item label="适配器类型" prop="adapterType">
          <el-input v-model="form.adapterType" placeholder="如 prometheus / loki / kubernetes" autocomplete="off" />
        </el-form-item>
        <el-form-item label="标签键" prop="labelKey">
          <el-input v-model="form.labelKey" placeholder="如 app / namespace / service" autocomplete="off" />
        </el-form-item>
        <el-form-item label="标签值" prop="labelValue">
          <el-input v-model="form.labelValue" placeholder="如 order / prod" autocomplete="off" />
        </el-form-item>
      </el-form>
      <el-alert
        v-if="mappingError"
        class="mb-12"
        type="error"
        show-icon
        :closable="false"
        title="保存失败"
        :description="mappingError"
      />
      <template #footer>
        <el-button :disabled="store.saving" @click="mappingVisible = false">取消</el-button>
        <el-button type="primary" :loading="store.saving" @click="submitMapping">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { toMessage } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { useServiceCatalogStore } from '@/stores/serviceCatalog'
import { nodeKindLabel, nodeSourceLabel, type LabelMappingView, type ServiceCatalogEntry } from '@/types/serviceCatalog'

const auth = useAuthStore()
const store = useServiceCatalogStore()
const router = useRouter()

const services = computed(() => store.catalog?.services ?? [])

const searchQuery = ref('')

const visibleServices = computed(() => {
  const keyword = searchQuery.value.trim().toLowerCase()
  if (!keyword) return services.value
  return services.value.filter((s) => {
    const haystack = [
      s.serviceName,
      s.displayName || '',
      s.kind || '',
      nodeKindLabel(s.kind),
      nodeSourceLabel(s.source),
      ...(s.mappings || []).flatMap((m) => [m.adapterType, m.labelKey, m.labelValue])
    ]
      .join(' ')
      .toLowerCase()
    return haystack.includes(keyword)
  })
})

function refresh() {
  void store.fetchCatalog()
}

function goTopology() {
  if (router) void router.push('/topology')
}

/* ---------- 映射编辑 ---------- */
const mappingVisible = ref(false)
const mappingTarget = ref<ServiceCatalogEntry | null>(null)
const mappingError = ref('')
const formRef = ref<FormInstance>()
const form = reactive({ adapterType: '', labelKey: '', labelValue: '' })

const rules: FormRules = {
  adapterType: [{ required: true, message: '请填写适配器类型', trigger: 'blur' }],
  labelKey: [{ required: true, message: '请填写标签键', trigger: 'blur' }],
  labelValue: [{ required: true, message: '请填写标签值', trigger: 'blur' }]
}

function openMapping(s: ServiceCatalogEntry) {
  mappingTarget.value = s
  mappingError.value = ''
  form.adapterType = ''
  form.labelKey = ''
  form.labelValue = ''
  mappingVisible.value = true
}

async function submitMapping() {
  const target = mappingTarget.value
  if (!target) return
  const formRefValue = formRef.value
  if (formRefValue) {
    const valid = await formRefValue.validate().catch(() => false)
    if (!valid) return
  }
  mappingError.value = ''
  try {
    await store.saveMapping({
      serviceName: target.serviceName,
      adapterType: form.adapterType.trim(),
      labelKey: form.labelKey.trim(),
      labelValue: form.labelValue.trim()
    })
    ElMessage.success('已保存 ' + target.serviceName + ' 的标签映射')
    mappingVisible.value = false
  } catch (e) {
    mappingError.value = toMessage(e)
  }
}

async function onRemove(s: ServiceCatalogEntry, m: LabelMappingView) {
  try {
    await ElMessageBox.confirm(
      '确认删除 ' + s.serviceName + ' 的映射 ' + m.adapterType + '/' + m.labelKey + '？',
      '删除标签映射',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await store.removeMapping(m.id)
    ElMessage.success('已删除映射')
  } catch (e) {
    ElMessage.error(toMessage(e))
  }
}

onMounted(refresh)
</script>

<style scoped>
.catalog-page { padding: 4px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.head-text { min-width: 0; }
.head-title { margin: 0 0 6px; font-size: 18px; }
.head-desc { margin: 0; color: var(--el-text-color-secondary); font-size: 13px; max-width: 900px; }
.version-card { margin-bottom: 12px; }
.version-row { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.catalog-bar { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin: 12px 0; }
.search-input { max-width: 320px; }
.service-list { display: flex; flex-direction: column; gap: 12px; }
.service-card { border-radius: 8px; }
.service-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.service-title { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.service-name { font-weight: 600; font-size: 14px; }
.mapping-table { margin-top: 10px; }
.mapping-head, .mapping-row {
  display: grid;
  grid-template-columns: 1.2fr 1fr 1.4fr 1.2fr auto;
  gap: 8px;
  align-items: center;
  padding: 6px 0;
  font-size: 12px;
}
.mapping-head { color: var(--el-text-color-secondary); border-bottom: 1px solid var(--el-border-color-lighter); }
.mapping-row { border-bottom: 1px dashed var(--el-border-color-lighter); }
.label-value { word-break: break-all; }
.no-mapping { margin-top: 10px; font-size: 12px; }
.mapping-actions { margin-top: 10px; }
.empty-actions { display: flex; flex-direction: column; align-items: center; gap: 10px; }
.muted { color: var(--el-text-color-secondary); }
.mono { font-family: Consolas, Menlo, monospace; }
.mb-12 { margin-bottom: 12px; }
.alert-row { display: flex; align-items: center; gap: 12px; }
.alert-msg { flex: 1; word-break: break-all; }
.config-meta { display: flex; gap: 10px; align-items: center; margin-bottom: 10px; font-size: 13px; }
</style>

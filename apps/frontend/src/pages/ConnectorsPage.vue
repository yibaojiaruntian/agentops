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
      <div class="head-actions">
        <el-button v-if="auth.isAdmin" type="primary" @click="openCreate">新增实例</el-button>
        <el-button :loading="store.listLoading" @click="refresh">刷新</el-button>
      </div>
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

    <el-card v-if="showRoutesCard" shadow="never" class="route-card">
      <template #header>
        <div class="route-head">
          <div>
            <div class="query-head">数据源路由切换</div>
            <div class="route-sub">当前组织各能力的数据源绑定；显式路由失败不回退，自动路由按真实源优先级选择</div>
          </div>
          <el-tag v-if="store.routes" size="small" effect="plain" type="info">
            {{ routeCapabilities.length }} 项能力
          </el-tag>
        </div>
      </template>

      <el-alert
        v-if="store.routesError"
        class="mb-12"
        type="error"
        show-icon
        :closable="false"
        title="路由加载失败"
      >
        <template #default>
          <div class="alert-row">
            <span class="alert-msg">{{ store.routesError }}</span>
            <el-button size="small" type="danger" plain @click="store.fetchRoutes()">重试</el-button>
          </div>
        </template>
      </el-alert>

      <el-skeleton v-else-if="store.routesLoading && !store.routes" :rows="2" animated />

      <template v-else-if="store.routes">
        <div v-if="!auth.isAdmin" class="route-readonly">
          仅管理员可切换路由，当前为只读查看。
        </div>
        <div class="route-table-head">
          <span>能力</span>
          <span>当前数据源</span>
          <span>源状态</span>
        </div>
        <div v-for="cap in routeCapabilities" :key="cap" class="route-row">
          <div class="route-label">
            <span class="route-name">{{ routeCapLabel(cap) }}</span>
            <span class="route-cap">{{ cap }}</span>
            <el-tag v-if="capabilityIsSkeleton(cap)" size="small" type="info" effect="plain" class="ml-6">
              未接真实源
            </el-tag>
          </div>
          <el-select
            :key="routeSelectKey(cap)"
            :model-value="store.routes.routes[cap] || 'auto'"
            size="small"
            class="route-select"
            :disabled="!auth.isAdmin || store.routeBusyCap === cap"
            :loading="store.routeBusyCap === cap"
            @change="(val: string) => onRouteChange(cap, val)"
          >
            <el-option label="自动（按真实源优先级）" value="auto" />
            <el-option
              v-for="opt in routeSelectOptions(cap)"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            >
              <span>{{ opt.label }}</span>
              <span v-if="opt.instance" class="opt-hint">
                {{ opt.instance.environment }}
              </span>
            </el-option>
          </el-select>
          <el-tag size="small" effect="plain" class="route-status" :type="routeStatusType(cap)">
            {{ routeStatusText(cap) }}
          </el-tag>
        </div>
      </template>
    </el-card>

    <el-skeleton v-if="store.listLoading" :rows="6" animated />

    <el-empty v-else-if="store.isEmpty" description="暂无连接器">
      <div class="empty-actions">
        <el-button type="primary" @click="goOnboarding">查看接入引导</el-button>
        <el-button :loading="store.listLoading" @click="refresh">刷新</el-button>
      </div>
    </el-empty>

    <template v-else>
      <div class="catalog-bar">
        <div class="catalog-title-wrap">
          <span class="section-title">连接器目录</span>
          <span class="section-sub">已连接 {{ connectedCount }} / {{ store.items.length }}</span>
        </div>
        <el-input
          v-model="searchQuery"
          size="small"
          clearable
          class="search-input"
          placeholder="搜索名称、提供方、能力..."
        />
      </div>

      <div class="domain-chips">
        <button
          type="button"
          class="domain-chip"
          :class="{ active: domainFilter === 'all' }"
          @click="domainFilter = 'all'"
        >
          全部 <em>{{ store.items.length }}</em>
        </button>
        <button
          v-for="d in domainCounts"
          :key="d.key"
          type="button"
          class="domain-chip"
          :class="{ active: domainFilter === d.key }"
          @click="domainFilter = d.key"
        >
          {{ d.label }} <em>{{ d.count }}</em>
        </button>
      </div>

      <el-empty v-if="visibleGroups.length === 0" description="没有匹配的连接器" :image-size="56">
        <el-button size="small" @click="clearFilters">清除筛选</el-button>
      </el-empty>

      <template v-else>
        <section v-for="g in visibleGroups" :key="g.key" class="catalog-section">
          <div class="section-bar">
            <span class="section-dot" :class="g.key"></span>
            <span class="section-name">{{ g.label }}</span>
            <span class="section-count">{{ g.items.length }}</span>
          </div>
          <el-row :gutter="12" class="grid">
            <el-col
              v-for="c in g.items"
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
                      <el-tag size="small" effect="plain">{{ connectorDomainLabel(c) }}</el-tag>
                    </div>
                    <el-tag size="small" effect="dark" :type="statusTagType(c.status)">
                      {{ statusLabel(c.status) }}
                    </el-tag>
                  </div>

                  <div class="card-provider">
                    <span class="provider-name">{{ c.provider }}</span>
                    <span class="provider-adapter">{{ c.adapterType }}</span>
                    <span class="category-label">· {{ categoryLabel(c.category) }}</span>
                  </div>

                  <p class="card-desc">{{ c.description }}</p>

                  <div v-if="c.capabilities && c.capabilities.length" class="caps">
                    <el-tag
                      v-for="cap in c.capabilities"
                      :key="cap"
                      size="small"
                      type="info"
                      effect="plain"
                      :title="cap"
                    >
                      {{ capabilityLabel(cap) }}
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
        </section>
      </template>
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

    <el-dialog v-model="createVisible" title="新增连接器实例" width="560px">
      <el-alert
        class="mb-12"
        type="info"
        :closable="false"
        show-icon
        title="同一适配器类型可创建多个实例（如生产与预发），路由可单独绑定到某个实例。"
      />
      <el-form ref="createFormRef" :model="createForm" :rules="createRules" label-width="110px">
        <el-form-item label="实例名称" prop="name">
          <el-input v-model="createForm.name" placeholder="如 Loki 预发" autocomplete="off" />
        </el-form-item>
        <el-form-item label="适配器类型" prop="adapterType">
          <el-select v-model="createForm.adapterType" placeholder="选择适配器类型" class="create-select">
            <el-option
              v-for="t in adapterTypeOptions"
              :key="t.value"
              :label="t.label"
              :value="t.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="环境标识" prop="environment">
          <el-input v-model="createForm.environment" placeholder="缺省 default" autocomplete="off" />
        </el-form-item>
        <el-form-item label="配置 JSON">
          <el-input
            v-model="createForm.config"
            type="textarea"
            :rows="6"
            class="code-area"
            placeholder="留空则使用该适配器的默认配置模板"
          />
        </el-form-item>
      </el-form>
      <el-alert
        v-if="createError"
        class="mb-12"
        type="error"
        show-icon
        :closable="false"
        title="创建失败"
        :description="createError"
      />
      <template #footer>
        <el-button :disabled="creating" @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="configVisible" title="配置连接器" width="640px">
      <div v-if="configTarget" class="config-meta">
        <span>{{ configTarget.name }}</span>
        <span class="muted">{{ configTarget.provider }} · {{ configTarget.adapterType }}</span>
      </div>
      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px">
        <template v-if="hasSchema">
          <el-form-item
            v-for="f in configTarget?.configSchema || []"
            :key="f.key"
            :label="f.label + (f.required ? ' *' : '')"
            :error="fieldErrors[f.key]"
          >
            <el-input
              v-model="schemaValues[f.key]"
              :type="f.secret || f.type === 'password' ? 'password' : 'text'"
              :show-password="f.secret || f.type === 'password'"
              :placeholder="f.placeholder || ''"
              :data-field="f.key"
              autocomplete="off"
            />
            <div v-if="f.help" class="field-help">{{ f.help }}</div>
          </el-form-item>
        </template>
        <el-form-item v-else label="配置 JSON" prop="config">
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

    <el-dialog
      v-model="preflightVisible"
      title="数据源切换预检"
      width="760px"
      @closed="resetPreflight"
    >
      <div class="preflight-summary">
        <div class="preflight-cap">
          <span class="route-name">{{ routeCapLabel(preflightCap) }}</span>
          <span class="route-cap">{{ preflightCap }}</span>
        </div>
        <div class="preflight-route">
          <span class="muted">当前</span>
          <strong>{{ currentRoute(preflightCap) }}</strong>
          <span class="preflight-arrow">→</span>
          <span class="muted">目标</span>
          <strong>{{ preflightTarget }}</strong>
        </div>
      </div>

      <el-alert
        v-if="preflightError"
        class="mb-12"
        type="error"
        show-icon
        :closable="false"
        title="预检失败"
        :description="preflightError"
      />

      <div v-else-if="preflightLoading" class="preflight-loading">
        <el-skeleton :rows="4" animated />
        <div class="muted preflight-loading-tip">正在探测目标连接器并对比试查结果…</div>
      </div>

      <template v-else-if="preflight">
        <el-descriptions :column="2" size="small" border class="preflight-target">
          <el-descriptions-item label="目标适配器">
            {{ preflight.target.name }}
            <span class="muted">（{{ preflight.target.adapterType }}）</span>
          </el-descriptions-item>
          <el-descriptions-item label="提供方">{{ preflight.target.provider }}</el-descriptions-item>
          <el-descriptions-item label="目标实例">
            <span>{{ preflight.target.name }}</span>
            <el-tag v-if="preflight.target.connectorId" size="small" effect="plain" class="ml-6">
              #{{ preflight.target.connectorId }}
            </el-tag>
            <el-tag v-if="preflight.target.environment" size="small" type="info" effect="plain" class="ml-6">
              {{ preflight.target.environment }}
            </el-tag>
            <span v-if="!preflight.target.connectorId" class="muted">默认实例</span>
          </el-descriptions-item>
          <el-descriptions-item label="连接器状态">
            {{ preflight.target.connectorStatus }}
            <el-tag v-if="preflight.target.mock" size="small" type="info" class="ml-6">Mock</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="配置状态">
            <el-tag
              size="small"
              :type="preflight.target.configured ? 'success' : 'danger'"
              effect="plain"
            >
              {{ preflight.target.configured ? '已配置' : '未配置' }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="目标探测">
            <el-tag
              size="small"
              :type="preflight.targetProbe.available ? 'success' : 'danger'"
              effect="plain"
            >
              {{ preflight.targetProbe.available ? '探测可用' : '探测失败' }}
            </el-tag>
            <span class="muted"> {{ preflight.targetProbe.elapsedMs }} ms</span>
            <div v-if="preflight.targetProbe.error" class="err-text">
              {{ preflight.targetProbe.error }}
            </div>
          </el-descriptions-item>
          <el-descriptions-item label="示例参数">
            <span>{{ preflight.sample.service }}</span>
            <span v-if="preflight.sample.metric"> · {{ preflight.sample.metric }}</span>
            <span> · limit {{ preflight.sample.limit }}</span>
          </el-descriptions-item>
        </el-descriptions>

        <div class="preflight-section-title">试查对比（同一示例请求）</div>
        <div class="preflight-table">
          <div class="preflight-tr preflight-th">
            <span>路由</span>
            <span>数据源</span>
            <span>结果</span>
            <span>条目数</span>
            <span>命中数</span>
            <span>截断</span>
            <span>耗时</span>
          </div>
          <div
            v-for="row in preflightRows"
            :key="row.key"
            class="preflight-tr"
            :class="'preflight-row-' + row.key"
          >
            <span class="preflight-route-cell">{{ row.label }}</span>
            <span>
              {{ row.data.source }}
              <span v-if="row.data.routeSource !== row.data.source" class="muted">
                （路由 {{ row.data.routeSource }}）
              </span>
              <el-tag v-if="row.data.mock" size="small" type="info" class="ml-6">Mock</el-tag>
            </span>
            <span>
              <el-tag size="small" :type="row.data.ok ? 'success' : 'danger'" effect="plain">
                {{ row.data.ok ? '成功' : '失败' }}
              </el-tag>
              <div v-if="row.data.error" class="err-text">{{ row.data.error }}</div>
            </span>
            <span>{{ row.data.itemCount }}</span>
            <span>{{ row.data.matchCount }}</span>
            <span>{{ row.data.truncated ? '是' : '否' }}</span>
            <span>{{ row.data.durationMs }} ms</span>
          </div>
        </div>

        <div v-if="preflightProvenance" class="preflight-prov">
          <div class="preflight-section-title">查询溯源</div>
          <el-descriptions :column="2" size="small" border>
            <el-descriptions-item label="适配器">{{ preflightProvenance.adapterType || '—' }}</el-descriptions-item>
            <el-descriptions-item label="实例">
              <span v-if="preflightProvenance.connectorName">{{ preflightProvenance.connectorName }}</span>
              <el-tag v-if="preflightProvenance.connectorId" size="small" effect="plain" class="ml-6">
                #{{ preflightProvenance.connectorId }}
              </el-tag>
              <span v-if="preflightProvenance.environment" class="muted"> · {{ preflightProvenance.environment }}</span>
              <span v-if="!preflightProvenance.connectorId" class="muted">默认实例</span>
            </el-descriptions-item>
            <el-descriptions-item label="查询条件">
              <span class="mono">{{ preflightProvenance.query || '—' }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="时间窗">
              {{ preflightProvenance.timeRange || '—' }}
              <el-tag v-if="preflightProvenance.timeRangeDefaulted" size="small" type="info" effect="plain" class="ml-6">
                后端补齐默认窗口
              </el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="耗时">{{ preflightProvenance.latencyMs ?? 0 }} ms</el-descriptions-item>
            <el-descriptions-item label="部分失败">
              <el-tag
                size="small"
                :type="preflightProvenance.partial ? 'warning' : 'success'"
                effect="plain"
              >
                {{ preflightProvenance.partial ? '部分失败' : '完整' }}
              </el-tag>
              <div v-if="preflightProvenance.partialReason" class="err-text">
                {{ preflightProvenance.partialReason }}
              </div>
            </el-descriptions-item>
          </el-descriptions>
        </div>

        <el-alert
          v-if="preflight.switchable"
          class="mt-12"
          type="success"
          show-icon
          :closable="false"
          title="预检通过，可确认切换"
        />
        <el-alert
          v-else
          class="mt-12"
          type="warning"
          show-icon
          :closable="false"
          title="预检未通过，无法切换"
          :description="preflight.blockingReason || '目标数据源未通过预检'"
        />

        <el-alert
          v-if="applyError"
          class="mt-12"
          type="error"
          show-icon
          :closable="false"
          title="切换失败，原路由保持不变"
          :description="applyError"
        />
      </template>

      <template #footer>
        <el-button :disabled="applyingRoute" @click="preflightVisible = false">取消</el-button>
        <el-button
          v-if="preflightError"
          type="primary"
          :loading="preflightLoading"
          @click="runPreflight"
        >
          重试预检
        </el-button>
        <el-button
          type="primary"
          :loading="applyingRoute"
          :disabled="!canConfirmSwitch || applyingRoute"
          @click="confirmSwitch"
        >
          确认切换
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { useAuthStore } from '@/stores/auth'
import { toMessage } from '@/api/client'
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { useConnectorsStore } from '@/stores/connectors'
import {
  CONNECTOR_DOMAINS,
  capabilityLabel,
  connectorCategoryLabel,
  connectorDomain,
  connectorDomainLabel,
  connectorStatusLabel,
  countEntries,
  isKnownMockAdapter,
  isSkeletonAdapter,
  isSkeletonCapability,
  type Connector,
  type ConnectorDomainKey,
  type ConnectorStatus,
  type CreateConnectorPayload,
  type RouteInstanceView,
  type RoutePreflightView
} from '@/types/connector'

const auth = useAuthStore()
const store = useConnectorsStore()
const router = useRouter()

/* ---------- 连接器卡片 ---------- */
const statusTagType = (status: ConnectorStatus) =>
  status === 'connected' ? 'success' : status === 'mock' ? 'info' : 'danger'

const statusLabel = (status: string) => connectorStatusLabel(status)
const categoryLabel = (category: string) => connectorCategoryLabel(category)

function refresh() {
  void store.fetchConnectors()
  void store.fetchRoutes()
}

function goOnboarding() {
  if (router) void router.push('/onboarding')
}

/* ---------- 连接器目录：搜索、领域筛选、状态分区 ---------- */
const searchQuery = ref('')
const domainFilter = ref<'all' | ConnectorDomainKey>('all')

const connectedCount = computed(
  () => store.items.filter((c) => c.status === 'connected').length
)

const domainCounts = computed(() =>
  CONNECTOR_DOMAINS.map((d) => ({
    ...d,
    count: store.items.filter((c) => connectorDomain(c) === d.key).length
  })).filter((d) => d.count > 0)
)

const filteredItems = computed(() => {
  const keyword = searchQuery.value.trim().toLowerCase()
  return store.items.filter((c) => {
    if (domainFilter.value !== 'all' && connectorDomain(c) !== domainFilter.value) {
      return false
    }
    if (!keyword) return true
    const haystack = [
      c.name,
      c.provider,
      c.adapterType,
      c.description,
      categoryLabel(c.category),
      connectorDomainLabel(c),
      ...(c.capabilities || []).flatMap((cap) => [cap, capabilityLabel(cap)])
    ]
      .join(' ')
      .toLowerCase()
    return haystack.includes(keyword)
  })
})

const visibleGroups = computed(() => {
  const groups = [
    {
      key: 'connected',
      label: '已连接',
      items: filteredItems.value.filter((c) => c.status === 'connected')
    },
    {
      key: 'pending',
      label: '待接入',
      items: filteredItems.value.filter((c) => c.status !== 'connected')
    }
  ]
  return groups.filter((g) => g.items.length > 0)
})

function clearFilters() {
  searchQuery.value = ''
  domainFilter.value = 'all'
}

/* ---------- 数据源路由切换 ---------- */
const ROUTE_CAP_ORDER = [
  'metrics.query',
  'logs.search',
  'trace.query',
  'service.state',
  'deploy.history',
  'alerts.query',
  'service.topology'
]
const ROUTE_CAP_LABELS: Record<string, string> = {
  'metrics.query': '指标查询',
  'logs.search': '日志检索',
  'trace.query': '调用链查询',
  'service.state': '服务状态',
  'deploy.history': '部署历史',
  'alerts.query': '告警查询',
  'service.topology': '拓扑与服务目录'
}

const routeCapLabel = (cap: string) => ROUTE_CAP_LABELS[cap] || cap

const showRoutesCard = computed(
  () => !!store.routes || !!store.routesError || store.routesLoading
)

const routeCapabilities = computed(() => {
  const r = store.routes
  if (!r) return []
  const keys = new Set<string>([
    ...Object.keys(r.routes || {}),
    ...Object.keys(r.available || {})
  ])
  const ordered = ROUTE_CAP_ORDER.filter((k) => keys.has(k))
  const extras = Array.from(keys).filter((k) => !ROUTE_CAP_ORDER.includes(k))
  return [...ordered, ...extras]
})

function findConnectorByAdapter(type: string): Connector | undefined {
  const t = (type || '').trim().toLowerCase()
  return store.items.find((c) => (c.adapterType || '').trim().toLowerCase() === t)
}

function routeOptionLabel(type: string): string {
  const c = findConnectorByAdapter(type)
  return c ? c.name + ' (' + type + ')' : type
}

function isMockSource(type: string): boolean {
  const c = findConnectorByAdapter(type)
  return isKnownMockAdapter(type) || c?.status === 'mock'
}

function currentRoute(cap: string): string {
  return store.routes?.routes?.[cap] || 'auto'
}

function routeStatusText(cap: string): string {
  const src = currentRoute(cap)
  if (src === 'auto') return '自动选择'
  if (isMockSource(src)) return '模拟源'
  const c = findConnectorByAdapter(src)
  if (!c) return '未接入'
  return c.status === 'connected' ? '可用 · 真实源' : '未连接 · 真实源'
}

function routeStatusType(cap: string): 'success' | 'info' | 'warning' | 'danger' {
  const src = currentRoute(cap)
  if (src === 'auto') return 'info'
  if (isMockSource(src)) return 'warning'
  const c = findConnectorByAdapter(src)
  if (!c) return 'info'
  return c.status === 'connected' ? 'success' : 'danger'
}

function routeOptions(cap: string): string[] {
  const r = store.routes
  if (!r) return []
  const list = Array.isArray(r.available?.[cap]) ? r.available[cap] : []
  const current = r.routes?.[cap]
  if (current && current !== 'auto' && !list.includes(current)) {
    return [...list, current]
  }
  return list
}

/** 路由选择器选项：适配器类型（默认实例）在前，非默认实例追加为 instance:<id>。 */
interface RouteSelectOption {
  value: string
  label: string
  instance?: RouteInstanceView
}

function routeSelectOptions(cap: string): RouteSelectOption[] {
  const options: RouteSelectOption[] = []
  const defaultInstanceByType = new Map<string, RouteInstanceView>()
  for (const inst of store.routeInstances(cap)) {
    if (inst.isDefault) {
      defaultInstanceByType.set(inst.adapterType, inst)
    }
  }
  for (const type of routeOptions(cap)) {
    const inst = defaultInstanceByType.get(type)
    if (inst) {
      options.push({ value: type, label: inst.name + ' (' + type + ')', instance: inst })
      continue
    }
    // 旧响应无 instances 时沿用连接器列表里的实例名
    const row = findConnectorByAdapter(type)
    options.push({ value: type, label: row ? row.name + ' (' + type + ')' : type })
  }
  // 非默认实例：同一适配器的第二及以后实例
  const current = currentRoute(cap)
  for (const inst of store.routeInstances(cap)) {
    if (inst.isDefault) continue
    options.push({
      value: inst.value,
      label: inst.name + ' · ' + inst.adapterType,
      instance: inst
    })
  }
  // 当前路由值若不在选项中（如旧数据绑定已删除实例），保留展示以免选择框为空
  if (current && current !== 'auto' && !options.some((o) => o.value === current)) {
    options.push({ value: current, label: current + '（当前路由）' })
  }
  return options
}

/** 适配器类型选项：来自各能力的可用适配器并集，按类型去重。 */
const adapterTypeOptions = computed(() => {
  const r = store.routes
  const types = new Set<string>()
  if (r) {
    for (const list of Object.values(r.available || {})) {
      for (const t of list || []) types.add(t)
    }
  }
  if (types.size === 0) {
    for (const c of store.items) {
      if (c.adapterType) types.add(c.adapterType)
    }
  }
  return Array.from(types)
    .sort()
    .map((t) => ({ value: t, label: t }))
})

/* ---------- 路由切换预检弹窗 ---------- */
const preflightVisible = ref(false)
const preflightLoading = ref(false)
const preflightError = ref('')
const preflight = ref<RoutePreflightView | null>(null)
const preflightCap = ref('')
const preflightTarget = ref('')
const applyingRoute = ref(false)
const applyError = ref('')
/** 选择框重置计数：未确认切换时不保留选择框的临时新选项显示。 */
const routeSelectNonce = ref(0)
let preflightSeq = 0

function routeSelectKey(cap: string): string {
  return cap + ':' + currentRoute(cap) + ':' + routeSelectNonce.value
}

const preflightRows = computed(() => {
  const p = preflight.value
  if (!p) return []
  return [
    { key: 'current', label: '当前路由', data: p.current },
    { key: 'candidate', label: '目标路由', data: p.candidate }
  ]
})

const canConfirmSwitch = computed(() => !!preflight.value && preflight.value.switchable)

/** 预检目标试查的溯源（旧后端无该字段时为 null，不渲染溯源区块）。 */
const preflightProvenance = computed(() => {
  const p = preflight.value
  if (!p) return null
  const prov = p.candidate?.provenance || p.current?.provenance
  return prov && typeof prov === 'object' ? prov : null
})

/** 该能力是否尚无真实适配器（骨架占位，界面如实标注）。 */
function capabilityIsSkeleton(cap: string): boolean {
  const available = store.routes?.available?.[cap]
  if (Array.isArray(available) && available.length > 0) {
    return available.every((t) => isKnownMockAdapter(t) || isSkeletonAdapter(t))
  }
  return isSkeletonCapability(cap)
}

function resetPreflight() {
  preflightSeq += 1
  preflight.value = null
  preflightError.value = ''
  applyError.value = ''
  preflightLoading.value = false
  applyingRoute.value = false
}

async function runPreflight() {
  const seq = ++preflightSeq
  preflightLoading.value = true
  preflightError.value = ''
  applyError.value = ''
  preflight.value = null
  try {
    const result = await store.preflightRoute({
      capability: preflightCap.value,
      source: preflightTarget.value
    })
    if (seq !== preflightSeq) return
    preflight.value = result
  } catch (e) {
    if (seq !== preflightSeq) return
    preflightError.value = toMessage(e)
  } finally {
    if (seq === preflightSeq) preflightLoading.value = false
  }
}

async function onRouteChange(cap: string, source: string) {
  if (source === currentRoute(cap)) return
  preflightCap.value = cap
  preflightTarget.value = source
  resetPreflight()
  // 重建选择框，使其显示仍为当前持久化路由而非刚点的新选项
  routeSelectNonce.value += 1
  preflightVisible.value = true
  await runPreflight()
}

async function confirmSwitch() {
  const result = preflight.value
  if (!result || !result.switchable || applyingRoute.value) return
  applyingRoute.value = true
  applyError.value = ''
  try {
    await store.updateRoute(preflightCap.value, result.targetSource)
    ElMessage.success('已将' + routeCapLabel(preflightCap.value) + '切换为 ' + result.targetSource)
    preflightVisible.value = false
    resetPreflight()
  } catch (e) {
    applyError.value = toMessage(e)
    ElMessage.error(applyError.value)
  } finally {
    applyingRoute.value = false
  }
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

/* ---------- 新增实例 ---------- */
const createVisible = ref(false)
const creating = ref(false)
const createError = ref('')
const createFormRef = ref<FormInstance>()
const createForm = reactive({ name: '', adapterType: '', environment: 'default', config: '' })
const createRules: FormRules = {
  name: [
    { required: true, message: '请填写实例名称', trigger: 'blur' },
    { max: 128, message: '名称最多 128 字符', trigger: 'blur' }
  ],
  adapterType: [{ required: true, message: '请选择适配器类型', trigger: 'change' }],
  environment: [{ max: 32, message: '环境标识最多 32 字符', trigger: 'blur' }]
}

function openCreate() {
  createError.value = ''
  createForm.name = ''
  createForm.adapterType = ''
  createForm.environment = 'default'
  createForm.config = ''
  createVisible.value = true
}

async function submitCreate() {
  if (creating.value) return
  const formRefValue = createFormRef.value
  if (formRefValue) {
    const valid = await formRefValue.validate().catch(() => false)
    if (!valid) return
  }
  const payload: CreateConnectorPayload = {
    name: createForm.name.trim(),
    adapterType: createForm.adapterType.trim()
  }
  const env = createForm.environment.trim()
  if (env) payload.environment = env
  const cfg = createForm.config.trim()
  if (cfg) payload.config = cfg

  creating.value = true
  createError.value = ''
  try {
    const created = await store.createInstance(payload)
    ElMessage.success('已创建实例 ' + created.name)
    createVisible.value = false
  } catch (e) {
    createError.value = toMessage(e)
  } finally {
    creating.value = false
  }
}

/* ---------- 配置对话框 ---------- */
const configVisible = ref(false)
const configTarget = ref<Connector | null>(null)
const saving = ref(false)
const formRef = ref<FormInstance>()
const form = reactive({ config: '' })
/** schema 表单字段值（键 -> 字符串）；密钥掩码 *** 原样回传。 */
const schemaValues = reactive<Record<string, string>>({})
const fieldErrors = reactive<Record<string, string>>({})

const rules: FormRules = {
  config: [{ required: true, message: '请填写配置 JSON', trigger: 'blur' }]
}

const hasSchema = computed(() => {
  const schema = configTarget.value?.configSchema
  return Array.isArray(schema) && schema.length > 0
})

function parseConfigObject(text?: string): Record<string, unknown> {
  if (!text) return {}
  try {
    const parsed = JSON.parse(text)
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      return parsed as Record<string, unknown>
    }
  } catch {
    // 非法 JSON 时按空对象处理
  }
  return {}
}

function openConfig(c: Connector) {
  configTarget.value = c
  form.config = c.config || '{}'
  for (const key of Object.keys(fieldErrors)) delete fieldErrors[key]
  for (const key of Object.keys(schemaValues)) delete schemaValues[key]
  if (Array.isArray(c.configSchema) && c.configSchema.length) {
    const parsed = parseConfigObject(c.config)
    for (const f of c.configSchema) {
      const value = parsed[f.key]
      schemaValues[f.key] = value === undefined || value === null ? '' : String(value)
    }
  }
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

function submitWithSchema(target: Connector): string | null {
  const schema = target.configSchema || []
  for (const key of Object.keys(fieldErrors)) delete fieldErrors[key]
  let hasError = false
  for (const f of schema) {
    const value = (schemaValues[f.key] || '').trim()
    if (f.required && !value) {
      fieldErrors[f.key] = '请填写' + f.label
      hasError = true
    }
  }
  if (hasError) {
    ElMessage.error('请填写必填配置项')
    return null
  }
  const merged = parseConfigObject(target.config)
  for (const f of schema) {
    merged[f.key] = (schemaValues[f.key] || '').trim()
  }
  return JSON.stringify(merged)
}

async function submitConfig() {
  const target = configTarget.value
  if (!target) return
  let text: string
  if (hasSchema.value) {
    const built = submitWithSchema(target)
    if (built === null) return
    text = built
  } else {
    const valid = await formRef.value?.validate().catch(() => false)
    if (!valid) return
    const raw = form.config.trim()
    if (!raw) {
      ElMessage.error('配置不能为空')
      return
    }
    if (!isValidJson(raw)) {
      ElMessage.error('配置不是合法的 JSON，请检查格式')
      return
    }
    text = raw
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
.head-actions { display: flex; gap: 8px; flex-shrink: 0; }
.opt-hint { float: right; color: var(--el-text-color-secondary); font-size: 12px; }
.preflight-prov { margin-top: 12px; }
.mono { font-family: Consolas, Menlo, monospace; font-size: 12px; }
.create-select { width: 100%; }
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
.provider-name { font-size: 12px; color: var(--accent-ink); }
.provider-adapter { font-size: 11px; color: var(--muted); }
.card-desc { margin: 8px 0 0; font-size: 12px; color: var(--muted); line-height: 1.6; word-break: break-word; }
.caps { display: flex; flex-wrap: wrap; gap: 4px; margin-top: 10px; }
.probe-alert { margin-top: 10px; }
.card-actions { display: flex; gap: 8px; margin-top: 12px; flex-wrap: wrap; }
.query-card { background: var(--panel); border-color: var(--line); }
.route-card { background: var(--panel); border-color: var(--line); }
.empty-actions { display: flex; gap: 8px; justify-content: center; }
.route-readonly { margin-bottom: 10px; font-size: 12px; color: var(--muted); }
.route-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 6px 0; border-bottom: 1px solid var(--line); }
.route-row:last-child { border-bottom: none; }
.route-label { display: flex; align-items: center; gap: 8px; min-width: 0; flex-wrap: wrap; }
.route-name { font-size: 12.5px; color: var(--text); font-weight: 600; }
.route-cap { font-size: 11px; color: var(--muted); }
.route-select { width: 200px; }
.field-help { width: 100%; margin-top: 4px; font-size: 11.5px; color: var(--muted); line-height: 1.5; }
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

.route-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 10px; flex-wrap: wrap; }
.route-sub { margin-top: 3px; font-size: 11.5px; color: var(--muted); line-height: 1.5; }
.route-table-head { display: grid; grid-template-columns: minmax(140px, 1fr) 230px 110px; gap: 12px; padding: 0 0 6px; font-size: 11px; color: var(--muted); border-bottom: 1px solid var(--line); }
.route-row { display: grid; grid-template-columns: minmax(140px, 1fr) 230px 110px; align-items: center; gap: 12px; padding: 8px 0; border-bottom: 1px solid var(--line); }
.route-row:last-child { border-bottom: none; }
.route-status { justify-self: start; white-space: nowrap; }
.catalog-bar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; margin-top: 2px; }
.catalog-title-wrap { display: flex; align-items: baseline; gap: 8px; }
.section-title { font-size: 13px; font-weight: 650; color: var(--text); }
.section-sub { font-size: 11.5px; color: var(--muted); }
.search-input { width: 260px; max-width: 100%; }
.domain-chips { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.domain-chip { display: inline-flex; align-items: center; gap: 5px; padding: 4px 10px; border-radius: 999px; border: 1px solid var(--line); background: var(--panel); color: var(--muted); font-size: 12px; cursor: pointer; line-height: 1.4; transition: border-color .15s, color .15s, background .15s; }
.domain-chip em { font-style: normal; font-size: 10.5px; opacity: .8; }
.domain-chip:hover { border-color: var(--accent); color: var(--text); }
.domain-chip.active { border-color: var(--accent); color: var(--accent-ink); background: color-mix(in srgb, var(--accent) 10%, transparent); font-weight: 600; }
.catalog-section { display: flex; flex-direction: column; gap: 8px; }
.section-bar { display: flex; align-items: center; gap: 6px; }
.section-dot { width: 7px; height: 7px; border-radius: 50%; background: var(--muted); }
.section-dot.connected { background: var(--el-color-success); }
.section-dot.pending { background: var(--el-color-warning); }
.section-name { font-size: 12.5px; font-weight: 600; color: var(--text); }
.section-count { font-size: 11px; color: var(--muted); }
.category-label { font-size: 11px; color: var(--muted); }
.card-desc { min-height: 38px; }
.preflight-summary { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; margin-bottom: 12px; }
.preflight-cap { display: flex; align-items: baseline; gap: 8px; }
.preflight-route { display: flex; align-items: center; gap: 6px; font-size: 12px; color: var(--text); flex-wrap: wrap; }
.preflight-arrow { color: var(--muted); }
.preflight-loading-tip { margin-top: 8px; font-size: 12px; }
.preflight-section-title { margin: 14px 0 8px; font-size: 12.5px; font-weight: 600; color: var(--text); }
.preflight-table { border: 1px solid var(--line); border-radius: 6px; overflow-x: auto; }
.preflight-tr { display: grid; grid-template-columns: 72px minmax(110px, 1fr) 92px 56px 56px 44px 64px; gap: 8px; align-items: center; padding: 7px 10px; font-size: 12px; color: var(--text); border-bottom: 1px solid var(--line); }
.preflight-tr:last-child { border-bottom: none; }
.preflight-th { font-size: 11px; color: var(--muted); background: color-mix(in srgb, var(--muted) 8%, transparent); }
.preflight-route-cell { font-weight: 600; }
.mt-12 { margin-top: 12px; }
@media (max-width: 720px) {
  .route-table-head { display: none; }
  .route-row { grid-template-columns: 1fr; gap: 6px; }
  .route-select { width: 100%; }
  .search-input { width: 100%; }
}
</style>

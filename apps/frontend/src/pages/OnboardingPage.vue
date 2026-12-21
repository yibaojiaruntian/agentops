<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api, toMessage } from '@/api/client'
import { versionSourceLabel } from '@/types/topology'
import type { OnboardingView } from '@/types/onboarding'

const router = useRouter()
const loading = ref(false)
const error = ref('')
const status = ref<OnboardingView | null>(null)

const connectorReady = computed(() => status.value?.connectors?.ready === true)
const topologyReady = computed(() => status.value?.topology?.ready === true)
const completed = computed(() => status.value?.completed === true)
const topologySource = computed(() => {
  const source = status.value?.topology?.source
  return source ? versionSourceLabel(source) : '尚无版本'
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    status.value = await api.onboarding.status()
  } catch (e) {
    error.value = toMessage(e)
  } finally {
    loading.value = false
  }
}

function go(path: string) {
  if (router) void router.push(path)
}

onMounted(load)
</script>

<template>
  <div class="onboarding-page">
    <div class="page-head">
      <div class="head-text">
        <h2 class="head-title">开始使用</h2>
        <p class="head-desc">
          按两步完成工作空间初始化：配置至少一个真实连接器，并确认服务拓扑。两步都就绪后，即可创建事故并提交诊断任务。
        </p>
      </div>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </div>

    <el-alert
      v-if="error"
      class="mb-12"
      type="error"
      show-icon
      :closable="false"
      title="引导状态加载失败"
    >
      <template #default>
        <div class="alert-row">
          <span class="alert-msg">{{ error }}</span>
          <el-button size="small" type="danger" plain @click="load">重试</el-button>
        </div>
      </template>
    </el-alert>

    <el-skeleton v-if="loading && !status" :rows="5" animated />

    <template v-else-if="status">
      <el-alert
        v-if="completed"
        class="mb-12 onboarding-done"
        type="success"
        show-icon
        :closable="false"
        title="接入已完成"
        description="连接器与拓扑均已就绪，可以创建事故并开始诊断。"
      />

      <div class="steps">
        <el-card shadow="never" class="step-card" :class="{ 'is-ready': connectorReady }">
          <div class="step-head">
            <div class="step-title"><span class="step-no">1</span>配置连接器</div>
            <el-tag size="small" effect="dark" :type="connectorReady ? 'success' : 'warning'">
              {{ connectorReady ? '已就绪' : '待完成' }}
            </el-tag>
          </div>
          <p class="step-meta">
            已连接 {{ status.connectors.connected }} / 共 {{ status.connectors.total }} 个连接器
          </p>
          <p class="step-hint">{{ status.connectors.hint }}</p>
          <div class="step-actions">
            <el-button type="primary" @click="go('/connectors')">前往连接器</el-button>
          </div>
        </el-card>

        <el-card shadow="never" class="step-card" :class="{ 'is-ready': topologyReady }">
          <div class="step-head">
            <div class="step-title"><span class="step-no">2</span>确认服务拓扑</div>
            <el-tag size="small" effect="dark" :type="topologyReady ? 'success' : 'warning'">
              {{ topologyReady ? '已就绪' : '待完成' }}
            </el-tag>
          </div>
          <p class="step-meta">
            当前版本 v{{ status.topology.versionNo }} · {{ status.topology.nodeCount }} 个节点 ·
            {{ status.topology.edgeCount }} 条依赖边 · {{ topologySource }}
          </p>
          <p class="step-hint">{{ status.topology.hint }}</p>
          <div class="step-actions">
            <el-button type="primary" @click="go('/topology')">前往服务拓扑</el-button>
          </div>
        </el-card>
      </div>

      <el-card shadow="never" class="next-card">
        <template #header>
          <div class="card-title">下一步：查看事故与接入告警</div>
        </template>
        <p class="step-hint">
          连接器与拓扑就绪后，告警接入会自动生成事故并推送通知；也可以直接在事故详情页提交诊断任务，或在「通知记录」查看飞书推送配置与结果。
        </p>
        <div class="step-actions">
          <el-button @click="go('/incidents')">查看事故</el-button>
          <el-button @click="go('/notifications')">接入告警（通知记录）</el-button>
        </div>
      </el-card>
    </template>
  </div>
</template>

<style scoped>
.onboarding-page { display: flex; flex-direction: column; gap: 14px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.head-text { min-width: 0; }
.head-title { margin: 0 0 4px; font-size: 15px; font-weight: 650; color: var(--text); }
.head-desc { margin: 0; color: var(--muted); font-size: 12px; line-height: 1.6; max-width: 720px; }
.mb-12 { margin-bottom: 12px; }
.alert-row { display: flex; align-items: center; gap: 12px; }
.alert-msg { color: var(--muted); font-size: 12px; word-break: break-all; }
.steps { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
@media (max-width: 820px) {
  .steps { grid-template-columns: 1fr; }
}
.step-card { background: var(--panel); border-color: var(--line); height: 100%; }
.step-card.is-ready { border-color: var(--el-color-success-light-5); }
.step-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.step-title { display: flex; align-items: center; gap: 8px; font-size: 13.5px; font-weight: 650; color: var(--text); }
.step-no { display: inline-flex; align-items: center; justify-content: center; width: 20px; height: 20px; border-radius: 50%; background: var(--accent); color: var(--on-accent); font-size: 11px; font-weight: 700; }
.step-meta { margin: 10px 0 0; font-size: 12px; color: var(--text); line-height: 1.6; }
.step-hint { margin: 6px 0 0; font-size: 12px; color: var(--muted); line-height: 1.6; }
.step-actions { margin-top: 12px; display: flex; gap: 8px; flex-wrap: wrap; }
.next-card { background: var(--panel); border-color: var(--line); }
.card-title { font-size: 13px; font-weight: 600; color: var(--text); }
</style>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { api, type HealthData } from '@/api/client'

const route = useRoute()
const health = ref<HealthData | null>(null)
const healthError = ref('')

const nav = [
  { to: '/incidents', label: '事故列表' },
  { to: '/topology', label: '服务拓扑' },
  { to: '/connectors', label: '连接器' },
  { to: '/notifications', label: '通知记录' }
]
const title = computed(() => (route.meta.title as string) || 'AgentOps')

async function refreshHealth() {
  healthError.value = ''
  try {
    health.value = await api.health()
  } catch (e) {
    healthError.value = e instanceof Error ? e.message : String(e)
  }
}
onMounted(refreshHealth)
</script>

<template>
  <div class="shell">
    <aside class="side">
      <div class="brand">
        <div class="brand-icon">A</div>
        <div>
          <div class="brand-name">AgentOps</div>
          <div class="brand-sub">智能运维诊断系统</div>
        </div>
      </div>
      <nav class="nav">
        <RouterLink v-for="n in nav" :key="n.to" :to="n.to" class="nav-item" active-class="is-active">{{ n.label }}</RouterLink>
      </nav>
      <div class="side-foot">
        <div class="status-line"><span class="dot" :class="health?.agentReachable ? 'ok' : 'err'"></span>引擎 {{ health?.agentReachable ? '可达' : '不可达' }}</div>
        <div class="status-line"><span class="dot" :class="health?.dbConfigured ? 'ok' : 'warn'"></span>MySQL {{ health?.dbConfigured ? '已配置' : '未配置' }}</div>
        <div v-if="healthError" class="status-err">{{ healthError }}</div>
      </div>
    </aside>
    <main class="main">
      <header class="topbar">
        <h1>{{ title }}</h1>
        <el-button size="small" @click="refreshHealth">刷新</el-button>
      </header>
      <section class="content">
        <RouterView />
      </section>
    </main>
  </div>
</template>

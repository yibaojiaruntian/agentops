<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, setUnauthorizedHandler, type HealthData } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import {
  useThemeStore,
  ACCENTS,
  ACCENT_LABELS,
  ACCENT_SWATCHES,
  THEMES,
  THEME_LABELS,
  type AccentName,
  type ThemeMode
} from '@/stores/theme'
import { ROLE_LABELS, type OrgRole } from '@/types/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const theme = useThemeStore()
const health = ref<HealthData | null>(null)
const healthError = ref('')

const nav = computed(() => {
  const items = [
    { to: '/onboarding', label: '开始使用' },
    { to: '/incidents', label: '事故列表' },
    { to: '/topology', label: '服务拓扑' },
    { to: '/service-catalog', label: '服务目录' },
    { to: '/connectors', label: '连接器' },
    { to: '/notifications', label: '通知记录' }
  ]
  if (auth.isAdmin) {
    items.push({ to: '/org', label: '组织与成员' })
  }
  return items
})
const title = computed(() => (route.meta.title as string) || 'AgentOps')
const isPublicPage = computed(() => route.meta.public === true)

const themeOptions = THEMES.map((t) => ({ value: t, label: THEME_LABELS[t] }))
const accentOptions = ACCENTS.map((a) => ({ value: a, label: ACCENT_LABELS[a], swatch: ACCENT_SWATCHES[a] }))

function onThemeChange(next: ThemeMode) {
  theme.setTheme(next)
}

function onAccentChange(next: AccentName) {
  theme.setAccent(next)
}

async function refreshHealth() {
  healthError.value = ''
  try {
    health.value = await api.health()
  } catch (e) {
    healthError.value = e instanceof Error ? e.message : String(e)
  }
}

async function onOrgChange(orgId: number) {
  auth.switchOrg(orgId)
  if (route.name && route.fullPath) {
    await router.replace({ path: route.path, query: route.query, force: true }).catch(() => undefined)
  }
  window.location.reload()
}

async function onLogout() {
  await auth.logout()
  await router.replace('/login')
}

onMounted(() => {
  theme.init()
  setUnauthorizedHandler(() => {
    auth.clear()
    if (route.name !== 'login') {
      router.replace({ path: '/login', query: { redirect: route.fullPath } })
    }
  })
  if (auth.isAuthenticated) {
    auth.fetchMe()
  }
  refreshHealth()
})

watch(() => route.fullPath, () => {
  if (auth.isAuthenticated) refreshHealth()
})
</script>

<template>
  <div v-if="isPublicPage" class="public-shell">
    <RouterView />
  </div>
  <div v-else class="shell">
    <aside class="side">
      <div class="brand">
        <div class="brand-icon">A</div>
        <div>
          <div class="brand-name">AgentOps</div>
          <div class="brand-sub">运维工作台</div>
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
        <div class="topbar-right">
          <div class="theme-switch" role="group" aria-label="页面配色">
            <div class="theme-seg">
              <button
                v-for="opt in themeOptions"
                :key="opt.value"
                type="button"
                :class="{ 'is-on': theme.theme === opt.value }"
                :aria-pressed="theme.theme === opt.value"
                @click="onThemeChange(opt.value)"
              >{{ opt.label }}</button>
            </div>
            <div class="theme-swatches">
              <button
                v-for="opt in accentOptions"
                :key="opt.value"
                type="button"
                class="theme-swatch"
                :class="{ 'is-on': theme.accent === opt.value }"
                :style="{ '--swatch': opt.swatch }"
                :title="'强调色：' + opt.label"
                :aria-label="'强调色：' + opt.label"
                :aria-pressed="theme.accent === opt.value"
                @click="onAccentChange(opt.value)"
              ></button>
            </div>
          </div>
          <el-select
            v-if="auth.orgs.length"
            :model-value="auth.currentOrg?.id"
            size="small"
            class="org-select"
            placeholder="切换组织"
            @change="onOrgChange"
          >
            <el-option v-for="o in auth.orgs" :key="o.id" :label="o.name" :value="o.id" />
          </el-select>
          <el-tag v-if="auth.currentOrg" size="small" effect="plain" class="role-tag">
            {{ ROLE_LABELS[auth.currentOrg.role as OrgRole] || auth.currentOrg.role }}
          </el-tag>
          <span class="user-name">{{ auth.user?.displayName || auth.user?.username || '' }}</span>
          <button type="button" class="btn btn-ghost btn-sm" @click="onLogout">退出</button>
          <button type="button" class="btn btn-ghost btn-sm" @click="refreshHealth">刷新</button>
        </div>
      </header>
      <section class="content">
        <RouterView />
      </section>
    </main>
  </div>
</template>

<style scoped>
.public-shell { min-height: 100vh; }
.topbar-right { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; justify-content: flex-end; }
.org-select { width: 150px; }
.role-tag { margin-right: 2px; }
.user-name { font-size: 12px; color: var(--text-3); max-width: 110px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.theme-swatch { width: 15px; height: 15px; }
@media (max-width: 1100px) {
  .user-name { display: none; }
  .org-select { width: 120px; }
}
</style>

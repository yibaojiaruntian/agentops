import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { api, setAuthSession, type AuthHeaders } from '@/api/client'
import type { AcceptInviteResult, AuthUser, LoginResult, MeResult, OrgRole, OrgView, RegisterPayload } from '@/types/auth'

const TOKEN_KEY = 'agentops.token'
const USER_KEY = 'agentops.user'
const ORGS_KEY = 'agentops.orgs'
const ORG_KEY = 'agentops.currentOrg'

function readJson<T>(key: string, fallback: T): T {
  try {
    const raw = localStorage.getItem(key)
    return raw ? (JSON.parse(raw) as T) : fallback
  } catch {
    return fallback
  }
}

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string>(localStorage.getItem(TOKEN_KEY) || '')
  const user = ref<AuthUser | null>(readJson<AuthUser | null>(USER_KEY, null))
  const orgs = ref<OrgView[]>(readJson<OrgView[]>(ORGS_KEY, []))
  const currentOrg = ref<OrgView | null>(readJson<OrgView | null>(ORG_KEY, null))
  const loaded = ref(false)

  const isAuthenticated = computed(() => !!token.value)
  // 无 currentOrg 时回退 admin：仅用于未登录/测试场景，登录后始终由 currentOrg.role 决定
  const role = computed<OrgRole>(() => currentOrg.value?.role || 'admin')
  const isAdmin = computed(() => role.value === 'admin')
  const canWrite = computed(() => role.value === 'admin' || role.value === 'editor')

  function persist() {
    localStorage.setItem(TOKEN_KEY, token.value)
    localStorage.setItem(USER_KEY, JSON.stringify(user.value))
    localStorage.setItem(ORGS_KEY, JSON.stringify(orgs.value))
    localStorage.setItem(ORG_KEY, JSON.stringify(currentOrg.value))
  }

  function syncHeaders() {
    const headers: AuthHeaders = { token: token.value, orgId: currentOrg.value?.id ?? null }
    setAuthSession(headers)
  }

  function applyLogin(result: LoginResult) {
    token.value = result.token
    user.value = result.user
    orgs.value = result.orgs || []
    currentOrg.value = result.currentOrg || orgs.value[0] || null
    loaded.value = true
    persist()
    syncHeaders()
  }

  function clear() {
    token.value = ''
    user.value = null
    orgs.value = []
    currentOrg.value = null
    loaded.value = false
    localStorage.removeItem(TOKEN_KEY)
    localStorage.removeItem(USER_KEY)
    localStorage.removeItem(ORGS_KEY)
    localStorage.removeItem(ORG_KEY)
    syncHeaders()
  }

  async function login(username: string, password: string): Promise<void> {
    const result = await api.auth.login(username, password)
    applyLogin(result)
  }

  async function register(payload: RegisterPayload): Promise<void> {
    const result = await api.auth.register(payload)
    applyLogin(result)
  }

  /** 接受邀请加入组织并切换当前组织；随后刷新组织列表。 */
  async function acceptInvite(code: string): Promise<AcceptInviteResult> {
    const result = await api.auth.acceptInvite(code)
    await fetchMe()
    if (result.orgId) {
      switchOrg(result.orgId)
    }
    return result
  }

  async function logout(): Promise<void> {
    try {
      if (token.value) await api.auth.logout()
    } catch {
      // 网络失败也要清本地会话
    }
    clear()
  }

  async function fetchMe(): Promise<boolean> {
    if (!token.value) return false
    syncHeaders()
    try {
      const me: MeResult = await api.auth.me()
      user.value = me.user
      orgs.value = me.orgs || []
      const saved = currentOrg.value
      currentOrg.value = me.orgs.find((o) => o.id === saved?.id) || me.currentOrg || me.orgs[0] || null
      loaded.value = true
      persist()
      syncHeaders()
      return true
    } catch {
      clear()
      return false
    }
  }

  function switchOrg(orgId: number) {
    const target = orgs.value.find((o) => o.id === orgId)
    if (!target) return
    currentOrg.value = target
    persist()
    syncHeaders()
  }

  // 初始化时把已保存的 token 注入请求头
  syncHeaders()

  return {
    token, user, orgs, currentOrg, loaded,
    isAuthenticated, role, isAdmin, canWrite,
    login, register, acceptInvite, logout, fetchMe, switchOrg, clear, applyLogin
  }
})

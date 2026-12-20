import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus from 'element-plus'
import LoginPage from '@/pages/LoginPage.vue'
import OrgMembersPage from '@/pages/OrgMembersPage.vue'
import { api, setAuthSession, setUnauthorizedHandler } from '@/api/client'
import { useAuthStore } from '@/stores/auth'

function envelope(data: unknown) {
  return { ok: true, status: 200, json: async () => ({ code: 0, message: 'ok', data }) }
}

const LOGIN_RESULT = {
  token: 'tok-1',
  user: { id: 1, username: 'alice', displayName: 'Alice' },
  orgs: [{ id: 1, name: '默认组织', slug: 'default', role: 'admin' as const, owner: true }],
  currentOrg: { id: 1, name: '默认组织', slug: 'default', role: 'admin' as const, owner: true }
}

beforeEach(() => {
  setActivePinia(createPinia())
  localStorage.clear()
  setAuthSession({ token: '', orgId: null })
  setUnauthorizedHandler(null)
  vi.stubGlobal('fetch', vi.fn())
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('auth store', () => {
  it('登录保存 token 与当前组织，并注入请求头', async () => {
    const fn = vi.fn(async (url: string, init?: RequestInit) => {
      if (url === '/api/auth/login') return envelope(LOGIN_RESULT)
      return envelope({})
    })
    vi.stubGlobal('fetch', fn)
    const auth = useAuthStore()
    await auth.login('alice', 'password123')
    expect(auth.isAuthenticated).toBe(true)
    expect(auth.isAdmin).toBe(true)
    expect(auth.currentOrg?.id).toBe(1)
    // 再调用任意 api 应携带 Authorization 与 X-Org-Id
    await api.auth.me()
    const lastInit = fn.mock.calls[fn.mock.calls.length - 1]![1] as RequestInit
    const headers = lastInit.headers as Record<string, string>
    expect(headers['Authorization']).toBe('Bearer tok-1')
    expect(headers['X-Org-Id']).toBe('1')
  })

  it('登出清理本地会话', async () => {
    const fn = vi.fn(async () => envelope(LOGIN_RESULT))
    vi.stubGlobal('fetch', fn)
    const auth = useAuthStore()
    await auth.login('alice', 'password123')
    fn.mockImplementationOnce(async () => envelope({ ok: true }))
    await auth.logout()
    expect(auth.isAuthenticated).toBe(false)
    expect(localStorage.getItem('agentops.token')).toBeNull()
  })

  it('角色决定写权限', () => {
    const auth = useAuthStore()
    auth.applyLogin({ ...LOGIN_RESULT, currentOrg: { ...LOGIN_RESULT.currentOrg, role: 'viewer' } })
    expect(auth.canWrite).toBe(false)
    expect(auth.isAdmin).toBe(false)
    auth.applyLogin({ ...LOGIN_RESULT, currentOrg: { ...LOGIN_RESULT.currentOrg, role: 'editor' } })
    expect(auth.canWrite).toBe(true)
    expect(auth.isAdmin).toBe(false)
  })
})

describe('LoginPage 登录注册页', () => {
  it('默认展示登录表单并可切换到注册', async () => {
    const wrapper = mount(LoginPage, { global: { plugins: [createPinia(), ElementPlus] } })
    expect(wrapper.text()).toContain('欢迎回来')
    expect(wrapper.text()).toContain('登录工作台')
    const registerTab = wrapper.findAll('.mode-tab').find((b) => b.text() === '注册')
    await registerTab!.trigger('click')
    expect(wrapper.text()).toContain('创建账号')
    expect(wrapper.text()).toContain('注册并进入工作台')
  })

  it('登录失败展示错误信息', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => ({
      ok: false,
      status: 401,
      json: async () => ({ code: 40101, message: '用户名或密码错误', data: null })
    })))
    const wrapper = mount(LoginPage, { global: { plugins: [createPinia(), ElementPlus] } })
    await wrapper.find('input').setValue('alice')
    const inputs = wrapper.findAll('input')
    await inputs[1]!.setValue('badpass')
    await wrapper.find('.submit-btn').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('用户名或密码错误')
  })
})

describe('OrgMembersPage 组织成员页', () => {
  it('admin 渲染成员列表与添加表单', async () => {
    const pinia = createPinia()
    setActivePinia(pinia)
    const auth = useAuthStore()
    auth.applyLogin(LOGIN_RESULT)
    vi.stubGlobal('fetch', vi.fn(async (url: string) => {
      if (url.includes('/api/orgs/1/members')) {
        return envelope([
          { userId: 1, username: 'alice', displayName: 'Alice', role: 'admin', joinedAt: '2026-12-20 10:00:00' },
          { userId: 2, username: 'bob', displayName: 'Bob', role: 'editor', joinedAt: '2026-12-20 10:05:00' }
        ])
      }
      return envelope([])
    }))
    const wrapper = mount(OrgMembersPage, { global: { plugins: [pinia, ElementPlus] } })
    await flushPromises()
    expect(wrapper.text()).toContain('组织与成员')
    expect(wrapper.text()).toContain('alice')
    expect(wrapper.text()).toContain('bob')
    expect(wrapper.text()).toContain('添加')
  })
})

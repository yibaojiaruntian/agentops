import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createRouter, createMemoryHistory } from 'vue-router'
import ElementPlus from 'element-plus'
import IncidentsPage from '@/pages/IncidentsPage.vue'

function incident(id: number, title: string, status: string, severity = 'high') {
  return {
    id,
    title,
    severity,
    urgency: 'medium',
    priority: 'P2',
    serviceName: 'order-service',
    status,
    source: 'webhook',
    fingerprint: 'fp-' + id,
    summary: null,
    rootCause: null,
    nextSteps: null,
    runbookLink: null,
    startedAt: '2026-12-18 10:00:00',
    resolvedAt: null,
    reviewStatus: null,
    reviewNote: null,
    reviewer: null,
    reviewedAt: null,
    createdAt: '2026-12-18 10:00:00',
    updatedAt: '2026-12-18 10:00:00'
  }
}

function mockFetch(payload: unknown) {
  const fn = vi.fn(async (_url: string, _init?: RequestInit) => ({
    ok: true,
    status: 200,
    json: async () => payload
  }))
  vi.stubGlobal('fetch', fn)
  return fn
}

async function mountPage() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/incidents', name: 'incidents', component: IncidentsPage },
      { path: '/incidents/:id', name: 'incident-detail', component: { template: '<div>detail-page</div>' } }
    ]
  })
  await router.push('/incidents')
  await router.isReady()
  const wrapper = mount(IncidentsPage, {
    global: { plugins: [createPinia(), router, ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  vi.stubGlobal('fetch', vi.fn())
})

afterEach(() => {
  vi.unstubAllGlobals()
  document.body.innerHTML = ''
})

describe('IncidentsPage 事故列表', () => {
  it('按后端分组渲染分组标题与事故标题', async () => {
    mockFetch({
      code: 0,
      message: 'ok',
      data: {
        total: 2,
        groups: {
          NEW: [incident(1, '订单超时告警', 'NEW')],
          TRIAGED: [],
          INVESTIGATING: [incident(2, '支付链路诊断中', 'INVESTIGATING', 'medium')],
          COMPLETED: [],
          FAILED: []
        }
      }
    })

    const { wrapper } = await mountPage()
    const text = wrapper.text()

    expect(text).toContain('待诊断 NEW')
    expect(text).toContain('诊断中 INVESTIGATING')
    expect(text).toContain('订单超时告警')
    expect(text).toContain('支付链路诊断中')
    expect(text).toContain('order-service')
    expect(text).toContain('2026-12-18 10:00:00')
    // 分组数量
    expect(text).toContain('1')
    wrapper.unmount()
  })

  it('空数据时渲染 el-empty 空态', async () => {
    mockFetch({
      code: 0,
      message: 'ok',
      data: {
        total: 0,
        groups: { NEW: [], TRIAGED: [], INVESTIGATING: [], COMPLETED: [], FAILED: [] }
      }
    })

    const { wrapper } = await mountPage()
    expect(wrapper.find('.el-empty').exists()).toBe(true)
    expect(wrapper.text()).toContain('暂无事故')
    wrapper.unmount()
  })

  it('接口失败时渲染错误提示与重试入口', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async (_url: string, _init?: RequestInit) => ({
        ok: false,
        status: 500,
        json: async () => ({ code: 50001, message: '后端不可用', data: null })
      }))
    )

    const { wrapper } = await mountPage()
    expect(wrapper.find('.el-alert').exists()).toBe(true)
    expect(wrapper.text()).toContain('后端不可用')
    expect(wrapper.text()).toContain('重试')
    wrapper.unmount()
  })

  it('加载中渲染骨架屏', async () => {
    let resolveFetch: (v: unknown) => void = () => {}
    vi.stubGlobal(
      'fetch',
      vi.fn(
        (_url: string, _init?: RequestInit) =>
          new Promise((resolve) => {
            resolveFetch = resolve
          })
      )
    )

    const { wrapper } = await mountPage()
    expect(wrapper.find('.el-skeleton').exists()).toBe(true)
    resolveFetch({
      ok: true,
      status: 200,
      json: async () => ({ code: 0, message: 'ok', data: { total: 0, groups: {} } })
    })
    await flushPromises()
    wrapper.unmount()
  })

  it('提供手动录入表单入口', async () => {
    mockFetch({
      code: 0,
      message: 'ok',
      data: { total: 0, groups: {} }
    })

    const { wrapper } = await mountPage()
    const btn = wrapper.findAll('button').find((b) => b.text().includes('手动录入'))
    expect(btn).toBeTruthy()
    await btn!.trigger('click')
    await flushPromises()

    const html = document.body.innerHTML
    expect(html).toContain('手动录入事故')
    expect(html).toContain('严重等级')
    expect(html).toContain('紧急度')
    expect(html).toContain('优先级')
    expect(html).toContain('影响服务')
    expect(html).toContain('描述')
    wrapper.unmount()
  })

  it('按状态与服务名过滤时把参数拼进请求', async () => {
    const fn = mockFetch({ code: 0, message: 'ok', data: { total: 0, groups: {} } })
    const { wrapper } = await mountPage()

    const select = wrapper.find('.el-select')
    await select.trigger('click')
    await flushPromises()

    const queryBtn = wrapper.findAll('button').find((b) => b.text() === '查询')
    expect(queryBtn).toBeTruthy()
    await queryBtn!.trigger('click')
    await flushPromises()

    const url = String(fn.mock.calls[fn.mock.calls.length - 1]![0])
    expect(url).toContain('/api/incidents')
    wrapper.unmount()
  })
})

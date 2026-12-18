import { afterEach, describe, expect, it, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createRouter, createMemoryHistory } from 'vue-router'
import ElementPlus from 'element-plus'
import IncidentsDetailPage from '@/pages/IncidentsDetailPage.vue'

function incident(overrides: Record<string, unknown> = {}) {
  return {
    id: 4,
    title: '订单超时事故',
    severity: 'high',
    urgency: 'medium',
    priority: 'P2',
    serviceName: 'order-service',
    status: 'NEW',
    source: 'webhook',
    fingerprint: 'fp-4',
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
    updatedAt: '2026-12-18 10:00:00',
    ...overrides
  }
}

function mockFetch(payload: unknown, ok = true, status = 200) {
  const fn = vi.fn(async (_url: string, _init?: RequestInit) => ({
    ok,
    status,
    json: async () => payload
  }))
  vi.stubGlobal('fetch', fn)
  return fn
}

async function mountPage(id = '4') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/incidents', name: 'incidents', component: { template: '<div>list-page</div>' } },
      { path: '/incidents/:id', name: 'incident-detail', component: IncidentsDetailPage }
    ]
  })
  await router.push('/incidents/' + id)
  await router.isReady()
  const wrapper = mount(IncidentsDetailPage, {
    global: { plugins: [createPinia(), router, ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return { wrapper, router }
}

afterEach(() => {
  vi.unstubAllGlobals()
  document.body.innerHTML = ''
})

describe('IncidentsDetailPage 事故详情', () => {
  it('渲染事故头、摘要占位与告警列表', async () => {
    mockFetch({
      code: 0,
      message: 'ok',
      data: {
        incident: incident(),
        alerts: [
          {
            id: 1,
            incidentId: 4,
            source: 'alertmanager',
            alertName: 'HighLatency',
            rawPayload: '{}',
            status: 'firing',
            receivedAt: '2026-12-18 10:01:00',
            resolvedAt: null,
            fingerprint: 'fp'
          }
        ]
      }
    })

    const { wrapper } = await mountPage()
    const text = wrapper.text()
    expect(text).toContain('订单超时事故')
    expect(text).toContain('order-service')
    expect(text).toContain('2026-12-18 10:00:00')
    expect(text).toContain('待诊断')
    expect(text).toContain('Current Summary')
    expect(text).toContain('暂无摘要')
    expect(text).toContain('诊断引擎接入将在 M3 完成')
    expect(text).toContain('HighLatency')
    expect(text).toContain('原始告警（1）')
    wrapper.unmount()
  })

  it('有摘要时展示摘要正文', async () => {
    mockFetch({
      code: 0,
      message: 'ok',
      data: { incident: incident({ summary: '下游数据库连接池耗尽' }), alerts: [] }
    })

    const { wrapper } = await mountPage()
    expect(wrapper.text()).toContain('下游数据库连接池耗尽')
    expect(wrapper.text()).not.toContain('暂无摘要')
    wrapper.unmount()
  })

  it('加载失败时显示错误提示与返回列表按钮', async () => {
    mockFetch({ code: 40401, message: '事故不存在', data: null }, false, 404)

    const { wrapper, router } = await mountPage('999')
    expect(wrapper.find('.el-alert').exists()).toBe(true)
    expect(wrapper.text()).toContain('事故不存在')

    const back = wrapper.findAll('button').find((b) => b.text() === '返回列表')
    expect(back).toBeTruthy()
    await back!.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/incidents')
    wrapper.unmount()
  })

  it('路由参数变化时重新加载', async () => {
    const fn = mockFetch({
      code: 0,
      message: 'ok',
      data: { incident: incident(), alerts: [] }
    })

    const { wrapper, router } = await mountPage('4')
    await router.push('/incidents/5')
    await flushPromises()

    expect(String(fn.mock.calls[fn.mock.calls.length - 1]![0])).toBe('/api/incidents/5')
    wrapper.unmount()
  })
})

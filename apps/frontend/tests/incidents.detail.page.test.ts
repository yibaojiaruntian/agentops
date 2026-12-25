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

/**
 * 按路径分派的 fetch mock：详情接口返回事故，其余取证接口返回各自的空结构。
 * 这样详情页的四个取证请求不会污染事故详情的断言。
 */
function mockFetch(detailPayload: unknown, ok = true, status = 200) {
  const fn = vi.fn(async (url: string) => {
    const path = String(url)
    let data: unknown = null
    if (path.endsWith('/report')) {
      data = null
    } else if (path.endsWith('/evidence')) {
      data = []
    } else if (path.endsWith('/topology')) {
      data = { available: false, root: null, nodes: [], edges: [], error: '尚未配置服务拓扑' }
    } else if (path.endsWith('/funnel')) {
      data = {
        stages: { raw: 0, stripped: 0, candidate: 0, candidateServices: 0, pending: 0 },
        items: [],
        conserved: true
      }
    } else if (path.endsWith('/steps')) {
      data = []
    } else {
      data = detailPayload
    }
    return {
      ok,
      status,
      json: async () => (path.endsWith('/report') || path.endsWith('/evidence')
        || path.endsWith('/topology') || path.endsWith('/funnel') || path.endsWith('/steps')
        ? { code: 0, message: 'ok', data }
        : detailPayload)
    }
  })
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
    expect(text).toContain('当前摘要')
    expect(text).toContain('暂无摘要')
    expect(text).toContain('调查步骤时间线')
    expect(text).toContain('该事故尚无调查步骤；完成诊断或导入历史样本后，这里将逐步回放工具调用过程。')
    expect(text).toContain('人工复核')
    expect(text).not.toContain('诊断引擎接入将在 M3 完成')
    expect(text).toContain('HighLatency')
    expect(text).toContain('原始告警（1）')
    wrapper.unmount()
  })

  it('头部卡集中等级、状态、来源、服务与开始时间', async () => {
    mockFetch({ code: 0, message: 'ok', data: { incident: incident(), alerts: [] } })

    const { wrapper } = await mountPage()
    const head = wrapper.find('[data-testid="incident-head"]')
    expect(head.exists()).toBe(true)
    const text = head.text()
    expect(text).toContain('高')
    expect(text).toContain('待诊断')
    expect(text).toContain('Webhook')
    expect(text).toContain('order-service')
    expect(text).toContain('2026-12-18 10:00:00')
    wrapper.unmount()
  })

  it('两栏结构：左栏含拓扑与证据账本，右栏摘要先于诊断结论', async () => {
    mockFetch({ code: 0, message: 'ok', data: { incident: incident(), alerts: [] } })

    const { wrapper } = await mountPage()
    const cols = wrapper.findAll('.detail-grid > .col')
    expect(cols.length).toBe(2)

    const left = cols[0]!.text()
    expect(left).toContain('服务拓扑')
    expect(left).toContain('证据账本')

    const right = cols[1]!.text()
    expect(right).toContain('当前摘要')
    expect(right).toContain('诊断结论')
    // 摘要必须出现在结论之前
    expect(right.indexOf('当前摘要')).toBeLessThan(right.indexOf('诊断结论'))
    wrapper.unmount()
  })

  it('渲染取证面板：拓扑、漏斗、证据账本', async () => {
    mockFetch({
      code: 0,
      message: 'ok',
      data: { incident: incident(), alerts: [] }
    })

    const { wrapper } = await mountPage()
    const text = wrapper.text()
    expect(text).toContain('服务拓扑')
    expect(text).toContain('告警漏斗')
    expect(text).toContain('证据账本')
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

    const detailCalls = fn.mock.calls
      .map((c) => String(c[0]))
      .filter((u) => u === '/api/incidents/5')
    expect(detailCalls.length).toBeGreaterThan(0)
    wrapper.unmount()
  })

  it('症状事故显示事故组、隐藏诊断按钮并可跳转根因事故', async () => {
    mockFetch({
      code: 0,
      message: 'ok',
      data: {
        incident: incident({ id: 12, incidentGroup: 'GRP-10', parentIncidentId: 10 }),
        alerts: []
      }
    })

    const { wrapper, router } = await mountPage('12')
    const head = wrapper.find('[data-testid="incident-head"]')
    expect(head.text()).toContain('症状事故')
    expect(head.text()).toContain('事故组 GRP-10')
    expect(wrapper.text()).toContain('诊断只在根因事故 #10 执行')
    const diagnose = wrapper.findAll('button').find((b) => b.text().includes('开始诊断'))
    expect(diagnose).toBeFalsy()

    const gotoRoot = wrapper.find('[data-testid="goto-root-10"]')
    expect(gotoRoot.exists()).toBe(true)
    await gotoRoot.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/incidents/10')
    wrapper.unmount()
  })

  it('根因事故显示根因标记并保留开始诊断按钮', async () => {
    mockFetch({
      code: 0,
      message: 'ok',
      data: {
        incident: incident({ id: 10, incidentGroup: 'GRP-10', parentIncidentId: null }),
        alerts: []
      }
    })

    const { wrapper } = await mountPage('10')
    const head = wrapper.find('[data-testid="incident-head"]')
    expect(head.text()).toContain('根因事故')
    expect(head.text()).toContain('事故组 GRP-10')
    const diagnose = wrapper.findAll('button').find((b) => b.text().includes('开始诊断'))
    expect(diagnose).toBeTruthy()
    wrapper.unmount()
  })
})

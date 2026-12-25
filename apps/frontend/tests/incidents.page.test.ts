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
    expect(wrapper.find('[role="alert"]').exists()).toBe(true)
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

  it('顶部统计带的数量与分组一致', async () => {
    mockFetch({
      code: 0,
      message: 'ok',
      data: {
        total: 3,
        groups: {
          NEW: [incident(1, '订单超时告警', 'NEW'), incident(2, '网关延迟', 'NEW')],
          TRIAGED: [],
          INVESTIGATING: [incident(3, '支付诊断中', 'INVESTIGATING', 'medium')],
          COMPLETED: [],
          FAILED: []
        }
      }
    })

    const { wrapper } = await mountPage()
    const stats = wrapper.find('[data-testid="queue-stats"]')
    expect(stats.exists()).toBe(true)
    const values = stats.findAll('.stat .v').map((v) => v.text())
    // 待诊断 2、诊断中 1、已完成 0、今日新增 0（样本日期不在今天）、事故总数 3
    expect(values[0]).toBe('2')
    expect(values[1]).toBe('1')
    expect(values[2]).toBe('0')
    expect(values[4]).toBe('3')
    wrapper.unmount()
  })

  it('行卡带严重级别条，诊断中的行显示轮次进度', async () => {
    mockFetch({
      code: 0,
      message: 'ok',
      data: {
        total: 2,
        groups: {
          NEW: [incident(1, '订单超时告警', 'NEW', 'high')],
          TRIAGED: [],
          INVESTIGATING: [incident(2, '支付链路诊断中', 'INVESTIGATING', 'medium')],
          COMPLETED: [],
          FAILED: []
        }
      }
    })

    const { wrapper } = await mountPage()
    expect(wrapper.find('.row-card.high').exists()).toBe(true)
    expect(wrapper.find('.row-card.med').exists()).toBe(true)
    // 只有诊断中的那一行有轮次进度
    const progress = wrapper.findAll('.progress')
    expect(progress.length).toBe(1)
    expect(progress[0]!.findAll('i').length).toBe(5)
    wrapper.unmount()
  })

  it('行卡可用键盘进入详情', async () => {
    mockFetch({
      code: 0,
      message: 'ok',
      data: {
        total: 1,
        groups: { NEW: [incident(7, '键盘可达', 'NEW')], TRIAGED: [], INVESTIGATING: [], COMPLETED: [], FAILED: [] }
      }
    })

    const { wrapper, router } = await mountPage()
    const row = wrapper.find('.row-card')
    expect(row.attributes('role')).toBe(undefined)
    await row.trigger('keydown', { key: 'Enter' })
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/incidents/7')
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

    const investigating = wrapper.findAll('.seg-item').find((b) => b.text() === '诊断中')
    expect(investigating).toBeTruthy()
    await investigating!.trigger('click')
    await flushPromises()

    const input = wrapper.find('.search input')
    await input.setValue('order-service')
    const queryBtn = wrapper.findAll('button').find((b) => b.text() === '查询')
    expect(queryBtn).toBeTruthy()
    await queryBtn!.trigger('click')
    await flushPromises()

    const url = String(fn.mock.calls[fn.mock.calls.length - 1]![0])
    expect(url).toContain('/api/incidents')
    expect(url).toContain('status=INVESTIGATING')
    expect(url).toContain('service=order-service')
    wrapper.unmount()
  })

  it('列表行区分根因、症状与未成组事故', async () => {
    const root = { ...incident(10, '根因事故', 'NEW'), incidentGroup: 'GRP-10', parentIncidentId: null }
    const symptom = { ...incident(11, '症状事故', 'NEW'), incidentGroup: 'GRP-10', parentIncidentId: 10 }
    const solo = { ...incident(12, '独立事故', 'NEW'), incidentGroup: null, parentIncidentId: null }
    mockFetch({
      code: 0,
      message: 'ok',
      data: { total: 3, groups: { NEW: [root, symptom, solo], TRIAGED: [], INVESTIGATING: [], COMPLETED: [], FAILED: [] } }
    })

    const { wrapper } = await mountPage()
    expect(wrapper.find('[data-incident-id="10"] .group-tag.root').text()).toBe('根因')
    expect(wrapper.find('[data-incident-id="11"] .group-tag.symptom').text()).toBe('症状')
    expect(wrapper.find('[data-incident-id="12"] .group-tag').exists()).toBe(false)
    wrapper.unmount()
  })
})

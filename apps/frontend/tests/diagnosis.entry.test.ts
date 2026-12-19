import { afterEach, describe, expect, it, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createRouter, createMemoryHistory } from 'vue-router'
import ElementPlus from 'element-plus'
import IncidentsDetailPage from '@/pages/IncidentsDetailPage.vue'

function incident(status: string) {
  return {
    id: 4,
    title: '订单超时事故',
    severity: 'high',
    urgency: 'medium',
    priority: 'P2',
    serviceName: 'order-service',
    status,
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
    updatedAt: '2026-12-18 10:00:00'
  }
}

function task(status: string, error: string | null = null) {
  return {
    id: 11,
    incidentId: 4,
    method: 'AGENT',
    status,
    externalRef: status === 'RUNNING' ? 'trace-1' : null,
    error,
    createdAt: '2026-12-19 20:00:00',
    updatedAt: '2026-12-19 20:00:00'
  }
}

interface FetchOptions {
  detail: () => { incident: Record<string, unknown>; alerts?: unknown[] }
  diagnose?: (body: string) => { code: number; message: string; data: unknown }
}

function mockFetch(options: FetchOptions) {
  const fn = vi.fn(async (url: string, init?: RequestInit) => {
    const path = String(url)
    if (path.endsWith('/diagnoses') && init?.method === 'POST') {
      const body = typeof init.body === 'string' ? init.body : ''
      const envelope = options.diagnose
        ? options.diagnose(body)
        : { code: 0, message: 'ok', data: task('RUNNING') }
      return { ok: true, status: 200, json: async () => envelope }
    }
    let data: unknown
    if (path.endsWith('/report')) data = null
    else if (path.endsWith('/evidence')) data = []
    else if (path.endsWith('/topology')) {
      data = { available: false, sampleDir: null, root: null, nodes: [], edges: [], error: '未找到样本' }
    } else if (path.endsWith('/funnel')) {
      data = {
        stages: { raw: 0, stripped: 0, candidate: 0, candidateServices: 0, pending: 0 },
        items: [],
        conserved: true
      }
    } else if (path.endsWith('/steps')) data = []
    else {
      const payload = options.detail()
      data = { incident: payload.incident, alerts: payload.alerts ?? [] }
    }
    return { ok: true, status: 200, json: async () => ({ code: 0, message: 'ok', data }) }
  })
  vi.stubGlobal('fetch', fn)
  return fn
}

async function mountPage() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/incidents', name: 'incidents', component: { template: '<div>list-page</div>' } },
      { path: '/incidents/:id', name: 'incident-detail', component: IncidentsDetailPage }
    ]
  })
  await router.push('/incidents/4')
  await router.isReady()
  const wrapper = mount(IncidentsDetailPage, {
    global: { plugins: [createPinia(), router, ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return wrapper
}

function buttonTexts(wrapper: ReturnType<typeof mount>) {
  return wrapper.findAll('button').map((b) => b.text().trim())
}

afterEach(() => {
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
  document.body.innerHTML = ''
})

describe('事故详情页诊断入口', () => {
  it('NEW / TRIAGED 状态展示「开始诊断」按钮', async () => {
    for (const status of ['NEW', 'TRIAGED']) {
      mockFetch({ detail: () => ({ incident: incident(status) }) })
      const wrapper = await mountPage()
      expect(buttonTexts(wrapper)).toContain('开始诊断')
      wrapper.unmount()
    }
  })

  it('INVESTIGATING 状态展示禁用的「诊断中…」与进度提示，不展示「开始诊断」', async () => {
    mockFetch({ detail: () => ({ incident: incident('INVESTIGATING') }) })
    const wrapper = await mountPage()

    expect(buttonTexts(wrapper)).not.toContain('开始诊断')
    const busy = wrapper.findAll('button').find((b) => b.text().trim() === '诊断中…')
    expect(busy).toBeTruthy()
    expect(busy!.attributes('disabled')).toBeDefined()
    expect(wrapper.text()).toContain('诊断进行中：Agent 正在调用工具取证')

    wrapper.unmount()
  })

  it('COMPLETED / FAILED 终态不提供重复诊断入口', async () => {
    for (const status of ['COMPLETED', 'FAILED']) {
      mockFetch({ detail: () => ({ incident: incident(status) }) })
      const wrapper = await mountPage()
      expect(buttonTexts(wrapper)).not.toContain('开始诊断')
      expect(buttonTexts(wrapper)).not.toContain('诊断中…')
      wrapper.unmount()
    }
  })

  it('点击「开始诊断」提交 agent 任务并进入诊断中状态', async () => {
    let current = 'NEW'
    const fn = mockFetch({
      detail: () => ({ incident: incident(current) }),
      diagnose: () => {
        current = 'INVESTIGATING'
        return { code: 0, message: 'ok', data: task('RUNNING') }
      }
    })
    const wrapper = await mountPage()

    const btn = wrapper.findAll('button').find((b) => b.text().trim() === '开始诊断')
    expect(btn).toBeTruthy()
    await btn!.trigger('click')
    await flushPromises()

    const postCall = fn.mock.calls.find(
      (c) => String(c[0]) === '/api/incidents/4/diagnoses' && (c[1] as RequestInit | undefined)?.method === 'POST'
    )
    expect(postCall).toBeTruthy()
    expect(String((postCall![1] as RequestInit).body)).toContain('"method":"agent"')
    expect(wrapper.text()).toContain('诊断中…')
    expect(wrapper.text()).toContain('诊断进行中：Agent 正在调用工具取证')
    expect(buttonTexts(wrapper)).not.toContain('开始诊断')

    wrapper.unmount()
  })

  it('任务 FAILED（Python 不可达）展示失败原因且不进入诊断中', async () => {
    let current = 'NEW'
    mockFetch({
      detail: () => ({ incident: incident(current) }),
      diagnose: () => {
        current = 'FAILED'
        return { code: 0, message: 'ok', data: task('FAILED', 'Python 诊断引擎不可达: Connection refused') }
      }
    })
    const wrapper = await mountPage()

    const btn = wrapper.findAll('button').find((b) => b.text().trim() === '开始诊断')
    await btn!.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('诊断提交失败')
    expect(wrapper.text()).toContain('Python 诊断引擎不可达: Connection refused')
    expect(wrapper.text()).not.toContain('诊断中…')
    expect(wrapper.text()).not.toContain('诊断进行中：Agent')
    expect(buttonTexts(wrapper)).not.toContain('开始诊断')

    wrapper.unmount()
  })

  it('接口报错时展示后端消息且不进入诊断中', async () => {
    mockFetch({
      detail: () => ({ incident: incident('NEW') }),
      diagnose: () => ({ code: 40001, message: '事故处于终态，不能提交诊断: COMPLETED', data: null })
    })
    const wrapper = await mountPage()

    const btn = wrapper.findAll('button').find((b) => b.text().trim() === '开始诊断')
    await btn!.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('诊断提交失败')
    expect(wrapper.text()).toContain('事故处于终态，不能提交诊断: COMPLETED')
    expect(wrapper.text()).not.toContain('诊断进行中：Agent')

    wrapper.unmount()
  })

  it('诊断中轮询到终态后展示完成状态并停止轮询', async () => {
    let current = 'INVESTIGATING'
    const timerSpy = vi.spyOn(globalThis, 'setTimeout')
    mockFetch({ detail: () => ({ incident: incident(current) }) })
    const wrapper = await mountPage()

    const pollCalls = timerSpy.mock.calls.filter((c) => c[1] === 3000)
    expect(pollCalls.length).toBe(1)

    current = 'COMPLETED'
    ;(pollCalls[0]![0] as () => void)()
    await flushPromises()
    await flushPromises()

    expect(wrapper.text()).toContain('已完成')
    expect(wrapper.text()).not.toContain('诊断进行中：Agent')
    const afterCalls = timerSpy.mock.calls.filter((c) => c[1] === 3000)
    expect(afterCalls.length).toBe(1)

    wrapper.unmount()
  })
})

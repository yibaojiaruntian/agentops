import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import ConnectorsPage from '@/pages/ConnectorsPage.vue'
import type { Connector } from '@/types/connector'

function connector(over: Partial<Connector> = {}): Connector {
  return {
    id: 1,
    name: 'Prometheus',
    category: 'Monitoring',
    provider: 'prometheus',
    status: 'disconnected',
    description: '指标查询与告警规则',
    adapterType: 'PrometheusAdapter',
    capabilities: ['metrics', 'alerts'],
    config: '{"url":"http://localhost:9090"}',
    createdAt: '2026-12-18 10:00:00',
    updatedAt: '2026-12-18 10:00:00',
    ...over
  }
}

const FIXTURES: Connector[] = [
  connector({ id: 1, name: 'Prometheus', category: 'Monitoring', status: 'disconnected' }),
  connector({ id: 2, name: 'Loki', category: 'Log', status: 'connected' }),
  connector({ id: 3, name: 'Alertmanager', category: 'Incident', status: 'mock' }),
  connector({ id: 4, name: 'Kubernetes', category: 'Orchestration', status: 'disconnected' }),
  connector({ id: 5, name: 'GitHub', category: 'Code', status: 'mock' }),
  connector({ id: 6, name: '飞书 Webhook', category: 'Communication', status: 'connected' }),
  connector({ id: 7, name: 'Grafana', category: 'Monitoring', status: 'disconnected' })
]

interface MockRoutes {
  list?: unknown
  connect?: (id: number) => unknown
  disconnect?: (id: number) => unknown
}

function mockFetch(routes: MockRoutes) {
  const fn = vi.fn(async (url: string) => {
    const m = url.match(/\/api\/connectors\/(\d+)\/(connect|disconnect)$/)
    if (m) {
      const id = Number(m[1])
      const payload = m[2] === 'connect' ? routes.connect?.(id) : routes.disconnect?.(id)
      return {
        ok: true,
        status: 200,
        json: async () => payload ?? { code: 0, message: 'ok', data: null }
      }
    }
    return { ok: true, status: 200, json: async () => routes.list ?? { code: 0, message: 'ok', data: [] } }
  })
  vi.stubGlobal('fetch', fn)
  return fn
}

async function mountPage() {
  const wrapper = mount(ConnectorsPage, {
    global: { plugins: [createPinia(), ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.stubGlobal('fetch', vi.fn())
})

afterEach(() => {
  vi.unstubAllGlobals()
  document.body.innerHTML = ''
})

describe('ConnectorsPage 连接器管理页', () => {
  it('渲染 7 张连接器卡片，含名称、类别与状态徽章', async () => {
    mockFetch({ list: { code: 0, message: 'ok', data: FIXTURES } })
    const wrapper = await mountPage()

    const cards = wrapper.findAll('.connector-card')
    expect(cards).toHaveLength(7)

    const text = wrapper.text()
    expect(text).toContain('Prometheus')
    expect(text).toContain('Loki')
    expect(text).toContain('Alertmanager')
    expect(text).toContain('Kubernetes')
    expect(text).toContain('GitHub')
    expect(text).toContain('飞书 Webhook')
    expect(text).toContain('Grafana')

    // 类别中文标签
    expect(text).toContain('监控')
    expect(text).toContain('日志')
    expect(text).toContain('事故')
    expect(text).toContain('编排')
    expect(text).toContain('代码')
    expect(text).toContain('通知')

    // 状态徽章
    expect(text).toContain('已连接')
    expect(text).toContain('Mock')
    expect(text).toContain('未连接')

    // 能力小标签与提供方
    expect(text).toContain('metrics')
    expect(text).toContain('alerts')
    expect(text).toContain('prometheus')

    wrapper.unmount()
  })

  it('每个卡片提供连接、断开、配置三个操作按钮', async () => {
    mockFetch({ list: { code: 0, message: 'ok', data: FIXTURES } })
    const wrapper = await mountPage()

    const buttons = wrapper.findAll('button').map((b) => b.text())
    expect(buttons.filter((t) => t === '连接')).toHaveLength(7)
    expect(buttons.filter((t) => t === '断开')).toHaveLength(7)
    expect(buttons.filter((t) => t === '配置')).toHaveLength(7)

    wrapper.unmount()
  })

  it('空数据时渲染 el-empty 空态', async () => {
    mockFetch({ list: { code: 0, message: 'ok', data: [] } })
    const wrapper = await mountPage()

    expect(wrapper.find('.el-empty').exists()).toBe(true)
    expect(wrapper.text()).toContain('暂无连接器')

    wrapper.unmount()
  })

  it('加载失败时渲染 el-alert 错误态与重试入口', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => ({
        ok: true,
        status: 200,
        json: async () => ({ code: 50001, message: '连接器加载失败', data: null })
      }))
    )
    const wrapper = await mountPage()

    expect(wrapper.find('.el-alert').exists()).toBe(true)
    expect(wrapper.text()).toContain('连接器加载失败')
    expect(wrapper.text()).toContain('重试')

    wrapper.unmount()
  })

  it('加载中渲染骨架屏', async () => {
    let resolveFetch: (v: unknown) => void = () => {}
    vi.stubGlobal(
      'fetch',
      vi.fn(
        () =>
          new Promise((resolve) => {
            resolveFetch = resolve
          })
      )
    )
    const wrapper = mount(ConnectorsPage, {
      global: { plugins: [createPinia(), ElementPlus] },
      attachTo: document.body
    })
    await flushPromises()
    expect(wrapper.find('.el-skeleton').exists()).toBe(true)
    resolveFetch({
      ok: true,
      status: 200,
      json: async () => ({ code: 0, message: 'ok', data: [] })
    })
    await flushPromises()
    wrapper.unmount()
  })

  it('点击配置打开对话框并回填后端返回的配置 JSON', async () => {
    mockFetch({ list: { code: 0, message: 'ok', data: FIXTURES } })
    const wrapper = await mountPage()

    const btn = wrapper.findAll('button').find((b) => b.text() === '配置')
    expect(btn).toBeTruthy()
    await btn!.trigger('click')
    await flushPromises()

    const html = document.body.innerHTML
    expect(html).toContain('配置连接器')
    expect(html).toContain('localhost:9090')

    wrapper.unmount()
  })

  it('连接失败时展示后端返回的 probeError', async () => {
    mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      connect: (id) => ({
        code: 0,
        message: 'ok',
        data: connector({
          id,
          name: 'Prometheus',
          status: 'disconnected',
          probeError: 'Prometheus 不可达: connection refused'
        })
      })
    })
    const wrapper = await mountPage()

    const btn = wrapper.findAll('button').find((b) => b.text() === '连接')
    expect(btn).toBeTruthy()
    await btn!.trigger('click')
    await flushPromises()

    const html = document.body.innerHTML
    expect(html).toContain('Prometheus 不可达')
    expect(html).toContain('连接失败')

    wrapper.unmount()
  })

  it('Mock 连接器连接成功后提示已连接，不误报失败', async () => {
    mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      connect: (id) => ({
        code: 0,
        message: 'ok',
        data: connector({ id, name: 'Alertmanager', category: 'Incident', status: 'mock' })
      })
    })
    const wrapper = await mountPage()

    const alertmanagerCard = wrapper.findAll('.connector-card')[2]!
    const btn = alertmanagerCard.findAll('button').find((b) => b.text() === '连接')
    expect(btn).toBeTruthy()
    expect(btn!.attributes('disabled')).toBeFalsy()
    await btn!.trigger('click')
    await flushPromises()

    const html = document.body.innerHTML
    expect(html).toContain('Alertmanager 已连接')
    expect(html).not.toContain('连接失败')

    wrapper.unmount()
  })
})

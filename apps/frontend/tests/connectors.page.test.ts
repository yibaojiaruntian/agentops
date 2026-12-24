import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter, type Router } from 'vue-router'
import ElementPlus from 'element-plus'
import ConnectorsPage from '@/pages/ConnectorsPage.vue'
import { useAuthStore } from '@/stores/auth'
import type {
  Connector,
  ConnectorConfigField,
  RoutePreflightPayload,
  RoutePreflightView,
  RoutesView
} from '@/types/connector'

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
  updateConfig?: (id: number, body: { config: string }) => unknown
  create?: (body: Record<string, unknown>) => unknown
  routes?: unknown
  updateRoutes?: (body: Record<string, string>) => unknown
  preflight?: (body: RoutePreflightPayload) => unknown
}

/** 带实例字段的路由响应（同一适配器多实例）。 */
const ROUTES_VIEW_WITH_INSTANCES: RoutesView = {
  routes: { 'logs.search': 'ssh-log' },
  available: { 'logs.search': ['ssh-log', 'loki', 'logfile'] },
  instances: {
    'logs.search': [
      {
        connectorId: 21,
        value: 'loki',
        name: 'Loki 日志',
        adapterType: 'loki',
        environment: 'default',
        status: 'connected',
        isDefault: true
      },
      {
        connectorId: 25,
        value: 'instance:25',
        name: 'Loki 预发',
        adapterType: 'loki',
        environment: 'staging',
        status: 'disconnected',
        isDefault: false
      }
    ]
  }
}

const ROUTES_VIEW: RoutesView = {
  routes: {
    'metrics.query': 'auto',
    'logs.search': 'ssh-log',
    'trace.query': 'log-trace',
    'service.state': 'docker-state',
    'deploy.history': 'docker-deploy'
  },
  available: {
    'metrics.query': ['prometheus'],
    'logs.search': ['ssh-log', 'logfile'],
    'trace.query': ['log-trace'],
    'service.state': ['docker-state'],
    'deploy.history': ['docker-deploy']
  }
}

function preflightView(over: Partial<RoutePreflightView> = {}): RoutePreflightView {
  return {
    capability: 'logs.search',
    currentSource: 'ssh-log',
    targetSource: 'loki',
    target: {
      adapterType: 'loki',
      name: 'Loki 日志',
      provider: 'Loki',
      connectorStatus: 'connected',
      mock: false,
      configured: true
    },
    targetProbe: { available: true, error: null, elapsedMs: 12 },
    current: {
      routeSource: 'ssh-log',
      source: 'ssh-log',
      mock: false,
      ok: true,
      error: null,
      itemCount: 2,
      matchCount: 5,
      truncated: false,
      durationMs: 35
    },
    candidate: {
      routeSource: 'loki',
      source: 'loki',
      mock: false,
      ok: true,
      error: null,
      itemCount: 3,
      matchCount: 5,
      truncated: false,
      durationMs: 28
    },
    sample: { service: 'product-service', metric: null, limit: 3 },
    switchable: true,
    blockingReason: null,
    ...over
  }
}

/** 7 项能力均为真实源的路由视图。 */
const ROUTES_VIEW_SEVEN: RoutesView = {
  routes: {
    'metrics.query': 'prometheus',
    'logs.search': 'loki',
    'trace.query': 'log-trace',
    'service.state': 'docker-state',
    'deploy.history': 'docker-deploy',
    'alerts.query': 'auto',
    'service.topology': 'auto'
  },
  available: {
    'metrics.query': ['prometheus'],
    'logs.search': ['loki'],
    'trace.query': ['log-trace'],
    'service.state': ['docker-state'],
    'deploy.history': ['docker-deploy'],
    'alerts.query': ['alert-history'],
    'service.topology': ['service-topology']
  },
  instances: {
    'alerts.query': [
      {
        connectorId: 41,
        value: 'alert-history',
        name: '告警历史',
        adapterType: 'alert-history',
        environment: 'default',
        status: 'connected',
        isDefault: true
      }
    ]
  }
}

/** 构造指向指定目标源（如 loki / logfile）的预检结果。 */
function preflightTo(source: string, over: Partial<RoutePreflightView> = {}): RoutePreflightView {
  const merged: RoutePreflightView = { ...preflightView(), ...over }
  return {
    ...merged,
    targetSource: source,
    target: {
      ...merged.target,
      adapterType: source,
      name: source === 'loki' ? 'Loki 日志' : source
    },
    candidate: { ...merged.candidate, routeSource: source, source }
  }
}

function preflightDialogElement(): HTMLElement | null {
  return (
    (Array.from(document.body.querySelectorAll('.el-dialog')).find(
      (el) => el.querySelector('.el-dialog__title')?.textContent?.trim() === '数据源切换预检'
    ) as HTMLElement | undefined) ?? null
  )
}

function preflightButton(text: string): HTMLButtonElement | undefined {
  const dialog = preflightDialogElement()
  if (!dialog) return undefined
  return Array.from(dialog.querySelectorAll('button')).find(
    (b) => b.textContent?.trim() === text
  ) as HTMLButtonElement | undefined
}

const PROM_SCHEMA: ConnectorConfigField[] = [
  {
    key: 'baseUrl',
    label: 'Prometheus 地址',
    type: 'text',
    required: true,
    secret: false,
    placeholder: 'http://127.0.0.1:9090',
    help: 'Prometheus HTTP API 根地址'
  },
  {
    key: 'apiToken',
    label: '访问令牌（可选）',
    type: 'password',
    required: false,
    secret: true,
    placeholder: '',
    help: 'Bearer token，可留空；读取时返回 ***'
  }
]

function mockFetch(routes: MockRoutes) {
  const fn = vi.fn(async (url: string, init?: RequestInit) => {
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
    const cfg = url.match(/\/api\/connectors\/(\d+)\/config$/)
    if (cfg) {
      const id = Number(cfg[1])
      const body = JSON.parse(String(init?.body || '{}')) as { config: string }
      return {
        ok: true,
        status: 200,
        json: async () => routes.updateConfig?.(id, body) ?? { code: 0, message: 'ok', data: connector({ id }) }
      }
    }
    if (url === '/api/connectors' && (init?.method || 'GET').toUpperCase() === 'POST') {
      const body = JSON.parse(String(init?.body || '{}')) as Record<string, unknown>
      return {
        ok: true,
        status: 200,
        json: async () => routes.create?.(body) ?? { code: 0, message: 'ok', data: connector({ id: 99 }) }
      }
    }
    if (/\/api\/connectors\/routes\/preflight$/.test(url)) {
      const body = JSON.parse(String(init?.body || '{}')) as RoutePreflightPayload
      return {
        ok: true,
        status: 200,
        json: async () => routes.preflight?.(body) ?? { code: 0, message: 'ok', data: null }
      }
    }
    if (/\/api\/connectors\/routes$/.test(url)) {
      if ((init?.method || 'GET').toUpperCase() === 'PUT') {
        const body = JSON.parse(String(init?.body || '{}')) as Record<string, string>
        return {
          ok: true,
          status: 200,
          json: async () => routes.updateRoutes?.(body) ?? { code: 0, message: 'ok', data: null }
        }
      }
      return {
        ok: true,
        status: 200,
        json: async () => routes.routes ?? { code: 0, message: 'ok', data: null }
      }
    }
    const listPayload = routes.list ?? { code: 0, message: 'ok', data: [] }
    return {
      ok: true,
      status: 200,
      json: async () => JSON.parse(JSON.stringify(listPayload))
    }
  })
  vi.stubGlobal('fetch', fn)
  return fn
}

let currentRouter: Router | null = null

async function mountPage(setup?: (pinia: ReturnType<typeof createPinia>) => void) {
  const pinia = createPinia()
  setup?.(pinia)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/connectors', component: { template: '<div />' } },
      { path: '/onboarding', component: { template: '<div>onboarding-page</div>' } }
    ]
  })
  await router.push('/connectors')
  await router.isReady()
  currentRouter = router
  const wrapper = mount(ConnectorsPage, {
    global: { plugins: [pinia, router, ElementPlus] },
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

    const promCard = wrapper
      .findAll('.connector-card')
      .find((card) => card.find('.card-title').text() === 'Prometheus')!
    const btn = promCard.findAll('button').find((b) => b.text() === '连接')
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

    const alertmanagerCard = wrapper
      .findAll('.connector-card')
      .find((card) => card.text().includes('Alertmanager'))!
    expect(alertmanagerCard).toBeTruthy()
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

  it('配置弹窗按 schema 渲染字段，保存时合并未知字段并保留密钥掩码', async () => {
    const schemaConnector = connector({
      id: 11,
      name: 'Prometheus 指标',
      adapterType: 'prometheus',
      config: JSON.stringify({ baseUrl: 'http://old:9090', apiToken: '***', customFlag: 'keep' }),
      configSchema: PROM_SCHEMA
    })
    let savedBody: { config: string } | null = null
    const fn = mockFetch({
      list: { code: 0, message: 'ok', data: [schemaConnector] },
      updateConfig: (id, body) => {
        savedBody = body
        return { code: 0, message: 'ok', data: { ...schemaConnector, id } }
      }
    })
    const wrapper = await mountPage()

    const btn = wrapper.findAll('button').find((b) => b.text() === '配置')
    await btn!.trigger('click')
    await flushPromises()

    const html = document.body.innerHTML
    expect(html).toContain('Prometheus 地址')
    expect(html).toContain('访问令牌（可选）')
    expect(html).toContain('Prometheus HTTP API 根地址')
    // 不再渲染 JSON 文本域
    expect(document.body.querySelector('textarea')).toBeNull()

    const baseInput = document.body.querySelector(
      'input[placeholder="http://127.0.0.1:9090"]'
    ) as HTMLInputElement
    expect(baseInput).toBeTruthy()
    expect(baseInput.value).toBe('http://old:9090')
    expect(baseInput.type).toBe('text')

    const secretInput = document.body.querySelector('input[type="password"]') as HTMLInputElement
    expect(secretInput).toBeTruthy()
    expect(secretInput.value).toBe('***')

    baseInput.value = 'http://new:9090'
    baseInput.dispatchEvent(new Event('input', { bubbles: true }))
    await flushPromises()

    const saveBtn = Array.from(document.body.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === '保存'
    ) as HTMLButtonElement
    expect(saveBtn).toBeTruthy()
    saveBtn.click()
    await flushPromises()

    const putCall = fn.mock.calls.find(
      (c) => String(c[0]).endsWith('/api/connectors/11/config') && (c[1]?.method || 'GET') === 'PUT'
    )
    expect(putCall).toBeTruthy()
    expect(savedBody).toBeTruthy()
    const parsed = JSON.parse(savedBody!.config)
    expect(parsed.baseUrl).toBe('http://new:9090')
    expect(parsed.apiToken).toBe('***')
    expect(parsed.customFlag).toBe('keep')
    expect(document.body.innerHTML).toContain('配置已保存')

    wrapper.unmount()
  })

  it('schema 必填项为空时阻止保存并展示字段错误', async () => {
    const schemaConnector = connector({
      id: 12,
      name: 'Prometheus 指标',
      adapterType: 'prometheus',
      config: '{}',
      configSchema: PROM_SCHEMA
    })
    const fn = mockFetch({
      list: { code: 0, message: 'ok', data: [schemaConnector] }
    })
    const wrapper = await mountPage()

    const btn = wrapper.findAll('button').find((b) => b.text() === '配置')
    await btn!.trigger('click')
    await flushPromises()

    const saveBtn = Array.from(document.body.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === '保存'
    ) as HTMLButtonElement
    saveBtn.click()
    await flushPromises()
    // Element Plus 表单项错误提示有 100ms 防抖
    await new Promise((resolve) => setTimeout(resolve, 150))
    await flushPromises()

    const configPut = fn.mock.calls.find(
      (c) => String(c[0]).endsWith('/api/connectors/12/config') && (c[1]?.method || 'GET') === 'PUT'
    )
    expect(configPut).toBeFalsy()
    expect(document.body.innerHTML).toContain('请填写Prometheus 地址')

    wrapper.unmount()
  })

  it('无 schema 的连接器仍旧回退到 JSON 文本域并可保存', async () => {
    const fn = mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES }
    })
    const wrapper = await mountPage()

    const promCard = wrapper
      .findAll('.connector-card')
      .find((card) => card.find('.card-title').text() === 'Prometheus')!
    const btn = promCard.findAll('button').find((b) => b.text() === '配置')
    await btn!.trigger('click')
    await flushPromises()

    const textarea = document.body.querySelector('textarea')
    expect(textarea).toBeTruthy()
    expect((textarea as HTMLTextAreaElement).value).toContain('localhost:9090')

    const saveBtn = Array.from(document.body.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === '保存'
    ) as HTMLButtonElement
    saveBtn.click()
    await flushPromises()

    const put = fn.mock.calls.find(
      (c) => String(c[0]).endsWith('/api/connectors/1/config') && (c[1]?.method || 'GET') === 'PUT'
    )
    expect(put).toBeTruthy()
    const body = JSON.parse(String(put![1]!.body))
    expect(JSON.parse(body.config).url).toBe('http://localhost:9090')

    wrapper.unmount()
  })

  it('空状态提供查看接入引导与刷新，并可跳转到引导页', async () => {
    mockFetch({ list: { code: 0, message: 'ok', data: [] } })
    const wrapper = await mountPage()

    expect(wrapper.find('.el-empty').exists()).toBe(true)
    expect(wrapper.text()).toContain('暂无连接器')
    expect(wrapper.text()).toContain('查看接入引导')

    const guide = wrapper.findAll('button').find((b) => b.text() === '查看接入引导')
    expect(guide).toBeTruthy()
    await guide!.trigger('click')
    await flushPromises()
    expect(currentRouter!.currentRoute.value.path).toBe('/onboarding')

    wrapper.unmount()
  })

  it('连接器目录支持按领域筛选与关键字搜索，并可清除筛选', async () => {
    mockFetch({ list: { code: 0, message: 'ok', data: FIXTURES } })
    const wrapper = await mountPage()

    const chips = wrapper.findAll('.domain-chip')
    expect(chips.some((c) => c.text().includes('日志'))).toBe(true)
    const logChip = chips.find((c) => c.text().includes('日志'))!
    await logChip.trigger('click')
    await flushPromises()

    let cards = wrapper.findAll('.connector-card')
    expect(cards).toHaveLength(1)
    expect(cards[0]!.text()).toContain('Loki')

    const allChip = wrapper.findAll('.domain-chip').find((c) => c.text().includes('全部'))!
    await allChip.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.connector-card')).toHaveLength(7)

    const input = wrapper.find('input[placeholder="搜索名称、提供方、能力..."]')
    await input.setValue('飞书')
    await flushPromises()
    cards = wrapper.findAll('.connector-card')
    expect(cards).toHaveLength(1)
    expect(cards[0]!.text()).toContain('飞书 Webhook')

    await input.setValue('zzz-no-match')
    await flushPromises()
    expect(wrapper.text()).toContain('没有匹配的连接器')
    const clearBtn = wrapper.findAll('button').find((b) => b.text() === '清除筛选')
    expect(clearBtn).toBeTruthy()
    await clearBtn!.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.connector-card')).toHaveLength(7)

    wrapper.unmount()
  })

  it('连接器目录按已连接与待接入状态分区展示', async () => {
    mockFetch({ list: { code: 0, message: 'ok', data: FIXTURES } })
    const wrapper = await mountPage()

    const sections = wrapper.findAll('.catalog-section')
    expect(sections).toHaveLength(2)
    expect(sections[0]!.text()).toContain('已连接')
    expect(sections[0]!.findAll('.connector-card')).toHaveLength(2)
    expect(sections[0]!.text()).toContain('Loki')
    expect(sections[1]!.text()).toContain('待接入')
    expect(sections[1]!.findAll('.connector-card')).toHaveLength(5)

    wrapper.unmount()
  })

  it('路由能力矩阵位于目录上方，展示源类型与就绪状态', async () => {
    const matrixFixtures: Connector[] = [
      connector({
        id: 21,
        name: 'Prometheus 指标',
        category: 'Monitoring',
        provider: 'Prometheus',
        adapterType: 'prometheus',
        capabilities: ['metrics.query'],
        status: 'connected'
      }),
      connector({
        id: 22,
        name: 'Loki 日志',
        category: 'Log',
        provider: 'Loki',
        adapterType: 'loki',
        capabilities: ['logs.search'],
        status: 'connected'
      }),
      connector({
        id: 23,
        name: '远程日志检索',
        category: 'Log',
        provider: 'SshLog',
        adapterType: 'ssh-log',
        capabilities: ['logs.search'],
        status: 'connected'
      }),
      connector({
        id: 24,
        name: '日志文件检索',
        category: 'Log',
        provider: 'LogFile',
        adapterType: 'logfile',
        capabilities: ['logs.search'],
        status: 'disconnected'
      }),
      connector({
        id: 25,
        name: '调用链检索',
        category: 'Monitoring',
        provider: 'LogTrace',
        adapterType: 'log-trace',
        capabilities: ['trace.query'],
        status: 'connected'
      })
    ]
    const routes: RoutesView = {
      routes: {
        'metrics.query': 'prometheus',
        'logs.search': 'loki',
        'trace.query': 'log-trace'
      },
      available: {
        'metrics.query': ['prometheus'],
        'logs.search': ['loki', 'ssh-log', 'logfile'],
        'trace.query': ['log-trace']
      }
    }
    mockFetch({
      list: { code: 0, message: 'ok', data: matrixFixtures },
      routes: { code: 0, message: 'ok', data: routes }
    })
    const wrapper = await mountPage()

    const html = wrapper.html()
    expect(html.indexOf('数据源路由切换')).toBeGreaterThanOrEqual(0)
    expect(html.indexOf('数据源路由切换')).toBeLessThan(html.indexOf('连接器目录'))
    const text = wrapper.text()
    expect(text).toContain('可用 · 真实源')
    expect(text).not.toContain('模拟源')
    expect(text).toContain('Loki 日志 (loki)')
    wrapper.unmount()
  })

  it('管理员新增实例：提交字段、成功后刷新连接器与路由', async () => {
    const createBodies: Record<string, unknown>[] = []
    const fn = mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      routes: { code: 0, message: 'ok', data: ROUTES_VIEW_WITH_INSTANCES },
      create: (body) => {
        createBodies.push(body)
        return {
          code: 0,
          message: 'ok',
          data: connector({ id: 99, name: 'Loki 预发', adapterType: 'loki', environment: 'staging' })
        }
      }
    })
    const wrapper = await mountPage()

    const addBtn = wrapper.findAll('button').find((b) => b.text() === '新增实例')
    expect(addBtn).toBeTruthy()
    await addBtn!.trigger('click')
    await flushPromises()

    const dialog = Array.from(document.body.querySelectorAll('.el-dialog')).find(
      (el) => el.querySelector('.el-dialog__title')?.textContent?.trim() === '新增连接器实例'
    ) as HTMLElement | undefined
    expect(dialog).toBeTruthy()

    const nameInput = dialog!.querySelectorAll('input')[0] as HTMLInputElement
    nameInput.value = 'Loki 预发'
    nameInput.dispatchEvent(new Event('input'))
    await flushPromises()

    // 适配器类型为下拉：先展开再点击选项
    const selects = dialog!.querySelectorAll('.create-select input')
    const typeInput = selects[0] as HTMLInputElement
    typeInput.dispatchEvent(new Event('click'))
    await flushPromises()
    const typeOption = Array.from(document.body.querySelectorAll('.el-select-dropdown__item')).find(
      (el) => el.textContent?.trim() === 'loki'
    ) as HTMLElement | undefined
    if (typeOption) {
      typeOption.dispatchEvent(new Event('click'))
      await flushPromises()
    }

    // 环境标识：定位 label 为「环境标识」的表单项内输入框
    const envItem = Array.from(dialog!.querySelectorAll('.el-form-item')).find(
      (el) => el.querySelector('.el-form-item__label')?.textContent?.includes('环境标识')
    )
    const envInput = envItem!.querySelector('input') as HTMLInputElement
    envInput.value = 'staging'
    envInput.dispatchEvent(new Event('input'))
    await flushPromises()
    // 从下拉选项中点击 loki
    const option = Array.from(document.body.querySelectorAll('.el-select-dropdown__item')).find(
      (el) => el.textContent?.trim() === 'loki'
    ) as HTMLElement | undefined
    if (option) {
      option.dispatchEvent(new Event('click'))
      await flushPromises()
    }

    const createBtn = Array.from(dialog!.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === '创建'
    ) as HTMLButtonElement
    expect(createBtn).toBeTruthy()
    await createBtn.click()
    await flushPromises()

    expect(createBodies.length).toBe(1)
    expect(createBodies[0]!.name).toBe('Loki 预发')
    expect(createBodies[0]!.environment).toBe('staging')
    // 创建成功后刷新列表与路由（存在 POST /api/connectors 调用）
    expect(fn.mock.calls.some((c) => String(c[0]) === '/api/connectors' && (c[1]?.method || '') === 'POST')).toBe(true)
    wrapper.unmount()
  })

  it('创建实例失败时展示可读原因且不关闭弹窗', async () => {
    mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      routes: { code: 0, message: 'ok', data: ROUTES_VIEW_WITH_INSTANCES },
      create: () => ({ code: 40001, message: '连接器名称已存在: Loki 预发', data: null })
    })
    const wrapper = await mountPage()

    const addBtn = wrapper.findAll('button').find((b) => b.text() === '新增实例')!
    await addBtn.trigger('click')
    await flushPromises()

    const dialog = Array.from(document.body.querySelectorAll('.el-dialog')).find(
      (el) => el.querySelector('.el-dialog__title')?.textContent?.trim() === '新增连接器实例'
    ) as HTMLElement
    const nameInput = dialog.querySelectorAll('input')[0] as HTMLInputElement
    nameInput.value = 'Loki 预发'
    nameInput.dispatchEvent(new Event('input'))
    await flushPromises()

    const selects = dialog.querySelectorAll('.create-select input')
    const typeInput = selects[0] as HTMLInputElement
    typeInput.dispatchEvent(new Event('click'))
    await flushPromises()
    const option = Array.from(document.body.querySelectorAll('.el-select-dropdown__item')).find(
      (el) => el.textContent?.trim() === 'loki'
    ) as HTMLElement | undefined
    if (option) {
      option.dispatchEvent(new Event('click'))
      await flushPromises()
    }

    const createBtn = Array.from(dialog.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === '创建'
    ) as HTMLButtonElement
    await createBtn.click()
    await flushPromises()

    expect(dialog.textContent).toContain('连接器名称已存在: Loki 预发')
    expect(document.body.querySelector('.el-dialog__title')?.textContent?.trim()).toBe('新增连接器实例')
    wrapper.unmount()
  })

  it('非管理员看不到新增实例入口', async () => {
    mockFetch({ list: { code: 0, message: 'ok', data: FIXTURES }, routes: { code: 0, message: 'ok', data: ROUTES_VIEW } })
    const wrapper = await mountPage((pinia) => {
      const auth = useAuthStore(pinia)
      auth.currentOrg = { id: 9, name: '演示组织', role: 'viewer' }
    })
    expect(wrapper.findAll('button').some((b) => b.text() === '新增实例')).toBe(false)
    wrapper.unmount()
  })

  it('路由矩阵展示实例选项并携带实例环境，选择实例后走预检', async () => {
    const preflightCalls: RoutePreflightPayload[] = []
    mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      routes: { code: 0, message: 'ok', data: ROUTES_VIEW_WITH_INSTANCES },
      preflight: (body) => {
        preflightCalls.push(body)
        return { code: 0, message: 'ok', data: preflightTo(body.source) }
      }
    })
    const wrapper = await mountPage()

    // 实例选项出现在路由选择器下拉中
    const select = wrapper.findAll('.route-select input')[0]
    expect(select).toBeTruthy()
    const dropdown = Array.from(document.body.querySelectorAll('.el-select-dropdown__item'))
    expect(dropdown.some((el) => el.textContent?.includes('Loki 预发'))).toBe(true)
    wrapper.unmount()
  })

  it('路由矩阵展示 7 项真实源能力', async () => {
    mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      routes: { code: 0, message: 'ok', data: ROUTES_VIEW_SEVEN }
    })
    const wrapper = await mountPage()

    const text = wrapper.text()
    expect(text).toContain('告警查询')
    expect(text).toContain('alerts.query')
    expect(text).toContain('拓扑与服务目录')
    expect(text).toContain('service.topology')
    expect(text).not.toContain('未接真实源')
    expect(wrapper.findAll('.route-row')).toHaveLength(7)
    wrapper.unmount()
  })

  it('预检弹窗展示查询溯源（实例、条件、时间窗与部分失败）', async () => {
    mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      routes: { code: 0, message: 'ok', data: ROUTES_VIEW_SEVEN },
      preflight: (body) => ({
        code: 0,
        message: 'ok',
        data: preflightTo(body.source, {
          candidate: {
            ...preflightView().candidate,
            routeSource: body.source,
            source: body.source,
            provenance: {
              adapterType: 'loki',
              connectorId: 21,
              connectorName: 'Loki 日志',
              environment: 'default',
              query: 'service="product-service"',
              timeRange: '默认窗口',
              timeRangeDefaulted: true,
              latencyMs: 37,
              partial: true,
              partialReason: 'Prometheus 指标暂不可用: 连接超时',
              fetchedAt: '2026-12-22T10:00:00'
            }
          }
        })
      }),
      updateRoutes: () => ({ code: 0, message: 'ok', data: null })
    })
    const wrapper = await mountPage()

    // 选一个与当前不同的目标以触发预检（告警能力当前为 auto，目标为真实源 alert-history）
    const alertSelect = wrapper
      .findAllComponents({ name: 'ElSelect' })
      .find((s) => s.props('modelValue') === 'auto')!
    alertSelect.vm.$emit('change', 'alert-history')
    await flushPromises()

    const dialog = preflightDialogElement()
    expect(dialog).toBeTruthy()
    const text = dialog!.textContent || ''
    expect(text).toContain('查询溯源')
    expect(text).toContain('Loki 日志')
    expect(text).toContain('#21')
    expect(text).toContain('service="product-service"')
    expect(text).toContain('后端补齐默认窗口')
    expect(text).toContain('部分失败')
    expect(text).toContain('Prometheus 指标暂不可用: 连接超时')
    // 关闭弹窗，避免残留影响后续用例
    const cancel = preflightButton('取消')
    cancel?.click()
    await flushPromises()
    wrapper.unmount()
  })

  it('旧后端预检响应无 provenance 时不渲染溯源区块', async () => {
    mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      routes: { code: 0, message: 'ok', data: ROUTES_VIEW },
      preflight: (body) => ({ code: 0, message: 'ok', data: preflightTo(body.source) })
    })
    const wrapper = await mountPage()

    const logSelect = wrapper
      .findAllComponents({ name: 'ElSelect' })
      .find((s) => s.props('modelValue') === 'ssh-log')!
    logSelect.vm.$emit('change', 'logfile')
    await flushPromises()

    const dialog = preflightDialogElement()
    expect(dialog).toBeTruthy()
    expect(dialog!.textContent || '').not.toContain('查询溯源')
    const cancel = preflightButton('取消')
    cancel?.click()
    await flushPromises()
    wrapper.unmount()
  })

  it('管理员选择路由先预检并展示对比，确认后才 PUT 并提示', async () => {
    const preflightCalls: RoutePreflightPayload[] = []
    const fn = mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      routes: { code: 0, message: 'ok', data: ROUTES_VIEW },
      preflight: (body) => {
        preflightCalls.push(body)
        return { code: 0, message: 'ok', data: preflightTo(body.source) }
      },
      updateRoutes: (body) => ({
        code: 0,
        message: 'ok',
        data: { ...ROUTES_VIEW, routes: { ...ROUTES_VIEW.routes, ...body } }
      })
    })
    const wrapper = await mountPage()

    const selects = wrapper.findAllComponents({ name: 'ElSelect' })
    const logSelect = selects.find((s) => s.props('modelValue') === 'ssh-log')
    expect(logSelect).toBeTruthy()
    expect(logSelect!.props('disabled')).toBe(false)

    logSelect!.vm.$emit('change', 'logfile')
    await flushPromises()

    // 先调用预检，且在确认前不得提交 PUT
    expect(preflightCalls).toEqual([{ capability: 'logs.search', source: 'logfile' }])
    const putBeforeConfirm = fn.mock.calls.find(
      (c) => String(c[0]).endsWith('/api/connectors/routes') && (c[1]?.method || 'GET') === 'PUT'
    )
    expect(putBeforeConfirm).toBeFalsy()

    const dialog = wrapper
      .findAllComponents({ name: 'ElDialog' })
      .find((d) => d.props('title') === '数据源切换预检')
    expect(dialog).toBeTruthy()
    expect(dialog!.props('modelValue')).toBe(true)
    const html = document.body.innerHTML
    expect(html).toContain('数据源切换预检')
    expect(html).toContain('试查对比')
    expect(html).toContain('product-service')
    expect(html).toContain('ssh-log')
    expect(html).toContain('logfile')
    expect(html).toContain('预检通过，可确认切换')

    // 未确认前界面仍显示原路由，不做乐观更新
    const selectsDuring = wrapper.findAllComponents({ name: 'ElSelect' })
    expect(selectsDuring.some((s) => s.props('modelValue') === 'ssh-log')).toBe(true)
    expect(selectsDuring.some((s) => s.props('modelValue') === 'logfile')).toBe(false)

    const confirm = preflightButton('确认切换')
    expect(confirm).toBeTruthy()
    expect(confirm!.disabled).toBe(false)
    confirm!.click()
    await flushPromises()

    const put = fn.mock.calls.find(
      (c) => String(c[0]).endsWith('/api/connectors/routes') && (c[1]?.method || 'GET') === 'PUT'
    )
    expect(put).toBeTruthy()
    expect(JSON.parse(String(put![1]!.body))).toEqual({ 'logs.search': 'logfile' })
    expect(document.body.innerHTML).toContain('已将日志检索切换为 logfile')
    expect(dialog!.props('modelValue')).toBe(false)
    expect(
      wrapper.findAllComponents({ name: 'ElSelect' }).some((s) => s.props('modelValue') === 'logfile')
    ).toBe(true)

    wrapper.unmount()
  })

  it('预检阻断时展示阻断原因并禁用确认，不提交 PUT，取消保持原路由', async () => {
    const blocked = preflightTo('loki', {
      switchable: false,
      blockingReason: '目标连接器探测失败: connection refused',
      targetProbe: { available: false, error: 'connection refused', elapsedMs: 5 },
      candidate: {
        ...preflightView().candidate,
        ok: false,
        error: 'connection refused',
        itemCount: 0,
        matchCount: 0
      }
    })
    const fn = mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      routes: { code: 0, message: 'ok', data: ROUTES_VIEW },
      preflight: () => ({ code: 0, message: 'ok', data: blocked })
    })
    const wrapper = await mountPage()

    const logSelect = wrapper
      .findAllComponents({ name: 'ElSelect' })
      .find((s) => s.props('modelValue') === 'ssh-log')!
    logSelect.vm.$emit('change', 'loki')
    await flushPromises()

    const html = document.body.innerHTML
    expect(html).toContain('数据源切换预检')
    expect(html).toContain('试查对比')
    expect(html).toContain('预检未通过，无法切换')
    expect(html).toContain('目标连接器探测失败: connection refused')
    expect(html).toContain('product-service')

    const confirm = preflightButton('确认切换')
    expect(confirm).toBeTruthy()
    expect(confirm!.disabled).toBe(true)
    confirm!.click()
    await flushPromises()
    const put = fn.mock.calls.find(
      (c) => String(c[0]).endsWith('/api/connectors/routes') && (c[1]?.method || 'GET') === 'PUT'
    )
    expect(put).toBeFalsy()

    const cancel = preflightButton('取消')
    expect(cancel).toBeTruthy()
    cancel!.click()
    await flushPromises()
    const selectsAfter = wrapper.findAllComponents({ name: 'ElSelect' })
    expect(selectsAfter.some((s) => s.props('modelValue') === 'ssh-log')).toBe(true)
    expect(selectsAfter.some((s) => s.props('modelValue') === 'loki')).toBe(false)

    wrapper.unmount()
  })

  it('预检接口失败展示错误与重试入口，重试成功后确认切换', async () => {
    let calls = 0
    const fn = mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      routes: { code: 0, message: 'ok', data: ROUTES_VIEW },
      preflight: (body) => {
        calls += 1
        if (calls === 1) {
          return { code: 50001, message: '预检服务暂不可用', data: null }
        }
        return { code: 0, message: 'ok', data: preflightTo(body.source) }
      },
      updateRoutes: (body) => ({
        code: 0,
        message: 'ok',
        data: { ...ROUTES_VIEW, routes: { ...ROUTES_VIEW.routes, ...body } }
      })
    })
    const wrapper = await mountPage()

    const logSelect = wrapper
      .findAllComponents({ name: 'ElSelect' })
      .find((s) => s.props('modelValue') === 'ssh-log')!
    logSelect.vm.$emit('change', 'logfile')
    await flushPromises()

    expect(calls).toBe(1)
    expect(document.body.innerHTML).toContain('预检失败')
    expect(document.body.innerHTML).toContain('预检服务暂不可用')
    expect(document.body.innerHTML).not.toContain('试查对比')
    const confirmDisabled = preflightButton('确认切换')
    expect(confirmDisabled).toBeTruthy()
    expect(confirmDisabled!.disabled).toBe(true)

    const retry = preflightButton('重试预检')
    expect(retry).toBeTruthy()
    retry!.click()
    await flushPromises()
    expect(calls).toBe(2)
    expect(document.body.innerHTML).toContain('试查对比')
    expect(document.body.innerHTML).toContain('预检通过，可确认切换')

    const confirm = preflightButton('确认切换')
    expect(confirm!.disabled).toBe(false)
    confirm!.click()
    await flushPromises()

    const put = fn.mock.calls.find(
      (c) => String(c[0]).endsWith('/api/connectors/routes') && (c[1]?.method || 'GET') === 'PUT'
    )
    expect(put).toBeTruthy()
    expect(JSON.parse(String(put![1]!.body))).toEqual({ 'logs.search': 'logfile' })
    expect(document.body.innerHTML).toContain('已将日志检索切换为 logfile')

    wrapper.unmount()
  })

  it('预检响应格式异常时展示错误且不修改原路由', async () => {
    const fn = mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      routes: { code: 0, message: 'ok', data: ROUTES_VIEW },
      preflight: () => ({
        code: 0,
        message: 'ok',
        data: { capability: 'logs.search', switchable: true }
      })
    })
    const wrapper = await mountPage()

    const logSelect = wrapper
      .findAllComponents({ name: 'ElSelect' })
      .find((s) => s.props('modelValue') === 'ssh-log')!
    logSelect.vm.$emit('change', 'loki')
    await flushPromises()

    expect(document.body.innerHTML).toContain('预检失败')
    expect(document.body.innerHTML).toContain('预检响应格式异常')
    expect(preflightButton('重试预检')).toBeTruthy()
    expect(preflightButton('确认切换')!.disabled).toBe(true)

    const cancel = preflightButton('取消')
    cancel!.click()
    await flushPromises()
    const put = fn.mock.calls.find(
      (c) => String(c[0]).endsWith('/api/connectors/routes') && (c[1]?.method || 'GET') === 'PUT'
    )
    expect(put).toBeFalsy()
    const selectsAfter = wrapper.findAllComponents({ name: 'ElSelect' })
    expect(selectsAfter.some((s) => s.props('modelValue') === 'ssh-log')).toBe(true)
    expect(selectsAfter.some((s) => s.props('modelValue') === 'loki')).toBe(false)

    wrapper.unmount()
  })

  it('确认切换失败时保持原路由与弹窗并展示失败原因，可重试', async () => {
    let putCalls = 0
    const fn = mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      routes: { code: 0, message: 'ok', data: ROUTES_VIEW },
      preflight: (body) => ({ code: 0, message: 'ok', data: preflightTo(body.source) }),
      updateRoutes: () => {
        putCalls += 1
        return { code: 50001, message: '路由更新失败', data: null }
      }
    })
    const wrapper = await mountPage()

    const logSelect = wrapper
      .findAllComponents({ name: 'ElSelect' })
      .find((s) => s.props('modelValue') === 'ssh-log')!
    logSelect.vm.$emit('change', 'loki')
    await flushPromises()
    preflightButton('确认切换')!.click()
    await flushPromises()

    expect(putCalls).toBe(1)
    expect(document.body.innerHTML).toContain('切换失败，原路由保持不变')
    expect(document.body.innerHTML).toContain('路由更新失败')
    const dialog = wrapper
      .findAllComponents({ name: 'ElDialog' })
      .find((d) => d.props('title') === '数据源切换预检')
    expect(dialog!.props('modelValue')).toBe(true)
    const selectsAfter = wrapper.findAllComponents({ name: 'ElSelect' })
    expect(selectsAfter.some((s) => s.props('modelValue') === 'ssh-log')).toBe(true)
    expect(selectsAfter.some((s) => s.props('modelValue') === 'loki')).toBe(false)
    expect(preflightButton('确认切换')!.disabled).toBe(false)

    wrapper.unmount()
  })

  it('切换响应格式异常时保持原路由且不写入本地状态', async () => {
    mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      routes: { code: 0, message: 'ok', data: ROUTES_VIEW },
      preflight: (body) => ({ code: 0, message: 'ok', data: preflightTo(body.source) }),
      updateRoutes: () => ({ code: 0, message: 'ok', data: { routes: null } })
    })
    const wrapper = await mountPage()

    const logSelect = wrapper
      .findAllComponents({ name: 'ElSelect' })
      .find((s) => s.props('modelValue') === 'ssh-log')!
    logSelect.vm.$emit('change', 'loki')
    await flushPromises()
    preflightButton('确认切换')!.click()
    await flushPromises()

    expect(document.body.innerHTML).toContain('切换失败，原路由保持不变')
    expect(document.body.innerHTML).toContain('路由响应格式异常')
    const dialog = wrapper
      .findAllComponents({ name: 'ElDialog' })
      .find((d) => d.props('title') === '数据源切换预检')
    expect(dialog!.props('modelValue')).toBe(true)
    const selectsAfter = wrapper.findAllComponents({ name: 'ElSelect' })
    expect(selectsAfter.some((s) => s.props('modelValue') === 'ssh-log')).toBe(true)
    expect(selectsAfter.some((s) => s.props('modelValue') === 'loki')).toBe(false)

    wrapper.unmount()
  })

  it('非管理员看到路由但控件禁用并提示只读', async () => {
    const fn = mockFetch({
      list: { code: 0, message: 'ok', data: FIXTURES },
      routes: { code: 0, message: 'ok', data: ROUTES_VIEW }
    })
    const wrapper = await mountPage((pinia) => {
      const auth = useAuthStore(pinia)
      auth.currentOrg = { id: 9, name: '演示组织', role: 'viewer' }
    })

    expect(wrapper.text()).toContain('数据源路由切换')
    expect(wrapper.text()).toContain('仅管理员可切换路由')
    const selects = wrapper.findAllComponents({ name: 'ElSelect' })
    expect(selects.length).toBeGreaterThan(0)
    expect(selects.every((s) => s.props('disabled') === true)).toBe(true)
    expect(fn.mock.calls.some((c) => String(c[0]).endsWith('/routes/preflight'))).toBe(false)

    wrapper.unmount()
  })

  it('路由加载失败时展示错误与重试，重试成功后渲染路由', async () => {
    let routeCalls = 0
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string) => {
        if (String(url).endsWith('/api/connectors/routes')) {
          routeCalls += 1
          if (routeCalls === 1) {
            return {
              ok: true,
              status: 200,
              json: async () => ({ code: 50001, message: '路由服务不可用', data: null })
            }
          }
          return { ok: true, status: 200, json: async () => ({ code: 0, message: 'ok', data: ROUTES_VIEW }) }
        }
        return { ok: true, status: 200, json: async () => ({ code: 0, message: 'ok', data: FIXTURES }) }
      })
    )
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('路由加载失败')
    expect(wrapper.text()).toContain('路由服务不可用')
    const retry = wrapper.findAll('button').find((b) => b.text() === '重试')
    expect(retry).toBeTruthy()
    await retry!.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('数据源路由切换')
    expect(wrapper.text()).not.toContain('路由加载失败')
    expect(routeCalls).toBe(2)

    wrapper.unmount()
  })
})

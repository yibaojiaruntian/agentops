import { afterEach, describe, expect, it, vi } from 'vitest'
import { api } from '@/api/client'
import type { Connector } from '@/types/connector'

function mockFetch(payload: unknown, ok = true, status = 200) {
  const fn = vi.fn(async (_url: string, _init?: RequestInit) => ({
    ok,
    status,
    json: async () => payload
  }))
  vi.stubGlobal('fetch', fn)
  return fn
}

function connector(over: Partial<Connector> = {}): Connector {
  return {
    id: 1,
    name: 'Prometheus',
    category: 'Monitoring',
    provider: 'prometheus',
    status: 'disconnected',
    description: '指标查询',
    adapterType: 'prometheus',
    capabilities: ['metrics'],
    config: '{"url":"http://localhost:9090"}',
    createdAt: '2026-12-18 10:00:00',
    updatedAt: '2026-12-18 10:00:00',
    ...over
  }
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('api client 连接器接口', () => {
  it('列表接口解包 data 返回连接器数组', async () => {
    const list = [connector({ id: 1 }), connector({ id: 2, name: 'Loki' })]
    mockFetch({ code: 0, message: 'ok', data: list })
    const res = await api.connectors.list()
    expect(Array.isArray(res)).toBe(true)
    expect(res).toHaveLength(2)
    expect(res[0]!.name).toBe('Prometheus')
    expect(res[1]!.name).toBe('Loki')
  })

  it('列表接口 code 非 0 时抛出后端 message', async () => {
    mockFetch({ code: 50001, message: '连接器加载失败', data: null })
    await expect(api.connectors.list()).rejects.toThrow('连接器加载失败')
  })

  it('详情接口按 id 查询', async () => {
    const fn = mockFetch({ code: 0, message: 'ok', data: connector({ id: 3 }) })
    const res = await api.connectors.detail(3)
    expect(fn.mock.calls[0]![0]).toBe('/api/connectors/3')
    expect(res.id).toBe(3)
  })

  it('更新配置使用 PUT 且 config 以 JSON 字符串原样回传', async () => {
    const fn = mockFetch({ code: 0, message: 'ok', data: connector({ status: 'connected' }) })
    const res = await api.connectors.updateConfig(1, '{"token":"***"}')
    const init = fn.mock.calls[0]![1] as RequestInit
    expect(fn.mock.calls[0]![0]).toBe('/api/connectors/1/config')
    expect(init.method).toBe('PUT')
    expect(JSON.parse(String(init.body))).toEqual({ config: '{"token":"***"}' })
    expect(res.status).toBe('connected')
  })

  it('连接与断开使用 POST 并返回探测信息', async () => {
    const fn = mockFetch({
      code: 0,
      message: 'ok',
      data: connector({ status: 'disconnected', probeError: 'Prometheus 不可达', probeElapsedMs: 12 })
    })
    const res = await api.connectors.connect(1)
    expect(fn.mock.calls[0]![0]).toBe('/api/connectors/1/connect')
    expect((fn.mock.calls[0]![1] as RequestInit).method).toBe('POST')
    expect(res.probeError).toBe('Prometheus 不可达')
    expect(res.probeElapsedMs).toBe(12)

    await api.connectors.disconnect(1)
    expect(fn.mock.calls[1]![0]).toBe('/api/connectors/1/disconnect')
  })

  it('指标查询与日志检索使用 POST 并带上参数', async () => {
    const payload = {
      code: 0,
      message: 'ok',
      data: {
        source: 'prometheus',
        mock: false,
        series: [],
        logs: [],
        traces: [],
        serviceStates: {},
        matchCount: 0,
        truncated: false
      }
    }
    const fn = mockFetch(payload)
    const m = await api.connectors.queryMetrics({ service: 'order-service', metric: 'up', limit: 10 })
    expect(fn.mock.calls[0]![0]).toBe('/api/connectors/metrics/query')
    expect((fn.mock.calls[0]![1] as RequestInit).method).toBe('POST')
    expect(String((fn.mock.calls[0]![1] as RequestInit).body)).toContain('"metric":"up"')
    expect(m.source).toBe('prometheus')

    const l = await api.connectors.searchLogs({ service: 'order-service', keywords: ['timeout'] })
    expect(fn.mock.calls[1]![0]).toBe('/api/connectors/logs/search')
    expect(String((fn.mock.calls[1]![1] as RequestInit).body)).toContain('"keywords":["timeout"]')
    expect(l.matchCount).toBe(0)
  })

  it('查询接口 code 非 0 时抛出后端 message', async () => {
    mockFetch({ code: 50002, message: 'Prometheus 不可达', data: null })
    await expect(api.connectors.queryMetrics({ service: 's', metric: 'm' })).rejects.toThrow(
      'Prometheus 不可达'
    )
  })

  it('路由读取使用 GET /api/connectors/routes', async () => {
    const routesView = {
      routes: { 'logs.search': 'ssh-log' },
      available: { 'logs.search': ['ssh-log', 'logfile'] }
    }
    const fn = mockFetch({ code: 0, message: 'ok', data: routesView })
    const res = await api.connectors.routes()
    expect(fn.mock.calls[0]![0]).toBe('/api/connectors/routes')
    expect((fn.mock.calls[0]![1] as RequestInit).method).toBe('GET')
    expect(res.routes['logs.search']).toBe('ssh-log')
    expect(res.available['logs.search']).toEqual(['ssh-log', 'logfile'])
  })

  it('路由响应可携带实例列表与 instance:<id> 目标值', async () => {
    const fn = mockFetch({
      code: 0,
      message: 'ok',
      data: {
        routes: { 'logs.search': 'instance:25' },
        available: { 'logs.search': ['loki', 'logfile'] },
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
    })
    const res = await api.connectors.routes()
    expect(fn.mock.calls[0]![0]).toBe('/api/connectors/routes')
    expect(res.routes['logs.search']).toBe('instance:25')
    expect(res.instances?.['logs.search']?.[1]?.environment).toBe('staging')
    expect(res.instances?.['logs.search']?.[0]?.isDefault).toBe(true)
  })

  it('创建实例使用 POST /api/connectors 并提交名称/适配器/环境', async () => {
    const fn = mockFetch({
      code: 0,
      message: 'ok',
      data: { id: 77, name: 'Loki 预发', adapterType: 'loki', environment: 'staging' }
    })
    const created = await api.connectors.create({
      name: 'Loki 预发',
      adapterType: 'loki',
      environment: 'staging',
      config: '{"baseUrl":"http://127.0.0.1:19999"}'
    })
    const init = fn.mock.calls[0]![1] as RequestInit
    expect(fn.mock.calls[0]![0]).toBe('/api/connectors')
    expect(init.method).toBe('POST')
    expect(JSON.parse(String(init.body))).toEqual({
      name: 'Loki 预发',
      adapterType: 'loki',
      environment: 'staging',
      config: '{"baseUrl":"http://127.0.0.1:19999"}'
    })
    expect(created.id).toBe(77)
    expect(created.environment).toBe('staging')
  })

  it('创建实例失败时抛出后端 message', async () => {
    mockFetch({ code: 40001, message: '适配器不存在: no-such', data: null })
    await expect(
      api.connectors.create({ name: 'x', adapterType: 'no-such' })
    ).rejects.toThrow('适配器不存在: no-such')
  })

  it('路由切换使用 PUT /api/connectors/routes 并提交能力映射', async () => {
    const fn = mockFetch({
      code: 0,
      message: 'ok',
      data: { routes: { 'logs.search': 'logfile' }, available: { 'logs.search': ['ssh-log', 'logfile'] } }
    })
    const res = await api.connectors.updateRoutes({ 'logs.search': 'logfile' })
    const init = fn.mock.calls[0]![1] as RequestInit
    expect(fn.mock.calls[0]![0]).toBe('/api/connectors/routes')
    expect(init.method).toBe('PUT')
    expect(JSON.parse(String(init.body))).toEqual({ 'logs.search': 'logfile' })
    expect(res.routes['logs.search']).toBe('logfile')
  })

  it('路由切换预检使用 POST /api/connectors/routes/preflight 并提交能力与目标源', async () => {
    const preflight = {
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
      blockingReason: null
    }
    const fn = mockFetch({ code: 0, message: 'ok', data: preflight })
    const res = await api.connectors.preflightRoutes({ capability: 'logs.search', source: 'loki' })
    const init = fn.mock.calls[0]![1] as RequestInit
    expect(fn.mock.calls[0]![0]).toBe('/api/connectors/routes/preflight')
    expect(init.method).toBe('POST')
    expect(JSON.parse(String(init.body))).toEqual({ capability: 'logs.search', source: 'loki' })
    expect(res.switchable).toBe(true)
    expect(res.current.routeSource).toBe('ssh-log')
    expect(res.candidate.itemCount).toBe(3)
  })
})

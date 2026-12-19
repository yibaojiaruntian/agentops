import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useForensicsStore } from '@/stores/forensics'
import type { DiagnosisReport, EvidenceItem, FunnelView, TopologyView } from '@/types/forensics'

interface Route {
  ok?: boolean
  status?: number
  payload: unknown
}

/** 按请求路径分发的 fetch mock。 */
function mockFetchRoutes(routes: Record<string, Route>) {
  const fn = vi.fn(async (url: string, _init?: RequestInit) => {
    const key = String(url)
    const route = routes[key]
    if (!route) {
      return {
        ok: false,
        status: 404,
        json: async () => ({ code: 40400, message: '未定义接口 ' + key, data: null })
      }
    }
    return {
      ok: route.ok ?? true,
      status: route.status ?? 200,
      json: async () => route.payload
    }
  })
  vi.stubGlobal('fetch', fn)
  return fn
}

function report(): DiagnosisReport {
  return {
    id: 1,
    incidentId: 1,
    method: 'agent',
    verdict: 'likely',
    confidence: 'moderate',
    rootCauseService: 'product-service',
    faultType: 'cpu',
    explanation: 'product-service 的 span 均耗时 163.3ms，占该 span 总耗时 100%。',
    nextSteps: '扩容 product-service 并复核限流配置。',
    model: 'deepseek-chat',
    cost: 0.032433,
    durationMs: 12345,
    evidence: [
      {
        id: 'E01',
        evidenceType: 'trace',
        source: 'traces.json',
        locator: 'product-service | POST /product/stock/deduct | 自耗时(均)=163.3ms',
        observation: 'product-service 的 span 均耗时 163.3ms。',
        supports: 'support'
      }
    ],
    ruledOut: [{ item: '慢 SQL（slow_sql）', basis: 'metrics.csv 中 p50/p95/p99 全程无抬升。' }],
    notObtained: ['容器 CPU 配额上限未采集。'],
    createdAt: '2026-12-16T13:24:33'
  }
}

function evidence(): EvidenceItem[] {
  return [
    {
      id: 'E01',
      evidenceType: 'trace',
      source: 'traces.json',
      locator: 'product-service | POST /product/stock/deduct | 自耗时(均)=163.3ms',
      observation: 'product-service 的 span 均耗时 163.3ms。',
      supports: 'support'
    },
    {
      id: 'X1',
      evidenceType: 'metric',
      source: 'metrics.csv',
      locator: '慢 SQL（slow_sql）',
      observation: 'metrics.csv 中 p50/p95/p99 全程无抬升。',
      supports: 'rule_out'
    },
    {
      id: 'N1',
      evidenceType: 'runtime',
      source: 'docker stats',
      locator: '容器 CPU 配额上限',
      observation: '容器 CPU 配额上限、cgroup CPU throttling 计数未采集。',
      supports: 'not_obtained'
    }
  ]
}

function topology(): TopologyView {
  return {
    available: true,
    sampleDir: 'incident_20261216_132117',
    root: 'product-service',
    nodes: [
      { service: 'gateway-service', status: 'healthy', spanCount: 576, selfDurationMs: 2548.2 },
      { service: 'product-service', status: 'root', spanCount: 1203, selfDurationMs: 108531 }
    ],
    edges: [
      { from: 'gateway-service', to: 'product-service', callCount: 576, totalDurationMs: 368000, avgDurationMs: 638.9 }
    ],
    error: null
  }
}

function funnel(): FunnelView {
  return {
    stages: { raw: 4, stripped: 1, candidate: 1, candidateServices: 1, pending: 2 },
    items: [
      {
        id: 97,
        service: 'gateway-service',
        metric: 'p95_ms',
        value: 381.68,
        threshold: 200,
        status: 'resolved',
        receivedAt: '2026-12-16T13:21:17.188153',
        decision: 'candidate',
        reason: '根因服务本身'
      }
    ],
    conserved: true
  }
}

function routes(over: Record<string, Route> = {}): Record<string, Route> {
  return {
    '/api/incidents/1/report': { payload: { code: 0, message: 'ok', data: report() } },
    '/api/incidents/1/evidence': { payload: { code: 0, message: 'ok', data: evidence() } },
    '/api/incidents/1/topology': { payload: { code: 0, message: 'ok', data: topology() } },
    '/api/incidents/1/funnel': { payload: { code: 0, message: 'ok', data: funnel() } },
    ...over
  }
}

beforeEach(() => {
  setActivePinia(createPinia())
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('forensics store 取证数据加载', () => {
  it('四个接口都成功时一次性填满报告、证据、拓扑与漏斗', async () => {
    const fn = mockFetchRoutes(routes())
    const store = useForensicsStore()

    const pending = store.loadForensics(1)
    expect(store.loading).toBe(true)
    await pending

    expect(store.loading).toBe(false)
    expect(store.error).toBe('')
    expect(store.hasReport).toBe(true)
    expect(store.report?.rootCauseService).toBe('product-service')
    expect(store.report?.cost).toBe(0.032433)
    expect(store.evidence).toHaveLength(3)
    expect(store.topology?.available).toBe(true)
    expect(store.topology?.nodes).toHaveLength(2)
    expect(store.funnel?.stages.raw).toBe(4)

    const urls = fn.mock.calls.map((c) => String(c[0]))
    expect(urls).toContain('/api/incidents/1/report')
    expect(urls).toContain('/api/incidents/1/evidence')
    expect(urls).toContain('/api/incidents/1/topology')
    expect(urls).toContain('/api/incidents/1/funnel')
  })

  it('统计 getter 分别给出证据、排除项与未获取项数量', async () => {
    mockFetchRoutes(routes())
    const store = useForensicsStore()
    await store.loadForensics(1)

    expect(store.evidenceCount).toBe(1)
    expect(store.ruledOutCount).toBe(1)
    expect(store.notObtainedCount).toBe(1)
  })

  it('单个接口失败不影响其余接口的数据', async () => {
    mockFetchRoutes(
      routes({
        '/api/incidents/1/topology': {
          ok: false,
          status: 500,
          payload: { code: 50001, message: '拓扑服务不可用', data: null }
        }
      })
    )
    const store = useForensicsStore()
    await store.loadForensics(1)

    expect(store.topology).toBeNull()
    expect(store.report?.rootCauseService).toBe('product-service')
    expect(store.evidence).toHaveLength(3)
    expect(store.funnel?.stages.candidate).toBe(1)
    expect(store.error).toContain('服务拓扑加载失败：拓扑服务不可用')
  })

  it('多个接口失败时聚合错误信息且顺序稳定', async () => {
    mockFetchRoutes(
      routes({
        '/api/incidents/1/report': {
          ok: false,
          status: 500,
          payload: { code: 50001, message: '报告读取失败', data: null }
        },
        '/api/incidents/1/funnel': {
          ok: false,
          status: 500,
          payload: { code: 50002, message: '漏斗计算失败', data: null }
        }
      })
    )
    const store = useForensicsStore()
    await store.loadForensics(1)

    expect(store.error).toBe('诊断报告加载失败：报告读取失败；告警漏斗加载失败：漏斗计算失败')
    expect(store.partialErrors).toHaveLength(2)
    expect(store.report).toBeNull()
    expect(store.funnel).toBeNull()
    expect(store.topology?.available).toBe(true)
  })

  it('响应体 code 非 0 时把后端 message 写进错误信息', async () => {
    mockFetchRoutes(
      routes({
        '/api/incidents/1/evidence': {
          payload: { code: 40401, message: '证据不存在', data: null }
        }
      })
    )
    const store = useForensicsStore()
    await store.loadForensics(1)

    expect(store.evidence).toEqual([])
    expect(store.error).toContain('证据账本加载失败：证据不存在')
  })

  it('无报告时报告为 null，其余数据照常加载', async () => {
    mockFetchRoutes(
      routes({
        '/api/incidents/1/report': { payload: { code: 0, message: 'ok', data: null } }
      })
    )
    const store = useForensicsStore()
    await store.loadForensics(1)

    expect(store.hasReport).toBe(false)
    expect(store.report).toBeNull()
    expect(store.topology?.available).toBe(true)
  })

  it('clear 清空全部取证状态', async () => {
    mockFetchRoutes(routes())
    const store = useForensicsStore()
    await store.loadForensics(1)
    expect(store.hasReport).toBe(true)

    store.clear()

    expect(store.report).toBeNull()
    expect(store.evidence).toEqual([])
    expect(store.topology).toBeNull()
    expect(store.funnel).toBeNull()
    expect(store.error).toBe('')
    expect(store.loading).toBe(false)
  })
})

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useForensicsStore } from '@/stores/forensics'
import { api } from '@/api/client'
import type {
  DiagnosisReport,
  DiagnosisStep,
  EvidenceItem,
  FunnelView,
  TopologyView
} from '@/types/forensics'
import type { Incident } from '@/types/incident'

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

function steps(): DiagnosisStep[] {
  return [
    {
      id: 1,
      round: 1,
      title: '读取指标与日志',
      tool: 'query_metrics',
      summary: 'product-service CPU 持续高位。',
      evidenceRefs: 'E01,E02',
      origin: 'agent',
      createdAt: '2026-12-16T13:20:00'
    },
    {
      id: 2,
      round: 2,
      title: '生成诊断报告',
      tool: null,
      summary: '根因指向 product-service。',
      evidenceRefs: null,
      origin: 'reconstructed',
      createdAt: '2026-12-16T13:24:33'
    }
  ]
}

function routes(over: Record<string, Route> = {}): Record<string, Route> {
  return {
    '/api/incidents/1/report': { payload: { code: 0, message: 'ok', data: report() } },
    '/api/incidents/1/evidence': { payload: { code: 0, message: 'ok', data: evidence() } },
    '/api/incidents/1/topology': { payload: { code: 0, message: 'ok', data: topology() } },
    '/api/incidents/1/funnel': { payload: { code: 0, message: 'ok', data: funnel() } },
    '/api/incidents/1/steps': { payload: { code: 0, message: 'ok', data: steps() } },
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
    expect(store.steps).toHaveLength(2)
    expect(store.steps[0].tool).toBe('query_metrics')

    const urls = fn.mock.calls.map((c) => String(c[0]))
    expect(urls).toContain('/api/incidents/1/report')
    expect(urls).toContain('/api/incidents/1/evidence')
    expect(urls).toContain('/api/incidents/1/topology')
    expect(urls).toContain('/api/incidents/1/funnel')
    expect(urls).toContain('/api/incidents/1/steps')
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

  it('调查步骤加载失败时聚合错误并保持固定顺序', async () => {
    mockFetchRoutes(
      routes({
        '/api/incidents/1/steps': {
          ok: false,
          status: 500,
          payload: { code: 50003, message: '步骤读取失败', data: null }
        }
      })
    )
    const store = useForensicsStore()
    await store.loadForensics(1)

    expect(store.steps).toEqual([])
    expect(store.error).toBe('调查步骤加载失败：步骤读取失败')
    expect(store.error).toContain('调查步骤加载失败：')
  })

  it('clear 清空全部取证状态', async () => {
    mockFetchRoutes(routes())
    const store = useForensicsStore()
    await store.loadForensics(1)
    expect(store.hasReport).toBe(true)
    expect(store.steps).toHaveLength(2)

    store.clear()

    expect(store.report).toBeNull()
    expect(store.evidence).toEqual([])
    expect(store.topology).toBeNull()
    expect(store.funnel).toBeNull()
    expect(store.steps).toEqual([])
    expect(store.error).toBe('')
    expect(store.loading).toBe(false)
  })
})

describe('M4 API：调查步骤与人工复核', () => {
  it('api.forensics.steps 以 GET 请求 /api/incidents/{id}/steps', async () => {
    const fn = mockFetchRoutes({
      '/api/incidents/7/steps': { payload: { code: 0, message: 'ok', data: steps() } }
    })
    const data = await api.forensics.steps(7)

    expect(data).toHaveLength(2)
    expect(fn).toHaveBeenCalledTimes(1)
    const [url, init] = fn.mock.calls[0]
    expect(String(url)).toBe('/api/incidents/7/steps')
    expect((init as RequestInit).method).toBe('GET')
  })

  it('api.incidents.review 以 POST 提交 decision/note/reviewer 并返回 incident', async () => {
    const updated = {
      id: 7,
      reviewStatus: 'deviated',
      reviewNote: '实际是内存问题',
      reviewer: 'alice',
      reviewedAt: '2026-12-19 10:00:00'
    } as Incident
    const fn = mockFetchRoutes({
      '/api/incidents/7/review': {
        payload: { code: 0, message: 'ok', data: { incident: updated } }
      }
    })
    const payload = { decision: 'deviated' as const, note: '实际是内存问题', reviewer: 'alice' }
    const res = await api.incidents.review(7, payload)

    expect(res.incident.reviewStatus).toBe('deviated')
    const [url, init] = fn.mock.calls[0]
    expect(String(url)).toBe('/api/incidents/7/review')
    expect((init as RequestInit).method).toBe('POST')
    expect(JSON.parse(String((init as RequestInit).body))).toEqual(payload)
  })

  it('api.incidents.review 失败时抛出后端 message', async () => {
    mockFetchRoutes({
      '/api/incidents/7/review': {
        ok: false,
        status: 400,
        payload: { code: 40001, message: '事故尚无诊断报告，无法复核', data: null }
      }
    })
    await expect(api.incidents.review(7, { decision: 'accepted' })).rejects.toThrow(
      '事故尚无诊断报告，无法复核'
    )
  })
})

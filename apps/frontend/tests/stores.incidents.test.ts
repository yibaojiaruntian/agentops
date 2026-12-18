import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useIncidentsStore } from '@/stores/incidents'
import type { Incident, IncidentStatus } from '@/types/incident'

function envelope(data: unknown) {
  return { code: 0, message: 'ok', data }
}

interface MockResponse {
  ok: boolean
  status: number
  json: () => Promise<unknown>
}

/** 构造一个带调用记录的类型化 fetch mock。 */
function mockFetchSequence(responses: MockResponse[]) {
  let index = 0
  const fn = vi.fn(async (_url: string, _init?: RequestInit): Promise<MockResponse> => {
    const res = responses[Math.min(index, responses.length - 1)]!
    index += 1
    return res
  })
  vi.stubGlobal('fetch', fn)
  return fn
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

function incident(id: number, title: string, status: string): Incident {
  return {
    id,
    title,
    severity: 'high',
    urgency: 'medium',
    priority: 'P2',
    serviceName: 'order-service',
    status: status as IncidentStatus,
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

beforeEach(() => {
  setActivePinia(createPinia())
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('incidents store', () => {
  it('fetchIncidents 按后端 groups 填充分组并维护 loading 状态', async () => {
    const groups = {
      NEW: [incident(1, '新事故', 'NEW')],
      TRIAGED: [],
      INVESTIGATING: [incident(2, '诊断中事故', 'INVESTIGATING')],
      COMPLETED: [],
      FAILED: []
    }
    mockFetch(envelope({ total: 2, groups }))
    const store = useIncidentsStore()

    expect(store.listLoading).toBe(false)
    const pending = store.fetchIncidents()
    expect(store.listLoading).toBe(true)

    await pending
    expect(store.listLoading).toBe(false)
    expect(store.total).toBe(2)
    expect(store.groups.NEW).toHaveLength(1)
    expect(store.groups.NEW[0].title).toBe('新事故')
    expect(store.groups.INVESTIGATING).toHaveLength(1)
    expect(store.groups.COMPLETED).toEqual([])
    expect(store.groupList.map((g) => g.status)).toEqual([
      'NEW',
      'TRIAGED',
      'INVESTIGATING',
      'COMPLETED',
      'FAILED'
    ])
  })

  it('后端漏掉的分组补空数组', async () => {
    mockFetch(envelope({ total: 1, groups: { NEW: [incident(1, 'a', 'NEW')] } }))
    const store = useIncidentsStore()
    await store.fetchIncidents()
    expect(store.groups.FAILED).toEqual([])
    expect(store.groupList).toHaveLength(5)
  })

  it('接口失败时写入 error 并清空列表', async () => {
    mockFetch({ code: 50001, message: '服务不可用', data: null })
    const store = useIncidentsStore()
    await store.fetchIncidents()
    expect(store.listLoading).toBe(false)
    expect(store.listError).toBe('服务不可用')
    expect(store.total).toBe(0)
    expect(store.isEmpty).toBe(false)
  })

  it('fetchIncidentDetail 填充事故与告警', async () => {
    mockFetch(envelope({ incident: incident(4, '详情事故', 'NEW'), alerts: [{ id: 1, incidentId: 4, source: 'alertmanager', alertName: 'HighCPU', rawPayload: '{}', status: 'firing', receivedAt: '2026-12-18 10:01:00', resolvedAt: null, fingerprint: 'fp' }] }))
    const store = useIncidentsStore()
    await store.fetchIncidentDetail(4)
    expect(store.detailLoading).toBe(false)
    expect(store.detail?.title).toBe('详情事故')
    expect(store.alerts).toHaveLength(1)
    expect(store.alerts[0].alertName).toBe('HighCPU')
  })

  it('详情加载失败时写入 detailError', async () => {
    mockFetch({ code: 40401, message: '事故不存在', data: null })
    const store = useIncidentsStore()
    await store.fetchIncidentDetail(999)
    expect(store.detailError).toBe('事故不存在')
    expect(store.detail).toBeNull()
    expect(store.detailLoading).toBe(false)
  })

  it('createIncident 调用创建接口后刷新列表', async () => {
    const fn = mockFetchSequence([
      { ok: true, status: 200, json: async () => envelope({ incident: incident(5, '手动事故', 'NEW') }) },
      { ok: true, status: 200, json: async () => envelope({ total: 1, groups: { NEW: [incident(5, '手动事故', 'NEW')] } }) }
    ])

    const store = useIncidentsStore()
    const created = await store.createIncident({
      title: '手动事故',
      severity: 'medium',
      serviceName: 'order-service'
    })
    expect(created.id).toBe(5)
    expect(store.total).toBe(1)
    expect(store.groups.NEW).toHaveLength(1)
    expect(fn.mock.calls[0]![0]).toBe('/api/incidents')
  })

  it('updateIncidentStatus 调用 PATCH 并刷新列表', async () => {
    const fn = mockFetchSequence([
      { ok: true, status: 200, json: async () => envelope({ incident: incident(6, '流转事故', 'TRIAGED') }) },
      { ok: true, status: 200, json: async () => envelope({ total: 1, groups: { TRIAGED: [incident(6, '流转事故', 'TRIAGED')] } }) }
    ])

    const store = useIncidentsStore()
    await store.updateIncidentStatus(6, 'TRIAGED')
    expect(fn.mock.calls[0]![0]).toBe('/api/incidents/6/status')
    expect(String((fn.mock.calls[0]![1] as RequestInit).body)).toContain('"status":"TRIAGED"')
    expect(store.groups.TRIAGED).toHaveLength(1)
  })

  it('updateIncidentSummary 调用 PATCH 并更新当前详情', async () => {
    const fn = vi.fn(async (_url: string, _init?: RequestInit) => ({
      ok: true,
      status: 200,
      json: async () => envelope({ incident: { ...incident(8, '摘要事故', 'NEW'), summary: '已定位根因' } })
    }))
    vi.stubGlobal('fetch', fn)

    const store = useIncidentsStore()
    store.detail = incident(8, '摘要事故', 'NEW')
    await store.updateIncidentSummary(8, { summary: '已定位根因' })
    expect(fn.mock.calls[0]![0]).toBe('/api/incidents/8/summary')
    expect(store.detail?.summary).toBe('已定位根因')
  })
})

import { afterEach, describe, expect, it, vi } from 'vitest'
import { api } from '@/api/client'

function mockFetch(payload: unknown, ok = true, status = 200) {
  const fn = vi.fn(async (_url: string, _init?: RequestInit) => ({
    ok,
    status,
    json: async () => payload
  }))
  vi.stubGlobal('fetch', fn)
  return fn
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('api client 统一响应体', () => {
  it('code=0 时解包 data 返回', async () => {
    mockFetch({ code: 0, message: 'ok', data: { total: 1, groups: { NEW: [] } } })
    const res = await api.incidents.list()
    expect(res.total).toBe(1)
    expect(res.groups.NEW).toEqual([])
  })

  it('code 非 0 时抛出后端 message', async () => {
    mockFetch({ code: 40401, message: '事故不存在', data: null })
    await expect(api.incidents.detail(9)).rejects.toThrow('事故不存在')
  })

  it('HTTP 失败且无响应体时抛出状态码错误', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async (_url: string, _init?: RequestInit) => ({
        ok: false,
        status: 500,
        json: async () => {
          throw new Error('not json')
        }
      }))
    )
    await expect(api.incidents.list()).rejects.toThrow('HTTP 500')
  })

  it('列表接口带上 status 与 service 过滤参数', async () => {
    const fn = mockFetch({ code: 0, message: 'ok', data: { total: 0, groups: {} } })
    await api.incidents.list({ status: 'NEW', service: 'order-service' })
    const url = String(fn.mock.calls[0]![0])
    expect(url).toContain('/api/incidents?')
    expect(url).toContain('status=NEW')
    expect(url).toContain('service=order-service')
  })

  it('无过滤条件时不追加查询串', async () => {
    const fn = mockFetch({ code: 0, message: 'ok', data: { total: 0, groups: {} } })
    await api.incidents.list()
    expect(fn.mock.calls[0]![0]).toBe('/api/incidents')
  })

  it('创建事故使用 POST 并回传 incident', async () => {
    const fn = mockFetch({ code: 0, message: 'ok', data: { incident: { id: 7, title: 't' } } })
    const res = await api.incidents.create({
      title: 't',
      severity: 'high',
      serviceName: 'order-service'
    })
    expect(fn.mock.calls[0]![0]).toBe('/api/incidents')
    expect((fn.mock.calls[0]![1] as RequestInit).method).toBe('POST')
    expect(String((fn.mock.calls[0]![1] as RequestInit).body)).toContain('order-service')
    expect(res.incident.id).toBe(7)
  })

  it('状态流转与摘要更新使用 PATCH', async () => {
    const fn = mockFetch({ code: 0, message: 'ok', data: { incident: { id: 7 } } })
    await api.incidents.updateStatus(7, 'TRIAGED')
    await api.incidents.updateSummary(7, { summary: 's' })
    expect(fn.mock.calls[0]![0]).toBe('/api/incidents/7/status')
    expect((fn.mock.calls[0]![1] as RequestInit).method).toBe('PATCH')
    expect(fn.mock.calls[1]![0]).toBe('/api/incidents/7/summary')
    expect(String((fn.mock.calls[1]![1] as RequestInit).body)).toContain('"summary":"s"')
  })

  it('告警列表按 incidentId 查询', async () => {
    const fn = mockFetch({ code: 0, message: 'ok', data: { alerts: [] } })
    await api.alerts.list(12)
    expect(fn.mock.calls[0]![0]).toBe('/api/alerts?incidentId=12')
  })

  it('webhook 受理告警返回 incidentId 与 alertCount', async () => {
    mockFetch({ code: 0, message: 'ok', data: { incidentId: 3, incident: { id: 3 }, alertCount: 2 } })
    const res = await api.webhook.alertmanager({ alerts: [] })
    expect(res.incidentId).toBe(3)
    expect(res.alertCount).toBe(2)
  })
})

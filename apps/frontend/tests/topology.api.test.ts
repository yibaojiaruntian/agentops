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

describe('api topology 封装', () => {
  it('查询当前拓扑与同步状态', async () => {
    const fn = mockFetch({
      code: 0,
      message: 'ok',
      data: {
        version: { id: 1, versionNo: 1, effectiveFrom: '2026-12-19 20:00:00', source: 'seed', nodes: [], edges: [] },
        sync: { lastStatus: 'success', lastMessage: 'ok' }
      }
    })
    const res = await api.topology.current()
    expect(fn.mock.calls[0]![0]).toBe('/api/topology/current')
    expect(res.version.versionNo).toBe(1)
    expect(res.sync.lastStatus).toBe('success')
  })

  it('保存人工拓扑使用 PUT 并发送节点与边', async () => {
    const fn = mockFetch({
      code: 0,
      message: 'ok',
      data: {
        version: { id: 2, versionNo: 2, effectiveFrom: '2026-12-19 21:00:00', source: 'manual', nodes: [], edges: [] },
        sync: {}
      }
    })
    await api.topology.save({
      nodes: [{ serviceName: 'gateway-service', kind: 'business', locked: false, active: true }],
      edges: [{ fromService: 'gateway-service', toService: 'product-service', locked: false }],
      note: '备注'
    })
    expect(fn.mock.calls[0]![0]).toBe('/api/topology/current')
    expect((fn.mock.calls[0]![1] as RequestInit).method).toBe('PUT')
    const body = String((fn.mock.calls[0]![1] as RequestInit).body)
    expect(body).toContain('"serviceName":"gateway-service"')
    expect(body).toContain('"fromService":"gateway-service"')
    expect(body).toContain('"note":"备注"')
  })

  it('历史版本、同步与回滚路径和 HTTP 方法正确', async () => {
    const fn = mockFetch({ code: 0, message: 'ok', data: [] })
    await api.topology.versions()
    expect(fn.mock.calls[0]![0]).toBe('/api/topology/versions')

    vi.stubGlobal(
      'fetch',
      vi.fn(async (_url: string, _init?: RequestInit) => ({
        ok: true,
        status: 200,
        json: async () => ({
          code: 0,
          message: 'ok',
          data: { changed: false, added: 0, deactivated: 0, reactivated: 0, discovered: [], message: '无变化' }
        })
      }))
    )
    const fn2 = vi.mocked(globalThis.fetch)
    const sync = await api.topology.sync()
    expect(fn2.mock.calls[0]![0]).toBe('/api/topology/sync')
    expect((fn2.mock.calls[0]![1] as RequestInit).method).toBe('POST')
    expect(sync.changed).toBe(false)

    vi.stubGlobal(
      'fetch',
      vi.fn(async (_url: string, _init?: RequestInit) => ({
        ok: true,
        status: 200,
        json: async () => ({
          code: 0,
          message: 'ok',
          data: { version: { id: 3, versionNo: 3, source: 'rollback' }, sync: {} }
        })
      }))
    )
    const fn3 = vi.mocked(globalThis.fetch)
    await api.topology.rollback(2)
    expect(fn3.mock.calls[0]![0]).toBe('/api/topology/versions/2/rollback')
    expect((fn3.mock.calls[0]![1] as RequestInit).method).toBe('POST')
  })

  it('候选导入/列表/详情/确认/丢弃的路径与请求体正确', async () => {
    const fn = mockFetch({
      code: 0,
      message: 'ok',
      data: {
        id: 7, source: 'kubernetes', status: 'pending', createdAt: '2026-12-23 10:00:00',
        baselineVersionNo: 1,
        diff: { addedNodes: [], reactivatedNodes: [], changedNodes: [], deactivatedNodes: [], blockedNodes: [], addedEdges: [], retainedEdges: [] }
      }
    })
    await api.topology.importCandidate({
      source: 'kubernetes',
      note: '集群探测',
      nodes: [{ serviceName: 'order-service', kind: 'business' }],
      edges: [{ fromService: 'order-service', toService: 'search-service' }]
    })
    expect(fn.mock.calls[0]![0]).toBe('/api/topology/candidates')
    expect((fn.mock.calls[0]![1] as RequestInit).method).toBe('POST')
    const body = String((fn.mock.calls[0]![1] as RequestInit).body)
    expect(body).toContain('"source":"kubernetes"')
    expect(body).toContain('"serviceName":"order-service"')
    expect(body).toContain('"fromService":"order-service"')

    vi.stubGlobal(
      'fetch',
      vi.fn(async (_url: string, _init?: RequestInit) => ({ ok: true, status: 200, json: async () => ({ code: 0, message: 'ok', data: [] }) }))
    )
    const fn2 = vi.mocked(globalThis.fetch)
    await api.topology.candidates()
    expect(fn2.mock.calls[0]![0]).toBe('/api/topology/candidates')
    await api.topology.candidates('pending')
    expect(fn2.mock.calls[1]![0]).toBe('/api/topology/candidates?status=pending')

    await api.topology.candidate(7)
    expect(fn2.mock.calls[2]![0]).toBe('/api/topology/candidates/7')

    await api.topology.confirmCandidate(7, {
      applyAddedNodes: true,
      applyDeactivatedNodes: false,
      excludeNodes: ['notify-service'],
      excludeEdges: ['order-service->search-service'],
      note: '只加不改'
    })
    expect(fn2.mock.calls[3]![0]).toBe('/api/topology/candidates/7/confirm')
    expect((fn2.mock.calls[3]![1] as RequestInit).method).toBe('POST')
    const confirmBody = String((fn2.mock.calls[3]![1] as RequestInit).body)
    expect(confirmBody).toContain('"applyAddedNodes":true')
    expect(confirmBody).toContain('"applyDeactivatedNodes":false')
    expect(confirmBody).toContain('"excludeNodes":["notify-service"]')
    expect(confirmBody).toContain('"excludeEdges":["order-service->search-service"]')

    await api.topology.discardCandidate(7)
    expect(fn2.mock.calls[4]![0]).toBe('/api/topology/candidates/7/discard')
    expect((fn2.mock.calls[4]![1] as RequestInit).method).toBe('POST')
  })

  it('同步失败抛出后端可读消息', async () => {
    mockFetch({ code: 40001, message: '部署同步失败：SSH 发现命令超时（15 秒）', data: null }, false, 400)
    await expect(api.topology.sync()).rejects.toThrow('部署同步失败：SSH 发现命令超时（15 秒）')
  })
})

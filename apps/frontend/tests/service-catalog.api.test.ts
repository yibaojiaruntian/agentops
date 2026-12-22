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

const CATALOG = {
  versionNo: 2,
  versionSource: 'manual',
  effectiveFrom: '2026-12-19 21:00:00',
  services: [
    {
      serviceName: 'order-service',
      displayName: '订单服务',
      kind: 'business',
      source: 'seed',
      locked: false,
      firstSeenAt: '2026-12-19 20:00:00',
      lastSeenAt: null,
      mappings: [
        { id: 1, serviceName: 'order-service', adapterType: 'prometheus', labelKey: 'app', labelValue: 'order', updatedAt: '2026-12-22 13:00:00' }
      ]
    }
  ],
  availableAdapters: ['prometheus']
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('api client 服务目录接口', () => {
  it('目录读取使用 GET /api/service-catalog 并解包 data', async () => {
    const fn = mockFetch({ code: 0, message: 'ok', data: CATALOG })
    const res = await api.serviceCatalog.catalog()
    expect(fn.mock.calls[0]![0]).toBe('/api/service-catalog')
    expect((fn.mock.calls[0]![1] as RequestInit).method).toBe('GET')
    expect(res.versionNo).toBe(2)
    expect(res.services[0]!.serviceName).toBe('order-service')
    expect(res.services[0]!.mappings[0]!.labelKey).toBe('app')
    expect(res.availableAdapters).toEqual(['prometheus'])
  })

  it('服务映射读取使用 GET /api/service-catalog/services/{name}/mappings 并对名称编码', async () => {
    const fn = mockFetch({
      code: 0,
      message: 'ok',
      data: [{ id: 1, serviceName: 'order-service', adapterType: 'prometheus', labelKey: 'app', labelValue: 'order' }]
    })
    const res = await api.serviceCatalog.mappings('order service/x')
    expect(fn.mock.calls[0]![0]).toBe('/api/service-catalog/services/order%20service%2Fx/mappings')
    expect(res).toHaveLength(1)
  })

  it('保存映射使用 POST /api/service-catalog/mappings 并提交四字段', async () => {
    const fn = mockFetch({
      code: 0,
      message: 'ok',
      data: { id: 9, serviceName: 'order-service', adapterType: 'prometheus', labelKey: 'app', labelValue: 'order-v2' }
    })
    const saved = await api.serviceCatalog.save({
      serviceName: 'order-service',
      adapterType: 'prometheus',
      labelKey: 'app',
      labelValue: 'order-v2'
    })
    const init = fn.mock.calls[0]![1] as RequestInit
    expect(fn.mock.calls[0]![0]).toBe('/api/service-catalog/mappings')
    expect(init.method).toBe('POST')
    expect(JSON.parse(String(init.body))).toEqual({
      serviceName: 'order-service',
      adapterType: 'prometheus',
      labelKey: 'app',
      labelValue: 'order-v2'
    })
    expect(saved.id).toBe(9)
  })

  it('删除映射使用 DELETE /api/service-catalog/mappings/{id}', async () => {
    const fn = mockFetch({ code: 0, message: 'ok', data: null })
    await api.serviceCatalog.remove(7)
    expect(fn.mock.calls[0]![0]).toBe('/api/service-catalog/mappings/7')
    expect((fn.mock.calls[0]![1] as RequestInit).method).toBe('DELETE')
  })

  it('接口 code 非 0 时抛出后端 message', async () => {
    mockFetch({ code: 40001, message: '标签值不能包含引号、换行或反斜杠', data: null })
    await expect(
      api.serviceCatalog.save({ serviceName: 's', adapterType: 'a', labelKey: 'k', labelValue: 'v' })
    ).rejects.toThrow('标签值不能包含引号、换行或反斜杠')
  })
})

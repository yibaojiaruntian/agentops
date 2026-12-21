import { afterEach, describe, expect, it, vi } from 'vitest'
import { api } from '@/api/client'
import type { OnboardingView } from '@/types/onboarding'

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

describe('api client 首次引导接口', () => {
  it('获取引导状态解包 data', async () => {
    const view: OnboardingView = {
      completed: false,
      connectors: { ready: true, total: 10, connected: 1, hint: '连接器已就绪' },
      topology: { ready: false, versionNo: 1, nodeCount: 6, edgeCount: 7, source: 'seed', hint: '种子拓扑待确认' }
    }
    const fn = mockFetch({ code: 0, message: 'ok', data: view })
    const res = await api.onboarding.status()
    expect(fn.mock.calls[0]![0]).toBe('/api/onboarding')
    expect(res.completed).toBe(false)
    expect(res.connectors.connected).toBe(1)
    expect(res.topology.source).toBe('seed')
  })

  it('引导状态接口失败时抛出后端 message', async () => {
    mockFetch({ code: 50003, message: '引导状态不可用', data: null })
    await expect(api.onboarding.status()).rejects.toThrow('引导状态不可用')
  })
})

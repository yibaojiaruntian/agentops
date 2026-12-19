import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import TopologyPage from '@/pages/TopologyPage.vue'
import type { TopologyCurrentView, TopologyVersionView } from '@/types/topology'

function node(over: Partial<TopologyVersionView['nodes'][number]> = {}) {
  return {
    serviceName: 'gateway-service',
    displayName: null,
    kind: 'business',
    source: 'seed',
    locked: false,
    active: true,
    firstSeenAt: '2026-12-19 20:00:00',
    lastSeenAt: null,
    ...over
  }
}

function edge(over: Partial<TopologyVersionView['edges'][number]> = {}) {
  return {
    fromService: 'gateway-service',
    toService: 'product-service',
    source: 'seed',
    locked: false,
    ...over
  }
}

const V1: TopologyVersionView = {
  id: 1,
  versionNo: 1,
  effectiveFrom: '2026-12-19 20:00:00',
  source: 'seed',
  note: '初始实验床拓扑',
  createdAt: '2026-12-19 20:00:00',
  nodes: [
    node(),
    node({ serviceName: 'product-service' })
  ],
  edges: [edge()]
}

const V2: TopologyVersionView = {
  id: 2,
  versionNo: 2,
  effectiveFrom: '2026-12-19 21:00:00',
  source: 'manual',
  note: '人工维护新增外部依赖',
  createdAt: '2026-12-19 21:00:00',
  nodes: [
    node({ displayName: '网关' }),
    node({ serviceName: 'product-service', displayName: '商品服务' }),
    node({ serviceName: 'custom-db', displayName: '外部库', kind: 'external', source: 'manual' })
  ],
  edges: [
    edge({ locked: true }),
    edge({ toService: 'custom-db', source: 'manual' })
  ]
}

const V3: TopologyVersionView = {
  ...V2,
  id: 3,
  versionNo: 3,
  source: 'manual',
  note: '新增测试节点',
  createdAt: '2026-12-19 21:30:00',
  nodes: [...V2.nodes, node({ serviceName: 'new-svc', source: 'manual' })],
  edges: [...V2.edges, edge({ fromService: 'gateway-service', toService: 'new-svc', source: 'manual' })]
}

const CURRENT: TopologyCurrentView = {
  version: V2,
  sync: {
    lastAttemptAt: '2026-12-19 21:05:00',
    lastSuccessAt: '2026-12-19 21:05:00',
    lastStatus: 'success',
    lastMessage: '部署无结构变化（发现 6 个服务）'
  }
}

const SYNC_RESULT = {
  changed: true,
  added: 1,
  deactivated: 0,
  reactivated: 0,
  discovered: ['gateway-service', 'product-service', 'custom-db', 'new-svc'],
  message: '部署同步：发现 4 个服务，新增 1'
}

function jsonResponse(data: unknown, ok = true, status = 200) {
  return { ok, status, json: async () => ({ code: ok ? 0 : 40001, message: ok ? 'ok' : String(data), data: ok ? data : null }) }
}

function envelope(data: unknown) {
  return { code: 0, message: 'ok', data }
}

function setupFetch(options: { current?: unknown; versions?: unknown; saveData?: unknown; syncData?: unknown; rollbackData?: unknown } = {}) {
  const calls: Array<{ url: string; method: string; body: any }> = []
  const fn = vi.fn(async (url: string, init?: RequestInit) => {
    const method = init?.method || 'GET'
    const body = init?.body ? JSON.parse(String(init.body)) : null
    calls.push({ url, method, body })
    if (url === '/api/topology/current' && method === 'GET') {
      return { ok: true, status: 200, json: async () => envelope(options.current ?? CURRENT) }
    }
    if (url === '/api/topology/versions' && method === 'GET') {
      return { ok: true, status: 200, json: async () => envelope(options.versions ?? [V2, V1]) }
    }
    if (url === '/api/topology/current' && method === 'PUT') {
      return { ok: true, status: 200, json: async () => envelope(options.saveData ?? { version: V3, sync: CURRENT.sync }) }
    }
    if (url === '/api/topology/sync' && method === 'POST') {
      return { ok: true, status: 200, json: async () => envelope(options.syncData ?? SYNC_RESULT) }
    }
    if (url.startsWith('/api/topology/versions/') && url.endsWith('/rollback')) {
      const fallback = { version: { ...V1, id: 3, versionNo: 3, source: 'rollback', note: '回滚到版本 v1' }, sync: CURRENT.sync }
      return { ok: true, status: 200, json: async () => envelope(options.rollbackData ?? fallback) }
    }
    throw new Error('unexpected ' + method + ' ' + url)
  })
  vi.stubGlobal('fetch', fn)
  return { fn, calls }
}

async function mountPage() {
  const wrapper = mount(TopologyPage, {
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

describe('TopologyPage 服务拓扑管理', () => {
  it('展示当前版本、同步状态、节点边草稿与历史版本', async () => {
    setupFetch()
    const wrapper = await mountPage()

    const text = wrapper.text()
    expect(text).toContain('服务拓扑')
    expect(text).toContain('当前版本')
    expect(text).toContain('v2')
    expect(text).toContain('人工维护')
    expect(text).toContain('2026-12-19 21:00:00')
    expect(text).toContain('人工维护新增外部依赖')
    expect(text).toContain('部署同步状态')
    expect(text).toContain('成功')
    expect(text).toContain('部署无结构变化（发现 6 个服务）')
    expect(text).toContain('custom-db')
    const displayValues = wrapper
      .findAll('.nodes-table input[placeholder="显示名"]')
      .map((i) => (i.element as HTMLInputElement).value)
    expect(displayValues).toContain('外部库')
    expect(text).toContain('历史版本')
    expect(text).toContain('初始实验床拓扑')

    expect(wrapper.findAll('.nodes-table .el-table__row')).toHaveLength(3)
    expect(wrapper.findAll('.edges-table .el-table__row')).toHaveLength(2)
    expect(wrapper.findAll('.versions-table .el-table__row')).toHaveLength(2)
    expect(wrapper.text()).toContain('恢复此版本')
    wrapper.unmount()
  })

  it('新增节点与依赖边后保存发送 PUTPayload 并提示新版本', async () => {
    const { calls } = setupFetch()
    const wrapper = await mountPage()

    const addNodeBtn = wrapper.findAll('button').find((b) => b.text() === '新增节点')
    expect(addNodeBtn).toBeTruthy()
    await addNodeBtn!.trigger('click')
    await flushPromises()

    const nameInputs = wrapper.findAll('.nodes-table input[placeholder="服务名"]')
    expect(nameInputs.length).toBe(1)
    await nameInputs[0]!.setValue('new-svc')

    const addEdgeBtn = wrapper.findAll('button').find((b) => b.text() === '新增依赖边')
    await addEdgeBtn!.trigger('click')
    await flushPromises()

    const fromInputs = wrapper.findAll('.edges-table input[placeholder="来源服务"]')
    const toInputs = wrapper.findAll('.edges-table input[placeholder="目标服务"]')
    await fromInputs[fromInputs.length - 1]!.setValue('gateway-service')
    await toInputs[toInputs.length - 1]!.setValue('new-svc')

    await wrapper.find('input[placeholder="版本备注（可选）"]').setValue('新增测试节点')

    const saveBtn = wrapper.findAll('button').find((b) => b.text() === '保存为新版本')
    expect(saveBtn).toBeTruthy()
    await saveBtn!.trigger('click')
    await flushPromises()

    const put = calls.find((c) => c.method === 'PUT')
    expect(put).toBeTruthy()
    expect(put!.url).toBe('/api/topology/current')
    expect(put!.body.note).toBe('新增测试节点')
    expect(put!.body.nodes).toHaveLength(4)
    expect(put!.body.nodes.some((n: any) => n.serviceName === 'new-svc' && n.kind === 'business')).toBe(true)
    expect(put!.body.edges).toHaveLength(3)
    expect(
      put!.body.edges.some((e: any) => e.fromService === 'gateway-service' && e.toService === 'new-svc')
    ).toBe(true)
    expect(wrapper.text()).toContain('已保存为新版本 v3')
    wrapper.unmount()
  })

  it('同步服务器部署展示结果并刷新当前版本', async () => {
    const { calls } = setupFetch()
    const wrapper = await mountPage()

    const syncBtn = wrapper.findAll('button').find((b) => b.text() === '同步服务器部署')
    expect(syncBtn).toBeTruthy()
    await syncBtn!.trigger('click')
    await flushPromises()

    const syncCall = calls.find((c) => c.url === '/api/topology/sync')
    expect(syncCall).toBeTruthy()
    expect(syncCall!.method).toBe('POST')
    const text = wrapper.text()
    expect(text).toContain('部署同步：发现 4 个服务，新增 1')
    expect(text).toContain('发现 4 个服务（新增 1、下线 0、恢复 0）')
    expect(text).toContain('已生成新版本')
    wrapper.unmount()
  })

  it('同步失败时展示可读错误', async () => {
    const calls: Array<{ url: string; method: string }> = []
    const fn = vi.fn(async (url: string, init?: RequestInit) => {
      const method = init?.method || 'GET'
      calls.push({ url, method })
      if (url === '/api/topology/current' && method === 'GET') {
        return { ok: true, status: 200, json: async () => envelope(CURRENT) }
      }
      if (url === '/api/topology/versions') {
        return { ok: true, status: 200, json: async () => envelope([V2, V1]) }
      }
      if (url === '/api/topology/sync') {
        return {
          ok: false,
          status: 400,
          json: async () => ({ code: 40001, message: '部署同步失败：SSH 发现命令超时（15 秒）', data: null })
        }
      }
      throw new Error('unexpected ' + url)
    })
    vi.stubGlobal('fetch', fn)
    const wrapper = await mountPage()

    const syncBtn = wrapper.findAll('button').find((b) => b.text() === '同步服务器部署')
    await syncBtn!.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('操作失败')
    expect(wrapper.text()).toContain('部署同步失败：SSH 发现命令超时（15 秒）')
    // 失败后会刷新当前同步状态，但保留草稿
    expect(calls.filter((c) => c.url === '/api/topology/current').length).toBe(2)
    expect(wrapper.findAll('.nodes-table .el-table__row')).toHaveLength(3)
    wrapper.unmount()
  })

  it('恢复历史版本调用回滚接口并提示结果', async () => {
    const { calls } = setupFetch()
    const wrapper = await mountPage()

    const buttons = wrapper.findAll('.versions-table button').filter((b) => b.text().includes('恢复此版本'))
    expect(buttons).toHaveLength(2)
    await buttons[1]!.trigger('click')
    await flushPromises()

    const rollback = calls.find((c) => c.url.startsWith('/api/topology/versions/') && c.url.endsWith('/rollback'))
    expect(rollback).toBeTruthy()
    expect(rollback!.url).toBe('/api/topology/versions/1/rollback')
    expect(rollback!.method).toBe('POST')
    expect(wrapper.text()).toContain('已恢复到版本 v1')
    wrapper.unmount()
  })

  it('加载失败展示错误信息并可重试', async () => {
    let attempts = 0
    const fn = vi.fn(async (url: string) => {
      if (url === '/api/topology/versions') {
        return { ok: true, status: 200, json: async () => envelope(attempts === 0 ? [] : [V2, V1]) }
      }
      if (url === '/api/topology/current') {
        attempts += 1
        if (attempts === 1) {
          return { ok: false, status: 500, json: async () => { throw new Error('not json') } }
        }
        return { ok: true, status: 200, json: async () => envelope(CURRENT) }
      }
      throw new Error('unexpected ' + url)
    })
    vi.stubGlobal('fetch', fn)
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('服务拓扑加载失败')
    expect(wrapper.text()).toContain('HTTP 500')

    const retry = wrapper.findAll('button').find((b) => b.text() === '重试')
    expect(retry).toBeTruthy()
    await retry!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('当前版本')
    wrapper.unmount()
  })

  it('加载中展示骨架屏，空拓扑展示空态', async () => {
    let resolveCurrent: (v: unknown) => void = () => {}
    const pending = new Promise((r) => {
      resolveCurrent = r
    })
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string) => {
        if (url === '/api/topology/current') {
          await pending
          return { ok: true, status: 200, json: async () => envelope(null) }
        }
        return { ok: true, status: 200, json: async () => envelope([]) }
      })
    )
    const wrapper = mount(TopologyPage, {
      global: { plugins: [createPinia(), ElementPlus] },
      attachTo: document.body
    })
    await flushPromises()
    expect(wrapper.find('.el-skeleton').exists()).toBe(true)

    resolveCurrent(undefined)
    await flushPromises()
    expect(wrapper.find('.el-skeleton').exists()).toBe(false)
    expect(wrapper.text()).toContain('暂无服务拓扑版本')
    wrapper.unmount()
  })
})

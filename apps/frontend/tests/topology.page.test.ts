import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import TopologyPage from '@/pages/TopologyPage.vue'
import { useAuthStore } from '@/stores/auth'
import type { TopologyCandidateView, TopologyCurrentView, TopologyVersionView } from '@/types/topology'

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

const CANDIDATE: TopologyCandidateView = {
  id: 7,
  source: 'kubernetes',
  note: '集群探测',
  status: 'pending',
  appliedVersionId: null,
  createdAt: '2026-12-23 10:00:00',
  baselineVersionNo: 2,
  diff: {
    addedNodes: [
      { serviceName: 'search-service', displayName: '搜索', kind: 'business', baselineKind: null, reason: '新增服务' }
    ],
    reactivatedNodes: [
      { serviceName: 'user-service', displayName: null, kind: 'business', baselineKind: 'business', reason: '基线中为非活跃' }
    ],
    changedNodes: [
      { serviceName: 'product-service', displayName: '商品服务', kind: 'middleware', baselineKind: 'business', reason: 'kind 变化' }
    ],
    deactivatedNodes: [
      { serviceName: 'notify-service', displayName: null, kind: 'business', baselineKind: 'business', reason: '候选未包含，建议下线' }
    ],
    blockedNodes: [
      { serviceName: 'gateway-service', displayName: '网关', kind: 'business', baselineKind: 'business', reason: '已锁定，不可自动下线' }
    ],
    addedEdges: [
      { fromService: 'order-service', toService: 'search-service', key: 'order-service->search-service' }
    ],
    retainedEdges: [
      { fromService: 'gateway-service', toService: 'product-service', key: 'gateway-service->product-service' }
    ]
  }
}

function setupFetch(options: {
  current?: unknown
  versions?: unknown
  saveData?: unknown
  syncData?: unknown
  rollbackData?: unknown
  candidates?: TopologyCandidateView[]
  candidateDetail?: unknown
  importData?: unknown
  confirmData?: unknown
  discardData?: unknown
} = {}) {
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
    if (url === '/api/topology/candidates' && method === 'GET') {
      return { ok: true, status: 200, json: async () => envelope(options.candidates ?? [CANDIDATE]) }
    }
    if (url === '/api/topology/candidates' && method === 'POST') {
      return { ok: true, status: 200, json: async () => envelope(options.importData ?? CANDIDATE) }
    }
    if (url === '/api/topology/candidates/7' && method === 'GET') {
      return { ok: true, status: 200, json: async () => envelope(options.candidateDetail ?? CANDIDATE) }
    }
    if (url === '/api/topology/candidates/7/confirm' && method === 'POST') {
      const version = { ...V2, id: 9, versionNo: 9, source: 'candidate', note: '确认外部候选' }
      return {
        ok: true,
        status: 200,
        json: async () => envelope(options.confirmData ?? { candidate: { ...CANDIDATE, status: 'applied', appliedVersionId: 9 }, version })
      }
    }
    if (url === '/api/topology/candidates/7/discard' && method === 'POST') {
      return { ok: true, status: 200, json: async () => envelope(options.discardData ?? { ...CANDIDATE, status: 'discarded' }) }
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

function dialogByTitle(title: string) {
  return Array.from(document.body.querySelectorAll('.el-dialog')).find(
    (el) => el.querySelector('.el-dialog__title')?.textContent?.trim() === title
  ) as HTMLElement | undefined
}

function dialogButton(dialog: HTMLElement, label: string) {
  return Array.from(dialog.querySelectorAll('button')).find(
    (b) => b.textContent?.trim() === label
  ) as HTMLButtonElement | undefined
}

function formItemField(dialog: HTMLElement, label: string) {
  const item = Array.from(dialog.querySelectorAll('.el-form-item')).find(
    (el) => el.querySelector('.el-form-item__label')?.textContent?.includes(label)
  )
  return (item?.querySelector('textarea') || item?.querySelector('input')) as
    | HTMLTextAreaElement
    | HTMLInputElement
    | null
}

function typeInto(el: HTMLInputElement | HTMLTextAreaElement, value: string) {
  el.value = value
  el.dispatchEvent(new Event('input'))
}

async function openCandidateDetail(wrapper: Awaited<ReturnType<typeof mountPage>>, index = 0) {
  const buttons = wrapper.findAll('.candidates-table button').filter((b) => b.text() === '查看差异')
  expect(buttons.length).toBeGreaterThan(index)
  await buttons[index]!.trigger('click')
  await flushPromises()
  const dialog = dialogByTitle('候选差异确认')
  expect(dialog).toBeTruthy()
  return dialog!
}

describe('TopologyPage 外部候选拓扑', () => {
  it('候选列表展示状态与差异摘要', async () => {
    setupFetch()
    const wrapper = await mountPage()

    const text = wrapper.text()
    expect(text).toContain('外部候选')
    expect(text).toContain('外部源只提候选')
    expect(wrapper.findAll('.candidates-table .el-table__row')).toHaveLength(1)
    expect(text).toContain('kubernetes')
    expect(text).toContain('待确认')
    expect(text).toContain('集群探测')
    expect(text).toContain('新增 1')
    expect(text).toContain('受保护 1')
    wrapper.unmount()
  })

  it('导入弹窗校验来源与 JSON，通过后提交并打开差异确认', async () => {
    const { calls } = setupFetch()
    const wrapper = await mountPage()

    const importBtn = wrapper.findAll('button').find((b) => b.text() === '导入外部候选')
    expect(importBtn).toBeTruthy()
    await importBtn!.trigger('click')
    await flushPromises()

    expect(dialogByTitle('导入外部候选')).toBeTruthy()

    // 缺少来源
    await dialogButton(dialogByTitle('导入外部候选')!, '提交候选')!.click()
    await flushPromises()
    expect(dialogByTitle('导入外部候选')!.textContent).toContain('请填写候选来源')

    typeInto(formItemField(dialogByTitle('导入外部候选')!, '来源')!, 'kubernetes')
    await flushPromises()

    // JSON 非法
    typeInto(formItemField(dialogByTitle('导入外部候选')!, '候选 JSON')!, '{bad json')
    await flushPromises()
    await dialogButton(dialogByTitle('导入外部候选')!, '提交候选')!.click()
    await flushPromises()
    expect(dialogByTitle('导入外部候选')!.textContent).toContain('候选 JSON 解析失败')
    expect(calls.some((c) => c.url === '/api/topology/candidates' && c.method === 'POST')).toBe(false)

    // JSON 合法
    typeInto(
      formItemField(dialogByTitle('导入外部候选')!, '候选 JSON')!,
      JSON.stringify({
        nodes: [{ serviceName: 'search-service', kind: 'business' }],
        edges: [{ fromService: 'order-service', toService: 'search-service' }]
      })
    )
    await flushPromises()
    await dialogButton(dialogByTitle('导入外部候选')!, '提交候选')!.click()
    await flushPromises()

    const importCall = calls.find((c) => c.url === '/api/topology/candidates' && c.method === 'POST')
    expect(importCall).toBeTruthy()
    expect(importCall!.body.source).toBe('kubernetes')
    expect(importCall!.body.nodes).toHaveLength(1)
    expect(importCall!.body.edges[0].fromService).toBe('order-service')

    const detail = dialogByTitle('候选差异确认')
    expect(detail).toBeTruthy()
    expect(detail!.textContent).toContain('新增服务')
    wrapper.unmount()
  })

  it('差异按分组展示，受保护与保留边只展示不可勾选', async () => {
    setupFetch()
    const wrapper = await mountPage()
    const dialog = await openCandidateDetail(wrapper)

    const text = dialog.textContent || ''
    expect(text).toContain('新增服务（1）')
    expect(text).toContain('建议恢复（1）')
    expect(text).toContain('属性变化（1）')
    expect(text).toContain('建议下线（1）')
    expect(text).toContain('search-service')
    expect(text).toContain('业务服务 → 中间件')
    expect(text).toContain('受保护不可自动下线（1）')
    expect(text).toContain('gateway-service')
    expect(text).toContain('已锁定，不可自动下线')
    expect(text).toContain('新增依赖边（1）')
    expect(text).toContain('order-service → search-service')
    expect(text).toContain('保留的现有边（1）')

    // 可勾选项 = 4 个可选节点 + 1 条新增边；受保护节点没有复选框
    expect(dialog.querySelectorAll('.el-checkbox').length).toBe(5)
    wrapper.unmount()
  })

  it('取消勾选与关闭分组开关后确认，请求体携带排除项与开关', async () => {
    const { calls } = setupFetch()
    const wrapper = await mountPage()
    const dialog = await openCandidateDetail(wrapper)

    const notifyCheckbox = Array.from(dialog.querySelectorAll('.el-checkbox')).find((el) =>
      el.textContent?.includes('notify-service')
    ) as HTMLElement | undefined
    expect(notifyCheckbox).toBeTruthy()
    ;(notifyCheckbox!.querySelector('input') as HTMLInputElement).click()
    await flushPromises()

    const switches = Array.from(dialog.querySelectorAll('.el-switch'))
    expect(switches.length).toBe(5)
    ;((switches[switches.length - 1] as HTMLElement).querySelector('input') as HTMLInputElement).click()
    await flushPromises()

    await dialogButton(dialog, '确认应用')!.click()
    await flushPromises()

    const confirmCall = calls.find((c) => c.url === '/api/topology/candidates/7/confirm')
    expect(confirmCall).toBeTruthy()
    expect(confirmCall!.method).toBe('POST')
    expect(confirmCall!.body.applyAddedNodes).toBe(true)
    expect(confirmCall!.body.applyAddedEdges).toBe(false)
    expect(confirmCall!.body.excludeNodes).toContain('notify-service')
    expect(wrapper.text()).toContain('已确认应用候选，生成新版本 v9')
    wrapper.unmount()
  })

  it('确认失败时展示可读原因且保持弹窗', async () => {
    const fn = vi.fn(async (url: string, init?: RequestInit) => {
      const method = init?.method || 'GET'
      if (url === '/api/topology/current') {
        return { ok: true, status: 200, json: async () => envelope(CURRENT) }
      }
      if (url === '/api/topology/versions') {
        return { ok: true, status: 200, json: async () => envelope([V2, V1]) }
      }
      if (url === '/api/topology/candidates' && method === 'GET') {
        return { ok: true, status: 200, json: async () => envelope([CANDIDATE]) }
      }
      if (url === '/api/topology/candidates/7' && method === 'GET') {
        return { ok: true, status: 200, json: async () => envelope(CANDIDATE) }
      }
      if (url === '/api/topology/candidates/7/confirm') {
        return {
          ok: false,
          status: 400,
          json: async () => ({ code: 40001, message: '没有可应用的候选变更', data: null })
        }
      }
      throw new Error('unexpected ' + method + ' ' + url)
    })
    vi.stubGlobal('fetch', fn)
    const wrapper = await mountPage()
    const dialog = await openCandidateDetail(wrapper)

    await dialogButton(dialog, '确认应用')!.click()
    await flushPromises()

    const stillOpen = dialogByTitle('候选差异确认')
    expect(stillOpen).toBeTruthy()
    expect(stillOpen!.textContent).toContain('没有可应用的候选变更')
    wrapper.unmount()
  })

  it('丢弃候选后列表刷新并提示', async () => {
    const { calls } = setupFetch()
    const wrapper = await mountPage()

    const discardBtn = wrapper.findAll('.candidates-table button').find((b) => b.text() === '丢弃')
    expect(discardBtn).toBeTruthy()
    await discardBtn!.trigger('click')
    await flushPromises()

    const discardCall = calls.find((c) => c.url === '/api/topology/candidates/7/discard')
    expect(discardCall).toBeTruthy()
    expect(discardCall!.method).toBe('POST')
    expect(wrapper.text()).toContain('已丢弃候选 #7')
    expect(calls.filter((c) => c.url === '/api/topology/candidates' && c.method === 'GET').length).toBe(2)
    wrapper.unmount()
  })

  it('已应用候选只读：不能再次确认也不能丢弃', async () => {
    const applied: TopologyCandidateView = { ...CANDIDATE, status: 'applied', appliedVersionId: 9 }
    setupFetch({ candidates: [applied], candidateDetail: applied })
    const wrapper = await mountPage()

    expect(wrapper.findAll('.candidates-table button').some((b) => b.text() === '丢弃')).toBe(false)
    const dialog = await openCandidateDetail(wrapper)
    expect(dialog.textContent).toContain('已应用')
    expect(dialog.textContent).toContain('仅供查看')
    const confirmBtn = dialogButton(dialog, '确认应用') as HTMLButtonElement
    expect(confirmBtn.disabled).toBe(true)
    expect(dialogButton(dialog, '丢弃候选')).toBeFalsy()
    wrapper.unmount()
  })

  it('查看者可见候选与差异但导入与确认不可用', async () => {
    setupFetch()
    const wrapper = mount(TopologyPage, {
      global: { plugins: [createPinia(), ElementPlus] },
      attachTo: document.body
    })
    const auth = useAuthStore(wrapper.vm.$pinia as any)
    auth.currentOrg = { id: 9, name: '演示组织', role: 'viewer' } as any
    await flushPromises()

    // 只读角色仍能看到候选列表（可读）
    expect(wrapper.findAll('.candidates-table .el-table__row')).toHaveLength(1)
    const importBtn = wrapper.findAll('button').find((b) => b.text() === '导入外部候选')
    expect(importBtn).toBeTruthy()
    expect((importBtn!.element as HTMLButtonElement).disabled).toBe(true)
    expect(wrapper.findAll('.candidates-table button').some((b) => b.text() === '丢弃')).toBe(true)

    const dialog = await openCandidateDetail(wrapper)
    const confirmBtn = dialogButton(dialog, '确认应用') as HTMLButtonElement
    expect(confirmBtn.disabled).toBe(true)
    wrapper.unmount()
  })
})

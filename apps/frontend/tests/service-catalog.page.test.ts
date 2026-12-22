import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import ServiceCatalogPage from '@/pages/ServiceCatalogPage.vue'
import { useAuthStore } from '@/stores/auth'
import type { LabelMappingView, ServiceCatalogEntry, ServiceCatalogView } from '@/types/serviceCatalog'

function mapping(over: Partial<LabelMappingView> = {}): LabelMappingView {
  return {
    id: 1,
    serviceName: 'order-service',
    adapterType: 'prometheus',
    labelKey: 'app',
    labelValue: 'order',
    updatedAt: '2026-12-22 13:00:00',
    ...over
  }
}

function entry(over: Partial<ServiceCatalogEntry> = {}): ServiceCatalogEntry {
  return {
    serviceName: 'order-service',
    displayName: '订单服务',
    kind: 'business',
    source: 'seed',
    locked: false,
    firstSeenAt: '2026-12-19 20:00:00',
    lastSeenAt: null,
    mappings: [],
    ...over
  }
}

const CATALOG: ServiceCatalogView = {
  versionNo: 2,
  versionSource: 'manual',
  effectiveFrom: '2026-12-19 21:00:00',
  services: [
    entry({ mappings: [mapping(), mapping({ id: 2, labelKey: 'namespace', labelValue: 'prod' })] }),
    entry({ serviceName: 'gateway-service', displayName: '网关', mappings: [] }),
    entry({ serviceName: 'custom-db', displayName: '外部库', kind: 'external', source: 'manual', mappings: [] })
  ],
  availableAdapters: ['prometheus']
}

const EMPTY_CATALOG: ServiceCatalogView = {
  versionNo: null,
  versionSource: null,
  effectiveFrom: null,
  services: [],
  availableAdapters: []
}

interface MockOptions {
  catalog?: unknown
  save?: (body: any) => unknown
  remove?: (id: number) => unknown
}

function envelope(data: unknown) {
  return { code: 0, message: 'ok', data }
}

function mockFetch(options: MockOptions = {}) {
  const fn = vi.fn(async (url: string, init?: RequestInit) => {
    const method = init?.method || 'GET'
    if (url === '/api/service-catalog' && method === 'GET') {
      return { ok: true, status: 200, json: async () => envelope(options.catalog ?? CATALOG) }
    }
    if (url === '/api/service-catalog/mappings' && method === 'POST') {
      const body = JSON.parse(String(init?.body || '{}'))
      return {
        ok: true,
        status: 200,
        json: async () => options.save?.(body) ?? envelope(mapping({ id: 9, labelKey: body.labelKey, labelValue: body.labelValue }))
      }
    }
    const del = url.match(/\/api\/service-catalog\/mappings\/(\d+)$/)
    if (del && method === 'DELETE') {
      const id = Number(del[1])
      return { ok: true, status: 200, json: async () => options.remove?.(id) ?? envelope(null) }
    }
    throw new Error('unexpected ' + method + ' ' + url)
  })
  vi.stubGlobal('fetch', fn)
  return fn
}

async function mountPage(setup?: (pinia: ReturnType<typeof createPinia>) => void) {
  const pinia = createPinia()
  setup?.(pinia)
  const wrapper = mount(ServiceCatalogPage, {
    global: { plugins: [pinia, ElementPlus] },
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

describe('ServiceCatalogPage 服务目录', () => {
  it('展示目录来源版本、服务列表与按适配器分组的标签映射', async () => {
    mockFetch()
    const wrapper = await mountPage()

    const text = wrapper.text()
    expect(text).toContain('服务目录')
    expect(text).toContain('目录来源')
    expect(text).toContain('v2')
    expect(text).toContain('人工维护')
    expect(text).toContain('3 个服务')
    expect(text).toContain('order-service')
    expect(text).toContain('订单服务')
    expect(text).toContain('业务服务')
    expect(text).toContain('prometheus')
    expect(text).toContain('namespace')
    expect(text).toContain('prod')
    expect(text).toContain('custom-db')
    expect(text).toContain('外部依赖')
    expect(wrapper.findAll('.service-card')).toHaveLength(3)
    wrapper.unmount()
  })

  it('无映射的服务展示默认口径提示', async () => {
    mockFetch()
    const wrapper = await mountPage()
    const text = wrapper.text()
    expect(text).toContain('该服务暂无标签映射')
    wrapper.unmount()
  })

  it('空目录展示空态与前往服务拓扑入口', async () => {
    mockFetch({ catalog: EMPTY_CATALOG })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('服务目录为空')
    expect(wrapper.text()).toContain('前往服务拓扑')
    expect(wrapper.findAll('.service-card')).toHaveLength(0)
    wrapper.unmount()
  })

  it('加载失败展示错误与重试，重试成功后渲染目录', async () => {
    let fail = true
    const fn = vi.fn(async (url: string) => {
      if (url === '/api/service-catalog') {
        if (fail) {
          return { ok: true, status: 200, json: async () => ({ code: 50001, message: '目录加载失败', data: null }) }
        }
        return { ok: true, status: 200, json: async () => envelope(CATALOG) }
      }
      throw new Error('unexpected ' + url)
    })
    vi.stubGlobal('fetch', fn)
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('目录加载失败')
    const retry = wrapper.findAll('button').find((b) => b.text() === '重试')
    expect(retry).toBeTruthy()
    fail = false
    await retry!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('order-service')
    wrapper.unmount()
  })

  it('响应形状异常时不渲染半截结果并提示错误', async () => {
    mockFetch({ catalog: { versionNo: 2, services: 'not-an-array' } })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('服务目录响应格式异常')
    expect(wrapper.findAll('.service-card')).toHaveLength(0)
    wrapper.unmount()
  })

  it('管理员新增映射：提交字段并刷新目录', async () => {
    const saved: any[] = []
    const fn = mockFetch({ save: (body) => { saved.push(body); return envelope(mapping({ id: 9, ...body })) } })
    const wrapper = await mountPage()

    const addBtn = wrapper.findAll('button').find((b) => b.text() === '新增/修改映射')
    expect(addBtn).toBeTruthy()
    await addBtn!.trigger('click')
    await flushPromises()

    const dialog = Array.from(document.body.querySelectorAll('.el-dialog')).find(
      (el) => el.querySelector('.el-dialog__title')?.textContent?.trim() === '新增 / 修改标签映射'
    ) as HTMLElement | undefined
    expect(dialog).toBeTruthy()

    const inputs = dialog!.querySelectorAll('input')
    const adapterInput = inputs[0] as HTMLInputElement
    adapterInput.value = 'prometheus'
    adapterInput.dispatchEvent(new Event('input'))
    const keyInput = inputs[1] as HTMLInputElement
    keyInput.value = 'app'
    keyInput.dispatchEvent(new Event('input'))
    const valueInput = inputs[2] as HTMLInputElement
    valueInput.value = 'order-v2'
    valueInput.dispatchEvent(new Event('input'))
    await flushPromises()

    const saveBtn = Array.from(dialog!.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === '保存'
    ) as HTMLButtonElement
    await saveBtn.click()
    await flushPromises()

    expect(saved.length).toBe(1)
    expect(saved[0].serviceName).toBe('order-service')
    expect(saved[0].adapterType).toBe('prometheus')
    expect(saved[0].labelKey).toBe('app')
    expect(saved[0].labelValue).toBe('order-v2')
    // 保存后刷新目录
    expect(fn.mock.calls.some((c) => String(c[0]) === '/api/service-catalog')).toBe(true)
    wrapper.unmount()
  })

  it('保存失败展示后端原因且不关闭弹窗', async () => {
    mockFetch({
      save: () => ({ code: 40001, message: '标签值不能包含引号、换行或反斜杠', data: null })
    })
    const wrapper = await mountPage()
    const addBtn = wrapper.findAll('button').find((b) => b.text() === '新增/修改映射')!
    await addBtn.trigger('click')
    await flushPromises()

    const dialog = Array.from(document.body.querySelectorAll('.el-dialog')).find(
      (el) => el.querySelector('.el-dialog__title')?.textContent?.trim() === '新增 / 修改标签映射'
    ) as HTMLElement
    const inputs = dialog.querySelectorAll('input')
    ;(inputs[0] as HTMLInputElement).value = 'prometheus'
    inputs[0].dispatchEvent(new Event('input'))
    ;(inputs[1] as HTMLInputElement).value = 'app'
    inputs[1].dispatchEvent(new Event('input'))
    ;(inputs[2] as HTMLInputElement).value = 'order'
    inputs[2].dispatchEvent(new Event('input'))
    await flushPromises()

    const saveBtn = Array.from(dialog.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === '保存'
    ) as HTMLButtonElement
    await saveBtn.click()
    await flushPromises()

    expect(dialog.textContent).toContain('标签值不能包含引号、换行或反斜杠')
    expect(document.body.querySelector('.el-dialog__title')?.textContent?.trim()).toBe('新增 / 修改标签映射')
    wrapper.unmount()
  })

  it('管理员删除映射：确认后调用 DELETE 并刷新', async () => {
    const removed: number[] = []
    const fn = mockFetch({ remove: (id) => { removed.push(id); return envelope(null) } })
    const wrapper = await mountPage()

    const deleteBtn = wrapper.findAll('button').find((b) => b.text() === '删除')
    expect(deleteBtn).toBeTruthy()
    await deleteBtn!.trigger('click')
    await flushPromises()

    const confirmBtn = Array.from(document.body.querySelectorAll('.el-message-box button')).find(
      (b) => b.textContent?.trim() === '删除'
    ) as HTMLButtonElement | undefined
    expect(confirmBtn).toBeTruthy()
    confirmBtn!.click()
    await flushPromises()

    expect(removed).toEqual([1])
    expect(fn.mock.calls.some((c) => String(c[0]).includes('/api/service-catalog/mappings/1'))).toBe(true)
    wrapper.unmount()
  })

  it('非管理员/编辑者只读：看不到维护入口与删除按钮', async () => {
    mockFetch()
    const wrapper = await mountPage((pinia) => {
      const auth = useAuthStore(pinia)
      auth.currentOrg = { id: 9, name: '演示组织', role: 'viewer' }
    })
    expect(wrapper.text()).toContain('当前为只读查看')
    expect(wrapper.findAll('button').some((b) => b.text() === '新增/修改映射')).toBe(false)
    expect(wrapper.findAll('button').some((b) => b.text() === '删除')).toBe(false)
    wrapper.unmount()
  })
})

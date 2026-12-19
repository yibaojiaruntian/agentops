import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createRouter, createMemoryHistory } from 'vue-router'
import ElementPlus from 'element-plus'
import NotificationsPage from '@/pages/NotificationsPage.vue'
import type { NotificationRecord } from '@/types/notification'

function record(over: Partial<NotificationRecord> = {}): NotificationRecord {
  return {
    id: 1,
    incidentId: 7,
    channel: 'feishu',
    receiver: 'feishu-webhook',
    title: 'Investigation Started',
    content: '事故已创建：订单超时',
    status: 'sent',
    sentAt: '2026-12-19T10:00:00',
    ...over
  }
}

const FIXTURES: NotificationRecord[] = [
  record({ id: 3, incidentId: 9, channel: 'feishu', status: 'sent' }),
  record({
    id: 2,
    incidentId: 8,
    channel: 'feishu',
    status: 'failed',
    content: '事故已创建：支付失败'
  }),
  record({
    id: 1,
    incidentId: 7,
    channel: 'mock',
    receiver: 'mock',
    status: 'mock',
    content: '事故已创建：商品库存告警'
  })
]

function mockFetch(payload: unknown) {
  const fn = vi.fn(async (_url: string, _init?: RequestInit) => ({
    ok: true,
    status: 200,
    json: async () => payload
  }))
  vi.stubGlobal('fetch', fn)
  return fn
}

async function mountPage() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/notifications', name: 'notifications', component: NotificationsPage },
      { path: '/incidents/:id', name: 'incident-detail', component: { template: '<div>detail-page</div>' } }
    ]
  })
  await router.push('/notifications')
  await router.isReady()
  const wrapper = mount(NotificationsPage, {
    global: { plugins: [createPinia(), router, ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  vi.stubGlobal('fetch', vi.fn())
})

afterEach(() => {
  vi.unstubAllGlobals()
  document.body.innerHTML = ''
})

describe('NotificationsPage 通知记录', () => {
  it('展示 sent、failed 与 mock 记录及 mock 未真实发送提示', async () => {
    mockFetch({ code: 0, message: 'ok', data: { notifications: FIXTURES } })
    const { wrapper } = await mountPage()

    const text = wrapper.text()
    expect(text).toContain('已发送')
    expect(text).toContain('发送失败')
    expect(text).toContain('未真实发送')
    expect(text).toContain('飞书')
    expect(text).toContain('Mock')
    expect(text).toContain('feishu-webhook')
    expect(text).toContain('2026-12-19T10:00:00')
    expect(text).toContain('存在 Mock 通知')
    expect(text).toContain('未配置飞书 Webhook')

    // 三条记录各有一行事故跳转按钮
    const buttons = wrapper.findAll('button').map((b) => b.text())
    expect(buttons.filter((t) => t.startsWith('事故 #'))).toHaveLength(3)

    wrapper.unmount()
  })

  it('点击事故按钮跳转到事故详情', async () => {
    mockFetch({ code: 0, message: 'ok', data: { notifications: [FIXTURES[2]] } })
    const { wrapper, router } = await mountPage()

    const btn = wrapper.findAll('button').find((b) => b.text().includes('事故 #7'))
    expect(btn).toBeTruthy()
    await btn!.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/incidents/7')

    wrapper.unmount()
  })

  it('空列表显示空态', async () => {
    mockFetch({ code: 0, message: 'ok', data: { notifications: [] } })
    const { wrapper } = await mountPage()

    expect(wrapper.text()).toContain('暂无通知记录')
    expect(wrapper.find('.el-table').exists()).toBe(false)

    wrapper.unmount()
  })

  it('接口失败显示错误信息并可重试', async () => {
    const fn = vi
      .fn()
      .mockResolvedValueOnce({ ok: false, status: 500, json: async () => { throw new Error('not json') } })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        json: async () => ({ code: 0, message: 'ok', data: { notifications: [FIXTURES[0]] } })
      })
    vi.stubGlobal('fetch', fn)

    const { wrapper } = await mountPage()
    expect(wrapper.text()).toContain('通知记录加载失败')
    expect(wrapper.text()).toContain('HTTP 500')

    const retry = wrapper.findAll('button').find((b) => b.text() === '重试')
    expect(retry).toBeTruthy()
    await retry!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('已发送')

    wrapper.unmount()
  })

  it('加载中显示加载态', async () => {
    let resolveJson: (v: unknown) => void = () => {}
    const pending = new Promise((r) => {
      resolveJson = r
    })
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => ({
        ok: true,
        status: 200,
        json: () => pending
      }))
    )

    const { wrapper } = await mountPage()
    expect(wrapper.find('.el-skeleton').exists()).toBe(true)

    resolveJson({ code: 0, message: 'ok', data: { notifications: [] } })
    await flushPromises()
    expect(wrapper.find('.el-skeleton').exists()).toBe(false)

    wrapper.unmount()
  })
})

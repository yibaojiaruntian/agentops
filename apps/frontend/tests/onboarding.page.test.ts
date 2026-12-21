import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus from 'element-plus'
import OnboardingPage from '@/pages/OnboardingPage.vue'
import type { OnboardingView } from '@/types/onboarding'

const INCOMPLETE: OnboardingView = {
  completed: false,
  connectors: {
    ready: false,
    total: 10,
    connected: 0,
    hint: '请先在「连接器」页填写配置并点击连接，至少接通一个真实数据源'
  },
  topology: {
    ready: false,
    versionNo: 1,
    nodeCount: 6,
    edgeCount: 7,
    source: 'seed',
    hint: '当前是默认实验床拓扑种子，请按实际环境编辑拓扑或执行部署同步'
  }
}

const DONE: OnboardingView = {
  completed: true,
  connectors: {
    ready: true,
    total: 10,
    connected: 2,
    hint: '连接器已就绪，诊断时可读取真实数据源'
  },
  topology: {
    ready: true,
    versionNo: 2,
    nodeCount: 3,
    edgeCount: 2,
    source: 'manual',
    hint: '服务拓扑已就绪'
  }
}

function mockOnboarding(payload: unknown) {
  const fn = vi.fn(async () => ({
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
      { path: '/onboarding', component: { template: '<div />' } },
      { path: '/connectors', component: { template: '<div>connectors</div>' } },
      { path: '/topology', component: { template: '<div>topology</div>' } },
      { path: '/incidents', component: { template: '<div>incidents</div>' } },
      { path: '/notifications', component: { template: '<div>notifications</div>' } }
    ]
  })
  await router.push('/onboarding')
  await router.isReady()
  const wrapper = mount(OnboardingPage, {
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

describe('OnboardingPage 首次引导页', () => {
  it('加载并展示连接器与拓扑两步状态、计数与提示', async () => {
    mockOnboarding({ code: 0, message: 'ok', data: INCOMPLETE })
    const { wrapper } = await mountPage()

    const text = wrapper.text()
    expect(text).toContain('开始使用')
    expect(text).toContain('配置连接器')
    expect(text).toContain('确认服务拓扑')
    expect(text).toContain('已连接 0 / 共 10 个连接器')
    expect(text).toContain('待完成')
    expect(text).toContain('当前版本 v1')
    expect(text).toContain('6 个节点')
    expect(text).toContain('7 条依赖边')
    expect(text).toContain('初始种子')
    expect(text).toContain('请先在「连接器」页填写配置并点击连接')
    expect(text).toContain('当前是默认实验床拓扑种子')
    expect(text).not.toContain('接入已完成')
    expect(text).toContain('查看事故')
    expect(text).toContain('接入告警（通知记录）')

    wrapper.unmount()
  })

  it('两步就绪时展示已就绪标签与完成横幅', async () => {
    mockOnboarding({ code: 0, message: 'ok', data: DONE })
    const { wrapper } = await mountPage()

    const text = wrapper.text()
    expect(text).toContain('接入已完成')
    expect(text).toContain('连接器与拓扑均已就绪')
    expect(text).toContain('已连接 2 / 共 10 个连接器')
    expect(text).toContain('人工维护')
    expect(text).not.toContain('待完成')
    expect(text).toContain('已就绪')

    wrapper.unmount()
  })

  it('加载失败展示错误并可重试成功', async () => {
    let calls = 0
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => {
        calls += 1
        if (calls === 1) {
          return {
            ok: true,
            status: 200,
            json: async () => ({ code: 50003, message: '引导状态不可用', data: null })
          }
        }
        return { ok: true, status: 200, json: async () => ({ code: 0, message: 'ok', data: INCOMPLETE }) }
      })
    )
    const { wrapper } = await mountPage()

    expect(wrapper.text()).toContain('引导状态加载失败')
    expect(wrapper.text()).toContain('引导状态不可用')
    const retry = wrapper.findAll('button').find((b) => b.text() === '重试')
    expect(retry).toBeTruthy()
    await retry!.trigger('click')
    await flushPromises()

    expect(calls).toBe(2)
    expect(wrapper.text()).toContain('配置连接器')
    expect(wrapper.text()).not.toContain('引导状态加载失败')

    wrapper.unmount()
  })

  it('步骤按钮跳转到连接器页、拓扑页与后续页面', async () => {
    mockOnboarding({ code: 0, message: 'ok', data: INCOMPLETE })
    const { wrapper, router } = await mountPage()

    const clickAndExpect = async (label: string, path: string) => {
      await router.push('/onboarding')
      await flushPromises()
      const btn = wrapper.findAll('button').find((b) => b.text() === label)
      expect(btn, label).toBeTruthy()
      await btn!.trigger('click')
      await flushPromises()
      expect(router.currentRoute.value.path).toBe(path)
    }

    await clickAndExpect('前往连接器', '/connectors')
    await clickAndExpect('前往服务拓扑', '/topology')
    await clickAndExpect('查看事故', '/incidents')
    await clickAndExpect('接入告警（通知记录）', '/notifications')

    wrapper.unmount()
  })
})

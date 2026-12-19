import { mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createRouter, createMemoryHistory } from 'vue-router'
import { describe, expect, it } from 'vitest'
import ElementPlus from 'element-plus'
import App from '@/App.vue'
import { api } from '@/api/client'

const routes = [
  { path: '/', redirect: '/incidents' },
  { path: '/incidents', component: { template: '<div>incidents-page</div>' }, meta: { title: '事故列表' } },
  { path: '/topology', component: { template: '<div>topology-page</div>' }, meta: { title: '服务拓扑' } },
  { path: '/connectors', component: { template: '<div>connectors-page</div>' }, meta: { title: '连接器' } },
  { path: '/notifications', component: { template: '<div>notifications-page</div>' }, meta: { title: '通知记录' } }
]

describe('App shell', () => {
  it('renders nav and switches route content', async () => {
    const router = createRouter({ history: createMemoryHistory(), routes })
    await router.push('/incidents')
    await router.isReady()
    api.health = async () => ({ status: 'UP', service: 'agentops-console', dbConfigured: false, agentReachable: true, agentBaseUrl: 'http://localhost:8000' })
    const wrapper = mount(App, { global: { plugins: [createPinia(), router, ElementPlus] } })
    await new Promise((r) => setTimeout(r, 0))
    expect(wrapper.text()).toContain('事故列表')
    expect(wrapper.text()).toContain('incidents-page')
    expect(wrapper.text()).toContain('服务拓扑')
    await router.push('/topology')
    await new Promise((r) => setTimeout(r, 0))
    expect(wrapper.text()).toContain('topology-page')
    await router.push('/connectors')
    await new Promise((r) => setTimeout(r, 0))
    expect(wrapper.text()).toContain('connectors-page')
  })
})

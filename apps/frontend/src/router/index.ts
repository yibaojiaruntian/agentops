import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', name: 'login', component: () => import('@/pages/LoginPage.vue'), meta: { title: '登录', public: true } },
    { path: '/join', name: 'join', component: () => import('@/pages/JoinPage.vue'), meta: { title: '加入组织', public: true } },
    { path: '/', redirect: '/incidents' },
    { path: '/onboarding', name: 'onboarding', component: () => import('@/pages/OnboardingPage.vue'), meta: { title: '开始使用', requiresAuth: true } },
    { path: '/incidents', name: 'incidents', component: () => import('@/pages/IncidentsPage.vue'), meta: { title: '事故列表', requiresAuth: true } },
    { path: '/incidents/:id', name: 'incident-detail', component: () => import('@/pages/IncidentsDetailPage.vue'), meta: { title: '事故详情', requiresAuth: true } },
    { path: '/topology', name: 'topology', component: () => import('@/pages/TopologyPage.vue'), meta: { title: '服务拓扑', requiresAuth: true } },
    { path: '/service-catalog', name: 'service-catalog', component: () => import('@/pages/ServiceCatalogPage.vue'), meta: { title: '服务目录', requiresAuth: true } },
    { path: '/connectors', name: 'connectors', component: () => import('@/pages/ConnectorsPage.vue'), meta: { title: '连接器', requiresAuth: true } },
    { path: '/notifications', name: 'notifications', component: () => import('@/pages/NotificationsPage.vue'), meta: { title: '通知记录', requiresAuth: true } },
    { path: '/org', name: 'org-members', component: () => import('@/pages/OrgMembersPage.vue'), meta: { title: '组织与成员', requiresAuth: true } }
  ]
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  if (to.meta.public) {
    if (auth.isAuthenticated && to.name === 'login') {
      return { path: '/incidents' }
    }
    return true
  }
  if (!auth.isAuthenticated) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  if (!auth.loaded) {
    const ok = await auth.fetchMe()
    if (!ok) {
      return { path: '/login', query: { redirect: to.fullPath } }
    }
  }
  return true
})

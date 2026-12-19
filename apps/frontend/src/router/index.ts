import { createRouter, createWebHistory } from 'vue-router'

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/incidents' },
    { path: '/incidents', name: 'incidents', component: () => import('@/pages/IncidentsPage.vue'), meta: { title: '事故列表' } },
    { path: '/incidents/:id', name: 'incident-detail', component: () => import('@/pages/IncidentsDetailPage.vue'), meta: { title: '事故详情' } },
    { path: '/topology', name: 'topology', component: () => import('@/pages/TopologyPage.vue'), meta: { title: '服务拓扑' } },
    { path: '/connectors', name: 'connectors', component: () => import('@/pages/ConnectorsPage.vue'), meta: { title: '连接器' } },
    { path: '/notifications', name: 'notifications', component: () => import('@/pages/NotificationsPage.vue'), meta: { title: '通知记录' } }
  ]
})

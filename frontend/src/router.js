import { createRouter, createWebHistory } from 'vue-router'
import { hasPermission, hasSession, loadPermissions } from './auth'
import { toast } from './toast'

const routes = [
  { path: '/login', component: () => import('./views/Login.vue') },
  { path: '/', component: () => import('./views/Home.vue') },
  { path: '/shows', component: () => import('./views/ShowSearch.vue') },
  { path: '/assistant', component: () => import('./views/Assistant.vue'), meta: { requiresAuth: true } },
  { path: '/venue/:id', component: () => import('./views/VenueDetail.vue') },
  {
    path: '/orders',
    component: () => import('./views/Orders.vue'),
    meta: { permission: 'order:read' }
  },
  {
    path: '/admin/operation-logs',
    component: () => import('./views/OperationLogs.vue'),
    meta: { permission: 'audit:read' }
  },
  {
    path: '/tickets',
    component: () => import('./views/Tickets.vue'),
    meta: { permission: 'ticket:read' }
  },
  {
    path: '/tickets/:id',
    component: () => import('./views/Tickets.vue'),
    meta: { permission: 'ticket:read' }
  },
  {
    path: '/staff/verify',
    component: () => import('./views/TicketVerification.vue'),
    meta: { permission: 'ticket:verification:read' }
  },
  { path: '/forbidden', component: () => import('./views/Forbidden.vue') }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach(async (to) => {
  if (to.path === '/login' || to.path === '/forbidden') return
  try {
    await loadPermissions()
  } catch (error) {
    if (hasSession()) {
      toast('权限暂时无法加载，请稍后重试', 'err')
      if (to.meta.permission) return '/forbidden'
    }
  }
  if ((to.meta.requiresAuth || to.meta.permission) && !hasSession()) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  if (to.meta.permission) {
    if (!hasPermission(to.meta.permission)) return '/forbidden'
  }
})

export default router

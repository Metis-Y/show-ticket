<template>
  <header class="topbar">
    <div class="topbar-inner">
      <div class="brand" @click="$router.push('/')">
        <b>ShowTicket</b>
        <span>上海现场演出</span>
      </div>
      <nav class="menu">
        <router-link to="/">场馆</router-link>
        <router-link v-if="hasPermission('order:read')" to="/orders">我的订单</router-link>
        <router-link v-if="hasPermission('ticket:read')" to="/tickets">我的电子票</router-link>
        <router-link v-if="hasPermission('ticket:verification:read')" to="/staff/verify">票券核销</router-link>
        <router-link v-if="hasPermission('audit:read')" to="/admin/operation-logs">操作审计</router-link>
        <button v-if="logged" class="menu-btn" @click="logout">退出</button>
        <router-link v-else to="/login">登录</router-link>
      </nav>
    </div>
  </header>
  <main class="page">
    <router-view />
  </main>
  <div class="toast-host" aria-live="polite">
    <div
      v-for="t in toasts"
      :key="t.id"
      class="toast"
      :class="t.kind === 'ticket' ? 'ticket' : t.kind"
      @click="remove(t.id)"
    >
      <template v-if="t.kind === 'ticket'">
        <span class="seal seal-red">{{ t.stamp }}</span>
        <div>
          <b>{{ t.title }}</b>
          <p>{{ t.detail }}</p>
        </div>
      </template>
      <template v-else>
        <b>{{ t.title }}</b>
        <p v-if="t.detail">{{ t.detail }}</p>
      </template>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted } from 'vue'
import { useRoute } from 'vue-router'
import { hasPermission, hasSession } from './auth'
import toasts, { remove } from './toast'
import { connectShowRemind, disconnectShowRemind } from './ws'

// localStorage 非响应式，简单场景下用整页刷新兜底（登录/退出后 location.href 跳转）
const route = useRoute()
const logged = computed(() => route.fullPath && hasSession())

// 登录后建立 WebSocket，订阅演出开售提醒（未登录时内部直接返回）
onMounted(() => connectShowRemind())
onUnmounted(() => disconnectShowRemind())

function logout() {
  disconnectShowRemind()
  localStorage.removeItem('accessToken')
  localStorage.removeItem('refreshToken')
  window.location.href = '/login'
}
</script>

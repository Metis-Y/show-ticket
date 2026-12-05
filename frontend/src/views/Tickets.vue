<template>
  <div class="page-inner">
    <h1 class="page-title">{{ ticketId ? '电子票详情' : '我的电子票' }}</h1>
    <router-link v-if="ticketId" to="/tickets">返回我的电子票</router-link>
    <p v-if="error" class="ticket-error" role="alert">{{ error }}</p>
    <p v-else-if="!loaded" role="status">正在获取电子票…</p>

    <template v-else-if="!ticketId">
      <p v-if="!tickets.length" class="empty">支付成功后，电子票会出现在这里。</p>
      <article v-for="ticket in tickets" :key="ticket.id" class="ticket">
        <div class="stub"><span class="stub-vert">电子票</span></div>
        <div class="tear"></div>
        <div class="ticket-main">
          <div class="ticket-head">
            <h2 class="item-title">{{ ticket.title }}</h2>
            <span class="seal" :class="seal(ticket.status)">{{ label(ticket.status) }}</span>
          </div>
          <p class="addr">{{ format(ticket.startTime) }}</p>
          <router-link :to="'/tickets/' + ticket.id">查看详情</router-link>
        </div>
      </article>
    </template>

    <article v-else-if="detail" class="ticket">
      <div class="stub"><span class="stub-vert">电子票</span></div>
      <div class="tear"></div>
      <div class="ticket-main">
        <div class="ticket-head">
          <h2 class="item-title">{{ detail.title }}</h2>
          <span class="seal" :class="seal(detail.status)">{{ label(detail.status) }}</span>
        </div>
        <dl class="meta">
          <div><dt>订单号</dt><dd class="serial">{{ detail.orderId }}</dd></div>
          <div><dt>演出开始</dt><dd>{{ format(detail.startTime) }}</dd></div>
          <div><dt>演出结束</dt><dd>{{ format(detail.finishTime) }}</dd></div>
          <div><dt>核销开放</dt><dd>{{ format(detail.verifyFrom) }}</dd></div>
        </dl>
        <div v-if="detail.code" class="credential">
          <TicketQr :code="detail.code" />
          <span>核销凭证</span>
          <code>{{ detail.code }}</code>
        </div>
        <button v-if="detail.refundable && hasPermission('order:buy')" type="button"
                class="btn btn-ghost" :disabled="refunding" @click="refund">
          {{ refunding ? '正在退票…' : '申请退票' }}
        </button>
        <p v-else-if="detail.status === 'UNUSED'" class="note">
          {{ detail.verifyFrom ? '退票时间已截止。' : '待演出时间确定后开放退票。' }}
        </p>
      </div>
    </article>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import request from '../api'
import { hasPermission } from '../auth'
import { toast } from '../toast'
import TicketQr from '../TicketQr.vue'
import { watchNotifications } from '../ws'

const route = useRoute()
const ticketId = computed(() => route.params.id)
const tickets = ref([])
const detail = ref(null)
const error = ref('')
const loaded = ref(false)
const refunding = ref(false)
let revision = 0
let unsubscribe

function label(status) {
  return { UNUSED: '待核销', USED: '已核销', CANCELLED: '已作废', EXPIRED: '已过期' }[status]
}

function seal(status) {
  return status === 'UNUSED' ? 'seal-red' : 'seal-grey'
}

function format(time) {
  return time?.replace('T', ' ').slice(0, 16) || '待公布'
}

async function load() {
  const id = ticketId.value
  const version = ++revision
  try {
    const result = await request.get(id ? '/tickets/' + id : '/tickets')
    if (version !== revision) return
    if (id) detail.value = result
    else tickets.value = result
    error.value = ''
  } catch (err) {
    if (version !== revision) return
    error.value = err.response?.data?.errorMsg || err.message || '电子票加载失败'
  } finally {
    if (version === revision) loaded.value = true
  }
}

async function refund() {
  const id = ticketId.value
  if (!window.confirm('确认退票吗？该电子票会立即作废。')) return
  refunding.value = true
  try {
    await request.post('/tickets/' + id + '/refund')
    toast('退票成功')
  } catch {
    // 请求错误由公共客户端提示，重新读取服务端结果。
  } finally {
    refunding.value = false
    await load()
  }
}

watch(ticketId, () => {
  detail.value = null
  error.value = ''
  loaded.value = false
  load()
}, { immediate: true })

onMounted(() => {
  unsubscribe = watchNotifications('/user/queue/ticket-status', load)
})

onUnmounted(() => {
  revision++
  unsubscribe?.()
})
</script>

<style scoped>
.credential { display: grid; justify-items: start; gap: 4px; margin: 14px 0; }
.credential canvas { display: block; max-width: 100%; height: auto; }
.credential span { color: var(--mist); font-size: var(--fs-xs); }
.credential code { overflow-wrap: anywhere; font-family: var(--mono); user-select: all; }
.ticket-error { color: var(--seal); }
</style>

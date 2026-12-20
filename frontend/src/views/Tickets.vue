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
          <div v-if="detail.refundDeadline"><dt>退票截止</dt><dd>{{ exact(detail.refundDeadline) }}</dd></div>
          <div v-if="detail.paidFen != null"><dt>实付</dt><dd>{{ money(detail.paidFen) }}</dd></div>
          <div v-if="detail.refundedFen != null"><dt>实退</dt><dd>{{ money(detail.refundedFen) }}</dd></div>
        </dl>
        <div v-if="detail.code" class="credential">
          <TicketQr :code="detail.code" />
          <span>核销凭证</span>
          <code>{{ detail.code }}</code>
        </div>
        <section v-if="preview && detail.refundable" class="quote" aria-live="polite">
          <h3>确认退票</h3>
          <p v-if="notice" class="ticket-error">{{ notice }}</p>
          <dl class="meta">
            <div><dt>订单实付</dt><dd>{{ money(preview.paidFen) }}</dd></div>
            <div><dt>退款比例</dt><dd>{{ preview.refundPercent }}%</dd></div>
            <div><dt>预计实退</dt><dd class="price">{{ money(preview.refundFen) }}</dd></div>
          </dl>
          <p v-if="preview.nextChangeAt !== preview.refundDeadline" class="rules">
            {{ exact(preview.nextChangeAt) }} 后退款档位将变化，金额有变时需重新确认。
          </p>
          <p>退票后电子票立即作废{{ preview.paidFen === 0 ? '，免费名额将释放' : '' }}。</p>
          <div class="btn-row">
            <button type="button" class="btn btn-primary" :disabled="refunding" @click="confirmRefund">
              {{ refunding ? '正在退票…' : '确认退票' }}
            </button>
            <button type="button" class="btn btn-ghost" :disabled="refunding" @click="preview = null">保留电子票</button>
          </div>
        </section>
        <button v-else-if="detail.refundable && hasPermission('order:buy')" type="button"
                class="btn btn-ghost" :disabled="refunding" @click="loadPreview">
          {{ refunding ? '正在查询…' : '申请退票' }}
        </button>
        <p v-else-if="detail.reason" class="note">{{ detail.reason }}</p>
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
const preview = ref(null)
const notice = ref('')
const exact = time => time?.replace('T', ' ').slice(0, 19)
const money = fen => '¥' + (fen / 100).toFixed(2)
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

async function loadPreview() {
  const id = ticketId.value
  refunding.value = true
  notice.value = ''
  try {
    const data = await request.get('/tickets/' + id + '/refund-preview')
    if (id !== ticketId.value) return
    if (data.allowed) preview.value = data
    else {
      toast(data.reason, 'err')
      await load()
    }
  } catch {
    // 请求失败由公共客户端提示，不能跳过预览。
  } finally {
    refunding.value = false
  }
}

async function confirmRefund() {
  const id = ticketId.value
  refunding.value = true
  try {
    const result = await request.post('/tickets/' + id + '/refund',
      { confirmationToken: preview.value.confirmationToken }, { rawResult: true })
    if (id !== ticketId.value) return
    if (!result.success && result.data?.allowed) {
      preview.value = result.data
      notice.value = result.errorMsg
      return
    }
    preview.value = null
    if (result.success) toast('退票成功，实退 ' + money(result.data.refundFen))
    else toast(result.errorMsg, 'err')
    await load()
  } catch {
    // 超时后先查询票券状态，避免盲目重提。
    if (id === ticketId.value) {
      preview.value = null
      await load()
    }
  } finally {
    refunding.value = false
  }
}

watch(ticketId, () => {
  preview.value = null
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
.quote { margin-top: 16px; padding: 16px; background: var(--paper); border-left: 3px solid var(--curtain); }
.quote p { margin-top: 10px; }
.btn-row { display: flex; flex-wrap: wrap; gap: 10px; }
.credential { display: grid; justify-items: start; gap: 4px; margin: 14px 0; }
.credential canvas { display: block; max-width: 100%; height: auto; }
.credential span { color: var(--mist); font-size: var(--fs-xs); }
.credential code { overflow-wrap: anywhere; font-family: var(--mono); user-select: all; }
.ticket-error { color: var(--seal); }
</style>

<template>
  <article v-for="s in shows" :key="s.id" class="ticket">
    <div class="stub">
      <span class="stub-vert">{{ s.area || '演出' }}</span>
      <span class="stub-price">{{ s.payValue === 0 ? '免费' : money(s.payValue) }}</span>
    </div>
    <div class="tear"></div>
    <div class="ticket-main">
      <div class="ticket-head">
        <h3 class="item-title">{{ s.title }}</h3>
        <span class="seal" :class="state(s) === 'ON_SALE' ? 'seal-green' : 'seal-grey'">{{ states[state(s)] }}</span>
      </div>
      <p class="addr">
        <router-link v-if="linkVenue" :to="'/venue/' + s.venueId">{{ s.venueName }}</router-link>
        <span v-if="linkVenue && s.subTitle"> · </span>{{ s.subTitle }}
      </p>
      <dl class="meta">
        <div><dt>开演 · 北京时间</dt><dd>{{ format(s.startTime) }}</dd></div>
        <div><dt>{{ state(s) === 'UPCOMING' ? '开售' : '停售' }}</dt>
          <dd>{{ format(state(s) === 'UPCOMING' ? s.beginTime : s.endTime) }}</dd></div>
        <div><dt>余票</dt><dd>{{ s.stock ?? '—' }} 张</dd></div>
        <div v-if="s.actualValue > s.payValue"><dt>原价</dt><dd class="origin">{{ money(s.actualValue) }}</dd></div>
      </dl>
      <p class="refund" :class="{ warning: !canRefund(s) }">
        {{ canRefund(s) ? format(s.refundDeadline) + ' 前可按规则退票'
          : s.refundEnabled ? '普通退票已截止' : '本场不支持普通退票' }}
        <strong v-if="!canRefund(s) && state(s) === 'ON_SALE'"> · 当前购买后不可普通退票</strong>
      </p>
      <details>
        <summary>购票须知与退票规则</summary>
        <p v-if="s.rules">{{ s.rules }}</p>
        <p>{{ s.refundDescription }}</p>
        <p v-if="s.specialRules">特殊申请需人工审核 · {{ s.specialRules }}</p>
        <form v-if="canRefund(s) && s.payValue > 0" class="estimate" @submit.prevent="estimate(s)">
          <label>预计退票时间（北京时间）
            <input type="datetime-local" required v-model="dates[s.id]" @input="delete estimates[s.id]" />
          </label>
          <button class="btn btn-ghost">试算退款</button>
          <p v-if="estimates[s.id]" role="status">{{ estimates[s.id] }}</p>
        </form>
      </details>
      <div class="btn-row">
        <button v-if="state(s) === 'ON_SALE' && (!hasSession() || hasPermission('order:buy'))"
                class="btn btn-primary" @click="grab(s.id)">立即抢票</button>
        <button v-if="!hasSession() || hasPermission('social:use')" class="btn btn-ghost" @click="toggleCollect(s.id)">
          {{ collected.includes(s.id) ? '已收藏' : '收藏' }}
        </button>
      </div>
    </div>
  </article>
</template>

<script setup>
import { ref, reactive, onMounted, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
import request from './api'
import { hasPermission, hasSession } from './auth'
import { toast, ticketToast } from './toast'

defineProps({ shows: { type: Array, required: true }, linkVenue: Boolean })
const states = { UPCOMING: '未开售', ON_SALE: '在售', SOLD_OUT: '售罄', STOPPED: '已停售', ENDED: '已结束', INCOMPLETE: '信息待补充' }
const router = useRouter()
const collected = ref([])
const dates = reactive({})
const estimates = reactive({})
const now = ref(Date.now())
const timer = setInterval(() => { now.value = Date.now() }, 1000)
onUnmounted(() => clearInterval(timer))
onMounted(async () => {
  if (hasPermission('social:use')) collected.value = await request.get('/show-collect/mine') || []
})

const instant = time => Date.parse(time + '+08:00')
const format = time => time?.replace('T', ' ').slice(0, 19) || '待公布'
const money = fen => fen == null ? '待定' : '¥' + (fen / 100).toFixed(2).replace(/\.00$/, '')
const canRefund = s => s.withinRefundWindow && now.value < instant(s.refundDeadline)

function state(s) {
  if (s.saleState === 'INCOMPLETE') return s.saleState
  if (now.value >= instant(s.finishTime)) return 'ENDED'
  if (now.value >= instant(s.startTime) || now.value >= instant(s.endTime) + 1000) return 'STOPPED'
  if (s.saleState === 'UPCOMING' && now.value >= instant(s.beginTime)) return s.stock > 0 ? 'ON_SALE' : 'SOLD_OUT'
  return s.saleState
}

async function estimate(s) {
  const at = dates[s.id]
  const result = await request.get('/show/' + s.id + '/refund-estimate', { params: { at } })
  if (at !== dates[s.id]) return
  const d = result.estimate
  estimates[s.id] = d.allowed ? '预计退 ' + money(d.refundFen) + '（' + d.refundPercent + '%）。' + result.basis : d.reason
}

async function grab(showId) {
  if (!localStorage.getItem('accessToken')) {
    toast('请先登录后再抢票')
    router.push('/login')
    return
  }
  const orderId = await request.post('/ticket-order/grab/' + showId)
  ticketToast(orderId)
  pollOrder(orderId)
}

// 抢票接口是异步落库：短轮询共 8 次，间隔从 0.2s 起步逐渐退避，拿到真实订单或超时后停止，
// 避免把「订单不存在」误报给用户；落库通常几百毫秒，前几轮就能确认。
async function pollOrder(orderId) {
  const delays = [200, 300, 500, 1000, 1000, 1000, 1000, 1000]
  for (const delay of delays) {
    await new Promise((resolve) => setTimeout(resolve, delay))
    try {
      const order = await request.get('/ticket-order/' + orderId)
      if (order) {
        toast(order.status === 1 ? '订单已确认，待支付' : '订单已确认')
        return
      }
    } catch (e) {
      return
    }
  }
  toast('订单确认较慢，稍后可在「我的订单」查看')
}

// 收藏 / 取消收藏某场演出
async function toggleCollect(showId) {
  if (!localStorage.getItem('accessToken')) {
    toast('请先登录后再收藏')
    router.push('/login')
    return
  }
  if (collected.value.includes(showId)) {
    await request.delete('/show-collect/' + showId)
    collected.value = collected.value.filter((id) => id !== showId)
    toast('已取消收藏')
  } else {
    await request.post('/show-collect/' + showId)
    collected.value = [...collected.value, showId]
    toast('已收藏')
  }
}
</script>

<style scoped>
.refund { margin: 12px 0 3px; font-size: 14px; color: var(--curtain); }
.warning { color: var(--seal); }
details { color: var(--mist); font-size: var(--fs-xs); overflow-wrap: anywhere; }
summary { cursor: pointer; }
details p { white-space: pre-line; margin-top: 6px; }
.btn-row, .estimate { display: flex; flex-wrap: wrap; gap: 8px; align-items: end; }
.estimate { margin-top: 8px; }
.estimate label { display: grid; max-width: 100%; }
.estimate input { min-width: 0; font: inherit; background: var(--paper); padding: 8px; border: 1px solid var(--line); }
.estimate p { width: 100%; }
</style>

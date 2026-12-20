<template>
  <section class="assistant" aria-labelledby="assistant-title">
    <header class="mast">
      <div>
        <span class="eyebrow">小现场 · 票务咨询</span>
        <h1 id="assistant-title">票务助手</h1>
        <p v-if="!turns.length">按喜好找演出，查场馆和订单，或试算退票金额。</p>
      </div>
      <button v-if="turns.length" class="reset" :disabled="busy || loading" @click="clearHistory">清空对话</button>
      <svg v-else viewBox="0 0 218 116" class="theater" fill="none" stroke="currentColor" stroke-width="1.5" aria-hidden="true">
        <circle cx="165" cy="32" r="19" fill="var(--seal)" stroke="none" />
        <path d="M50 37V21h23v-9h64v9h22v16M78 20h54M52 28h106" />
        <path d="M9 26Q106 56 202 26L186 44Q105 62 25 44Z" fill="var(--curtain)" />
        <path d="M26 44v54h160V44M18 102h176M9 107h194M1 112h210M26 59h160M26 82h160M26 66h160" />
        <path v-for="n in 12" :key="n" :d="'M' + (28+n*12) + ' 48v50'" />
        <path d="M72 78h68v20H72z" fill="var(--card)" />
        <path d="M69 78h74M75 83h62M78 83v15m11 0V83m11 0v15m12 0V83m11 0v15m11 0V83" />
      </svg>
    </header>

    <p v-if="loading" class="waiting" role="status">正在同步对话…</p>
    <div v-else-if="!turns.length" class="samples">
      <h2>试试这样问</h2>
      <button v-for="question in questions" :key="question" @click="send(question)">
        {{ question }}<span aria-hidden="true">↗</span>
      </button>
    </div>
    <div v-else ref="log" class="log" role="log" aria-label="我的对话">
      <article v-for="(turn, index) in turns" :key="index">
        <p class="question">{{ turn.question }}</p>
        <div class="byline">
          <strong>小现场</strong>
          <span v-if="turn.mode">{{ turn.mode === 'local' ? '本地场馆查询' : 'AI 助手' }}</span>
        </div>
        <p v-if="turn.text" class="answer">{{ turn.text }}</p>
        <p v-else-if="turn.pending" class="waiting" role="status">{{ turn.venues.length ? '正在整理场馆资料…' : '正在查询…' }}</p>
        <router-link v-for="venue in turn.venues" :key="venue.id" :to="'/venue/' + venue.id" class="venue">
          <div>
            <h2>{{ venue.name }}</h2>
            <p>{{ venue.address || '地址暂无资料' }}</p>
            <p>营业时间　{{ venue.openHours || '暂无资料' }}</p>
          </div>
          <span>看场馆 ↗</span>
        </router-link>
        <section v-for="show in turn.shows" :key="show.showId" class="show">
          <div class="show-heading">
            <h2>{{ show.title }}</h2>
            <strong>{{ Number(show.priceYuan) === 0 ? '免费' : '¥' + Number(show.priceYuan).toFixed(2) }}</strong>
          </div>
          <p>{{ show.startTime }} · 余 {{ show.stock }} 张</p>
          <router-link :to="'/venue/' + show.venueId">{{ show.city }} · {{ show.venueName }} ↗</router-link>
          <p v-if="show.specialRules" class="rule">特殊退票条款原文　{{ show.specialRules }}</p>
          <p v-else-if="show.tags" class="tags">{{ show.tags }}</p>
        </section>
        <section v-if="turn.quote" class="quote">
          <h2>普通退票试算</h2>
          <p>电子票编号　{{ turn.quote.ticketId }}</p>
          <p v-if="turn.quote.allowed">
            预计可退 <strong>¥{{ Number(turn.quote.refundYuan).toFixed(2) }}</strong>
            （实付的 {{ turn.quote.refundPercent }}%）
          </p>
          <p v-else>{{ turn.quote.reason }}</p>
          <small>仅供参考，未提交退票</small>
        </section>
        <div v-if="turn.error" class="failure" role="alert">
          {{ turn.error }}
          <button :disabled="busy" @click="send(turn.question)">重新提问</button>
        </div>
      </article>
    </div>

    <form @submit.prevent="send(draft)">
      <div class="composer">
        <textarea v-model="draft" rows="2" maxlength="500" aria-label="输入票务问题"
          placeholder="输入演出名称、订单号或票务问题…" @keydown.enter.exact="onEnter" />
        <div class="actions">
          <span>{{ draft.length }} / 500</span>
          <button v-if="busy" type="button" @click="controller?.abort()">停止</button>
          <button v-else type="submit" :disabled="loading || !draft.trim()">发送 ↑</button>
        </div>
      </div>
      <p class="hint">退票试算仅供参考，不会提交退票。请勿发送核销码或验证码。</p>
    </form>
  </section>
</template>

<script setup>
import { nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import request from '../api'
import { readAssistantStream } from '../assistantStream'

const questions = [
  '上海 300 元以内，有适合放松的演出吗？',
  '上海大剧院在哪里？',
  '《哈姆雷特》什么时候开演？票价多少？',
  '我最近有哪些订单？',
  '帮我看看我的票现在能退多少钱？'
]
const turns = ref([])
const draft = ref('')
const log = ref(null)
const busy = ref(false)
const loading = ref(true)
let controller

onMounted(async () => {
  try {
    const history = await request.get('/agent/history') || []
    turns.value = history.map(turn => ({
      question: turn.question,
      text: turn.answer,
      mode: turn.mode,
      venues: [],
      shows: []
    }))
  } catch {
    // 请求错误由统一拦截器提示。
  } finally {
    loading.value = false
    scrollToEnd()
  }
})

async function clearHistory() {
  if (busy.value || loading.value) return
  if (!window.confirm('清空后将删除全部对话和摘要，确定清空吗？')) return

  loading.value = true
  try {
    await request.delete('/agent/history')
    turns.value = []
  } catch {
    // 清空失败时保留页面中的对话。
  } finally {
    loading.value = false
  }
}

function onEnter(event) {
  if (event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  send(draft.value)
}

function scrollToEnd() {
  nextTick(() => {
    if (log.value) log.value.scrollTop = log.value.scrollHeight
  })
}

async function send(input) {
  const question = input.trim()
  if (!question || busy.value || loading.value) return
  const turn = reactive({ question, mode: '', text: '', venues: [], shows: [], error: '', pending: true })
  turns.value.push(turn)
  draft.value = ''
  busy.value = true
  scrollToEnd()
  controller = new AbortController()
  const signal = controller.signal
  try {
    const stream = await request.post('/agent/chat', { message: question }, {
      adapter: 'fetch', responseType: 'stream', rawResult: true, timeout: 35000, signal,
      headers: { Accept: 'text/event-stream, application/json' }
    })
    await readAssistantStream(stream, (type, data) => {
      if (type === 'start') turn.mode = data.mode
      if (type === 'message_delta') turn.text += data.text
      if (type === 'venue_cards') turn.venues = data.venues
      if (type === 'show_cards') {
        turn.shows = data.status === 'OK' ? data.shows : []
      }
      if (type === 'refund_quote') turn.quote = data
      if (type === 'error') turn.error = data.message
      scrollToEnd()
    })
  } catch {
    turn.error = signal.aborted ? '已停止回复。' : '回复中断，请稍后重试。'
  } finally {
    turn.pending = false
    busy.value = false
    controller = undefined
    scrollToEnd()
  }
}

onBeforeUnmount(() => controller?.abort())
</script>

<style scoped>
.assistant { background: var(--card); border: 1px solid var(--line); padding: 0 28px 20px; }
.mast, .byline, .samples button, .venue, .actions, .failure { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.mast { border-bottom: 1px dashed var(--line); padding: 24px 0; }
.eyebrow { color: var(--seal); font-size: var(--fs-xs); font-weight: 700; letter-spacing: .1em; }
h1 { font-size: 32px; margin: 3px 0; }
.mast p { margin-top: 7px; color: var(--mist); }
.theater { color: var(--curtain); width: 31%; }
button { border: 0; background: transparent; cursor: pointer; font-size: inherit; color: var(--curtain); }
button:disabled { opacity: .55; cursor: default; }
.samples { padding: 26px 0; }
.samples h2 { font-size: 17px; margin-bottom: 10px; }
.samples button { width: 100%; padding: 11px 0; text-align: left; }
.samples button + button { border-top: 1px solid var(--stub); }
.samples button span { font: 18px var(--mono); }
.samples button:hover, .reset:hover, .venue:hover h2 { color: var(--seal); }
.log { overflow-y: auto; max-height: clamp(240px, 100dvh - 425px, 620px); padding: 0 4px; margin: 12px -4px 20px; }
article { padding: 6px 0 12px; overflow-wrap: anywhere; }
.question { white-space: pre-wrap; margin-left: auto; max-width: 86%; width: fit-content; background: var(--curtain); color: var(--card); padding: 7px 15px; border-radius: 10px 10px 0 10px; }
.byline { justify-content: flex-start; margin: 14px 0 4px; font-size: var(--fs-xs); color: var(--mist); }
.byline strong { font: bold var(--fs-md) var(--serif); color: var(--curtain); }
.answer { white-space: pre-wrap; }
.show { margin-top: 12px; padding: 14px 18px; border: 1px solid var(--line); background: var(--paper); }
.show-heading { display: flex; justify-content: space-between; gap: 12px; margin-bottom: 6px; }
.show h2 { font-size: var(--fs-md); }
.show strong { color: var(--seal); white-space: nowrap; }
.show a { color: var(--curtain); text-underline-offset: 3px; }
.tags, .rule { margin-top: 8px; padding-top: 8px; border-top: 1px dashed var(--line); font-size: var(--fs-xs); }
.tags { color: var(--mist); }
.rule { white-space: pre-wrap; }
.quote { margin-top: 12px; padding: 14px 18px; background: var(--paper); border-left: 3px solid var(--curtain); }
.quote h2 { margin-bottom: 6px; font-size: var(--fs-md); }
.quote strong { color: var(--seal); }
.quote small { color: var(--mist); }
.venue { color: var(--ink); text-decoration: none; margin-top: 12px; border: 1px solid var(--line); background: var(--paper); }
.venue div { padding: 12px 15px; font-size: var(--fs-xs); }
.venue h2 { font-size: var(--fs-md); margin-bottom: 6px; }
.venue span { flex: none; align-self: stretch; display: flex; align-items: center; border-left: 1px dashed var(--line); padding: 0 16px; font-size: var(--fs-xs); }
.failure { color: var(--seal); margin-top: 10px; }
.failure button { text-decoration: underline; }
.composer { background: #fffef8; padding: 12px; border: 1px solid var(--line); border-radius: 6px; }
.composer:focus-within { border-color: var(--curtain); }
textarea { display: block; resize: none; width: 100%; background: none; color: var(--ink); border: 0; outline: none; font: 16px/1.6 var(--sans); }
.actions { margin-top: 6px; }
.actions span { color: var(--mist); font: 12px var(--mono); }
.actions button { color: var(--card); background: var(--curtain); padding: 8px 20px; border-radius: 4px; }
.actions button:enabled:hover { background: var(--ink); }
.waiting, .hint { color: var(--mist); font-size: var(--fs-xs); margin-top: 10px; }
@media (max-width: 560px) {
  .assistant { padding: 0 16px 14px; }
  .mast { padding: 16px 0; }
  h1 { font-size: 27px; }
  .theater { display: none; }
  .samples { padding: 20px 0; }
  .venue span { padding: 0 8px; }
}
</style>

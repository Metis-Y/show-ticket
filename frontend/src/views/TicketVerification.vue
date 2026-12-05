<template>
  <section class="verification">
    <h1 class="page-title">票券核销</h1>
    <label class="field">
      演出场次
      <select v-model="selected" :disabled="busy">
        <option value="">请选择演出</option>
        <option v-for="show in shows" :key="show.id" :value="show.id">
          {{ show.title }} · {{ format(show.startTime) }}
        </option>
      </select>
    </label>

    <template v-if="selected">
      <form v-if="hasPermission('ticket:verify')" class="panel verify-form" @submit.prevent="start">
        <fieldset class="mode">
          <legend>凭证输入方式</legend>
          <label><input v-model="mode" type="radio" value="manual" :disabled="busy"> 手动输入</label>
          <label><input v-model="mode" type="radio" value="simulate" :disabled="busy"> 模拟扫码</label>
        </fieldset>
        <label class="field">
          {{ mode === 'simulate' ? '模拟扫码结果' : '核销凭证' }}
          <input v-model.trim="code" maxlength="90" :disabled="busy" autocomplete="off" required
                 :placeholder="mode === 'simulate' ? '粘贴电子票上的实际凭证' : '输入电子票上的凭证'">
        </label>
        <div class="actions">
          <button type="submit" class="btn btn-primary" :disabled="busy">{{ busy ? '正在核销…' : '提交核销' }}</button>
          <button v-if="pending?.showId === selected && !busy" type="button" class="btn btn-ghost"
                  @click="submit(pending)">重试上次请求</button>
        </div>
        <p v-if="message" :class="{ failed }" role="status">{{ message }}</p>
      </form>

      <section class="panel" aria-labelledby="admission-heading">
        <h2 id="admission-heading">实时入场统计</h2>
        <dl v-if="stats" class="stats">
          <div><dt>有效售票</dt><dd>{{ stats.sold }}</dd></div>
          <div><dt>已核销</dt><dd>{{ stats.used }}</dd></div>
          <div><dt>待入场</dt><dd>{{ stats.pending }}</dd></div>
          <div><dt>核销率</dt><dd>{{ stats.rate }}%</dd></div>
        </dl>
        <p v-else-if="!readError" role="status">正在读取入场数据…</p>
        <p v-if="readError" class="failed" role="alert">{{ readError }}</p>
        <button type="button" class="btn btn-ghost" @click="reload">刷新</button>
      </section>

      <section class="panel" aria-labelledby="record-heading">
        <h2 id="record-heading">核销记录</h2>
        <div v-if="rows.length" class="table-wrap">
          <table>
            <thead><tr><th scope="col">核销时间</th><th scope="col">票券 ID</th><th scope="col">验票员 ID</th></tr></thead>
            <tbody>
              <tr v-for="row in rows" :key="row.id">
                <td>{{ format(row.createdAt, 19) }}</td><td>{{ row.ticketId }}</td><td>{{ row.staffId }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else-if="recordsLoaded">暂无核销记录。</p>
        <nav v-if="total" class="actions pages" aria-label="核销记录分页">
          <button type="button" class="btn btn-ghost" :disabled="page <= 1" @click="turn(page - 1)">上一页</button>
          <span>第 {{ page }} / {{ Math.ceil(total / 15) }} 页 · 共 {{ total }} 条</span>
          <button type="button" class="btn btn-ghost" :disabled="page * 15 >= total" @click="turn(page + 1)">下一页</button>
        </nav>
      </section>
    </template>
  </section>
</template>

<script setup>
import { onMounted, onUnmounted, ref, watch } from 'vue'
import request from '../api'
import { hasPermission } from '../auth'
import { watchNotifications } from '../ws'

const shows = ref([])
const selected = ref('')
const mode = ref('manual')
const code = ref('')
const busy = ref(false)
const message = ref('')
const failed = ref(false)
const pending = ref(null)
const stats = ref(null)
const rows = ref([])
const page = ref(1)
const total = ref(0)
const recordsLoaded = ref(false)
const readError = ref('')
let revision = 0
let unsubscribe

function format(time, length = 16) {
  return time?.replace('T', ' ').slice(0, length) || '时间待公布'
}

function newRequestId() {
  if (crypto.randomUUID) return crypto.randomUUID()
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}

function start() {
  const existing = pending.value
  const attempt = existing?.showId === selected.value && existing.code === code.value
    ? existing
    : { showId: selected.value, code: code.value, requestId: newRequestId() }
  return submit(attempt)
}

async function submit(attempt) {
  if (busy.value) return
  pending.value = attempt
  busy.value = true
  failed.value = false
  message.value = ''
  try {
    const result = await request.post('/staff/ticket-verifications', attempt, { rawResult: true })
    if (result.success) {
      pending.value = null
      code.value = ''
      message.value = result.data.replayed ? '原请求已成功处理' : '核销成功'
      await reload()
    } else {
      failed.value = true
      const uncertain = !result.errorMsg || result.errorMsg === '服务器异常'
      message.value = uncertain ? '结果暂未确认，请重试上次请求。' : result.errorMsg
      if (!uncertain) pending.value = null
    }
  } catch (error) {
    failed.value = true
    const status = error.response?.status
    const uncertain = !status || status >= 500
    message.value = uncertain ? '结果暂未确认，请重试上次请求。'
      : error.response?.data?.errorMsg || '核销请求失败'
    if (!uncertain) pending.value = null
  } finally {
    busy.value = false
  }
}

async function reload() {
  const show = selected.value
  if (!show) return
  const current = ++revision
  try {
    const [summary, list] = await Promise.all([
      request.get(`/staff/shows/${show}/admission`),
      request.get(`/staff/shows/${show}/verifications`, { params: { page: page.value }, withTotal: true })
    ])
    if (current !== revision) return
    stats.value = summary
    rows.value = list.data || []
    total.value = list.total ?? 0
    recordsLoaded.value = true
    readError.value = ''
  } catch (error) {
    if (current === revision) readError.value = error.response?.data?.errorMsg || '入场数据加载失败'
  }
}

function turn(next) {
  page.value = next
  return reload()
}

watch(selected, (show) => {
  unsubscribe?.()
  revision++
  stats.value = null
  rows.value = []
  total.value = 0
  page.value = 1
  recordsLoaded.value = false
  readError.value = ''
  message.value = ''
  if (show) {
    reload()
    unsubscribe = watchNotifications('/topic/admission/' + show, reload)
  }
})

onMounted(async () => {
  try {
    shows.value = await request.get('/staff/shows') || []
  } catch {
    // 接口失败由公共客户端提示。
  }
})

onUnmounted(() => {
  revision++
  unsubscribe?.()
})
</script>

<style scoped>
.verification { display: grid; gap: 18px; }
.panel { display: grid; gap: 12px; padding: 16px; background: var(--card); border: 1px solid var(--line); }
.field { display: grid; gap: 5px; }
.field select, .field input { padding: 8px; color: var(--ink); background: var(--paper); border: 1px solid var(--line); font: inherit; }
.mode { display: flex; gap: 16px; margin: 0; border: 1px solid var(--line); }
.actions { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }
.stats { display: grid; grid-template-columns: repeat(auto-fit, minmax(100px, 1fr)); gap: 12px; margin: 0; }
.stats div { border-top: 1px solid var(--line); padding-top: 4px; }
dt { color: var(--mist); }
dd { margin: 0; font-size: var(--fs-lg); font-weight: 700; }
.panel > button { justify-self: start; }
.table-wrap { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; text-align: left; }
th, td { padding: 7px 10px; border-bottom: 1px solid var(--line); }
.pages { justify-content: flex-end; }
.failed { color: var(--seal); }
</style>

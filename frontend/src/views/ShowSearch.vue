<template>
  <div>
    <header class="ticket masthead">
      <div class="stub"><span class="stub-vert">演出检索</span><span class="stub-date">北京时间</span></div>
      <div class="tear"></div>
      <div class="ticket-main">
        <h1 class="page-title">找演出</h1>
        <form @submit.prevent="search">
          <div class="search-bar">
            <input v-model.trim="filters.keyword" placeholder="演出、票区或场馆名" aria-label="搜索关键词" />
            <button type="submit" class="btn btn-primary" :disabled="busy">搜索</button>
          </div>
          <div class="filters">
            <label>演出类型
              <select v-model="filters.type">
                <option value="">全部类型</option>
                <option v-for="t in types" :key="t.id" :value="t.id">{{ t.name }}</option>
              </select>
            </label>
            <label>售票状态
              <select v-model="filters.saleState">
                <option value="">全部状态</option>
                <option v-for="(label,key) in states" :key="key" :value="key">{{ label }}</option>
              </select>
            </label>
            <label>退票条件
              <select v-model="filters.refund">
                <option value="">不限</option>
                <option value="open">当前仍可退</option>
                <option value="enabled">支持普通退票</option>
                <option value="disabled">不支持普通退票</option>
              </select>
            </label>
            <label>城市<input v-model.trim="filters.city" placeholder="如上海" /></label>
            <label>商圈<input v-model.trim="filters.area" placeholder="如人民广场" /></label>
            <label>排序
              <select v-model="filters.sort">
                <option value="START_ASC">开演从早到晚</option>
                <option value="START_DESC">开演从晚到早</option>
                <option value="PRICE_ASC">票价从低到高</option>
                <option value="PRICE_DESC">票价从高到低</option>
              </select>
            </label>
          </div>
          <div class="filters ranges">
            <label>开演日期从<input type="date" v-model="filters.from" /></label>
            <label>至（含当天）<input type="date" v-model="filters.to" /></label>
            <label>最低价（元）<input type="number" step="0.01" min="0" placeholder="0" v-model="filters.min" /></label>
            <label>最高价（元）<input type="number" step="0.01" min="0" placeholder="不限" v-model="filters.max" /></label>
          </div>
          <div class="controls">
            <button type="button" class="reset" @click="reset">重置条件</button>
            <button type="submit" class="btn btn-ghost" :disabled="busy">应用筛选</button>
          </div>
        </form>
      </div>
    </header>
    <p v-if="error" class="empty error" role="alert">{{ error }}</p>
    <p v-else-if="busy" class="empty" role="status">正在查找演出…</p>
    <p v-else-if="!page.records.length" class="empty">没有符合条件的演出，可调整日期或预算后再试。</p>
    <template v-else>
      <header class="results">
        <h2 class="item-title">共 {{ page.total }} 场</h2>
        <span>余票以实际抢票结果为准</span>
      </header>
      <ShowList :shows="page.records" link-venue />
    </template>
    <nav v-if="!error && page.total > page.size" class="pager" aria-label="搜索结果翻页">
      <button class="btn btn-ghost" :disabled="busy || page.current <= 1" @click="load(page.current - 1)">上一页</button>
      <span>{{ page.current }} / {{ Math.ceil(page.total / page.size) }}</span>
      <button class="btn btn-ghost" :disabled="busy || page.current * page.size >= page.total" @click="load(page.current + 1)">下一页</button>
    </nav>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import ShowList from '../ShowList.vue'
import request from '../api'

const states = { ON_SALE: '在售有票', UPCOMING: '未开售', SOLD_OUT: '售罄', STOPPED: '已停售', ENDED: '已结束', INCOMPLETE: '信息待补充' }
const initial = () => ({ keyword: '', city: '', area: '', type: '', saleState: '', sort: 'START_ASC',
  refund: '', min: '', max: '', from: '', to: '' })
const filters = ref(initial())
const page = ref({ records: [] })
const types = ref([])
const busy = ref(true)
const error = ref('')
let applied = {}
let revision = 0

function reset() {
  filters.value = initial()
  search()
}

function search() {
  const { from, to, min, max, refund, ...rest } = filters.value
  if (from && to && from > to) return invalid('起始日期不能晚于结束日期')
  if (min !== '' && max !== '' && min > max) return invalid('最低价不能超过最高价')
  applied = Object.fromEntries(Object.entries(rest).filter(([, value]) => value !== ''))
  if (from) applied.start = from + 'T00:00:00'
  if (to) applied.end = new Date(Date.parse(to + 'T00:00:00Z') + 86400000).toISOString().slice(0, 19)
  if (min !== '') applied.minPriceFen = Math.round(min * 100)
  if (max !== '') applied.maxPriceFen = Math.round(max * 100)
  if (refund === 'open') applied.withinRefundWindow = true
  else if (refund) applied.refundEnabled = refund === 'enabled'
  load(1)
}

function invalid(message) {
  error.value = message
  busy.value = false
}

async function load(current) {
  const version = ++revision
  busy.value = true
  error.value = ''
  try {
    const result = await request.get('/show/search', { params: { ...applied, current } })
    if (version !== revision) return
    page.value = result
    if (current > 1 || window.scrollY > 400) window.scrollTo({ top: 0 })
  } catch (err) {
    if (version === revision) error.value = err.message || '搜索失败，请重试'
  } finally {
    if (version === revision) busy.value = false
  }
}

onMounted(() => {
  search()
  request.get('/show-type/list').then(data => { types.value = data || [] })
})
</script>

<style scoped>
.search-bar, .controls, .results { display: flex; gap: 10px; align-items: center; margin-top: 14px; }
.search-bar input { flex: 1; }
.filters { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px 14px; margin-top: 12px; }
.ranges { grid-template-columns: 1.3fr 1.3fr 1fr 1fr; }
label, .results { font-size: var(--fs-xs); color: var(--mist); }
label { display: grid; gap: 3px; min-width: 0; }
input, select { width: 100%; min-width: 0; padding: 8px; font: 14px/1.5 var(--sans); background: var(--paper); color: var(--ink); border: 1px solid var(--line); border-radius: 3px; }
.controls, .results { justify-content: space-between; }
.reset { padding: 4px 0; cursor: pointer; background: transparent; border: 0; color: var(--mist); text-decoration: underline; }
.results { margin-bottom: 13px; }
.results h2 { color: var(--ink); }
.error { color: var(--seal); }
@media (max-width: 710px) {
  .masthead { mask: none; }
  .stub, .tear { display: none; }
  .masthead .ticket-main { padding: 16px; }
  .filters { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
}
</style>

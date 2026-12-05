<template>
  <section class="audit">
    <h1 class="page-title">操作审计</h1>
    <form class="filters" @submit.prevent="search">
      <label>操作人 ID<input v-model.trim="filters.userId" inputmode="numeric" pattern="[1-9][0-9]*" /></label>
      <label>业务模块<input v-model.trim="filters.module" maxlength="64" /></label>
      <label>操作结果
        <select v-model="filters.success">
          <option value="">全部</option>
          <option value="true">成功</option>
          <option value="false">失败</option>
        </select>
      </label>
      <label>开始时间<input v-model="filters.startTime" type="datetime-local" /></label>
      <label>结束时间<input v-model="filters.endTime" type="datetime-local" /></label>
      <div class="filter-actions">
        <button type="submit" class="btn btn-primary" :disabled="loading">查询</button>
        <button type="button" class="btn btn-ghost" :disabled="loading" @click="reset">重置</button>
      </div>
    </form>

    <p v-if="loading" role="status">正在加载日志…</p>
    <p v-else-if="error" role="alert">{{ error }}</p>
    <p v-else-if="!rows.length" role="status">暂无符合条件的日志。</p>
    <div v-else class="table-wrap">
      <table aria-label="操作日志">
        <thead>
          <tr><th scope="col">时间</th><th scope="col">操作人 ID</th><th scope="col">模块</th>
            <th scope="col">操作</th><th scope="col">结果</th><th scope="col">详情</th></tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="row.id">
            <td class="date">{{ formatTime(row.createTime) }}</td>
            <td>{{ row.userId }}</td>
            <td>{{ row.module }}</td>
            <td>{{ row.action }}</td>
            <td :class="{ failed: !row.success }">{{ row.success ? '成功' : '失败' }}</td>
            <td><button type="button" class="detail-button" @click="openDetail(row.id)">查看</button></td>
          </tr>
        </tbody>
      </table>
    </div>
    <nav v-if="total" class="pagination" aria-label="日志分页">
      <button type="button" class="btn btn-ghost" :disabled="loading || page <= 1" @click="load(page - 1)">上一页</button>
      <span>第 {{ page }} / {{ pageCount }} 页 · 共 {{ total }} 条</span>
      <button type="button" class="btn btn-ghost" :disabled="loading || page >= pageCount" @click="load(page + 1)">下一页</button>
    </nav>

    <dialog ref="dialog" aria-labelledby="log-detail-title" @close="closeDetail">
      <header>
        <h2 id="log-detail-title">日志详情</h2>
        <form method="dialog"><button class="btn btn-ghost" autofocus>关闭</button></form>
      </header>
      <p v-if="detailLoading" role="status">正在加载详情…</p>
      <p v-else-if="detailError" role="alert">{{ detailError }}</p>
      <dl v-else-if="detail">
        <dt>日志 ID</dt><dd>{{ detail.id }}</dd>
        <dt>操作人 ID</dt><dd>{{ detail.userId }}</dd>
        <dt>业务模块</dt><dd>{{ detail.module }}</dd>
        <dt>操作类型</dt><dd>{{ detail.action }}</dd>
        <dt>操作对象 ID</dt><dd>{{ detail.targetId ?? '—' }}</dd>
        <dt>操作结果</dt><dd>{{ detail.success ? '成功' : '失败' }}</dd>
        <dt>失败原因</dt><dd>{{ detail.reason || '—' }}</dd>
        <dt>执行耗时</dt><dd>{{ detail.durationMs }} ms</dd>
        <dt>请求路径</dt><dd>{{ detail.path || '—' }}</dd>
        <dt>请求方法</dt><dd>{{ detail.method || '—' }}</dd>
        <dt>操作时间</dt><dd>{{ formatTime(detail.createTime) }}</dd>
      </dl>
    </dialog>
  </section>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import request from '../api'

const emptyFilters = () => ({ userId: '', module: '', success: '', startTime: '', endTime: '' })
const filters = reactive(emptyFilters())
let applied = emptyFilters()
const rows = ref([])
const total = ref(0)
const page = ref(1)
const pageCount = computed(() => Math.max(1, Math.ceil(total.value / 15)))
const loading = ref(false)
const error = ref('')
const dialog = ref(null)
const detail = ref(null)
const detailLoading = ref(false)
const detailError = ref('')
let detailRequest = 0

function formatTime(value) {
  return value?.replace('T', ' ') || '—'
}

async function load(nextPage) {
  loading.value = true
  error.value = ''
  try {
    const params = Object.fromEntries(Object.entries(applied).filter(([, value]) => value !== ''))
    if (params.endTime) params.endTime = params.endTime.slice(0, 16) + ':59.999'
    const result = await request.get('/admin/operation-logs', {
      params: { ...params, page: nextPage },
      withTotal: true
    })
    rows.value = result.data || []
    total.value = result.total ?? 0
    page.value = nextPage
  } catch (err) {
    error.value = err.response?.data?.errorMsg || err.message || '日志加载失败'
    rows.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

function search() {
  applied = { ...filters }
  return load(1)
}

function reset() {
  Object.assign(filters, emptyFilters())
  return search()
}

async function openDetail(id) {
  const current = ++detailRequest
  detail.value = null
  detailError.value = ''
  detailLoading.value = true
  dialog.value.showModal()
  try {
    const entry = await request.get('/admin/operation-logs/' + id)
    if (current === detailRequest) detail.value = entry
  } catch (err) {
    if (current === detailRequest) detailError.value = err.response?.data?.errorMsg || err.message || '详情加载失败'
  } finally {
    if (current === detailRequest) detailLoading.value = false
  }
}

function closeDetail() {
  detailRequest += 1
}

onMounted(() => load(1))
</script>

<style scoped>
.audit { display: grid; gap: 18px; }
.filters {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(175px, 1fr));
  gap: 12px;
  padding: 16px;
  background: var(--card);
  border: 1px solid var(--line);
}
.filters label { display: grid; gap: 4px; font-size: var(--fs-xs); }
.filters input, .filters select {
  min-width: 0;
  min-height: 38px;
  padding: 6px 8px;
  border: 1px solid var(--line);
  background: var(--paper);
  color: var(--ink);
  font: inherit;
}
.filter-actions, .pagination { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.filter-actions { align-self: end; }
.pagination { justify-content: flex-end; }
.table-wrap { overflow-x: auto; border: 1px solid var(--line); }
table { width: 100%; border-collapse: collapse; background: var(--card); text-align: left; }
th, td { padding: 9px 10px; border-bottom: 1px solid var(--line); overflow-wrap: anywhere; }
th { background: var(--stub); white-space: nowrap; }
tr:last-child td { border-bottom: 0; }
.date { white-space: nowrap; font-variant-numeric: tabular-nums; }
.failed { color: var(--seal); }
.detail-button { background: transparent; border: 0; color: var(--curtain); text-decoration: underline; cursor: pointer; }
dialog { width: min(90vw, 520px); background: var(--card); color: var(--ink); border: 1px solid var(--line); padding: 20px; }
dialog::backdrop { background: rgb(29 43 35 / 55%); }
dialog header { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
dl { display: grid; grid-template-columns: max-content 1fr; gap: 6px 16px; margin: 0; }
dt { color: var(--mist); }
dd { margin: 0; min-width: 0; overflow-wrap: anywhere; }
</style>

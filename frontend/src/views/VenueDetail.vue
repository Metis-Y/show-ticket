<template>
  <div class="page-inner" v-if="venue">
    <section class="ticket masthead">
      <div class="stub">
        <span class="stub-vert">{{ venue.area }}</span>
      </div>
      <div class="tear"></div>
      <div class="ticket-main">
        <img v-if="venue.images" class="hero-photo" :src="firstImg(venue.images)" :alt="venue.name" />
        <h1 class="page-title">{{ venue.name }}</h1>
        <p class="addr">{{ venue.area }} {{ venue.address }}</p>
        <dl class="meta">
          <div>
            <dt>营业时间</dt>
            <dd>{{ venue.openHours }}</dd>
          </div>
          <div>
            <dt>评分</dt>
            <dd>{{ (venue.score / 10).toFixed(1) }} 分</dd>
          </div>
          <div>
            <dt>均价</dt>
            <dd><span class="price">¥{{ yuan(venue.avgPrice) }}</span></dd>
          </div>
          <div>
            <dt>看过</dt>
            <dd>{{ uv }} 人</dd>
          </div>
        </dl>
      </div>
    </section>

    <h2 class="section-title">近期演出</h2>
    <div v-if="loaded && !shows.length" class="empty">这个场馆暂无近期演出</div>
    <ShowList :shows="shows" />
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import request from '../api'
import ShowList from '../ShowList.vue'

const route = useRoute()
const venue = ref(null)
const uv = ref(0)
const shows = ref([])
const loaded = ref(false)

onMounted(async () => {
  const id = route.params.id
  venue.value = await request.get('/venue/' + id)
  uv.value = await request.get('/venue/uv/' + id)
  shows.value = await request.get('/show/list/' + id) || []
  loaded.value = true
})

function yuan(v) {
  return (v / 100).toFixed(0)
}

function firstImg(images) {
  return String(images).split(',')[0]
}
</script>

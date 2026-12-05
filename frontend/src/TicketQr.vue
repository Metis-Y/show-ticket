<template>
  <canvas ref="canvas" width="246" height="246" role="img" aria-label="电子票核销二维码"></canvas>
</template>

<script setup>
import { ref, watchEffect } from 'vue'
import { ticketQr } from './ticketQr'

const props = defineProps({ code: { type: String, required: true } })
const canvas = ref(null)

watchEffect(() => {
  const context = canvas.value?.getContext('2d')
  if (!context) return
  const matrix = ticketQr(props.code)
  const cell = 6
  const quiet = 6
  context.fillStyle = 'white'
  context.fillRect(0, 0, canvas.value.width, canvas.value.height)
  context.fillStyle = 'black'
  matrix.forEach((row, y) => row.forEach((black, x) => {
    if (black) context.fillRect((x + quiet) * cell, (y + quiet) * cell, cell, cell)
  }))
})
</script>

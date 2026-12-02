<template>
  <div ref="el" class="echart"></div>
</template>

<script setup>
import * as echarts from 'echarts'
import { onMounted, onBeforeUnmount, ref, watch } from 'vue'

const props = defineProps({
  option: { type: Object, required: true }
})

const el = ref(null)
let chart = null

onMounted(() => {
  chart = echarts.init(el.value)
  chart.setOption(props.option)
  window.addEventListener('resize', onResize)
})

function onResize() {
  if (chart) chart.resize()
}

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  if (chart) {
    chart.dispose()
    chart = null
  }
})

watch(() => props.option, (opt) => {
  if (chart && opt) chart.setOption(opt, true)
}, { deep: true })

defineExpose({ getChart: () => chart })
</script>

<style scoped>
.echart {
  width: 100%;
  height: 360px;
}
</style>
<template>
  <div>
    <AdminCard title="运营看板" note="基于查询日志与用户反馈的赞踩比、查询量趋势、通道与数据源分布">
      <template #actions>
        <el-radio-group v-model="days" size="small" @change="load">
          <el-radio-button :value="7">近 7 天</el-radio-button>
          <el-radio-button :value="30">近 30 天</el-radio-button>
        </el-radio-group>
        <AppButton @click="load">刷新</AppButton>
      </template>

      <div class="stat-cards">
        <div class="stat-card">
          <div class="stat-value">{{ data.totalQueries || 0 }}</div>
          <div class="stat-label">总查询数</div>
        </div>
        <div class="stat-card">
          <div class="stat-value like">{{ data.totalLikes || 0 }}</div>
          <div class="stat-label">有帮助</div>
        </div>
        <div class="stat-card">
          <div class="stat-value dislike">{{ data.totalDislikes || 0 }}</div>
          <div class="stat-label">有问题</div>
        </div>
        <div class="stat-card">
          <div class="stat-value">{{ likeRatioText }}%</div>
          <div class="stat-label">赞踩比</div>
        </div>
        <div class="stat-card">
          <div class="stat-value">{{ Math.round(data.avgElapsedMs || 0) }} 毫秒</div>
          <div class="stat-label">平均耗时</div>
        </div>
      </div>

      <div class="chart-row">
        <div class="chart-box">
          <div class="chart-title">查询量趋势</div>
          <div ref="trendRef" class="chart-canvas"></div>
        </div>
        <div class="chart-box">
          <div class="chart-title">通道分布</div>
          <div ref="channelRef" class="chart-canvas"></div>
        </div>
      </div>

      <div class="chart-box full">
        <div class="chart-title">数据源查询分布</div>
        <div ref="datasourceRef" class="chart-canvas tall"></div>
      </div>
    </AdminCard>
  </div>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount, nextTick } from 'vue'
import { ElMessage } from 'element-plus'
import * as echarts from 'echarts'
import { getDashboard } from '@/api'
import { CHANNEL_LABELS, labelOf } from '@/utils/labels'
import AdminCard from '@/components/common/AdminCard.vue'
import { AppButton } from '@/components/base'

const days = ref(7)
const data = ref({})
const trendRef = ref(null)
const channelRef = ref(null)
const datasourceRef = ref(null)
let trendChart, channelChart, datasourceChart

const likeRatioText = ref('0')

async function load() {
  try {
    data.value = await getDashboard(days.value)
    likeRatioText.value = (data.value.likeRatio || 0).toFixed(1)
    await nextTick()
    renderTrend()
    renderChannel()
    renderDatasource()
  } catch (e) {
    ElMessage.error('加载看板失败')
  }
}

function renderTrend() {
  if (!trendRef.value) return
  trendChart = trendChart || echarts.init(trendRef.value)
  const daily = data.value.dailyTrend || []
  trendChart.setOption({
    tooltip: { trigger: 'axis' },
    grid: { left: 40, right: 20, top: 20, bottom: 30 },
    xAxis: { type: 'category', data: daily.map(d => String(d.day).slice(5)) },
    yAxis: { type: 'value' },
    series: [{ type: 'line', smooth: true, areaStyle: {}, data: daily.map(d => d.cnt), name: '查询量' }]
  })
}

function renderChannel() {
  if (!channelRef.value) return
  channelChart = channelChart || echarts.init(channelRef.value)
  const dist = data.value.channelDist || []
  channelChart.setOption({
    tooltip: { trigger: 'item' },
    legend: { bottom: 0 },
    series: [{
      type: 'pie', radius: ['40%', '70%'],
      data: dist.map(d => ({ name: labelOf(CHANNEL_LABELS, d.channel, d.channel), value: d.cnt }))
    }]
  })
}

function renderDatasource() {
  if (!datasourceRef.value) return
  datasourceChart = datasourceChart || echarts.init(datasourceRef.value)
  const dist = data.value.datasourceDist || []
  datasourceChart.setOption({
    tooltip: { trigger: 'axis' },
    grid: { left: 40, right: 20, top: 20, bottom: 30 },
    xAxis: { type: 'category', data: dist.map(d => '#' + d.datasourceId), axisLabel: { rotate: 30 } },
    yAxis: { type: 'value' },
    series: [{ type: 'bar', data: dist.map(d => d.cnt), name: '查询量' }]
  })
}

function onResize() {
  trendChart?.resize()
  channelChart?.resize()
  datasourceChart?.resize()
}

onMounted(() => {
  load()
  window.addEventListener('resize', onResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  trendChart?.dispose()
  channelChart?.dispose()
  datasourceChart?.dispose()
})
</script>

<style scoped>
.stat-cards {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 12px;
  margin-bottom: 20px;
}
.stat-card {
  background: var(--color-slate-mist);
  border-radius: 10px;
  padding: 16px;
  text-align: center;
}
.stat-value {
  font-size: 24px;
  font-weight: 600;
  color: var(--color-text);
}
.stat-value.like { color: #10b981; }
.stat-value.dislike { color: #ef4444; }
.stat-label {
  font-size: 12px;
  color: var(--color-text-secondary);
  margin-top: 4px;
}
.chart-row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
  margin-bottom: 16px;
}
.chart-box {
  background: #fff;
  border: 1px solid var(--color-border);
  border-radius: 10px;
  padding: 16px;
}
.chart-box.full { margin-top: 4px; }
.chart-title {
  font-size: 14px;
  font-weight: 500;
  margin-bottom: 12px;
}
.chart-canvas {
  height: 260px;
}
.chart-canvas.tall {
  height: 320px;
}
@media (max-width: 900px) {
  .stat-cards { grid-template-columns: repeat(2, 1fr); }
  .chart-row { grid-template-columns: 1fr; }
}
</style>

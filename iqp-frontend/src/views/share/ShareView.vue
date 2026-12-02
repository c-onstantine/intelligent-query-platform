<template>
  <div class="share-page">
    <div class="share-card">
      <template v-if="error">
        <div class="share-status">
          <el-result icon="warning" title="分享不可用" :sub-title="error" />
        </div>
      </template>
      <template v-else-if="data">
        <div class="share-question">{{ data.question }}</div>
        <div v-if="data.summary" class="share-summary">{{ data.summary }}</div>

        <div v-if="data.error" class="error-note">{{ data.error }}</div>

        <ChartView v-if="chartOption" :option="chartOption" class="share-chart" />

        <ResultTable
          :columns="columns"
          :rows="data.resultRows || []"
          :total="data.rowCount"
        />

        <div class="share-meta">
          数据截至 {{ data.executedAt }} · 浏览 {{ data.viewCount }} 次
          <a v-if="chartOption"
             class="server-image" :href="imageUrl" target="_blank" download>下载图表</a>
        </div>
      </template>
      <template v-else>
        <div class="share-status muted">加载中…</div>
      </template>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { readShare } from '@/api'
import { buildChartOption } from '@/utils/chartOption'
import ChartView from '@/components/business/ChartView.vue'
import ResultTable from '@/components/business/ResultTable.vue'

const route = useRoute()
const data = ref(null)
const error = ref('')

const columns = computed(() => (data.value && data.value.resultColumns) || [])
const imageUrl = computed(() => `/api/v1/share/${route.params.token}/image`)

const chartOption = computed(() => {
  const chart = data.value?.chartConfig
  if (!chart || !chart.type || chart.type === 'table') return null
  return buildChartOption(chart, columns.value, (data.value?.resultRows || []).slice(0, 50))
})

onMounted(async () => {
  // og:image：IM/Wiki 抓取分享链接时的预览图（服务端渲染 PNG）
  const ogImage = document.createElement('meta')
  ogImage.setAttribute('property', 'og:image')
  ogImage.setAttribute('content', `${window.location.origin}/api/v1/share/${route.params.token}/image`)
  document.head.appendChild(ogImage)
  const ogTitle = document.createElement('meta')
  ogTitle.setAttribute('property', 'og:title')
  ogTitle.setAttribute('content', '智能问数平台 · 数据分析分享')
  document.head.appendChild(ogTitle)
  try {
    data.value = await readShare(route.params.token)
  } catch (e) {
    error.value = e?.message || '分享不存在或已失效'
  }
})
</script>

<style scoped>
.share-page {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--color-slate-mist);
  display: flex;
  justify-content: center;
  align-items: flex-start;
  padding: 40px 16px;
}

.share-card {
  width: 100%;
  max-width: 960px;
  background: #ffffff;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-cards);
  padding: 28px 32px;
}

.share-question {
  font-size: 18px;
  font-weight: 600;
  color: var(--color-text);
  margin-bottom: 12px;
}

.share-summary {
  font-size: 14px;
  line-height: 1.8;
  color: var(--color-text-secondary);
  margin-bottom: 16px;
  white-space: pre-wrap;
}

.share-chart {
  margin-bottom: 16px;
  margin-top: 8px;
}

.share-meta {
  margin-top: 16px;
  font-size: 12px;
  color: var(--color-slate);
  border-top: 1px solid var(--color-border);
  padding-top: 12px;
}

.server-image {
  margin-left: 16px;
  color: var(--el-color-primary);
}

@media (max-width: 640px) {
  .share-page {
    padding: 16px 10px;
  }

  .share-card {
    padding: 18px 16px;
  }

  .share-question {
    font-size: 16px;
  }
}
</style>
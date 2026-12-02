<template>
  <div>
    <AdminCard title="调用日志">
      <template #actions>
        <AppButton @click="load">刷新</AppButton>
      </template>

      <el-radio-group v-model="mode" @change="load">
        <el-radio-button value="llm">LLM 调用日志</el-radio-button>
        <el-radio-button value="query">查询执行日志</el-radio-button>
      </el-radio-group>

      <!-- LLM 日志 -->
      <template v-if="mode === 'llm'">
        <FilterBar>
          <AppSelect v-model="llmQuery.step" :options="stepOptions" width="140px"
            placeholder="步骤" @change="load" />
          <AppSelect v-model="llmQuery.status" :options="logStatusOptions" width="120px"
            placeholder="状态" @change="load" />
          <AppInput v-model="llmQuery.keyword" placeholder="搜索输入内容" width="220px"
            @keyup.enter="load" @clear="load" />
          <AppButton @click="load">查询</AppButton>
        </FilterBar>
        <DataTable :data="llmLogs" :columns="llmColumns" :actions-width="80">
          <template #cell-step="{ row }">
            <StatusTag :type="stepType(row.step)" :text="labelOf(STEP_LABELS, row.step, row.step)" />
          </template>
          <template #cell-status="{ row }">
            <StatusTag :type="row.status === 'SUCCESS' ? 'success' : 'danger'" :text="labelOf(RUN_STATUS_LABELS, row.status)" />
          </template>
          <template #cell-input="{ row }">{{ inputSummary(row.inputText) }}</template>
          <template #cell-tokens="{ row }">{{ row.inputTokens ?? '—' }} / {{ row.outputTokens ?? '—' }}</template>
          <template #cell-elapsed="{ row }">{{ row.elapsedMs ?? '—' }}</template>
          <template #cell-time="{ row }">{{ formatTime(row.createdAt) }}</template>
          <template #actions="{ row }">
            <TableAction @click="openDetail(row)">详情</TableAction>
          </template>
        </DataTable>
      </template>

      <!-- 查询日志 -->
      <template v-else>
        <FilterBar>
          <AppSelect v-model="queryLogQuery.channel" :options="channelOptions" width="140px"
            placeholder="通道" @change="load" />
          <AppSelect v-model="queryLogQuery.status" :options="logStatusOptions" width="120px"
            placeholder="状态" @change="load" />
          <AppInput v-model="queryLogQuery.keyword" placeholder="搜索 SQL" width="220px"
            @keyup.enter="load" @clear="load" />
          <AppButton @click="load">查询</AppButton>
        </FilterBar>
        <DataTable :data="queryLogs" :columns="queryColumns">
          <template #cell-channel="{ row }">
            <StatusTag :type="row.routeChannel === 'SEMANTIC' ? 'success' : 'warning'"
              :text="labelOf(CHANNEL_LABELS, row.routeChannel)" />
          </template>
          <template #cell-status="{ row }">
            <StatusTag :type="row.status === 'SUCCESS' ? 'success' : 'danger'" :text="labelOf(RUN_STATUS_LABELS, row.status)" />
          </template>
          <template #cell-sql="{ row }">{{ row.sqlText }}</template>
          <template #cell-elapsed="{ row }">{{ row.elapsedMs ?? '—' }}</template>
          <template #cell-time="{ row }">{{ formatTime(row.createdAt) }}</template>
        </DataTable>
      </template>

      <AppPagination :total="total" :page="page" :page-size="pageSize" @change="onPageChange" />
    </AdminCard>

    <!-- LLM 调用详情 -->
    <el-dialog v-model="detailDialog" title="LLM 调用详情" width="760px">
      <template v-if="current">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="步骤">{{ labelOf(STEP_LABELS, current.step, current.step) }}</el-descriptions-item>
          <el-descriptions-item label="状态">{{ labelOf(RUN_STATUS_LABELS, current.status) }}</el-descriptions-item>
          <el-descriptions-item label="模型">{{ current.model || '—' }}</el-descriptions-item>
          <el-descriptions-item label="耗时">{{ current.elapsedMs ?? '—' }} 毫秒</el-descriptions-item>
          <el-descriptions-item label="Token（输入/输出）">
            {{ current.inputTokens ?? '—' }} / {{ current.outputTokens ?? '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="追踪编号">{{ current.traceId || '—' }}</el-descriptions-item>
        </el-descriptions>
        <div v-if="current.errorMsg" class="error-note mt8">错误：{{ current.errorMsg }}</div>
        <CodeBlock label="输入" :code="current.inputText" copyable max-height="300px" />
        <CodeBlock label="输出" :code="current.outputText" copyable max-height="300px" />
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { listLlmLogs, listQueryLogs } from '@/api'
import AdminCard from '@/components/common/AdminCard.vue'
import CodeBlock from '@/components/common/CodeBlock.vue'
import { AppButton, AppInput, AppSelect, DataTable, TableAction, StatusTag, FilterBar, AppPagination } from '@/components/base'
import { STEP_LABELS, CHANNEL_LABELS, RUN_STATUS_LABELS, labelOf } from '@/utils/labels'

const STEPS = ['INTENT', 'NL2SQL', 'SUMMARY', 'FORECAST', 'RECOMMEND', 'MCP_QUERY']
const mode = ref('llm')
const page = ref(1)
const pageSize = 20
const total = ref(0)
const llmLogs = ref([])
const queryLogs = ref([])
const llmQuery = reactive({ step: null, status: null, keyword: null })
const queryLogQuery = reactive({ channel: null, status: null, keyword: null })
const detailDialog = ref(false)
const current = ref(null)

const stepOptions = computed(() => STEPS.map(s => ({ label: labelOf(STEP_LABELS, s, s), value: s })))
const logStatusOptions = [
  { label: '成功', value: 'SUCCESS' },
  { label: '失败', value: 'ERROR' }
]
const channelOptions = [
  { label: '语义指标', value: 'SEMANTIC' },
  { label: '自由问数', value: 'NL2SQL' }
]

const llmColumns = [
  { prop: 'id', label: '编号', width: 70 },
  { key: 'step', label: '步骤', width: 110, slot: 'step' },
  { key: 'status', label: '状态', width: 110, slot: 'status' },
  { prop: 'model', label: '模型', width: 140, showOverflowTooltip: true },
  { key: 'input', label: '输入摘要', minWidth: 240, slot: 'input', showOverflowTooltip: true },
  { key: 'tokens', label: 'Token（输入/输出）', width: 150, slot: 'tokens' },
  { key: 'elapsed', label: '耗时（毫秒）', width: 100, slot: 'elapsed' },
  { key: 'time', label: '时间', width: 160, slot: 'time' }
]

const queryColumns = [
  { prop: 'id', label: '编号', width: 70 },
  { key: 'channel', label: '通道', width: 110, slot: 'channel' },
  { key: 'status', label: '状态', width: 110, slot: 'status' },
  { key: 'sql', label: 'SQL 语句', minWidth: 280, slot: 'sql', showOverflowTooltip: true },
  { prop: 'rowCount', label: '行数', width: 80 },
  { key: 'elapsed', label: '耗时（毫秒）', width: 100, slot: 'elapsed' },
  { prop: 'datasourceId', label: '数据源', width: 80 },
  { key: 'time', label: '时间', width: 160, slot: 'time' }
]

onMounted(load)

async function load() {
  page.value = 1
  await fetchPage()
}

async function fetchPage() {
  if (mode.value === 'llm') {
    const res = (await listLlmLogs({ page: page.value, size: pageSize, ...llmQuery })) || {}
    llmLogs.value = res.records || []
    total.value = res.total || 0
  } else {
    const res = (await listQueryLogs({ page: page.value, size: pageSize, ...queryLogQuery })) || {}
    queryLogs.value = res.records || []
    total.value = res.total || 0
  }
}

function onPageChange(p) {
  page.value = p
  fetchPage()
}

function stepType(step) {
  return { INTENT: 'primary', NL2SQL: 'warning', SUMMARY: 'success' }[step] || 'info'
}

function inputSummary(text) {
  if (!text) return '—'
  const idx = text.indexOf('---USER---')
  const user = idx >= 0 ? text.slice(idx + 10) : text
  return user.replace(/\s+/g, ' ').slice(0, 120)
}

function formatTime(t) {
  return t ? String(t).replace('T', ' ').slice(0, 19) : '—'
}

function openDetail(row) {
  current.value = row
  detailDialog.value = true
}
</script>

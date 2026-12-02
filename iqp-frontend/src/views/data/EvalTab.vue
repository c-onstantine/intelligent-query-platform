<template>
  <div>
    <AdminCard title="评测案例">
      <template #actions>
        <AppButton type="primary" :loading="running" @click="doRun">运行回归评测</AppButton>
        <AppButton @click="load">刷新</AppButton>
      </template>
      <FilterBar>
        <AppSelect v-model="query.caseType" :options="caseTypeOptions" width="150px"
          placeholder="案例类型" @change="load" />
        <AppSelect v-model="query.status" :options="statusOptions" width="150px"
          placeholder="状态" @change="load" />
      </FilterBar>

      <DataTable :data="list" :columns="columns" :actions-width="220">
        <template #cell-caseType="{ row }">
          <StatusTag :value="row.caseType" :map="CASE_TYPE_MAP" />
        </template>
        <template #cell-status="{ row }">
          <StatusTag :value="row.status" :map="STATUS_MAP" />
        </template>
        <template #cell-question="{ row }">{{ row.question || '—' }}</template>
        <template #cell-sqlMatch="{ row }">
          <StatusTag v-if="row.expectedSql && row.actualSql"
            :type="isMatch(row) ? 'success' : 'danger'"
            :text="isMatch(row) ? '一致' : '不一致'" />
          <span v-else class="muted">未标注</span>
        </template>
        <template #actions="{ row }">
          <TableAction @click="openDetail(row)">详情</TableAction>
          <TableAction v-if="row.status !== 'RESOLVED'" @click="openAnnotate(row)">标注</TableAction>
          <TableAction v-if="row.caseType === 'GOLDEN' && row.expectedSql" type="success"
            @click="transfer(row)">转示例</TableAction>
        </template>
      </DataTable>
    </AdminCard>

    <!-- 详情对比 -->
    <el-dialog v-model="detailDialog" title="评测案例详情" width="680px">
      <template v-if="current">
        <el-descriptions :column="1" border>
          <el-descriptions-item label="类型">{{ labelOf(CASE_TYPE_LABELS, current.caseType) }}</el-descriptions-item>
          <el-descriptions-item label="状态">{{ statusText(current.status) }}</el-descriptions-item>
          <el-descriptions-item label="问句">{{ current.question || '—' }}</el-descriptions-item>
          <el-descriptions-item label="数据源 ID">{{ current.datasourceId || '—' }}</el-descriptions-item>
          <el-descriptions-item label="来源消息">{{ current.sourceMessageId || '—' }}</el-descriptions-item>
        </el-descriptions>
        <div class="sql-compare">
          <CodeBlock label="期望 SQL" :code="current.expectedSql" empty="（未标注）" />
          <CodeBlock label="实际 SQL" :tone="isMatch(current) ? 'ok' : 'bad'" :code="current.actualSql" empty="（无）" />
        </div>
      </template>
    </el-dialog>

    <!-- 标注 -->
    <FormDialog v-model="annotateDialog" title="标注正确 SQL" width="640px" confirm-text="保存标注"
      :loading="annotating" @confirm="saveAnnotate">
      <template v-if="current">
        <div class="anno-q">问句：{{ current.question || '（空）' }}</div>
        <div class="sql-compare">
          <CodeBlock label="当前实际 SQL（参考）" :code="current.actualSql" empty="（无）" />
        </div>
        <AppInput v-model="expectedSql" type="textarea" :rows="5" placeholder="填写正确的 SQL" />
        <div class="hint">保存后状态将标记为「已标注」，进入标准答案集参与回归评测。</div>
      </template>
    </FormDialog>

    <!-- 回归评测报告 -->
    <el-dialog v-model="reportDialog" title="回归评测报告" width="760px">
      <template v-if="report">
        <el-descriptions :column="4" border size="small" class="mb12">
          <el-descriptions-item label="总案例">{{ report.total }}</el-descriptions-item>
          <el-descriptions-item label="通过">
            <el-tag type="success" size="small">{{ report.passed }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="失败">
            <el-tag type="danger" size="small">{{ report.failed }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="准确率">{{ report.accuracy }}%</el-descriptions-item>
        </el-descriptions>
        <el-table :data="reportDetails" border size="small" max-height="420">
          <el-table-column prop="id" label="编号" width="60" />
          <el-table-column prop="question" label="问句" min-width="160" show-overflow-tooltip />
          <el-table-column label="结果" width="80" align="center">
            <template #default="{ row }">
              <el-tag :type="row.passed ? 'success' : 'danger'" size="small">{{ row.passed ? '通过' : '失败' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="diff" label="差异" min-width="160" show-overflow-tooltip />
        </el-table>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, onMounted, reactive } from 'vue'
import { ElMessage } from 'element-plus'
import { listCases, annotateCase, fromEvaluation, runEvaluation } from '@/api'
import AdminCard from '@/components/common/AdminCard.vue'
import FormDialog from '@/components/common/FormDialog.vue'
import CodeBlock from '@/components/common/CodeBlock.vue'
import { AppButton, AppInput, AppSelect, DataTable, TableAction, StatusTag, FilterBar } from '@/components/base'
import { CASE_TYPE_LABELS, labelOf } from '@/utils/labels'

const list = ref([])
const query = reactive({ caseType: null, status: null })
const detailDialog = ref(false)
const annotateDialog = ref(false)
const current = ref(null)
const expectedSql = ref('')
const annotating = ref(false)
const running = ref(false)
const reportDialog = ref(false)
const report = ref(null)
const reportDetails = ref([])

const STATUS_MAP = {
  PENDING: { text: '待处理', type: 'warning' },
  ANNOTATED: { text: '已标注', type: 'primary' },
  RESOLVED: { text: '已解决', type: 'success' }
}

const CASE_TYPE_MAP = {
  BAD_CASE: { text: '错题案例', type: 'warning' },
  GOLDEN: { text: '标准答案', type: 'success' }
}

const caseTypeOptions = [
  { label: '错题案例', value: 'BAD_CASE' },
  { label: '标准答案', value: 'GOLDEN' }
]

const statusOptions = [
  { label: '待处理', value: 'PENDING' },
  { label: '已标注', value: 'ANNOTATED' },
  { label: '已解决', value: 'RESOLVED' }
]

const columns = [
  { prop: 'id', label: '编号', width: 60 },
  { key: 'caseType', label: '类型', width: 110, slot: 'caseType' },
  { key: 'status', label: '状态', width: 100, slot: 'status' },
  { key: 'question', label: '问句', minWidth: 160, slot: 'question', showOverflowTooltip: true },
  { key: 'sqlMatch', label: 'SQL 正确性', width: 110, slot: 'sqlMatch' }
]

onMounted(load)

async function load() {
  const params = {}
  if (query.caseType) params.caseType = query.caseType
  if (query.status) params.status = query.status
  list.value = (await listCases(params)) || []
}

function statusText(s) {
  return STATUS_MAP[s] ? STATUS_MAP[s].text : '—'
}

function normalize(sql) {
  return (sql || '').replace(/\s+/g, ' ').trim().toLowerCase()
}

function isMatch(row) {
  if (!row.expectedSql || !row.actualSql) return false
  return normalize(row.expectedSql) === normalize(row.actualSql)
}

function openDetail(row) {
  current.value = row
  detailDialog.value = true
}

function openAnnotate(row) {
  current.value = row
  expectedSql.value = row.expectedSql || ''
  annotateDialog.value = true
}

async function saveAnnotate() {
  if (!expectedSql.value.trim()) {
    ElMessage.warning('请填写正确的 SQL')
    return
  }
  annotating.value = true
  try {
    await annotateCase(current.value.id, expectedSql.value.trim())
    ElMessage.success('标注已保存')
    annotateDialog.value = false
    await load()
  } finally {
    annotating.value = false
  }
}

async function transfer(row) {
  await fromEvaluation(row.id)
  ElMessage.success(`已转入 SQL 示例库（${row.question || row.id}）`)
}

async function doRun() {
  running.value = true
  try {
    const r = await runEvaluation()
    report.value = r
    reportDetails.value = safeParse(r.details)
    reportDialog.value = true
    ElMessage.success(`评测完成：准确率 ${r.accuracy}%`)
    await load()
  } catch (e) {
    // 错误已由拦截器提示
  } finally {
    running.value = false
  }
}

function safeParse(v) {
  if (Array.isArray(v)) return v
  if (!v) return []
  try { return JSON.parse(v) } catch (e) { return [] }
}
</script>

<template>
  <div class="chat-wrap">
    <!-- 左侧：数据源 + 会话列表 -->
    <aside class="chat-sidebar">
      <div class="sidebar-section">
        <div class="sidebar-label">当前数据源</div>
        <DataSourceSelect v-model="currentDs" include-auto :clearable="false" style="width:100%" @change="onDsChange" />
      </div>
      <div class="sidebar-section sidebar-convs">
        <div class="sidebar-head">
          <span class="sidebar-label sidebar-label-flush">会话</span>
          <div class="sidebar-actions">
            <AppButton v-if="!batchMode" link type="primary" @click="newConversation">＋ 新对话</AppButton>
            <AppButton v-if="!batchMode" link size="small" @click="batchMode = true">管理</AppButton>
            <template v-else>
              <AppButton link size="small" @click="batchMode = false">取消</AppButton>
              <AppButton link type="danger" size="small" :disabled="!selectedConvs.length" @click="doBatchDelete">删除选中({{ selectedConvs.length }})</AppButton>
            </template>
          </div>
        </div>
        <div class="conv-list">
          <div v-for="c in conversations" :key="c.id"
               class="conv-item"
               :class="{
                 active: c.id === activeConvId && !batchMode,
                 selected: selectedConvs.includes(c.id)
               }"
               @click="batchMode ? toggleSelectConv(c.id) : openConversation(c.id)"
               @dblclick="!batchMode && startRename(c)">
            <el-checkbox v-if="batchMode" :model-value="selectedConvs.includes(c.id)"
                         @click.stop @change="toggleSelectConv(c.id)" />
            <span v-if="conversationLoading[c.id]" class="conv-loading">
              <el-icon class="is-loading"><Loading /></el-icon>
            </span>
            <span v-if="conversationUnread[c.id] && c.id !== activeConvId" class="conv-unread"></span>
            <span v-if="!batchMode" class="conv-title" :class="{ 'conv-title-input': editingConvId === c.id }">
              <input v-if="editingConvId === c.id" v-model="renameText" class="rename-input"
                     @keyup.enter="confirmRename(c)" @keyup.esc="cancelRename" @blur="confirmRename(c)" />
              <template v-else>{{ c.title || '新对话' }}</template>
            </span>
            <span v-else class="conv-title">{{ c.title || '新对话' }}</span>
            <el-icon v-if="!batchMode && editingConvId !== c.id" class="conv-del" @click.stop="delConversation(c.id)"><Delete /></el-icon>
          </div>
          <el-empty v-if="!conversations.length" description="暂无会话" :image-size="60" />
        </div>
      </div>
    </aside>

    <!-- 右侧：消息流 + 输入 -->
    <section class="chat-main">
      <div class="chat-messages" ref="msgBox">
        <div v-for="m in messages" :key="m.id" class="msg" :class="m.role.toLowerCase()">
          <!-- USER -->
          <div v-if="m.role === 'USER'" class="bubble">{{ m.question }}</div>
          <!-- ASSISTANT -->
          <template v-else>
            <img class="msg-avatar" src="/logo.png" alt="" />
            <div class="bubble">
              <div v-if="(m.clarifyOptions && m.clarifyOptions.length) || m.clarification" class="assistant-content">
                <div v-if="m.summary" class="msg-summary">{{ m.summary }}</div>
                <div v-if="m.clarification" class="msg-summary">{{ m.clarification }}</div>
                <div v-if="m.clarifyOptions && m.clarifyOptions.length" class="suggestion-block">
                  <span class="suggestion-label">请选择澄清方向</span>
                  <div class="chip-row">
                    <button v-for="o in m.clarifyOptions" :key="o" class="chip" @click="onClarify(o)">{{ o }}</button>
                  </div>
                </div>
              </div>
              <div v-else class="assistant-content">
                <div v-if="m.summary" class="msg-summary">{{ m.summary }}</div>

                <div v-if="m.chartOption" class="result-block">
                  <div class="block-head">
                    <span class="block-title">数据图表</span>
                    <AppButton link @click="exportChart(m)">导出 PNG</AppButton>
                  </div>
                  <ChartView :ref="(el) => setChartRef(m.id, el)" :option="m.chartOption" />
                </div>

                <div v-if="m.sqlText" class="result-block">
                  <div class="result-toolbar">
                    <StatusTag :type="m.routeChannel === 'SEMANTIC' ? 'success' : 'warning'"
                      :text="labelOf(CHANNEL_LABELS, m.routeChannel, '—')" />
                    <StatusTag v-if="dsName(m.datasourceId)" type="info" :text="dsName(m.datasourceId)" />
                    <span class="toolbar-spacer" />
                    <AppButton link @click="toggleSql(m)">{{ sqlOpen[m.id] ? '隐藏 SQL' : '查看 SQL' }}</AppButton>
                  </div>
                  <CodeBlock v-if="sqlOpen[m.id]" :code="m.sqlText" />
                </div>

                <div v-if="m.resultColumns && m.resultColumns.length" class="result-block">
                  <div class="block-head">
                    <span class="block-title">查询结果</span>
                    <span v-if="m.rowCount != null" class="block-meta">
                      {{ m.truncated ? '仅展示前 ' + m.rowCount + ' 行' : m.rowCount + ' 行' }}
                    </span>
                  </div>
                  <ResultTable :columns="m.resultColumns" :rows="m.resultRows" :total="m.rowCount" />
                </div>

                <div v-if="m.suggestions && m.suggestions.length" class="suggestion-block">
                  <span class="suggestion-label">继续追问</span>
                  <div class="chip-row">
                    <button v-for="s in m.suggestions" :key="s" class="chip" @click="sendQuestion(s)">{{ s }}</button>
                  </div>
                </div>
              </div>

              <!-- 反馈 -->
              <div v-if="m.sqlText || m.summary" class="feedback">
                <span class="feedback-label">反馈</span>
                <AppButton link :type="feedbacks[m.id] === 1 ? 'primary' : 'info'"
                           @click="rate(m, 1)">有帮助</AppButton>
                <AppButton link :type="feedbacks[m.id] === -1 ? 'warning' : 'info'"
                           @click="openThumbs(m)">有问题</AppButton>
                <AppButton v-if="m.traceId" link @click="openTrace(m)">详情</AppButton>
                <AppButton v-if="attributionOf(m)" link type="primary" @click="openAttribution(m)">为什么变化</AppButton>
                <AppButton v-if="m.sqlText" link @click="openShare(m)">分享</AppButton>
              </div>
            </div>
          </template>
        </div>

        <div v-if="isConvLoading" class="msg assistant">
          <img class="msg-avatar msg-avatar--bouncing" src="/logo.png" alt="" />
          <div class="bubble typing">
            <span class="typing-text">{{ progressText || '正在分析数据' }}</span>
            <span class="typing-dots">
              <i class="typing-dot"></i>
              <i class="typing-dot"></i>
              <i class="typing-dot"></i>
            </span>
          </div>
        </div>
      </div>

      <!-- 快捷提问 + 推荐 + 输入 -->
      <div class="chat-input">
        <div v-if="quickQueries.length" class="quick-row">
          <button v-for="q in quickQueries" :key="q.id" class="chip" @click="sendQuestion(q.question)">
            <span>{{ q.question }}</span>
            <span class="chip-close" @click.stop="delQuickQuery(q.id)"><el-icon><Close /></el-icon></span>
          </button>
        </div>
        <div v-if="recommendations.length" class="quick-row">
          <button v-for="(r, i) in recommendations" :key="i" class="chip chip-reco" @click="sendQuestion(r)">
            {{ r }}
          </button>
        </div>
        <div class="input-row">
          <div class="composer-wrap">
            <AppInput v-model="input" type="textarea" :rows="3" class="composer-input"
                      placeholder="输入数据问题，如：近30天各区域销售额"
                      @keydown.enter.exact.prevent="send" />
            <AppButton class="send-btn" type="primary" circle
                      :disabled="!currentDs || isConvLoading" @click="send">
              <el-icon :size="18"><Promotion /></el-icon>
            </AppButton>
          </div>
        </div>
      </div>
    </section>

    <!-- 点踩弹窗 -->
    <FormDialog v-model="thumbDialog" title="反馈" width="420px" confirm-text="提交" @confirm="submitThumb">
      <AppSelect v-model="thumbReason" :options="thumbReasonOptions" width="100%" placeholder="选择原因" />
      <AppInput v-model="thumbComment" type="textarea" :rows="2" placeholder="补充说明（可选）" class="mt8" />
    </FormDialog>

    <!-- 分享 -->
    <FormDialog v-model="shareDialog" title="分享这条问答" width="480px">
      <template v-if="!shareResult">
        <div class="mb8">链接有效期</div>
        <el-radio-group v-model="shareExpire">
          <el-radio-button :value="0">永久</el-radio-button>
          <el-radio-button :value="7">7 天</el-radio-button>
          <el-radio-button :value="30">30 天</el-radio-button>
        </el-radio-group>
        <div class="hint">分享页免登录只读；打开时以你的权限实时重跑查询（权限快照），数据随库更新。</div>
      </template>
      <template v-else>
        <div class="mb8">链接已生成并复制：</div>
        <AppInput :model-value="shareResult" readonly>
          <template #append>
            <AppButton @click="copyShare">复制</AppButton>
          </template>
        </AppInput>
      </template>
      <template #footer>
        <AppButton @click="shareDialog = false">关闭</AppButton>
        <AppButton v-if="!shareResult" type="primary" :loading="sharing" @click="doShare">生成链接</AppButton>
      </template>
    </FormDialog>

    <!-- 消息处理链路详情 -->
    <el-drawer v-model="traceDrawer" title="消息处理链路" size="640px">
      <template v-if="traceData">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="意图">{{ labelOf(INTENT_LABELS, traceData.message?.intent) }}</el-descriptions-item>
          <el-descriptions-item label="通道">{{ labelOf(CHANNEL_LABELS, traceData.message?.routeChannel) }}</el-descriptions-item>
          <el-descriptions-item label="指标">{{ traceData.message?.matchedMetricName || traceData.message?.matchedMetricId || '—' }}</el-descriptions-item>
          <el-descriptions-item label="行数">{{ traceData.message?.rowCount ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="耗时">{{ traceData.message?.elapsedMs ?? '—' }} 毫秒</el-descriptions-item>
          <el-descriptions-item label="追踪编号">{{ traceData.message?.traceId || '—' }}</el-descriptions-item>
        </el-descriptions>

        <div v-if="traceData.message?.sqlText" class="trace-section">
          <CodeBlock label="执行 SQL" :code="traceData.message.sqlText" max-height="260px" />
        </div>

        <div v-if="traceData.llmCalls?.length" class="trace-section">
          <div class="trace-label">LLM 调用时间线（{{ traceData.llmCalls.length }} 次）</div>
          <el-collapse>
            <el-collapse-item v-for="c in traceData.llmCalls" :key="c.id"
                              :title="`#${c.id} ${labelOf(STEP_LABELS, c.step, c.step)} · ${labelOf(RUN_STATUS_LABELS, c.status, c.status)} · ${c.elapsedMs ?? '—'} 毫秒 · 输入 ${c.inputTokens ?? '—'} / 输出 ${c.outputTokens ?? '—'} Token`">
              <CodeBlock label="输入" :code="c.inputText" max-height="260px" />
              <CodeBlock label="输出" :code="c.outputText" max-height="260px" />
              <div v-if="c.errorMsg" class="error-note mt8">错误：{{ c.errorMsg }}</div>
            </el-collapse-item>
          </el-collapse>
        </div>

        <div v-if="traceData.queryLogs?.length" class="trace-section">
          <div class="trace-label">查询执行记录</div>
          <DataTable :data="traceData.queryLogs" :columns="traceQueryColumns" size="small" />
        </div>
      </template>
    </el-drawer>

    <!-- 波动归因 -->
    <el-drawer v-model="attrDrawer" title="指标波动归因" size="820px" destroy-on-close>
      <AttributionPanel v-if="attrCtx" v-bind="attrCtx" />
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, onMounted, nextTick, reactive, computed } from 'vue'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/store/user'
import {
  listConversations, createConversation, deleteConversation, renameConversation, batchDeleteConversations,
  listMessages, listQuickQueries, deleteQuickQuery,
  addFeedback, getMessageTrace, listRecommendations,
  createShare, exportImage
} from '@/api'
import { buildChartOption } from '@/utils/chartOption'
import { INTENT_LABELS, CHANNEL_LABELS, STEP_LABELS, RUN_STATUS_LABELS, labelOf } from '@/utils/labels'
import { useDataSources } from '@/composables/useDataSources'
import ChartView from '@/components/business/ChartView.vue'
import CodeBlock from '@/components/common/CodeBlock.vue'
import ResultTable from '@/components/business/ResultTable.vue'
import AttributionPanel from '@/components/business/AttributionPanel.vue'
import FormDialog from '@/components/common/FormDialog.vue'
import DataSourceSelect from '@/components/business/DataSourceSelect.vue'
import { AppButton, AppInput, AppSelect, DataTable, StatusTag } from '@/components/base'

const conversations = ref([])
const messages = ref([])
const quickQueries = ref([])
const recommendations = ref([])
// 全局共享的数据源列表：管理页新增/删除数据源后此处自动同步
const { nameOf: dsName, ensureLoaded: loadDataSources } = useDataSources()
const currentDs = ref(null)
const activeConvId = ref(null)
const input = ref('')
const progressText = ref('')
const msgBox = ref(null)
const feedbacks = reactive({})
const sqlOpen = reactive({})
const userStore = useUserStore()

// 按会话维度的状态（支持多会话并发问答）
const conversationLoading = reactive({})   // { [convId]: true/false }
const conversationUnread = reactive({})    // { [convId]: true/false }
const batchMode = ref(false)
const selectedConvs = ref([])
const editingConvId = ref(null)
const renameText = ref('')

// 当前会话是否正在 loading（用于发送按钮禁用 + 思考中动画）
const isConvLoading = computed(() => !!activeConvId.value && conversationLoading[activeConvId.value])

const thumbReasonOptions = [
  { label: 'SQL 错误', value: 'SQL 错误' },
  { label: '结果不符', value: '结果不符' },
  { label: '指标口径不对', value: '指标口径不对' },
  { label: '其他', value: '其他' }
]

const traceQueryColumns = [
  { prop: 'routeChannel', label: '通道', width: 90 },
  { prop: 'status', label: '状态', width: 90 },
  { prop: 'rowCount', label: '行数', width: 70 },
  { prop: 'elapsedMs', label: '耗时（毫秒）', width: 100 },
  { prop: 'sqlText', label: 'SQL 语句', minWidth: 200, showOverflowTooltip: true }
]

// 点踩弹窗
const thumbDialog = ref(false)
const thumbReason = ref('')
const thumbComment = ref('')
const thumbMsgId = ref(null)

// 归因抽屉
const attrDrawer = ref(false)
const attrCtx = ref(null)

function attributionOf(m) {
  const ctx = m.plan && m.plan.attribution
  return ctx && ctx.metric && ctx.start && ctx.end ? ctx : null
}

function openAttribution(m) {
  const ctx = attributionOf(m)
  if (!ctx) return
  attrCtx.value = {
    datasourceId: Number(ctx.datasourceId || m.datasourceId),
    metric: ctx.metric,
    start: ctx.start,
    end: ctx.end,
    comparison: ctx.comparison || 'MOM',
    dimension: ctx.dimension || ''
  }
  attrDrawer.value = true
}

// 图表实例引用（用于导出 PNG）
const chartRefs = {}
function setChartRef(id, el) {
  if (el) chartRefs[id] = el
  else delete chartRefs[id]
}

onMounted(async () => {
  await loadDataSources()
  await loadConversations()
  await loadQuickQueries()
})

async function loadConversations() {
  conversations.value = await listConversations()
}

async function loadQuickQueries() {
  quickQueries.value = await listQuickQueries()
}

async function newConversation() {
  if (!currentDs.value) {
    ElMessage.warning('请先选择数据源')
    return
  }
  const c = await createConversation(currentDs.value === 'auto' ? null : currentDs.value)
  await loadConversations()
  activeConvId.value = c.id
  messages.value = []
  await loadRecommendations()
}

let openSeq = 0
async function openConversation(id) {
  const seq = ++openSeq
  activeConvId.value = id
  delete conversationUnread[id]  // 清除未读标记
  const list = await listMessages(id)
  if (seq !== openSeq) return
  list.forEach(decorateMessage)
  messages.value = list
}

/** 统一解析后端 JSON 字符串字段并预生成图表配置（引用稳定，避免重渲染触发图表重绘） */
function decorateMessage(m) {
  m.resultColumns = safeParse(m.resultColumns)
  m.resultRows = safeParse(m.resultRows)
  m.plan = m.plan || safeParse(m.planJson)
  m.chart = m.chart || safeParse(m.chartConfig)
  m.suggestions = safeParse(m.suggestions)
  m.clarifyOptions = safeParse(m.clarifyOptions)
  m.chartOption = m.chart && m.chart.type && m.chart.type !== 'table'
    ? buildChartOption(m.chart, m.resultColumns, m.resultRows)
    : null
  return m
}

async function onDsChange() {
  // 切换数据源不创建新会话，仅刷新推荐问题
  await loadRecommendations()
}

async function loadRecommendations() {
  try {
    const dsId = currentDs.value === 'auto' ? null : currentDs.value
    recommendations.value = (await listRecommendations(dsId)) || []
  } catch (e) {
    recommendations.value = []
  }
}

async function delConversation(id) {
  await deleteConversation(id)
  if (activeConvId.value === id) activeConvId.value = null
  delete conversationLoading[id]
  delete conversationUnread[id]
  await loadConversations()
}

// ===== 会话重命名 =====
function startRename(c) {
  editingConvId.value = c.id
  renameText.value = c.title || '新对话'
}

async function confirmRename(c) {
  if (editingConvId.value !== c.id) return
  const title = renameText.value.trim()
  if (title && title !== c.title) {
    try {
      await renameConversation(c.id, title)
      c.title = title
    } catch (e) { /* 拦截器已提示 */ }
  }
  editingConvId.value = null
}

function cancelRename() {
  editingConvId.value = null
}

// ===== 批量管理 =====
function toggleSelectConv(id) {
  const idx = selectedConvs.value.indexOf(id)
  if (idx >= 0) selectedConvs.value.splice(idx, 1)
  else selectedConvs.value.push(id)
}

async function doBatchDelete() {
  if (!selectedConvs.value.length) return
  try {
    await batchDeleteConversations(selectedConvs.value.slice())
    selectedConvs.value = []
    batchMode.value = false
    if (activeConvId.value && !conversations.value.find(c => c.id === activeConvId.value)) {
      activeConvId.value = null
      messages.value = []
    }
    await loadConversations()
    ElMessage.success('已删除选中会话')
  } catch (e) { /* 拦截器已提示 */ }
}

async function send() {
  if (!input.value.trim()) return
  const q = input.value.trim()
  input.value = ''
  await ask(q, null)
}

async function sendQuestion(text) {
  await ask(text, null)
}

// 澄清选项 → 带上下文重发
async function onClarify(option) {
  await ask(option, activeConvId.value)
}

async function ask(question, convIdOverride) {
  if (!currentDs.value) {
    ElMessage.warning('请先在左侧选择数据源')
    return
  }
  let convId = convIdOverride || activeConvId.value
  if (!convId) {
    const c = await createConversation(currentDs.value === 'auto' ? null : currentDs.value)
    convId = c.id
    activeConvId.value = convId
    await loadConversations()
  }
  // 标记该会话正在 loading
  conversationLoading[convId] = true
  if (convId === activeConvId.value) {
    progressText.value = '准备中'
    // 本地插入用户消息
    messages.value.push({ id: 'u' + Date.now(), role: 'USER', question })
    scrollBottom()
  }
  try {
    const result = await askStream(convId, question)
    pushResult(convId, result)
  } catch (e) {
    ElMessage.error(e.name === 'AbortError' ? '请求超时，请稍后重试' : (e.message || '问数失败'))
    if (convId === activeConvId.value) {
      try { await openConversation(convId) } catch (e2) { /* 错误已由拦截器提示 */ }
    }
  } finally {
    conversationLoading[convId] = false
    if (convId === activeConvId.value) {
      progressText.value = ''
    }
    // 刷新会话列表（自动命名后标题会更新）
    loadConversations()
  }
}

/** 将结果推送到对应会话（活动会话直接渲染，非活动会话标记未读） */
function pushResult(convId, result) {
  if (convId === activeConvId.value) {
    messages.value.push(decorateMessage(
      { id: localAssistantId(result), role: 'ASSISTANT', ...result }
    ))
    scrollBottom()
  } else {
    conversationUnread[convId] = true
  }
}

const PROGRESS_LABEL = {
  intent: '理解问题中',
  route: '生成查询中',
  summarize: '总结结果中'
}

async function askStream(convId, question) {
  const token = userStore.token
  const dsId = currentDs.value === 'auto' ? null : currentDs.value
  // 前端超时控制：170s 后 abort；超时不自动重发，避免服务端仍在执行时重复请求
  const controller = new AbortController()
  const timeoutId = setTimeout(() => controller.abort(), 170000)
  try {
    const resp = await fetch(`/api/v1/chat/conversations/${convId}/messages/stream`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token },
      body: JSON.stringify({ question, datasourceId: dsId }),
      signal: controller.signal
    })
    if (!resp.ok || !resp.body) throw new Error('流式请求失败')
    const reader = resp.body.getReader()
    // AbortController 对已建立的 reader.read() 不一定生效，手动 cancel reader
    controller.signal.addEventListener('abort', () => {
      try { reader.cancel() } catch (e) { /* ignore */ }
    })
    const decoder = new TextDecoder()
    let buffer = ''
    let result = null
    while (true) {
      const { value, done } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      const parts = buffer.split('\n\n')
      buffer = parts.pop()
      for (const part of parts) {
        let event = '', data = ''
        for (const line of part.split('\n')) {
          if (line.startsWith('event:')) event = line.slice(6).trim()
          else if (line.startsWith('data:')) data += line.slice(5).trim()
        }
        if (event === 'progress') {
          if (convId === activeConvId.value) {
            progressText.value = PROGRESS_LABEL[data] || data
          }
        } else if (event === 'result') {
          result = JSON.parse(data)
        } else if (event === 'error') {
          throw new Error(data)
        }
      }
    }
    if (!result) throw new Error('未收到结果')
    return result
  } finally {
    clearTimeout(timeoutId)
  }
}

function localAssistantId(r) {
  return r.assistantMessageId || 'a' + Date.now()
}

function safeParse(v) {
  if (Array.isArray(v)) return v
  if (!v) return v
  try { return JSON.parse(v) } catch (e) { return v }
}

function scrollBottom() {
  nextTick(() => { if (msgBox.value) msgBox.value.scrollTop = msgBox.value.scrollHeight })
}

function toggleSql(m) { sqlOpen[m.id] = !sqlOpen[m.id] }

/** 导出 PNG：ECharts getDataURL + 时间水印 → 本地下载 + 服务器存档外链 */
async function exportChart(m) {
  const instance = chartRefs[m.id]?.getChart()
  if (!instance) {
    ElMessage.warning('图表尚未就绪，请稍候再试')
    return
  }
  const dataUrl = instance.getDataURL({ pixelRatio: 2, backgroundColor: '#ffffff' })
  const img = new Image()
  img.src = dataUrl
  await new Promise((resolve, reject) => {
    img.onload = resolve
    img.onerror = reject
  })
  const canvas = document.createElement('canvas')
  canvas.width = img.width
  canvas.height = img.height + 30
  const ctx = canvas.getContext('2d')
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 0, canvas.width, canvas.height)
  ctx.drawImage(img, 0, 0)
  ctx.fillStyle = '#64748b'
  ctx.font = '12px sans-serif'
  ctx.fillText('数据截至 ' + new Date().toLocaleString(), 16, img.height + 20)
  const finalUrl = canvas.toDataURL('image/png')
  const link = document.createElement('a')
  link.href = finalUrl
  link.download = (m.chart?.title || '图表') + '.png'
  link.click()
  try {
    const saved = await exportImage(m.assistantMessageId || m.id, finalUrl)
    if (saved?.url && navigator.clipboard) {
      await navigator.clipboard.writeText(location.origin + saved.url)
      ElMessage.success('已下载，图片外链已复制')
      return
    }
  } catch (e) {
    // 存档失败不影响本地下载
  }
  ElMessage.success('已下载')
}

// 反馈
async function rate(m, rating) {
  if (!m.assistantMessageId) return
  feedbacks[m.id] = rating
  await addFeedback({ messageId: m.assistantMessageId, rating })
  ElMessage.success(rating === 1 ? '感谢反馈' : '已记录，将用于优化')
}

function openThumbs(m) {
  thumbMsgId.value = m.assistantMessageId
  thumbReason.value = ''
  thumbComment.value = ''
  thumbDialog.value = true
}

async function submitThumb() {
  if (!thumbReason.value) { ElMessage.warning('请选择原因'); return }
  const targetMsg = messages.value.find((x) => x.assistantMessageId === thumbMsgId.value)
  if (targetMsg) feedbacks[targetMsg.id] = -1
  await addFeedback({
    messageId: thumbMsgId.value,
    rating: -1,
    reason: thumbReason.value,
    comment: thumbComment.value
  })
  thumbDialog.value = false
  ElMessage.success('已记录差评，将自动沉淀为评测案例')
}

async function delQuickQuery(id) {
  await deleteQuickQuery(id)
  await loadQuickQueries()
}

// 消息处理链路
const traceDrawer = ref(false)
const traceData = ref(null)

async function openTrace(m) {
  const targetId = m.assistantMessageId || m.id
  traceData.value = await getMessageTrace(targetId)
  traceDrawer.value = true
}

// 分享
const shareDialog = ref(false)
const shareExpire = ref(0)
const shareResult = ref(null)
const sharing = ref(false)
let shareTarget = null

function openShare(m) {
  shareTarget = m
  shareExpire.value = 0
  shareResult.value = null
  shareDialog.value = true
}

async function doShare() {
  if (!shareTarget) return
  sharing.value = true
  try {
    const r = await createShare({
      messageId: shareTarget.assistantMessageId || shareTarget.id,
      expireDays: shareExpire.value > 0 ? shareExpire.value : null
    })
    shareResult.value = location.origin + r.url
    if (navigator.clipboard) {
      await navigator.clipboard.writeText(shareResult.value)
    }
  } finally {
    sharing.value = false
  }
}

function copyShare() {
  if (navigator.clipboard) {
    navigator.clipboard.writeText(shareResult.value)
    ElMessage.success('已复制')
  }
}
</script>

<style scoped>
.chat-wrap {
  flex: 1;
  min-height: 0;
  display: flex;
}

/* 左侧：白底 + 右侧 1px 描边 */
.chat-sidebar {
  width: 280px;
  flex-shrink: 0;
  background: #ffffff;
  border-right: 1px solid var(--color-border);
  display: flex;
  flex-direction: column;
}

.sidebar-section {
  padding: 16px;
}

.sidebar-convs {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  padding-bottom: 0;
}

.sidebar-label {
  font-size: 12px;
  font-weight: 500;
  color: var(--color-text-secondary);
  margin-bottom: 8px;
}

.sidebar-label-flush {
  margin-bottom: 0;
}

.sidebar-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.sidebar-actions {
  display: flex;
  align-items: center;
  gap: 4px;
}

.conv-list {
  flex: 1;
  overflow: auto;
  padding-bottom: 16px;
}

.conv-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  border-radius: 8px;
  cursor: pointer;
  font-size: 14px;
  color: var(--color-text-secondary);
  margin-bottom: 2px;
  transition: background-color 150ms ease-out, color 150ms ease-out;
}

.conv-item:hover {
  background: var(--color-slate-mist);
  color: var(--color-text);
}

.conv-item.active {
  background: var(--color-primary-tint);
  color: var(--color-corporate-blue-dark);
  font-weight: 500;
}

.conv-item.selected {
  background: var(--color-primary-tint);
}

/* 加载中图标 */
.conv-loading {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  color: var(--el-color-primary);
  font-size: 14px;
}

/* 未读红点 */
.conv-unread {
  flex-shrink: 0;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--el-color-danger);
  margin-left: 2px;
}

/* 重命名输入框 */
.rename-input {
  width: 100%;
  font-size: 14px;
  border: 1px solid var(--el-color-primary);
  border-radius: 4px;
  padding: 2px 6px;
  outline: none;
  background: #fff;
}

.conv-title-input {
  display: block;
}

.conv-title {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.conv-del {
  flex-shrink: 0;
  color: var(--color-slate);
  opacity: 0;
  transition: opacity 150ms ease-out, color 150ms ease-out;
}

.conv-item:hover .conv-del {
  opacity: 1;
}

.conv-del:hover {
  color: var(--el-color-danger);
}

/* 右侧：消息流 + 输入 */
.chat-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--color-slate-mist);
}

.chat-messages {
  flex: 1;
  overflow: auto;
  padding: 24px;
}

.chat-input {
  border-top: 1px solid var(--color-border);
  padding: 16px 24px 20px;
  background: #ffffff;
}

.quick-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
}

.chip-reco {
  border-style: dashed;
  color: var(--color-text-secondary);
}

.input-row {
  display: flex;
  gap: 12px;
  align-items: stretch;
}

.composer-wrap {
  position: relative;
  flex: 1;
  min-width: 0;
}

.composer-wrap .composer-input {
  width: 100%;
}

.composer-wrap .composer-input :deep(.el-textarea__inner) {
  min-height: 88px !important;
  padding: 12px 56px 12px 14px;
  font-size: 15px;
  line-height: 1.6;
  border-radius: 12px;
  resize: none;
}

.send-btn {
  position: absolute;
  right: 10px;
  bottom: 10px;
  width: 40px;
  height: 40px;
  min-width: 0;
  padding: 0;
  border-radius: 50%;
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.12);
  transition: transform var(--duration-fast) var(--ease-out), box-shadow var(--duration-fast) var(--ease-out);
}

.send-btn:not(:disabled):hover {
  transform: scale(1.06);
  box-shadow: 0 4px 12px rgba(15, 23, 42, 0.18);
}

.send-btn:not(:disabled):active {
  transform: scale(0.96);
}

.chip-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.trace-section {
  margin-top: 14px;
}

.trace-label {
  font-size: 12px;
  color: var(--color-slate);
  margin-bottom: 4px;
}

@media (max-width: 900px) {
  .chat-wrap {
    flex-direction: column;
  }

  .chat-sidebar {
    width: 100%;
    max-height: 32vh;
    border-right: 0;
    border-bottom: 1px solid var(--color-border);
  }

  .sidebar-section {
    padding: 10px 12px;
  }

  .sidebar-convs {
    padding-bottom: 6px;
  }

  .chat-messages {
    padding: 14px;
  }

  .chat-input {
    padding: 10px 14px 14px;
  }
}

@media (max-width: 600px) {
  .chat-sidebar {
    max-height: 26vh;
  }

  .chat-messages {
    padding: 12px 10px;
  }

  .chat-input {
    padding: 8px 10px 12px;
  }

  .input-row {
    gap: 8px;
  }
}
</style>

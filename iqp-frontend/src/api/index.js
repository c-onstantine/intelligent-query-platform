import http from './http'

// 认证
export const login = (username, password) => http.post('/auth/login', { username, password })
export const me = () => http.get('/auth/me')
export const getMenus = () => http.get('/auth/menus')

// 数据源
export const listDataSources = (params) => http.get('/datasources', { params })
export const createDataSource = (data) => http.post('/datasources', data)
export const updateDataSource = (id, data) => http.put(`/datasources/${id}`, data)
export const deleteDataSource = (id) => http.delete(`/datasources/${id}`)
export const testDataSource = (id) => http.post(`/datasources/${id}/test`)
export const testDatasourceConnection = (data) => http.post('/datasources/test', data)
export const syncDataSource = (id) => http.post(`/datasources/${id}/sync`)

// 表结构
export const listTables = (params) => http.get('/tables', { params })
export const countTables = (params) => http.get('/tables/count', { params })
export const getTable = (id) => http.get(`/tables/${id}`)
export const updateTable = (id, data) => http.put(`/tables/${id}`, data)
export const updateTableColumns = (id, columns) => http.put(`/tables/${id}/columns`, columns)

// 语义模型
export const listSemanticModels = (params) => http.get('/semantic-models', { params })
export const getSemanticModel = (id) => http.get(`/semantic-models/${id}`)
export const createSemanticModel = (data) => http.post('/semantic-models', data)
export const updateSemanticModel = (id, data) => http.put(`/semantic-models/${id}`, data)
export const deleteSemanticModel = (id) => http.delete(`/semantic-models/${id}`)
export const generateModelDraft = (data) => http.post('/semantic-models/generate', data)

// 统一指标（SIMPLE / RATIO / DERIVED）
export const listMetrics = (params) => http.get('/metrics', { params })
export const getMetric = (id) => http.get(`/metrics/${id}`)
export const createMetric = (data) => http.post('/metrics', data)
export const updateMetric = (id, data) => http.put(`/metrics/${id}`, data)
export const deleteMetric = (id) => http.delete(`/metrics/${id}`)
export const previewMetric = (id) => http.post(`/metrics/${id}/preview`)
export const revectorizeMetric = (id) => http.post(`/metrics/${id}/revectorize`)
export const revectorizeMetricsBatch = (datasourceId) =>
  http.post('/metrics/revectorize-batch', null, { params: { datasourceId } })

// 语义层统一查询（试运行 / 问数共用）
export const runSemanticQuery = (data) => http.post('/queries', data)

// 评测案例
export const listCases = (params) => http.get('/evaluations/cases', { params })
export const annotateCase = (id, expectedSql) => http.put(`/evaluations/cases/${id}`, { expectedSql })
export const runEvaluation = () => http.post('/evaluations/run')
export const getEvaluationRun = (id) => http.get(`/evaluations/runs/${id}`)

// 反馈
export const addFeedback = (data) => http.post('/feedbacks', data)

// 问数
export const createConversation = (datasourceId) =>
  http.post('/chat/conversations', null, { params: { datasourceId } })
export const listConversations = () => http.get('/chat/conversations')
export const deleteConversation = (id) => http.delete(`/chat/conversations/${id}`)
export const renameConversation = (id, title) => http.put(`/chat/conversations/${id}/title`, { title })
export const batchDeleteConversations = (ids) => http.delete('/chat/conversations/batch', { data: { ids } })
export const askQuestion = (conversationId, data) =>
  http.post(`/chat/conversations/${conversationId}/messages`, data, { timeout: 120000 })
export const listMessages = (conversationId) => http.get(`/chat/conversations/${conversationId}/messages`)
export const askNew = (data) => http.post('/chat/ask', data)

// 快捷提问
export const listQuickQueries = () => http.get('/quick-queries')
export const addQuickQuery = (data) => http.post('/quick-queries', data)
export const deleteQuickQuery = (id) => http.delete(`/quick-queries/${id}`)

// 系统配置
export const listConfigs = () => http.get('/configs')
export const updateConfig = (key, value) => http.put(`/configs/${key}`, { value })

// 术语库
export const listTerminologies = (params) => http.get('/terminologies', { params })
export const createTerminology = (data) => http.post('/terminologies', data)
export const updateTerminology = (id, data) => http.put(`/terminologies/${id}`, data)
export const deleteTerminology = (id) => http.delete(`/terminologies/${id}`)
export const toggleTerminology = (id) => http.post(`/terminologies/${id}/toggle`)

// 权限管理
export const listRowPermissions = (params) => http.get('/permissions/row', { params })
export const createRowPermission = (data) => http.post('/permissions/row', data)
export const updateRowPermission = (id, data) => http.put(`/permissions/row/${id}`, data)
export const deleteRowPermission = (id) => http.delete(`/permissions/row/${id}`)
export const toggleRowPermission = (id) => http.post(`/permissions/row/${id}/toggle`)
export const testRowFilter = (data) => http.post('/permissions/row/test', data)
export const listColumnPermissions = (params) => http.get('/permissions/column', { params })
export const createColumnPermission = (data) => http.post('/permissions/column', data)
export const updateColumnPermission = (id, data) => http.put(`/permissions/column/${id}`, data)
export const deleteColumnPermission = (id) => http.delete(`/permissions/column/${id}`)
export const toggleColumnPermission = (id) => http.post(`/permissions/column/${id}/toggle`)
export const listUsersAndRoles = () => http.get('/permissions/users-roles')

// 可观测
export const getMessageTrace = (id) => http.get(`/messages/${id}/trace`)
export const listLlmLogs = (params) => http.get('/observability/llm-logs', { params })
export const listQueryLogs = (params) => http.get('/observability/query-logs', { params })

// 运营看板
export const getDashboard = (days) => http.get('/stats/dashboard', { params: { days } })

// 指标波动归因
export const attributeMetric = (data) => http.post('/insights/attribute', data)

// SQL 示例库（NL2SQL few-shot）
export const listSqlExamples = (params) => http.get('/sql-examples', { params })
export const createSqlExample = (data) => http.post('/sql-examples', data)
export const updateSqlExample = (id, data) => http.put(`/sql-examples/${id}`, data)
export const deleteSqlExample = (id) => http.delete(`/sql-examples/${id}`)
export const toggleSqlExample = (id) => http.post(`/sql-examples/${id}/toggle`)
export const fromEvaluation = (caseId) => http.post(`/sql-examples/from-evaluation/${caseId}`)

// 猜你想问
export const listRecommendations = (datasourceId) =>
  http.get('/recommendations', { params: { datasourceId } })

// 分享与出图
export const createShare = (data) => http.post('/share', data)
export const readShare = (token) => http.get(`/share/${token}`)
export const deleteShare = (id) => http.delete(`/share/${id}`)
export const exportImage = (messageId, image) =>
  http.post(`/messages/${messageId}/image`, { image })

// MCP API Key
export const listApiKeys = () => http.get('/api-keys')
export const createApiKey = (data) => http.post('/api-keys', data)
export const revokeApiKey = (id) => http.post(`/api-keys/${id}/revoke`)
export const deleteApiKey = (id) => http.delete(`/api-keys/${id}`)

// 工作空间（多租户）
export const listWorkspaces = () => http.get('/workspaces')
export const createWorkspace = (data) => http.post('/workspaces', data)
export const updateWorkspace = (id, data) => http.put(`/workspaces/${id}`, data)
export const deleteWorkspace = (id) => http.delete(`/workspaces/${id}`)

// 工作空间成员（多对多；旧 assignWorkspaceMember 已废弃删除）
export const listWorkspaceMembers = (id, params) => http.get(`/workspaces/${id}/members`, { params })
export const addWorkspaceMembers = (id, userIds) => http.post(`/workspaces/${id}/members`, { userIds })
export const removeWorkspaceMember = (id, userId) => http.delete(`/workspaces/${id}/members/${userId}`)

// 用户管理
export const listUsers = (params) => http.get('/users', { params })
export const createUser = (data) => http.post('/users', data)
export const updateUser = (id, data) => http.put(`/users/${id}`, data)
export const updateUserStatus = (id, status) => http.put(`/users/${id}/status`, null, { params: { status } })
export const resetUserPassword = (id, password) => http.put(`/users/${id}/password`, { password })
export const assignUserRoles = (id, roleIds) => http.put(`/users/${id}/roles`, { roleIds })

// 角色管理
export const listRoles = () => http.get('/roles')
export const createRole = (data) => http.post('/roles', data)
export const updateRole = (id, data) => http.put(`/roles/${id}`, data)
export const deleteRole = (id) => http.delete(`/roles/${id}`)
export const getRoleMenus = (id) => http.get(`/roles/${id}/menus`)
export const updateRoleMenus = (id, menuIds) => http.put(`/roles/${id}/menus`, { menuIds })
export const getRoleMenuTree = () => http.get('/roles/menu-tree')

// 数据源访问控制绑定
export const listDatasourceBindings = (params) => http.get('/permissions/datasource-bindings', { params })
export const createDatasourceBinding = (data) => http.post('/permissions/datasource-bindings', data)
export const deleteDatasourceBinding = (id) => http.delete(`/permissions/datasource-bindings/${id}`)

// Excel 导入数据源表（multipart）
export const importExcel = (datasourceId, file, tableName) => {
  const data = new FormData()
  data.append('file', file)
  data.append('tableName', tableName)
  return http.post(`/datasources/${datasourceId}/excel`, data, {
    headers: { 'Content-Type': 'multipart/form-data' }
  })
}

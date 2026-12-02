# RBAC 菜单权限 + 导航重构设计

> 日期：2026-11-30
> 状态：已确认（设计评审通过）
> 范围：前后端全量。解决「12 个模块平铺在数据管理一个入口下」的信息架构问题，同时补齐用户管理、角色权限（RBAC）、工作空间多成员模型。

## 1. 背景与问题

现状：顶部导航仅 2 个入口（智能问数 /chat、数据管理 /admin），`/admin` 页 `el-tabs` 平铺 12 个模块，混杂了建模、治理、调优、集成、运维五种属性的工作；后端无用户管理接口（仅 `AdminInitRunner` 启动建 admin）、无角色/菜单权限表（接口权限硬编码 `hasRole('ADMIN')`）、工作空间为「一人一空间」单字段模型（`sys_user.workspace_id`，无成员表）；`SemanticModelController`（444 行）无任何权限注解。

目标：
1. 信息架构清晰：四入口顶导 + 域内左侧边栏，对标业界 ChatBI 形态（QuickBI/SQLBot）
2. 区分使用角色：不同角色登录后看到不同菜单
3. 通用 RBAC：预置角色 + 支持自定义角色（admin 勾选菜单授权）
4. 用户管理：admin 创建用户（默认普通用户）、重置密码、启停、分配角色
5. 工作空间升级多对多成员表，与用户体系打通

## 2. 导航信息架构

### 2.1 四入口总览

| 一级入口 | 路由前缀 | 可见角色 | 布局 |
|---------|---------|---------|------|
| 智能问数 | `/chat` | 所有角色 | 现有 Chat 页，不动 |
| 数据管理 | `/data` | DATA_ENGINEER 及以上 | DomainLayout（左侧边栏） |
| 系统管理 | `/system` | ADMIN | DomainLayout |
| 运维监控 | `/ops` | OPS 及以上 | DomainLayout |

旧 `/admin` 路由保留兼容：重定向到当前用户第一个有权限的入口（无任何权限则跳 `/chat`）。

### 2.2 菜单树（sys_menu 初始数据，Flyway V10 维护，不做菜单 CRUD 界面）

```
智能问数    /chat                      （登录即见，无权限键）
数据管理    /data                      （目录，任一子菜单可见则可见）
  数据接入（目录）
    数据源        /data/datasource      permission_key: data:datasource
  语义建模（目录）
    表结构        /data/table           permission_key: data:table
    语义模型      /data/model           permission_key: data:model
    指标管理      /data/metric          permission_key: data:metric
  语义调优（目录）
    术语库        /data/terminology     permission_key: data:terminology
    SQL 示例      /data/sql-example     permission_key: data:sqlexample
    评测案例      /data/eval            permission_key: data:eval
系统管理    /system
  权限与用户（目录）
    用户管理      /system/user          permission_key: system:user
    角色权限      /system/role          permission_key: system:role
    工作空间      /system/workspace     permission_key: system:workspace
    数据权限      /system/permission    permission_key: system:permission
  集成与配置（目录）
    MCP 对接      /system/mcp           permission_key: system:mcp
    系统配置      /system/config        permission_key: system:config
运维监控    /ops
  调用日志    /ops/log                 permission_key: ops:log
```

菜单字段：`id, parent_id, menu_name, menu_path, menu_icon, permission_key, sort, deleted`。目录节点无 `permission_key`；叶子节点 `permission_key` 即该模块所有接口的权限闸门（模块级粒度，不做按钮级）。

图标（Element Plus 图标名，存 `menu_icon`）建议：

| 菜单 | 图标 | 菜单 | 图标 |
|------|------|------|------|
| 智能问数 | ChatDotRound | 指标管理 | Odometer |
| 数据管理 | Coin | 术语库 | Notebook |
| 数据源 | Connection | SQL 示例 | Document |
| 表结构 | Grid | 评测案例 | List |
| 语义模型 | Collection | 用户管理 | User |
| 角色权限 | Key | 工作空间 | OfficeBuilding |
| 数据权限 | Lock | MCP 对接 | Link |
| 系统配置 | Tools | 系统管理 | Setting |
| 运维监控 | Monitor | 调用日志 | Tickets |

### 2.3 页面归属变化

| 原 Tab | 新归属 | 处理 |
|--------|--------|------|
| DataSourceTab | /data/datasource | 迁移复用 |
| TableTab | /data/table | 迁移复用 |
| SemanticModelTab | /data/model | 迁移复用（后端补权限） |
| MetricTab | /data/metric | 迁移复用 |
| TerminologyTab | /data/terminology | 迁移复用 |
| SqlExampleTab | /data/sql-example | 迁移复用 |
| EvalTab | /data/eval | 迁移复用 |
| WorkspaceTab | /system/workspace | 迁移 + 多成员改造 |
| PermissionTab | /system/permission | 迁移复用 |
| McpTab | /system/mcp | 迁移复用 |
| ConfigTab | /system/config | 迁移复用 |
| LlmLogTab | /ops/log | 迁移复用（LLM+查询双模式保持） |
| （新增）UserTab | /system/user | 新开发 |
| （新增）RoleTab | /system/role | 新开发 |

## 3. RBAC 数据模型

### 3.1 新表（Flyway V10）

```sql
CREATE TABLE sys_menu (
    id             BIGSERIAL PRIMARY KEY,
    parent_id      BIGINT       NOT NULL DEFAULT 0,
    menu_name      VARCHAR(50)  NOT NULL,
    menu_path      VARCHAR(100),
    menu_icon      VARCHAR(50),
    permission_key VARCHAR(100),
    sort           INT          NOT NULL DEFAULT 0,
    deleted        INT          NOT NULL DEFAULT 0
);

CREATE TABLE sys_role_menu (
    role_id BIGINT NOT NULL,
    menu_id BIGINT NOT NULL,
    PRIMARY KEY (role_id, menu_id)
);

CREATE TABLE workspace_member (
    id           BIGSERIAL PRIMARY KEY,
    workspace_id BIGINT NOT NULL,
    user_id      BIGINT NOT NULL,
    created_at   TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (workspace_id, user_id)
);
```

存量搬迁（V10 内执行）：

```sql
INSERT INTO workspace_member (workspace_id, user_id)
SELECT DISTINCT workspace_id, id FROM sys_user WHERE workspace_id IS NOT NULL;
ALTER TABLE sys_user DROP COLUMN workspace_id;
```

`sys_user.workspace_id` 废弃删除；`SysUser` 实体同步移除该字段，所有引用点编译期可查。

初始菜单数据（V10 INSERT，固定 id 便于角色-菜单关联）、预置角色数据：

```sql
-- 角色幂等插入（ADMIN 可能已由 AdminInitRunner 运行时插入）
INSERT INTO sys_role (role_code, role_name) VALUES
  ('ADMIN',         '平台管理员'),
  ('DATA_ENGINEER', '数据工程师'),
  ('OPS',           '运维'),
  ('USER',          '普通用户')
ON CONFLICT (role_code) DO NOTHING;
```

### 3.2 预置角色与菜单授权

| role_code | 菜单授权 | 说明 |
|-----------|---------|------|
| ADMIN | 全部菜单 | 系统内置，不可删除；权限判断直通（见 3.3） |
| DATA_ENGINEER | /chat + /data 全部 | 建模与调优 |
| OPS | /chat + /ops | 观测 |
| USER | 仅 /chat | 只能问数 |

角色-菜单关系由 V10 初始数据写入；后续 admin 可在角色权限页调整（含预置角色的菜单，ADMIN 除外——ADMIN 恒全量）。

### 3.3 权限判断机制

新建 `AuthorizationService`（`@Component("authz")`，包 `com.iqp.security.service`）：

```java
@PreAuthorize("@authz.hasPermission('data:datasource')")
```

- `hasPermission(String key)`：ADMIN 直通返回 true；否则查当前用户权限键集合
- 权限键集合 SQL：

```sql
SELECT DISTINCT m.permission_key
FROM sys_user_role ur
JOIN sys_role_menu rm ON ur.role_id = rm.role_id
JOIN sys_menu m       ON rm.menu_id = m.id
WHERE ur.user_id = ? AND m.permission_key IS NOT NULL
```

- 缓存：进程内 `ConcurrentHashMap<userId, CacheEntry>`，TTL 60 秒；用户角色变更、角色菜单变更、角色删除、用户禁用时**全量清空**（单体部署，无跨实例一致性问题）
- 菜单可见性与接口权限同源：菜单勾选即接口授权，前端隐藏与后端拦截天然一致

### 3.4 接口权限键映射表（@PreAuthorize 全量替换）

| Controller | 现状 | 新权限键 |
|-----------|------|---------|
| WorkspaceController | 类级 ADMIN | system:workspace |
| PermissionController | 类级 ADMIN | system:permission |
| TableMetaController | 类级 ADMIN | data:table |
| DataSourceController | 方法级 ADMIN（create/update/delete/import/test/sync） | data:datasource（`list` 保持登录即可） |
| SqlExampleController | 类级 ADMIN | data:sqlexample |
| MetricController | 类级 ADMIN | data:metric |
| TerminologyController | 类级 ADMIN | data:terminology |
| SemanticModelController | **无注解（裸奔）** | data:model |
| QueryController | 类级 ADMIN | data:metric（指标/建模试运行入口） |
| ApiKeyController | 类级 ADMIN | system:mcp |
| SystemConfigController | 类级 ADMIN | system:config |
| FeedbackController | evaluations/cases 方法级 ADMIN | data:eval（feedbacks、quick-queries 不动） |
| ObservabilityController | llm-logs/query-logs 方法级 ADMIN | ops:log（messages/{id}/trace 不动） |
| UserController（新） | — | system:user |
| RoleController（新） | — | system:role |
| AuthController（menus 接口） | — | 登录即可 |

`ChatController`、`RecommendationController`、`ShareController`、`McpController`（ApiKeyFilter 通道）均为登录/公开通道，本次不动。

`GlobalExceptionHandler` 增加 `AccessDeniedException` 处理：返回 403（前端提示无权限）。

### 3.5 菜单接口

`GET /api/v1/auth/menus`（登录即可）：返回当前用户可见菜单树（目录按「任一子菜单可见则可见」折叠）：

```json
{ "code": 0, "data": [
  { "id": 1, "name": "智能问数", "path": "/chat", "icon": "ChatDotRound", "children": [] },
  { "id": 2, "name": "数据管理", "path": "/data", "icon": "Coin", "children": [
    { "id": 21, "name": "数据接入", "children": [
      { "id": 211, "name": "数据源", "path": "/data/datasource", "icon": "Connection", "children": [] }
    ]}
  ]}
]}
```

ADMIN 直接返回全量树。

## 4. 用户管理设计

### 4.1 接口（UserController，`/api/v1/users`，权限 system:user）

| 接口 | 说明 |
|------|------|
| `GET /users?keyword=&page=&size=` | 分页列表（关键字匹配 username/nickname） |
| `POST /users` | 创建：username/初始密码/nickname/email/department；**强制默认 USER 角色**；BCrypt 存储 |
| `PUT /users/{id}` | 编辑基本信息 |
| `PUT /users/{id}/status` | 启用/禁用 |
| `PUT /users/{id}/password` | 重置密码 |
| `PUT /users/{id}/roles` | 分配角色（全量覆盖式） |

### 4.2 接口（RoleController，`/api/v1/roles`，权限 system:role）

| 接口 | 说明 |
|------|------|
| `GET /roles` | 角色列表（含每角色用户数） |
| `POST /roles` | 创建自定义角色（role_code 自动生成避免与预置冲突，role_name 唯一） |
| `PUT /roles/{id}` | 编辑 role_name |
| `DELETE /roles/{id}` | 删除（见 6. 约束） |
| `GET /roles/{id}/menus` | 角色当前菜单勾选 |
| `PUT /roles/{id}/menus` | 保存菜单勾选（全量覆盖） |

### 4.3 防锁死约束（Service 层校验）

1. 不能禁用自己、不能删除自己
2. 不能修改自己的角色
3. 角色变更/用户禁用后系统必须仍存在至少一个启用的 ADMIN 用户（`sys_user_role` 关联 ADMIN 且 status=1）
4. 预置角色（ADMIN/USER/DATA_ENGINEER/OPS）不可删除；自定义角色有关联用户时不可删
5. ADMIN 角色的菜单不可编辑（恒全量）

## 5. 工作空间多对多改造

### 5.1 模型

`workspace_member`（workspace_id + user_id 多对多）取代 `sys_user.workspace_id` 单字段。一人可属多空间。

### 5.2 接口（WorkspaceController，权限 system:workspace）

| 接口 | 说明 |
|------|------|
| `GET /workspaces` | 列表（现有） |
| `POST /workspaces` / `PUT /workspaces/{id}` / `DELETE /workspaces/{id}` | CRUD（现有） |
| `GET /workspaces/{id}/members` | 成员分页列表 |
| `POST /workspaces/{id}/members` | 批量加入成员（body: userIds） |
| `DELETE /workspaces/{id}/members/{userId}` | 移除成员 |

删除空间时级联删除 `workspace_member`（数据源 workspace_id 置 NULL 回退共享，现有逻辑不变）。原 `PUT /workspaces/members/{userId}` 单字段移动接口废弃删除。

### 5.3 数据源可见性适配（PermissionService）

`visibleDatasourceIds` 中空间过滤条件由：

```sql
ds.workspace_id IS NULL OR ds.workspace_id = (当前用户单值)
```

改为：

```sql
ds.workspace_id IS NULL
OR ds.workspace_id IN (SELECT workspace_id FROM workspace_member WHERE user_id = ?)
```

其余逻辑不动：ADMIN 全量、`permission.datasource.access-control-enabled` 开启时的 `data_permission_binding` 白名单叠加、无绑定不可见。

### 5.4 前端 WorkspaceTab 改造

成员管理对话框重做：成员列表 + 批量加入（多选未加入用户）+ 移除成员。表结构、语义模型等页面所有 `sys_user.workspace_id` 引用点同步适配。

## 6. 前端架构

### 6.1 路由重构（router/index.js）

```
/login、/share/:token            （public，不动）
/                                → redirect /chat
/chat                            → Chat（不动）
/data/**、/system/**、/ops/**     → DomainLayout + 子路由
/admin                           → 兼容重定向（按 menuStore 第一个可见入口）
```

路由守卫：目标路由必须在 menuStore 授权菜单内，否则跳 `/chat`；菜单未加载先 `await` 拉取。`meta.admin` 判定删除（被 RBAC 菜单判定取代）。

### 6.2 新增组件与 store

| 文件 | 职责 |
|------|------|
| `src/stores/menu.js` | Pinia：登录后拉 `/auth/menus`，缓存菜单树；提供按 path 查节点、判断可见性 |
| `src/layouts/DomainLayout.vue` | 顶栏（复用 App.vue）+ 左侧 `el-menu` 侧边栏（渲染当前域子树，域由 route.path 前缀决定） |
| `src/views/system/UserTab.vue` | 用户管理页（新开发） |
| `src/views/system/RoleTab.vue` | 角色权限页（新开发，`el-tree` 勾选菜单） |

现有 12 个 Tab 组件原样复用，仅迁移目录与引用路径；Admin.vue 的 el-tabs 结构废弃。

### 6.3 导航渲染

- App.vue 顶栏：menuStore 一级菜单动态渲染 `router-link`（不再硬编码两个入口）
- DomainLayout 侧边栏：当前域的子菜单树渲染 `el-menu`（目录用 `el-sub-menu`，叶子用 `el-menu-item`）
- 登录流程：login → 存 token → `/auth/me` + `/auth/menus` → menuStore
- 退出/切换用户：清空 menuStore

## 7. 明确不做（YAGNI）

1. 菜单 CRUD 界面（菜单由 Flyway + 代码维护，本质是路由的一部分）
2. 按钮级权限（粒度到模块/接口组）
3. 登录验证码、防爆破
4. 工作空间内角色层级（OWNER/MEMBER）
5. 多实例缓存一致性（单体部署）
6. 数据权限（行/列/绑定）体系改动——现有体系保持，仅空间过滤条件适配

## 8. 工程切分（实施顺序）

1. **V10 迁移**：新表 + 菜单初始数据 + 预置角色 + 角色-菜单初始关联 + workspace_member 存量搬迁 + DROP workspace_id
2. **后端 RBAC 基座**：`AuthorizationService`（authz + 缓存 + 失效）+ `GET /auth/menus` + `GlobalExceptionHandler` 增加 AccessDeniedException 处理
3. **@PreAuthorize 全量替换**：按 3.4 映射表逐一替换（含 SemanticModelController 补权限、QueryController 归位）
4. **用户/角色接口**：UserController + RoleController + 防锁死校验
5. **工作空间改造**：成员三接口 + PermissionService 空间过滤适配 + 旧接口废弃
6. **前端基座**：menuStore + DomainLayout + 路由重构 + App.vue 动态导航
7. **页面迁移与开发**：12 Tab 迁移重组 + UserTab/RoleTab 新开发 + WorkspaceTab 成员对话框重做
8. **验证**：`mvn compile` + `npm run build`

## 9. 验收标准

1. 编译通过：后端 `mvn compile`、前端 `npm run build`
2. admin 登录见四入口全菜单；数据工程师见问数 + 数据管理；运维见问数 + 运维监控；普通用户仅见问数
3. 未授权接口返回 403（权限键拦截）；前端不渲染未授权菜单与入口
4. 创建用户默认 USER 角色；admin 分配角色后权限即时生效（缓存失效）
5. 一人可加入多个工作空间；数据源可见性按成员空间集合过滤；移除成员后即时失去可见性
6. 旧 `/admin` 链接重定向兼容
7. 防锁死校验生效：不能禁用自己、不能改自己角色、系统恒有启用 ADMIN
8. 预置角色不可删；自定义角色有用户关联不可删；ADMIN 菜单不可编辑

## 10. 风险与对策

| 风险 | 对策 |
|------|------|
| @PreAuthorize 替换面广（9 类级 + 3 方法级 + 1 裸奔），遗漏即越权 | 按 3.4 映射表逐一执行；全局 grep `hasRole` 确认清零 |
| DROP workspace_id 引用点多（SysUser 实体、WorkspaceController、PermissionService、前端多处） | 编译器 + build 兜底；前端 grep workspaceId 排查 |
| 前端各页面存在写死 `/admin` 的跳转（如问数页管理入口） | 全局 grep `/admin` 排查替换 |
| V10 搬迁数据在重复执行场景出问题 | Flyway 单次执行保证；UNIQUE 约束兜底 |
| AdminInitRunner 与预置角色初始化竞态 | V10 幂等插入（ON CONFLICT DO NOTHING）；Runner 行为保持不变 |

> AI生成

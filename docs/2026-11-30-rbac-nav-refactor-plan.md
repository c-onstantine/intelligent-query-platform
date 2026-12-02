# RBAC 菜单权限 + 导航重构 实施计划

> **包结构调整说明（2026-12-02）**：后端已完成分层重构，各模块统一为 `controller / service / mapper / entity`（非分层类在 `support`，安全过滤器在 `filter`，Spring 配置在 `config`）。前端亦已规整为按页面域组织（`views/auth|chat|data|system|ops|share`）与组件分层（`components/base|common|business`）。本文为历史实施计划，文中出现的 `com.iqp.<module>.<Class>` 路径/`package com.iqp.<module>;` 及旧前端 `views/admin/*`、`views/Login.vue` 等均为重构前的旧路径，**实际当前路径请以 `AGENTS.md` 的「代码组织」与源码目录为准**。

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 按已确认设计（`docs/2026-11-30-rbac-nav-refactor-design.md`）落地：四入口导航（/chat、/data、/system、/ops）+ 通用 RBAC 菜单权限（sys_menu/sys_role_menu/workspace_member 三新表）+ 用户管理 + 工作空间多对多成员。

**Architecture:** 后端：Flyway V10 建表与初始数据 → `AuthorizationService`（@authz SpEL + 60s 进程缓存）→ `@PreAuthorize` 全量替换 `hasRole('ADMIN')` → User/Role/Workspace 接口。前端：menuStore（Pinia）拉取 `/auth/menus` 动态渲染顶栏与 DomainLayout 侧边栏，路由按域拆分，12 个 Tab 组件原样迁移。

**Tech Stack:** JDK 17 / Spring Boot 3.2 / MyBatis-Plus 3.5.6 / PostgreSQL / Flyway / Spring Security JWT；Vue 3 / Vite / Element Plus / Pinia。

**验证约定（项目 AGENTS.md，最高优先级）：**
- 后端每 Task 完成后执行：`$env:JAVA_HOME = "E:\Env\Java\jdk-17.0.15"; $env:Path = "$env:JAVA_HOME\bin;" + $env:Path; mvn compile`（工作目录 `iqp-backend`），BUILD SUCCESS 即通过。
- 前端每 Task 完成后执行：`npm run build`（工作目录 `iqp-frontend`），无报错即通过。
- 不写测试、不启动服务、不连数据库。不主动 git commit。
- 静态逻辑正确要求：空指针防御、边界条件、SQL 参数化（本项目全部用 MyBatis-Plus Wrapper 或 JdbcTemplate 占位符，禁止字符串拼接变量进 SQL）。

---

## File Structure

### 后端新建（iqp-backend/src/main/java/com/iqp）

| 文件 | 职责 |
|------|------|
| `security/SysMenuEntity.java` | sys_menu 实体 |
| `security/SysMenuMapper.java` | 菜单 Mapper |
| `security/SysRoleMenuMapper.java` | 角色-菜单关联（注解式，复合主键不用 BaseMapper） |
| `security/SysRoleEntity.java` | sys_role 实体 |
| `security/SysRoleMapper.java` | 角色 Mapper |
| `security/AuthorizationService.java` | @authz 权限判断 + 60s 缓存 + 失效 |
| `security/AdminGuardService.java` | 防锁死校验（系统恒有启用 ADMIN） |
| `security/MenuService.java` | 菜单树构建（当前用户可见树 / 全量树） |
| `security/RoleController.java` | /api/v1/roles 角色 CRUD + 菜单勾选 |
| `user/UserAdminController.java` | /api/v1/users 用户管理 |

### 后端修改

| 文件 | 变更 |
|------|------|
| `resources/db/migration/V10__rbac_menu_workspace_member.sql` | 新建迁移 |
| `common/exception/GlobalExceptionHandler.java` | +AccessDeniedException→403 |
| `user/AuthController.java` | +GET /menus |
| `user/entity/SysUser.java` | 删 workspaceId 字段 |
| `security/PermissionService.java` | visibleDatasourceIds 改 workspace_member 集合 |
| `security/PermissionController.java` | users-roles SQL 去 workspace_id |
| `workspace/WorkspaceController.java` | 成员接口替换为多对多三接口 + delete 级联 |
| 11 个 Controller | `hasRole('ADMIN')` → `@authz.hasPermission('xxx')`（见 Task 7 映射表） |
| `semantic/SemanticModelController.java` | 补类级 `data:model` 权限 |

### 前端

| 文件 | 变更 |
|------|------|
| `src/api/index.js` | +菜单/用户/角色/成员 API，-assignWorkspaceMember |
| `src/stores/menu.js` | 新建：菜单 store |
| `src/router/index.js` | 重构：四域路由 + 动态守卫 |
| `src/App.vue` | 顶栏动态渲染 + logout 清菜单 |
| `src/views/auth/Login.vue` | 登录后清菜单缓存 |
| `src/layouts/DomainLayout.vue` | 新建：左侧边栏布局 |
| `src/styles.css` | +domain 布局样式 |
| `src/views/data/*.vue` | 7 个 Tab 迁入（原 admin/ 下同名文件） |
| `src/views/system/*.vue` | 5 个 Tab 迁入 + UserTab/RoleTab 新建 |
| `src/views/ops/LlmLogTab.vue` | 迁入 |
| `src/components/business/FilterTreeEditor.vue` | 从 views/admin/ 迁入 |
| `src/views/system/WorkspaceTab.vue` | 成员管理对话框重做 |
| `src/views/admin/Admin.vue` | 删除 |

---

### Task 1: Flyway V10 迁移脚本

**Files:**
- Create: `iqp-backend/src/main/resources/db/migration/V10__rbac_menu_workspace_member.sql`

- [ ] **Step 1: 写迁移脚本**

```sql
-- ============ RBAC 菜单权限 + 工作空间多对多成员 ============

-- 1. 菜单表（树形；叶子 permission_key = 该模块全部接口的权限闸门；目录无 path）
CREATE TABLE sys_menu (
    id BIGSERIAL PRIMARY KEY,
    parent_id BIGINT NOT NULL DEFAULT 0,
    menu_name VARCHAR(50) NOT NULL,
    menu_path VARCHAR(100),
    menu_icon VARCHAR(50),
    permission_key VARCHAR(100),
    sort INT NOT NULL DEFAULT 0,
    deleted SMALLINT NOT NULL DEFAULT 0
);

-- 2. 角色-菜单关联（只关联叶子/模块节点；目录可见性由子菜单推导；ADMIN 角色不关联、代码直通）
CREATE TABLE sys_role_menu (
    role_id BIGINT NOT NULL,
    menu_id BIGINT NOT NULL,
    PRIMARY KEY (role_id, menu_id)
);

-- 3. 工作空间成员多对多（取代 sys_user.workspace_id 单字段）
CREATE TABLE workspace_member (
    id BIGSERIAL PRIMARY KEY,
    workspace_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (workspace_id, user_id)
);
CREATE INDEX idx_wm_user ON workspace_member (user_id);
CREATE INDEX idx_wm_workspace ON workspace_member (workspace_id);

-- 4. 存量搬迁：用户空间归属 -> 成员表（一人一空间模型无损映射）
INSERT INTO workspace_member (workspace_id, user_id)
SELECT DISTINCT s.workspace_id, s.id
FROM sys_user s
WHERE s.workspace_id IS NOT NULL AND s.deleted = 0;
ALTER TABLE sys_user DROP COLUMN workspace_id;

-- 5. 预置角色（幂等；ADMIN 可能已由 AdminInitRunner 建过，USER 角色是新建用户默认角色）
INSERT INTO sys_role (role_code, role_name) VALUES
    ('ADMIN',         '平台管理员'),
    ('DATA_ENGINEER', '数据工程师'),
    ('OPS',           '运维'),
    ('USER',          '普通用户')
ON CONFLICT (role_code) DO NOTHING;

-- 6. 菜单初始数据（固定 id；新增菜单一律续编新 id，已发布 id 禁止复用/修改）
INSERT INTO sys_menu (id, parent_id, menu_name, menu_path, menu_icon, permission_key, sort) VALUES
    (1,   0,  '智能问数', '/chat',                'ChatDotRound',   NULL,                1),
    (2,   0,  '数据管理', '/data',                'Coin',           NULL,                2),
    (21,  2,  '数据接入', NULL,                   NULL,             NULL,                1),
    (211, 21, '数据源',   '/data/datasource',     'Connection',     'data:datasource',   1),
    (22,  2,  '语义建模', NULL,                   NULL,             NULL,                2),
    (221, 22, '表结构',   '/data/table',          'Grid',           'data:table',        1),
    (222, 22, '语义模型', '/data/model',          'Collection',     'data:model',        2),
    (223, 22, '指标管理', '/data/metric',         'Odometer',       'data:metric',       3),
    (23,  2,  '语义调优', NULL,                   NULL,             NULL,                3),
    (231, 23, '术语库',   '/data/terminology',    'Notebook',       'data:terminology',  1),
    (232, 23, 'SQL 示例', '/data/sql-example',    'Document',       'data:sqlexample',   2),
    (233, 23, '评测案例', '/data/eval',           'List',           'data:eval',         3),
    (3,   0,  '系统管理', '/system',              'Setting',        NULL,                3),
    (31,  3,  '权限与用户', NULL,                 NULL,             NULL,                1),
    (311, 31, '用户管理', '/system/user',         'User',           'system:user',       1),
    (312, 31, '角色权限', '/system/role',         'Key',            'system:role',       2),
    (313, 31, '工作空间', '/system/workspace',    'OfficeBuilding', 'system:workspace',  3),
    (314, 31, '数据权限', '/system/permission',   'Lock',           'system:permission', 4),
    (32,  3,  '集成与配置', NULL,                 NULL,             NULL,                2),
    (321, 32, 'MCP 对接', '/system/mcp',          'Link',           'system:mcp',        1),
    (322, 32, '系统配置', '/system/config',       'Tools',          'system:config',     2),
    (4,   0,  '运维监控', '/ops',                 'Monitor',        NULL,                4),
    (41,  4,  '调用日志', '/ops/log',             'Tickets',        'ops:log',           1);

-- 7. 预置角色-菜单关联（只关联叶子；菜单 1 问数对所有角色开放）
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r, sys_menu m
WHERE r.role_code = 'USER' AND r.deleted = 0 AND m.id IN (1)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r, sys_menu m
WHERE r.role_code = 'DATA_ENGINEER' AND r.deleted = 0
  AND m.id IN (1, 2, 21, 22, 23, 211, 221, 222, 223, 231, 232, 233)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r, sys_menu m
WHERE r.role_code = 'OPS' AND r.deleted = 0 AND m.id IN (1, 4, 41)
ON CONFLICT DO NOTHING;
-- ADMIN 不做关联：AuthorizationService 与 MenuService 对 ROLE_ADMIN 直通
```

- [ ] **Step 2: 验证**

Run: `mvn compile`（iqp-backend，JDK 17 前置切换）
Expected: BUILD SUCCESS（Flyway 脚本不参与编译，此步确认无文件冲突）

---

### Task 2: RBAC 实体与 Mapper

**Files:**
- Create: `iqp-backend/src/main/java/com/iqp/security/SysMenuEntity.java`
- Create: `iqp-backend/src/main/java/com/iqp/security/SysMenuMapper.java`
- Create: `iqp-backend/src/main/java/com/iqp/security/SysRoleMenuMapper.java`
- Create: `iqp-backend/src/main/java/com/iqp/security/SysRoleEntity.java`
- Create: `iqp-backend/src/main/java/com/iqp/security/SysRoleMapper.java`

- [ ] **Step 1: SysMenuEntity**

```java
package com.iqp.security;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("sys_menu")
public class SysMenuEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long parentId;

    private String menuName;

    private String menuPath;

    private String menuIcon;

    private String permissionKey;

    private Integer sort;

    private Integer deleted;
}
```

- [ ] **Step 2: SysMenuMapper**

```java
package com.iqp.security;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface SysMenuMapper extends BaseMapper<SysMenuEntity> {
}
```

- [ ] **Step 3: SysRoleMenuMapper（复合主键，注解式，不用 BaseMapper）**

```java
package com.iqp.security;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface SysRoleMenuMapper {

    @Insert("INSERT INTO sys_role_menu (role_id, menu_id) VALUES (#{roleId}, #{menuId}) ON CONFLICT DO NOTHING")
    void insert(@Param("roleId") Long roleId, @Param("menuId") Long menuId);

    @Delete("DELETE FROM sys_role_menu WHERE role_id = #{roleId}")
    void deleteByRoleId(@Param("roleId") Long roleId);

    @Delete("DELETE FROM sys_role_menu WHERE role_id = #{roleId} AND menu_id = #{menuId}")
    void deleteOne(@Param("roleId") Long roleId, @Param("menuId") Long menuId);

    @Select("SELECT menu_id FROM sys_role_menu WHERE role_id = #{roleId}")
    List<Long> findMenuIds(@Param("roleId") Long roleId);

    @Select("SELECT role_id FROM sys_role_menu WHERE menu_id = #{menuId}")
    List<Long> findRoleIds(@Param("menuId") Long menuId);
}
```

- [ ] **Step 4: SysRoleEntity**

```java
package com.iqp.security;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sys_role")
public class SysRoleEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String roleCode;

    private String roleName;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;
}
```

- [ ] **Step 5: SysRoleMapper**

```java
package com.iqp.security;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface SysRoleMapper extends BaseMapper<SysRoleEntity> {
}
```

- [ ] **Step 6: 验证**

Run: `mvn compile`
Expected: BUILD SUCCESS

---

### Task 3: AuthorizationService + AdminGuardService

**Files:**
- Create: `iqp-backend/src/main/java/com/iqp/security/AuthorizationService.java`
- Create: `iqp-backend/src/main/java/com/iqp/security/AdminGuardService.java`

- [ ] **Step 1: AuthorizationService（@authz）**

```java
package com.iqp.security;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 功能权限判断（RBAC）：@PreAuthorize("@authz.hasPermission('data:datasource')")。
 * ADMIN 直通；其余查 角色->菜单 的 permission_key 集合，进程内 60s 缓存，授权数据变更时全量失效。
 */
@Slf4j
@Component("authz")
@RequiredArgsConstructor
public class AuthorizationService {

    private static final long CACHE_TTL_MS = 60_000L;

    private final JdbcTemplate jdbcTemplate;
    private final Map<Long, CacheEntry> cache = new ConcurrentHashMap<>();

    public boolean hasPermission(String permissionKey) {
        if (isCurrentAdmin()) {
            return true;
        }
        Long userId = CurrentUser.get();
        if (userId == null) {
            return false;
        }
        return permissionSet(userId).contains(permissionKey);
    }

    public boolean isCurrentAdmin() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    /** 当前用户权限键集合（非 ADMIN） */
    public Set<String> permissionSet(Long userId) {
        CacheEntry entry = cache.get(userId);
        long now = System.currentTimeMillis();
        if (entry != null && now - entry.loadedAt < CACHE_TTL_MS) {
            return entry.permissions;
        }
        Set<String> permissions = new HashSet<>(jdbcTemplate.queryForList(
                "SELECT DISTINCT m.permission_key FROM sys_role_menu rm "
                        + "JOIN sys_menu m ON rm.menu_id = m.id AND m.deleted = 0 "
                        + "JOIN sys_role r ON rm.role_id = r.id AND r.deleted = 0 "
                        + "WHERE rm.role_id IN (SELECT role_id FROM sys_user_role WHERE user_id = ?) "
                        + "AND m.permission_key IS NOT NULL",
                String.class, userId));
        cache.put(userId, new CacheEntry(now, permissions));
        return permissions;
    }

    /** 授权数据（用户角色/角色菜单/角色删除/用户禁用）变更后调用：全量失效，单体部署无跨实例问题 */
    public void evictAll() {
        cache.clear();
    }

    private static final class CacheEntry {
        private final long loadedAt;
        private final Set<String> permissions;

        private CacheEntry(long loadedAt, Set<String> permissions) {
            this.loadedAt = loadedAt;
            this.permissions = permissions;
        }
    }
}
```

- [ ] **Step 2: AdminGuardService（防锁死）**

```java
package com.iqp.security;

import com.iqp.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 防锁死校验：系统必须恒有至少一个启用的 ADMIN 用户 */
@Service
@RequiredArgsConstructor
public class AdminGuardService {

    private final JdbcTemplate jdbcTemplate;

    public void ensureAdminExists() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_user u "
                        + "JOIN sys_user_role ur ON ur.user_id = u.id "
                        + "JOIN sys_role r ON ur.role_id = r.id AND r.deleted = 0 "
                        + "WHERE r.role_code = 'ADMIN' AND u.status = 1 AND u.deleted = 0",
                Integer.class);
        if (count == null || count == 0) {
            throw new BizException("系统必须至少保留一个启用的 ADMIN 用户");
        }
    }
}
```

- [ ] **Step 3: 验证**

Run: `mvn compile`
Expected: BUILD SUCCESS

---

### Task 4: GlobalExceptionHandler 增加 403

**Files:**
- Modify: `iqp-backend/src/main/java/com/iqp/common/exception/GlobalExceptionHandler.java`

- [ ] **Step 1: 增加处理器**（在 `handleValid` 方法后插入）

```java
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public R<Void> handleDenied(org.springframework.security.access.AccessDeniedException e) {
        return R.fail(403, "无权限访问");
    }
```

- [ ] **Step 2: 验证**

Run: `mvn compile`
Expected: BUILD SUCCESS

---

### Task 5: MenuService + GET /auth/menus

**Files:**
- Create: `iqp-backend/src/main/java/com/iqp/security/MenuService.java`
- Modify: `iqp-backend/src/main/java/com/iqp/user/AuthController.java`

- [ ] **Step 1: MenuService**

```java
package com.iqp.security;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 菜单树构建：当前用户可见树（角色-菜单关联推导，ADMIN 全量）/ 全量树（角色编辑用）。
 * 菜单 1（智能问数）对所有登录用户恒可见。
 */
@Service
@RequiredArgsConstructor
public class MenuService {

    public static final long CHAT_MENU_ID = 1L;

    private final SysMenuMapper sysMenuMapper;
    private final JdbcTemplate jdbcTemplate;

    @Data
    public static class MenuNode {
        private Long id;
        private String name;
        private String path;
        private String icon;
        private List<MenuNode> children = new ArrayList<>();
    }

    public List<MenuNode> fullMenuTree() {
        return build(allMenus(), null);
    }

    public List<MenuNode> currentUserMenuTree(Long userId) {
        return build(allMenus(), visibleMenuIds(userId));
    }

    private List<SysMenuEntity> allMenus() {
        return sysMenuMapper.selectList(new LambdaQueryWrapper<SysMenuEntity>()
                .orderByAsc(SysMenuEntity::getSort).orderByAsc(SysMenuEntity::getId));
    }

    /** 可见叶子集合：菜单1 恒可见 + 角色-菜单关联（含无权限键的叶子，如问数） */
    private Set<Long> visibleMenuIds(Long userId) {
        Set<Long> ids = new HashSet<>();
        ids.add(CHAT_MENU_ID);
        List<Long> roleIds = jdbcTemplate.queryForList(
                "SELECT role_id FROM sys_user_role WHERE user_id = ?", Long.class, userId);
        if (!roleIds.isEmpty()) {
            String placeholders = roleIds.stream().map(r -> "?").collect(Collectors.joining(","));
            ids.addAll(jdbcTemplate.queryForList(
                    "SELECT rm.menu_id FROM sys_role_menu rm WHERE rm.role_id IN (" + placeholders + ")",
                    Long.class, roleIds.toArray()));
        }
        return ids;
    }

    /** 目录节点按「有可见子节点」推导保留；visibleIds 为 null 表示全量 */
    private List<MenuNode> build(List<SysMenuEntity> all, Set<Long> visibleIds) {
        Map<Long, List<SysMenuEntity>> byParent = all.stream()
                .collect(Collectors.groupingBy(SysMenuEntity::getParentId));
        return buildChildren(0L, byParent, visibleIds);
    }

    private List<MenuNode> buildChildren(Long parentId, Map<Long, List<SysMenuEntity>> byParent, Set<Long> visibleIds) {
        List<MenuNode> result = new ArrayList<>();
        for (SysMenuEntity entity : byParent.getOrDefault(parentId, List.of())) {
            MenuNode node = toNode(entity);
            node.setChildren(buildChildren(entity.getId(), byParent, visibleIds));
            if (visibleIds == null) {
                result.add(node);
                continue;
            }
            boolean selfVisible = CHAT_MENU_ID == entity.getId() || visibleIds.contains(entity.getId());
            // 叶子：自身可见才保留；目录（不入 sys_role_menu，selfVisible=false 属预期）：有存活子节点才保留
            if (node.getChildren().isEmpty() ? selfVisible : !node.getChildren().isEmpty()) {
                result.add(node);
            }
        }
        return result;
    }

    private MenuNode toNode(SysMenuEntity entity) {
        MenuNode node = new MenuNode();
        node.setId(entity.getId());
        node.setName(entity.getMenuName());
        node.setPath(entity.getMenuPath());
        node.setIcon(entity.getMenuIcon());
        return node;
    }
}
```

- [ ] **Step 2: AuthController 增加 menus 接口**（`AuthController` 注入 `MenuService`，类末尾追加）

```java
    private final MenuService menuService;

    /** 当前用户可见菜单树（前端顶栏/侧边栏动态渲染） */
    @GetMapping("/menus")
    public R<List<MenuService.MenuNode>> menus() {
        Long userId = CurrentUser.require();
        if (authorizationService.isCurrentAdmin()) {
            return R.ok(menuService.fullMenuTree());
        }
        return R.ok(menuService.currentUserMenuTree(userId));
    }
```

同时注入 `AuthorizationService`（admin 判断），import 增加：

```java
import com.iqp.security.AuthorizationService;
import com.iqp.security.MenuService;
import java.util.List;
```

（`@RequiredArgsConstructor` 自动生成构造器，final 字段追加即可）

- [ ] **Step 3: 验证**

Run: `mvn compile`
Expected: BUILD SUCCESS

---

### Task 6: WorkspaceMember 实体与 Mapper

**Files:**
- Create: `iqp-backend/src/main/java/com/iqp/workspace/WorkspaceMemberEntity.java`
- Create: `iqp-backend/src/main/java/com/iqp/workspace/WorkspaceMemberMapper.java`

- [ ] **Step 1: WorkspaceMemberEntity**

```java
package com.iqp.workspace;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("workspace_member")
public class WorkspaceMemberEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long workspaceId;

    private Long userId;

    private LocalDateTime createdAt;
}
```

- [ ] **Step 2: WorkspaceMemberMapper**

```java
package com.iqp.workspace;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface WorkspaceMemberMapper extends BaseMapper<WorkspaceMemberEntity> {
}
```

- [ ] **Step 3: 验证**

Run: `mvn compile`
Expected: BUILD SUCCESS

---

### Task 7: @PreAuthorize 全量替换

**Files（Modify，均已在源文件存在）：**
- `iqp-backend/src/main/java/com/iqp/workspace/WorkspaceController.java:24`
- `iqp-backend/src/main/java/com/iqp/security/PermissionController.java:20`
- `iqp-backend/src/main/java/com/iqp/semantic/TableMetaController.java:28`
- `iqp-backend/src/main/java/com/iqp/datasource/DataSourceController.java`（7 处方法级：96、120、146、166、174、189、222）
- `iqp-backend/src/main/java/com/iqp/nl2sql/SqlExampleController.java:27`
- `iqp-backend/src/main/java/com/iqp/chat/TerminologyController.java:18`
- `iqp-backend/src/main/java/com/iqp/semantic/QueryController.java:32`
- `iqp-backend/src/main/java/com/iqp/semantic/MetricController.java:35`
- `iqp-backend/src/main/java/com/iqp/feedback/FeedbackController.java`（3 处：129、141、183）
- `iqp-backend/src/main/java/com/iqp/chat/ObservabilityController.java`（2 处：61、82）
- `iqp-backend/src/main/java/com/iqp/security/ApiKeyController.java:26`
- `iqp-backend/src/main/java/com/iqp/common/config/SystemConfigController.java:15`
- `iqp-backend/src/main/java/com/iqp/semantic/SemanticModelController.java`（类级新增注解）

- [ ] **Step 1: 类级替换（9 个文件）**

每个文件把：

```java
@PreAuthorize("hasRole('ADMIN')")
```

替换为（对应权限键）：

| 文件 | 新注解 |
|------|--------|
| WorkspaceController | `@PreAuthorize("@authz.hasPermission('system:workspace')")` |
| PermissionController | `@PreAuthorize("@authz.hasPermission('system:permission')")` |
| TableMetaController | `@PreAuthorize("@authz.hasPermission('data:table')")` |
| SqlExampleController | `@PreAuthorize("@authz.hasPermission('data:sqlexample')")` |
| TerminologyController | `@PreAuthorize("@authz.hasPermission('data:terminology')")` |
| QueryController | `@PreAuthorize("@authz.hasPermission('data:metric')")` |
| MetricController | `@PreAuthorize("@authz.hasPermission('data:metric')")` |
| ApiKeyController | `@PreAuthorize("@authz.hasPermission('system:mcp')")` |
| SystemConfigController | `@PreAuthorize("@authz.hasPermission('system:config')")` |

- [ ] **Step 2: 方法级替换（DataSourceController 7 处）**

`DataSourceController` 中 `@PreAuthorize("hasRole('ADMIN')")` 全部（7 处，create/update/delete/importExcel/test/testConnection/sync）替换为：

```java
@PreAuthorize("@authz.hasPermission('data:datasource')")
```

`list()`（约 154 行）保持无注解（登录即可，内部走 visibleDatasourceIds 过滤）。

- [ ] **Step 3: 方法级替换（FeedbackController 3 处）**

listCases（129 行）、annotate（141 行）、deleteCase（183 行）替换为：

```java
@PreAuthorize("@authz.hasPermission('data:eval')")
```

（feedbacks/quick-queries 相关接口不动，已有 ownership 校验）

- [ ] **Step 4: 方法级替换（ObservabilityController 2 处）**

llmLogs（61 行）、queryLogs（82 行）替换为：

```java
@PreAuthorize("@authz.hasPermission('ops:log')")
```

（`/messages/{id}/trace` 不动）

- [ ] **Step 5: SemanticModelController 补类级权限**

`SemanticModelController` 类声明（`public class SemanticModelController` 之上）增加：

```java
@PreAuthorize("@authz.hasPermission('data:model')")
```

import 增加 `org.springframework.security.access.prepost.PreAuthorize`。

- [ ] **Step 6: 验证清零**

Run: `rg "hasRole" iqp-backend/src/main/java`（PowerShell：`rg \"hasRole\" iqp-backend/src/main/java`）
Expected: 无任何匹配（0 处）

Run: `mvn compile`
Expected: BUILD SUCCESS

---

### Task 8: UserAdminController 用户管理

**Files:**
- Create: `iqp-backend/src/main/java/com/iqp/user/UserAdminController.java`

- [ ] **Step 1: 完整实现**

```java
package com.iqp.user;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.security.AdminGuardService;
import com.iqp.security.AuthorizationService;
import com.iqp.user.entity.SysUser;
import com.iqp.user.mapper.SysUserMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 用户管理：admin 创建用户（默认普通角色）、启停、重置密码、分配角色。
 * 防锁死：不能禁用/修改自己，变更后系统恒有启用 ADMIN。
 */
@PreAuthorize("@authz.hasPermission('system:user')")
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
@Validated
public class UserAdminController {

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;
    private final AdminGuardService adminGuardService;
    private final AuthorizationService authorizationService;

    @Data
    public static class UserRow {
        private Long id;
        private String username;
        private String nickname;
        private String email;
        private String department;
        private Integer status;
        private LocalDateTime createdAt;
        private List<String> roles = new ArrayList<>();
    }

    @GetMapping
    public R<Map<String, Object>> list(@RequestParam(required = false) String keyword,
                                       @RequestParam(defaultValue = "1") int page,
                                       @RequestParam(defaultValue = "20") int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 1);
        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(SysUser::getUsername, kw).or().like(SysUser::getNickname, kw));
        }
        Long total = userMapper.selectCount(wrapper);
        wrapper.orderByAsc(SysUser::getId)
                .last("LIMIT " + safeSize + " OFFSET " + ((long) (safePage - 1) * safeSize));
        List<SysUser> users = userMapper.selectList(wrapper);
        List<Long> userIds = users.stream().map(SysUser::getId).toList();
        Map<Long, List<String>> roleMap = new HashMap<>();
        if (!userIds.isEmpty()) {
            String placeholders = String.join(",", java.util.Collections.nCopies(userIds.size(), "?"));
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT ur.user_id, r.role_code FROM sys_user_role ur "
                            + "JOIN sys_role r ON ur.role_id = r.id AND r.deleted = 0 "
                            + "WHERE ur.user_id IN (" + placeholders + ")",
                    userIds.toArray());
            rows.forEach(row -> {
                Long uid = ((Number) row.get("user_id")).longValue();
                roleMap.computeIfAbsent(uid, k -> new ArrayList<>()).add((String) row.get("role_code"));
            });
        }
        List<UserRow> records = users.stream().map(u -> {
            UserRow row = new UserRow();
            row.setId(u.getId());
            row.setUsername(u.getUsername());
            row.setNickname(u.getNickname());
            row.setEmail(u.getEmail());
            row.setDepartment(u.getDepartment());
            row.setStatus(u.getStatus());
            row.setCreatedAt(u.getCreatedAt());
            row.setRoles(roleMap.getOrDefault(u.getId(), new ArrayList<>()));
            return row;
        }).toList();
        return R.ok(Map.of("total", total == null ? 0 : total, "records", records));
    }

    @Data
    public static class CreateUserReq {
        @NotBlank(message = "用户名不能为空")
        @jakarta.validation.constraints.Pattern(regexp = "^[a-zA-Z0-9_]{3,32}$",
                message = "用户名仅允许 3-32 位字母/数字/下划线")
        private String username;

        @NotBlank(message = "初始密码不能为空")
        @Size(min = 6, max = 64, message = "密码长度 6-64 位")
        private String password;

        @NotBlank(message = "昵称不能为空")
        private String nickname;

        private String email;

        private String department;
    }

    @PostMapping
    @Transactional
    public R<SysUser> create(@RequestBody @Valid CreateUserReq req) {
        Long exists = userMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, req.getUsername()));
        if (exists != null && exists > 0) {
            throw new BizException("用户名已存在: " + req.getUsername());
        }
        SysUser user = new SysUser();
        user.setUsername(req.getUsername());
        user.setPassword(passwordEncoder.encode(req.getPassword()));
        user.setNickname(req.getNickname());
        user.setEmail(req.getEmail());
        user.setDepartment(req.getDepartment());
        user.setStatus(1);
        userMapper.insert(user);
        Long userRoleId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_role WHERE role_code = 'USER' AND deleted = 0", Long.class);
        if (userRoleId == null) {
            throw new BizException("预置角色 USER 缺失，请检查数据库迁移");
        }
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                user.getId(), userRoleId);
        authorizationService.evictAll();
        return R.ok(user);
    }

    @Data
    public static class UpdateUserReq {
        @NotBlank(message = "昵称不能为空")
        private String nickname;

        private String email;

        private String department;
    }

    @PutMapping("/{id}")
    @Transactional
    public R<SysUser> update(@PathVariable Long id, @RequestBody @Valid UpdateUserReq req) {
        SysUser user = require(id);
        user.setNickname(req.getNickname());
        user.setEmail(req.getEmail());
        user.setDepartment(req.getDepartment());
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
        return R.ok(user);
    }

    @PutMapping("/{id}/status")
    @Transactional
    public R<Void> updateStatus(@PathVariable Long id, @RequestParam Integer status) {
        if (status == null || (status != 0 && status != 1)) {
            throw new BizException("status 仅支持 0/1");
        }
        Long current = com.iqp.security.CurrentUser.require();
        if (current.equals(id)) {
            throw new BizException("不能禁用自己");
        }
        SysUser user = require(id);
        user.setStatus(status);
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
        adminGuardService.ensureAdminExists();
        authorizationService.evictAll();
        return R.ok();
    }

    @PutMapping("/{id}/password")
    @Transactional
    public R<Void> resetPassword(@PathVariable Long id, @RequestBody @Valid PasswordReq req) {
        SysUser user = require(id);
        user.setPassword(passwordEncoder.encode(req.getPassword()));
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
        return R.ok();
    }

    @Data
    public static class PasswordReq {
        @NotBlank(message = "密码不能为空")
        @Size(min = 6, max = 64, message = "密码长度 6-64 位")
        private String password;
    }

    @PutMapping("/{id}/roles")
    @Transactional
    public R<Void> assignRoles(@PathVariable Long id, @RequestBody @Valid RolesReq req) {
        Long current = com.iqp.security.CurrentUser.require();
        if (current.equals(id)) {
            throw new BizException("不能修改自己的角色");
        }
        require(id);
        if (req.getRoleIds() == null) {
            throw new BizException("roleIds 不能为空");
        }
        for (Long roleId : req.getRoleIds()) {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM sys_role WHERE id = ? AND deleted = 0", Integer.class, roleId);
            if (count == null || count == 0) {
                throw new BizException(404, "角色不存在: " + roleId);
            }
        }
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id = ?", id);
        for (Long roleId : req.getRoleIds()) {
            jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                    id, roleId);
        }
        adminGuardService.ensureAdminExists();
        authorizationService.evictAll();
        return R.ok();
    }

    @Data
    public static class RolesReq {
        private List<Long> roleIds;
    }

    private SysUser require(Long id) {
        SysUser user = userMapper.selectById(id);
        if (user == null) {
            throw new BizException(404, "用户不存在");
        }
        return user;
    }
}
```

- [ ] **Step 2: 验证**

Run: `mvn compile`
Expected: BUILD SUCCESS

---

### Task 9: RoleController 角色管理

**Files:**
- Create: `iqp-backend/src/main/java/com/iqp/security/RoleController.java`

- [ ] **Step 1: 完整实现**

```java
package com.iqp.security;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 角色管理：预置角色（ADMIN/USER/DATA_ENGINEER/OPS）不可删、ADMIN 菜单不可编辑；
 * 自定义角色 role_code 服务端生成（CUSTOM_ 前缀），关联用户或绑定权限时不可删。
 */
@org.springframework.security.access.prepost.PreAuthorize("@authz.hasPermission('system:role')")
@RestController
@RequestMapping("/api/v1/roles")
@RequiredArgsConstructor
@Validated
public class RoleController {

    private static final Set<String> PRESET_ROLES = Set.of("ADMIN", "USER", "DATA_ENGINEER", "OPS");
    private static final String ADMIN_ROLE = "ADMIN";

    private final SysRoleMapper sysRoleMapper;
    private final SysRoleMenuMapper sysRoleMenuMapper;
    private final SysMenuMapper sysMenuMapper;
    private final JdbcTemplate jdbcTemplate;
    private final AuthorizationService authorizationService;
    private final MenuService menuService;

    @Data
    public static class RoleRow {
        private Long id;
        private String roleCode;
        private String roleName;
        private Boolean preset;
        private Long userCount;
    }

    @GetMapping
    public R<List<RoleRow>> list() {
        List<SysRoleEntity> roles = sysRoleMapper.selectList(
                new LambdaQueryWrapper<SysRoleEntity>().orderByAsc(SysRoleEntity::getId));
        Map<Long, Long> userCounts = new HashMap<>();
        jdbcTemplate.queryForList(
                        "SELECT role_id, COUNT(DISTINCT user_id) AS cnt FROM sys_user_role GROUP BY role_id")
                .forEach(row -> userCounts.put(((Number) row.get("role_id")).longValue(),
                        ((Number) row.get("cnt")).longValue()));
        List<RoleRow> result = roles.stream().map(r -> {
            RoleRow row = new RoleRow();
            row.setId(r.getId());
            row.setRoleCode(r.getRoleCode());
            row.setRoleName(r.getRoleName());
            row.setPreset(PRESET_ROLES.contains(r.getRoleCode()));
            row.setUserCount(userCounts.getOrDefault(r.getId(), 0L));
            return row;
        }).toList();
        return R.ok(result);
    }

    @Data
    public static class CreateRoleReq {
        @NotBlank(message = "角色名不能为空")
        @Size(max = 64, message = "角色名最长 64 字符")
        private String roleName;
    }

    @PostMapping
    @Transactional
    public R<SysRoleEntity> create(@RequestBody @Valid CreateRoleReq req) {
        Long exists = sysRoleMapper.selectCount(new LambdaQueryWrapper<SysRoleEntity>()
                .eq(SysRoleEntity::getRoleName, req.getRoleName()));
        if (exists != null && exists > 0) {
            throw new BizException("角色名已存在: " + req.getRoleName());
        }
        SysRoleEntity entity = new SysRoleEntity();
        entity.setRoleCode("CUSTOM_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase());
        entity.setRoleName(req.getRoleName());
        sysRoleMapper.insert(entity);
        return R.ok(entity);
    }

    @PutMapping("/{id}")
    @Transactional
    public R<SysRoleEntity> update(@PathVariable Long id, @RequestBody @Valid CreateRoleReq req) {
        SysRoleEntity entity = require(id);
        if (ADMIN_ROLE.equals(entity.getRoleCode())) {
            throw new BizException("内置角色 ADMIN 不可编辑");
        }
        Long exists = sysRoleMapper.selectCount(new LambdaQueryWrapper<SysRoleEntity>()
                .eq(SysRoleEntity::getRoleName, req.getRoleName())
                .ne(SysRoleEntity::getId, id));
        if (exists != null && exists > 0) {
            throw new BizException("角色名已存在: " + req.getRoleName());
        }
        entity.setRoleName(req.getRoleName());
        sysRoleMapper.updateById(entity);
        return R.ok(entity);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public R<Void> delete(@PathVariable Long id) {
        SysRoleEntity entity = require(id);
        if (PRESET_ROLES.contains(entity.getRoleCode())) {
            throw new BizException("预置角色不可删除: " + entity.getRoleCode());
        }
        Integer bound = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_user_role WHERE role_id = ?", Integer.class, id);
        if (bound != null && bound > 0) {
            throw new BizException("角色已关联用户，请先解除关联");
        }
        Integer permBound = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM row_permission WHERE role_id = ? AND deleted = 0", Integer.class, id);
        Integer permBound2 = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM column_permission WHERE role_id = ? AND deleted = 0", Integer.class, id);
        Integer permBound3 = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM data_permission_binding WHERE role_id = ?", Integer.class, id);
        if ((permBound != null && permBound > 0) || (permBound2 != null && permBound2 > 0)
                || (permBound3 != null && permBound3 > 0)) {
            throw new BizException("角色已被数据权限规则引用，请先清理引用");
        }
        sysRoleMenuMapper.deleteByRoleId(id);
        sysRoleMapper.deleteById(id);
        authorizationService.evictAll();
        return R.ok();
    }

    @GetMapping("/{id}/menus")
    public R<List<Long>> roleMenus(@PathVariable Long id) {
        require(id);
        return R.ok(sysRoleMenuMapper.findMenuIds(id));
    }

    @Data
    public static class RoleMenusReq {
        private List<Long> menuIds;
    }

    /** 覆盖式保存角色菜单勾选（ADMIN 直通全量菜单，不落表） */
    @PutMapping("/{id}/menus")
    @Transactional
    public R<Void> updateRoleMenus(@PathVariable Long id, @RequestBody @Valid RoleMenusReq req) {
        SysRoleEntity entity = require(id);
        if (ADMIN_ROLE.equals(entity.getRoleCode())) {
            throw new BizException("内置角色 ADMIN 恒拥有全部权限，无需配置");
        }
        if (req.getMenuIds() == null) {
            req.setMenuIds(List.of());
        }
        Set<Long> validMenuIds = new HashSet<>(sysMenuMapper.selectList(new LambdaQueryWrapper<>())
                .stream().map(SysMenuEntity::getId).toList());
        for (Long menuId : req.getMenuIds()) {
            if (!validMenuIds.contains(menuId)) {
                throw new BizException(404, "菜单不存在: " + menuId);
            }
        }
        sysRoleMenuMapper.deleteByRoleId(id);
        for (Long menuId : new HashSet<>(req.getMenuIds())) {
            sysRoleMenuMapper.insert(id, menuId);
        }
        authorizationService.evictAll();
        return R.ok();
    }

    /** 全量菜单树（角色编辑的勾选树数据源） */
    @GetMapping("/menu-tree")
    public R<List<MenuService.MenuNode>> menuTree() {
        return R.ok(menuService.fullMenuTree());
    }

    private SysRoleEntity require(Long id) {
        SysRoleEntity entity = sysRoleMapper.selectById(id);
        if (entity == null) {
            throw new BizException(404, "角色不存在");
        }
        return entity;
    }
}
```

- [ ] **Step 2: 验证**

Run: `mvn compile`
Expected: BUILD SUCCESS

---

### Task 10: 工作空间多对多改造（后端）

**Files:**
- Modify: `iqp-backend/src/main/java/com/iqp/user/entity/SysUser.java`（删 workspaceId）
- Modify: `iqp-backend/src/main/java/com/iqp/workspace/WorkspaceController.java`
- Modify: `iqp-backend/src/main/java/com/iqp/security/PermissionService.java`
- Modify: `iqp-backend/src/main/java/com/iqp/security/PermissionController.java`（users-roles SQL）

- [ ] **Step 1: SysUser 删 workspaceId 字段**

删除 `SysUser.java` 中：

```java
    /** 工作空间归属，NULL = 不限 */
    private Long workspaceId;
```

- [ ] **Step 2: WorkspaceController 改造**

删除原 `MemberReq` 类与 `assignMember` 方法（86-107 行），delete 方法追加级联，新增成员三接口。改动后的完整方法集：

```java
    /** 删除工作空间：级联清成员关系；清空数据源归属（数据源回退为全空间共享） */
    @DeleteMapping("/{id}")
    @Transactional
    public R<Void> delete(@PathVariable Long id) {
        require(id);
        workspaceMapper.deleteById(id);
        workspaceMemberMapper.delete(new LambdaQueryWrapper<WorkspaceMemberEntity>()
                .eq(WorkspaceMemberEntity::getWorkspaceId, id));
        jdbcTemplate.update("UPDATE datasource SET workspace_id = NULL WHERE workspace_id = ?", id);
        return R.ok();
    }

    // ==================== 成员管理（多对多：一人可属多空间） ====================

    @Data
    public static class MemberRow {
        private Long userId;
        private String username;
        private String nickname;
        private String department;
    }

    @GetMapping("/{id}/members")
    public R<Map<String, Object>> members(@PathVariable Long id,
                                          @RequestParam(defaultValue = "1") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        require(id);
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 1);
        Long total = workspaceMemberMapper.selectCount(new LambdaQueryWrapper<WorkspaceMemberEntity>()
                .eq(WorkspaceMemberEntity::getWorkspaceId, id));
        LambdaQueryWrapper<WorkspaceMemberEntity> wrapper = new LambdaQueryWrapper<WorkspaceMemberEntity>()
                .eq(WorkspaceMemberEntity::getWorkspaceId, id)
                .orderByAsc(WorkspaceMemberEntity::getId)
                .last("LIMIT " + safeSize + " OFFSET " + ((long) (safePage - 1) * safeSize));
        List<WorkspaceMemberEntity> members = workspaceMemberMapper.selectList(wrapper);
        List<Long> userIds = members.stream().map(WorkspaceMemberEntity::getUserId).toList();
        List<MemberRow> records = new ArrayList<>();
        if (!userIds.isEmpty()) {
            String placeholders = String.join(",", java.util.Collections.nCopies(userIds.size(), "?"));
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT id, username, nickname, department FROM sys_user "
                            + "WHERE id IN (" + placeholders + ") AND deleted = 0 ORDER BY id",
                    userIds.toArray());
            rows.forEach(row -> {
                MemberRow mr = new MemberRow();
                mr.setUserId(((Number) row.get("id")).longValue());
                mr.setUsername((String) row.get("username"));
                mr.setNickname((String) row.get("nickname"));
                mr.setDepartment((String) row.get("department"));
                records.add(mr);
            });
        }
        return R.ok(Map.of("total", total == null ? 0 : total, "records", records));
    }

    @Data
    public static class MemberAddReq {
        @NotNull(message = "userIds 不能为空")
        private List<Long> userIds;
    }

    /** 批量加入成员（已存在与不存在用户自动跳过/报错由 SQL 兜底：不存在的用户在下方校验中拦截） */
    @PostMapping("/{id}/members")
    @Transactional
    public R<Integer> addMembers(@PathVariable Long id, @RequestBody @Valid MemberAddReq req) {
        require(id);
        if (req.getUserIds().isEmpty()) {
            throw new BizException("userIds 不能为空");
        }
        String placeholders = String.join(",", java.util.Collections.nCopies(req.getUserIds().size(), "?"));
        List<Long> validIds = jdbcTemplate.queryForList(
                "SELECT id FROM sys_user WHERE id IN (" + placeholders + ") AND deleted = 0",
                Long.class, req.getUserIds().toArray());
        if (validIds.size() != new HashSet<>(req.getUserIds()).size()) {
            throw new BizException("包含不存在或已删除的用户");
        }
        int added = 0;
        for (Long userId : new HashSet<>(req.getUserIds())) {
            added += workspaceMemberMapper.insertIgnore(id, userId);
        }
        return R.ok(added);
    }

    @DeleteMapping("/{id}/members/{userId}")
    @Transactional
    public R<Void> removeMember(@PathVariable Long id, @PathVariable Long userId) {
        require(id);
        workspaceMemberMapper.delete(new LambdaQueryWrapper<WorkspaceMemberEntity>()
                .eq(WorkspaceMemberEntity::getWorkspaceId, id)
                .eq(WorkspaceMemberEntity::getUserId, userId));
        return R.ok();
    }
```

类头注入与 import 变更：

```java
    private final WorkspaceMapper workspaceMapper;
    private final WorkspaceMemberMapper workspaceMemberMapper;
    private final JdbcTemplate jdbcTemplate;
```

import 增加：

```java
import com.iqp.workspace.WorkspaceMemberEntity;   // 同包可省略，显式列出便于理解（同包则不写）
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
```

（注：`WorkspaceMemberEntity`/`WorkspaceMemberMapper` 与 Controller 同包，无需 import；`ArrayList/HashSet/Map/NotNull` 按需补全——`Map`、`List` 原已 import）

`WorkspaceMemberMapper` 增加幂等插入（Task 6 建的 Mapper 补方法）：

```java
    /** 幂等插入：已存在返回 0，新增返回 1 */
    @Insert("INSERT INTO workspace_member (workspace_id, user_id) VALUES (#{workspaceId}, #{userId}) ON CONFLICT DO NOTHING")
    int insertIgnore(@Param("workspaceId") Long workspaceId, @Param("userId") Long userId);
```

import 补 `org.apache.ibatis.annotations.Insert` 与 `org.apache.ibatis.annotations.Param`。

- [ ] **Step 3: PermissionService.visibleDatasourceIds 适配**

原 100-123 行：

```java
        List<Long> wsList = jdbcTemplate.queryForList(
                "SELECT workspace_id FROM sys_user WHERE id = ? AND deleted = 0", Long.class, userId);
        Long userWorkspaceId = wsList.isEmpty() ? null : wsList.get(0);
        boolean accessControl = appConfigService.getBool(ACCESS_CONTROL_KEY, false);
        if (!accessControl && userWorkspaceId == null) {
            return null;
        }
```

替换为：

```java
        Set<Long> memberWorkspaceIds = new HashSet<>(jdbcTemplate.queryForList(
                "SELECT wm.workspace_id FROM workspace_member wm "
                        + "JOIN sys_user u ON u.id = wm.user_id AND u.deleted = 0 "
                        + "WHERE wm.user_id = ?", Long.class, userId));
        boolean accessControl = appConfigService.getBool(ACCESS_CONTROL_KEY, false);
        if (!accessControl && memberWorkspaceIds.isEmpty()) {
            return null;
        }
```

原 110-114 行：

```java
            if (userWorkspaceId == null
                    || ds.getWorkspaceId() == null
                    || userWorkspaceId.equals(ds.getWorkspaceId())) {
                visible.add(ds.getId());
            }
```

替换为：

```java
            if (memberWorkspaceIds.isEmpty()
                    || ds.getWorkspaceId() == null
                    || memberWorkspaceIds.contains(ds.getWorkspaceId())) {
                visible.add(ds.getId());
            }
```

- [ ] **Step 4: PermissionController.usersAndRoles SQL 去 workspace_id**

原 220 行：

```java
        List<Map<String, Object>> users = jdbcTemplate.queryForList(
                "SELECT id, nickname, username, department, workspace_id FROM sys_user WHERE deleted = 0 ORDER BY id");
```

替换为：

```java
        List<Map<String, Object>> users = jdbcTemplate.queryForList(
                "SELECT id, nickname, username, department FROM sys_user WHERE deleted = 0 ORDER BY id");
```

- [ ] **Step 5: 验证**

Run: `rg "workspace_id" iqp-backend/src/main/java`
Expected: 仅剩 `workspace_member`/`datasource` 相关引用，无 `sys_user` 的 workspace_id 读取

Run: `mvn compile`
Expected: BUILD SUCCESS

---

### Task 11: 前端 API 层 + menuStore

**Files:**
- Modify: `iqp-frontend/src/api/index.js`
- Create: `iqp-frontend/src/store/menu.js`（与现有 `store/user.js` 同目录，单数命名）

- [ ] **Step 1: api/index.js 增删**

在认证区（`me` 之后）追加：

```js
export const getMenus = () => http.get('/auth/menus')
```

在文件末尾追加：

```js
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
```

工作空间成员 API：**暂时保留**原 `assignWorkspaceMember`（WorkspaceTab 在 Task 14 重做前仍引用它，届时删除），本任务只追加新接口：

```js
// 工作空间成员（多对多；旧 assignWorkspaceMember 在 Task 14 WorkspaceTab 重做后删除）
export const listWorkspaceMembers = (id, params) => http.get(`/workspaces/${id}/members`, { params })
export const addWorkspaceMembers = (id, userIds) => http.post(`/workspaces/${id}/members`, { userIds })
export const removeWorkspaceMember = (id, userId) => http.delete(`/workspaces/${id}/members/${userId}`)
```

- [ ] **Step 2: store/menu.js**

```js
import { defineStore } from 'pinia'
import { getMenus } from '@/api'

// 递归查找菜单树中是否存在目标 path
function hasPath(menus, path) {
  return (menus || []).some(
    (m) => m.path === path || hasPath(m.children, path)
  )
}

export const useMenuStore = defineStore('menu', {
  state: () => ({
    menus: [],
    loaded: false
  }),
  getters: {
    topMenus: (s) => s.menus,
    firstPath: (s) => s.menus[0]?.path || '/chat'
  },
  actions: {
    async load(force = false) {
      if (this.loaded && !force) return
      this.menus = await getMenus()
      this.loaded = true
    },
    has(path) {
      return hasPath(this.menus, path)
    },
    clear() {
      this.menus = []
      this.loaded = false
    }
  }
})
```

- [ ] **Step 3: 验证**

Run: `npm run build`
Expected: 构建成功

---

### Task 12: 路由重构 + 文件迁移 + DomainLayout + App/Login 适配

**Files:**
- Modify: `iqp-frontend/src/router/index.js`（整体重写）
- Create: `iqp-frontend/src/layouts/DomainLayout.vue`
- Modify: `iqp-frontend/src/App.vue`
- Modify: `iqp-frontend/src/views/Login.vue`
- Modify: `iqp-frontend/src/api/http.js`
- Move/Delete: 12 个 Tab + FilterTreeEditor（见 Step 1）

- [ ] **Step 1: 文件迁移（PowerShell，工作目录 iqp-frontend/src）**

```powershell
New-Item -ItemType Directory -Force -Path views\data, views\system, views\ops | Out-Null
Move-Item views\admin\DataSourceTab.vue views\data\
Move-Item views\admin\TableTab.vue views\data\
Move-Item views\admin\SemanticModelTab.vue views\data\
Move-Item views\admin\MetricTab.vue views\data\
Move-Item views\admin\TerminologyTab.vue views\data\
Move-Item views\admin\SqlExampleTab.vue views\data\
Move-Item views\admin\EvalTab.vue views\data\
Move-Item views\admin\PermissionTab.vue views\system\
Move-Item views\admin\McpTab.vue views\system\
Move-Item views\admin\ConfigTab.vue views\system\
Move-Item views\admin\LlmLogTab.vue views\ops\
Move-Item views\admin\FilterTreeEditor.vue components\
Move-Item views\admin\WorkspaceTab.vue views\system\
Remove-Item views\admin\Admin.vue
Remove-Item views\admin -Force   # 目录空后删除
```

- [ ] **Step 2: PermissionTab 引用修正**（`views/system/PermissionTab.vue:157`）

```js
import FilterTreeEditor from '@/components/FilterTreeEditor.vue'
```

- [ ] **Step 3: router/index.js 重写**

```js
import { createRouter, createWebHistory } from 'vue-router'
import { useUserStore } from '@/store/user'
import { useMenuStore } from '@/stores/menu'

const routes = [
  { path: '/login', name: 'Login', component: () => import('@/views/Login.vue'), meta: { public: true } },
  {
    path: '/share/:token',
    name: 'Share',
    component: () => import('@/views/ShareView.vue'),
    meta: { public: true }
  },
  { path: '/', redirect: '/chat' },
  { path: '/chat', name: 'Chat', component: () => import('@/views/Chat.vue') },
  {
    path: '/data',
    component: () => import('@/layouts/DomainLayout.vue'),
    children: [
      { path: '', redirect: 'datasource' },
      { path: 'datasource', component: () => import('@/views/data/DataSourceTab.vue') },
      { path: 'table', component: () => import('@/views/data/TableTab.vue') },
      { path: 'model', component: () => import('@/views/data/SemanticModelTab.vue') },
      { path: 'metric', component: () => import('@/views/data/MetricTab.vue') },
      { path: 'terminology', component: () => import('@/views/data/TerminologyTab.vue') },
      { path: 'sql-example', component: () => import('@/views/data/SqlExampleTab.vue') },
      { path: 'eval', component: () => import('@/views/data/EvalTab.vue') }
    ]
  },
  {
    path: '/system',
    component: () => import('@/layouts/DomainLayout.vue'),
    children: [
      { path: '', redirect: 'user' },
      { path: 'user', component: () => import('@/views/system/UserTab.vue') },
      { path: 'role', component: () => import('@/views/system/RoleTab.vue') },
      { path: 'workspace', component: () => import('@/views/system/WorkspaceTab.vue') },
      { path: 'permission', component: () => import('@/views/system/PermissionTab.vue') },
      { path: 'mcp', component: () => import('@/views/system/McpTab.vue') },
      { path: 'config', component: () => import('@/views/system/ConfigTab.vue') }
    ]
  },
  {
    path: '/ops',
    component: () => import('@/layouts/DomainLayout.vue'),
    children: [
      { path: '', redirect: 'log' },
      { path: 'log', component: () => import('@/views/ops/LlmLogTab.vue') }
    ]
  },
  // 兼容旧链接：守卫里按当前用户第一个可见入口重定向
  { path: '/admin', name: 'AdminRedirect', component: () => import('@/views/Chat.vue') }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach(async (to) => {
  const user = useUserStore()
  if (to.meta.public) return true
  if (!user.isLoggedIn) return '/login'
  const menuStore = useMenuStore()
  await menuStore.load()
  if (to.path === '/admin' || to.path === '/') {
    return menuStore.firstPath
  }
  if (!menuStore.has(to.path)) {
    return menuStore.has('/chat') ? '/chat' : false
  }
  return true
})

export default router
```

- [ ] **Step 4: DomainLayout.vue**

```vue
<template>
  <div class="domain-layout">
    <aside class="domain-side">
      <div class="domain-side-title">
        <el-icon v-if="domain?.icon"><component :is="domain.icon" /></el-icon>
        <span>{{ domain?.name }}</span>
      </div>
      <el-menu :default-active="route.path" router class="domain-menu">
        <template v-for="group in domain?.children || []" :key="group.id">
          <el-sub-menu v-if="group.children?.length" :index="String(group.id)">
            <template #title>{{ group.name }}</template>
            <el-menu-item v-for="item in group.children" :key="item.id" :index="item.path">
              <el-icon v-if="item.icon"><component :is="item.icon" /></el-icon>
              <span>{{ item.name }}</span>
            </el-menu-item>
          </el-sub-menu>
          <el-menu-item v-else :index="group.path">
            <el-icon v-if="group.icon"><component :is="group.icon" /></el-icon>
            <span>{{ group.name }}</span>
          </el-menu-item>
        </template>
      </el-menu>
    </aside>
    <section class="domain-main">
      <div class="page-scroll domain-scroll">
        <router-view />
      </div>
    </section>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useMenuStore } from '@/stores/menu'

const route = useRoute()
const menuStore = useMenuStore()

const domain = computed(() => {
  const prefix = '/' + (route.path.split('/')[1] || '')
  return menuStore.menus.find((m) => m.path === prefix)
})
</script>
```

- [ ] **Step 5: styles.css 追加域布局样式**（文件末尾追加）

```css
/* ==========================================================================
   DomainLayout：域左侧边栏 + 主内容区
   ========================================================================== */
.domain-layout {
  display: flex;
  min-height: calc(100vh - 57px);
  align-items: stretch;
}

.domain-side {
  width: 216px;
  flex-shrink: 0;
  border-right: 1px solid var(--color-border);
  background: #fff;
  padding: 16px 0;
}

.domain-side-title {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 20px 12px;
  font-size: 15px;
  font-weight: 600;
  color: var(--color-text);
}

.domain-menu {
  border-right: none;
}

.domain-menu .el-menu-item.is-active {
  background: var(--color-primary-tint);
}

.domain-main {
  flex: 1;
  min-width: 0;
  background: var(--color-slate-mist);
}

.domain-scroll {
  height: calc(100vh - 57px);
  overflow-y: auto;
  padding: 20px 24px;
}
```

（`57px` 为现有 topbar 高度，落码时以 styles.css `.topbar` 实际高度为准）

- [ ] **Step 6: App.vue 顶栏动态渲染**

`<nav class="topnav">` 区块整体替换为：

```vue
      <nav class="topnav">
        <router-link
          v-for="m in menuStore.menus"
          :key="m.id"
          :to="m.path"
          class="topnav-link"
          :class="{ active: activeMenu === m.path }"
        >
          {{ m.name }}
        </router-link>
      </nav>
```

script 部分替换为：

```js
<script setup>
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '@/store/user'
import { useMenuStore } from '@/stores/menu'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const menuStore = useMenuStore()

const activeMenu = computed(() => {
  const prefix = '/' + (route.path.split('/')[1] || '')
  return menuStore.menus.some((m) => m.path === prefix) ? prefix : '/chat'
})

function logout() {
  userStore.clear()
  menuStore.clear()
  router.push('/login')
}
</script>
```

- [ ] **Step 7: Login.vue 登录后清菜单缓存**（`doLogin` 成功分支）

```js
    const data = await login(form.username, form.password)
    userStore.setLogin(data)
    menuStore.clear()
    ElMessage.success('登录成功')
    router.push('/chat')
```

import 增加：`import { useMenuStore } from '@/stores/menu'`，`const menuStore = useMenuStore()`。

- [ ] **Step 8: http.js 401 时清菜单**（`err.response.status === 401` 分支）

```js
    if (err.response && err.response.status === 401) {
      const userStore = useUserStore()
      const menuStore = useMenuStore()
      userStore.clear()
      menuStore.clear()
      window.location.href = '/login'
    }
```

import 增加：`import { useMenuStore } from '@/stores/menu'`。

- [ ] **Step 9: 临时占位（UserTab/RoleTab 下一任务实现，本任务先建空文件保证编译）**

`views/system/UserTab.vue` 与 `views/system/RoleTab.vue` 暂以最小占位创建：

```vue
<template>
  <div>开发中</div>
</template>
```

- [ ] **Step 10: 验证**

Run: `npm run build`
Expected: 构建成功

**执行顺序说明**：Task 11 暂保留 `assignWorkspaceMember` API 定义（迁移后的 WorkspaceTab 仍引用它，保证本任务编译通过）；Task 14 完成 WorkspaceTab 重做后再删除该定义并重新 build 验证。

---

### Task 13: UserTab + RoleTab 页面

**Files:**
- Create: `iqp-frontend/src/views/system/UserTab.vue`
- Create: `iqp-frontend/src/views/system/RoleTab.vue`

- [ ] **Step 1: UserTab.vue**

```vue
<template>
  <div>
    <AdminCard title="用户管理"
      note="创建用户默认为普通用户（仅智能问数）；其他权限由 ADMIN 在「分配角色」中授权。不能禁用/修改自己。">
      <template #actions>
        <el-button type="primary" size="small" @click="openDialog()">＋ 新建用户</el-button>
      </template>
      <el-table :data="list" border>
        <el-table-column prop="id" label="ID" width="64" align="center" />
        <el-table-column prop="username" label="用户名" min-width="110" />
        <el-table-column prop="nickname" label="昵称" min-width="110" />
        <el-table-column label="角色" min-width="150">
          <template #default="{ row }">
            <el-tag v-for="r in row.roles" :key="r" size="small" class="role-tag">{{ r }}</el-tag>
            <span v-if="!row.roles?.length" class="muted">无</span>
          </template>
        </el-table-column>
        <el-table-column prop="department" label="部门" min-width="100" />
        <el-table-column label="状态" width="80" align="center">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'danger'" size="small">
              {{ row.status === 1 ? '启用' : '禁用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createdAt" label="创建时间" width="170" />
        <el-table-column label="操作" width="300" align="center">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openRoles(row)">分配角色</el-button>
            <el-button link type="primary" size="small" @click="openDialog(row)">编辑</el-button>
            <el-button link type="warning" size="small" @click="resetPwd(row)">重置密码</el-button>
            <el-button link :type="row.status === 1 ? 'danger' : 'success'" size="small" @click="toggle(row)">
              {{ row.status === 1 ? '禁用' : '启用' }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager">
        <el-pagination background layout="total, prev, pager, next" :total="total"
          :page-size="size" :current-page="page" @current-change="onPage" />
      </div>
    </AdminCard>

    <FormDialog v-model="dialog" :title="form.id ? '编辑用户' : '新建用户'" width="440px" :loading="saving" @confirm="save">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="80px">
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" :disabled="!!form.id" placeholder="3-32 位字母/数字/下划线" />
        </el-form-item>
        <el-form-item v-if="!form.id" label="初始密码" prop="password">
          <el-input v-model="form.password" type="password" show-password placeholder="6-64 位" />
        </el-form-item>
        <el-form-item label="昵称" prop="nickname"><el-input v-model="form.nickname" /></el-form-item>
        <el-form-item label="邮箱"><el-input v-model="form.email" /></el-form-item>
        <el-form-item label="部门"><el-input v-model="form.department" /></el-form-item>
      </el-form>
    </FormDialog>

    <FormDialog v-model="rolesDialog" title="分配角色" width="440px" :loading="saving" @confirm="saveRoles">
      <el-checkbox-group v-model="selectedRoleIds">
        <div v-for="r in roles" :key="r.id" class="role-line">
          <el-checkbox :value="r.id" :disabled="r.roleCode === 'ADMIN' && !currentRoles.includes('ADMIN')">
            {{ r.roleName }}（{{ r.roleCode }}）
          </el-checkbox>
        </div>
      </el-checkbox-group>
    </FormDialog>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listUsers, createUser, updateUser, updateUserStatus, resetUserPassword, assignUserRoles,
  listRoles
} from '@/api'
import AdminCard from '@/components/AdminCard.vue'
import FormDialog from '@/components/FormDialog.vue'

const list = ref([])
const roles = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const dialog = ref(false)
const rolesDialog = ref(false)
const saving = ref(false)
const formRef = ref(null)
const editingUser = ref(null)
const currentRoles = ref([])
const selectedRoleIds = ref([])

const emptyForm = () => ({
  id: null, username: '', password: '', nickname: '', email: '', department: ''
})
const form = ref(emptyForm())

const rules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { pattern: /^[a-zA-Z0-9_]{3,32}$/, message: '3-32 位字母/数字/下划线', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入初始密码', trigger: 'blur' },
    { min: 6, max: 64, message: '密码长度 6-64 位', trigger: 'blur' }
  ],
  nickname: [{ required: true, message: '请输入昵称', trigger: 'blur' }]
}

async function load() {
  const data = await listUsers({ page: page.value, size: size.value })
  list.value = data.records || []
  total.value = data.total || 0
}

onMounted(async () => {
  await load()
  roles.value = await listRoles()
})

function onPage(p) {
  page.value = p
  load()
}

function openDialog(row) {
  form.value = row
    ? { id: row.id, username: row.username, password: '', nickname: row.nickname, email: row.email, department: row.department }
    : emptyForm()
  dialog.value = true
}

async function save() {
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    if (form.value.id) {
      await updateUser(form.value.id, {
        nickname: form.value.nickname, email: form.value.email, department: form.value.department
      })
    } else {
      await createUser(form.value)
    }
    ElMessage.success('保存成功')
    dialog.value = false
    await load()
  } finally { saving.value = false }
}

function openRoles(row) {
  editingUser.value = row
  currentRoles.value = row.roles || []
  selectedRoleIds.value = roles.value
    .filter((r) => currentRoles.value.includes(r.roleCode))
    .map((r) => r.id)
  rolesDialog.value = true
}

async function saveRoles() {
  saving.value = true
  try {
    await assignUserRoles(editingUser.value.id, selectedRoleIds.value)
    ElMessage.success('角色已更新')
    rolesDialog.value = false
    await load()
  } finally { saving.value = false }
}

async function resetPwd(row) {
  const { value } = await ElMessageBox.prompt(`为「${row.nickname || row.username}」设置新密码：`, '重置密码', {
    inputPattern: /^.{6,64}$/, inputErrorMessage: '密码长度 6-64 位', inputType: 'password'
  })
  await resetUserPassword(row.id, value)
  ElMessage.success('密码已重置')
}

async function toggle(row) {
  await ElMessageBox.confirm(
    `确认${row.status === 1 ? '禁用' : '启用'}用户「${row.nickname || row.username}」？`,
    '提示', { type: 'warning' })
  await updateUserStatus(row.id, row.status === 1 ? 0 : 1)
  ElMessage.success('已更新')
  await load()
}
</script>

<style scoped>
.pager { display: flex; justify-content: flex-end; margin-top: 12px; }
.role-tag { margin-right: 4px; }
.role-line { padding: 4px 0; }
</style>
```

- [ ] **Step 2: RoleTab.vue**

```vue
<template>
  <div>
    <AdminCard title="角色权限"
      note="预置角色不可删除；ADMIN 恒拥有全部权限无需配置；自定义角色通过勾选菜单授权，菜单同时是该模块接口的调用权限。">
      <template #actions>
        <el-button type="primary" size="small" @click="openCreate">＋ 新建角色</el-button>
      </template>
      <el-table :data="list" border>
        <el-table-column prop="id" label="ID" width="64" align="center" />
        <el-table-column prop="roleName" label="角色名" min-width="130" />
        <el-table-column prop="roleCode" label="角色编码" min-width="150" />
        <el-table-column label="类型" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="row.preset ? 'primary' : 'info'" size="small">{{ row.preset ? '预置' : '自定义' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="userCount" label="用户数" width="90" align="center" />
        <el-table-column label="操作" width="250" align="center">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openMenus(row)"
              :disabled="row.roleCode === 'ADMIN'">配置菜单</el-button>
            <el-button link type="primary" size="small" @click="openRename(row)"
              :disabled="row.roleCode === 'ADMIN'">改名</el-button>
            <el-button link type="danger" size="small" @click="remove(row)"
              :disabled="row.preset">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </AdminCard>

    <el-dialog v-model="menuDialog" :title="`配置菜单 → ${current?.roleName || ''}`" width="420px">
      <el-tree ref="treeRef" :data="menuTree" node-key="id" show-checkbox default-expand-all
        :props="{ label: 'name', children: 'children' }" />
      <template #footer>
        <el-button @click="menuDialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveMenus">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listRoles, createRole, updateRole, deleteRole,
  getRoleMenus, updateRoleMenus, getRoleMenuTree
} from '@/api'
import AdminCard from '@/components/AdminCard.vue'

const list = ref([])
const menuTree = ref([])
const menuDialog = ref(false)
const saving = ref(false)
const current = ref(null)
const treeRef = ref(null)

async function load() {
  list.value = await listRoles()
}

onMounted(load)

async function openMenus(row) {
  current.value = row
  if (!menuTree.value.length) {
    menuTree.value = await getRoleMenuTree()
  }
  const checked = await getRoleMenus(row.id)
  menuDialog.value = true
  requestAnimationFrame(() => {
    // 只勾选叶子（目录由 el-tree 父子联动推导）
    const leafIds = collectLeafIds(menuTree.value)
    treeRef.value.setCheckedKeys((checked || []).filter((id) => leafIds.has(id)))
  })
}

function collectLeafIds(nodes) {
  const ids = new Set()
  const walk = (arr) => (arr || []).forEach((n) => {
    if (n.children?.length) walk(n.children)
    else ids.add(n.id)
  })
  walk(nodes)
  return ids
}

async function saveMenus() {
  saving.value = true
  try {
    const checked = treeRef.value.getCheckedKeys()
    const half = treeRef.value.getHalfCheckedKeys()
    await updateRoleMenus(current.value.id, [...checked, ...half])
    ElMessage.success('菜单权限已更新')
    menuDialog.value = false
  } finally { saving.value = false }
}

async function openCreate() {
  const { value } = await ElMessageBox.prompt('输入角色名：', '新建角色', {
    inputPattern: /^.{1,64}$/, inputErrorMessage: '角色名不能为空且最长 64 字符'
  })
  await createRole({ roleName: value })
  ElMessage.success('角色已创建，请继续配置菜单')
  await load()
}

async function openRename(row) {
  const { value } = await ElMessageBox.prompt(`修改「${row.roleName}」的角色名：`, '角色改名', {
    inputValue: row.roleName,
    inputPattern: /^.{1,64}$/, inputErrorMessage: '角色名不能为空且最长 64 字符'
  })
  await updateRole(row.id, { roleName: value })
  ElMessage.success('已更新')
  await load()
}

async function remove(row) {
  await ElMessageBox.confirm(
    `确认删除角色「${row.roleName}」？已关联用户或被数据权限引用时将被拦截。`,
    '提示', { type: 'warning' })
  await deleteRole(row.id)
  ElMessage.success('已删除')
  await load()
}
</script>
```

- [ ] **Step 3: 验证**

Run: `npm run build`
Expected: 构建成功

---

### Task 14: WorkspaceTab 重做 + 收尾验证

**Files:**
- Modify: `iqp-frontend/src/views/system/WorkspaceTab.vue`（成员管理对话框重做）
- Modify: `iqp-frontend/src/api/index.js`（删除 assignWorkspaceMember，Task 11 遗留项）

- [ ] **Step 1: WorkspaceTab 成员管理对话框重做**

模板中 `<el-dialog v-model="memberDialog" ...>` 整块替换为：

```vue
    <el-dialog v-model="memberDialog" :title="`成员管理 → ${current?.name || ''}`" width="640px">
      <div class="member-add-row">
        <el-select v-model="addUserIds" multiple filterable placeholder="选择用户加入本空间（可多选）" style="flex:1">
          <el-option v-for="u in candidates" :key="u.id" :value="u.id"
            :label="`${u.nickname || u.username}（${u.username}）`" />
        </el-select>
        <el-button type="primary" :disabled="!addUserIds.length" @click="addMembers">加入</el-button>
      </div>
      <el-table :data="members" border max-height="360">
        <el-table-column prop="userId" label="ID" width="64" align="center" />
        <el-table-column prop="username" label="用户名" min-width="110" />
        <el-table-column prop="nickname" label="昵称" min-width="110" />
        <el-table-column prop="department" label="部门" min-width="100" />
        <el-table-column label="操作" width="90" align="center">
          <template #default="{ row }">
            <el-button link type="danger" size="small" @click="removeMember(row)">移除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>
```

script 部分整体替换为：

```js
<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listWorkspaces, createWorkspace, updateWorkspace, deleteWorkspace,
  listWorkspaceMembers, addWorkspaceMembers, removeWorkspaceMember, listUsersAndRoles
} from '@/api'
import AdminCard from '@/components/AdminCard.vue'
import FormDialog from '@/components/FormDialog.vue'

const list = ref([])
const users = ref([])
const dialog = ref(false)
const saving = ref(false)
const formRef = ref(null)
const memberDialog = ref(false)
const current = ref(null)
const members = ref([])
const addUserIds = ref([])

const emptyForm = () => ({ id: null, name: '', code: '', description: '' })
const form = ref(emptyForm())

const rules = {
  name: [{ required: true, message: '请输入名称', trigger: 'blur' }],
  code: [
    { required: true, message: '请输入编码', trigger: 'blur' },
    { pattern: /^[a-zA-Z0-9_-]{2,64}$/, message: '编码仅允许字母/数字/中划线/下划线', trigger: 'blur' }
  ]
}

const candidates = computed(() => {
  const memberIds = new Set(members.value.map((m) => m.userId))
  return users.value.filter((u) => !memberIds.has(u.id))
})

async function load() {
  const [ws, ur] = await Promise.all([listWorkspaces(), listUsersAndRoles()])
  list.value = ws
  users.value = ur.users || []
}

onMounted(load)

function openDialog(row) {
  form.value = row ? { ...emptyForm(), ...row } : emptyForm()
  dialog.value = true
}

async function save() {
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    const { id, ...body } = form.value
    if (id) await updateWorkspace(id, body)
    else await createWorkspace(body)
    ElMessage.success('保存成功')
    dialog.value = false
    await load()
  } finally { saving.value = false }
}

async function remove(row) {
  await ElMessageBox.confirm(
    `确认删除工作空间「${row.name}」？成员关系将被清空，数据源回退为全空间共享。`,
    '提示', { type: 'warning' })
  await deleteWorkspace(row.id)
  ElMessage.success('已删除')
  await load()
}

async function openMembers(row) {
  current.value = row
  addUserIds.value = []
  memberDialog.value = true
  await loadMembers()
}

async function loadMembers() {
  const data = await listWorkspaceMembers(current.value.id, { page: 1, size: 100 })
  members.value = data.records || []
}

async function addMembers() {
  const added = await addWorkspaceMembers(current.value.id, addUserIds.value)
  ElMessage.success(`已加入 ${added} 名成员`)
  addUserIds.value = []
  await loadMembers()
  await load()
}

async function removeMember(row) {
  await ElMessageBox.confirm(
    `确认将「${row.nickname || row.username}」移出本空间？`,
    '提示', { type: 'warning' })
  await removeWorkspaceMember(current.value.id, row.userId)
  ElMessage.success('已移除')
  await loadMembers()
  await load()
}
</script>
```

表格中「成员数」列（模板第 13-15 行）删除（成员管理对话框内可见数量；如保留可由成员接口推导，此处简化删除）。样式追加：

```css
.member-add-row { display: flex; gap: 8px; margin-bottom: 12px; }
```

- [ ] **Step 2: api/index.js 删除 assignWorkspaceMember**

删除（Task 11 已加新成员 API，此处删旧）：

```js
export const assignWorkspaceMember = (userId, workspaceId) =>
  http.put(`/workspaces/members/${userId}`, { workspaceId })
```

- [ ] **Step 3: 后端收尾验证**

Run（PowerShell，iqp-backend）:

```powershell
rg "hasRole" src/main/java
rg "sys_user.*workspace_id|workspace_id.*sys_user" src/main/java
```

Expected: 两者均无匹配。

Run: `$env:JAVA_HOME = "E:\Env\Java\jdk-17.0.15"; $env:Path = "$env:JAVA_HOME\bin;" + $env:Path; mvn compile`
Expected: BUILD SUCCESS

- [ ] **Step 4: 前端收尾验证**

Run（PowerShell，iqp-frontend）:

```powershell
rg "assignWorkspaceMember" src          # Expected: 无匹配（旧单字段成员接口已删）
rg "views/admin" src                    # Expected: 无匹配（Admin.vue 与 admin 目录引用已清）
rg "hasRole" ../iqp-backend/src/main/java   # Expected: 无匹配（后端权限注解已全量替换）
```

Run: `npm run build`
Expected: 构建成功

---

## 验收自查清单（对照设计文档第 9 节）

1. `mvn compile` 与 `npm run build` 通过（Task 14 收尾）
2. 权限键与菜单一一对应：V10 中 15 个叶子 permission_key 与 Task 7 替换的注解权限键完全一致
3. ADMIN 直通（AuthorizationService.isCurrentAdmin）+ 缓存 60s + 变更 evictAll（create 用户/改角色/删角色/改菜单勾选/禁用用户 5 个触发点）
4. 防锁死：不能禁用自己（updateStatus）、不能改自己角色（assignRoles）、ensureAdminExists 两处调用
5. workspace_member 存量搬迁 + DROP COLUMN + PermissionService 集合过滤
6. 旧 `/admin` 链接 → firstPath 重定向（守卫）
7. 菜单 1（智能问数）对所有人恒可见（MenuService.CHAT_MENU_ID + V10 USER 角色关联）
8. SemanticModelController 补 `data:model`；QueryController 归位 `data:metric`

## 已知边界（设计文档第 7 节 YAGNI，不做）

菜单 CRUD 界面、按钮级权限、登录验证码、空间内角色层级、多实例缓存一致性、数据权限体系改动（仅空间过滤条件适配）。

> AI生成

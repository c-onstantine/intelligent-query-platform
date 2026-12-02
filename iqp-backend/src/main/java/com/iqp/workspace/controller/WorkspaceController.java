package com.iqp.workspace.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.security.support.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import com.iqp.workspace.entity.WorkspaceEntity;
import com.iqp.workspace.mapper.WorkspaceMapper;
import com.iqp.workspace.entity.WorkspaceMemberEntity;
import com.iqp.workspace.mapper.WorkspaceMemberMapper;
/**
 * 工作空间（多租户最小实现）：
 * workspace 归属叠加在数据源可见性上——用户属于某工作空间时，仅可见共享（workspace_id 为空）与同空间的数据源。
 */
@PreAuthorize("@authz.hasPermission('system:workspace')")
@RestController
@RequestMapping("/api/v1/workspaces")
@RequiredArgsConstructor
@Validated
public class WorkspaceController {

    private final WorkspaceMapper workspaceMapper;
    private final WorkspaceMemberMapper workspaceMemberMapper;
    private final JdbcTemplate jdbcTemplate;

    @GetMapping
    public R<List<WorkspaceEntity>> list() {
        return R.ok(workspaceMapper.selectList(new LambdaQueryWrapper<WorkspaceEntity>()
                .orderByAsc(WorkspaceEntity::getId)));
    }

    @Data
    public static class WorkspaceReq {
        @NotBlank(message = "名称不能为空")
        private String name;

        @NotBlank(message = "编码不能为空")
        private String code;

        private String description;
    }

    @PostMapping
    @Transactional
    public R<WorkspaceEntity> create(@RequestBody @Valid WorkspaceReq req) {
        if (exists(req.getCode().trim(), null)) {
            throw new BizException("工作空间编码已存在: " + req.getCode());
        }
        WorkspaceEntity entity = new WorkspaceEntity();
        apply(entity, req);
        workspaceMapper.insert(entity);
        return R.ok(entity);
    }

    @PutMapping("/{id}")
    @Transactional
    public R<WorkspaceEntity> update(@PathVariable Long id, @RequestBody @Valid WorkspaceReq req) {
        WorkspaceEntity entity = require(id);
        if (exists(req.getCode().trim(), id)) {
            throw new BizException("工作空间编码已存在: " + req.getCode());
        }
        apply(entity, req);
        workspaceMapper.updateById(entity);
        return R.ok(entity);
    }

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
        @Size(max = 500, message = "单次最多添加 500 个成员")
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
        if (CurrentUser.require().equals(userId)) {
            throw new BizException("不能移除自己");
        }
        workspaceMemberMapper.delete(new LambdaQueryWrapper<WorkspaceMemberEntity>()
                .eq(WorkspaceMemberEntity::getWorkspaceId, id)
                .eq(WorkspaceMemberEntity::getUserId, userId));
        return R.ok();
    }

    private void apply(WorkspaceEntity entity, WorkspaceReq req) {
        entity.setName(req.getName().trim());
        entity.setCode(req.getCode().trim());
        entity.setDescription(req.getDescription());
    }

    private boolean exists(String code, Long excludeId) {
        WorkspaceEntity found = workspaceMapper.selectOne(new LambdaQueryWrapper<WorkspaceEntity>()
                .eq(WorkspaceEntity::getCode, code)
                .ne(excludeId != null, WorkspaceEntity::getId, excludeId)
                .last("LIMIT 1"));
        return found != null;
    }

    private WorkspaceEntity require(Long id) {
        WorkspaceEntity entity = workspaceMapper.selectById(id);
        if (entity == null) {
            throw new BizException(404, "工作空间不存在");
        }
        return entity;
    }
}

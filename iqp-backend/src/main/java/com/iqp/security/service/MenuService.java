package com.iqp.security.service;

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

import com.iqp.security.entity.SysMenuEntity;
import com.iqp.security.mapper.SysMenuMapper;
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

package com.iqp.workspace.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.iqp.workspace.entity.WorkspaceMemberEntity;
@Mapper
public interface WorkspaceMemberMapper extends BaseMapper<WorkspaceMemberEntity> {

    /** 幂等插入：已存在返回 0，新增返回 1 */
    @Insert("INSERT INTO workspace_member (workspace_id, user_id) VALUES (#{workspaceId}, #{userId}) ON CONFLICT DO NOTHING")
    int insertIgnore(@Param("workspaceId") Long workspaceId, @Param("userId") Long userId);
}

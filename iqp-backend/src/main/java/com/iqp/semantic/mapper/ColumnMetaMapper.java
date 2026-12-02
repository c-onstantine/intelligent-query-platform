package com.iqp.semantic.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.iqp.semantic.entity.ColumnMetaEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ColumnMetaMapper extends BaseMapper<ColumnMetaEntity> {

    /**
     * 显式逻辑删除：MyBatis-Plus 的 updateById 不会更新 @TableLogic 字段，
     * 需用原生 SQL 强制 SET deleted=1 才能落库。
     */
    @Update("UPDATE column_meta SET deleted = 1 WHERE id = #{id} AND deleted = 0")
    int markDeleted(@Param("id") Long id);

    /**
     * 物理删除某张表下的全部列元数据（含已逻辑删除的），用于清理物理表已消失的孤儿表。
     */
    @Delete("DELETE FROM column_meta WHERE table_meta_id = #{tableMetaId}")
    int deleteByTableMetaId(@Param("tableMetaId") Long tableMetaId);
}

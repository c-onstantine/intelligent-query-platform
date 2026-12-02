package com.iqp.semantic.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.iqp.semantic.entity.TableMetaEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface TableMetaMapper extends BaseMapper<TableMetaEntity> {

    /**
     * 显式逻辑删除：MyBatis-Plus 的 updateById 不会更新 @TableLogic 字段，
     * 需用原生 SQL 强制 SET deleted=1 才能落库。
     */
    @Update("UPDATE table_meta SET deleted = 1 WHERE id = #{id} AND deleted = 0")
    int markDeleted(@Param("id") Long id);

    /**
     * 物理删除表元数据行，用于清理物理表已消失的孤儿表。
     */
    @Delete("DELETE FROM table_meta WHERE id = #{id}")
    int hardDeleteById(@Param("id") Long id);
}

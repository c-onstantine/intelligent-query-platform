package com.iqp.chat.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

import com.iqp.chat.entity.MessageEntity;
@Mapper
public interface MessageMapper extends BaseMapper<MessageEntity> {
}

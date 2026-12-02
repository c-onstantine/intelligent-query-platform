package com.iqp.chat.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.security.support.CurrentUser;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

import com.iqp.chat.entity.ConversationEntity;
import com.iqp.chat.mapper.ConversationMapper;
import com.iqp.chat.entity.LlmCallLogEntity;
import com.iqp.chat.mapper.LlmCallLogMapper;
import com.iqp.chat.entity.MessageEntity;
import com.iqp.chat.mapper.MessageMapper;
import com.iqp.chat.entity.QueryLogEntity;
import com.iqp.chat.mapper.QueryLogMapper;
/**
 * 可观测接口：消息级全链路追踪 + LLM/查询日志检索。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ObservabilityController {

    private final MessageMapper messageMapper;
    private final ConversationMapper conversationMapper;
    private final LlmCallLogMapper llmCallLogMapper;
    private final QueryLogMapper queryLogMapper;

    @Data
    public static class TraceResult {
        private MessageEntity message;
        private List<LlmCallLogEntity> llmCalls;
        private List<QueryLogEntity> queryLogs;
    }

    /** 消息详情：按 traceId 还原本次提问的完整处理链路（LLM 调用时间线 + 查询执行记录） */
    @GetMapping("/messages/{id}/trace")
    public R<TraceResult> messageTrace(@PathVariable Long id) {
        Long userId = CurrentUser.require();
        MessageEntity message = messageMapper.selectById(id);
        if (message == null) {
            throw new BizException(404, "消息不存在");
        }
        ConversationEntity conversation = conversationMapper.selectById(message.getConversationId());
        if (conversation == null || !userId.equals(conversation.getUserId())) {
            throw new BizException(403, "消息不存在或无权限");
        }
        TraceResult result = new TraceResult();
        result.setMessage(message);
        if (message.getTraceId() != null) {
            result.setLlmCalls(llmCallLogMapper.selectList(new LambdaQueryWrapper<LlmCallLogEntity>()
                    .eq(LlmCallLogEntity::getTraceId, message.getTraceId())
                    .orderByAsc(LlmCallLogEntity::getId)));
            result.setQueryLogs(queryLogMapper.selectList(new LambdaQueryWrapper<QueryLogEntity>()
                    .eq(QueryLogEntity::getTraceId, message.getTraceId())
                    .orderByAsc(QueryLogEntity::getId)));
        }
        return R.ok(result);
    }

    @GetMapping("/observability/llm-logs")
    @PreAuthorize("@authz.hasPermission('ops:log')")
    public R<Map<String, Object>> llmLogs(@RequestParam(defaultValue = "1") int page,
                                          @RequestParam(defaultValue = "20") int size,
                                          @RequestParam(required = false) String step,
                                          @RequestParam(required = false) String status,
                                          @RequestParam(required = false) String keyword) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 1);
        // count 先行：不含 ORDER BY/LIMIT，避免 PG 报「ORDER BY 列须出现在 GROUP BY」
        LambdaQueryWrapper<LlmCallLogEntity> wrapper = new LambdaQueryWrapper<LlmCallLogEntity>()
                .eq(step != null && !step.isBlank(), LlmCallLogEntity::getStep, step)
                .eq(status != null && !status.isBlank(), LlmCallLogEntity::getStatus, status)
                .like(keyword != null && !keyword.isBlank(), LlmCallLogEntity::getInputText, keyword);
        Long total = llmCallLogMapper.selectCount(wrapper);
        wrapper.orderByDesc(LlmCallLogEntity::getId)
                .last("LIMIT " + safeSize + " OFFSET " + ((long) (safePage - 1) * safeSize));
        List<LlmCallLogEntity> records = llmCallLogMapper.selectList(wrapper);
        return R.ok(Map.of("total", total == null ? 0 : total, "records", records));
    }

    @GetMapping("/observability/query-logs")
    @PreAuthorize("@authz.hasPermission('ops:log')")
    public R<Map<String, Object>> queryLogs(@RequestParam(defaultValue = "1") int page,
                                            @RequestParam(defaultValue = "20") int size,
                                            @RequestParam(required = false) String channel,
                                            @RequestParam(required = false) String status,
                                            @RequestParam(required = false) String keyword) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 1);
        // count 先行：不含 ORDER BY/LIMIT，避免 PG 报「ORDER BY 列须出现在 GROUP BY」
        LambdaQueryWrapper<QueryLogEntity> wrapper = new LambdaQueryWrapper<QueryLogEntity>()
                .eq(channel != null && !channel.isBlank(), QueryLogEntity::getRouteChannel, channel)
                .eq(status != null && !status.isBlank(), QueryLogEntity::getStatus, status)
                .like(keyword != null && !keyword.isBlank(), QueryLogEntity::getSqlText, keyword);
        Long total = queryLogMapper.selectCount(wrapper);
        wrapper.orderByDesc(QueryLogEntity::getId)
                .last("LIMIT " + safeSize + " OFFSET " + ((long) (safePage - 1) * safeSize));
        List<QueryLogEntity> records = queryLogMapper.selectList(wrapper);
        return R.ok(Map.of("total", total == null ? 0 : total, "records", records));
    }
}

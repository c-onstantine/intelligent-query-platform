package com.iqp.chat.controller;

import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.security.support.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.core.task.TaskExecutor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

import com.iqp.chat.service.ChatService;
import com.iqp.chat.entity.ConversationEntity;
import com.iqp.chat.mapper.ConversationMapper;
import com.iqp.chat.entity.MessageEntity;
@RestController
@RequestMapping("/api/v1/chat")
@RequiredArgsConstructor
@Validated
public class ChatController {

    private final ChatService chatService;
    private final ConversationMapper conversationMapper;

    @jakarta.annotation.Resource(name = "chatStreamExecutor")
    private TaskExecutor chatStreamExecutor;

    @Data
    public static class AskReq {
        @NotBlank(message = "问题不能为空")
        private String question;
        private Long datasourceId;
    }

    @PostMapping("/conversations")
    @Transactional
    public R<ConversationEntity> create(@RequestParam(required = false) Long datasourceId) {
        return R.ok(chatService.createConversation(datasourceId));
    }

    @GetMapping("/conversations")
    public R<List<ConversationEntity>> list() {
        return R.ok(chatService.listConversations());
    }

    @DeleteMapping("/conversations/{id}")
    @Transactional
    public R<Void> delete(@PathVariable Long id) {
        ConversationEntity conversation = conversationMapper.selectById(id);
        if (conversation == null || !CurrentUser.require().equals(conversation.getUserId())) {
            throw new BizException(403, "会话不存在或无权限");
        }
        conversationMapper.deleteById(id);
        return R.ok();
    }

    @Data
    public static class RenameReq {
        @NotBlank(message = "标题不能为空")
        private String title;
    }

    @PutMapping("/conversations/{id}/title")
    @Transactional
    public R<ConversationEntity> rename(@PathVariable Long id, @RequestBody @Valid RenameReq req) {
        return R.ok(chatService.renameConversation(id, req.getTitle()));
    }

    @Data
    public static class BatchDeleteReq {
        private List<Long> ids;
    }

    @DeleteMapping("/conversations/batch")
    @Transactional
    public R<Integer> batchDelete(@RequestBody BatchDeleteReq req) {
        return R.ok(chatService.deleteConversations(req.getIds()));
    }

    @PostMapping("/conversations/{id}/messages")
    public R<ChatService.AskResult> ask(@PathVariable Long id, @RequestBody @Valid AskReq req) {
        if (req.getQuestion() == null || req.getQuestion().isBlank()) {
            throw new BizException("问题不能为空");
        }
        return R.ok(chatService.ask(id, req.getDatasourceId(), req.getQuestion()));
    }

    @PostMapping("/conversations/{id}/messages/stream")
    public SseEmitter askStream(@PathVariable Long id, @RequestBody @Valid AskReq req) {
        if (req.getQuestion() == null || req.getQuestion().isBlank()) {
            throw new BizException("问题不能为空");
        }
        SseEmitter emitter = new SseEmitter(180000L);
        SecurityContext securityContext = SecurityContextHolder.getContext();
        Long userId = CurrentUser.require();
        try {
            chatStreamExecutor.execute(() -> {
                SecurityContextHolder.setContext(securityContext);
                CurrentUser.set(userId);
                try {
                    chatService.askStream(id, req.getDatasourceId(), req.getQuestion(), emitter);
                } catch (Throwable t) {
                    try {
                        emitter.send(SseEmitter.event().name("error")
                                .data(String.valueOf(t.getMessage()).replaceAll("[\\r\\n]+", " ")));
                    } catch (Exception ignored) {
                    }
                    try {
                        emitter.complete();
                    } catch (Exception ignored) {
                    }
                } finally {
                    CurrentUser.clear();
                    SecurityContextHolder.clearContext();
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            try {
                emitter.send(SseEmitter.event().name("error").data("系统繁忙，请稍后重试"));
            } catch (Exception ignored) {
            }
            emitter.complete();
        }
        return emitter;
    }

    @PostMapping("/ask")
    public R<ChatService.AskResult> askNew(@RequestBody @Valid AskReq req) {
        return R.ok(chatService.ask(null, req.getDatasourceId(), req.getQuestion()));
    }

    @GetMapping("/conversations/{id}/messages")
    public R<List<MessageEntity>> messages(@PathVariable Long id) {
        return R.ok(chatService.listMessages(id));
    }

    @GetMapping("/conversations/{id}/messages/{messageId}")
    public R<Map<String, Object>> messageDetail(@PathVariable Long id, @PathVariable Long messageId) {
        List<MessageEntity> messages = chatService.listMessages(id);
        return R.ok(Map.of("message", messages.stream()
                .filter(m -> m.getId().equals(messageId))
                .findFirst()
                .orElseThrow(() -> new BizException(404, "消息不存在"))));
    }
}

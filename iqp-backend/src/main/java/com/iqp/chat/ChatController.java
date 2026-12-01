package com.iqp.chat;

import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/chat")
@RequiredArgsConstructor
@Validated
public class ChatController {

    private final ChatService chatService;
    private final ConversationMapper conversationMapper;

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
        SseEmitter emitter = new SseEmitter(120000L);
        chatService.askStream(id, req.getDatasourceId(), req.getQuestion(), emitter);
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

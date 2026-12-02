package com.iqp.feedback.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.chat.entity.ConversationEntity;
import com.iqp.chat.mapper.ConversationMapper;
import com.iqp.chat.service.EmbeddingService;
import com.iqp.chat.support.EmbedRefType;
import com.iqp.chat.entity.MessageEntity;
import com.iqp.chat.mapper.MessageMapper;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.security.support.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import com.iqp.feedback.entity.EvaluationCaseEntity;
import com.iqp.feedback.mapper.EvaluationCaseMapper;
import com.iqp.feedback.entity.EvaluationRunEntity;
import com.iqp.feedback.service.EvaluationRunService;
import com.iqp.feedback.entity.FeedbackEntity;
import com.iqp.feedback.mapper.FeedbackMapper;
import com.iqp.feedback.entity.QuickQueryEntity;
import com.iqp.feedback.mapper.QuickQueryMapper;
@Slf4j
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Validated
public class FeedbackController {

    private final FeedbackMapper feedbackMapper;
    private final QuickQueryMapper quickQueryMapper;
    private final EvaluationCaseMapper evaluationCaseMapper;
    private final EvaluationRunService evaluationRunService;
    private final MessageMapper messageMapper;
    private final ConversationMapper conversationMapper;
    private final EmbeddingService embeddingService;

    @Data
    public static class FeedbackReq {
        @NotNull(message = "消息不能为空")
        private Long messageId;
        @NotNull(message = "评分不能为空")
        private Integer rating;
        private String reason;
        private String comment;
    }

    @PostMapping("/feedbacks")
    @Transactional
    public R<Void> feedback(@RequestBody @Valid FeedbackReq req) {
        if (req.getRating() != 1 && req.getRating() != -1) {
            throw new BizException("rating 仅允许 1/-1");
        }
        if (req.getRating() == -1 && (req.getReason() == null || req.getReason().isBlank())) {
            throw new BizException("点踩必须选择原因");
        }
        MessageEntity message = messageMapper.selectById(req.getMessageId());
        if (message == null) {
            throw new BizException(404, "消息不存在");
        }
        ConversationEntity conversation = conversationMapper.selectById(message.getConversationId());
        if (conversation == null || !CurrentUser.require().equals(conversation.getUserId())) {
            throw new BizException(403, "消息不存在或无权限");
        }
        FeedbackEntity entity = new FeedbackEntity();
        entity.setMessageId(req.getMessageId());
        entity.setUserId(CurrentUser.require());
        entity.setRating(req.getRating());
        entity.setReason(req.getReason());
        entity.setComment(req.getComment());
        feedbackMapper.insert(entity);
        if (req.getRating() == -1) {
            createBadCase(req, message, conversation);
        }
        return R.ok();
    }

    /** 点踩自动沉淀 bad case（回填问题与数据源，便于后续标注为 GOLDEN few-shot） */
    private void createBadCase(FeedbackReq req, MessageEntity message, ConversationEntity conversation) {
        EvaluationCaseEntity badCase = new EvaluationCaseEntity();
        badCase.setSourceMessageId(req.getMessageId());
        badCase.setStatus("PENDING");
        badCase.setCaseType("BAD_CASE");
        badCase.setQuestion(message.getQuestion());
        badCase.setActualSql(message.getSqlText());
        badCase.setDatasourceId(conversation.getDatasourceId());
        evaluationCaseMapper.insert(badCase);
    }

    @Data
    public static class QuickQueryReq {
        @NotBlank(message = "问题不能为空")
        private String question;
        private Long conversationId;
    }

    @PostMapping("/quick-queries")
    @Transactional
    public R<Long> addQuickQuery(@RequestBody @Valid QuickQueryReq req) {
        QuickQueryEntity entity = new QuickQueryEntity();
        entity.setUserId(CurrentUser.require());
        entity.setConversationId(req.getConversationId());
        entity.setQuestion(req.getQuestion());
        quickQueryMapper.insert(entity);
        return R.ok(entity.getId());
    }

    @GetMapping("/quick-queries")
    public R<List<QuickQueryEntity>> listQuickQueries() {
        return R.ok(quickQueryMapper.selectList(new LambdaQueryWrapper<QuickQueryEntity>()
                .eq(QuickQueryEntity::getUserId, CurrentUser.require())
                .orderByDesc(QuickQueryEntity::getId)
                .last("LIMIT 50")));
    }

    @DeleteMapping("/quick-queries/{id}")
    @Transactional
    public R<Void> deleteQuickQuery(@PathVariable Long id) {
        QuickQueryEntity entity = quickQueryMapper.selectById(id);
        if (entity == null || !CurrentUser.require().equals(entity.getUserId())) {
            throw new BizException(404, "常用查询不存在");
        }
        quickQueryMapper.deleteById(id);
        return R.ok();
    }

    @GetMapping("/evaluations/cases")
    @PreAuthorize("@authz.hasPermission('data:eval')")
    public R<List<EvaluationCaseEntity>> listCases(@RequestParam(required = false) String caseType,
                                                   @RequestParam(required = false) String status) {
        return R.ok(evaluationCaseMapper.selectList(new LambdaQueryWrapper<EvaluationCaseEntity>()
                .eq(caseType != null, EvaluationCaseEntity::getCaseType, caseType)
                .eq(status != null, EvaluationCaseEntity::getStatus, status)
                .orderByDesc(EvaluationCaseEntity::getId)
                .last("LIMIT 200")));
    }

    @PutMapping("/evaluations/cases/{id}")
    @Transactional
    @PreAuthorize("@authz.hasPermission('data:eval')")
    public R<Void> annotate(@PathVariable Long id, @RequestBody @Valid AnnotationReq req) {
        EvaluationCaseEntity badCase = evaluationCaseMapper.selectById(id);
        if (badCase == null) {
            throw new BizException(404, "评测案例不存在");
        }
        String caseType = req.getCaseType() == null || req.getCaseType().isBlank()
                ? badCase.getCaseType() : req.getCaseType();
        if (!"GOLDEN".equals(caseType) && !"BAD_CASE".equals(caseType)) {
            throw new BizException("caseType 仅支持 GOLDEN/BAD_CASE");
        }
        if (req.getExpectedSql() != null && !req.getExpectedSql().isBlank()) {
            badCase.setExpectedSql(req.getExpectedSql());
        }
        badCase.setCaseType(caseType);
        badCase.setStatus("ANNOTATED");
        badCase.setAnnotatedBy(CurrentUser.require());
        evaluationCaseMapper.updateById(badCase);
        // GOLDEN（有标准 SQL + 问题 + 数据源）→ 向量化，NL2SQL few-shot 素材；否则清理
        if ("GOLDEN".equals(caseType)) {
            if (badCase.getExpectedSql() == null || badCase.getExpectedSql().isBlank()) {
                throw new BizException("GOLDEN 案例必须填写标准 SQL");
            }
            if (badCase.getQuestion() == null || badCase.getQuestion().isBlank()) {
                throw new BizException("GOLDEN 案例缺少问题，无法沉淀为 few-shot");
            }
            if (badCase.getDatasourceId() == null) {
                throw new BizException("GOLDEN 案例缺少数据源，无法沉淀为 few-shot");
            }
            try {
                embeddingService.upsert(EmbedRefType.EVAL.name(), badCase.getId(), badCase.getDatasourceId(), badCase.getQuestion());
            } catch (Exception e) {
                log.warn("GOLDEN 案例向量化失败（不阻断标注）: id={}, error={}", id, e.getMessage());
            }
        } else {
            embeddingService.delete(EmbedRefType.EVAL.name(), id);
        }
        return R.ok();
    }

    @DeleteMapping("/evaluations/cases/{id}")
    @Transactional
    @PreAuthorize("@authz.hasPermission('data:eval')")
    public R<Void> deleteCase(@PathVariable Long id) {
        evaluationCaseMapper.deleteById(id);
        embeddingService.delete(EmbedRefType.EVAL.name(), id);
        return R.ok();
    }

    @PostMapping("/evaluations/run")
    @Transactional
    @PreAuthorize("@authz.hasPermission('data:eval')")
    public R<EvaluationRunEntity> runEvaluation() {
        return R.ok(evaluationRunService.run());
    }

    @GetMapping("/evaluations/runs/{id}")
    @PreAuthorize("@authz.hasPermission('data:eval')")
    public R<EvaluationRunEntity> getRun(@PathVariable Long id) {
        return R.ok(evaluationRunService.getRun(id));
    }

    @Data
    public static class AnnotationReq {
        private String expectedSql;
        /** GOLDEN（few-shot 素材）/ BAD_CASE */
        private String caseType;
    }
}

package com.iqp.share.controller;

import com.iqp.chat.entity.ConversationEntity;
import com.iqp.chat.entity.MessageEntity;
import com.iqp.chat.mapper.ConversationMapper;
import com.iqp.chat.mapper.MessageMapper;
import com.iqp.chat.support.TraceContext;
import com.iqp.common.api.R;
import com.iqp.common.config.IqpProperties;
import com.iqp.common.exception.BizException;
import com.iqp.security.support.CurrentUser;
import com.iqp.security.service.SecurityQueryExecutor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.iqp.nl2sql.service.TargetQueryExecutor;
import com.iqp.security.service.PermissionService;
import com.iqp.share.service.ChartImageRenderer;
import com.iqp.share.entity.ShareLinkEntity;
import com.iqp.share.mapper.ShareLinkMapper;
/**
 * 图表分享与出图（免登录只读分享页）：
 * 创建 token → 读取时以创建人身份经 SecurityQueryExecutor 重跑消息 SQL（权限快照）→ view_count 自增。
 * 导出 PNG：前端 ECharts getDataURL + 标题/时间水印 → 落盘 {iqp.export-dir} → /images/** 外链。
 */
@Slf4j
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Validated
public class ShareController {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int TOKEN_BYTES = 16;
    private static final int MAX_IMAGE_BYTES = 8 * 1024 * 1024;

    private final ShareLinkMapper shareLinkMapper;
    private final MessageMapper messageMapper;
    private final ConversationMapper conversationMapper;
    private final SecurityQueryExecutor securityQueryExecutor;
    private final com.iqp.security.service.PermissionService permissionService;
    private final ChartImageRenderer chartImageRenderer;
    private final ObjectMapper objectMapper;
    private final IqpProperties properties;

    @Data
    public static class CreateShareReq {
        @NotNull(message = "消息不能为空")
        private Long messageId;

        /** NULL = 永久 */
        private Integer expireDays;
    }

    /** 创建分享链接（登录态） */
    @PostMapping("/share")
    @Transactional
    public R<Map<String, Object>> create(@RequestBody @Valid CreateShareReq req) {
        Long userId = CurrentUser.require();
        MessageEntity message = requireOwnedMessage(req.getMessageId());
        byte[] random = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(random);
        ShareLinkEntity link = new ShareLinkEntity();
        link.setToken(HexFormat.of().formatHex(random));
        link.setMessageId(req.getMessageId());
        link.setUserId(userId);
        if (req.getExpireDays() != null && req.getExpireDays() > 0) {
            link.setExpiresAt(LocalDateTime.now().plusDays(req.getExpireDays()));
        }
        link.setViewCount(0L);
        shareLinkMapper.insert(link);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("token", link.getToken());
        out.put("url", "/share/" + link.getToken());
        out.put("expiresAt", link.getExpiresAt());
        return R.ok(out);
    }

    /** 免登录读取分享（permitAll）：以创建人身份重跑消息 SQL（权限快照），不返回 SQL 明文 */
    @GetMapping("/share/{token}")
    public R<Map<String, Object>> read(@PathVariable String token) {
        ShareLinkEntity link = requireValidLink(token);
        MessageEntity message = messageMapper.selectById(link.getMessageId());
        if (message == null || message.getSqlText() == null || message.getSqlText().isBlank()) {
            throw new BizException(404, "分享内容不存在");
        }
        if (!creatorStillAuthorized(link, message)) {
            throw new BizException(403, "分享已失效：创建人数据源权限已变更");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("question", message.getQuestion());
        out.put("summary", message.getSummary());
        out.put("chartConfig", parse(message.getChartConfig()));
        out.put("resultColumns", parse(message.getResultColumns()));
        out.put("rowCount", message.getRowCount());
        out.put("createdAt", message.getCreatedAt());
        out.put("executedAt", LocalDateTime.now());
        out.put("viewCount", (link.getViewCount() == null ? 0 : link.getViewCount()) + 1);

        try {
            CurrentUser.set(link.getUserId());
            TraceContext ctx = TraceContext.builder()
                    .traceId("share-" + link.getToken())
                    .userId(link.getUserId())
                    .build();
            List<Object> params = parseParams(message.getSqlParams());
            com.iqp.nl2sql.service.TargetQueryExecutor.QueryResult executed =
                    securityQueryExecutor.execute(ctx, message.getDatasourceId(),
                            message.getRouteChannel(), message.getSqlText(), params);
            out.put("resultRows", executed.getRows());
        } catch (BizException e) {
            out.put("error", "数据刷新失败: " + e.getMessage());
        } catch (RuntimeException e) {
            log.warn("分享重跑失败: token={}, error={}", token, e.getMessage(), e);
            out.put("error", "数据刷新失败，请稍后重试");
        } finally {
            CurrentUser.clear();
        }

        link.setViewCount((link.getViewCount() == null ? 0L : link.getViewCount()) + 1);
        shareLinkMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ShareLinkEntity>()
                .eq(ShareLinkEntity::getId, link.getId())
                .setSql("view_count = view_count + 1"));
        return R.ok(out);
    }

    /** 删除分享（仅创建人） */
    @DeleteMapping("/share/{id}")
    @Transactional
    public R<Void> delete(@PathVariable Long id) {
        ShareLinkEntity link = shareLinkMapper.selectById(id);
        if (link == null) {
            throw new BizException(404, "分享不存在");
        }
        Long userId = CurrentUser.require();
        if (!link.getUserId().equals(userId)) {
            throw new BizException(403, "只能删除自己创建的分享");
        }
        shareLinkMapper.deleteById(id);
        return R.ok();
    }

    /** 服务端出图（免登录）：按消息存盘的 chart_config 渲染 PNG，用于 og:image 与免浏览器导出 */
    @GetMapping(value = "/share/{token}/image", produces = org.springframework.http.MediaType.IMAGE_PNG_VALUE)
    public byte[] shareImage(@PathVariable String token) {
        ShareLinkEntity link = requireValidLink(token);
        MessageEntity message = messageMapper.selectById(link.getMessageId());
        if (message == null || message.getChartConfig() == null || message.getChartConfig().isBlank()) {
            throw new BizException(404, "分享内容不存在");
        }
        if (!creatorStillAuthorized(link, message)) {
            throw new BizException(403, "分享已失效：创建人数据源权限已变更");
        }
        Object chart = parse(message.getChartConfig());
        if (!(chart instanceof Map<?, ?> chartMap)) {
            throw new BizException(404, "分享内容不存在");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> chartConfig = (Map<String, Object>) chartMap;
        return chartImageRenderer.render(chartConfig);
    }

    /** 分享链接有效性（存在 + 未过期） */
    private ShareLinkEntity requireValidLink(String token) {
        ShareLinkEntity link = shareLinkMapper.selectOne(new com.baomidou.mybatisplus.core.conditions.query
                .LambdaQueryWrapper<ShareLinkEntity>().eq(ShareLinkEntity::getToken, token).last("LIMIT 1"));
        if (link == null) {
            throw new BizException(404, "分享不存在或已删除");
        }
        if (link.getExpiresAt() != null && link.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new BizException(410, "分享链接已过期");
        }
        return link;
    }

    /** 创建人当前对该数据源是否仍有可见权限（访问控制开启且被收回 → 分享失效） */
    private boolean creatorStillAuthorized(ShareLinkEntity link, MessageEntity message) {
        if (message.getDatasourceId() == null) {
            return true;
        }
        java.util.Set<Long> visible = permissionService.visibleDatasourceIds(link.getUserId());
        return visible == null || visible.contains(message.getDatasourceId());
    }

    /** 图表导出 PNG：前端 dataURL 落盘，返回外链 URL */
    @PostMapping("/messages/{id}/image")
    public R<Map<String, Object>> exportImage(@PathVariable Long id, @RequestBody Map<String, String> body) {
        requireOwnedMessage(id);
        String dataUrl = body.get("image");
        if (dataUrl == null || dataUrl.isBlank()) {
            throw new BizException("缺少 image 数据");
        }
        int comma = dataUrl.indexOf(',');
        String meta = comma > 0 ? dataUrl.substring(0, comma) : "";
        String base64 = comma > 0 ? dataUrl.substring(comma + 1) : dataUrl;
        if (!meta.contains("image/png") || base64.isBlank()) {
            throw new BizException("仅支持 PNG 图片");
        }
        byte[] bytes;
        try {
            bytes = java.util.Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new BizException("图片数据非法");
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            throw new BizException("图片过大，最大支持 8MB");
        }
        if (!isPng(bytes)) {
            throw new BizException("仅支持 PNG 图片");
        }
        String fileName = "chart-" + UUID.randomUUID().toString().replace("-", "") + ".png";
        try {
            Path dir = Paths.get(properties.getExportDir()).toAbsolutePath().normalize();
            Files.createDirectories(dir);
            Files.write(dir.resolve(fileName), bytes);
        } catch (IOException e) {
            throw new BizException("图片保存失败: " + e.getMessage());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", "/images/" + fileName);
        return R.ok(out);
    }

    private MessageEntity requireOwnedMessage(Long messageId) {
        MessageEntity message = messageMapper.selectById(messageId);
        if (message == null) {
            throw new BizException(404, "消息不存在");
        }
        Long userId = CurrentUser.require();
        ConversationEntity conversation = conversationMapper.selectById(message.getConversationId());
        if (conversation == null || !userId.equals(conversation.getUserId())) {
            throw new BizException(403, "消息不存在或无权限");
        }
        return message;
    }

    private static boolean isPng(byte[] bytes) {
        return bytes.length >= 8
                && (bytes[0] & 0xff) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G'
                && (bytes[4] & 0xff) == 0x0d && (bytes[5] & 0xff) == 0x0a
                && (bytes[6] & 0xff) == 0x1a && (bytes[7] & 0xff) == 0x0a;
    }

    private List<Object> parseParams(String sqlParams) {
        if (sqlParams == null || sqlParams.isBlank()) {
            return new ArrayList<>();
        }
        try {
            List<Object> params = new ArrayList<>();
            for (JsonNode node : objectMapper.readTree(sqlParams)) {
                if (node.isTextual() && node.asText().matches("\\d{4}-\\d{2}-\\d{2}")) {
                    params.add(java.sql.Date.valueOf(node.asText()));
                } else if (node.isTextual()
                        && node.asText().matches("\\d{4}-\\d{2}-\\d{2}[ T]\\d{2}:\\d{2}:\\d{2}.*")) {
                    params.add(java.sql.Timestamp.valueOf(node.asText().replace('T', ' ')));
                } else {
                    params.add(objectMapper.convertValue(node, Object.class));
                }
            }
            return params;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private Object parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, Object.class);
        } catch (Exception e) {
            return null;
        }
    }
}

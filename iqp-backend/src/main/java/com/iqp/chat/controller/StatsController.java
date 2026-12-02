package com.iqp.chat.controller;

import com.iqp.common.api.R;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 运营看板：赞踩比 / 查询量趋势 / 通道分布 / 数据源分布（基于 query_log + feedback）。
 */
@RestController
@RequestMapping("/api/v1/stats")
@RequiredArgsConstructor
public class StatsController {

    private final JdbcTemplate jdbcTemplate;

    @GetMapping("/dashboard")
    @PreAuthorize("@authz.hasPermission('ops:dashboard')")
    public R<Map<String, Object>> dashboard(@RequestParam(defaultValue = "7") int days) {
        int safeDays = Math.min(Math.max(days, 1), 90);
        LocalDate since = LocalDate.now().minusDays(safeDays);
        Map<String, Object> data = new HashMap<>();

        // 总览
        Long totalQueries = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM query_log WHERE created_at >= ?", Long.class, since.atStartOfDay());
        Long totalLikes = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM feedback WHERE rating = 1 AND created_at >= ?", Long.class, since.atStartOfDay());
        Long totalDislikes = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM feedback WHERE rating = -1 AND created_at >= ?", Long.class, since.atStartOfDay());
        Long avgElapsed = jdbcTemplate.queryForObject(
                "SELECT COALESCE(AVG(elapsed_ms), 0) FROM query_log WHERE created_at >= ? AND elapsed_ms IS NOT NULL",
                Long.class, since.atStartOfDay());
        data.put("totalQueries", totalQueries == null ? 0 : totalQueries);
        data.put("totalLikes", totalLikes == null ? 0 : totalLikes);
        data.put("totalDislikes", totalDislikes == null ? 0 : totalDislikes);
        data.put("likeRatio", calcRatio(totalLikes, totalDislikes));
        data.put("avgElapsedMs", avgElapsed == null ? 0 : avgElapsed);

        // 按天趋势
        List<Map<String, Object>> daily = jdbcTemplate.queryForList(
                "SELECT DATE(created_at) AS day, COUNT(*) AS cnt FROM query_log "
                        + "WHERE created_at >= ? GROUP BY 1 ORDER BY 1", since.atStartOfDay());
        data.put("dailyTrend", daily);

        // 按通道分布
        List<Map<String, Object>> channels = jdbcTemplate.queryForList(
                "SELECT COALESCE(route_channel, 'UNKNOWN') AS channel, COUNT(*) AS cnt "
                        + "FROM query_log WHERE created_at >= ? GROUP BY 1 ORDER BY cnt DESC",
                since.atStartOfDay());
        data.put("channelDist", channels);

        // 按数据源分布
        List<Map<String, Object>> datasources = jdbcTemplate.queryForList(
                "SELECT COALESCE(datasource_id, 0) AS datasourceId, COUNT(*) AS cnt "
                        + "FROM query_log WHERE created_at >= ? GROUP BY 1 ORDER BY cnt DESC LIMIT 20",
                since.atStartOfDay());
        data.put("datasourceDist", datasources);

        return R.ok(data);
    }

    private double calcRatio(Long likes, Long dislikes) {
        long total = (likes == null ? 0 : likes) + (dislikes == null ? 0 : dislikes);
        if (total == 0) {
            return 0.0;
        }
        return round((likes == null ? 0 : likes) * 100.0 / total);
    }

    private double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}

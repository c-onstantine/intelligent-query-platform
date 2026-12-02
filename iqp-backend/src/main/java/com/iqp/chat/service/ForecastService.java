package com.iqp.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.service.AppConfigService;
import com.iqp.common.exception.BizException;
import com.iqp.semantic.entity.MetricEntity;
import com.iqp.semantic.service.MetricQueryEngine;
import com.iqp.semantic.entity.SemanticModelEntity;
import com.iqp.semantic.mapper.MetricMapper;
import com.iqp.semantic.mapper.SemanticModelMapper;
import com.iqp.security.service.SecurityQueryExecutor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.iqp.chat.support.TraceContext;
import com.iqp.nl2sql.service.TargetQueryExecutor;
/**
 * 数据预测：代码算数（最小二乘线性回归 + 近期残差修正），LLM 只解读。
 * 预测点 = trend(t) + bias；区间 [pred - 1.28σ, pred + 1.28σ]（80% 置信）。
 * 查询走 MetricQueryEngine + SecurityQueryExecutor（权限/日志与常规查询一致）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ForecastService {

    private static final int MIN_POINTS = 14;
    private static final double Z_80 = 1.28;
    private static final int RECENT_WINDOW = 7;
    private static final int MAX_HORIZON_DAYS = 90;

    private final MetricMapper metricMapper;
    private final SemanticModelMapper modelMapper;
    private final MetricQueryEngine metricQueryEngine;
    private final SecurityQueryExecutor securityQueryExecutor;
    private final AppConfigService appConfigService;

    public Map<String, Object> forecast(TraceContext ctx, Long datasourceId, String metricName, int horizonDays) {
        int horizon = Math.max(1, Math.min(horizonDays, MAX_HORIZON_DAYS));
        MetricEntity metric = metricMapper.selectOne(new LambdaQueryWrapper<MetricEntity>()
                .eq(MetricEntity::getName, metricName).last("LIMIT 1"));
        if (metric == null || metric.getEnabled() == null || metric.getEnabled() != 1) {
            throw new BizException("指标不存在或已停用: " + metricName);
        }
        SemanticModelEntity model = modelMapper.selectById(metric.getModelId());
        if (model == null || model.getDefaultTimeDim() == null || model.getDefaultTimeDim().isBlank()) {
            throw new BizException("指标 " + metricName + " 所属模型未配置默认时间维度，无法预测");
        }

        int historyDays = appConfigService.getInt("forecast.history-days", 90);
        LocalDate today = LocalDate.now();
        MetricQueryEngine.QueryRequest request = new MetricQueryEngine.QueryRequest();
        request.setMetrics(List.of(metricName));
        request.setDimensions(List.of(model.getDefaultTimeDim()));
        request.setTimeRange(newRange(today.minusDays(historyDays), today));
        request.setLimit(historyDays + 1);
        MetricQueryEngine.BuiltSql built = metricQueryEngine.build(datasourceId, request);
        com.iqp.nl2sql.service.TargetQueryExecutor.QueryResult executed =
                securityQueryExecutor.execute(ctx, datasourceId, "SEMANTIC", built.sql(), built.params());

        List<LocalDate> dates = new ArrayList<>();
        List<Double> values = new ArrayList<>();
        for (Map<String, Object> row : executed.getRows()) {
            Object dateValue = row.get(model.getDefaultTimeDim());
            Object metricValue = row.get(metricName);
            LocalDate date = parseDate(dateValue);
            if (date == null || metricValue == null) {
                continue;
            }
            dates.add(date);
            values.add(toDouble(metricValue));
        }
        Integer[] order = new Integer[dates.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        java.util.Arrays.sort(order, java.util.Comparator.comparing(dates::get));
        List<LocalDate> sortedDates = new ArrayList<>(dates.size());
        List<Double> sortedValues = new ArrayList<>(values.size());
        for (int idx : order) {
            sortedDates.add(dates.get(idx));
            sortedValues.add(values.get(idx));
        }
        dates = sortedDates;
        values = sortedValues;
        if (values.size() < MIN_POINTS) {
            throw new BizException("历史数据不足（仅 " + values.size() + " 天，需至少 " + MIN_POINTS
                    + " 天），无法预测，建议先积累数据或放宽条件");
        }

        return regressAndForecast(metricName, horizon, dates, values);
    }

    /** 最小二乘线性回归 + 最近 RECENT_WINDOW 点残差均值修正 + 80% 置信区间 */
    private Map<String, Object> regressAndForecast(String metricName, int horizon,
                                                   List<LocalDate> dates, List<Double> values) {
        int n = values.size();
        double sumT = 0, sumY = 0, sumTT = 0, sumTY = 0;
        for (int i = 0; i < n; i++) {
            double y = values.get(i);
            sumT += i;
            sumY += y;
            sumTT += (double) i * i;
            sumTY += i * y;
        }
        double denominator = n * sumTT - sumT * sumT;
        double slope = denominator == 0 ? 0 : (n * sumTY - sumT * sumY) / denominator;
        double intercept = (sumY - slope * sumT) / n;

        double meanY = sumY / n;
        double ssTot = 0, ssRes = 0;
        for (int i = 0; i < n; i++) {
            double y = values.get(i);
            double yHat = intercept + slope * i;
            ssTot += (y - meanY) * (y - meanY);
            ssRes += (y - yHat) * (y - yHat);
        }
        double r2 = ssTot == 0 ? 0 : Math.max(0, 1 - ssRes / ssTot);
        double sigma = Math.sqrt(ssRes / Math.max(1, n - 2));

        // 近期偏差修正：最近 RECENT_WINDOW 点的残差均值（短期水平漂移）
        double biasSum = 0;
        int windowStart = Math.max(0, n - RECENT_WINDOW);
        int windowSize = n - windowStart;
        for (int i = windowStart; i < n; i++) {
            biasSum += values.get(i) - (intercept + slope * i);
        }
        double bias = windowSize == 0 ? 0 : biasSum / windowSize;

        List<Map<String, Object>> history = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("date", dates.get(i).toString());
            point.put("value", round(values.get(i)));
            history.add(point);
        }
        List<Map<String, Object>> forecast = new ArrayList<>();
        LocalDate lastDate = dates.get(n - 1);
        for (int k = 1; k <= horizon; k++) {
            double pred = intercept + slope * (n - 1 + k) + bias;
            double lower = Math.max(0, pred - Z_80 * sigma);
            double upper = pred + Z_80 * sigma;
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("date", lastDate.plusDays(k).toString());
            point.put("value", round(pred));
            point.put("lower", round(lower));
            point.put("upper", round(upper));
            forecast.add(point);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", "forecast");
        out.put("title", metricName + " 趋势预测（未来 " + horizon + " 天）");
        out.put("metricName", metricName);
        out.put("horizonDays", horizon);
        out.put("trendSlope", round(slope));
        out.put("r2", round(r2));
        out.put("history", history);
        out.put("forecast", forecast);
        return out;
    }

    private static MetricQueryEngine.TimeRange newRange(LocalDate start, LocalDate end) {
        MetricQueryEngine.TimeRange range = new MetricQueryEngine.TimeRange();
        range.setStart(start);
        range.setEnd(end);
        return range;
    }

    /** 日期字段解析（java.sql.Date / LocalDate / ISO 字符串） */
    private static LocalDate parseDate(Object value) {
        if (value instanceof java.sql.Date sqlDate) {
            return sqlDate.toLocalDate();
        }
        if (value instanceof java.time.LocalDateTime dateTime) {
            return dateTime.toLocalDate();
        }
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toLocalDateTime().toLocalDate();
        }
        if (value instanceof String text) {
            String trimmed = text.trim();
            if (trimmed.length() > 10) {
                trimmed = trimmed.substring(0, 10);
            }
            try {
                return LocalDate.parse(trimmed);
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    private static double toDouble(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException e) {
            throw new BizException("指标值无法解析为数字: " + value);
        }
    }

    /** 展示精度：保留 2 位小数 */
    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}

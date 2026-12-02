package com.iqp.share.service;

import com.iqp.common.exception.BizException;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 服务端图表渲染（Java2D，零外部依赖）：分享链接 og:image / 免浏览器出图。
 * 支持与前端 chartOption 一致的数据结构：line/bar/pie（rows: [{name,value}]）与 forecast（history/forecast/lower/upper）。
 */
@Component
public class ChartImageRenderer {

    private static final int WIDTH = 900;
    private static final int HEIGHT = 500;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final Color[] SERIES = {
            new Color(64, 116, 236), new Color(103, 194, 58), new Color(230, 162, 60),
            new Color(231, 76, 88), new Color(141, 102, 208), new Color(38, 198, 190)};
    private static final Color TEXT = new Color(48, 56, 70);
    private static final Color GRID = new Color(228, 232, 240);
    private static final Color AXIS = new Color(144, 152, 168);

    public byte[] render(Map<String, Object> chart) {
        if (chart == null || chart.isEmpty()) {
            throw new BizException("该消息没有可导出的图表");
        }
        String type = String.valueOf(chart.getOrDefault("type", "bar"));
        String title = chart.get("title") == null ? "" : String.valueOf(chart.get("title"));
        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, WIDTH, HEIGHT);
            drawTitle(g, title);
            switch (type) {
                case "pie" -> drawPie(g, rows(chart));
                case "line" -> drawAxisChart(g, rows(chart), true);
                case "forecast" -> drawForecast(g, chart);
                default -> drawAxisChart(g, rows(chart), false);
            }
            drawWatermark(g);
        } finally {
            g.dispose();
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BizException("图表渲染失败: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private List<Point> rows(Map<String, Object> chart) {
        Object raw = chart.get("rows");
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw new BizException("图表数据为空");
        }
        List<Point> points = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                points.add(new Point(
                        String.valueOf(map.get("name") == null ? "" : map.get("name")),
                        toDouble(((Map<String, Object>) map).get("value"))));
            }
        }
        if (points.isEmpty()) {
            throw new BizException("图表数据为空");
        }
        return points;
    }

    @SuppressWarnings("unchecked")
    private void drawForecast(Graphics2D g, Map<String, Object> chart) {
        List<Point> history = series(chart.get("history"), "date", "value");
        List<Band> forecast = bands(chart.get("forecast"));
        if (history.isEmpty() || forecast.isEmpty()) {
            throw new BizException("预测图表数据为空");
        }
        double min = Math.min(minValue(history), forecast.stream().map(b -> b.lower).min(Double::compare).orElse(0D));
        double max = Math.max(maxValue(history), forecast.stream().map(b -> b.upper).max(Double::compare).orElse(0D));
        Scale scale = new Scale(min, max);
        String first = history.get(0).name;
        String last = forecast.get(forecast.size() - 1).name;
        int left = 80;
        int right = 850;
        int top = 70;
        int bottom = 430;
        drawGrid(g, scale, left, right, top, bottom);

        Path2D band = new Path2D.Double();
        boolean firstPoint = true;
        for (Band b : forecast) {
            double x = xFor(b.name, first, last, left, right);
            if (firstPoint) {
                band.moveTo(x, yFor(b.upper, scale, top, bottom));
                firstPoint = false;
            } else {
                band.lineTo(x, yFor(b.upper, scale, top, bottom));
            }
        }
        for (int i = forecast.size() - 1; i >= 0; i--) {
            Band b = forecast.get(i);
            band.lineTo(xFor(b.name, first, last, left, right), yFor(b.lower, scale, top, bottom));
        }
        band.closePath();
        g.setColor(new Color(64, 116, 236, 46));
        g.fill(band);

        g.setColor(SERIES[0]);
        g.setStroke(new BasicStroke(2.2f));
        polyLine(g, history, first, last, left, right, scale, top, bottom, false);
        g.setColor(new Color(231, 76, 88));
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL,
                0, new float[]{7, 5}, 0));
        polyLine(g, forecast.stream().map(b -> new Point(b.name, b.value)).toList(),
                first, last, left, right, scale, top, bottom, true);

        g.setStroke(new BasicStroke(1f));
        g.setFont(plain(13));
        int legendX = left + 10;
        g.setColor(SERIES[0]);
        g.fillRect(legendX, 46, 18, 4);
        g.setColor(TEXT);
        g.drawString("历史实际", legendX + 24, 52);
        int lx2 = legendX + 110;
        g.setColor(new Color(231, 76, 88));
        g.fillRect(lx2, 46, 18, 4);
        g.setColor(TEXT);
        g.drawString("预测（80% 置信区间）", lx2 + 24, 52);
        g.setColor(AXIS);
        g.setFont(plain(12));
        g.drawString(first, left, bottom + 22);
        String endLabel = last;
        FontMetrics fm = g.getFontMetrics();
        g.drawString(endLabel, right - fm.stringWidth(endLabel), bottom + 22);
    }

    private void polyLine(Graphics2D g, List<Point> points, String first, String last,
                          int left, int right, Scale scale, int top, int bottom, boolean dots) {
        Path2D path = new Path2D.Double();
        for (int i = 0; i < points.size(); i++) {
            Point p = points.get(i);
            double x = xFor(p.name, first, last, left, right);
            double y = yFor(p.value, scale, top, bottom);
            if (i == 0) {
                path.moveTo(x, y);
            } else {
                path.lineTo(x, y);
            }
            if (dots) {
                g.fillOval((int) x - 3, (int) y - 3, 6, 6);
            }
        }
        g.draw(path);
    }

    @SuppressWarnings("unchecked")
    private List<Point> series(Object raw, String nameKey, String valueKey) {
        List<Point> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    out.add(new Point(
                            String.valueOf(((Map<String, Object>) map).get(nameKey) == null
                                    ? "" : ((Map<String, Object>) map).get(nameKey)),
                            toDouble(((Map<String, Object>) map).get(valueKey))));
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<Band> bands(Object raw) {
        List<Band> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> m = (Map<String, Object>) map;
                    out.add(new Band(
                            String.valueOf(m.get("date") == null ? "" : m.get("date")),
                            toDouble(m.get("value")),
                            toDouble(m.get("lower")),
                            toDouble(m.get("upper"))));
                }
            }
        }
        return out;
    }

    private void drawAxisChart(Graphics2D g, List<Point> points, boolean line) {
        Scale scale = new Scale(minValue(points), maxValue(points));
        int left = 80;
        int right = 850;
        int top = 70;
        int bottom = 430;
        drawGrid(g, scale, left, right, top, bottom);
        int count = points.size();
        double slot = (right - left) / (double) count;
        if (line) {
            g.setColor(SERIES[0]);
            g.setStroke(new BasicStroke(2.2f));
            Path2D path = new Path2D.Double();
            for (int i = 0; i < count; i++) {
                double x = left + slot * (i + 0.5);
                double y = yFor(points.get(i).value, scale, top, bottom);
                if (i == 0) {
                    path.moveTo(x, y);
                } else {
                    path.lineTo(x, y);
                }
            }
            g.draw(path);
            for (int i = 0; i < count; i++) {
                double x = left + slot * (i + 0.5);
                double y = yFor(points.get(i).value, scale, top, bottom);
                g.fillOval((int) x - 3, (int) y - 3, 6, 6);
            }
        } else {
            double barWidth = Math.max(slot * 0.55, 2);
            for (int i = 0; i < count; i++) {
                double x = left + slot * (i + 0.5) - barWidth / 2;
                double y = yFor(points.get(i).value, scale, top, bottom);
                g.setColor(SERIES[i % SERIES.length]);
                g.fillRect((int) x, (int) y, (int) barWidth, (int) (bottom - y));
            }
        }
        g.setColor(AXIS);
        g.setFont(plain(12));
        int step = Math.max(1, (int) Math.ceil(count / 12.0));
        for (int i = 0; i < count; i += step) {
            String label = truncate(points.get(i).name);
            g.drawString(label, (int) (left + slot * (i + 0.5) - g.getFontMetrics().stringWidth(label) / 2.0),
                    bottom + 20);
        }
    }

    private void drawPie(Graphics2D g, List<Point> points) {
        double total = 0;
        for (Point p : points) {
            if (p.value > 0) {
                total += p.value;
            }
        }
        if (total <= 0) {
            throw new BizException("饼图数值必须为正数");
        }
        int cx = 300;
        int cy = 265;
        int radius = 160;
        double start = 90;
        for (int i = 0; i < points.size(); i++) {
            Point p = points.get(i);
            if (p.value <= 0) {
                continue;
            }
            double angle = p.value / total * 360;
            g.setColor(SERIES[i % SERIES.length]);
            g.fillArc(cx - radius, cy - radius, radius * 2, radius * 2,
                    (int) start, (int) -angle);
            start -= angle;
        }
        g.setColor(Color.WHITE);
        g.fillOval(cx - 60, cy - 60, 120, 120);
        g.setFont(plain(13));
        int legendY = 130;
        for (int i = 0; i < points.size() && legendY < 440; i++) {
            Point p = points.get(i);
            g.setColor(SERIES[i % SERIES.length]);
            g.fillRect(560, legendY - 11, 14, 14);
            g.setColor(TEXT);
            String label = truncate(p.name) + "  " + fmt(p.value)
                    + "（" + Math.round(p.value / total * 100) + "%）";
            g.drawString(label, 582, legendY);
            legendY += 24;
        }
    }

    private void drawGrid(Graphics2D g, Scale scale, int left, int right, int top, int bottom) {
        g.setFont(plain(12));
        for (int i = 0; i <= 5; i++) {
            double value = scale.min + (scale.max - scale.min) * i / 5.0;
            int y = (int) Math.round(bottom - (bottom - top) * i / 5.0);
            g.setColor(GRID);
            g.drawLine(left, y, right, y);
            g.setColor(AXIS);
            String label = fmt(value);
            g.drawString(label, left - g.getFontMetrics().stringWidth(label) - 8, y + 4);
        }
        g.setColor(AXIS);
        g.drawLine(left, top - 4, left, bottom + 4);
        g.drawLine(left - 4, bottom, right + 4, bottom);
    }

    private void drawTitle(Graphics2D g, String title) {
        g.setColor(TEXT);
        g.setFont(bold(18));
        String text = title == null || title.isBlank() ? "数据分析结果" : title;
        FontMetrics fm = g.getFontMetrics();
        g.drawString(text, (WIDTH - fm.stringWidth(text)) / 2, 34);
    }

    private void drawWatermark(Graphics2D g) {
        g.setColor(new Color(160, 168, 184));
        g.setFont(plain(11));
        String text = "智能问数平台 · " + LocalDateTime.now().format(STAMP);
        FontMetrics fm = g.getFontMetrics();
        g.drawString(text, WIDTH - fm.stringWidth(text) - 14, HEIGHT - 12);
    }

    private static double xFor(String name, String first, String last, int left, int right) {
        double total = 1;
        try {
            total = Math.max(1, dayDiff(first, last));
        } catch (Exception ignored) {
            return left;
        }
        double offset;
        try {
            offset = dayDiff(first, name);
        } catch (Exception e) {
            return left;
        }
        return left + (right - left) * (offset / total);
    }

    private static long dayDiff(String from, String to) {
        String a = from.length() > 10 ? from.substring(0, 10) : from;
        String b = to.length() > 10 ? to.substring(0, 10) : to;
        return java.time.temporal.ChronoUnit.DAYS.between(
                java.time.LocalDate.parse(a), java.time.LocalDate.parse(b));
    }

    private static double yFor(double value, Scale scale, int top, int bottom) {
        double ratio = scale.max == scale.min ? 0.5 : (value - scale.min) / (scale.max - scale.min);
        return bottom - (bottom - top) * ratio;
    }

    private static double toDouble(Object value) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(value).replace(",", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static double minValue(List<Point> points) {
        return points.stream().mapToDouble(p -> p.value).min().orElse(0);
    }

    private static double maxValue(List<Point> points) {
        return points.stream().mapToDouble(p -> p.value).max().orElse(0);
    }

    private static String truncate(String s) {
        return s != null && s.length() > 10 ? s.substring(0, 10) : s == null ? "" : s;
    }

    private static String fmt(double value) {
        if (Math.abs(value) >= 1e8) {
            return Math.round(value / 1e8) + "亿";
        }
        if (Math.abs(value) >= 1e4) {
            return Math.round(value / 1e4) + "万";
        }
        if (value == Math.rint(value)) {
            return String.valueOf((long) value);
        }
        return String.format("%.2f", value);
    }

    private static Font plain(int size) {
        return new Font("SansSerif", Font.PLAIN, size);
    }

    private static Font bold(int size) {
        return new Font("SansSerif", Font.BOLD, size);
    }

    private record Point(String name, double value) {
    }

    private record Band(String name, double value, double lower, double upper) {
    }

    private record Scale(double min, double max) {
        Scale {
            if (max == min) {
                max = min + 1;
            } else if (max < min) {
                double t = min;
                min = max;
                max = t;
            }
        }
    }
}

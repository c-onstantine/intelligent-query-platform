package com.iqp.datasource.service;

import com.iqp.common.service.CryptoService;
import com.iqp.common.db.DialectHints;
import com.iqp.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.io.InputStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.iqp.datasource.entity.DataSourceEntity;
import com.iqp.datasource.mapper.DataSourceMapper;
/**
 * Excel 导入为数据源表：读取首个 sheet → 列名清洗 → 类型推断（BIGINT/DOUBLE/VARCHAR）→ 建表 + 批量写入。
 * 写入使用独立可写连接（只读池不可写），完成后提示执行元数据同步。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExcelImportService {

    private static final int MAX_ROWS = 10_000;
    private static final int MAX_COLUMNS = 200;
    private static final int BATCH_SIZE = 500;
    private static final String TABLE_NAME_PATTERN = "^[a-zA-Z_][a-zA-Z0-9_]{0,63}$";
    private static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final DataSourceMapper dataSourceMapper;
    private final CryptoService cryptoService;

    public Map<String, Object> importExcel(Long datasourceId, MultipartFile file, String tableName) {
        DataSourceEntity ds = dataSourceMapper.selectById(datasourceId);
        if (ds == null) {
            throw new BizException(404, "数据源不存在");
        }
        if (!DialectHints.isConnectable(ds.getDbType())) {
            throw new BizException("该数据源类型不支持 Excel 导入: " + ds.getDbType());
        }
        String table = tableName == null ? "" : tableName.trim();
        if (!table.matches(TABLE_NAME_PATTERN)) {
            throw new BizException("表名仅允许字母/数字/下划线（字母或下划线开头，最长 64 字符）");
        }
        if (file == null || file.isEmpty()) {
            throw new BizException("请选择 Excel 文件（.xlsx）");
        }
        String original = file.getOriginalFilename();
        if (original == null || !original.toLowerCase().endsWith(".xlsx")) {
            throw new BizException("仅支持 .xlsx 文件");
        }
        Sheet sheet;
        try (InputStream in = file.getInputStream(); XSSFWorkbook workbook = new XSSFWorkbook(in)) {
            sheet = workbook.getSheetAt(0);
        } catch (Exception e) {
            throw new BizException("Excel 解析失败: " + e.getMessage());
        }
        if (sheet == null || sheet.getRow(0) == null) {
            throw new BizException("Excel 首个 sheet 为空或缺少表头行");
        }

        List<String> headers = cleanHeaders(sheet.getRow(0));
        List<List<String>> rows = readRows(sheet, headers.size());
        Map<String, String> columnTypes = inferTypes(headers, rows);
        boolean backquote = DialectHints.useBackquote(ds.getDbType());

        String url = DialectHints.jdbcProtocol(ds.getDbType()) + ds.getHost() + ":" + ds.getPort()
                + "/" + ds.getDatabaseName()
                + (ds.getJdbcParams() == null || ds.getJdbcParams().isBlank() ? "" : "?" + ds.getJdbcParams());
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(ds.getUsername());
        config.setPassword(cryptoService.decrypt(ds.getPassword()));
        config.setMaximumPoolSize(1);
        config.setReadOnly(false);
        config.setConnectionTimeout(10_000);
        config.setPoolName("iqp-ds-excel");
        int inserted;
        try (HikariDataSource pool = new HikariDataSource(config); Connection conn = pool.getConnection()) {
            conn.setAutoCommit(false);
            try (Statement statement = conn.createStatement()) {
                statement.execute(buildDdl(table, headers, columnTypes, backquote));
            }
            inserted = insertRows(conn, table, headers, rows, backquote);
            conn.commit();
        } catch (Exception e) {
            throw new BizException("Excel 导入失败: " + e.getMessage());
        }
        log.info("Excel 导入完成: ds={}, table={}, rows={}", datasourceId, table, inserted);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tableName", table);
        out.put("columns", headers);
        out.put("columnTypes", columnTypes);
        out.put("rowCount", inserted);
        out.put("hint", "导入完成，请在元数据管理中同步该数据源以启用问答");
        return out;
    }

    /** 表头列名清洗：非法字符转下划线、去重、限长；空表头补列名 */
    private List<String> cleanHeaders(Row headerRow) {
        List<String> headers = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (int i = 0; i < MAX_COLUMNS; i++) {
            String raw = cellText(headerRow.getCell(i)).trim();
            if (raw.isEmpty()) {
                break;
            }
            String name = raw.replaceAll("[^a-zA-Z0-9_]", "_");
            if (name.isEmpty() || name.matches("_+")) {
                name = "col_" + (i + 1);
            }
            if (Character.isDigit(name.charAt(0))) {
                name = "c_" + name;
            }
            if (name.length() > 64) {
                name = name.substring(0, 64);
            }
            String unique = name;
            int suffix = 2;
            while (!used.add(unique.toLowerCase())) {
                unique = name + "_" + suffix++;
            }
            headers.add(unique);
        }
        if (headers.isEmpty()) {
            throw new BizException("Excel 表头为空");
        }
        return headers;
    }

    private List<List<String>> readRows(Sheet sheet, int columnCount) {
        List<List<String>> rows = new ArrayList<>();
        for (int r = 1; r <= sheet.getLastRowNum() && rows.size() < MAX_ROWS; r++) {
            Row row = sheet.getRow(r);
            if (row == null) {
                continue;
            }
            boolean allBlank = true;
            List<String> values = new ArrayList<>(columnCount);
            for (int c = 0; c < columnCount; c++) {
                String value = cellText(row.getCell(c)).trim();
                if (!value.isEmpty()) {
                    allBlank = false;
                }
                values.add(value);
            }
            if (!allBlank) {
                rows.add(values);
            }
        }
        return rows;
    }

    /** 类型推断：全部可解析为整数 → BIGINT；可解析为数字 → DOUBLE；否则 VARCHAR */
    private Map<String, String> inferTypes(List<String> headers, List<List<String>> rows) {
        Map<String, String> types = new LinkedHashMap<>();
        for (int c = 0; c < headers.size(); c++) {
            boolean integer = true;
            boolean numeric = true;
            for (List<String> row : rows) {
                String value = c < row.size() ? row.get(c) : "";
                if (value.isEmpty()) {
                    continue;
                }
                if (integer && !value.matches("-?\\d{1,18}")) {
                    integer = false;
                }
                if (numeric) {
                    try {
                        Double.parseDouble(value);
                    } catch (NumberFormatException e) {
                        numeric = false;
                        break;
                    }
                }
            }
            if (integer && numeric) {
                types.put(headers.get(c), "BIGINT");
            } else if (numeric) {
                types.put(headers.get(c), "DOUBLE");
            } else {
                types.put(headers.get(c), "VARCHAR(512)");
            }
        }
        return types;
    }

    private String buildDdl(String table, List<String> headers, Map<String, String> types, boolean backquote) {
        StringBuilder sb = new StringBuilder("CREATE TABLE ");
        sb.append(quote(table, backquote)).append(" (");
        for (int i = 0; i < headers.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(quote(headers.get(i), backquote)).append(" ").append(types.get(headers.get(i)));
        }
        return sb.append(")").toString();
    }

    private int insertRows(Connection conn, String table, List<String> headers,
                           List<List<String>> rows, boolean backquote) throws Exception {
        if (rows.isEmpty()) {
            return 0;
        }
        String placeholders = String.join(", ", headers.stream().map(h -> "?").toList());
        String sql = "INSERT INTO " + quote(table, backquote) + " ("
                + headers.stream().map(h -> quote(h, backquote)).reduce((a, b) -> a + ", " + b).orElse("")
                + ") VALUES (" + placeholders + ")";
        int inserted = 0;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            int batch = 0;
            for (List<String> row : rows) {
                for (int c = 0; c < headers.size(); c++) {
                    String value = c < row.size() ? row.get(c) : "";
                    if (value == null || value.isEmpty()) {
                        ps.setNull(c + 1, Types.VARCHAR);
                    } else {
                        ps.setString(c + 1, value);
                    }
                }
                ps.addBatch();
                if (++batch >= BATCH_SIZE) {
                    for (int r : ps.executeBatch()) {
                        inserted += Math.max(r, 0);
                    }
                    batch = 0;
                }
            }
            if (batch > 0) {
                for (int r : ps.executeBatch()) {
                    inserted += Math.max(r, 0);
                }
            }
        }
        return inserted;
    }

    private String cellText(Cell cell) {
        if (cell == null) {
            return "";
        }
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        return switch (type) {
            case NUMERIC -> DateUtil.isCellDateFormatted(cell)
                    ? LocalDateTime.ofInstant(cell.getDateCellValue().toInstant(), java.time.ZoneId.systemDefault()).format(DATETIME)
                    : trimNumber(cell.getNumericCellValue());
            case STRING -> cell.getStringCellValue() == null ? "" : cell.getStringCellValue();
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            default -> "";
        };
    }

    /** 数值显示：整数值去掉小数尾巴（1.0 → 1） */
    private static String trimNumber(double value) {
        if (value == Math.rint(value) && !Double.isInfinite(value) && Math.abs(value) < 1e15) {
            return String.valueOf((long) value);
        }
        return String.valueOf(value);
    }

    private static String quote(String identifier, boolean backquote) {
        return backquote ? "`" + identifier + "`" : "\"" + identifier + "\"";
    }
}

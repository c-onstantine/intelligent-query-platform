import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;

public class SeedDemo {
    public static void main(String[] args) throws Exception {
        Map<String, String> env = new HashMap<>();
        for (String line : Files.readAllLines(Paths.get(args[0]))) {
            int idx = line.indexOf('=');
            if (idx > 0 && !line.trim().startsWith("#")) {
                env.put(line.substring(0, idx).trim(), line.substring(idx + 1).trim());
            }
        }
        String url = env.get("IQP_DB_URL");
        String user = env.get("IQP_DB_USERNAME");
        String pass = env.get("IQP_DB_PASSWORD");
        try (Connection c = DriverManager.getConnection(url, user, pass)) {
            c.setAutoCommit(false);
            try (Statement s = c.createStatement()) {
                s.execute("""
                    CREATE TABLE IF NOT EXISTS demo_sales (
                      id BIGSERIAL PRIMARY KEY,
                      sale_date DATE NOT NULL,
                      region VARCHAR(32) NOT NULL,
                      channel VARCHAR(32) NOT NULL,
                      amount NUMERIC(14,2) NOT NULL,
                      order_id VARCHAR(36) NOT NULL,
                      status VARCHAR(16) NOT NULL,
                      customer_id VARCHAR(36) NOT NULL
                    )""");
                s.execute("CREATE INDEX IF NOT EXISTS idx_demo_sales_date ON demo_sales(sale_date)");
                s.execute("TRUNCATE demo_sales RESTART IDENTITY");
            }
            String[] regions = {"华东", "华北", "华南", "西南"};
            String[] channels = {"线上", "线下"};
            Random random = new Random(20261202L);
            String sql = "INSERT INTO demo_sales(sale_date,region,channel,amount,order_id,status,customer_id) VALUES (?,?,?,?,?,?,?)";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                LocalDate start = LocalDate.of(2026, 6, 1);
                for (int d = 0; d < 185; d++) {
                    LocalDate date = start.plusDays(d);
                    for (String region : regions) {
                        for (String channel : channels) {
                            int orders = 8 + random.nextInt(18);
                            for (int i = 0; i < orders; i++) {
                                ps.setDate(1, java.sql.Date.valueOf(date));
                                ps.setString(2, region);
                                ps.setString(3, channel);
                                ps.setBigDecimal(4, java.math.BigDecimal.valueOf(80 + random.nextInt(920))
                                        .add(java.math.BigDecimal.valueOf(random.nextInt(100) / 100.0)));
                                ps.setString(5, UUID.randomUUID().toString());
                                ps.setString(6, random.nextInt(20) == 0 ? "REFUNDED" : "PAID");
                                ps.setString(7, "C" + (1000 + random.nextInt(500)));
                                ps.addBatch();
                            }
                        }
                    }
                    if (d % 30 == 0) {
                        ps.executeBatch();
                    }
                }
                ps.executeBatch();
            }
            c.commit();
        }
        System.out.println("seed done");
    }
}

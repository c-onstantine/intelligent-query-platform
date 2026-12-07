import java.nio.file.*;
import java.sql.*;
import java.util.*;

public class DbExec {
    public static void main(String[] args) throws Exception {
        Map<String, String> env = new HashMap<>();
        for (String line : Files.readAllLines(Paths.get(args[0]))) {
            int idx = line.indexOf('=');
            if (idx > 0 && !line.trim().startsWith("#")) {
                env.put(line.substring(0, idx).trim(), line.substring(idx + 1).trim());
            }
        }
        try (Connection c = DriverManager.getConnection(env.get("IQP_DB_URL"), env.get("IQP_DB_USERNAME"), env.get("IQP_DB_PASSWORD"));
             Statement s = c.createStatement()) {
            boolean has = s.execute(args[1]);
            if (has) {
                try (ResultSet rs = s.getResultSet()) {
                    ResultSetMetaData md = rs.getMetaData();
                    while (rs.next()) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 1; i <= md.getColumnCount(); i++) {
                            if (i > 1) sb.append(" | ");
                            sb.append(md.getColumnLabel(i)).append("=").append(rs.getObject(i));
                        }
                        System.out.println(sb);
                    }
                }
            } else {
                System.out.println("updated=" + s.getUpdateCount());
            }
        }
    }
}

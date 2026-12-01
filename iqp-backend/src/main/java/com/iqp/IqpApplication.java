package com.iqp;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableAsync
@EnableScheduling
@MapperScan("com.iqp")
public class IqpApplication {

    public static void main(String[] args) {
        loadEnvFile();
        // 强制设置 server.port，避免被其他配置源覆盖
        if (System.getProperty("server.port") == null) {
            System.setProperty("server.port", "8080");
        }
        SpringApplication.run(IqpApplication.class, args);
    }

    /**
     * 在 SpringApplication.run() 之前加载 .env 文件，将变量注入系统属性。
     * 查找顺序：
     *   1. 系统属性 iqp.env-file 指定路径
     *   2. 当前工作目录 .env
     *   3. 向上逐级查找（最多 4 层）
     * 系统属性优先级高于 application.yml 中的占位符解析，确保 ${IQP_DB_URL} 等能被正确解析。
     */
    private static void loadEnvFile() {
        Path envFile = resolveEnvFile();
        if (envFile == null) {
            System.err.println("[iqp] 警告：未找到 .env 文件，${IQP_*} 占位符将无法解析，启动将失败");
            return;
        }
        try {
            List<String> lines = Files.readAllLines(envFile);
            int count = 0;
            for (String rawLine : lines) {
                String line = rawLine.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) continue;
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String key = line.substring(0, eq).trim();
                String value = line.substring(eq + 1).trim();
                // 去除首尾引号
                if (value.length() >= 2 &&
                    ((value.startsWith("\"") && value.endsWith("\"")) ||
                     (value.startsWith("'") && value.endsWith("'")))) {
                    value = value.substring(1, value.length() - 1);
                }
                // 仅在系统属性中未设置时才注入（命令行 --key=value 优先）
                if (System.getProperty(key) == null) {
                    System.setProperty(key, value);
                    count++;
                }
            }
            System.out.println("[iqp] 已加载 .env 文件: " + envFile.toAbsolutePath() + "（" + count + " 个变量注入系统属性）");
        } catch (IOException e) {
            System.err.println("[iqp] 警告：.env 文件解析失败: " + envFile.toAbsolutePath() + " -> " + e.getMessage());
        }
    }

    private static Path resolveEnvFile() {
        // 1. 系统属性 iqp.env-file 指定路径（最高优先）
        String override = System.getProperty("iqp.env-file");
        if (override != null && !override.isBlank()) {
            Path p = Paths.get(override);
            if (Files.exists(p)) return p.toAbsolutePath();
        }
        // 2. 基于 classloader 定位 target/classes 的上级目录（即 iqp-backend/），最可靠
        Path projectDir = resolveProjectDirFromClassLoader();
        if (projectDir != null) {
            Path candidate = projectDir.resolve(".env");
            if (Files.exists(candidate)) return candidate.toAbsolutePath();
        }
        // 3. 从当前工作目录向上查找（兼容 mvn spring-boot:run）
        Path dir = Paths.get(".").toAbsolutePath().normalize();
        for (int i = 0; i < 4; i++) {
            Path candidate = dir.resolve(".env");
            if (Files.exists(candidate)) return candidate;
            Path parent = dir.getParent();
            if (parent == null) break;
            dir = parent;
        }
        return null;
    }

    /**
     * 通过 IqpApplication.class 的 code source 定位 target/classes，再取上级目录。
     * IDEA 和 mvn spring-boot:run 的 classpath 都包含 target/classes，此方法最可靠。
     */
    private static Path resolveProjectDirFromClassLoader() {
        try {
            Path classDir = Paths.get(IqpApplication.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            // classDir 通常是 .../iqp-backend/target/classes
            Path targetDir = classDir;
            if (classDir.getFileName().toString().equals("classes")) {
                targetDir = classDir.getParent(); // .../iqp-backend/target
            }
            if (targetDir != null && targetDir.getFileName().toString().equals("target")) {
                return targetDir.getParent(); // .../iqp-backend
            }
            return classDir.getParent();
        } catch (Exception e) {
            return null;
        }
    }
}

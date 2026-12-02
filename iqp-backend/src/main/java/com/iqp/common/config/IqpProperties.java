package com.iqp.common.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "iqp")
public class IqpProperties {

    private Security security = new Security();
    private Llm llm = new Llm();
    private Llm embedding = new Llm();
    private Retrieval retrieval = new Retrieval();
    private Sql sql = new Sql();
    private Cache cache = new Cache();
    private String exportDir = "./data/images";

    @Data
    public static class Security {
        private String jwtSecret;
        private long jwtExpireMinutes = 720;
        private String aesKey;
    }

    @Data
    public static class Llm {
        private String baseUrl;
        private String apiKey;
        private String model;
        private double temperature = 0.1;
        private int timeoutSeconds = 60;
        private int maxRetry = 2;
        private int dimensions = 1024;
    }

    @Data
    public static class Retrieval {
        private int tableTopK = 20;
        private int columnTopK = 5;
    }

    @Data
    public static class Sql {
        private int queryTimeoutSeconds = 30;
        private long maxRows = 100000;
        private int detailRowLimit = 1000;
        private int maxUserConcurrent = 2;
    }

    @Data
    public static class Cache {
        private boolean enabled = true;
        private long ttlMinutes = 5;
    }
}

package com.qe.utils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/**
 * Centralized configuration loader.
 * Resolution order:
 *   1. JVM system property (-Dkey=val)
 *   2. OS environment variable (KEY_NAME)
 *   3. Local .env file (git-ignored, KEY_NAME=value)
 *   4. config.properties
 */
public final class ConfigManager {

    private static final Logger log = LoggerFactory.getLogger(ConfigManager.class);
    private static final Properties PROPERTIES = new Properties();
    private static final Map<String, String> DOTENV = new HashMap<>();

    static {
        try (InputStream is = ConfigManager.class.getClassLoader().getResourceAsStream("config.properties")) {
            if (is != null) {
                PROPERTIES.load(is);
                log.debug("Loaded config.properties successfully");
            } else {
                log.warn("config.properties not found on classpath; relying on system/env overrides");
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load config.properties", e);
        }
        loadDotEnv();
    }

    private static void loadDotEnv() {
        Path envFile = Paths.get(".env");
        if (!Files.exists(envFile)) {
            return;
        }
        try {
            for (String rawLine : Files.readAllLines(envFile, StandardCharsets.UTF_8)) {
                String line = rawLine.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String k = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).trim();
                if ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'"))) {
                    v = v.substring(1, v.length() - 1);
                }
                if (!v.isEmpty()) {
                    DOTENV.put(k, v);
                }
            }
            log.info("Loaded {} key(s) from local .env file", DOTENV.size());
        } catch (IOException e) {
            log.warn("Could not read local .env file: {}", e.getMessage());
        }
    }

    private ConfigManager() {
    }

    public static String get(String key, String defaultValue) {
        String sysProp = System.getProperty(key);
        if (sysProp != null && !sysProp.isBlank()) {
            return sysProp.trim();
        }

        String envSnakeKey = toEnvKey(key);
        String envVal = System.getenv(envSnakeKey);
        if (envVal != null && !envVal.isBlank()) {
            return envVal.trim();
        }

        String envFlatKey = key.toUpperCase().replace('.', '_');
        if (!envFlatKey.equals(envSnakeKey)) {
            String flatVal = System.getenv(envFlatKey);
            if (flatVal != null && !flatVal.isBlank()) {
                return flatVal.trim();
            }
        }

        String dotEnvVal = DOTENV.get(envSnakeKey);
        if (dotEnvVal != null && !dotEnvVal.isBlank()) {
            return dotEnvVal;
        }
        String dotEnvFlatVal = DOTENV.get(envFlatKey);
        if (dotEnvFlatVal != null && !dotEnvFlatVal.isBlank()) {
            return dotEnvFlatVal;
        }

        return PROPERTIES.getProperty(key, defaultValue).trim();
    }

    private static String toEnvKey(String key) {
        return key.replaceAll("([a-z])([A-Z])", "$1_$2")
                .replace('.', '_')
                .toUpperCase();
    }

    public static String getUiBaseUrl() {
        return get("ui.baseUrl", "https://www.saucedemo.com/");
    }

    public static String getApiBaseUrl() {
        return get("api.baseUrl", "https://restful-booker.herokuapp.com");
    }

    public static boolean isHeadless() {
        return Boolean.parseBoolean(get("headless", "true"));
    }

    public static boolean isTraceEnabled() {
        return Boolean.parseBoolean(get("trace.enabled", "true"));
    }

    public static boolean isDefectAutoReportEnabled() {
        return Boolean.parseBoolean(get("defect.autoReport", "false"));
    }
}

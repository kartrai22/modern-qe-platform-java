package com.qe.utils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * Centralized configuration loader.
 * Resolution order: JVM system property (-Dkey=val) -> Environment variable (KEY_NAME) -> config.properties
 */
public final class ConfigManager {

    private static final Logger log = LoggerFactory.getLogger(ConfigManager.class);
    private static final Properties PROPERTIES = new Properties();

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

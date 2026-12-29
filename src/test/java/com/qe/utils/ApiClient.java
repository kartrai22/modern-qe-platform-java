package com.qe.utils;

import io.restassured.builder.RequestSpecBuilder;
import io.restassured.specification.RequestSpecification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * Reusable Rest Assured request specification factory.
 * Attaches a unique X-Request-ID correlation header to every call for easier log/trace debugging.
 */
public final class ApiClient {

    private static final Logger log = LoggerFactory.getLogger(ApiClient.class);

    private ApiClient() {
    }

    public static RequestSpecification defaultSpec() {
        String requestId = UUID.randomUUID().toString();
        String baseUri = ConfigManager.getApiBaseUrl();
        log.debug("Building RequestSpecification (baseUri={}, X-Request-ID={})", baseUri, requestId);

        return new RequestSpecBuilder()
                .setBaseUri(baseUri)
                .addHeader("Accept", "application/json")
                .addHeader("X-Request-ID", requestId)
                .build();
    }
}

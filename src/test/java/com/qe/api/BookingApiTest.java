package com.qe.api;

import com.qe.utils.ApiClient;
import com.qe.utils.LiveReportExtension;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

import static io.restassured.RestAssured.given;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.hamcrest.Matchers.*;

@Tag("api")
@ExtendWith(LiveReportExtension.class)
public class BookingApiTest {

    private static final Logger log = LoggerFactory.getLogger(BookingApiTest.class);

    @Test
    @DisplayName("GET /booking returns a non-empty list of booking IDs")
    void shouldReturnBookingIds() {
        log.info("START: shouldReturnBookingIds");
        List<Integer> ids = given()
                .spec(ApiClient.defaultSpec())
                .log().ifValidationFails()
            .when()
                .get("/booking")
            .then()
                .log().ifValidationFails()
                .statusCode(200)
                .body("bookingid", not(empty()))
                .extract()
                .jsonPath()
                .getList("bookingid");

        org.junit.jupiter.api.Assertions.assertFalse(ids.isEmpty(), "Expected at least one booking ID");
        log.info("PASS: Retrieved {} booking IDs (sample={})", ids.size(), ids.get(0));
    }

    @Test
    @DisplayName("GET /booking/{id} conforms to JSON schema contract")
    void shouldMatchBookingJsonSchema() {
        log.info("START: shouldMatchBookingJsonSchema");
        Integer bookingId = given()
                .spec(ApiClient.defaultSpec())
                .log().ifValidationFails()
            .when()
                .get("/booking")
            .then()
                .log().ifValidationFails()
                .statusCode(200)
                .extract()
                .path("[0].bookingid");

        log.info("Validating JSON schema for bookingId={}", bookingId);
        given()
                .spec(ApiClient.defaultSpec())
                .log().ifValidationFails()
            .when()
                .get("/booking/{id}", bookingId)
            .then()
                .log().ifValidationFails()
                .statusCode(200)
                .body(matchesJsonSchemaInClasspath("schemas/booking-schema.json"));

        log.info("PASS: bookingId={} matched schemas/booking-schema.json", bookingId);
    }

    @Test
    @DisplayName("GET /booking/{invalidId} returns 404 for negative boundary check")
    void shouldReturn404ForMissingBooking() {
        log.info("START: shouldReturn404ForMissingBooking");
        given()
                .spec(ApiClient.defaultSpec())
                .log().ifValidationFails()
            .when()
                .get("/booking/999999999")
            .then()
                .log().ifValidationFails()
                .statusCode(404);

        log.info("PASS: Confirmed HTTP 404 for non-existent booking ID");
    }
}

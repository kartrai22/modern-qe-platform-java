package com.qe.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qe.utils.ConfigManager;
import com.qe.utils.DefectManager;
import com.qe.utils.DefectManager.Action;
import com.qe.utils.DefectManager.DefectResult;
import org.junit.jupiter.api.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in live integration test suite for Jira Cloud REST API v3.
 *
 * Covers 5 end-to-end scenarios against a real Jira project:
 *   1. New failure creates a Bug ticket (CREATED)
 *   2. Exact same failure on the same line is skipped (DUPLICATE_SKIPPED)
 *   3. Different/additional failure on the same line appends a comment (COMMENT_APPENDED)
 *   4. Failure on a different line creates a separate Bug ticket (CREATED, new key)
 *   5. Created Jira Bug is retrievable via REST API with label 'automated-defect' and appended comment
 *
 * Run locally or via GitHub Actions workflow_dispatch (suite=jira-smoke):
 *   mvn test "-Dgroups=jira-smoke"
 */
@Tag("jira-smoke")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class JiraDefectIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(JiraDefectIntegrationTest.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static String baseUrl;
    private static String projectKey;
    private static String email;
    private static String apiToken;
    private static DefectManager manager;

    private static String runId;
    private static String testName;
    private static String primaryIssueKey;
    private static StackTraceElement primaryFrame;
    private static String firstErrorMsg;
    private static String secondErrorMsg;

    @BeforeAll
    static void init() {
        baseUrl = ConfigManager.get("jira.baseUrl", "").replaceAll("/+$", "");
        projectKey = ConfigManager.get("jira.projectKey", "");
        email = ConfigManager.get("jira.email", "");
        apiToken = ConfigManager.get("jira.apiToken", "");
        String issueType = ConfigManager.get("jira.issueType", "Bug");

        Assumptions.assumeTrue(
                !baseUrl.isBlank() && !projectKey.isBlank() && !email.isBlank() && !apiToken.isBlank(),
                "Skipping live Jira integration tests: JIRA_BASE_URL / JIRA_PROJECT_KEY / JIRA_EMAIL / JIRA_API_TOKEN not set"
        );

        manager = new DefectManager(
                Paths.get("target/reports/jira-smoke-fallback.json"),
                "jira",
                baseUrl,
                projectKey,
                email,
                apiToken,
                issueType,
                "",
                ""
        );

        runId = String.valueOf(Instant.now().toEpochMilli());
        testName = "JiraSmokeVerify_" + runId;
        primaryFrame = new StackTraceElement(
                "com.qe.integration.JiraDefectIntegrationTest", testName, "JiraDefectIntegrationTest.java", 99
        );
        firstErrorMsg = "Smoke error A (" + runId + "): expected HTTP 200 but got 500";
        secondErrorMsg = "Smoke error B (" + runId + "): JSON schema mismatch on field totalprice";
    }

    @Test
    @Order(1)
    @DisplayName("TC01: New failure creates a new Bug in Jira")
    void shouldCreateNewBugForFirstFailure() {
        AssertionError error = new AssertionError(firstErrorMsg);
        error.setStackTrace(new StackTraceElement[]{primaryFrame});

        DefectResult result = manager.reportFailure("JiraDefectIntegrationTest", testName, error);
        log.info("TC01 -> action={}, issueKey={}", result.action(), result.defectId());

        assertEquals(Action.CREATED, result.action(), "Expected a new Jira Bug to be created");
        assertTrue(result.defectId().startsWith(projectKey + "-"),
                "Expected Jira key starting with " + projectKey + "-, got " + result.defectId());
        primaryIssueKey = result.defectId();
    }

    @Test
    @Order(2)
    @DisplayName("TC02: Exact same error on same line skips duplicate Bug creation")
    void shouldSkipDuplicateWhenSameErrorOccursOnSameLine() throws InterruptedException {
        assertNotNull(primaryIssueKey, "TC01 must create primaryIssueKey first");
        AssertionError duplicate = new AssertionError(firstErrorMsg);
        duplicate.setStackTrace(new StackTraceElement[]{primaryFrame});

        // Allow brief pause for Jira Cloud JQL search indexing
        DefectResult result = callWithIndexRetry(() ->
                manager.reportFailure("JiraDefectIntegrationTest", testName, duplicate), Action.DUPLICATE_SKIPPED);
        log.info("TC02 -> action={}, issueKey={}", result.action(), result.defectId());

        assertEquals(Action.DUPLICATE_SKIPPED, result.action(), "Expected duplicate failure to be skipped");
        assertEquals(primaryIssueKey, result.defectId(), "Expected match against same Jira Bug key");
    }

    @Test
    @Order(3)
    @DisplayName("TC03: New/additional error on same line appends comment to existing Bug")
    void shouldAppendCommentWhenNewIssueOccursOnSameLine() throws InterruptedException {
        assertNotNull(primaryIssueKey, "TC01 must create primaryIssueKey first");
        AssertionError additional = new AssertionError(secondErrorMsg);
        additional.setStackTrace(new StackTraceElement[]{primaryFrame});

        DefectResult result = callWithIndexRetry(() ->
                manager.reportFailure("JiraDefectIntegrationTest", testName, additional), Action.COMMENT_APPENDED);
        log.info("TC03 -> action={}, issueKey={}", result.action(), result.defectId());

        assertEquals(Action.COMMENT_APPENDED, result.action(), "Expected comment to be appended to existing Jira Bug");
        assertEquals(primaryIssueKey, result.defectId(), "Expected comment on same Jira Bug key");
    }

    @Test
    @Order(4)
    @DisplayName("TC04: Failure on a different line creates a separate Bug ticket")
    void shouldCreateSeparateBugWhenFailureIsOnDifferentLine() {
        assertNotNull(primaryIssueKey, "TC01 must create primaryIssueKey first");
        StackTraceElement differentLineFrame = new StackTraceElement(
                "com.qe.integration.JiraDefectIntegrationTest", testName, "JiraDefectIntegrationTest.java", 150
        );
        AssertionError error = new AssertionError("Smoke error C (" + runId + "): failure on different line 150");
        error.setStackTrace(new StackTraceElement[]{differentLineFrame});

        DefectResult result = manager.reportFailure("JiraDefectIntegrationTest", testName, error);
        log.info("TC04 -> action={}, issueKey={}", result.action(), result.defectId());

        assertEquals(Action.CREATED, result.action(), "Expected a separate Jira Bug for a different failing line");
        assertNotEquals(primaryIssueKey, result.defectId(), "Different line must not collide with TC01 ticket");
    }

    @Test
    @Order(5)
    @DisplayName("TC05: Jira API confirms label, initial error, and appended comment exist on ticket")
    void shouldVerifyTicketContentViaJiraApi() throws Exception {
        assertNotNull(primaryIssueKey, "TC01 must create primaryIssueKey first");
        String auth = "Basic " + Base64.getEncoder()
                .encodeToString((email + ":" + apiToken).getBytes(StandardCharsets.UTF_8));

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/rest/api/3/issue/" + primaryIssueKey + "?fields=labels,description,comment"))
                .header("Authorization", auth)
                .header("Accept", "application/json")
                .GET()
                .build();

        HttpResponse<String> resp = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, resp.statusCode(), "Expected HTTP 200 fetching Jira issue " + primaryIssueKey);

        JsonNode fields = MAPPER.readTree(resp.body()).path("fields");
        String labelsJson = fields.path("labels").toString();
        String descriptionJson = fields.path("description").toString();
        String commentsJson = fields.path("comment").toString();

        assertTrue(labelsJson.contains("automated-defect"), "Expected automated-defect label on " + primaryIssueKey);
        assertTrue(descriptionJson.contains(firstErrorMsg), "Expected initial error in description");
        assertTrue(commentsJson.contains(secondErrorMsg), "Expected appended error in Jira comments");
        log.info("TC05 -> Verified {} has label, initial error, and appended comment", primaryIssueKey);
    }

    private DefectResult callWithIndexRetry(java.util.function.Supplier<DefectResult> action, Action expected)
            throws InterruptedException {
        DefectResult last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            last = action.get();
            if (last.action() == expected) {
                return last;
            }
            log.info("Waiting for Jira JQL indexing (attempt {}/3)...", attempt);
            Thread.sleep(2000L);
        }
        return last;
    }
}

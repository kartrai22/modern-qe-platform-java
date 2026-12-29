package com.qe.utils;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Automated defect manager with deduplication and comment appending.
 *
 * Behavior on test failure:
 * 1. Computes a fingerprint from test class + method + top com.qe stack frame (file & line).
 * 2. Checks for an existing OPEN defect with the same fingerprint:
 *    - None found                          -> CREATES a new defect.
 *    - Found with exact same issue details -> SKIPS (prevents duplicate spam).
 *    - Found with new/additional details   -> APPENDS a comment with the new issue details.
 *
 * Supported providers (defect.provider):
 * - jira   : Jira Cloud REST API v3 (jira.baseUrl, jira.projectKey, jira.email, jira.apiToken)
 * - github : GitHub Issues REST API (github.repository, github.token)
 * - local  : Local JSON tracker (default: target/reports/defects-tracker.json)
 */
public class DefectManager {

    private static final Logger log = LoggerFactory.getLogger(DefectManager.class);
    private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    public enum Action {
        CREATED,
        COMMENT_APPENDED,
        DUPLICATE_SKIPPED
    }

    public record DefectResult(Action action, String defectId, String fingerprint) {
    }

    public static class LocalDefect {
        public String id;
        public String fingerprint;
        public String title;
        public String status;
        public String initialError;
        public String createdAt;
        public List<String> comments = new ArrayList<>();
    }

    private final Path localStorePath;
    private final String provider;

    // Jira config
    private final String jiraBaseUrl;
    private final String jiraProjectKey;
    private final String jiraEmail;
    private final String jiraApiToken;
    private final String jiraIssueType;

    // GitHub config
    private final String githubRepo;
    private final String githubToken;

    private final HttpClient httpClient;

    public DefectManager() {
        this(
                Paths.get(ConfigManager.get("defect.localStore", "target/reports/defects-tracker.json")),
                ConfigManager.get("defect.provider", "local"),
                ConfigManager.get("jira.baseUrl", ""),
                ConfigManager.get("jira.projectKey", ""),
                ConfigManager.get("jira.email", ""),
                ConfigManager.get("jira.apiToken", ""),
                ConfigManager.get("jira.issueType", "Bug"),
                ConfigManager.get("github.repository", ""),
                ConfigManager.get("github.token", "")
        );
    }

    public DefectManager(Path localStorePath, String provider, String githubRepo, String githubToken) {
        this(localStorePath, provider, "", "", "", "", "Bug", githubRepo, githubToken);
    }

    public DefectManager(Path localStorePath, String provider,
                         String jiraBaseUrl, String jiraProjectKey, String jiraEmail,
                         String jiraApiToken, String jiraIssueType,
                         String githubRepo, String githubToken) {
        this.localStorePath = localStorePath;
        this.provider = provider == null ? "local" : provider.trim().toLowerCase();
        this.jiraBaseUrl = trimTrailingSlash(jiraBaseUrl);
        this.jiraProjectKey = jiraProjectKey == null ? "" : jiraProjectKey.trim();
        this.jiraEmail = jiraEmail == null ? "" : jiraEmail.trim();
        this.jiraApiToken = jiraApiToken == null ? "" : jiraApiToken.trim();
        this.jiraIssueType = (jiraIssueType == null || jiraIssueType.isBlank()) ? "Bug" : jiraIssueType.trim();
        this.githubRepo = githubRepo == null ? "" : githubRepo.trim();
        this.githubToken = githubToken == null ? "" : githubToken.trim();
        this.httpClient = HttpClient.newHttpClient();
    }

    public DefectResult reportFailure(String className, String testName, Throwable cause) {
        String errorMessage = (cause != null && cause.getMessage() != null && !cause.getMessage().isBlank())
                ? cause.getMessage().trim()
                : (cause != null ? cause.getClass().getSimpleName() : "Unknown failure");

        String lineLocation = extractProjectLocation(cause);
        String fingerprint = buildFingerprint(className, testName, lineLocation);
        String title = "[Auto-Defect] " + className + " :: " + testName + " (" + lineLocation + ")";
        String detailsBody = buildFailureDetails(className, testName, lineLocation, errorMessage, cause);

        if ("jira".equals(provider) && isJiraConfigured()) {
            try {
                return reportToJira(fingerprint, title, errorMessage, detailsBody);
            } catch (Exception e) {
                log.warn("Jira defect reporting failed ({}); falling back to local tracker", e.getMessage());
            }
        } else if ("jira".equals(provider)) {
            log.warn("defect.provider=jira is set, but jira.baseUrl / jira.projectKey / jira.email / jira.apiToken are incomplete; falling back to local tracker");
        }

        if ("github".equals(provider) && !githubRepo.isBlank() && !githubToken.isBlank()) {
            try {
                return reportToGitHub(fingerprint, title, errorMessage, detailsBody);
            } catch (Exception e) {
                log.warn("GitHub defect reporting failed ({}); falling back to local tracker", e.getMessage());
            }
        }

        return reportToLocalStore(fingerprint, title, errorMessage, detailsBody);
    }

    private boolean isJiraConfigured() {
        return !jiraBaseUrl.isBlank()
                && !jiraProjectKey.isBlank()
                && !jiraEmail.isBlank()
                && !jiraApiToken.isBlank();
    }

    static String extractProjectLocation(Throwable cause) {
        if (cause == null || cause.getStackTrace() == null) {
            return "unknown:0";
        }
        for (StackTraceElement frame : cause.getStackTrace()) {
            if (frame.getClassName().startsWith("com.qe.")) {
                String file = frame.getFileName() != null ? frame.getFileName() : frame.getClassName();
                return file + ":" + frame.getLineNumber();
            }
        }
        StackTraceElement first = cause.getStackTrace().length > 0 ? cause.getStackTrace()[0] : null;
        return first != null ? first.getFileName() + ":" + first.getLineNumber() : "unknown:0";
    }

    static String buildFingerprint(String className, String testName, String lineLocation) {
        return className + "|" + testName + "|" + lineLocation;
    }

    private String buildFailureDetails(String className, String testName, String lineLocation,
                                       String errorMessage, Throwable cause) {
        String excType = cause != null ? cause.getClass().getName() : "UnknownException";
        return """
                Detected: %s
                Suite: %s
                Test: %s
                Location: %s
                Exception: %s

                Issue Details:
                %s
                """.formatted(Instant.now(), className, testName, lineLocation, excType, errorMessage);
    }

    /**
     * Jira Cloud REST API v3 flow:
     * 1. Search open bugs in project matching label "automated-defect" and fingerprint in description.
     * 2. If none found -> create Bug issue with ADF description.
     * 3. If found -> inspect existing description & comments:
     *    - Same error already present -> DUPLICATE_SKIPPED
     *    - New/additional issue details -> append ADF comment
     */
    private DefectResult reportToJira(String fingerprint, String title,
                                      String errorMessage, String detailsBody)
            throws IOException, InterruptedException {
        String authHeader = "Basic " + Base64.getEncoder()
                .encodeToString((jiraEmail + ":" + jiraApiToken).getBytes(StandardCharsets.UTF_8));

        String jql = String.format(
                "project = \"%s\" AND statusCategory != Done AND labels = \"automated-defect\" AND description ~ \"%s\"",
                jiraProjectKey, escapeJql(fingerprint)
        );
        String searchPayload = MAPPER.writeValueAsString(Map.of(
                "jql", jql,
                "maxResults", 1,
                "fields", List.of("summary", "description", "comment")
        ));

        HttpRequest searchReq = HttpRequest.newBuilder()
                .uri(URI.create(jiraBaseUrl + "/rest/api/3/search/jql"))
                .header("Authorization", authHeader)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(searchPayload))
                .build();

        HttpResponse<String> searchResp = httpClient.send(searchReq, HttpResponse.BodyHandlers.ofString());
        if (searchResp.statusCode() >= 400) {
            throw new IOException("Jira JQL search failed with HTTP " + searchResp.statusCode() + ": " + searchResp.body());
        }

        JsonNode issues = MAPPER.readTree(searchResp.body()).path("issues");
        if (!issues.isArray() || issues.isEmpty()) {
            String fullDescription = "defect-key: " + fingerprint + "\n\n" + detailsBody;
            Map<String, Object> fields = Map.of(
                    "project", Map.of("key", jiraProjectKey),
                    "summary", title,
                    "description", toAdfDocument(fullDescription),
                    "issuetype", Map.of("name", jiraIssueType),
                    "labels", List.of("automated-defect")
            );
            String createPayload = MAPPER.writeValueAsString(Map.of("fields", fields));

            HttpRequest createReq = HttpRequest.newBuilder()
                    .uri(URI.create(jiraBaseUrl + "/rest/api/3/issue"))
                    .header("Authorization", authHeader)
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(createPayload))
                    .build();

            HttpResponse<String> createResp = httpClient.send(createReq, HttpResponse.BodyHandlers.ofString());
            if (createResp.statusCode() >= 400) {
                throw new IOException("Jira issue creation failed with HTTP " + createResp.statusCode() + ": " + createResp.body());
            }
            String issueKey = MAPPER.readTree(createResp.body()).path("key").asText();
            log.info("[DEFECT] CREATED Jira {} | {}", issueKey, title);
            return new DefectResult(Action.CREATED, issueKey, fingerprint);
        }

        JsonNode existingIssue = issues.get(0);
        String issueKey = existingIssue.path("key").asText();
        String existingContent = existingIssue.path("fields").toString();

        if (existingContent.contains(errorMessage)) {
            log.info("[DEFECT] DUPLICATE_SKIPPED Jira {} | Same issue already open at {}", issueKey, fingerprint);
            return new DefectResult(Action.DUPLICATE_SKIPPED, issueKey, fingerprint);
        }

        String commentText = "Additional Issue Detected on Same Line (" + fingerprint + "):\n\n" + detailsBody;
        String commentPayload = MAPPER.writeValueAsString(Map.of("body", toAdfDocument(commentText)));

        HttpRequest commentReq = HttpRequest.newBuilder()
                .uri(URI.create(jiraBaseUrl + "/rest/api/3/issue/" + issueKey + "/comment"))
                .header("Authorization", authHeader)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(commentPayload))
                .build();

        HttpResponse<String> commentResp = httpClient.send(commentReq, HttpResponse.BodyHandlers.ofString());
        if (commentResp.statusCode() >= 400) {
            throw new IOException("Jira comment append failed with HTTP " + commentResp.statusCode() + ": " + commentResp.body());
        }
        log.info("[DEFECT] COMMENT_APPENDED Jira {} | Added new issue details on same line", issueKey);
        return new DefectResult(Action.COMMENT_APPENDED, issueKey, fingerprint);
    }

    /**
     * Converts plain text to minimal valid Atlassian Document Format (ADF) required by Jira Cloud REST API v3.
     */
    public static Map<String, Object> toAdfDocument(String text) {
        return Map.of(
                "type", "doc",
                "version", 1,
                "content", List.of(Map.of(
                        "type", "paragraph",
                        "content", List.of(Map.of(
                                "type", "text",
                                "text", text == null ? "" : text
                        ))
                ))
        );
    }

    private synchronized DefectResult reportToLocalStore(String fingerprint, String title,
                                                         String errorMessage, String detailsBody) {
        List<LocalDefect> defects = loadLocalDefects();
        Optional<LocalDefect> existingOpt = defects.stream()
                .filter(d -> "OPEN".equalsIgnoreCase(d.status) && fingerprint.equals(d.fingerprint))
                .findFirst();

        if (existingOpt.isEmpty()) {
            LocalDefect created = new LocalDefect();
            created.id = "DEF-" + (defects.size() + 1);
            created.fingerprint = fingerprint;
            created.title = title;
            created.status = "OPEN";
            created.initialError = errorMessage;
            created.createdAt = Instant.now().toString();
            defects.add(created);
            saveLocalDefects(defects);
            log.info("[DEFECT] CREATED {} | {}", created.id, title);
            return new DefectResult(Action.CREATED, created.id, fingerprint);
        }

        LocalDefect existing = existingOpt.get();
        boolean alreadyRecorded = errorMessage.equals(existing.initialError)
                || existing.comments.stream().anyMatch(c -> c.contains(errorMessage));

        if (alreadyRecorded) {
            log.info("[DEFECT] DUPLICATE_SKIPPED {} | Same issue already open at {}", existing.id, fingerprint);
            return new DefectResult(Action.DUPLICATE_SKIPPED, existing.id, fingerprint);
        }

        existing.comments.add(detailsBody);
        saveLocalDefects(defects);
        log.info("[DEFECT] COMMENT_APPENDED {} | Added new issue details on same line ({})", existing.id, fingerprint);
        return new DefectResult(Action.COMMENT_APPENDED, existing.id, fingerprint);
    }

    private DefectResult reportToGitHub(String fingerprint, String title,
                                        String errorMessage, String detailsBody)
            throws IOException, InterruptedException {
        String marker = "<!-- defect-key: " + fingerprint + " -->";
        String query = URLEncoder.encode(
                "repo:" + githubRepo + " is:issue is:open \"" + fingerprint + "\"",
                StandardCharsets.UTF_8
        );

        HttpRequest searchReq = HttpRequest.newBuilder()
                .uri(URI.create("https://api.github.com/search/issues?q=" + query))
                .header("Authorization", "Bearer " + githubToken)
                .header("Accept", "application/vnd.github+json")
                .GET()
                .build();

        HttpResponse<String> searchResp = httpClient.send(searchReq, HttpResponse.BodyHandlers.ofString());
        if (searchResp.statusCode() >= 400) {
            throw new IOException("GitHub search failed with HTTP " + searchResp.statusCode());
        }

        JsonNode items = MAPPER.readTree(searchResp.body()).path("items");
        if (!items.isArray() || items.isEmpty()) {
            String createBody = MAPPER.writeValueAsString(Map.of(
                    "title", title,
                    "body", marker + "\n\n" + detailsBody,
                    "labels", List.of("automated-defect")
            ));
            HttpRequest createReq = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.github.com/repos/" + githubRepo + "/issues"))
                    .header("Authorization", "Bearer " + githubToken)
                    .header("Accept", "application/vnd.github+json")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(createBody))
                    .build();
            HttpResponse<String> createResp = httpClient.send(createReq, HttpResponse.BodyHandlers.ofString());
            if (createResp.statusCode() >= 400) {
                throw new IOException("GitHub issue creation failed with HTTP " + createResp.statusCode());
            }
            String issueNumber = "#" + MAPPER.readTree(createResp.body()).path("number").asText();
            log.info("[DEFECT] CREATED GitHub Issue {} | {}", issueNumber, title);
            return new DefectResult(Action.CREATED, issueNumber, fingerprint);
        }

        JsonNode issue = items.get(0);
        int issueNumber = issue.path("number").asInt();
        String existingBody = issue.path("body").asText("");
        if (existingBody.contains(errorMessage)) {
            log.info("[DEFECT] DUPLICATE_SKIPPED GitHub Issue #{} | Same issue already open", issueNumber);
            return new DefectResult(Action.DUPLICATE_SKIPPED, "#" + issueNumber, fingerprint);
        }

        String commentJson = MAPPER.writeValueAsString(Map.of(
                "body", "### Additional Issue Detected on Same Line\n\n" + detailsBody
        ));
        HttpRequest commentReq = HttpRequest.newBuilder()
                .uri(URI.create("https://api.github.com/repos/" + githubRepo + "/issues/" + issueNumber + "/comments"))
                .header("Authorization", "Bearer " + githubToken)
                .header("Accept", "application/vnd.github+json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(commentJson))
                .build();
        HttpResponse<String> commentResp = httpClient.send(commentReq, HttpResponse.BodyHandlers.ofString());
        if (commentResp.statusCode() >= 400) {
            throw new IOException("GitHub comment append failed with HTTP " + commentResp.statusCode());
        }
        log.info("[DEFECT] COMMENT_APPENDED GitHub Issue #{} | Added new issue details", issueNumber);
        return new DefectResult(Action.COMMENT_APPENDED, "#" + issueNumber, fingerprint);
    }

    private List<LocalDefect> loadLocalDefects() {
        try {
            if (!Files.exists(localStorePath)) {
                return new ArrayList<>();
            }
            return MAPPER.readValue(Files.readString(localStorePath, StandardCharsets.UTF_8),
                    new TypeReference<>() {});
        } catch (IOException e) {
            log.warn("Could not read local defect store {}; starting fresh", localStorePath);
            return new ArrayList<>();
        }
    }

    private void saveLocalDefects(List<LocalDefect> defects) {
        try {
            if (localStorePath.getParent() != null) {
                Files.createDirectories(localStorePath.getParent());
            }
            Files.writeString(localStorePath, MAPPER.writeValueAsString(defects), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("Failed to persist local defect store {}: {}", localStorePath, e.getMessage());
        }
    }

    private static String trimTrailingSlash(String url) {
        if (url == null) return "";
        String trimmed = url.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private static String escapeJql(String input) {
        return input.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}

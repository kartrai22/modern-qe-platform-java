package com.qe.utils;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeTestExecutionCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.TestWatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Custom JUnit 5 live reporting extension.
 * 1. Prints real-time PASS/FAIL/SKIP status with duration and running totals to the console/log.
 * 2. Regenerates target/reports/live-dashboard.html after every test (auto-refreshes every 3s in a browser).
 */
public class LiveReportExtension implements BeforeTestExecutionCallback, TestWatcher, AfterAllCallback {

    private static final Logger log = LoggerFactory.getLogger(LiveReportExtension.class);
    private static final ExtensionContext.Namespace NAMESPACE = ExtensionContext.Namespace.create(LiveReportExtension.class);
    private static final String START_TIME_KEY = "startTimeMs";
    private static final Path REPORT_PATH = Paths.get("target", "reports", "live-dashboard.html");
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private static final List<TestResultEntry> RESULTS = new CopyOnWriteArrayList<>();
    private static final AtomicInteger PASSED = new AtomicInteger();
    private static final AtomicInteger FAILED = new AtomicInteger();
    private static final AtomicInteger SKIPPED = new AtomicInteger();
    private static final AtomicInteger ABORTED = new AtomicInteger();
    private static final DefectManager DEFECT_MANAGER = new DefectManager();

    private record TestResultEntry(
            String className,
            String testName,
            String status,
            long durationMs,
            String timestamp,
            String errorMessage
    ) {
    }

    @Override
    public void beforeTestExecution(ExtensionContext context) {
        context.getStore(NAMESPACE).put(START_TIME_KEY, System.currentTimeMillis());
    }

    @Override
    public void testSuccessful(ExtensionContext context) {
        record(context, "PASSED", null);
        PASSED.incrementAndGet();
        logSummary("PASSED", context);
        writeHtmlReport(false);
    }

    @Override
    public void testFailed(ExtensionContext context, Throwable cause) {
        String message = cause != null ? cause.getMessage() : "Unknown failure";
        record(context, "FAILED", message);
        FAILED.incrementAndGet();
        if (ConfigManager.isDefectAutoReportEnabled()) {
            String className = context.getTestClass().map(Class::getSimpleName).orElse("Unknown");
            DefectManager.DefectResult defect = DEFECT_MANAGER.reportFailure(className, context.getDisplayName(), cause);
            log.info("[DEFECT] Action={} | ID={} | Key={}", defect.action(), defect.defectId(), defect.fingerprint());
        }
        logSummary("FAILED", context);
        writeHtmlReport(false);
    }

    @Override
    public void testDisabled(ExtensionContext context, Optional<String> reason) {
        record(context, "SKIPPED", reason.orElse("Disabled"));
        SKIPPED.incrementAndGet();
        logSummary("SKIPPED", context);
        writeHtmlReport(false);
    }

    @Override
    public void testAborted(ExtensionContext context, Throwable cause) {
        String message = cause != null ? cause.getMessage() : "Aborted";
        record(context, "ABORTED", message);
        ABORTED.incrementAndGet();
        logSummary("ABORTED", context);
        writeHtmlReport(false);
    }

    @Override
    public void afterAll(ExtensionContext context) {
        writeHtmlReport(true);
        log.info("Live HTML dashboard updated: {}", REPORT_PATH.toAbsolutePath());
    }

    private void record(ExtensionContext context, String status, String error) {
        long start = context.getStore(NAMESPACE).getOrDefault(START_TIME_KEY, Long.class, System.currentTimeMillis());
        long duration = System.currentTimeMillis() - start;
        String className = context.getTestClass().map(Class::getSimpleName).orElse("Unknown");
        RESULTS.add(new TestResultEntry(
                className,
                context.getDisplayName(),
                status,
                duration,
                TIME_FMT.format(Instant.now()),
                error
        ));
    }

    private void logSummary(String status, ExtensionContext context) {
        log.info("[LIVE] {} | {} | Totals -> Passed: {}, Failed: {}, Skipped: {}, Aborted: {}",
                status,
                context.getDisplayName(),
                PASSED.get(),
                FAILED.get(),
                SKIPPED.get(),
                ABORTED.get());
    }

    private synchronized void writeHtmlReport(boolean finalized) {
        try {
            Files.createDirectories(REPORT_PATH.getParent());
            int total = RESULTS.size();
            int pass = PASSED.get();
            int fail = FAILED.get();
            int skip = SKIPPED.get() + ABORTED.get();
            double passRate = total == 0 ? 0.0 : (pass * 100.0) / total;

            StringBuilder rows = new StringBuilder();
            for (TestResultEntry r : RESULTS) {
                String badgeClass = switch (r.status()) {
                    case "PASSED" -> "pass";
                    case "FAILED" -> "fail";
                    default -> "skip";
                };
                String errHtml = (r.errorMessage() != null && !r.errorMessage().isBlank())
                        ? "<div class=\"err\">" + escapeHtml(r.errorMessage()) + "</div>"
                        : "";
                rows.append("<tr>")
                        .append("<td>").append(escapeHtml(r.timestamp())).append("</td>")
                        .append("<td><span class=\"badge ").append(badgeClass).append("\">")
                        .append(r.status()).append("</span></td>")
                        .append("<td>").append(escapeHtml(r.className())).append("</td>")
                        .append("<td>").append(escapeHtml(r.testName())).append(errHtml).append("</td>")
                        .append("<td>").append(r.durationMs()).append(" ms</td>")
                        .append("</tr>\n");
            }

            String refreshTag = finalized ? "" : "<meta http-equiv=\"refresh\" content=\"3\">";
            String stateLabel = finalized ? "Completed" : "Running (auto-refreshes every 3s)";

            String html = """
                    <!DOCTYPE html>
                    <html lang="en">
                    <head>
                      <meta charset="UTF-8">
                      %s
                      <title>Modern QE Live Test Dashboard</title>
                      <style>
                        body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif; background: #0f172a; color: #e2e8f0; margin: 0; padding: 24px; }
                        .header { display: flex; justify-content: space-between; align-items: baseline; margin-bottom: 20px; }
                        h1 { margin: 0; font-size: 22px; }
                        .state { color: #94a3b8; font-size: 13px; }
                        .cards { display: grid; grid-template-columns: repeat(auto-fit, minmax(140px, 1fr)); gap: 12px; margin-bottom: 24px; }
                        .card { background: #1e293b; border-radius: 10px; padding: 16px; border: 1px solid #334155; }
                        .card .label { font-size: 12px; color: #94a3b8; text-transform: uppercase; letter-spacing: 0.05em; }
                        .card .value { font-size: 28px; font-weight: 700; margin-top: 4px; }
                        .pass-txt { color: #4ade80; }
                        .fail-txt { color: #f87171; }
                        .skip-txt { color: #fbbf24; }
                        table { width: 100%%; border-collapse: collapse; background: #1e293b; border-radius: 10px; overflow: hidden; }
                        th, td { text-align: left; padding: 12px 14px; border-bottom: 1px solid #334155; font-size: 14px; }
                        th { background: #0f172a; color: #94a3b8; font-size: 12px; text-transform: uppercase; }
                        .badge { padding: 3px 8px; border-radius: 999px; font-size: 11px; font-weight: 700; }
                        .badge.pass { background: rgba(74, 222, 128, 0.15); color: #4ade80; }
                        .badge.fail { background: rgba(248, 113, 113, 0.15); color: #f87171; }
                        .badge.skip { background: rgba(251, 191, 36, 0.15); color: #fbbf24; }
                        .err { margin-top: 6px; font-size: 12px; color: #fca5a5; font-family: monospace; white-space: pre-wrap; }
                      </style>
                    </head>
                    <body>
                      <div class="header">
                        <h1>Modern QE Platform &mdash; Live Test Dashboard</h1>
                        <div class="state">Status: %s &bull; Updated: %s</div>
                      </div>
                      <div class="cards">
                        <div class="card"><div class="label">Total</div><div class="value">%d</div></div>
                        <div class="card"><div class="label">Passed</div><div class="value pass-txt">%d</div></div>
                        <div class="card"><div class="label">Failed</div><div class="value fail-txt">%d</div></div>
                        <div class="card"><div class="label">Skipped</div><div class="value skip-txt">%d</div></div>
                        <div class="card"><div class="label">Pass Rate</div><div class="value">%.1f%%</div></div>
                      </div>
                      <table>
                        <thead>
                          <tr><th>Time</th><th>Status</th><th>Suite</th><th>Test Case</th><th>Duration</th></tr>
                        </thead>
                        <tbody>
                          %s
                        </tbody>
                      </table>
                    </body>
                    </html>
                    """.formatted(
                    refreshTag,
                    stateLabel,
                    TIME_FMT.format(Instant.now()),
                    total,
                    pass,
                    fail,
                    skip,
                    passRate,
                    rows
            );

            Files.writeString(REPORT_PATH, html, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("Failed to update live HTML dashboard: {}", e.getMessage());
        }
    }

    private static String escapeHtml(String input) {
        return input
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}

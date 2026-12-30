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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Custom JUnit 5 live reporting extension.
 * 1. Prints real-time PASS/FAIL/SKIP status with duration and running totals to the console/log.
 * 2. Regenerates target/reports/live-dashboard.html after every test with SVG donut chart,
 *    suite breakdown bars, KPI cards, live search, and status filter pills.
 */
public class LiveReportExtension implements BeforeTestExecutionCallback, TestWatcher, AfterAllCallback {

    private static final Logger log = LoggerFactory.getLogger(LiveReportExtension.class);
    private static final ExtensionContext.Namespace NAMESPACE = ExtensionContext.Namespace.create(LiveReportExtension.class);
    private static final String START_TIME_KEY = "startTimeMs";
    private static final Path REPORT_PATH = Paths.get("target", "reports", "live-dashboard.html");
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter FULL_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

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
            String errorMessage,
            String defectInfo
    ) {
    }

    @Override
    public void beforeTestExecution(ExtensionContext context) {
        context.getStore(NAMESPACE).put(START_TIME_KEY, System.currentTimeMillis());
    }

    @Override
    public void testSuccessful(ExtensionContext context) {
        record(context, "PASSED", null, null);
        PASSED.incrementAndGet();
        logSummary("PASSED", context);
        writeHtmlReport(false);
    }

    @Override
    public void testFailed(ExtensionContext context, Throwable cause) {
        String message = cause != null ? cause.getMessage() : "Unknown failure";
        String defectInfo = null;
        if (ConfigManager.isDefectAutoReportEnabled()) {
            String className = context.getTestClass().map(Class::getSimpleName).orElse("Unknown");
            DefectManager.DefectResult defect = DEFECT_MANAGER.reportFailure(className, context.getDisplayName(), cause);
            defectInfo = defect.action() + " " + defect.defectId();
            log.info("[DEFECT] Action={} | ID={} | Key={}", defect.action(), defect.defectId(), defect.fingerprint());
        }
        record(context, "FAILED", message, defectInfo);
        FAILED.incrementAndGet();
        logSummary("FAILED", context);
        writeHtmlReport(false);
    }

    @Override
    public void testDisabled(ExtensionContext context, Optional<String> reason) {
        record(context, "SKIPPED", reason.orElse("Disabled"), null);
        SKIPPED.incrementAndGet();
        logSummary("SKIPPED", context);
        writeHtmlReport(false);
    }

    @Override
    public void testAborted(ExtensionContext context, Throwable cause) {
        String message = cause != null ? cause.getMessage() : "Aborted";
        record(context, "ABORTED", message, null);
        ABORTED.incrementAndGet();
        logSummary("ABORTED", context);
        writeHtmlReport(false);
    }

    @Override
    public void afterAll(ExtensionContext context) {
        writeHtmlReport(true);
        log.info("Live HTML dashboard updated: {}", REPORT_PATH.toAbsolutePath());
    }

    private void record(ExtensionContext context, String status, String error, String defectInfo) {
        long start = context.getStore(NAMESPACE).getOrDefault(START_TIME_KEY, Long.class, System.currentTimeMillis());
        long duration = System.currentTimeMillis() - start;
        String className = context.getTestClass().map(Class::getSimpleName).orElse("Unknown");
        RESULTS.add(new TestResultEntry(
                className,
                context.getDisplayName(),
                status,
                duration,
                TIME_FMT.format(Instant.now()),
                error,
                defectInfo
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

            long totalDurationMs = 0L;
            Map<String, int[]> suiteCounts = new LinkedHashMap<>();
            for (TestResultEntry r : RESULTS) {
                totalDurationMs += r.durationMs();
                int[] counts = suiteCounts.computeIfAbsent(r.className(), k -> new int[3]);
                switch (r.status()) {
                    case "PASSED" -> counts[0]++;
                    case "FAILED" -> counts[1]++;
                    default -> counts[2]++;
                }
            }
            long avgDurationMs = total == 0 ? 0L : totalDurationMs / total;

            // SVG Donut math (radius = 52, circumference = 2 * pi * 52 ~= 326.73)
            double circ = 326.73;
            double passLen = total == 0 ? 0 : (pass * circ) / total;
            double failLen = total == 0 ? 0 : (fail * circ) / total;
            double skipLen = total == 0 ? 0 : (skip * circ) / total;

            StringBuilder suiteBars = new StringBuilder();
            for (Map.Entry<String, int[]> e : suiteCounts.entrySet()) {
                int sPass = e.getValue()[0];
                int sFail = e.getValue()[1];
                int sSkip = e.getValue()[2];
                int sTotal = sPass + sFail + sSkip;
                double pPct = sTotal == 0 ? 0 : (sPass * 100.0) / sTotal;
                double fPct = sTotal == 0 ? 0 : (sFail * 100.0) / sTotal;
                double kPct = sTotal == 0 ? 0 : (sSkip * 100.0) / sTotal;
                suiteBars.append("""
                        <div class="suite-row">
                          <div class="suite-meta">
                            <span class="suite-name">%s</span>
                            <span class="suite-stats">%d/%d passed</span>
                          </div>
                          <div class="bar-track">
                            <div class="bar-pass" style="width:%.1f%%"></div>
                            <div class="bar-fail" style="width:%.1f%%"></div>
                            <div class="bar-skip" style="width:%.1f%%"></div>
                          </div>
                        </div>
                        """.formatted(escapeHtml(e.getKey()), sPass, sTotal, pPct, fPct, kPct));
            }

            StringBuilder rows = new StringBuilder();
            for (TestResultEntry r : RESULTS) {
                String badgeClass = switch (r.status()) {
                    case "PASSED" -> "pass";
                    case "FAILED" -> "fail";
                    default -> "skip";
                };
                String defectHtml = (r.defectInfo() != null && !r.defectInfo().isBlank())
                        ? " <span class=\"defect-pill\">" + escapeHtml(r.defectInfo()) + "</span>"
                        : "";
                String errHtml = (r.errorMessage() != null && !r.errorMessage().isBlank())
                        ? "<details class=\"err-box\"><summary>View failure details</summary><pre>"
                        + escapeHtml(r.errorMessage()) + "</pre></details>"
                        : "";
                rows.append("<tr data-status=\"").append(r.status()).append("\">")
                        .append("<td class=\"mono\">").append(escapeHtml(r.timestamp())).append("</td>")
                        .append("<td><span class=\"badge ").append(badgeClass).append("\">")
                        .append(r.status()).append("</span></td>")
                        .append("<td class=\"suite-col\">").append(escapeHtml(r.className())).append("</td>")
                        .append("<td>").append(escapeHtml(r.testName())).append(defectHtml).append(errHtml).append("</td>")
                        .append("<td class=\"mono\">").append(r.durationMs()).append(" ms</td>")
                        .append("</tr>\n");
            }

            String refreshTag = finalized ? "" : "<meta http-equiv=\"refresh\" content=\"3\">";
            String stateClass = finalized ? "done" : "running";
            String stateLabel = finalized ? "Completed" : "Live (auto-refresh 3s)";

            String html = """
                    <!DOCTYPE html>
                    <html lang="en">
                    <head>
                      <meta charset="UTF-8">
                      <meta name="viewport" content="width=device-width, initial-scale=1.0">
                      %s
                      <title>Modern QE Live Test Dashboard</title>
                      <style>
                        :root {
                          --bg: #0b1120; --surface: #111827; --surface-2: #1e293b;
                          --border: #263349; --text: #e2e8f0; --muted: #94a3b8;
                          --pass: #22c55e; --fail: #ef4444; --skip: #f59e0b; --accent: #38bdf8;
                        }
                        * { box-sizing: border-box; }
                        body {
                          margin: 0; padding: 28px; color: var(--text);
                          font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                          background: radial-gradient(circle at top right, #172554 0%%, var(--bg) 45%%);
                          min-height: 100vh;
                        }
                        .wrap { max-width: 1200px; margin: 0 auto; }
                        .header {
                          display: flex; flex-wrap: wrap; justify-content: space-between;
                          align-items: center; gap: 12px; margin-bottom: 24px;
                        }
                        .title h1 { margin: 0; font-size: 24px; letter-spacing: -0.02em; }
                        .title p { margin: 4px 0 0; color: var(--muted); font-size: 13px; }
                        .status-pill {
                          display: inline-flex; align-items: center; gap: 8px;
                          padding: 6px 14px; border-radius: 999px; font-size: 12px; font-weight: 600;
                          background: var(--surface-2); border: 1px solid var(--border);
                        }
                        .dot { width: 8px; height: 8px; border-radius: 50%%; }
                        .dot.done { background: var(--pass); }
                        .dot.running { background: var(--accent); animation: pulse 1.2s infinite; }
                        @keyframes pulse { 0%%,100%%{opacity:1} 50%%{opacity:.35} }
                        .cards {
                          display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
                          gap: 12px; margin-bottom: 20px;
                        }
                        .card {
                          background: rgba(17, 24, 39, 0.9); border: 1px solid var(--border);
                          border-radius: 12px; padding: 16px 18px;
                        }
                        .card .label { font-size: 11px; color: var(--muted); text-transform: uppercase; letter-spacing: .06em; }
                        .card .value { font-size: 28px; font-weight: 700; margin-top: 6px; }
                        .pass-txt { color: var(--pass); } .fail-txt { color: var(--fail); }
                        .skip-txt { color: var(--skip); } .accent-txt { color: var(--accent); }
                        .grid-2 {
                          display: grid; grid-template-columns: 280px 1fr; gap: 16px; margin-bottom: 20px;
                        }
                        @media (max-width: 780px) { .grid-2 { grid-template-columns: 1fr; } }
                        .panel {
                          background: rgba(17, 24, 39, 0.9); border: 1px solid var(--border);
                          border-radius: 12px; padding: 18px;
                        }
                        .panel h2 { margin: 0 0 14px; font-size: 13px; text-transform: uppercase; letter-spacing: .06em; color: var(--muted); }
                        .donut-wrap { display: flex; flex-direction: column; align-items: center; }
                        .donut-center { position: relative; width: 140px; height: 140px; }
                        .donut-text {
                          position: absolute; inset: 0; display: flex; flex-direction: column;
                          align-items: center; justify-content: center;
                        }
                        .donut-text strong { font-size: 26px; }
                        .donut-text span { font-size: 11px; color: var(--muted); }
                        .legend { display: flex; gap: 12px; margin-top: 12px; font-size: 12px; color: var(--muted); }
                        .legend i { display: inline-block; width: 8px; height: 8px; border-radius: 50%%; margin-right: 5px; }
                        .suite-row { margin-bottom: 12px; }
                        .suite-row:last-child { margin-bottom: 0; }
                        .suite-meta { display: flex; justify-content: space-between; font-size: 13px; margin-bottom: 6px; }
                        .suite-name { font-weight: 600; }
                        .suite-stats { color: var(--muted); font-size: 12px; }
                        .bar-track { display: flex; height: 10px; background: var(--surface-2); border-radius: 999px; overflow: hidden; }
                        .bar-pass { background: var(--pass); } .bar-fail { background: var(--fail); } .bar-skip { background: var(--skip); }
                        .toolbar {
                          display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center;
                          gap: 10px; margin-bottom: 12px;
                        }
                        .search {
                          flex: 1; min-width: 220px; padding: 9px 14px; border-radius: 8px;
                          border: 1px solid var(--border); background: var(--surface-2); color: var(--text);
                          font-size: 13px; outline: none;
                        }
                        .filters { display: flex; gap: 6px; flex-wrap: wrap; }
                        .filter-btn {
                          padding: 7px 12px; border-radius: 8px; border: 1px solid var(--border);
                          background: var(--surface-2); color: var(--muted); font-size: 12px; font-weight: 600; cursor: pointer;
                        }
                        .filter-btn.active { background: var(--accent); color: #082f49; border-color: var(--accent); }
                        table { width: 100%%; border-collapse: collapse; background: rgba(17, 24, 39, 0.9); border: 1px solid var(--border); border-radius: 12px; overflow: hidden; }
                        th, td { text-align: left; padding: 12px 14px; border-bottom: 1px solid var(--border); font-size: 13px; vertical-align: top; }
                        th { background: #0f172a; color: var(--muted); font-size: 11px; text-transform: uppercase; letter-spacing: .05em; }
                        tr:hover td { background: rgba(30, 41, 59, 0.45); }
                        .mono { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 12px; color: var(--muted); white-space: nowrap; }
                        .suite-col { font-weight: 600; color: #cbd5e1; white-space: nowrap; }
                        .badge { padding: 3px 9px; border-radius: 999px; font-size: 11px; font-weight: 700; display: inline-block; }
                        .badge.pass { background: rgba(34, 197, 94, .16); color: var(--pass); }
                        .badge.fail { background: rgba(239, 68, 68, .16); color: var(--fail); }
                        .badge.skip { background: rgba(245, 158, 11, .16); color: var(--skip); }
                        .defect-pill {
                          display: inline-block; margin-left: 6px; padding: 2px 8px; border-radius: 6px;
                          background: rgba(56, 189, 248, .16); color: var(--accent); font-size: 11px; font-weight: 600;
                        }
                        .err-box { margin-top: 8px; }
                        .err-box summary { cursor: pointer; font-size: 12px; color: #fca5a5; }
                        .err-box pre {
                          margin: 6px 0 0; padding: 10px; border-radius: 8px; background: #090d16;
                          border: 1px solid #3f1d2e; color: #fecaca; font-size: 12px; white-space: pre-wrap; overflow-x: auto;
                        }
                      </style>
                    </head>
                    <body>
                      <div class="wrap">
                        <div class="header">
                          <div class="title">
                            <h1>Modern QE Platform &mdash; Live Test Dashboard</h1>
                            <p>Playwright Java &bull; Rest Assured &bull; JUnit 5 &bull; Jira Cloud Auto-Defects &bull; Updated %s</p>
                          </div>
                          <div class="status-pill"><span class="dot %s"></span>%s</div>
                        </div>

                        <div class="cards">
                          <div class="card"><div class="label">Total Tests</div><div class="value">%d</div></div>
                          <div class="card"><div class="label">Passed</div><div class="value pass-txt">%d</div></div>
                          <div class="card"><div class="label">Failed</div><div class="value fail-txt">%d</div></div>
                          <div class="card"><div class="label">Skipped</div><div class="value skip-txt">%d</div></div>
                          <div class="card"><div class="label">Pass Rate</div><div class="value accent-txt">%.1f%%</div></div>
                          <div class="card"><div class="label">Total Time</div><div class="value">%.1fs</div></div>
                          <div class="card"><div class="label">Avg / Test</div><div class="value">%dms</div></div>
                        </div>

                        <div class="grid-2">
                          <div class="panel donut-wrap">
                            <h2>Outcome Distribution</h2>
                            <div class="donut-center">
                              <svg width="140" height="140" viewBox="0 0 140 140">
                                <circle cx="70" cy="70" r="52" fill="none" stroke="#1e293b" stroke-width="16"/>
                                <circle cx="70" cy="70" r="52" fill="none" stroke="#22c55e" stroke-width="16"
                                        stroke-dasharray="%.2f %.2f" transform="rotate(-90 70 70)"/>
                                <circle cx="70" cy="70" r="52" fill="none" stroke="#ef4444" stroke-width="16"
                                        stroke-dasharray="%.2f %.2f" stroke-dashoffset="-%.2f" transform="rotate(-90 70 70)"/>
                                <circle cx="70" cy="70" r="52" fill="none" stroke="#f59e0b" stroke-width="16"
                                        stroke-dasharray="%.2f %.2f" stroke-dashoffset="-%.2f" transform="rotate(-90 70 70)"/>
                              </svg>
                              <div class="donut-text">
                                <strong>%.0f%%</strong>
                                <span>PASS RATE</span>
                              </div>
                            </div>
                            <div class="legend">
                              <span><i style="background:#22c55e"></i>Pass %d</span>
                              <span><i style="background:#ef4444"></i>Fail %d</span>
                              <span><i style="background:#f59e0b"></i>Skip %d</span>
                            </div>
                          </div>
                          <div class="panel">
                            <h2>Suite Breakdown</h2>
                            %s
                          </div>
                        </div>

                        <div class="toolbar">
                          <input id="searchBox" class="search" type="text" placeholder="Search test name or suite..." oninput="applyFilters()">
                          <div class="filters">
                            <button class="filter-btn active" onclick="setFilter('ALL', this)">All (%d)</button>
                            <button class="filter-btn" onclick="setFilter('PASSED', this)">Passed (%d)</button>
                            <button class="filter-btn" onclick="setFilter('FAILED', this)">Failed (%d)</button>
                            <button class="filter-btn" onclick="setFilter('SKIPPED', this)">Skipped (%d)</button>
                          </div>
                        </div>

                        <table>
                          <thead>
                            <tr><th>Time</th><th>Status</th><th>Suite</th><th>Test Case</th><th>Duration</th></tr>
                          </thead>
                          <tbody id="resultsBody">
                            %s
                          </tbody>
                        </table>
                      </div>

                      <script>
                        let activeStatus = 'ALL';
                        function setFilter(status, btn) {
                          activeStatus = status;
                          document.querySelectorAll('.filter-btn').forEach(b => b.classList.remove('active'));
                          btn.classList.add('active');
                          applyFilters();
                        }
                        function applyFilters() {
                          const q = document.getElementById('searchBox').value.toLowerCase();
                          document.querySelectorAll('#resultsBody tr').forEach(row => {
                            const st = row.getAttribute('data-status');
                            const statusOk = (activeStatus === 'ALL') || (st === activeStatus) ||
                                             (activeStatus === 'SKIPPED' && st === 'ABORTED');
                            const textOk = row.innerText.toLowerCase().includes(q);
                            row.style.display = (statusOk && textOk) ? '' : 'none';
                          });
                        }
                      </script>
                    </body>
                    </html>
                    """.formatted(
                    refreshTag,
                    FULL_FMT.format(Instant.now()),
                    stateClass,
                    stateLabel,
                    total, pass, fail, skip, passRate,
                    totalDurationMs / 1000.0, avgDurationMs,
                    passLen, circ,
                    failLen, circ, passLen,
                    skipLen, circ, (passLen + failLen),
                    passRate,
                    pass, fail, skip,
                    suiteBars,
                    total, pass, fail, skip,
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

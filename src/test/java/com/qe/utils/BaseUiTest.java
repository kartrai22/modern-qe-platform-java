package com.qe.utils;

import com.microsoft.playwright.*;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Reusable Playwright JUnit 5 base class.
 * Shares one Chromium instance per test class while isolating each test in a fresh BrowserContext.
 */
@ExtendWith(LiveReportExtension.class)
public abstract class BaseUiTest {

    protected final Logger log = LoggerFactory.getLogger(getClass());

    private static Playwright playwright;
    private static Browser browser;

    protected BrowserContext context;
    protected Page page;

    @BeforeAll
    static void launchBrowser() {
        Logger classLog = LoggerFactory.getLogger(BaseUiTest.class);
        boolean headless = ConfigManager.isHeadless();
        classLog.info("Launching Playwright Chromium (headless={})", headless);
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(headless));
    }

    @AfterAll
    static void closeBrowser() {
        Logger classLog = LoggerFactory.getLogger(BaseUiTest.class);
        classLog.info("Closing Playwright Chromium");
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @BeforeEach
    void createContext(TestInfo testInfo) {
        log.info("START: {}", testInfo.getDisplayName());
        context = browser.newContext();
        if (ConfigManager.isTraceEnabled()) {
            context.tracing().start(new Tracing.StartOptions()
                    .setScreenshots(true)
                    .setSnapshots(true)
                    .setSources(true));
        }
        page = context.newPage();
    }

    @AfterEach
    void saveTraceAndClose(TestInfo testInfo) {
        if (ConfigManager.isTraceEnabled()) {
            String safeName = testInfo.getDisplayName().replaceAll("[^a-zA-Z0-9_-]", "_");
            Path tracePath = Paths.get("target/traces/" + safeName + ".zip");
            context.tracing().stop(new Tracing.StopOptions().setPath(tracePath));
            log.info("Saved Playwright trace to {}", tracePath);
        }
        context.close();
    }
}

package com.qe.unit;

import com.qe.utils.DefectManager;
import com.qe.utils.DefectManager.Action;
import com.qe.utils.DefectManager.DefectResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("unit")
public class DefectManagerTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("Creates new defect, skips exact duplicate, and appends comment for new issue on same line")
    void shouldHandleCreateSkipAndAppendCommentOnSameLine() {
        Path store = tempDir.resolve("defects-tracker.json");
        DefectManager manager = new DefectManager(store, "local", "", "");

        StackTraceElement sameLineFrame = new StackTraceElement(
                "com.qe.ui.SauceDemoSmokeTest", "shouldLoginSuccessfully", "SauceDemoSmokeTest.java", 42
        );

        AssertionError firstError = new AssertionError("Expected text 'Products' but was 'Login'");
        firstError.setStackTrace(new StackTraceElement[]{sameLineFrame});

        // 1. First failure -> creates a new defect
        DefectResult created = manager.reportFailure("SauceDemoSmokeTest", "shouldLoginSuccessfully", firstError);
        assertEquals(Action.CREATED, created.action());
        assertEquals("DEF-1", created.defectId());

        // 2. Exact same line + exact same message -> skipped (no duplicate noise)
        AssertionError duplicateError = new AssertionError("Expected text 'Products' but was 'Login'");
        duplicateError.setStackTrace(new StackTraceElement[]{sameLineFrame});
        DefectResult skipped = manager.reportFailure("SauceDemoSmokeTest", "shouldLoginSuccessfully", duplicateError);
        assertEquals(Action.DUPLICATE_SKIPPED, skipped.action());
        assertEquals("DEF-1", skipped.defectId());

        // 3. Same line + DIFFERENT/additional issue details -> appends comment to DEF-1
        AssertionError additionalError = new AssertionError("Expected 6 inventory items but found 0 (API 503)");
        additionalError.setStackTrace(new StackTraceElement[]{sameLineFrame});
        DefectResult appended = manager.reportFailure("SauceDemoSmokeTest", "shouldLoginSuccessfully", additionalError);
        assertEquals(Action.COMMENT_APPENDED, appended.action());
        assertEquals("DEF-1", appended.defectId());
    }

    @Test
    @DisplayName("Builds valid Atlassian Document Format (ADF) payload for Jira Cloud v3")
    void shouldBuildValidJiraAdfDocument() {
        Map<String, Object> adf = DefectManager.toAdfDocument("Auto-defect test body");
        assertEquals("doc", adf.get("type"));
        assertEquals(1, adf.get("version"));
    }
}

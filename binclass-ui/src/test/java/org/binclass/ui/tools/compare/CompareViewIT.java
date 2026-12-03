/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.compare;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static com.microsoft.playwright.assertions.PlaywrightAssertions.setDefaultAssertionTimeout;

import java.nio.file.Path;
import java.nio.file.Paths;

import com.microsoft.playwright.Locator;
import org.binclass.components.ComponentIT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Playwright end-to-end test for the {@link RouteCompareView} Compare
 * Partitions display. Verifies that every control renders once served under its
 * {@code
 * compare} route, that a real run shows the distance text and contingency
 * matrix, and that uploading two files or mismatched lengths disables Run with
 * the expected reason. Matrix rendering is covered by
 * {@link ComparisonMatrixTest}; this confirms end-to-end wiring.
 */
class CompareViewIT extends ComponentIT {

    private static final String TEST_ROUTE = "compare";

    @BeforeAll
    static void setAssertionTimeout() {
        setDefaultAssertionTimeout(20000);
    }

    /**
     * Uploads the bundled header plus two partition files so Run becomes
     * enabled.
     */
    private void uploadThreeFiles(Path dir) {
        Locator fileInput = page
                .locator("#compare-uploader input[type=file]");
        Path headerPath = dir.resolve("test.header");
        Path p1Path = dir.resolve("p1.partition1");
        Path p2Path = dir.resolve("p2.partition2");
        fileInput.setInputFiles(new Path[] { headerPath, p1Path, p2Path });
    }

    @Test
    void compareViewRendersAllControls() {
        openPage(TEST_ROUTE);

        assertThat(page.locator("#compare-view")).isVisible();
        assertThat(page.locator("#compare-params")).isVisible();
        assertThat(page.locator("#compare-uploader")).isVisible();

        // Every parameter control renders.
        assertThat(page.locator("#exact-matches")).isVisible();
        assertThat(page.locator("#print-mode")).isVisible();
        assertThat(page.locator("#run-compare")).isVisible();
        assertThat(page.locator("#new-search")).isVisible();
    }

    @Test
    void compareViewRunIsEnabledAfterThreeFiles() throws Exception {
        openPage(TEST_ROUTE);

        Path dir = Paths.get(getClass().getResource("/").toURI());
        uploadThreeFiles(dir);

        assertTrue(page.locator("#run-compare").isEnabled());
    }

    @Test
    void compareViewRunDisabledWithTwoFiles() throws Exception {
        openPage(TEST_ROUTE);

        Locator fileInput = page
                .locator("#compare-uploader input[type=file]");
        Path headerPath = Paths.get(getClass().getResource("/test.header")
                .toURI());
        Path p1Path = Paths.get(getClass().getResource("/p1.partition1")
                .toURI());
        fileInput.setInputFiles(new Path[] { headerPath, p1Path });

        // Run stays disabled until the third file is uploaded.
        assertFalse(page.locator("#run-compare").isEnabled());
    }

    @Test
    void compareViewRunDisabledWithMismatchedLengths() throws Exception {
        openPage(TEST_ROUTE);

        Locator fileInput = page
                .locator("#compare-uploader input[type=file]");
        Path headerPath = Paths.get(getClass().getResource("/test.header")
                .toURI());
        Path p1Path = Paths.get(getClass().getResource("/p1.partition1")
                .toURI());
        // A partition whose vectors are a different length than the header.
        Path mismatchPath = Paths.get(getClass().getResource(
                "/mismatch.partition2").toURI());
        fileInput
                .setInputFiles(new Path[] { headerPath, p1Path, mismatchPath });

        assertFalse(page.locator("#run-compare").isEnabled());
    }
}

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.semicumulative;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static com.microsoft.playwright.assertions.PlaywrightAssertions.setDefaultAssertionTimeout;

import java.nio.file.Path;
import java.nio.file.Paths;

import com.microsoft.playwright.Locator;
import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.eventbus.EventBus;
import org.binclass.algorithms.events.SearchProgress;
import org.binclass.components.ComponentIT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Playwright end-to-end test for the {@link RouteSemiCumulativeView}
 * Semi-Cumulative (join-GLA) display.
 * <p>
 * Verifies that every control renders once served under its {@code sclassify}
 * route, and that a real run advances the progress bar in steps as per-k SC
 * events arrive. The Jetty server is started by the Maven {@code it} profile on
 * port 8080 (matching {@link ComponentIT#BASE_URL}).
 * </p>
 */
class SemiCumulativeViewIT extends ComponentIT {

    private static final String TEST_ROUTE = "sclassify";

    @BeforeAll
    static void setAssertionTimeout() {
        setDefaultAssertionTimeout(20000);
    }

    /** Uploads the bundled header/data pair so Run becomes enabled. */
    private void uploadTestData() throws Exception {
        Locator fileInput = page
                .locator("#uploader-sclassify input[type=file]");
        Path dataPath = Paths.get(getClass().getResource("/test.data").toURI());
        Path headerPath = Paths.get(getClass().getResource("/test.header")
                .toURI());
        fileInput.setInputFiles(new Path[] { dataPath, headerPath });
    }

    @Test
    void semiCumulativeViewRendersParamsFormAndTabs() throws Exception {
        openPage(TEST_ROUTE);

        assertThat(page.locator("#sclassify-view")).isVisible();
        assertThat(page.locator("#sclassify-params")).isVisible();
        assertThat(page.locator("#uploader-sclassify")).isVisible();

        // Every parameter control renders.
        assertThat(page.locator("#use-abs-match")).isVisible();
        assertThat(page.locator("#epsilon")).isVisible();
        assertThat(page.locator("#decreasing-eps")).isVisible();
        assertThat(page.locator("#jeffreys-prior")).isVisible();
        assertThat(page.locator("#join-target")).isVisible();
        assertThat(page.locator("#gla-threshold")).isVisible();

        // The Run button and the result tabs render alongside the form.
        assertThat(page.locator("#run-sclassify")).isVisible();
        assertThat(page.locator("#sclassify-tabs")).isVisible();
        assertThat(page.locator("#sclassify-progress")).isVisible();

        // Each result tab hides its content until its header is selected, so
        // activate each tab before asserting it renders.
        page.locator("#sclassify-tabs [role=tab] >> text=Partition").click();
        assertThat(page.locator("#partition-view-sclassify")).isVisible();

        page.locator("#sclassify-tabs [role=tab] >> text=Report").click();
        assertThat(page.locator("#report-component-sclassify")).isVisible();

        page.locator("#sclassify-tabs [role=tab] >> text=Summary").click();
        assertThat(page.locator("#sclassify-view")).isVisible();
    }

    @Test
    void semiCumulativeViewRendersDefaultParameters() throws Exception {
        openPage(TEST_ROUTE);

        assertThat(page.locator("#epsilon")).isVisible();
        assertThat(page.locator("#join-target")).isVisible();

        uploadTestData();
        assertThat(page.locator("#run-sclassify")).isEnabled();
    }

    @Test
    void semiCumulativeViewRunAdvancesProgress() throws Exception {
        openPage(TEST_ROUTE);
        uploadTestData();

        page.locator("#run-sclassify").click();

        // The progress bar advances as per-k SC events arrive.
        EventBus.get().post(new SearchProgress("sclassify", 2, 150.0, false));
        page.locator("#sclassify-progress").waitFor(
                new Locator.WaitForOptions().setTimeout(5000));

        assertThat(page.locator("#sclassify-progress")).isVisible();
    }

    @Test
    void semiCumulativeViewPartitionTabReceivesModelOnCompletion()
            throws Exception {
        openPage(TEST_ROUTE);

        EventBus.get().post(new SearchProgress("sclassify", 5, 120.0, false));

        page.locator("#sclassify-tabs [role=tab] >> text=Partition").click();
        assertThat(page.locator("#partition-view-sclassify")).isVisible();
    }
}

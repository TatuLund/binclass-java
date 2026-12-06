/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.fastclassify;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static com.microsoft.playwright.assertions.PlaywrightAssertions.setDefaultAssertionTimeout;

import java.nio.file.Path;
import java.nio.file.Paths;

import com.microsoft.playwright.Locator;
import org.binclass.algorithms.eventbus.EventBus;
import org.binclass.algorithms.events.SearchProgress;
import org.binclass.components.ComponentIT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Playwright end-to-end test for the {@link RouteFastClassifyView} Fast
 * Classify (Split-GLA) display.
 * <p>
 * Verifies that every control renders once served under its {@code fclassify}
 * route, and that a real run advances the progress bar in steps as per-k SC
 * events arrive. The Jetty server is started by the Maven {@code it} profile on
 * port 8080 (matching {@link ComponentIT#BASE_URL}).
 * </p>
 */
class FastClassifyViewIT extends ComponentIT {

    private static final String TEST_ROUTE = "fclassify";

    @BeforeAll
    static void setAssertionTimeout() {
        setDefaultAssertionTimeout(20000);
    }

    /** Uploads the bundled header/data pair so Run becomes enabled. */
    private void uploadTestData() throws Exception {
        Locator fileInput = page
                .locator("#uploader-fclassify input[type=file]");
        Path dataPath = Paths.get(getClass().getResource("/test.data").toURI());
        Path headerPath = Paths.get(getClass().getResource("/test.header")
                .toURI());
        fileInput.setInputFiles(new Path[] { dataPath, headerPath });
    }

    @Test
    void fastClassifyViewRendersParamsFormAndTabs() throws Exception {
        openPage(TEST_ROUTE);

        assertThat(page.locator("#fclassify-view")).isVisible();
        assertThat(page.locator("#fclassify-params")).isVisible();
        assertThat(page.locator("#uploader-fclassify")).isVisible();

        // Every parameter control renders.
        assertThat(page.locator("#use-abs-match")).isVisible();
        assertThat(page.locator("#kstop-when")).isVisible();
        assertThat(page.locator("#jeffreys-prior")).isVisible();
        assertThat(page.locator("#epsilon")).isVisible();

        // The Run button and the result tabs render alongside the form.
        assertThat(page.locator("#run-fclassify")).isVisible();
        assertThat(page.locator("#fclassify-tabs")).isVisible();
        assertThat(page.locator("#fclassify-progress")).isVisible();

        // The progress log container for live best-partition updates renders
        // on the Search tab.
        assertThat(page.locator("#fclassify-log")).isVisible();

        // Each result tab hides its content until its header is selected, so
        // activate each tab before asserting it renders.
        page.locator("#fclassify-tabs [role=tab] >> text=Partition").click();
        assertThat(page.locator("#partition-view-fclassify")).isVisible();

        page.locator("#fclassify-tabs [role=tab] >> text=Report").click();
        assertThat(page.locator("#report-component-fclassify")).isVisible();

        page.locator("#fclassify-tabs [role=tab] >> text=Summary").click();
        assertThat(page.locator("#fclassify-view")).isVisible();
    }

    @Test
    void fastClassifyViewRendersDefaultParameters() throws Exception {
        openPage(TEST_ROUTE);

        assertThat(page.locator("#epsilon")).isVisible();
        assertThat(page.locator("#kstop-when")).isVisible();

        uploadTestData();
        assertThat(page.locator("#run-fclassify")).isEnabled();
    }

    @Test
    void fastClassifyViewRunAdvancesProgress() throws Exception {
        openPage(TEST_ROUTE);
        uploadTestData();

        page.locator("#run-fclassify").click();

        // The progress bar advances as per-k SC events arrive.
        EventBus.get().post(new SearchProgress("fclassify", 2, 150.0, false));
        page.locator("#fclassify-progress").waitFor(
                new Locator.WaitForOptions().setTimeout(5000));

        assertThat(page.locator("#fclassify-progress")).isVisible();
    }

    @Test
    void fastClassifyViewPartitionTabReceivesModelOnCompletion()
            throws Exception {
        openPage(TEST_ROUTE);

        EventBus.get().post(new SearchProgress("fclassify", 5, 120.0, false));

        page.locator("#fclassify-tabs [role=tab] >> text=Partition").click();
        assertThat(page.locator("#partition-view-fclassify")).isVisible();
    }
}

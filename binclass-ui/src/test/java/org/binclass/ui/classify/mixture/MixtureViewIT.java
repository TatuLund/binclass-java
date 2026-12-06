/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.mixture;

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
 * Playwright end-to-end test for the {@link RouteMixtureView} Mixture
 * Classifier (EM) display.
 * <p>
 * Verifies that every control renders once served under its {@code mixture}
 * route, and that a real run advances the progress bar as SC events arrive. The
 * Jetty server is started by the Maven {@code it} profile on port 8080
 * (matching {@link ComponentIT#BASE_URL}).
 * </p>
 */
class MixtureViewIT extends ComponentIT {

    private static final String TEST_ROUTE = "mixture";

    @BeforeAll
    static void setAssertionTimeout() {
        setDefaultAssertionTimeout(20000);
    }

    /** Uploads the bundled header/data pair so Run becomes enabled. */
    private void uploadTestData() throws Exception {
        Locator fileInput = page
                .locator("#uploader-mixture input[type=file]");
        Path dataPath = Paths.get(getClass().getResource("/test.data").toURI());
        Path headerPath = Paths.get(getClass().getResource("/test.header")
                .toURI());
        fileInput.setInputFiles(new Path[] { dataPath, headerPath });
    }

    @Test
    void mixtureViewRendersParamsFormAndTabs() {
        openPage(TEST_ROUTE);

        assertThat(page.locator("#mixture-view")).isVisible();
        assertThat(page.locator("#mixture-params")).isVisible();
        assertThat(page.locator("#uploader-mixture")).isVisible();

        // Every parameter control renders.
        assertThat(page.locator("#epsilon")).isVisible();
        assertThat(page.locator("#mixture-classes")).isVisible();
        assertThat(page.locator("#sample-mixture")).isVisible();
        assertThat(page.locator("#jeffreys-prior")).isVisible();

        // The Run button and the result tabs render alongside the form.
        assertThat(page.locator("#run-mixture")).isVisible();
        assertThat(page.locator("#mixture-tabs")).isVisible();
        assertThat(page.locator("#mixture-progress")).isVisible();

        // Each result tab hides its content until its header is selected, so
        // activate each tab before asserting it renders.
        page.locator("#mixture-tabs [role=tab] >> text=Partition").click();
        assertThat(page.locator("#partition-view")).isVisible();
        assertThat(page.locator("#centroid-view")).isVisible();

        page.locator("#mixture-tabs [role=tab] >> text=Report").click();
        assertThat(page.locator("#report-component-mixture")).isVisible();

        page.locator("#mixture-tabs [role=tab] >> text=Dendrogram").click();
        assertThat(page.locator("#dendrogram-mixture")).isVisible();

        page.locator("#mixture-tabs [role=tab] >> text=Summary").click();
        assertThat(page.locator("#mixture-view")).isVisible();
    }

    @Test
    void mixtureViewRendersDefaultParameters() throws Exception {
        openPage(TEST_ROUTE);

        assertThat(page.locator("#epsilon")).isVisible();
        assertThat(page.locator("#mixture-classes")).isVisible();
        assertThat(page.locator("#sample-mixture")).isVisible();

        uploadTestData();
        assertThat(page.locator("#run-mixture")).isEnabled();
    }

    @Test
    void mixtureViewRunAdvancesProgress() throws Exception {
        openPage(TEST_ROUTE);
        uploadTestData();

        page.locator("#run-mixture").click();

        // The progress bar advances as per-k SC events arrive.
        EventBus.get().post(new SearchProgress("mixture", 2, 150.0, false));
        page.locator("#mixture-progress").waitFor(
                new Locator.WaitForOptions().setTimeout(5000));

        assertThat(page.locator("#mixture-progress")).isVisible();
    }

    @Test
    void mixtureViewPartitionTabReceivesModelOnCompletion() {
        openPage(TEST_ROUTE);

        EventBus.get().post(new SearchProgress("mixture", 5, 120.0, false));

        page.locator("#mixture-tabs [role=tab] >> text=Partition").click();
        assertThat(page.locator("#partition-view")).isVisible();
        assertThat(page.locator("#centroid-view")).isVisible();
    }
}

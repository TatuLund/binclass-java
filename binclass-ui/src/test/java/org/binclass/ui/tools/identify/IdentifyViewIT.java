/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.identify;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static com.microsoft.playwright.assertions.PlaywrightAssertions.setDefaultAssertionTimeout;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.microsoft.playwright.Download;
import com.microsoft.playwright.Locator;
import org.binclass.components.ComponentIT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Playwright end-to-end test for the {@link RouteIdentifyView} Identify nearest
 * centroid display. Verifies that every control renders once served under its
 * {@code identify} route, that the distance-type select offers all three
 * metrics, that a real three-file run populates the partition tab and the run
 * log, that the download anchor produces an {@code identify.partition} file,
 * and that the dendrogram tab can generate a tree after a result exists.
 */
class IdentifyViewIT extends ComponentIT {

    private static final String TEST_ROUTE = "identify";

    @BeforeAll
    static void setAssertionTimeout() {
        setDefaultAssertionTimeout(20000);
    }

    /**
     * Uploads the identify fixture triple (8-bit header and data paired with
     * the single-set centroid log) so Run becomes enabled.
     */
    private void uploadIdentifyTriple() throws Exception {
        Locator fileInput = page
                .locator("#identify-uploader input[type=file]");
        Path dir = Paths.get(getClass().getResource("/").toURI());
        Path headerPath = dir.resolve("identify.header");
        Path dataPath = dir.resolve("identify.data");
        Path centroidsPath = dir.resolve("identify.centroids");
        fileInput.setInputFiles(new Path[] { headerPath, dataPath,
                centroidsPath });
    }

    /** Uploads the triple, runs the classification and waits for the log. */
    private void runIdentify() throws Exception {
        uploadIdentifyTriple();

        // Server-side upload validation is asynchronous, so clicking Run only
        // once the button is actionable would be racy; the button enables by
        // itself, and the locator click waits for it (with a generous
        // timeout because the dev server validates uploads on demand).
        page.locator("#run-identify")
                .click(new Locator.ClickOptions().setTimeout(60000));

        page.locator("#identify-log")
                .waitFor(new Locator.WaitForOptions().setTimeout(10000));
    }

    @Test
    void identifyViewRendersAllControls() {
        openPage(TEST_ROUTE);

        assertThat(page.locator("#identify-view")).isVisible();
        assertThat(page.locator("#identify-params")).isVisible();
        assertThat(page.locator("#identify-uploader")).isVisible();
        assertThat(page.locator("#identify-k")).isVisible();
        assertThat(page.locator("#epsilon")).isVisible();
        assertThat(page.locator("#distance-type")).isVisible();
        assertThat(page.locator("#run-identify")).isVisible();
        assertThat(page.locator("#new-search")).isVisible();
        assertThat(page.locator("#identify-tabs")).isVisible();
    }

    @Test
    void distanceTypeSelectOffersAllMetrics() {
        openPage(TEST_ROUTE);

        page.locator("#distance-type").click();
        // Only the overlay items carry role=option; the select's own
        // value display renders a role-less vaadin-select-item with the
        // currently selected label.
        assertThat(page
                .locator("vaadin-select-item[role=option] >> text=Shannon"))
                .isVisible();
        assertThat(page
                .locator("vaadin-select-item[role=option] >> text=Hamming"))
                .isVisible();
        assertThat(page.locator(
                "vaadin-select-item[role=option] >> text=Mean squared distance"))
                .isVisible();
    }

    @Test
    void identifyViewRunIsEnabledAfterThreeFiles() throws Exception {
        openPage(TEST_ROUTE);

        Locator fileInput = page
                .locator("#identify-uploader input[type=file]");
        Path dir = Paths.get(getClass().getResource("/").toURI());
        Path headerPath = dir.resolve("identify.header");
        Path dataPath = dir.resolve("identify.data");
        Path centroidsPath = dir.resolve("identify.centroids");
        fileInput.setInputFiles(new Path[] { headerPath, dataPath,
                centroidsPath });

        // File validation is asynchronous on the server side (and the dev
        // server may compile on demand), so poll until Run becomes enabled
        // with a generous deadline instead of asserting immediately.
        long deadline = System.currentTimeMillis() + 60000;
        while (System.currentTimeMillis() < deadline
                && !page.locator("#run-identify").isEnabled()) {
            page.waitForTimeout(250);
        }
        assertThat(page.locator("#run-identify")).isEnabled();
    }

    @Test
    void identifyViewRealRunShowsPartitionAndLog() throws Exception {
        openPage(TEST_ROUTE);
        runIdentify();

        // The run log records the classification outcome.
        assertThat(page.locator("#identify-log")).containsText("Classified");

        // The partition tab renders the two induced clusters.
        page.locator("#identify-tabs [role=tab] >> text=Partition").click();
        assertThat(page.locator("#partition-view")).isVisible();
        assertThat(page.locator("#identify-log")).containsText("2 cluster");
    }

    @Test
    void identifyViewDownloadAnchorProducesPartitionFile() throws Exception {
        openPage(TEST_ROUTE);
        runIdentify();

        // The partition tab is selected by default, exposing the download
        // anchor; clicking it streams the classified partition.
        CompletableFuture<Download> downloaded = new CompletableFuture<>();
        page.onDownload(downloaded::complete);
        page.locator("#identify-download").click();
        try {
            // The dev server may compile on demand and stream the partition
            // slowly on a cold first request, so allow a generous window.
            Download download = downloaded.get(30, TimeUnit.SECONDS);
            org.junit.jupiter.api.Assertions.assertEquals("identify.partition",
                    download.suggestedFilename());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("download interrupted", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new AssertionError("no download produced", e);
        }
    }

    @Test
    void identifyViewDendrogramTabGeneratesTreeAfterRun() throws Exception {
        openPage(TEST_ROUTE);
        runIdentify();

        page.locator("#identify-tabs [role=tab] >> text=Dendrogram").click();
        assertThat(page.locator("#generate-tree-identify")).isEnabled();

        page.locator("#generate-tree-identify").click();
        // The tree renders its node circles into the dendrogram container
        // once the background generation completes.
        page.locator("#dendrogram-identify svg circle")
                .waitFor(new Locator.WaitForOptions().setTimeout(10000));
    }
}
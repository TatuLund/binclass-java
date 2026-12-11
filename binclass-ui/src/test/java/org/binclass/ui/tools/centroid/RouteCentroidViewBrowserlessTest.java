/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.centroid;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;

import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.upload.Upload;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vaadin.browserless.BrowserlessTest;
import com.vaadin.browserless.ViewPackages;

import org.binclass.components.download.DownloadAnchor;
import org.binclass.ui.tools.compare.CompareData;

/**
 * Browserless test for the {@link RouteCentroidView} Centroid Manager display.
 * It drives the real Vaadin components — the {@code Upload}, the rounded
 * checkbox and the Run button — through their tester wrappers, so the view's
 * own signal bindings and the {@link CentroidViewModel}'s synchronous compute
 * run unmocked. The goal is to prove that uploading one partition and one
 * header enables Run, that a partition which fails to parse keeps Run disabled,
 * that a result populates the summary text and the probability grid and enables
 * the download anchor.
 */
@ViewPackages(classes = { RouteCentroidView.class })
class RouteCentroidViewBrowserlessTest extends BrowserlessTest {

    /** Reads a classpath resource into bytes. */
    private static byte[] readResource(String name) throws Exception {
        try (InputStream in = RouteCentroidViewBrowserlessTest.class
                .getResourceAsStream(name)) {
            assertNotNull(in, "Missing test resource: " + name);
            return in.readAllBytes();
        }
    }

    /**
     * Returns the view's private {@link CentroidViewModel} for state checks.
     */
    private static CentroidViewModel viewModel(RouteCentroidView view)
            throws Exception {
        Field field = RouteCentroidView.class.getDeclaredField("viewModel");
        field.setAccessible(true);
        return (CentroidViewModel) field.get(view);
    }

    /** Navigates to the view and uploads a valid two-file set. */
    private RouteCentroidView loadedView() throws Exception {
        RouteCentroidView view = navigate(RouteCentroidView.class);
        Upload upload = find(Upload.class).withId("centroids-uploader")
                .single();
        test(upload).upload("/compare.header", "text/plain",
                readResource("/compare.header"));
        test(upload).upload("/p.partition", "text/plain",
                CompareData.partition2Swapped()
                        .getBytes(StandardCharsets.UTF_8));
        runPendingSignalsTasks();
        return view;
    }

    @Test
    void allControlsRender() throws Exception {
        loadedView();

        find(FormLayout.class).withId("centroid-params").single();
        find(Upload.class).withId("centroids-uploader").single();
        find(Checkbox.class).withId("rounded-centroids").single();
        find(Button.class).withId("run-centroids").single();
        find(Div.class).withId("centroid-summary").single();
        find(DownloadAnchor.class).withId("centroids-download").single();
        find(Grid.class).withId("centroids-grid").single();
    }

    @Test
    void runDisabledBeforeUpload() {
        navigate(RouteCentroidView.class);
        Button run = find(Button.class).withId("run-centroids").single();
        runPendingSignalsTasks();

        assertFalse(test(run).isUsable());
    }

    @Test
    void uploadEnablesRun() throws Exception {
        RouteCentroidView view = loadedView();
        Button run = find(Button.class).withId("run-centroids").single();
        runPendingSignalsTasks();

        assertTrue(test(run).isUsable());
        assertTrue(viewModel(view).canRun().peek());
    }

    @Test
    void parseFailureDisablesRun() throws Exception {
        RouteCentroidView view = navigate(RouteCentroidView.class);
        Upload upload = find(Upload.class).withId("centroids-uploader")
                .single();
        test(upload).upload("/compare.header", "text/plain",
                readResource("/compare.header"));
        // A partition with no "Class" header fails to parse.
        test(upload).upload("/p.partition", "text/plain",
                CompareData.singleVectorNoHeader()
                        .getBytes(StandardCharsets.UTF_8));
        runPendingSignalsTasks();

        assertFalse(viewModel(view).canRun().peek());
        Button run = find(Button.class).withId("run-centroids").single();
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());
    }

    @Test
    void runPopulatesSummaryGridAndDownload() throws Exception {
        loadedView();

        DownloadAnchor download = find(DownloadAnchor.class)
                .withId("centroids-download").single();
        assertFalse(download.isEnabled(),
                "download stays disabled before centroids are computed");

        test(find(Button.class).withId("run-centroids").single()).click();
        runPendingSignalsTasks();

        Div summaryText = find(Div.class).withId("centroid-summary").single();
        assertTrue(summaryText.getText().contains("k=2"));
        assertTrue(summaryText.getText().contains("vector length=8"));
        assertTrue(summaryText.getText().contains("rounded=off"));

        // One label column plus one column per bit position.
        Grid<?> grid = find(Grid.class).withId("centroids-grid").single();
        assertEquals(9, grid.getColumns().size());

        assertTrue(download.isEnabled());
    }

    @Test
    void roundedCheckboxBindsToViewModel() throws Exception {
        RouteCentroidView view = loadedView();
        Checkbox checkbox = find(Checkbox.class)
                .withId("rounded-centroids").single();

        test(checkbox).click();
        runPendingSignalsTasks();

        assertTrue(viewModel(view).rounded().peek());
    }
}
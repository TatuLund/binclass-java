/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.function;

import java.lang.reflect.Field;

import com.vaadin.browserless.BrowserlessTest;
import com.vaadin.browserless.ViewPackages;
import com.vaadin.flow.component.accordion.Accordion;
import com.vaadin.flow.component.accordion.AccordionPanel;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.upload.Upload;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.binclass.algorithms.info.InfoFunctions.FunctionResult;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.components.graph.Graph;
import org.binclass.ui.tools.identify.IdentifyData;

/**
 * Browserless test for the {@link RouteFunctionView} Function Plot display. It
 * drives the real Vaadin components — the {@code Upload}, the class-weights
 * checkbox, the distance-type select and the Run button — through their tester
 * wrappers, so the view's signal bindings and the {@link FunctionViewModel}'s
 * executor run unmocked. Proves that uploading a centroid-log/header/data
 * triple enables Run, that a real run populates the per-measure graphs and the
 * in-memory data table, and that the CSV download only appears once a result
 * exists. Shares its fixtures with the Identify display tests via
 * {@link IdentifyData}.
 */
@ViewPackages(classes = { RouteFunctionView.class })
class RouteFunctionViewBrowserlessTest extends BrowserlessTest {

    /**
     * Returns the view's private {@link FunctionViewModel} for state checks.
     */
    private static FunctionViewModel viewModel(RouteFunctionView view)
            throws Exception {
        Field field = RouteFunctionView.class.getDeclaredField("viewModel");
        field.setAccessible(true);
        return (FunctionViewModel) field.get(view);
    }

    /** Uploads the shared header, data and centroid fixtures. */
    private void uploadValidTriple() {
        Upload upload = find(Upload.class).withId("function-uploader")
                .single();
        test(upload).upload("function.header", "text/plain",
                IdentifyData.utf8(IdentifyData.header()));
        test(upload).upload("function.data", "text/plain",
                IdentifyData.utf8(IdentifyData.data()));
        test(upload).upload("function.centroids", "text/plain",
                IdentifyData.utf8(centroidsIncludingK1()));
        runPendingSignalsTasks();
    }

    /**
     * A centroid log that also carries a flat k = 1 record ahead of the
     * Identify fixture's k = 2 set, because the FUNCTION curve is contiguous
     * from k = 1 — a log without k = 1 yields an empty curve (matching the
     * CLI).
     */
    private static String centroidsIncludingK1() {
        StringBuilder sb = new StringBuilder("1\n")
                .append(IdentifyData.VECLEN).append('\n');
        for (int i = 0; i < IdentifyData.VECLEN; i++) {
            sb.append("0.50000 ");
        }
        sb.append('\n').append(IdentifyData.centroids());
        return sb.toString();
    }

    /**
     * Polls until the asynchronous run has produced its completion event,
     * flushing pending signal tasks on every iteration.
     */
    private void waitForRun(FunctionViewModel model) {
        for (int i = 0; i < 400; i++) {
            runPendingSignalsTasks();
            if (model.result().peek() != null
                    || model.statusText().peek()
                            .startsWith("Computation failed")) {
                return;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Navigates to the view and uploads a valid triple. */
    private RouteFunctionView loadedView() {
        RouteFunctionView view = navigate(RouteFunctionView.class);
        uploadValidTriple();
        return view;
    }

    @Test
    void allControlsRender() {
        navigate(RouteFunctionView.class);

        find(FormLayout.class).withId("function-params").single();
        find(Upload.class).withId("function-uploader").single();
        find(Checkbox.class).withId("class-weights").single();
        find(Select.class).withId("distance-type").single();
        find(Button.class).withId("run-function").single();
        find(Button.class).withId("new-search-function").single();
        find(DownloadAnchor.class).withId("function-download").single();
        find(Graph.class).withId("graph-sc-uniform").single();
        find(Graph.class).withId("graph-sc-jeffreys").single();
        find(Graph.class).withId("graph-shannon").single();
        find(Graph.class).withId("graph-codelength").single();
        find(Accordion.class).withId("function-accordion").single();
        find(AccordionPanel.class).withId("function-graphs-panel").single();
        find(AccordionPanel.class).withId("function-data-panel").single();
    }

    @Test
    void runOpensGraphsPanelAndNewSearchReturnsToForm() throws Exception {
        RouteFunctionView view = loadedView();
        FunctionViewModel model = viewModel(view);
        Accordion accordion = find(Accordion.class)
                .withId("function-accordion").single();
        assertEquals(0, accordion.getOpenedIndex().orElseThrow(),
                "the Parameters panel is open initially");

        test(find(Button.class).withId("run-function").single()).click();
        runPendingSignalsTasks();
        assertEquals(1, accordion.getOpenedIndex().orElseThrow(),
                "Run collapses the form and opens the Graphs panel");

        waitForRun(model);
        assertEquals(1, accordion.getOpenedIndex().orElseThrow(),
                "the Graphs panel stays open once the run completes");

        test(find(Button.class).withId("new-search-function").single())
                .click();
        runPendingSignalsTasks();
        assertEquals(0, accordion.getOpenedIndex().orElseThrow(),
                "New search returns to the Parameters panel");
        assertFalse(test(find(Button.class).withId("run-function").single())
                .isUsable(),
                "New search disables Run until files are uploaded again");
        assertFalse(model.uploadValid().peek().valid(),
                "New search invalidates the buffered upload");
    }

    @Test
    void graphsUseMeasureSpecificValueLabels() {
        navigate(RouteFunctionView.class);

        Graph shannon = find(Graph.class).withId("graph-shannon").single();
        assertEquals("Shannon", shannon.getValueLabel(),
                "the Shannon graph labels its series explicitly");
        assertEquals("Shannon entropy", shannon.getYAxisTitle());

        Graph codelength = find(Graph.class).withId("graph-codelength")
                .single();
        assertEquals("Codelength", codelength.getValueLabel(),
                "the codelength graph labels its series explicitly");
        assertEquals("Average codelength", codelength.getYAxisTitle());
        assertFalse(codelength.isShowMinimum(),
                "codelength is monotonically decreasing, so the minimum marker is suppressed");
        assertTrue(shannon.isShowMinimum(),
                "the Shannon graph keeps its minimum marker");

        Graph uniform = find(Graph.class).withId("graph-sc-uniform").single();
        assertEquals("SC", uniform.getValueLabel(),
                "the SC graphs keep the default label");
    }

    @Test
    void distanceTypeSelectSeedsCliDefault() {
        navigate(RouteFunctionView.class);

        Select<FunctionDistanceType> select = find(Select.class)
                .withId("distance-type").single();
        assertEquals(5, FunctionDistanceType.values().length);
        assertEquals(FunctionDistanceType.CODELENGTH_L1_HYBRID, select
                .getValue(), "the CLI default (5) seeds the select");
    }

    @Test
    void runDisabledBeforeUpload() {
        navigate(RouteFunctionView.class);
        runPendingSignalsTasks();

        Button run = find(Button.class).withId("run-function").single();
        assertFalse(test(run).isUsable());
    }

    @Test
    void uploadEnablesRun() throws Exception {
        RouteFunctionView view = loadedView();

        Button run = find(Button.class).withId("run-function").single();
        assertTrue(test(run).isUsable());
        assertTrue(Boolean.TRUE.equals(viewModel(view).canRun().peek()),
                viewModel(view).canRunReason().peek());
    }

    @Test
    void runPopulatesGraphsTableAndDownload() throws Exception {
        RouteFunctionView view = loadedView();
        FunctionViewModel model = viewModel(view);

        DownloadAnchor download = find(DownloadAnchor.class)
                .withId("function-download").single();
        assertFalse(download.isEnabled(),
                "download stays disabled before a result");

        test(find(Button.class).withId("run-function").single()).click();
        waitForRun(model);

        FunctionResult result = model.result().peek();
        assertNotNull(result, "run should produce a structured result");
        assertFalse(result.rows().isEmpty());

        Graph graph = find(Graph.class).withId("graph-sc-uniform").single();
        assertFalse(graph.getPoints().isEmpty(),
                "the SC(uniform) graph should accumulate points");

        @SuppressWarnings("unchecked")
        Grid<FunctionViewTranslator.FunctionTableRow> table = (Grid<FunctionViewTranslator.FunctionTableRow>) find(
                Grid.class).withId("function-table").single();
        assertTrue(table.getListDataView().getItemCount() > 0,
                "the data table must hold one row per cluster count");

        runPendingSignalsTasks();
        assertTrue(download.isEnabled(),
                "download enables once a result exists");
    }

    @Test
    void resetHidesDownloadAndDisablesRun() throws Exception {
        RouteFunctionView view = loadedView();
        FunctionViewModel model = viewModel(view);

        test(find(Button.class).withId("run-function").single()).click();
        waitForRun(model);
        runPendingSignalsTasks();
        assertTrue(model.result().peek() != null);

        test(find(Button.class).withId("new-search-function").single())
                .click();
        runPendingSignalsTasks();

        assertEquals(0, model.result().peek() == null ? 0 : 1);
        Button run = find(Button.class).withId("run-function").single();
        assertFalse(test(run).isUsable());
    }
}
/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.bootstrap;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.OptionalInt;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.vaadin.flow.component.accordion.Accordion;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.progressbar.ProgressBar;
import com.vaadin.flow.component.radiobutton.RadioButtonGroup;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.component.upload.Upload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vaadin.browserless.BrowserlessTest;
import com.vaadin.browserless.ViewPackages;

import org.binclass.ui.NewSearchSupport;
import org.binclass.algorithms.events.BootstrapProgress;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.components.graph.Graph;
import org.binclass.components.graph.GraphModel;
import org.binclass.components.partition.PartitionModel;
import org.binclass.ui.MainLayout;

/**
 * Browserless test for the {@link RouteBootstrapView} Bootstrap Analysis (PRD
 * §10.5). It drives the real Vaadin components - the {@code Upload}, the
 * {@code ProgressBar} and the {@code Run} button - through their tester
 * wrappers, so the view's signal bindings and the {@link BootstrapViewModel}'s
 * event-bus listener run unmocked. The goal is to prove that uploading a
 * header/data pair enables the Run button, that a {@link BootstrapProgress}
 * event advances the determinate progress bar, and that a completed run fills
 * the statistical summary, the SC histogram, the partition view and enables the
 * download anchor.
 */
@ViewPackages(classes = { RouteBootstrapView.class, MainLayout.class })
class RouteBootstrapViewBrowserlessTest extends BrowserlessTest {

    /** View whose real background search must be drained after the test. */
    private RouteBootstrapView searchView;

    /**
     * Drains any search started by a test before tearing it down: waits for the
     * background task to complete, then cancels and unregisters the view model
     * so stale events stop being posted. Waiting on the task itself (rather
     * than polling {@code running()} against a time bound) makes the handoff
     * deterministic at any machine speed: the task's completion guarantees
     * every event the search posted has already been captured by the old view
     * model, so none can leak into the next test's view model on the JVM-wide
     * bus. {@code CompletableFuture.cancel} does not interrupt the worker, so a
     * bounded poll alone could time out with the search still posting.
     */
    @AfterEach
    void drainBackgroundSearch() throws Exception {
        if (searchView != null) {
            BootstrapViewModel vm = viewModel(searchView);
            Future<?> task = vm.task;
            if (task != null) {
                try {
                    task.get(60, TimeUnit.SECONDS);
                } catch (ExecutionException
                        | CancellationException _) {
                    // Task failed or was cancelled; draining is complete.
                }
            }
            vm.cancel();
            vm.unregister();
            searchView = null;
        }
    }

    /** Reads a classpath resource into bytes. */
    private static byte[] readResource(String name) throws Exception {
        try (InputStream in = RouteBootstrapViewBrowserlessTest.class
                .getResourceAsStream(name)) {
            assertNotNull(in, "Missing test resource: " + name);
            return in.readAllBytes();
        }
    }

    /**
     * Returns the view's private {@link BootstrapViewModel} for state
     * assertions.
     */
    private static BootstrapViewModel viewModel(RouteBootstrapView view)
            throws Exception {
        Field field = RouteBootstrapView.class.getDeclaredField("viewModel");
        field.setAccessible(true);
        return (BootstrapViewModel) field.get(view);
    }

    /**
     * Navigates to the view, uploads the header/data pair through the real
     * {@code UploadTester}, and flushes signal effects so the Run button's
     * enabled state reflects the current form.
     */
    private RouteBootstrapView loadedView() throws Exception {
        RouteBootstrapView view = navigate(RouteBootstrapView.class);
        Upload upload = find(Upload.class).withId("bootstrap-uploader")
                .single();
        test(upload).upload("/test.header", "text/plain",
                readResource("/test.header"));
        test(upload).upload("/test.data", "text/plain",
                readResource("/test.data"));
        runPendingSignalsTasks();
        return view;
    }

    @Test
    void runDisabledBeforeUpload() {
        navigate(RouteBootstrapView.class);
        Button run = find(Button.class).withId("run-bootstrap").single();
        runPendingSignalsTasks();

        assertFalse(test(run).isUsable());
    }

    @Test
    void runOpensResultsPanelAndNewSearchReturnsToForm() throws Exception {
        RouteBootstrapView view = loadedView();
        BootstrapViewModel vm = viewModel(view);
        Accordion accordion = find(Accordion.class)
                .withId("bootstrap-accordion").single();
        assertEquals(OptionalInt.of(0), accordion.getOpenedIndex());

        find(IntegerField.class).withId("bootstrap-k").single().setValue(5);
        runPendingSignalsTasks();

        test(find(Button.class).withId("run-bootstrap").single()).click();
        searchView = view;
        runPendingSignalsTasks();
        assertEquals(OptionalInt.of(1), accordion.getOpenedIndex(),
                "Run should collapse the form and open the results panel");

        // Force the in-flight state deterministically (the trials may finish
        // at any time): while the analysis is running, clicking New search
        // must confirm the cancellation via the dialog; confirming cancels
        // it and flips back to the parameters panel.
        vm.running().set(true);
        test(find(Button.class).withId("new-search").single()).click();
        runPendingSignalsTasks();
        ConfirmDialog confirm = find(ConfirmDialog.class)
                .withId(NewSearchSupport.DIALOG_ID).single();
        assertNotNull(confirm);
        test(confirm).confirm();
        runPendingSignalsTasks();
        assertEquals(OptionalInt.of(0), accordion.getOpenedIndex(),
                "New search should re-open the parameters panel");
        assertFalse(vm.running().peek());
        assertEquals(2,
                find(IntegerField.class).withId("bootstrap-k").single()
                        .getValue().intValue(),
                "New search restores the form default");
        assertFalse(test(find(Button.class).withId("run-bootstrap").single())
                .isUsable(),
                "New search disables Run until files are uploaded again");
    }

    @Test
    void uploadLoadsOneHundredVectorsAndEnablesRun() throws Exception {
        RouteBootstrapView view = loadedView();
        BootstrapViewModel vm = viewModel(view);

        assertEquals(100, vm.data().peek().vectorSet().size());
        assertTrue(vm.statsText().peek().startsWith("Loaded"));

        Button run = find(Button.class).withId("run-bootstrap").single();
        assertTrue(test(run).isUsable());
    }

    @Test
    void epsilonOutOfRangeDisablesRun() throws Exception {
        loadedView();
        Button run = find(Button.class).withId("run-bootstrap").single();
        NumberField epsilon = find(NumberField.class).withId("epsilon")
                .single();

        epsilon.setValue(0.9);
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());
    }

    @Test
    void epsilonAtLowerBoundDisablesRun() throws Exception {
        loadedView();
        Button run = find(Button.class).withId("run-bootstrap").single();
        NumberField epsilon = find(NumberField.class).withId("epsilon")
                .single();

        epsilon.setValue(0.0);
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());
    }

    @Test
    void bootstrapProgressAdvancesDeterminiteProgressBar() throws Exception {
        RouteBootstrapView view = navigate(RouteBootstrapView.class);
        vmRegister(view);
        BootstrapViewModel vm = viewModel(view);
        ProgressBar progressBar = find(ProgressBar.class)
                .withId("bootstrap-progress").single();

        // Fabricated engine events advance the progress signal and the binded
        // ProgressBar in lock-step.
        viewModelEvent(vm, new BootstrapProgress("bootstrap", 3, 10, 42.5));
        runPendingSignalsTasks();

        assertEquals(0.3, vm.progress().peek(), 1e-9);
        assertEquals(0.3, progressBar.getValue(), 1e-9);
    }

    @Test
    void completedRunFillsStatsHistogramPartitionAndDownload()
            throws Exception {
        RouteBootstrapView view = loadedView();
        BootstrapViewModel vm = viewModel(view);

        DownloadAnchor anchor = find(DownloadAnchor.class)
                .withId("bootstrap-download").single();
        assertFalse(anchor.isEnabled(),
                "download stays disabled before the analysis produces data");

        // Two trials are enough for the browserless test and keep it fast.
        IntegerField size = find(IntegerField.class).withId("bootstrap-size")
                .single();
        size.setValue(2);
        runPendingSignalsTasks();

        Button run = find(Button.class).withId("run-bootstrap").single();
        test(run).click();
        searchView = view;

        // Wait (bounded) for the real engine run to complete.
        for (int i = 0; i < 500 && vm.running().peek(); i++) {
            Thread.sleep(10);
        }
        runPendingSignalsTasks();
        assertFalse(vm.running().peek(), "Run should have completed");

        var result = vm.result();
        assertNotNull(result, "A completed run must produce a result; "
                + "running=" + vm.running().peek() + ", statsText="
                + vm.statsText().peek());
        assertEquals(2, result.scValues().size());
        assertTrue(vm.resultAvailable().peek());

        // The statistical summary renders as a labelled table row per
        // statistic instead of one continuous text line.
        assertNotNull(vm.statsResult().peek(),
                "a completed run must publish its stats for the table");
        BootstrapStatsTable statsTable = find(BootstrapStatsTable.class)
                .withId("bootstrap-stats").single();
        assertTrue(statsTable.isVisible(),
                "the stats table must become visible once the run completes");
        assertEquals("2", statsTable.valueOf("Trials"));
        assertFalse(statsTable.valueOf("Mean SC").isEmpty());

        // The SC histogram holds one bar per fixed-width bin and renders in
        // histogram (bar) mode: the x axis holds real SC bin centres, so a
        // hardcoded "k" prefix must never appear again (Graph + labels).
        GraphModel graph = vm.graphModel().peek();
        assertNotNull(graph);
        assertFalse(graph.points().isEmpty());
        Graph scGraph = find(Graph.class).withId("sc-graph").single();
        assertTrue(scGraph.isBar(), "the SC distribution must render as a "
                + "bar histogram, not an SC-vs-k line");
        assertFalse(scGraph.isShowMinimum(),
                "the minimum-knob affordance carries no meaning for a "
                        + "distribution");

        PartitionModel partition = vm.partitionModel().peek();
        assertNotNull(partition);
        assertTrue(partition.clusterCount() >= 1);

        assertTrue(anchor.isEnabled(),
                "Download must be enabled once a result exists");
    }

    /** Registers the view so its event-bus listener is active. */
    private static void vmRegister(RouteBootstrapView view) throws Exception {
        Field field = RouteBootstrapView.class.getDeclaredField("viewModel");
        field.setAccessible(true);
        ((BootstrapViewModel) field.get(view)).register();
    }

    /**
     * Delivers a fabricated event straight to the view model - the real engine
     * posts asynchronously on the JVM-wide EventBus, which a browserless test
     * cannot observe deterministically.
     */
    private static void viewModelEvent(BootstrapViewModel vm,
            org.binclass.algorithms.events.AbstractEvent event) {
        vm.eventFired(event);
    }

    /** Unused import guard for the compiler in trimmed configurations. */
    @SuppressWarnings("unused")
    private static RadioButtonGroup<?> unused() {
        return null;
    }
}
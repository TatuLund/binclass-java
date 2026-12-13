/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.semicumulative;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.component.upload.UploadTester;
import com.vaadin.flow.component.sidenav.SideNav;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vaadin.browserless.BrowserlessTest;
import com.vaadin.browserless.ViewPackages;
import org.junit.jupiter.api.AfterEach;

import org.binclass.ui.NewSearchSupport;
import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.events.PartitionResult;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.components.tree.Tree;
import org.binclass.components.tree.TreeModel;

import org.binclass.ui.MainLayout;

/**
 * Browserless test for the {@link RouteSemiCumulativeView} Semi-Cumulative
 * (join-GLA) display. It drives the real Vaadin components — the {@code Upload}
 * and the {@code Run} button — through their tester wrappers, so the view's own
 * signal bindings and the {@link SemiCumulativeViewModel}'s event-bus listener
 * run unmocked. The goal is to prove that uploading a header/data pair enables
 * the Run button, that clicking it starts a search, and that the Generate
 * dendrogram button stays disabled until a result arrives.
 */
@ViewPackages(classes = { RouteSemiCumulativeView.class })
class RouteSemiCumulativeViewBrowserlessTest extends BrowserlessTest {

    /**
     * The view whose Run click started a real background search, drained in
     * {@link #drainBackgroundSearch()} so its in-flight events cannot leak
     * through the JVM-wide event bus into the next test's view model.
     */
    private RouteSemiCumulativeView searchView;

    /**
     * Drains any search started by a test before tearing it down: waits for the
     * background search's task to complete, then cancels and unregisters the
     * view model so stale events stop being posted. Waiting on the task itself
     * (rather than polling {@code running()} against a time bound) is what
     * makes the handoff deterministic on slow machines: the task's completion
     * guarantees every event the search posted has already been captured by the
     * old view model, so none can leak into the next test's view model on the
     * JVM-wide bus. {@code CompletableFuture.cancel} does not interrupt the
     * worker, so the bounded poll alone could time out with the search still
     * posting.
     */
    @AfterEach
    void drainBackgroundSearch() throws Exception {
        if (searchView != null) {
            SemiCumulativeViewModel vm = viewModel(searchView);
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
        try (InputStream in = RouteSemiCumulativeViewBrowserlessTest.class
                .getResourceAsStream(name)) {
            assertNotNull(in, "Missing test resource: " + name);
            return in.readAllBytes();
        }
    }

    /**
     * Returns the view's private {@link SemiCumulativeViewModel} for state
     * assertions.
     */
    private static SemiCumulativeViewModel viewModel(
            RouteSemiCumulativeView view) throws Exception {
        Field field = RouteSemiCumulativeView.class
                .getDeclaredField("viewModel");
        field.setAccessible(true);
        return (SemiCumulativeViewModel) field.get(view);
    }

    /** Selects the Dendrogram tab so its button is visible in MockedUI. */
    private void selectDendrogramTab(RouteSemiCumulativeView view)
            throws Exception {
        Field tabs = RouteSemiCumulativeView.class.getDeclaredField("semiTabs");
        tabs.setAccessible(true);
        ((com.vaadin.flow.component.tabs.TabSheet) tabs.get(view))
                .setSelectedIndex(4);
    }

    /**
     * Navigates to the view, uploads the header/data pair through the real
     * {@link UploadTester}, and flushes signal effects so the Run button's
     * enabled state reflects the current form.
     */
    private RouteSemiCumulativeView loadedView() throws Exception {
        RouteSemiCumulativeView view = navigate(RouteSemiCumulativeView.class);
        Upload upload = find(Upload.class).withId("uploader-sclassify")
                .single();
        test(upload).upload("/test.header", "text/plain",
                readResource("/test.header"));
        test(upload).upload("/test.data", "text/plain",
                readResource("/test.data"));
        runPendingSignalsTasks();
        return view;
    }

    @Test
    void uploadEnablesRunAndClickStartsSearch() throws Exception {
        RouteSemiCumulativeView view = loadedView();
        SemiCumulativeViewModel vm = viewModel(view);
        FormLayout formLayout = find(FormLayout.class)
                .withId("sclassify-params")
                .single();

        assertEquals(100, vm.data().peek().vectorSet().size());
        assertTrue(vm.statusText().peek().startsWith("Loaded"));

        Button run = find(Button.class).withId("run-sclassify").single();
        assertTrue(test(run).isUsable());

        test(run).click();
        searchView = view;
        assertTrue(vm.running().peek());
        assertFalse(formLayout.isVisible());
    }

    @Test
    void runDisabledBeforeUpload() {
        navigate(RouteSemiCumulativeView.class);
        Button run = find(Button.class).withId("run-sclassify").single();
        runPendingSignalsTasks();

        assertFalse(test(run).isUsable());
    }

    @Test
    void epsilonOutOfRangeDisablesRunButDecreasingReenables() throws Exception {
        loadedView();
        Button run = find(Button.class).withId("run-sclassify").single();
        NumberField epsilon = find(NumberField.class).withId("epsilon")
                .single();
        Checkbox decreasing = find(
                Checkbox.class).withId("decreasing-eps").single();

        epsilon.setValue(0.9);
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());

        test(decreasing).check();
        runPendingSignalsTasks();
        assertTrue(test(run).isUsable());

        test(decreasing).uncheck();
        epsilon.setValue(0.3);
        runPendingSignalsTasks();
        assertTrue(test(run).isUsable());
    }

    @Test
    void joinTargetBelowTwoDisablesRun() throws Exception {
        loadedView();
        Button run = find(Button.class).withId("run-sclassify").single();

        IntegerField joinTarget = find(
                IntegerField.class).withId("join-target").single();
        joinTarget.setValue(1);
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());

        joinTarget.setValue(2);
        runPendingSignalsTasks();
        assertTrue(test(run).isUsable());
    }

    @Test
    void generateDendrogramButtonDisabledUntilCompleteEnabledOnCompletion()
            throws Exception {
        RouteSemiCumulativeView view = navigate(RouteSemiCumulativeView.class);
        selectDendrogramTab(view);
        Button generateTree = find(Button.class)
                .withId("generate-tree-sclassify").single();
        runPendingSignalsTasks();

        assertFalse(test(generateTree).isUsable());

        SemiCumulativeViewModel vm = viewModel(view);
        Partition partition = new Partition(2, 4);
        partition.addElement(1, new BinaryVector(new int[] { 0, 1, 1 }, 3));
        partition.addElement(1, new BinaryVector(new int[] { 1, 1, 0 }, 3));
        partition.addElement(2, new BinaryVector(new int[] { 1, 0, 0 }, 3));

        PartitionResult result = new PartitionResult(1, 42.5, 2,
                new double[] { Double.NaN, 50.0, 42.5 }, new int[] { 0, 1, 2 },
                partition, new InfiniteCentroids(2, 3));
        vm.eventFired(new SearchBestPartition("sclassify", result));
        runPendingSignalsTasks();

        assertTrue(test(generateTree).isUsable());

        test(generateTree).click();
        TreeModel model = null;
        for (int i = 0; i < 100 && model == null; i++) {
            Thread.sleep(10);
            model = vm.treeModel().peek();
        }

        assertNotNull(model, "treeModel should be populated after clicking");
        assertEquals(3, model.nodes().size());
    }

    @Test
    void treeComponentFromUIReceivesModelAfterGeneration() throws Exception {
        RouteSemiCumulativeView view = navigate(RouteSemiCumulativeView.class);
        selectDendrogramTab(view);
        SemiCumulativeViewModel vm = viewModel(view);

        Partition partition = new Partition(2, 4);
        partition.addElement(1, new BinaryVector(new int[] { 0, 1, 1 }, 3));
        partition.addElement(1, new BinaryVector(new int[] { 1, 1, 0 }, 3));
        partition.addElement(2, new BinaryVector(new int[] { 1, 0, 0 }, 3));

        PartitionResult result = new PartitionResult(1, 42.5, 2,
                new double[] { Double.NaN, 50.0, 42.5 }, new int[] { 0, 1, 2 },
                partition, new InfiniteCentroids(2, 3));
        vm.eventFired(new SearchBestPartition("sclassify", result));

        // The Tree component is found directly from the UI by its id and bound
        // to the view model's treeModel signal.
        Tree tree = find(Tree.class).withId("dendrogram-sclassify").single();
        runPendingSignalsTasks();

        // Before generation the bound tree has no nodes of its own; after
        // clicking Generate dendrogram it reflects the flattened model.
        test(generateTree()).click();
        for (int i = 0; i < 100 && tree.getNodes().isEmpty(); i++) {
            Thread.sleep(10);
            runPendingSignalsTasks();
        }

        assertFalse(tree.getNodes().isEmpty(),
                "bound Tree should receive the generated model");
    }

    private Button generateTree() {
        return find(Button.class).withId("generate-tree-sclassify").single();
    }

    private RouteSemiCumulativeView viewWithRunningSearch() throws Exception {
        RouteSemiCumulativeView view = navigate(RouteSemiCumulativeView.class);
        UI.getCurrent().add(new MainLayout());
        viewModel(view).running().set(true);
        return view;
    }

    @Test
    void confirmDialogAppearsWhenNavigatingAwayWhileRunning() throws Exception {
        viewWithRunningSearch();

        test(sideNav()).clickItem("Semi-Cumulative");
        runPendingSignalsTasks();

        ConfirmDialog dialog = find(ConfirmDialog.class).single();
        assertNotNull(dialog);
    }

    @Test
    void confirmResumesNavigationAndCancelsSearch() throws Exception {
        RouteSemiCumulativeView view = viewWithRunningSearch();
        SemiCumulativeViewModel vm = viewModel(view);

        test(sideNav()).clickItem("Semi-Cumulative");
        runPendingSignalsTasks();

        ConfirmDialog dialog = find(ConfirmDialog.class).single();
        assertNotNull(dialog);

        test(dialog).confirm();
        runPendingSignalsTasks();

        assertEquals(false, vm.running().peek());
    }

    @Test
    void cancelKeepsSearchRunningAndStaysInView() throws Exception {
        RouteSemiCumulativeView view = viewWithRunningSearch();
        SemiCumulativeViewModel vm = viewModel(view);

        test(sideNav()).clickItem("Semi-Cumulative");
        runPendingSignalsTasks();

        ConfirmDialog dialog = find(ConfirmDialog.class).single();
        assertNotNull(dialog);

        test(dialog).cancel();
        runPendingSignalsTasks();

        assertEquals(true, vm.running().peek());
    }

    private SideNav sideNav() {
        return find(SideNav.class).withId("sidenav").single();
    }

    /**
     * New search returns the view to its initial state: the uploaded files are
     * discarded (Run disables until they are uploaded again) and every form
     * field snaps back to its default.
     */
    @Test
    void newSearchRestoresInitialFormState() throws Exception {
        RouteSemiCumulativeView view = loadedView();
        SemiCumulativeViewModel vm = viewModel(view);
        IntegerField field = find(IntegerField.class)
                .withId("join-target").single();
        var original = field.getValue();
        field.setValue(original + 3);
        runPendingSignalsTasks();

        // New search lives in the Summary tab content, and the
        // TabSheet only keeps the selected panel attached, so run
        // a search first, select the Summary tab, then click.
        test(find(Button.class).withId("run-sclassify").single()).click();
        runPendingSignalsTasks();
        Field tabsField = RouteSemiCumulativeView.class
                .getDeclaredField("semiTabs");
        tabsField.setAccessible(true);
        ((com.vaadin.flow.component.tabs.TabSheet) tabsField.get(view))
                .setSelectedIndex(5);
        runPendingSignalsTasks();
        // Force the in-flight state deterministically (the real search may
        // finish at any time): while a run is in flight, clicking New search
        // must confirm the cancellation via the dialog before resetting.
        vm.running().set(true);
        test(find(Button.class).withId("new-search").single()).click();
        runPendingSignalsTasks();
        ConfirmDialog confirm = find(ConfirmDialog.class)
                .withId(NewSearchSupport.DIALOG_ID).single();
        assertNotNull(confirm);
        test(confirm).confirm();
        runPendingSignalsTasks();

        assertNull(vm.data().peek(),
                "New search discards the uploaded data");
        assertFalse(vm.uploadValid().peek().valid(),
                "New search invalidates the buffered upload");
        assertEquals(original, field.getValue(),
                "New search restores the form default");
        assertFalse(test(find(Button.class).withId("run-sclassify").single())
                .isUsable(),
                "New search disables Run until files are uploaded again");
    }
}

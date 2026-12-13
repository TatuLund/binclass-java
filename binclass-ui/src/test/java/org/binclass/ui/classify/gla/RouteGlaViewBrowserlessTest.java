/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.gla;

import java.io.InputStream;
import java.lang.reflect.Field;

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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vaadin.browserless.BrowserlessTest;
import com.vaadin.browserless.ViewPackages;

import org.binclass.ui.NewSearchSupport;
import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.events.PartitionResult;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.components.tree.TreeModel;
import org.binclass.ui.MainLayout;
import org.binclass.ui.classify.localsearch.RouteLocalSearchView;

/**
 * Browserless test for the {@link RouteGlaView} GLA Search display. It drives
 * the real Vaadin components — the {@code Upload} and the {@code Run} button —
 * through their tester wrappers, so the view's own signal bindings and the
 * {@link GlaViewModel}'s event-bus listener run unmocked. The goal is to prove
 * that uploading a header/data pair enables the Run button and that clicking it
 * actually starts a search (the {@code running} signal flips to {@code true}).
 */
@ViewPackages(classes = {
        RouteGlaView.class, RouteLocalSearchView.class })
class RouteGlaViewBrowserlessTest extends BrowserlessTest {

    /** View whose real background search must be drained after the test. */
    private RouteGlaView searchView;

    /**
     * Waits for a started search to finish (or gives up after a bounded poll)
     * and unregisters its view model so its events stop leaking into the
     * JVM-wide {@code EventBus} and polluting later tests' view models.
     */
    @AfterEach
    void drainBackgroundSearch() throws Exception {
        if (searchView != null) {
            GlaViewModel vm = viewModel(searchView);
            for (int i = 0; i < 500 && vm.running().peek(); i++) {
                Thread.sleep(10);
            }
            vm.cancel();
            vm.unregister();
            searchView = null;
        }
    }

    /** Reads a classpath resource into bytes. */
    private static byte[] readResource(String name) throws Exception {
        try (InputStream in = RouteGlaViewBrowserlessTest.class
                .getResourceAsStream(name)) {
            assertNotNull(in, "Missing test resource: " + name);
            return in.readAllBytes();
        }
    }

    /** Returns the view's private {@link GlaViewModel} for state assertions. */
    private static GlaViewModel viewModel(RouteGlaView view) throws Exception {
        Field field = RouteGlaView.class.getDeclaredField("viewModel");
        field.setAccessible(true);
        return (GlaViewModel) field.get(view);
    }

    /** Selects the Dendrogram tab so its button is visible in MockedUI. */
    private void selectDendrogramTab(RouteGlaView view) throws Exception {
        Field tabs = RouteGlaView.class.getDeclaredField("glaTabs");
        tabs.setAccessible(true);
        ((com.vaadin.flow.component.tabs.TabSheet) tabs.get(view))
                .setSelectedIndex(4);
    }

    /**
     * Navigates to the view, uploads the header/data pair through the real
     * {@link UploadTester}, and flushes signal effects so the Run button's
     * enabled state reflects the current form.
     *
     * @return the freshly navigated and populated view
     */
    private RouteGlaView loadedView() throws Exception {
        RouteGlaView view = navigate(RouteGlaView.class);
        Upload upload = find(Upload.class).withId("uploader-gla").single();
        test(upload).upload("/test.header", "text/plain",
                readResource("/test.header"));
        test(upload).upload("/test.data", "text/plain",
                readResource("/test.data"));
        // Flush the signal effects so canRun() recomputes and binds to Run.
        runPendingSignalsTasks();
        return view;
    }

    @Test
    void uploadEnablesRunAndClickStartsSearch() throws Exception {
        RouteGlaView view = loadedView();
        GlaViewModel vm = viewModel(view);
        FormLayout formLayout = find(FormLayout.class).withId("gla-params")
                .single();

        // The upload parsed into the view model and updated the status text.
        assertEquals(100, vm.data().peek().vectorSet().size());
        assertTrue(vm.statusText().peek().startsWith("Loaded"));

        // With data loaded and a valid form, Run is enabled.
        Button run = find(Button.class).withId("run-gla").single();
        assertTrue(test(run).isUsable());

        // Clicking Run starts the search: running flips to true synchronously.
        test(run).click();
        searchView = view;
        assertTrue(vm.running().peek());
        // FormLayout is hidden while running.
        assertFalse(formLayout.isVisible());
    }

    /**
     * Verifies the third download anchor: after a completed search the
     * "Download centroid log" control appears enabled and its backing log holds
     * one centroid set per searched k. A tiny range window keeps the search
     * fast.
     */
    @Test
    void centroidLogDownloadEnabledAfterSearch() throws Exception {
        RouteGlaView view = loadedView();
        GlaViewModel vm = viewModel(view);
        Button run = find(Button.class).withId("run-gla").single();

        // A fixed lower bound near the vector count makes the range search
        // evaluate only a couple of cluster counts.
        IntegerField kStart = find(
                IntegerField.class).withId("k-start").single();
        kStart.setValue(99);
        runPendingSignalsTasks();

        test(run).click();
        searchView = view;
        for (int i = 0; i < 5000 && vm.running().peek(); i++) {
            Thread.sleep(10);
        }
        assertFalse(vm.running().peek(), "search must complete");
        runPendingSignalsTasks();

        DownloadAnchor logDownload = find(DownloadAnchor.class)
                .withId("gla-centroid-log-download").single();
        assertTrue(logDownload.isEnabled(),
                "centroid log download must be enabled after completion");
        assertFalse(vm.centroidLog().isEmpty(),
                "the search must have recorded a per-k centroid log");
    }

    @Test
    void runDisabledBeforeUpload() throws Exception {
        RouteGlaView view = navigate(RouteGlaView.class);
        Button run = find(Button.class).withId("run-gla").single();
        runPendingSignalsTasks();

        // No data loaded and the upload set is not validated yet, so Run stays
        // disabled even though the form itself is valid.
        assertFalse(test(run).isUsable());
    }

    @Test
    void kstopAndKstopwhenMutuallyExclusiveDisablesRun() throws Exception {
        RouteGlaView view = loadedView();
        Button run = find(Button.class).withId("run-gla").single();

        IntegerField kStop = find(IntegerField.class).withId("k-stop").single();
        IntegerField kStopWhen = find(
                IntegerField.class).withId("kstop-when").single();
        String message = "kstop (-s) and kstopwhen (-S) are mutually exclusive.";

        // Setting both range bounds to a positive value marks both fields
        // invalid with the mutual-exclusion message and disables Run.
        kStop.setValue(3);
        kStopWhen.setValue(5);
        runPendingSignalsTasks();

        assertTrue(kStop.isInvalid());
        assertEquals(message, kStop.getErrorMessage());
        assertTrue(kStopWhen.isInvalid());
        assertEquals(message, kStopWhen.getErrorMessage());
        assertFalse(test(run).isUsable());

        // Clearing one bound restores validity and re-enables Run.
        kStop.setValue(0);
        runPendingSignalsTasks();
        assertFalse(kStop.isInvalid());
        assertEquals("", kStop.getErrorMessage());
        assertTrue(test(run).isUsable());
    }

    @Test
    void epsilonOutOfRangeDisablesRunButDecreasingReenables() throws Exception {
        RouteGlaView view = loadedView();
        Button run = find(Button.class).withId("run-gla").single();
        NumberField epsilon = find(NumberField.class).withId("epsilon")
                .single();
        Checkbox decreasing = find(
                Checkbox.class).withId("decreasing-eps").single();

        // An epsilon outside (0, 0.5) invalidates the form and disables Run.
        epsilon.setValue(0.9);
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());

        // Toggling decreasing-epsilon treats epsilon as a bare value, so the
        // same out-of-range number becomes valid again.
        test(decreasing).check();
        runPendingSignalsTasks();
        assertTrue(test(run).isUsable());

        // Returning to normal mode with an in-range epsilon keeps it enabled.
        test(decreasing).uncheck();
        epsilon.setValue(0.3);
        runPendingSignalsTasks();
        assertTrue(test(run).isUsable());
    }

    @Test
    void kStartGreaterThanOneStillRunsSearch() throws Exception {
        RouteGlaView view = loadedView();
        GlaViewModel vm = viewModel(view);
        Button run = find(Button.class).withId("run-gla").single();

        // A fixed lower bound selects range search; Run must still start it.
        IntegerField kStart = find(
                IntegerField.class).withId("k-start").single();
        kStart.setValue(3);
        runPendingSignalsTasks();
        assertTrue(test(run).isUsable());

        test(run).click();
        searchView = view;
        assertTrue(vm.running().peek());
    }

    @Test
    void generateDendrogramButtonDisabledUntilCompleteEnabledOnCompletion()
            throws Exception {
        RouteGlaView view = navigate(RouteGlaView.class);
        selectDendrogramTab(view);
        Button generateTree = find(Button.class)
                .withId("generate-tree-gla").single();
        runPendingSignalsTasks();

        // Before a result exists, the button is disabled.
        assertFalse(test(generateTree).isUsable());

        GlaViewModel vm = viewModel(view);
        Partition partition = new Partition(2, 4);
        partition.addElement(1, new BinaryVector(new int[] { 0, 1, 1 }, 3));
        partition.addElement(1, new BinaryVector(new int[] { 1, 1, 0 }, 3));
        partition.addElement(2, new BinaryVector(new int[] { 1, 0, 0 }, 3));

        PartitionResult result = new PartitionResult(1, 42.5, 2,
                new double[] { Double.NaN, 50.0, 42.5 }, new int[] { 0, 1, 2 },
                partition, new InfiniteCentroids(2, 3));
        vm.eventFired(new SearchBestPartition("gla", result));
        runPendingSignalsTasks();

        // After a result exists, the button becomes enabled.
        assertTrue(test(generateTree).isUsable());

        test(generateTree).click();
        // Poll until the tree model is populated on the bound signal.
        TreeModel model = null;
        for (int i = 0; i < 100 && model == null; i++) {
            Thread.sleep(10);
            model = vm.treeModel().peek();
        }

        assertNotNull(model, "treeModel should be populated after clicking");
        assertEquals(3, model.nodes().size());
    }

    /**
     * Navigates to the GLA view, adds the app layout so its {@code SideNav} is
     * present in the component tree for menu-item clicks (browserless
     * navigation does not apply the router layout automatically), and forces a
     * search into the {@code running} state without waiting for the background
     * task, so {@code beforeLeave} deterministically postpones.
     */
    private RouteGlaView glaWithRunningSearch() throws Exception {
        RouteGlaView view = navigate(RouteGlaView.class);
        UI.getCurrent().add(new MainLayout());
        viewModel(view).running().set(true);
        return view;
    }

    /** Returns the app's {@code SideNav} built by {@link MainLayout}. */
    private SideNav sideNav() {
        return find(SideNav.class).withId("sidenav").single();
    }

    @Test
    void confirmDialogAppearsWhenNavigatingAwayWhileRunning() throws Exception {
        glaWithRunningSearch();

        // Click another menu item; beforeLeave postpones and opens the dialog.
        test(sideNav()).clickItem("Local Search");
        runPendingSignalsTasks();

        ConfirmDialog dialog = find(ConfirmDialog.class).single();
        assertNotNull(dialog);
    }

    @Test
    void confirmResumesNavigationAndCancelsSearch() throws Exception {
        RouteGlaView view = glaWithRunningSearch();
        GlaViewModel vm = viewModel(view);

        test(sideNav()).clickItem("Local Search");
        runPendingSignalsTasks();

        ConfirmDialog dialog = find(ConfirmDialog.class).single();
        assertNotNull(dialog);

        // Selecting confirm cancels the search and proceeds to the target view.
        test(dialog).confirm();
        runPendingSignalsTasks();

        assertEquals(false, vm.running().peek());
        assertTrue(RouteLocalSearchView.class.isAssignableFrom(
                getCurrentView().getClass()));
    }

    @Test
    void cancelKeepsSearchRunningAndStaysInView() throws Exception {
        RouteGlaView view = glaWithRunningSearch();
        GlaViewModel vm = viewModel(view);

        test(sideNav()).clickItem("Local Search");
        runPendingSignalsTasks();

        ConfirmDialog dialog = find(ConfirmDialog.class).single();
        assertNotNull(dialog);

        // Selecting cancel keeps the search running and stays on the GLA view.
        test(dialog).cancel();
        runPendingSignalsTasks();

        assertEquals(true, vm.running().peek());
        assertTrue(RouteGlaView.class.isAssignableFrom(
                getCurrentView().getClass()));
    }

    /**
     * New search returns the view to its initial state: the uploaded files are
     * discarded (Run disables until they are uploaded again) and every form
     * field snaps back to its default.
     */
    @Test
    void newSearchRestoresInitialFormState() throws Exception {
        RouteGlaView view = loadedView();
        GlaViewModel vm = viewModel(view);
        IntegerField field = find(IntegerField.class)
                .withId("k-start").single();
        var original = field.getValue();
        field.setValue(original + 2);
        runPendingSignalsTasks();

        // New search lives in the Summary tab content, and the
        // TabSheet only keeps the selected panel attached, so run
        // a search first, select the Summary tab, then click.
        test(find(Button.class).withId("run-gla").single()).click();
        runPendingSignalsTasks();
        Field tabsField = RouteGlaView.class.getDeclaredField("glaTabs");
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
        assertFalse(test(find(Button.class).withId("run-gla").single())
                .isUsable(),
                "New search disables Run until files are uploaded again");
    }

    /**
     * Cancelling the New search confirmation dialog keeps the running search
     * alive: nothing is reset while the run is still in flight, and the confirm
     * button offers to start the new search instead.
     */
    @Test
    void cancelNewSearchConfirmationKeepsTheRunningSearchAlive()
            throws Exception {
        RouteGlaView view = loadedView();
        GlaViewModel vm = viewModel(view);

        // Start a run first: the Run click is what enables the New search
        // button. Then force the in-flight state (no waiting for the real
        // task) so the click opens the confirmation dialog deterministically.
        test(find(Button.class).withId("run-gla").single()).click();
        runPendingSignalsTasks();
        vm.running().set(true);
        test(find(Button.class).withId("new-search").single()).click();
        runPendingSignalsTasks();

        ConfirmDialog confirm = find(ConfirmDialog.class)
                .withId(NewSearchSupport.DIALOG_ID).single();
        assertNotNull(confirm);

        // Cancelling the dialog keeps the search running and nothing resets.
        test(confirm).cancel();
        runPendingSignalsTasks();

        assertTrue(Boolean.TRUE.equals(vm.running().peek()),
                "Cancelling the dialog keeps the search running");
        assertNotNull(vm.data().peek(),
                "Cancelling the dialog discards neither data nor uploads");
    }
}

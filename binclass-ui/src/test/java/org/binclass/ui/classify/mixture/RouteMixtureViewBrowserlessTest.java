/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.mixture;

import java.io.InputStream;
import java.lang.reflect.Field;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.component.upload.Upload;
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
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.events.PartitionResult;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.components.tree.Tree;
import org.binclass.components.tree.TreeModel;

import org.binclass.ui.MainLayout;

/**
 * Browserless test for the {@link RouteMixtureView} Mixture Classifier (EM)
 * display. It drives the real Vaadin components — the {@code Upload} and the
 * {@code Run} button — through their tester wrappers, so the view's own signal
 * bindings and the {@link MixtureViewModel}'s event-bus listener run unmocked.
 * The goal is to prove that uploading a header/data pair enables the Run
 * button, that clicking it starts a fit, and that the Generate dendrogram
 * button stays disabled until a result arrives.
 */
@ViewPackages(classes = { RouteMixtureView.class })
class RouteMixtureViewBrowserlessTest extends BrowserlessTest {

    /** View whose real background search must be drained after the test. */
    private RouteMixtureView searchView;

    /**
     * Waits for a started fit to finish (or gives up after a bounded poll) and
     * unregisters its view model so its events stop leaking into the JVM-wide
     * {@code EventBus} and polluting later tests' view models.
     */
    @AfterEach
    void drainBackgroundSearch() throws Exception {
        if (searchView != null) {
            MixtureViewModel vm = viewModel(searchView);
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
        try (InputStream in = RouteMixtureViewBrowserlessTest.class
                .getResourceAsStream(name)) {
            assertNotNull(in, "Missing test resource: " + name);
            return in.readAllBytes();
        }
    }

    /**
     * Returns the view's private {@link MixtureViewModel} for state assertions.
     */
    private static MixtureViewModel viewModel(RouteMixtureView view)
            throws Exception {
        Field field = RouteMixtureView.class.getDeclaredField("viewModel");
        field.setAccessible(true);
        return (MixtureViewModel) field.get(view);
    }

    /** Selects the Dendrogram tab so its button is visible in MockedUI. */
    private void selectDendrogramTab(RouteMixtureView view) throws Exception {
        selectTab(view, 3);
    }

    /**
     * Selects the Search tab (index 0), which hosts the download controls.
     * Needed before asserting the download anchors' enabled state because a
     * non-selected tab's content is detached and its {@code isEnabled()}
     * reports false through the detached parent chain.
     */
    private void selectSearchTab(RouteMixtureView view) throws Exception {
        selectTab(view, 0);
    }

    /** Selects a tab of the view's tab sheet by index in MockedUI. */
    private static void selectTab(RouteMixtureView view, int index)
            throws Exception {
        Field tabs = RouteMixtureView.class.getDeclaredField("mixTabs");
        tabs.setAccessible(true);
        ((com.vaadin.flow.component.tabs.TabSheet) tabs.get(view))
                .setSelectedIndex(index);
    }

    /** Reads the view's private download-controls layout for assertions. */
    @SuppressWarnings("null")
    private static HorizontalLayout downloadControls(RouteMixtureView view)
            throws Exception {
        Field field = RouteMixtureView.class
                .getDeclaredField("downloadControls");
        field.setAccessible(true);
        return (HorizontalLayout) field.get(view);
    }

    /**
     * Reads the view's private partition download anchor. BrowserlessTest's
     * find() only sees visible components, so the anchor is read reflectively
     * while the download controls are hidden.
     */
    @SuppressWarnings("null")
    private static DownloadAnchor partitionDownload(RouteMixtureView view)
            throws Exception {
        HorizontalLayout controls = downloadControls(view);
        return controls.getChildren()
                .filter(DownloadAnchor.class::isInstance)
                .map(DownloadAnchor.class::cast)
                .filter(anchor -> "mixture-partition-download"
                        .equals(anchor.getId().orElse(null)))
                .findFirst()
                .orElseThrow();
    }

    /**
     * Navigates to the view, uploads the header/data pair through the real
     * {@code UploadTester}, and flushes signal effects so the Run button's
     * enabled state reflects the current form.
     */
    private RouteMixtureView loadedView() throws Exception {
        RouteMixtureView view = navigate(RouteMixtureView.class);
        Upload upload = find(Upload.class).withId("uploader-mixture").single();
        test(upload).upload("/test.header", "text/plain",
                readResource("/test.header"));
        test(upload).upload("/test.data", "text/plain",
                readResource("/test.data"));
        runPendingSignalsTasks();
        return view;
    }

    @Test
    void uploadEnablesRunAndClickStartsFit() throws Exception {
        RouteMixtureView view = loadedView();
        MixtureViewModel vm = viewModel(view);
        FormLayout formLayout = find(FormLayout.class).withId("mixture-params")
                .single();

        assertEquals(100, vm.data().peek().vectorSet().size());
        assertTrue(vm.statusText().peek().startsWith("Loaded"));

        Button run = find(Button.class).withId("run-mixture").single();
        assertTrue(test(run).isUsable());

        test(run).click();
        searchView = view;
        assertTrue(vm.running().peek());
        assertFalse(formLayout.isVisible());
    }

    @Test
    void runDisabledBeforeUpload() {
        navigate(RouteMixtureView.class);
        Button run = find(Button.class).withId("run-mixture").single();
        runPendingSignalsTasks();

        assertFalse(test(run).isUsable());
    }

    @Test
    void epsilonOutOfRangeDisablesRun() throws Exception {
        loadedView();
        Button run = find(Button.class).withId("run-mixture").single();
        NumberField epsilon = find(NumberField.class).withId("epsilon")
                .single();

        epsilon.setValue(0.9);
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());
    }

    @Test
    void mixtureClassesBelowOneDisablesRun() throws Exception {
        loadedView();
        Button run = find(Button.class).withId("run-mixture").single();
        IntegerField mixtureClasses = find(
                IntegerField.class).withId("mixture-classes").single();

        mixtureClasses.setValue(1);
        runPendingSignalsTasks();
        assertTrue(test(run).isUsable());

        mixtureClasses.setValue(0);
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());
    }

    @Test
    void generateDendrogramButtonDisabledUntilCompleteEnabledOnCompletion()
            throws Exception {
        RouteMixtureView view = loadedView();
        selectDendrogramTab(view);
        Button generateTree = find(Button.class)
                .withId("generate-tree-mixture").single();
        runPendingSignalsTasks();

        assertFalse(test(generateTree).isUsable());

        MixtureViewModel vm = viewModel(view);
        PartitionResult result = new PartitionResult(1, Double.NaN, 2,
                new double[0], new int[0], null, new InfiniteCentroids(2, 40));
        vm.eventFired(new SearchBestPartition("mixture", result));
        runPendingSignalsTasks();

        assertTrue(test(generateTree).isUsable());

        test(generateTree).click();
        TreeModel model = null;
        for (int i = 0; i < 100 && model == null; i++) {
            Thread.sleep(10);
            model = vm.treeModel().peek();
        }

        assertNotNull(model,
                "treeModel should be populated after clicking");
    }

    @Test
    void treeComponentFromUIReceivesModelAfterGeneration() throws Exception {
        RouteMixtureView view = loadedView();
        selectDendrogramTab(view);
        MixtureViewModel vm = viewModel(view);

        PartitionResult result = new PartitionResult(1, Double.NaN, 2,
                new double[0], new int[0], null, new InfiniteCentroids(2, 40));
        vm.eventFired(new SearchBestPartition("mixture", result));
        runPendingSignalsTasks();

        // The Tree component is found directly from the UI by its id and bound
        // to the view model's treeModel signal.
        Tree tree = find(Tree.class).withId("dendrogram-mixture").single();
        runPendingSignalsTasks();

        test(generateTree()).click();
        for (int i = 0; i < 100 && tree.getNodes().isEmpty(); i++) {
            Thread.sleep(10);
            runPendingSignalsTasks();
        }

        assertFalse(tree.getNodes().isEmpty(),
                "bound Tree should receive the generated model");
    }

    private Button generateTree() {
        return find(Button.class).withId("generate-tree-mixture").single();
    }

    /** Selects the Partition tab so its content is attached to the UI. */
    private void selectPartitionTab(RouteMixtureView view) throws Exception {
        selectTab(view, 1);
    }

    /**
     * Posts a completion event carrying fitted centroids and flushes the view's
     * reactive effects so the Partition tab re-renders.
     */
    private void completeFitWithCentroids(RouteMixtureView view)
            throws Exception {
        MixtureViewModel vm = viewModel(view);
        PartitionResult result = new PartitionResult(1, Double.NaN, 2,
                new double[0], new int[0], null, new InfiniteCentroids(2, 40));
        vm.eventFired(new SearchBestPartition("mixture", result));
        runPendingSignalsTasks();
    }

    @Test
    void partitionDownloadAppearsAndEnablesOnCompletion() throws Exception {
        RouteMixtureView view = loadedView();
        selectPartitionTab(view);
        runPendingSignalsTasks();

        // Before completion the controls are hidden and the anchor disabled.
        assertFalse(downloadControls(view).isVisible());
        assertFalse(partitionDownload(view).isEnabled());

        completeFitWithCentroids(view);

        // The partition download is the more relevant control here: the EM
        // partition cannot be reproduced by a later GLA search. The controls
        // live on the Search tab, so re-select it before asserting the anchor
        // is enabled — isEnabled() walks the detached parent chain of a
        // non-selected tab and reports false even though the anchor itself is
        // enabled.
        selectSearchTab(view);
        assertTrue(downloadControls(view).isVisible());
        DownloadAnchor partitionDownload = find(DownloadAnchor.class)
                .withId("mixture-partition-download").single();
        assertTrue(partitionDownload.isEnabled());
    }

    @Test
    void partitionTabRendersPartitionComponent() throws Exception {
        // Mirrors the C workflow: the classification result is shown as a
        // partition, not only as centroids. The Partition component binds to
        // the view model's partitionModel signal in the constructor.
        RouteMixtureView view = loadedView();
        selectPartitionTab(view);

        org.binclass.components.partition.Partition partitionView = find(
                org.binclass.components.partition.Partition.class)
                .withId("partition-view").single();
        assertNotNull(partitionView);
    }

    @Test
    void partitionDownloadHidesWhenResultCleared() throws Exception {
        RouteMixtureView view = loadedView();
        selectSearchTab(view);
        completeFitWithCentroids(view);
        DownloadAnchor partitionDownload = partitionDownload(view);
        assertTrue(partitionDownload.isEnabled());

        // Clearing the result resets the centroid signal, the partition
        // model, and the result flag, the same way a new run() does, and
        // hides the download controls again.
        MixtureViewModel vm = viewModel(view);
        vm.centroids().set(null);
        vm.partitionModel().update(
                _ -> new org.binclass.components.partition.PartitionModel(
                        Double.NaN, 0, 0, Double.NaN,
                        java.util.List.of()));
        vm.resultAvailable().set(false);
        runPendingSignalsTasks();

        assertFalse(downloadControls(view).isVisible());
        assertFalse(partitionDownload.isEnabled());
    }

    private RouteMixtureView viewWithRunningFit() throws Exception {
        RouteMixtureView view = navigate(RouteMixtureView.class);
        UI.getCurrent().add(new MainLayout());
        viewModel(view).running().set(true);
        return view;
    }

    @Test
    void confirmDialogAppearsWhenNavigatingAwayWhileRunning() throws Exception {
        viewWithRunningFit();

        test(sideNav()).clickItem("Mixture (EM)");
        runPendingSignalsTasks();

        ConfirmDialog dialog = find(ConfirmDialog.class).single();
        assertNotNull(dialog);
    }

    @Test
    void confirmResumesNavigationAndCancelsFit() throws Exception {
        RouteMixtureView view = viewWithRunningFit();
        MixtureViewModel vm = viewModel(view);

        test(sideNav()).clickItem("Mixture (EM)");
        runPendingSignalsTasks();

        ConfirmDialog dialog = find(ConfirmDialog.class).single();
        assertNotNull(dialog);

        test(dialog).confirm();
        runPendingSignalsTasks();

        assertEquals(false, vm.running().peek());
    }

    @Test
    void cancelKeepsFitRunningAndStaysInView() throws Exception {
        RouteMixtureView view = viewWithRunningFit();
        MixtureViewModel vm = viewModel(view);

        test(sideNav()).clickItem("Mixture (EM)");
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
        RouteMixtureView view = loadedView();
        MixtureViewModel vm = viewModel(view);
        IntegerField field = find(IntegerField.class)
                .withId("mixture-classes").single();
        var original = field.getValue();
        field.setValue(original + 3);
        runPendingSignalsTasks();

        // New search lives in the Summary tab content, and the
        // TabSheet only keeps the selected panel attached, so run
        // a search first, select the Summary tab, then click.
        test(find(Button.class).withId("run-mixture").single()).click();
        runPendingSignalsTasks();
        Field tabsField = RouteMixtureView.class.getDeclaredField("mixTabs");
        tabsField.setAccessible(true);
        ((com.vaadin.flow.component.tabs.TabSheet) tabsField.get(view))
                .setSelectedIndex(4);
        runPendingSignalsTasks();
        // Force the in-flight state deterministically (the real fit may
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
        assertFalse(test(find(Button.class).withId("run-mixture").single())
                .isUsable(),
                "New search disables Run until files are uploaded again");
    }
}

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.mixture;

import java.io.InputStream;
import java.lang.reflect.Field;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vaadin.browserless.BrowserlessTest;
import com.vaadin.browserless.ViewPackages;

import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.events.PartitionResult;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.components.partition.Centroid;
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

    /** Selects a tab of the view's tab sheet by index in MockedUI. */
    private static void selectTab(RouteMixtureView view, int index)
            throws Exception {
        Field tabs = RouteMixtureView.class.getDeclaredField("mixTabs");
        tabs.setAccessible(true);
        ((com.vaadin.flow.component.tabs.TabSheet) tabs.get(view))
                .setSelectedIndex(index);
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
    void partitionTabReceivesCentroidsOnCompletion() throws Exception {
        RouteMixtureView view = loadedView();
        selectPartitionTab(view);
        completeFitWithCentroids(view);

        // The centroid view renders one Centroid per fitted mixture
        // component. (The Partition component renders its own per-cluster
        // centroids too, so the components are addressed by id.)
        find(Centroid.class).withId("centroid-view-0").single();
        find(Centroid.class).withId("centroid-view-1").single();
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
    void partitionTabClearsCentroidsWhenResultCleared() throws Exception {
        RouteMixtureView view = loadedView();
        selectPartitionTab(view);
        completeFitWithCentroids(view);
        assertNotNull(
                find(Centroid.class).withId("centroid-view-0").single());

        // Clearing the result resets both the centroid signal and the
        // partition model, the same way a new run() does.
        MixtureViewModel vm = viewModel(view);
        vm.centroids().set(null);
        vm.partitionModel().update(
                _ -> new org.binclass.components.partition.PartitionModel(
                        Double.NaN, 0, 0, Double.NaN,
                        java.util.List.of()));
        runPendingSignalsTasks();

        assertEquals(0, find(Centroid.class).all().size());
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
}

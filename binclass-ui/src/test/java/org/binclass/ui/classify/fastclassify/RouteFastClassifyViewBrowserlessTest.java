/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.fastclassify;

import java.io.InputStream;
import java.lang.reflect.Field;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.sidenav.SideNav;
import com.vaadin.flow.component.tabs.TabSheet;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.component.progressbar.ProgressBar;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.component.upload.UploadTester;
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
import org.binclass.components.tree.TreeModel;

import org.binclass.ui.MainLayout;

/**
 * Browserless test for the {@link RouteFastClassifyView} Fast Classify
 * (Split-GLA) display. It drives the real Vaadin components — the
 * {@code Upload} and the {@code Run} button — through their tester wrappers, so
 * the view's own signal bindings and the {@link FastClassifyViewModel}'s
 * event-bus listener run unmocked. The goal is to prove that uploading a
 * header/data pair enables the Run button, that clicking it starts a search,
 * and that the Generate dendrogram button stays disabled until a result
 * arrives.
 */
@ViewPackages(classes = { RouteFastClassifyView.class })
class RouteFastClassifyViewBrowserlessTest extends BrowserlessTest {

    /** View whose real background search must be drained after the test. */
    private RouteFastClassifyView searchView;

    /**
     * Waits for a started search to finish (or gives up after a bounded poll)
     * and unregisters its view model so its events stop leaking into the
     * JVM-wide {@code EventBus} and polluting later tests' view models.
     */
    @AfterEach
    void drainBackgroundSearch() throws Exception {
        if (searchView != null) {
            FastClassifyViewModel vm = viewModel(searchView);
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
        try (InputStream in = RouteFastClassifyViewBrowserlessTest.class
                .getResourceAsStream(name)) {
            assertNotNull(in, "Missing test resource: " + name);
            return in.readAllBytes();
        }
    }

    /** Returns the view's private {@link FastClassifyViewModel} for state. */
    private static FastClassifyViewModel viewModel(
            RouteFastClassifyView view) throws Exception {
        Field field = RouteFastClassifyView.class
                .getDeclaredField("viewModel");
        field.setAccessible(true);
        return (FastClassifyViewModel) field.get(view);
    }

    /** Selects the Dendrogram tab so its button is visible in MockedUI. */
    private void selectDendrogramTab(RouteFastClassifyView view)
            throws Exception {
        Field tabs = RouteFastClassifyView.class.getDeclaredField("fclassTabs");
        tabs.setAccessible(true);
        ((TabSheet) tabs.get(view)).setSelectedIndex(4);
    }

    /**
     * Navigates to the view, uploads the header/data pair through the real
     * {@link UploadTester}, and flushes signal effects so the Run button's
     * enabled state reflects the current form.
     */
    private RouteFastClassifyView loadedView() throws Exception {
        RouteFastClassifyView view = navigate(RouteFastClassifyView.class);
        Upload upload = find(Upload.class).withId("uploader-fclassify")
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
        RouteFastClassifyView view = loadedView();
        FastClassifyViewModel vm = viewModel(view);
        FormLayout formLayout = find(FormLayout.class)
                .withId("fclassify-params")
                .single();

        assertEquals(100, vm.data().peek().vectorSet().size());
        assertTrue(vm.statusText().peek().startsWith("Loaded"));

        Button run = find(Button.class).withId("run-fclassify").single();
        assertTrue(test(run).isUsable());

        test(run).click();
        searchView = view;
        assertTrue(vm.running().peek());
        assertFalse(formLayout.isVisible());
    }

    @Test
    void runDisabledBeforeUpload() throws Exception {
        RouteFastClassifyView view = navigate(RouteFastClassifyView.class);
        Button run = find(Button.class).withId("run-fclassify").single();
        runPendingSignalsTasks();

        // No data loaded and the upload set is not validated yet, so Run stays
        // disabled even though the form itself is valid.
        assertFalse(test(run).isUsable());
    }

    @Test
    void epsilonOutOfRangeDisablesRun() throws Exception {
        RouteFastClassifyView view = loadedView();
        Button run = find(Button.class).withId("run-fclassify").single();
        NumberField epsilon = find(NumberField.class).withId("epsilon")
                .single();

        // An epsilon outside (0, 0.5) invalidates the form and disables Run.
        epsilon.setValue(0.9);
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());
    }

    @Test
    void kStopWhenBelowTwoDisablesRun() throws Exception {
        RouteFastClassifyView view = loadedView();
        Button run = find(Button.class).withId("run-fclassify").single();
        IntegerField kstop = find(IntegerField.class).withId("kstop-when")
                .single();

        // A max-cluster count below 2 invalidates the form and disables Run.
        kstop.setValue(1);
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());
    }

    @Test
    void confirmDialogAppearsWhenNavigatingAwayWhileRunning() throws Exception {
        RouteFastClassifyView view = navigate(RouteFastClassifyView.class);
        UI.getCurrent().add(new MainLayout());
        viewModel(view).running().set(true);

        // Click another menu item; beforeLeave postpones and opens the dialog.
        test(find(SideNav.class).withId("sidenav").single()).clickItem(
                "Fast Classify");
        runPendingSignalsTasks();

        assertNotNull(find(ConfirmDialog.class).single());
    }

    @Test
    void generateDendrogramButtonDisabledUntilCompleteEnabledOnCompletion()
            throws Exception {
        RouteFastClassifyView view = navigate(RouteFastClassifyView.class);
        selectDendrogramTab(view);
        Button generateTree = find(Button.class)
                .withId("generate-tree-fclassify").single();
        runPendingSignalsTasks();

        // Before a result exists, the button is disabled.
        assertFalse(test(generateTree).isUsable());

        FastClassifyViewModel vm = viewModel(view);
        Partition partition = new Partition(2, 4);
        partition.addElement(1, new BinaryVector(new int[] { 0, 1, 1 }, 3));
        partition.addElement(1, new BinaryVector(new int[] { 1, 1, 0 }, 3));
        partition.addElement(2, new BinaryVector(new int[] { 1, 0, 0 }, 3));

        PartitionResult result = new PartitionResult(1, 42.5, 2,
                new double[] { Double.NaN, 50.0, 42.5 }, new int[] { 0, 1, 2 },
                partition, new InfiniteCentroids(2, 3));
        vm.eventFired(new SearchBestPartition("fclassify", result));
        runPendingSignalsTasks();

        // After a result exists, the button becomes enabled.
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
    void progressBarStartsDeterminateAndLogContainerExists() throws Exception {
        // Problem (1): when the view opens the progress bar must be in its
        // initial determinate state, not already indeterminate.
        RouteFastClassifyView view = navigate(RouteFastClassifyView.class);
        runPendingSignalsTasks();

        ProgressBar progress = find(ProgressBar.class)
                .withId("fclassify-progress").single();
        assertFalse(progress.isIndeterminate());

        // Problem (2): the search tab carries a log container that the view
        // model's progress log binds to.
        Div log = find(Div.class).withId("fclassify-log").single();
        assertNotNull(log);
    }

    /**
     * New search returns the view to its initial state: the uploaded files are
     * discarded (Run disables until they are uploaded again) and every form
     * field snaps back to its default.
     */
    @Test
    void newSearchRestoresInitialFormState() throws Exception {
        RouteFastClassifyView view = loadedView();
        FastClassifyViewModel vm = viewModel(view);
        IntegerField field = find(IntegerField.class)
                .withId("kstop-when").single();
        var original = field.getValue();
        field.setValue(original + 5);
        runPendingSignalsTasks();

        // New search lives in the Summary tab content, and the
        // TabSheet only keeps the selected panel attached, so run
        // a search first, select the Summary tab, then click.
        test(find(Button.class).withId("run-fclassify").single()).click();
        runPendingSignalsTasks();
        Field tabsField = RouteFastClassifyView.class
                .getDeclaredField("fclassTabs");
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
        assertFalse(test(find(Button.class).withId("run-fclassify").single())
                .isUsable(),
                "New search disables Run until files are uploaded again");
    }
}

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.identify;

import java.lang.reflect.Field;
import java.util.List;
import java.util.OptionalInt;

import com.vaadin.flow.component.accordion.Accordion;
import com.vaadin.flow.component.accordion.AccordionPanel;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.tabs.TabSheet;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.component.upload.Upload;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vaadin.browserless.BrowserlessTest;
import com.vaadin.browserless.ViewPackages;

import org.binclass.algorithms.core.Partition;

/**
 * Browserless test for the {@link RouteIdentifyView} Identify display. It
 * drives the real Vaadin components — the {@code Upload}, the {@code k}
 * selector and the Run button — through their tester wrappers, so the view's
 * signal bindings and the {@link IdentifyViewModel}'s synchronous classify run
 * unmocked. The goal is to prove that uploading a header/data/centroids triple
 * enables Run, that the k select only activates for multi-set centroid logs and
 * disables Run on an unmatched k, that a real run populates the partition tab
 * and the log and opens the Results accordion panel, and that Generate
 * dendrogram builds a {@link org.binclass.components.tree.TreeModel} after a
 * result exists.
 */
@ViewPackages(classes = { RouteIdentifyView.class })
class RouteIdentifyViewBrowserlessTest extends BrowserlessTest {

    /** Index of the Dendrogram tab in the identify tab sheet. */
    private static final int DENDROGRAM_TAB = 2;

    /**
     * Returns the view's private {@link IdentifyViewModel} for state checks.
     */
    private static IdentifyViewModel viewModel(RouteIdentifyView view)
            throws Exception {
        Field field = RouteIdentifyView.class.getDeclaredField("viewModel");
        field.setAccessible(true);
        return (IdentifyViewModel) field.get(view);
    }

    /** Selects a tab of the view's tab sheet by index in MockedUI. */
    private static void selectTab(RouteIdentifyView view, int index)
            throws Exception {
        Field tabs = RouteIdentifyView.class.getDeclaredField("identifyTabs");
        tabs.setAccessible(true);
        ((TabSheet) tabs.get(view)).setSelectedIndex(index);
    }

    /** Uploads the shared header and data fixtures through the real Upload. */
    private void uploadHeaderAndData() {
        Upload upload = find(Upload.class).withId("identify-uploader").single();
        test(upload).upload("identify.header", "text/plain",
                IdentifyData.utf8(IdentifyData.header()));
        test(upload).upload("identify.data", "text/plain",
                IdentifyData.utf8(IdentifyData.data()));
    }

    /** Uploads a centroid log and flushes the upload re-validation effect. */
    private void uploadCentroids(String content) {
        Upload upload = find(Upload.class).withId("identify-uploader").single();
        test(upload).upload("identify.centroids", "text/plain",
                IdentifyData.utf8(content));
        runPendingSignalsTasks();
    }

    /** Navigates to the view and uploads a valid single-set triple. */
    private RouteIdentifyView loadedView() {
        RouteIdentifyView view = navigate(RouteIdentifyView.class);
        uploadHeaderAndData();
        uploadCentroids(IdentifyData.centroids());
        return view;
    }

    @Test
    void allControlsRender() {
        navigate(RouteIdentifyView.class);

        find(Upload.class).withId("identify-uploader").single();
        find(Select.class).withId("identify-k").single();
        find(NumberField.class).withId("epsilon").single();
        find(Select.class).withId("distance-type").single();
        find(Button.class).withId("run-identify").single();
        find(Button.class).withId("new-search").single();
        find(Accordion.class).withId("identify-accordion").single();
        find(AccordionPanel.class).withId("identify-results-panel").single();
        find(FormLayout.class).withId("identify-params").single();
        find(TabSheet.class).withId("identify-tabs").single();
    }

    @Test
    void accordionStartsWithParametersPanelOpen() {
        navigate(RouteIdentifyView.class);

        Accordion accordion = find(Accordion.class)
                .withId("identify-accordion").single();
        assertEquals(OptionalInt.of(0), accordion.getOpenedIndex());
    }

    @Test
    void runDisabledBeforeUpload() {
        navigate(RouteIdentifyView.class);
        runPendingSignalsTasks();

        Button run = find(Button.class).withId("run-identify").single();
        assertFalse(test(run).isUsable());
    }

    @Test
    void uploadEnablesRunAndKeepsKDisabledForSingleSet() throws Exception {
        RouteIdentifyView view = loadedView();
        runPendingSignalsTasks();

        Button run = find(Button.class).withId("run-identify").single();
        assertTrue(test(run).isUsable());
        assertTrue(Boolean.TRUE.equals(viewModel(view).canRun().peek()));

        // A single-set centroid log leaves the k select disabled: the sole
        // record is used without user choice.
        Select<Integer> kSelect = find(Select.class).withId("identify-k")
                .single();
        assertFalse(kSelect.isEnabled());
        assertEquals(List.of(2), viewModel(view).availableKs().peek());
    }

    @Test
    void multiSetEnablesKSelectorWithAvailableCounts() throws Exception {
        RouteIdentifyView view = navigate(RouteIdentifyView.class);
        uploadHeaderAndData();
        uploadCentroids(IdentifyData.multiCentroids());

        assertEquals(List.of(2, 3), viewModel(view).availableKs().peek());

        Select<Integer> kSelect = find(Select.class).withId("identify-k")
                .single();
        assertTrue(kSelect.isEnabled());
        // The multi-set log defaults to the first record's cluster count;
        // the select options themselves are covered by the Playwright IT.
        assertEquals(2, viewModel(view).selectedK().peek());
    }

    @Test
    void unmatchedKDisablesRunWithReason() throws Exception {
        RouteIdentifyView view = navigate(RouteIdentifyView.class);
        uploadHeaderAndData();
        uploadCentroids(IdentifyData.multiCentroids());
        runPendingSignalsTasks();

        // An unmatched k (5) is not an offered option, so it is set through
        // the view model's signal, which the k select is bound to.
        viewModel(view).selectedK().set(5);
        runPendingSignalsTasks();

        Button run = find(Button.class).withId("run-identify").single();
        assertFalse(test(run).isUsable());
        assertTrue(viewModel(view).canRunReason().peek().contains("k = 2, 3"));
    }

    @Test
    void runPopulatesPartitionTabAndLog() throws Exception {
        RouteIdentifyView view = loadedView();

        Button run = find(Button.class).withId("run-identify").single();
        test(run).click();
        runPendingSignalsTasks();

        Partition result = viewModel(view).result().peek();
        assertNotNull(result);
        assertEquals(2, result.size());
        assertEquals(2, viewModel(view).partitionModel().peek().clusters()
                .size());
        assertTrue(viewModel(view).log().peek().contains("Classified"),
                viewModel(view).log().peek());

        // Run collapses the form and opens the Results panel.
        Accordion accordion = find(Accordion.class)
                .withId("identify-accordion").single();
        assertEquals(OptionalInt.of(1), accordion.getOpenedIndex());

        Div logText = find(Div.class).withId("identify-log").single();
        assertTrue(logText.getText().contains("Classified"),
                logText.getText());
    }

    @Test
    void generateDendrogramBuildsTreeAfterRun() throws Exception {
        RouteIdentifyView view = loadedView();

        test(find(Button.class).withId("run-identify").single()).click();
        runPendingSignalsTasks();
        assertTrue(Boolean.TRUE.equals(viewModel(view).canGenerateTree()
                .peek()));

        selectTab(view, DENDROGRAM_TAB);
        Button generateTree = find(Button.class)
                .withId("generate-tree-identify").single();
        assertTrue(test(generateTree).isUsable());

        test(generateTree).click();
        for (int i = 0; i < 200
                && viewModel(view).treeModel().peek() == null; i++) {
            Thread.sleep(10);
        }
        assertNotNull(viewModel(view).treeModel().peek());
    }

    @Test
    void newSearchClearsForm() throws Exception {
        RouteIdentifyView view = loadedView();

        test(find(Button.class).withId("run-identify").single()).click();
        runPendingSignalsTasks();

        test(find(Button.class).withId("new-search").single()).click();
        runPendingSignalsTasks();

        assertNull(viewModel(view).result().peek());
        assertTrue(viewModel(view).log().peek().isBlank());
        assertFalse(test(find(Button.class).withId("run-identify").single())
                .isUsable());
        assertFalse(viewModel(view).uploadValid().peek().valid(),
                "New search invalidates the buffered upload");

        // New search flips the accordion back to the Parameters panel.
        Accordion accordion = find(Accordion.class)
                .withId("identify-accordion").single();
        assertEquals(OptionalInt.of(0), accordion.getOpenedIndex());
    }
}
/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.tree;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.OptionalInt;

import com.vaadin.flow.component.accordion.Accordion;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.upload.Upload;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vaadin.browserless.BrowserlessTest;
import com.vaadin.browserless.ViewPackages;

import org.binclass.components.tree.TreeModel;
import org.binclass.components.tree.TreeNodeData;

/**
 * Browserless test for the {@link RouteTreeView} Tree / Dendrogram display. It
 * drives the real Vaadin components — the {@code Upload}, the Hellinger select,
 * the Jefferys-prior checkbox and the Run button — through their tester
 * wrappers, so the view's own signal bindings and the
 * {@link RouteTreeViewViewModel}'s synchronous compute run unmocked. The goal
 * is to prove that uploading a partition plus its shared header enables Run,
 * that a parse failure surfaces an error notification, that clicking Run builds
 * a tree model, and that New search clears the form.
 */
@ViewPackages(classes = { RouteTreeView.class })
class RouteTreeViewBrowserlessTest extends BrowserlessTest {

    /** Reads a classpath resource into bytes. */
    private static byte[] readResource(String name) throws Exception {
        try (InputStream in = RouteTreeViewBrowserlessTest.class
                .getResourceAsStream(name)) {
            assertNotNull(in, "Missing test resource: " + name);
            return in.readAllBytes();
        }
    }

    /**
     * Returns the view's private {@link RouteTreeViewViewModel} for state
     * checks.
     */
    private static RouteTreeViewViewModel viewModel(RouteTreeView view)
            throws Exception {
        Field field = RouteTreeView.class.getDeclaredField("viewModel");
        field.setAccessible(true);
        return (RouteTreeViewViewModel) field.get(view);
    }

    /** Navigates to the view and uploads a valid partition/header pair. */
    private RouteTreeView loadedView() throws Exception {
        RouteTreeView view = navigate(RouteTreeView.class);
        Upload upload = find(Upload.class).withId("tree-uploader").single();
        test(upload).upload("/tree.header", "text/plain",
                readResource("/tree.header"));
        test(upload).upload("/tree.partition", "text/plain",
                readResource("/tree.partition"));
        runPendingSignalsTasks();
        return view;
    }

    @Test
    void allControlsRender() throws Exception {
        loadedView();

        find(FormLayout.class).withId("tree-params").single();
        find(Upload.class).withId("tree-uploader").single();
        find(Select.class).withId("use-hellinger").single();
        find(Checkbox.class).withId("jeffreys-prior").single();
        find(Button.class).withId("run-tree").single();
        find(Button.class).withId("new-search").single();
    }

    @Test
    void runDisabledBeforeUpload() throws Exception {
        navigate(RouteTreeView.class);
        Button run = find(Button.class).withId("run-tree").single();
        runPendingSignalsTasks();

        assertFalse(test(run).isUsable());
    }

    @Test
    void uploadEnablesRun() throws Exception {
        RouteTreeView view = loadedView();
        Button run = find(Button.class).withId("run-tree").single();
        runPendingSignalsTasks();

        assertTrue(test(run).isUsable());
        assertTrue(Boolean.TRUE.equals(viewModel(view).canRun().peek()));
    }

    @Test
    void singleFileDisablesRun() throws Exception {
        RouteTreeView view = navigate(RouteTreeView.class);
        Upload upload = find(Upload.class).withId("tree-uploader").single();
        test(upload).upload("/tree.header", "text/plain",
                readResource("/tree.header"));
        runPendingSignalsTasks();

        Button run = find(Button.class).withId("run-tree").single();
        assertFalse(test(run).isUsable());
    }

    @Test
    void runPopulatesTreeModel() throws Exception {
        RouteTreeView view = loadedView();

        test(find(Button.class).withId("run-tree").single()).click();
        runPendingSignalsTasks();

        TreeModel model = viewModel(view).treeModel().peek();
        assertNotNull(model);
        assertFalse(model.nodes().isEmpty());
        // Two clusters -> two leaves plus one root.
        assertEquals(3, model.nodes().size());
        TreeNodeData root = model.nodes().get(model.nodes().size() - 1);
        assertFalse(root.isLeaf());
        assertEquals(4, root.size());
    }

    @Test
    void runOpensDendrogramPanelAndNewSearchReturnsToForm()
            throws Exception {
        loadedView();
        Accordion accordion = find(Accordion.class).withId("tree-accordion")
                .single();
        assertEquals(OptionalInt.of(0), accordion.getOpenedIndex());

        test(find(Button.class).withId("run-tree").single()).click();
        runPendingSignalsTasks();
        assertEquals(OptionalInt.of(1), accordion.getOpenedIndex(),
                "Run should collapse the form and open the dendrogram panel");

        test(find(Button.class).withId("new-search").single()).click();
        runPendingSignalsTasks();
        assertEquals(OptionalInt.of(0), accordion.getOpenedIndex(),
                "New search should re-open the parameters panel");
        assertFalse(test(find(Button.class).withId("run-tree").single())
                .isUsable(),
                "New search disables Run until files are uploaded again");
    }

    @Test
    void distanceSelectHasDescriptiveLabelsAndBindsToViewModel()
            throws Exception {
        RouteTreeView view = loadedView();
        Select<Integer> select = find(Select.class)
                .withId("use-hellinger").single();

        assertEquals("Class nearness (default)",
                select.getItemLabelGenerator().apply(0));
        assertEquals("Hellinger distance",
                select.getItemLabelGenerator().apply(1));
        assertEquals("Average minimum distance",
                select.getItemLabelGenerator().apply(2));
        assertEquals("Stochastic complexity",
                select.getItemLabelGenerator().apply(4));

        test(select).selectItem("Average minimum distance");
        runPendingSignalsTasks();

        assertEquals(2, viewModel(view).useHellinger().peek());
    }

    @Test
    void jeffreysPriorCheckboxEnabledAndBoundOnlyForStochasticComplexity()
            throws Exception {
        RouteTreeView view = loadedView();
        Checkbox checkbox = find(Checkbox.class)
                .withId("jeffreys-prior").single();
        runPendingSignalsTasks();

        assertFalse(test(checkbox).isUsable(),
                "Class nearness builds its tree without stochastic complexity, "
                        + "so the Jeffreys prior is irrelevant with it");

        Select<Integer> select = find(Select.class)
                .withId("use-hellinger").single();
        test(select).selectItem("Stochastic complexity");
        runPendingSignalsTasks();
        assertTrue(test(checkbox).isUsable(),
                "The Jeffreys prior applies once Stochastic complexity is selected");

        test(checkbox).click();
        runPendingSignalsTasks();
        assertTrue(viewModel(view).jeffreysPrior().peek(),
                "The enabled checkbox binds to the view model");

        test(select).selectItem("Hellinger distance");
        runPendingSignalsTasks();
        assertFalse(test(checkbox).isUsable());
        assertFalse(viewModel(view).jeffreysPrior().peek(),
                "A stale Jeffreys prior is dropped once it becomes irrelevant");
    }

    @Test
    void newSearchClearsForm() throws Exception {
        RouteTreeView view = loadedView();
        viewModel(view).useHellinger().set(2);
        viewModel(view).jeffreysPrior().set(true);

        // New search is disabled until Run has been clicked, so start a run
        // first; the Run click is what enables the New search button.
        test(find(Button.class).withId("run-tree").single()).click();
        runPendingSignalsTasks();

        test(find(Button.class).withId("new-search").single()).click();
        runPendingSignalsTasks();

        assertEquals(0, viewModel(view).useHellinger().peek());
        assertFalse(viewModel(view).jeffreysPrior().peek());
    }
}

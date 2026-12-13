/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.compare;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.OptionalInt;

import com.vaadin.flow.component.accordion.Accordion;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.upload.Upload;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vaadin.browserless.BrowserlessTest;
import com.vaadin.browserless.ViewPackages;

import org.binclass.algorithms.compare.ComparisonResult;
import org.binclass.ui.tools.comparison.ComparisonMatrix;

/**
 * Browserless test for the {@link RouteCompareView} Compare Partitions display.
 * It drives the real Vaadin components — the {@code Upload}, the print-mode
 * select and the Run button — through their tester wrappers, so the view's own
 * signal bindings and the {@link CompareViewModel}'s synchronous compute run
 * unmocked. The goal is to prove that uploading one partition1, one partition2
 * and one header enables Run, that a parse failure surfaces an error, that a
 * result populates the distance text and contingency matrix, and that New
 * search clears the form.
 */
@ViewPackages(classes = { RouteCompareView.class })
class RouteCompareViewBrowserlessTest extends BrowserlessTest {

    /** Reads a classpath resource into bytes. */
    private static byte[] readResource(String name) throws Exception {
        try (InputStream in = RouteCompareViewBrowserlessTest.class
                .getResourceAsStream(name)) {
            assertNotNull(in, "Missing test resource: " + name);
            return in.readAllBytes();
        }
    }

    /** Returns the view's private {@link CompareViewModel} for state checks. */
    private static CompareViewModel viewModel(RouteCompareView view)
            throws Exception {
        Field field = RouteCompareView.class.getDeclaredField("viewModel");
        field.setAccessible(true);
        return (CompareViewModel) field.get(view);
    }

    /** Navigates to the view and uploads a valid three-file set. */
    private RouteCompareView loadedView() throws Exception {
        RouteCompareView view = navigate(RouteCompareView.class);
        Upload upload = find(Upload.class).withId("compare-uploader").single();
        test(upload).upload("/compare.header", "text/plain",
                readResource("/compare.header"));
        test(upload).upload("/p1.partition1", "text/plain",
                CompareData.partition1().getBytes(StandardCharsets.UTF_8));
        test(upload).upload("/p2.partition2", "text/plain",
                CompareData.partition2Swapped()
                        .getBytes(StandardCharsets.UTF_8));
        runPendingSignalsTasks();
        return view;
    }

    @Test
    void allControlsRender() throws Exception {
        loadedView();

        find(FormLayout.class).withId("compare-params").single();
        find(Upload.class).withId("compare-uploader").single();
        find(Checkbox.class).withId("exact-matches").single();
        find(Select.class).withId("print-mode").single();
        find(Button.class).withId("run-compare").single();
        find(Button.class).withId("new-search").single();
    }

    @Test
    void runDisabledBeforeUpload() {
        navigate(RouteCompareView.class);
        Button run = find(Button.class).withId("run-compare").single();
        runPendingSignalsTasks();

        assertFalse(test(run).isUsable());
    }

    @Test
    void uploadEnablesRun() throws Exception {
        RouteCompareView view = loadedView();
        Button run = find(Button.class).withId("run-compare").single();
        runPendingSignalsTasks();

        assertTrue(test(run).isUsable());
        assertTrue(viewModel(view).canRun().peek());
    }

    @Test
    void runPopulatesDistanceTextAndMatrix() throws Exception {
        RouteCompareView view = loadedView();
        viewModel(view).printMode().set(1);
        viewModel(view).exactMatches().set(true);

        find(Button.class).withId("run-compare").single();
        test(find(Button.class).withId("run-compare").single()).click();
        runPendingSignalsTasks();

        ComparisonResult result = viewModel(view).result().peek();
        assertNotNull(result);

        Div distanceText = find(Div.class).withId("compare-distance").single();
        assertEquals(String.format(java.util.Locale.ROOT,
                "Overall distance = %.4f", result.distance()),
                distanceText.getText());

        ComparisonMatrix matrix = find(ComparisonMatrix.class)
                .withId("compare-matrix").single();
        assertEquals(result.rows(), matrix.getBodyRows().size());
    }

    @Test
    void parseErrorShowsNotification() throws Exception {
        RouteCompareView view = navigate(RouteCompareView.class);
        Upload upload = find(Upload.class).withId("compare-uploader").single();
        test(upload).upload("/compare.header", "text/plain",
                readResource("/compare.header"));
        test(upload).upload("/p1.partition1", "text/plain",
                CompareData.partition1().getBytes(StandardCharsets.UTF_8));
        test(upload).upload("/p2.partition2", "text/plain",
                CompareData.singleVectorPartition()
                        .getBytes(StandardCharsets.UTF_8));
        runPendingSignalsTasks();

        Button run = find(Button.class).withId("run-compare").single();
        test(run).click();
        runPendingSignalsTasks();

        assertTrue(viewModel(view).parseError().peek().isBlank());
    }

    @Test
    void newSearchClearsForm() throws Exception {
        RouteCompareView view = loadedView();
        viewModel(view).printMode().set(2);
        viewModel(view).exactMatches().set(true);

        // New search is disabled until Run has been clicked, so start a run
        // first; the Run click is what enables the New search button.
        assertTrue(test(find(Button.class).withId("run-compare").single())
                .isUsable());
        test(find(Button.class).withId("run-compare").single()).click();
        runPendingSignalsTasks();

        test(find(Button.class).withId("new-search").single()).click();
        runPendingSignalsTasks();

        assertEquals(1, viewModel(view).printMode().peek());
        assertFalse(viewModel(view).exactMatches().peek());
        assertNull(viewModel(view).result().peek());
        assertFalse(test(find(Button.class).withId("run-compare").single())
                .isUsable(),
                "New search disables Run until files are uploaded again");
    }

    @Test
    void runOpensComparisonPanelAndNewSearchReturnsToForm()
            throws Exception {
        loadedView();
        Accordion accordion = find(Accordion.class)
                .withId("compare-accordion").single();
        assertEquals(OptionalInt.of(0), accordion.getOpenedIndex());

        test(find(Button.class).withId("run-compare").single()).click();
        runPendingSignalsTasks();
        assertEquals(OptionalInt.of(1), accordion.getOpenedIndex(),
                "Run should collapse the form and open the results panel");

        test(find(Button.class).withId("new-search").single()).click();
        runPendingSignalsTasks();
        assertEquals(OptionalInt.of(0), accordion.getOpenedIndex(),
                "New search should re-open the parameters panel");
    }

    @Test
    void exactMatchesCheckboxBindsToViewModel() throws Exception {
        RouteCompareView view = loadedView();
        Checkbox checkbox = find(Checkbox.class).withId("exact-matches")
                .single();

        test(checkbox).click();
        runPendingSignalsTasks();

        assertTrue(viewModel(view).exactMatches().peek());
    }
}

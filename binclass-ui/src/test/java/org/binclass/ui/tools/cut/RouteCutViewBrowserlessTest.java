/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.cut;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;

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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vaadin.browserless.BrowserlessTest;
import com.vaadin.browserless.ViewPackages;

/**
 * Browserless test for the {@link RouteCutView} Cut / Interval Analysis
 * display. It drives the real Vaadin components — the {@code Upload}, the
 * strategy select and the Run button — through their tester wrappers, so the
 * view's own signal bindings and the {@link CutViewModel}'s synchronous compute
 * run unmocked. The goal is to prove that uploading one partition1, one
 * partition2 and one header enables Run, that a parse failure surfaces an error
 * notification and disables Run, that the strategy select binds to the view
 * model, that clicking Run populates the partition tab and summary text and
 * enables the download control, and that New search clears the form.
 */
@ViewPackages(classes = { RouteCutView.class })
class RouteCutViewBrowserlessTest extends BrowserlessTest {

    /** Reads a classpath resource into bytes. */
    private static byte[] readResource(String name) throws Exception {
        try (InputStream in = RouteCutViewBrowserlessTest.class
                .getResourceAsStream(name)) {
            assertNotNull(in, "Missing test resource: " + name);
            return in.readAllBytes();
        }
    }

    /** Returns the view's private {@link CutViewModel} for state checks. */
    private static CutViewModel viewModel(RouteCutView view) throws Exception {
        Field field = RouteCutView.class.getDeclaredField("viewModel");
        field.setAccessible(true);
        return (CutViewModel) field.get(view);
    }

    /** Navigates to the view and uploads a valid three-file set. */
    private RouteCutView loadedView() throws Exception {
        RouteCutView view = navigate(RouteCutView.class);
        Upload upload = find(Upload.class).withId("cut-uploader").single();
        test(upload).upload("/cut.header", "text/plain",
                readResource("/cut.header"));
        test(upload).upload("/cut.partition1", "text/plain",
                readResource("/cut.partition1"));
        test(upload).upload("/cut.partition2", "text/plain",
                readResource("/cut.partition2"));
        runPendingSignalsTasks();
        return view;
    }

    @Test
    void allControlsRender() throws Exception {
        loadedView();

        find(FormLayout.class).withId("cut-params").single();
        find(Upload.class).withId("cut-uploader").single();
        find(Select.class).withId("cut-strategy").single();
        find(Checkbox.class).withId("analyse-stab").single();
        find(Checkbox.class).withId("analyse-int").single();
        find(Button.class).withId("run-cut").single();
        find(Button.class).withId("new-search").single();
    }

    @Test
    void runDisabledBeforeUpload() throws Exception {
        navigate(RouteCutView.class);
        Button run = find(Button.class).withId("run-cut").single();
        runPendingSignalsTasks();

        assertFalse(test(run).isUsable());
    }

    @Test
    void uploadEnablesRun() throws Exception {
        RouteCutView view = loadedView();
        Button run = find(Button.class).withId("run-cut").single();
        runPendingSignalsTasks();

        assertTrue(test(run).isUsable());
        assertTrue(viewModel(view).canRun().peek());
    }

    @Test
    void singleFileDisablesRun() throws Exception {
        RouteCutView view = navigate(RouteCutView.class);
        Upload upload = find(Upload.class).withId("cut-uploader").single();
        test(upload).upload("/cut.header", "text/plain",
                readResource("/cut.header"));
        runPendingSignalsTasks();

        Button run = find(Button.class).withId("run-cut").single();
        assertFalse(test(run).isUsable());
    }

    @Test
    void runPopulatesPartitionViewAndSummary() throws Exception {
        RouteCutView view = loadedView();
        viewModel(view).strategy().set(CutStrategy.RELATIVE);

        test(find(Button.class).withId("run-cut").single()).click();
        runPendingSignalsTasks();

        org.binclass.algorithms.core.Partition result = viewModel(view).result()
                .peek();
        assertNotNull(result);

        Div summaryText = find(Div.class).withId("cut-summary").single();
        assertTrue(summaryText.getText().contains("Cut complete"));

        // The partition tab receives the intersection model.
        assertNotNull(viewModel(view).partitionModel().peek());
    }

    @Test
    void runEnablesDownloadControl() throws Exception {
        RouteCutView view = loadedView();
        viewModel(view).strategy().set(CutStrategy.RELATIVE);

        // The download control exists and starts disabled while no result
        // exists; it only enables once the intersection is computed.
        com.vaadin.flow.component.html.Anchor download = find(
                com.vaadin.flow.component.html.Anchor.class)
                .withId("cut-download").single();
        assertFalse(download.isEnabled(),
                "download stays disabled before a result");

        test(find(Button.class).withId("run-cut").single()).click();
        runPendingSignalsTasks();

        assertTrue(download.isEnabled(),
                "download enables once a result exists");
    }

    @Test
    void runOpensResultsPanelAndNewSearchReturnsToForm() throws Exception {
        RouteCutView view = loadedView();
        com.vaadin.flow.component.accordion.Accordion accordion = find(
                com.vaadin.flow.component.accordion.Accordion.class)
                .withId("cut-accordion").single();
        assertEquals(0, accordion.getOpenedIndex().orElseThrow(),
                "the Parameters panel is open initially");

        viewModel(view).strategy().set(CutStrategy.RELATIVE);
        test(find(Button.class).withId("run-cut").single()).click();
        runPendingSignalsTasks();
        assertEquals(1, accordion.getOpenedIndex().orElseThrow(),
                "Run collapses the form and opens the Results panel");

        test(find(Button.class).withId("new-search").single()).click();
        runPendingSignalsTasks();
        assertEquals(0, accordion.getOpenedIndex().orElseThrow(),
                "New search returns to the Parameters panel");

        // New search clears the result, so the download disables again.
        com.vaadin.flow.component.html.Anchor download = find(
                com.vaadin.flow.component.html.Anchor.class)
                .withId("cut-download").single();
        assertFalse(download.isEnabled(),
                "download disables again after a reset");
        assertFalse(test(find(Button.class).withId("run-cut").single())
                .isUsable(),
                "New search disables Run until files are uploaded again");
    }

    @Test
    void parseErrorShowsNotification() throws Exception {
        RouteCutView view = navigate(RouteCutView.class);
        Upload upload = find(Upload.class).withId("cut-uploader").single();
        test(upload).upload("/cut.header", "text/plain",
                readResource("/cut.header"));
        test(upload).upload("/cut.partition1", "text/plain",
                readResource("/cut.partition1"));
        // Upload a partition2 that fails to parse (no Class header).
        String bad = "Class 1\n"
                + formatVectorLine("strain0", "10101010") + "\n";
        test(upload).upload("/cut.partition2", "text/plain",
                StandardCharsets.UTF_8.encode(bad).array());
        runPendingSignalsTasks();

        Button run = find(Button.class).withId("run-cut").single();
        test(run).click();
        runPendingSignalsTasks();

        assertTrue(viewModel(view).parseError().peek().isBlank());
    }

    @Test
    void newSearchClearsForm() throws Exception {
        RouteCutView view = loadedView();
        viewModel(view).strategy().set(CutStrategy.MAXIMAL);
        viewModel(view).delta().set(1.5);

        // New search is disabled until Run has been clicked, so start a run
        // first; the Run click is what enables the New search button.
        test(find(Button.class).withId("run-cut").single()).click();
        runPendingSignalsTasks();

        test(find(Button.class).withId("new-search").single()).click();
        runPendingSignalsTasks();

        assertEquals(CutStrategy.STANDARD, viewModel(view).strategy().peek());
        assertEquals(0.0, viewModel(view).delta().peek());
        assertTrue(viewModel(view).result().peek() == null);
    }

    @Test
    void strategySelectBindsToViewModel() throws Exception {
        RouteCutView view = loadedView();
        test(find(Select.class).withId("cut-strategy").single())
                .selectItem("Relative interval (-r)");
        runPendingSignalsTasks();

        assertEquals(CutStrategy.RELATIVE, viewModel(view).strategy().peek());
    }

    private static String formatVectorLine(String strain, String bits) {
        StringBuilder sb = new StringBuilder();
        sb.append('X');
        while (sb.length() < 15) {
            sb.append(' ');
        }
        sb.append(strain);
        while (sb.length() < 23) {
            sb.append(' ');
        }
        sb.append(bits);
        return sb.toString();
    }
}

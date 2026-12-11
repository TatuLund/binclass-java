/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.generate;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.OptionalInt;

import com.vaadin.flow.component.accordion.Accordion;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.radiobutton.RadioButtonGroup;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.upload.Upload;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vaadin.browserless.BrowserlessTest;
import com.vaadin.browserless.ViewPackages;

import org.binclass.components.download.DownloadAnchor;

/**
 * Browserless test for the {@link RouteGenerateView} Data Generator display. It
 * drives the real Vaadin components — the {@code Upload}, the vector-count
 * field, the unique-vectors checkbox, the generator radio group and the Run /
 * New search buttons — through their tester wrappers, so the view's own signal
 * bindings and the {@link GenerateViewModel}'s synchronous generation run
 * unmocked. The goal is to prove that uploading a header/data pair and setting
 * a valid vector count enables Run, that a missing or unparsable file keeps Run
 * disabled, that a run populates the summary text, the lazy preview grid and
 * the download anchor, and that New search clears everything.
 */
@ViewPackages(classes = { RouteGenerateView.class })
class RouteGenerateViewBrowserlessTest extends BrowserlessTest {

    /** Reads a classpath resource into bytes. */
    private static byte[] readResource(String name) throws Exception {
        try (InputStream in = RouteGenerateViewBrowserlessTest.class
                .getResourceAsStream(name)) {
            assertNotNull(in, "Missing test resource: " + name);
            return in.readAllBytes();
        }
    }

    /**
     * Returns the view's private {@link GenerateViewModel} for state checks.
     */
    private static GenerateViewModel viewModel(RouteGenerateView view)
            throws Exception {
        Field field = RouteGenerateView.class.getDeclaredField("viewModel");
        field.setAccessible(true);
        return (GenerateViewModel) field.get(view);
    }

    /** Returns the grid's lazy row backing store for row-count checks. */
    private static List<?> rows(RouteGenerateView view) throws Exception {
        Field field = RouteGenerateView.class.getDeclaredField("rows");
        field.setAccessible(true);
        return (List<?>) field.get(view);
    }

    /** Uploads the shared 100x40 header/data pair through the real Upload. */
    private Upload uploadPair() throws Exception {
        Upload upload = find(Upload.class).withId("generate-uploader")
                .single();
        test(upload).upload("/test.header", "text/plain",
                readResource("/test.header"));
        test(upload).upload("/test.data", "text/plain",
                readResource("/test.data"));
        return upload;
    }

    /**
     * Navigates to the view, uploads a valid pair and sets the required vector
     * count, then flushes signal effects so the Run button's enabled state
     * reflects the current form.
     */
    private RouteGenerateView loadedView() throws Exception {
        RouteGenerateView view = navigate(RouteGenerateView.class);
        uploadPair();
        IntegerField vecs = find(IntegerField.class).withId("vecs-to-gen")
                .single();
        vecs.setValue(10);
        runPendingSignalsTasks();
        return view;
    }

    @Test
    void allControlsRender() throws Exception {
        navigate(RouteGenerateView.class);

        find(FormLayout.class).withId("generate-params").single();
        find(Upload.class).withId("generate-uploader").single();
        find(IntegerField.class).withId("vecs-to-gen").single();
        find(Checkbox.class).withId("unique-vectors").single();
        find(RadioButtonGroup.class).withId("data-gen-type").single();
        find(Button.class).withId("run-generate").single();
        find(Button.class).withId("new-search").single();
        find(Div.class).withId("generate-summary").single();
        find(DownloadAnchor.class).withId("generate-download").single();
        find(Grid.class).withId("generate-preview").single();
    }

    @Test
    void generatorTypeOptionsUseDescriptiveNames() {
        navigate(RouteGenerateView.class);

        RadioButtonGroup<Integer> radio = (RadioButtonGroup<Integer>) find(
                RadioButtonGroup.class).withId("data-gen-type").single();

        assertEquals("Random vectors",
                radio.getItemLabelGenerator().apply(
                        GenerateParametersForm.GENERATOR_RAND));
        assertEquals("Markov chain model",
                radio.getItemLabelGenerator().apply(
                        GenerateParametersForm.GENERATOR_MARKOV));
        assertEquals("Bernoulli model",
                radio.getItemLabelGenerator().apply(
                        GenerateParametersForm.GENERATOR_BERN));
    }

    @Test
    void runDisabledBeforeUpload() {
        navigate(RouteGenerateView.class);
        Button run = find(Button.class).withId("run-generate").single();
        runPendingSignalsTasks();

        assertFalse(test(run).isUsable());
    }

    @Test
    void uploadWithoutVectorCountKeepsRunDisabled() throws Exception {
        RouteGenerateView view = navigate(RouteGenerateView.class);
        uploadPair();
        runPendingSignalsTasks();

        GenerateViewModel vm = viewModel(view);
        assertFalse(Boolean.TRUE.equals(vm.canRun().peek()));
        assertTrue(vm.canRunReason().peek().contains("vector count"));

        Button run = find(Button.class).withId("run-generate").single();
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());
    }

    @Test
    void singleFileDisablesRun() throws Exception {
        RouteGenerateView view = navigate(RouteGenerateView.class);
        Upload upload = find(Upload.class).withId("generate-uploader")
                .single();
        test(upload).upload("/test.header", "text/plain",
                readResource("/test.header"));
        IntegerField vecs = find(IntegerField.class).withId("vecs-to-gen")
                .single();
        vecs.setValue(10);
        runPendingSignalsTasks();

        assertFalse(Boolean.TRUE.equals(viewModel(view).canRun().peek()));
        Button run = find(Button.class).withId("run-generate").single();
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());
    }

    @Test
    void emptyReferenceDisablesRun() throws Exception {
        RouteGenerateView view = navigate(RouteGenerateView.class);
        Upload upload = find(Upload.class).withId("generate-uploader")
                .single();
        test(upload).upload("/test.header", "text/plain",
                readResource("/test.header"));
        test(upload).upload("/empty.data", "text/plain", new byte[0]);
        IntegerField vecs = find(IntegerField.class).withId("vecs-to-gen")
                .single();
        vecs.setValue(10);
        runPendingSignalsTasks();

        GenerateViewModel vm = viewModel(view);
        assertFalse(Boolean.TRUE.equals(vm.canRun().peek()));
        assertTrue(vm.canRunReason().peek().contains("no vectors"));
    }

    @Test
    void uploadAndValidFormEnableRun() throws Exception {
        RouteGenerateView view = loadedView();
        Button run = find(Button.class).withId("run-generate").single();
        runPendingSignalsTasks();

        assertTrue(test(run).isUsable());
        assertTrue(Boolean.TRUE.equals(viewModel(view).canRun().peek()));
    }

    @Test
    void unparsableHeaderDisablesRunAndRecordsParseError() throws Exception {
        RouteGenerateView view = navigate(RouteGenerateView.class);
        GenerateViewModel vm = viewModel(view);
        vm.memoryBuffer().receiveBytes("gen.header",
                "veclen=abc\n".getBytes(StandardCharsets.UTF_8));
        vm.memoryBuffer().receiveBytes("gen.dat",
                readResource("/test.data"));
        vm.uploadValid().update(_ -> vm.memoryBuffer().validate());
        IntegerField vecs = find(IntegerField.class).withId("vecs-to-gen")
                .single();
        vecs.setValue(10);
        runPendingSignalsTasks();

        Button run = find(Button.class).withId("run-generate").single();
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());

        // Running records the failure for the error notification.
        vm.run();
        assertFalse(vm.parseError().peek().isBlank());
    }

    @Test
    void runPopulatesSummaryGridAndDownload() throws Exception {
        RouteGenerateView view = loadedView();

        DownloadAnchor download = find(DownloadAnchor.class)
                .withId("generate-download").single();
        assertFalse(download.isEnabled(),
                "download stays disabled before any data is generated");

        test(find(Button.class).withId("run-generate").single()).click();
        runPendingSignalsTasks();

        Div summaryText = find(Div.class).withId("generate-summary").single();
        assertTrue(summaryText.getText().contains("Generator: RAND"));
        assertTrue(summaryText.getText()
                .contains("Generated 10 vectors of length 40"));

        // One column (the vector component renders name and id itself,
        // §14.4) and ten lazily-fetched rows carrying the generator's naming
        // metadata.
        Grid<?> grid = find(Grid.class).withId("generate-preview").single();
        assertEquals(1, grid.getColumns().size());
        assertEquals(10, rows(view).size());
        org.binclass.algorithms.core.BinaryVector firstRow = (org.binclass.algorithms.core.BinaryVector) rows(
                view).get(0);
        assertEquals("RAND VECT", firstRow.getClassName());
        assertEquals("00001", firstRow.getStrain());

        assertTrue(download.isEnabled());
    }

    @Test
    void bernoulliRunUsesTheSingleClusterGenerator() throws Exception {
        RouteGenerateView view = loadedView();
        @SuppressWarnings("unchecked")
        RadioButtonGroup<Integer> radio = (RadioButtonGroup<Integer>) find(
                RadioButtonGroup.class).withId("data-gen-type").single();
        radio.setValue(GenerateParametersForm.GENERATOR_BERN);
        runPendingSignalsTasks();

        test(find(Button.class).withId("run-generate").single()).click();
        runPendingSignalsTasks();

        Div summaryText = find(Div.class).withId("generate-summary").single();
        assertTrue(summaryText.getText().contains("Generator: BERN"));
        assertEquals(10, rows(view).size());
    }

    @Test
    void uniqueVectorsCheckboxBindsToViewModel() throws Exception {
        RouteGenerateView view = loadedView();
        Checkbox checkbox = find(Checkbox.class)
                .withId("unique-vectors").single();

        test(checkbox).click();
        runPendingSignalsTasks();

        assertTrue(Boolean.TRUE.equals(viewModel(view).uniqueVectors().peek()));
    }

    @Test
    void newSearchClearsFormAndResult() throws Exception {
        RouteGenerateView view = loadedView();
        Accordion accordion = find(Accordion.class)
                .withId("generate-accordion").single();
        assertEquals(OptionalInt.of(0), accordion.getOpenedIndex());

        test(find(Button.class).withId("run-generate").single()).click();
        runPendingSignalsTasks();
        assertNotNull(viewModel(view).result().peek());
        assertEquals(OptionalInt.of(1), accordion.getOpenedIndex(),
                "Run should collapse the form and open the results panel");

        test(find(Button.class).withId("new-search").single()).click();
        runPendingSignalsTasks();

        GenerateViewModel vm = viewModel(view);
        assertNull(vm.result().peek());
        assertEquals("", vm.summary().peek());
        assertEquals("", vm.parseError().peek());
        assertEquals(GenerateParametersForm.defaults(),
                vm.parameters().peek());
        assertEquals(OptionalInt.of(0), accordion.getOpenedIndex(),
                "New search should re-open the parameters panel");

        Div summaryText = find(Div.class).withId("generate-summary").single();
        assertEquals("", summaryText.getText());
        Button run = find(Button.class).withId("run-generate").single();
        runPendingSignalsTasks();
        assertFalse(test(run).isUsable());
    }
}
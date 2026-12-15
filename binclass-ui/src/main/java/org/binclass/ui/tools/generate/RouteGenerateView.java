/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.generate;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import com.vaadin.flow.component.accordion.Accordion;
import com.vaadin.flow.component.accordion.AccordionPanel;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.radiobutton.RadioButtonGroup;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.data.provider.BackEndDataProvider;
import com.vaadin.flow.data.provider.DataProviderListener;
import com.vaadin.flow.data.provider.Query;
import com.vaadin.flow.data.provider.QuerySortOrder;
import com.vaadin.flow.shared.Registration;
import com.vaadin.flow.router.Menu;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.streams.UploadHandler;
import com.vaadin.flow.signals.Signal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.components.partition.Vector;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.RunSearchBar;
import org.binclass.ui.help.HelpSupport;

/**
 * Data Generator display — produces synthetic binary vectors (RAND / MARKOV /
 * BERN) from an uploaded reference header/data pair (`-v` count, `-u` unique
 * vectors, `-G` generator type). The generated set feeds the other displays: it
 * is previewed in a lazily-loaded grid (a single vector column — the
 * {@link Vector} component already shows each row's name and id) and streamed
 * for download as a `.dat` file via {@code VectorWriter.writeAligned}, aligned
 * with the uploaded header so the file works as input elsewhere.
 * <p>
 * The display is organised as an accordion with a Parameters panel and a
 * Results panel: clicking Run collapses the form and opens the Results panel
 * (summary text, download control and the preview grid); New search flips back
 * to the Parameters panel so the next generation can be configured.
 * </p>
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRID.md} §14.4/§14.5: owns a
 * {@link GenerateViewModel}, binds its components to the VM's signals once,
 * forwards user actions as commands, and reacts to results through the view
 * model's result/summary signals. The generation is synchronous, so no EventBus
 * wiring or background executor is needed — updating a signal here rebuilds the
 * bound component automatically.
 * </p>
 */
@NullMarked
@Route("generate")
@Menu(title = "Data Generator", order = 12, icon = "vaadin:code")
public class RouteGenerateView extends VerticalLayout {

    private final transient GenerateViewModel viewModel = new GenerateViewModel();

    private final FormLayout paramsForm = new FormLayout();
    private final Upload uploader = new Upload(createUploadHandler());
    private final IntegerField vecsToGenField = new IntegerField();
    private final Checkbox uniqueVectorsField = new Checkbox();
    private final RadioButtonGroup<Integer> dataGenTypeField = new RadioButtonGroup<>();
    private final RunSearchBar buttonBar = RunSearchBar.withNewSearch();
    private final Button runButton = buttonBar.getRunButton();
    private final Button newSearchButton = buttonBar.getNewSearchButton();

    private final Accordion viewAccordion = new Accordion();
    private final Div summaryText = new Div();
    private final DownloadAnchor download = new DownloadAnchor(
            "Download generated data", viewModel::generatedBytes);
    private final Grid<BinaryVector> vectorsGrid = new Grid<>();

    /**
     * Row backing store for the grid's lazy data adapter — Vaadin fetches rows
     * on demand (offset/limit queries), so large generations of up to 10000
     * vectors stay efficient without rendering every row eagerly. Each row is a
     * generated {@link BinaryVector} carrying the generator's name label and
     * sequential id set by {@code DataGenerator}, which the {@link Vector}
     * component renders alongside the bits.
     */
    private final List<BinaryVector> rows = new ArrayList<>();

    public RouteGenerateView() {
        setId("generate-view");
        summaryText.setId("generate-summary");
        download.setId("generate-download");
        vectorsGrid.setId("generate-preview");
        vectorsGrid.addClassName("generate-preview-grid");
        setSpacing(true);
        setPadding(true);

        add(HelpSupport.headerRow("generate", "Data Generator"), buttonBar);
        buildParamsForm();
        buildResults();
        bindSignals();
        buildPanels();
    }

    private void buildParamsForm() {
        paramsForm.setWidthFull();
        paramsForm.setAutoResponsive(true);
        paramsForm.setAutoRows(true);
        paramsForm.setLabelsAside(true);
        paramsForm.setId("generate-params");
        uploader.setId("generate-uploader");
        uploader.setMaxFiles(2);
        uploader.setAcceptedFileExtensions(".header", ".hdr", ".data", ".dat");
        Tooltip.forComponent(uploader).setText(
                "Upload exactly two reference files: one .header/.hdr file "
                        + "and one .data/.dat file. Selecting both at once is "
                        + "recommended.");

        vecsToGenField.setId("vecs-to-gen");
        vecsToGenField.setLabel("vectors to generate (-v)");
        vecsToGenField.setTooltipText(
                "Number of synthetic vectors to generate (1-10000).");
        vecsToGenField.setRequired(true);
        vecsToGenField.setMin(GenerateParametersForm.MIN_VECS);
        vecsToGenField.setMax(GenerateParametersForm.MAX_VECS);

        uniqueVectorsField.setId("unique-vectors");
        uniqueVectorsField.setLabel("unique vectors (-u)");
        uniqueVectorsField.setTooltipText(
                "When checked, duplicate vectors (equal bit content) are "
                        + "dropped from the generated output.");

        dataGenTypeField.setId("data-gen-type");
        dataGenTypeField.setLabel("generator type (-G)");
        dataGenTypeField.setTooltipText(
                "Random generates purely random binary vectors, Markov chain "
                        + "learns transition probabilities from the reference "
                        + "set and Bernoulli model fits per-bit probabilities "
                        + "to it.");
        dataGenTypeField.setItems(
                GenerateParametersForm.GENERATOR_RAND,
                GenerateParametersForm.GENERATOR_MARKOV,
                GenerateParametersForm.GENERATOR_BERN);
        dataGenTypeField
                .setItemLabelGenerator(RouteGenerateView::generatorLabel);

        buttonBar.setId("generate-actions");
        runButton.setId("run-generate");
        runButton.addClickListener(_ -> {
            viewModel.run();
            showParseErrorIfNeeded();
            // Collapse the form and reveal the results as soon as the
            // generation finished; generation is synchronous, so the grid is
            // already populated when the panel opens.
            viewAccordion.open(1);
        });

        newSearchButton.setId("new-search");
        newSearchButton.addClickListener(_ -> {
            // Back to a fully initial state: drop the uploaded file chips and
            // their buffered bytes along with the results.
            uploader.clearFileList();
            viewModel.reset();
            viewAccordion.open(0);
        });

        // Bind each field two-way to its view-model signal so edits update
        // the source of truth directly. The signals already hold default
        // values, and bindValue propagates those initial values onto the
        // fields on bind; items are set above before binding so they are not
        // cleared.
        vecsToGenField.bindValue(viewModel.vecsToGen(),
                viewModel.vecsToGen()::set);
        uniqueVectorsField.bindValue(viewModel.uniqueVectors(),
                viewModel.uniqueVectors()::set);
        dataGenTypeField.bindValue(viewModel.dataGenType(),
                viewModel.dataGenType()::set);

        paramsForm.add(uploader, vecsToGenField, uniqueVectorsField,
                dataGenTypeField);
        // The uploader spans the full form width so both files sit on one row.
        uploader.setWidthFull();
        paramsForm.setColspan(uploader, 10);
    }

    private void buildResults() {
        download.setDownloadFileName("generated.dat");
        download.setSaveDialog(true);
        // Start disabled: no result exists yet, and the binding in
        // bindSignals() only enables it once generated data exists (§18.5).
        download.setEnabled(false);

        vectorsGrid.setWidthFull();
        // One column per §14.4: the bit strip. The generators stamp the name
        // label and sequential id onto every produced vector (mirroring
        // gendat.c's bv_set_name/bv_set_id), and the Vector component already
        // renders them per row, so separate name/id columns are unnecessary.
        vectorsGrid.addComponentColumn(bv -> {
            Vector vector = new Vector();
            vector.setBits(bv.getEl());
            // No centroid is fitted to synthetic data, so no hover
            // highlighting applies; the name/id feed the vector tooltip.
            vector.setName(bv.getClassName());
            vector.setIdentifier(bv.getStrain());
            return vector;
        }).setHeader("vector");

        // Lazy data adapter: the grid queries this provider for the current
        // viewport (offset/limit), so up to 10000 generated vectors never
        // render eagerly (§14.4).
        @SuppressWarnings("null")
        BackEndDataProvider<BinaryVector, Void> provider = new BackEndDataProvider<>() {

            private static final long serialVersionUID = 1L;

            @Override
            public Stream<BinaryVector> fetch(Query<BinaryVector, Void> query) {
                return rows.stream().skip(query.getOffset())
                        .limit(query.getLimit());
            }

            @Override
            public int size(Query<BinaryVector, Void> query) {
                return rows.size();
            }

            @Override
            public void setSortOrders(List<QuerySortOrder> sortOrders) {
                // The preview grid is not sortable; generated rows keep their
                // generation order.
            }

            @Override
            public Registration addDataProviderListener(
                    DataProviderListener<BinaryVector> listener) {
                // Rows are re-pushed through getDataCommunicator().reset()
                // after every generation, so individual change events are
                // never required.
                return () -> {
                };
            }

            @Override
            public void refreshAll() {
                // No-op: the grid is refreshed as a whole via
                // getDataCommunicator().reset() after each generation.
            }

            @Override
            public void refreshItem(BinaryVector item) {
                // No-op for the same reason as refreshAll().
            }
        };
        vectorsGrid.setItems(provider);
    }

    /**
     * Organises the display as an accordion: panel 0 holds the parameters form
     * (open initially), panel 1 the results area. Run opens the results panel,
     * New search returns to the form.
     */
    private void buildPanels() {
        viewAccordion.setId("generate-accordion");
        viewAccordion.setWidthFull();
        viewAccordion.add("Parameters", paramsForm);

        VerticalLayout results = new VerticalLayout(summaryText, download,
                vectorsGrid);
        results.setId("generate-results");
        results.addClassName("binclass-results-panel");

        AccordionPanel resultsPanel = viewAccordion.add("Generated data",
                results);
        resultsPanel.setId("generate-results-panel");
        resultsPanel.addClassName("binclass-results-panel");

        viewAccordion.open(0);

        add(viewAccordion);
    }

    private void bindSignals() {
        uploader.addAllFinishedListener(_ -> viewModel.uploadValid().update(
                _ -> memoryBuffer().validate()));

        runButton.bindEnabled(viewModel.canRun());

        // Surface the run-block reason as the Run button's tooltip so the
        // user learns why Run is disabled (missing files, invalid count, …).
        Signal.effect(this, () -> Tooltip.forComponent(runButton)
                .setText(viewModel.canRunReason().get()));

        // Surface parse errors as notifications so the user knows they picked
        // the wrong files.
        Signal.effect(this, () -> {
            String error = viewModel.parseError().get();
            if (!error.isBlank()) {
                Notification.show(error);
            }
        });

        // Re-render the summary text and the preview grid whenever a result
        // arrives so both update together.
        Signal.effect(this, () -> {
            summaryText.setText(viewModel.summary().get());
            renderRows(viewModel.result().get());
        });

        // The download control is disabled while no result exists and enabled
        // once generated data exists (§18.5).
        download.bindEnabled(viewModel.canDownload());
    }

    private MultiFileMemoryBuffer memoryBuffer() {
        return viewModel.memoryBuffer();
    }

    private void showParseErrorIfNeeded() {
        String error = viewModel.parseError().peek();
        if (!error.isBlank()) {
            Notification.show(error);
        }
    }

    /**
     * Replaces the grid's row backing store with the generated vectors and
     * resets the lazy data communicator so the grid refetches. Each row keeps
     * its generated name label and sequential id so the Vector component can
     * render them alongside the bits (§14.4).
     */
    private void renderRows(@Nullable VectorSet generated) {
        rows.clear();
        if (generated != null) {
            for (BinaryVector bv : generated) {
                rows.add(bv);
            }
        }
        vectorsGrid.getDataCommunicator().reset();
    }

    /**
     * Maps a {@code -G} code to its radio-button label — full names instead of
     * the CLI acronyms so the choices read clearly.
     */
    private static String generatorLabel(Integer dataGenType) {
        return switch (dataGenType == null ? 0 : dataGenType) {
        case GenerateParametersForm.GENERATOR_MARKOV -> "Markov chain model";
        case GenerateParametersForm.GENERATOR_BERN -> "Bernoulli model";
        default -> "Random vectors";
        };
    }

    @SuppressWarnings("null")
    private UploadHandler createUploadHandler() {
        return event -> {
            try (InputStream in = event.getInputStream()) {
                memoryBuffer().receiveBytes(event.getFileName(),
                        in.readAllBytes());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }
}

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.bootstrap;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.accordion.Accordion;
import com.vaadin.flow.component.accordion.AccordionPanel;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.DetachEvent;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.progressbar.ProgressBar;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.server.streams.UploadHandler;
import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.router.BeforeLeaveEvent;
import com.vaadin.flow.router.BeforeLeaveObserver;
import com.vaadin.flow.router.Menu;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.shared.Registration;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.io.PartitionWriter;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.components.graph.Graph;
import org.binclass.components.partition.Partition;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.NewSearchSupport;
import org.binclass.ui.RunSearchBar;
import org.binclass.ui.UploadedDataLoader;
import org.binclass.ui.classify.CentroidType;
import org.binclass.ui.classify.DistanceType;
import org.binclass.ui.help.HelpSupport;
import org.jsoup.Jsoup;

/**
 * Bootstrap Analysis display (PRD §10, {@code docs/WebUI.PRD.md}) — runs many
 * GLA trials from resampled data and statistically analyses SC values, keeping
 * the best partition.
 * <p>
 * The display is organised as an accordion with a Parameters panel and a
 * Results panel: clicking Run collapses the form and opens the Results panel,
 * where the determinate progress bar tracks trials done / total trials; New
 * search (cancel + back to the form) restores the Parameters panel. The Results
 * panel stacks the result surfaces in one card: {@code #bootstrap-stats} shows
 * the full CLI-equivalent statistical summary, {@code #sc-graph} renders the
 * trial-SC histogram (the SC-vs-k curve does not apply because bootstrap fixes
 * k), {@code #partition-view} shows the best-partition snapshots and a download
 * control downloads the final best partition.
 * </p>
 */
@NullMarked
@Route("bootstrap")
@Menu(title = "Bootstrap", order = 8, icon = "vaadin:calc")
public class RouteBootstrapView extends VerticalLayout
        implements BeforeLeaveObserver {

    private final BootstrapViewModel viewModel = new BootstrapViewModel();

    private final FormLayout paramsForm = new FormLayout();
    private final MultiFileMemoryBuffer memoryBuffer = new MultiFileMemoryBuffer();
    private final Upload uploader = new Upload(createUploadHandler());
    private final IntegerField bootstrapKField = new IntegerField(
            "bootstrap-k (-K)");
    private final IntegerField bootstrapSizeField = new IntegerField(
            "bootstrap-size (-N)");
    private final NumberField epsilonField = new NumberField("epsilon (-E)");
    private final IntegerField bootstrapIField = new IntegerField(
            "bootstrap-i (-I)");
    private final Select<DistanceType> distanceTypeSelect = new Select<>();
    private final Select<CentroidType> centroidTypeSelect = new Select<>();
    private final Checkbox jeffreysPriorField = new Checkbox("jeffreys-prior");
    private final Checkbox classWeightsField = new Checkbox("class-weights");
    private final RunSearchBar buttonBar = RunSearchBar.withNewSearch();
    private final Button runButton = buttonBar.getRunButton();
    private final Button newSearchButton = buttonBar.getNewSearchButton();

    private final Accordion viewAccordion = new Accordion();
    // Range [0, 1] so the view model's fractional progress maps directly to a
    // percentage; the bar advances determinately per completed trial.
    private final ProgressBar progress = new ProgressBar(0, 1);
    private final Div statsText = new Div();
    private final BootstrapStatsTable statsTable = new BootstrapStatsTable();
    private final Graph graphSC = new Graph();
    private final Partition partitionView = new Partition();
    private final DownloadAnchor download = new DownloadAnchor(
            "Download best partition", () -> {
                var result = viewModel.result();
                return result == null || result.bestPartition() == null
                        ? new byte[0]
                        : PartitionWriter.toBytes(result.bestPartition());
            });

    @Nullable
    private Registration unregisterRegistration;

    @SuppressWarnings("null")
    public RouteBootstrapView() {
        setId("bootstrap-view");
        setSpacing(true);
        setPadding(true);

        buildParamsForm();

        add(HelpSupport.headerRow("bootstrap", "Bootstrap Analysis"),
                buttonBar, buildResults());

        // Bind signals to components.
        runButton.bindEnabled(viewModel.canRun());
        progress.setId("bootstrap-progress");
        progress.bindValue(viewModel.progress());
        statsText.setId("bootstrap-status");
        statsText.getElement().setAttribute("class", "bootstrap-status");
        // JSoup-sanitized (Agents.md, §18.3): the run-status line is plain
        // text today, but any markup carried by upload- or config-derived
        // content must not escape as HTML.
        Signal.effect(statsText, () -> statsText
                .setText(Jsoup.parseBodyFragment(
                        viewModel.statsText().get()).body().text()));
        // The statistical summary renders as a labelled one-statistic-per-row
        // table (replacing the old run-on text line).
        statsTable.setId("bootstrap-stats");
        Signal.effect(statsTable, () -> statsTable
                .render(viewModel.statsResult().get()));
        graphSC.setId("sc-graph");
        // Histogram affordances: the global-minimum knob/crosshairs carry no
        // meaning for a distribution (PRD §10.5), so bars replace the line
        // and the "k" prefix is dropped everywhere — the x axis holds real
        // stochastic-complexity bin centres, not class counts. The bare "SC"
        // abbreviation is spelled out so the series label, axis titles and
        // hover tooltips read unambiguously.
        graphSC.setShowMinimum(false);
        graphSC.setBar(true);
        graphSC.setValueLabel("Stochastic complexity");
        graphSC.getElement().setAttribute("x-axis-title",
                "Stochastic complexity");
        graphSC.getElement().setAttribute("y-axis-title", "Trials");
        graphSC.setWidthFull();
        graphSC.setHeight("360px");
        graphSC.bindModel(viewModel.graphModel());
        partitionView.setId("partition-view");
        partitionView.bindPartitionModel(viewModel.partitionModel());
        download.setId("bootstrap-download");
        download.setDownloadFileName("bootstrap.partition");
        // Start disabled: no result exists yet, and the binding only enables
        // it once the analysis has produced a best partition.
        download.setEnabled(false);
        download.bindEnabled(viewModel.canDownload());

        memoryBuffer.setOnReady(this::loadUploadedData);
        uploader.addAllFinishedListener(_ -> viewModel.uploadValid()
                .update(v -> memoryBuffer.validate()));

        // Collapse the form and reveal the results the moment the run
        // starts; running is asynchronous, so the results panel carries the
        // progress bar while the trials advance.
        runButton.addClickListener(_ -> {
            viewModel.setForm(buildForm());
            viewModel.run();
            viewAccordion.open(1);
        });
        // New search cancels a running analysis (through the shared
        // confirmation guard) and flips back to the parameters panel; an idle
        // reset skips the dialog.
        newSearchButton.addClickListener(_ -> NewSearchSupport.confirmNewSearch(
                viewModel.running(), "The bootstrap analysis",
                this::resetToForm));

        viewModel.register();
        unregisterRegistration = viewModel::unregister;
    }

    /** Restores the fully initial state used by the New search action. */
    private void resetToForm() {
        // Back to a fully initial state: drop the uploaded file chips and
        // their buffered bytes, then restore the form defaults.
        uploader.clearFileList();
        memoryBuffer.clear();
        viewModel.reset();
        viewAccordion.open(0);
    }

    @Override
    public void beforeLeave(BeforeLeaveEvent event) {
        if (!viewModel.running().peek()) {
            return;
        }

        BeforeLeaveEvent.ContinueNavigationAction action = event.postpone();
        ConfirmDialog dialog = new ConfirmDialog();
        dialog.setHeader("Bootstrap in progress");
        dialog.setText(
                "A bootstrap analysis is still running. Cancel it and "
                        + "navigate away?");
        dialog.setConfirmText("Cancel run");
        dialog.setConfirmButtonTheme("error primary");
        dialog.setCancelable(true);
        dialog.addConfirmListener(_ -> {
            viewModel.cancel();
            action.proceed();
        });
        dialog.addCancelListener(_ -> action.cancel());
        dialog.open();
    }

    /**
     * Builds the accordion that organises the display into a Parameters panel
     * (panel 0, open initially) and a Results panel (panel 1). The results
     * column stacks the surfaces the constructor wires to the view model's
     * signals.
     *
     * @return the accordion holding the parameters form and results panel
     */
    private Component buildResults() {
        viewAccordion.setId("bootstrap-accordion");
        viewAccordion.setWidthFull();
        viewAccordion.add("Parameters", paramsForm);

        VerticalLayout results = new VerticalLayout(progress, statsText,
                statsTable, graphSC, partitionView, download);
        results.setSpacing(true);
        results.setId("bootstrap-results");
        results.addClassName("binclass-results-panel");

        AccordionPanel resultsPanel = viewAccordion.add("Results", results);
        resultsPanel.setId("bootstrap-results-panel");
        resultsPanel.addClassName("binclass-results-panel");

        viewAccordion.open(0);

        return viewAccordion;
    }

    private void buildParamsForm() {
        paramsForm.setWidthFull();
        paramsForm.setAutoResponsive(true);
        paramsForm.setAutoRows(true);
        paramsForm.setLabelsAside(true);
        paramsForm.setId("bootstrap-params");
        uploader.setId("bootstrap-uploader");
        uploader.setMaxFiles(2);
        uploader.setAcceptedFileExtensions(".data", ".hdr", ".header");
        Tooltip.forComponent(uploader).setText(
                "Upload exactly two files: one .data file and one .header "
                        + "file. Selecting both at once is recommended.");
        bootstrapKField.setId("bootstrap-k");
        bootstrapKField.setLabel("bootstrap-k (-K)");
        bootstrapKField.setTooltipText(
                "Fixed number of clusters for every trial (the engine runs "
                        + "exactly K clusters, same as the CLI -K flag). "
                        + "Required, minimum 1.");
        bootstrapKField.setRequired(true);
        bootstrapKField.setMin(1);
        bootstrapSizeField.setId("bootstrap-size");
        bootstrapSizeField.setLabel("bootstrap-size (-N)");
        bootstrapSizeField.setTooltipText(
                "Number of bootstrap trials to run (default 50).");
        bootstrapSizeField.setMin(1);
        epsilonField.setId("epsilon");
        epsilonField.setLabel("epsilon (-E)");
        epsilonField.setTooltipText(
                "Convergence threshold in the open interval (0, 0.5).");
        bootstrapIField.setId("bootstrap-i");
        bootstrapIField.setLabel("bootstrap-i (-I)");
        bootstrapIField.setTooltipText(
                "Number of resampling iterations for the correlation "
                        + "analysis. 0 omits the resampling summary.");
        bootstrapIField.setMin(0);
        distanceTypeSelect.setId("distance-type");
        distanceTypeSelect.setLabel("distance type");
        distanceTypeSelect.setTooltipText(
                "Distance metric used to measure vectors. Hybrids combine a "
                        + "metric with Shannon codelength.");
        centroidTypeSelect.setId("centroid-type");
        centroidTypeSelect.setLabel("centroid type (-c)");
        centroidTypeSelect.setTooltipText(
                "Strategy used to build initial centroids.");
        jeffreysPriorField.setId("jeffreys-prior");
        jeffreysPriorField.setLabel("jeffreys-prior (-J)");
        jeffreysPriorField.setTooltipText(
                "Use Jeffreys prior for stochastic complexity.");
        classWeightsField.setId("class-weights");
        classWeightsField.setLabel("class-weights (-w)");
        classWeightsField.setTooltipText(
                "Weight clusters by class frequency instead of uniformly.");
        buttonBar.setId("bootstrap-actions");
        runButton.setId("run-bootstrap");

        // Codes 1–6 only (PRD §10.0 decision 3); codes 7/8 are not shown.
        distanceTypeSelect.setItems(Arrays.stream(DistanceType.values())
                .filter(d -> d.code() <= 6).toList());
        distanceTypeSelect.setItemLabelGenerator(DistanceType::label);
        // The CLI's parseCentroidType accepts exactly 1/2/3/5; code 4 is
        // excluded (PRD §10.2).
        centroidTypeSelect.setItems(Arrays.stream(CentroidType.values())
                .filter(c -> c.code() != 4)
                .sorted(Comparator.comparingInt(CentroidType::code))
                .toList());
        centroidTypeSelect.setItemLabelGenerator(CentroidType::label);

        // Bind each field two-way to its view-model signal so edits update the
        // source of truth directly. The signals already hold default values,
        // and bindValue propagates those initial values onto the fields on
        // bind; items are set above before binding so they are not cleared.
        bootstrapKField.bindValue(viewModel.bootstrapK(),
                viewModel.bootstrapK()::set);
        bootstrapSizeField.bindValue(viewModel.bootstrapSize(),
                viewModel.bootstrapSize()::set);
        epsilonField.bindValue(viewModel.epsilon(),
                viewModel.epsilon()::set);
        bootstrapIField.bindValue(viewModel.bootstrapI(),
                viewModel.bootstrapI()::set);
        distanceTypeSelect.bindValue(viewModel.distanceType(),
                viewModel.distanceType()::set);
        centroidTypeSelect.bindValue(viewModel.centroidType(),
                viewModel.centroidType()::set);
        jeffreysPriorField.bindValue(viewModel.jeffreysPrior(),
                viewModel.jeffreysPrior()::set);
        classWeightsField.bindValue(viewModel.classWeights(),
                viewModel.classWeights()::set);

        newSearchButton.setId("new-search");

        paramsForm.add(uploader, bootstrapKField, bootstrapSizeField,
                epsilonField, bootstrapIField, distanceTypeSelect,
                centroidTypeSelect, jeffreysPriorField, classWeightsField);

        uploader.setWidthFull();
        paramsForm.setColspan(uploader, 10);
    }

    /**
     * Builds a {@link BootstrapParametersForm} snapshot from the bound
     * parameter signals. Read outside a reactive context (called from click
     * handlers), so wrap the computed read in Signal.untracked.
     */
    @SuppressWarnings("null")
    private BootstrapParametersForm buildForm() {
        return Signal.untracked(() -> viewModel.parameters().get());
    }

    /**
     * Builds the {@link UploadHandler} that buffers each uploaded file's bytes
     * so the view can pair the header and data files before parsing.
     */
    @SuppressWarnings("null")
    private UploadHandler createUploadHandler() {
        return event -> {
            try (InputStream in = event.getInputStream()) {
                memoryBuffer.receiveBytes(event.getFileName(),
                        in.readAllBytes());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    private void loadUploadedData() {
        try {
            String header = memoryBuffer.getHeader();
            List<String> lines = memoryBuffer.getDataLines();
            var vectorSet = UploadedDataLoader.load(header, lines);
            viewModel.setData(vectorSet);
        } catch (Exception e) {
            statsText.getElement().setText("Upload failed: "
                    + e.getMessage());
        }
    }

    @Override
    protected void onDetach(DetachEvent detachEvent) {
        super.onDetach(detachEvent);
        if (unregisterRegistration != null) {
            unregisterRegistration.remove();
            unregisterRegistration = null;
        }
        viewModel.cancel();
    }
}
/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.fastclassify;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;

import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.card.Card;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.DetachEvent;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.H3;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.Scroller;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.progressbar.ProgressBar;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.server.streams.UploadHandler;
import com.vaadin.flow.component.tabs.TabSheet;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.signals.local.ValueSignal;
import com.vaadin.flow.router.BeforeLeaveEvent;
import com.vaadin.flow.router.BeforeLeaveObserver;
import com.vaadin.flow.router.Menu;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.shared.Registration;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.gla.GLAConfig;
import org.binclass.algorithms.io.CentroidWriter;
import org.binclass.algorithms.io.PartitionWriter;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.components.graph.Graph;
import org.binclass.components.partition.Partition;
import org.binclass.components.partition.PartitionModel;
import org.binclass.components.report.ReportComponent;
import org.binclass.components.tree.Tree;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.NewSearchSupport;
import org.binclass.ui.RunSearchBar;
import org.binclass.ui.UploadedDataLoader;
import org.binclass.ui.classify.ReportTab;
import org.binclass.ui.help.HelpSupport;
import org.jsoup.Jsoup;

/**
 * Fast Classify (Split-GLA) display — a fast k search seeded from the first two
 * vectors, mirroring {@link RouteSemiCumulativeView} but exposing only the
 * flags that matter for split-GLA: {@code -A}, {@code -S}, {@code -J} and
 * {@code -E}.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §7.4: owns a
 * {@link FastClassifyViewModel}, binds its components to the VM's signals once,
 * forwards user actions as commands, and reacts to events through the VM's
 * listener. The view does not populate models or handle search lifecycle itself
 * — updating a signal in the VM rebuilds the bound component automatically.
 */
@NullMarked
@Route("fclassify")
@Menu(title = "Fast Classify", order = 5, icon = "vaadin:bolt")
public class RouteFastClassifyView extends VerticalLayout
        implements BeforeLeaveObserver {

    private final FastClassifyViewModel viewModel = new FastClassifyViewModel();

    private final FormLayout paramsForm = new FormLayout();
    private final MultiFileMemoryBuffer memoryBuffer = new MultiFileMemoryBuffer();
    private final Upload uploader = new Upload(createUploadHandler());
    private final Checkbox useAbsMatchField = new Checkbox("use-abs-match");
    private final IntegerField kStopWhenField = new IntegerField(
            "kstop-when");
    private static final String EPSILON_LABEL = "epsilon (-E)";

    private final Checkbox jeffreysPriorField = new Checkbox(
            "jeffreys-prior");
    private final NumberField epsilonField = new NumberField(EPSILON_LABEL);
    private final RunSearchBar buttonBar = RunSearchBar.withNewSearch();
    private final Button runButton = buttonBar.getRunButton();
    private final Button newSearchButton = buttonBar.getNewSearchButton();

    private final TabSheet fclassTabs = new TabSheet();
    private final Card searchCard = new Card();
    // Range [0, 1] so the view model's fractional progress maps directly to a
    // percentage; setValue(1.0) shows a full bar on completion.
    private final ProgressBar progress = new ProgressBar(0, 1);
    private final Div statusText = new Div();
    private final Div logText = new Div();
    private final VerticalLayout summaryContent = new VerticalLayout();
    private final Graph graphSC = new Graph();
    private final Partition partitionView = new Partition();
    private final ReportComponent reportComponent = new ReportComponent();
    private final Tree dendrogram = new Tree();
    private final Button generateTreeButton = new Button("Generate dendrogram");
    private final Scroller dendrogramScroller = new Scroller();

    // Download controls for the best partition and its centroids, shown once a
    // search completes. Built lazily so they only exist after a result.
    private DownloadAnchor partitionDownload;
    private DownloadAnchor centroidsDownload;
    private HorizontalLayout downloadControls;

    @Nullable
    private Registration unregisterRegistration;

    @Nullable
    private Registration reportBinding;

    @SuppressWarnings("null")
    public RouteFastClassifyView() {
        setId("fclassify-view");
        setSpacing(true);
        setPadding(true);
        setSizeFull();

        add(HelpSupport.headerRow("fclassify", "Fast Classify"), buttonBar);
        buildParamsForm();
        buildTabs();

        add(paramsForm, fclassTabs);

        // Bind signals to components.
        runButton.setEnabled(true);
        runButton.bindEnabled(viewModel.canRun());
        graphSC.bindModel(viewModel.graphPoints());
        partitionView.bindPartitionModel(viewModel.partitionModel());
        reportComponent.setId("report-component-fclassify");
        reportBinding = ReportTab.bind(reportComponent,
                viewModel.partitionModel());

        generateTreeButton.setEnabled(true);
        generateTreeButton.setId("generate-tree-fclassify");
        generateTreeButton.bindEnabled(viewModel.canGenerateTree());
        generateTreeButton.addClickListener(_ -> viewModel.generateTree());
        dendrogram.setId("dendrogram-fclassify");
        dendrogram.bindModel(viewModel.treeModel());

        progress.bindValue(viewModel.progress());
        Signal.effect(progress,
                () -> progress.setIndeterminate(
                        viewModel.progressIndeterminate().get()));
        statusText.bindText(viewModel.statusText());

        // Render one component per progress-log line. bindChildren handles
        // additions, removals and reordering without recreating all children,
        // so the log stays in sync with the view model's list signal as the
        // search posts events.
        logText.bindChildren(viewModel.logLines(), this::renderLogLine);

        // Refresh the download controls whenever a best partition appears or is
        // cleared. The controls are built lazily on first refresh so they only
        // exist after a result arrives.
        Signal.effect(this, () -> {
            viewModel.resultAvailable().get();
            refreshDownloadState();
        });

        memoryBuffer.setOnReady(this::loadUploadedData);
        uploader.addAllFinishedListener(_ -> viewModel.uploadValid()
                .update(v -> memoryBuffer.validate()));

        runButton.addClickListener(_ -> {
            viewModel.setForm(buildForm());
            viewModel.run();
            renderSummary();
            paramsForm.setVisible(false);
            fclassTabs.setVisible(true);
        });
        // Cancelling an in-flight long search is destructive, so New search
        // routes through the shared confirmation guard; an idle reset skips
        // the dialog.
        newSearchButton.addClickListener(_ -> NewSearchSupport.confirmNewSearch(
                viewModel.running(), "The fast classify search",
                this::resetToForm));

        viewModel.register();
        unregisterRegistration = viewModel::unregister;
    }

    @Override
    public void beforeLeave(BeforeLeaveEvent event) {
        if (!viewModel.running().peek()) {
            return;
        }

        BeforeLeaveEvent.ContinueNavigationAction action = event
                .postpone();
        ConfirmDialog dialog = new ConfirmDialog();
        dialog.setHeader("Search in progress");
        dialog.setText(
                "A fast classify search is still running. Cancel it and navigate away?");
        dialog.setConfirmText("Cancel search");
        dialog.setConfirmButtonTheme("error primary");
        dialog.setCancelable(true);
        dialog.addConfirmListener(_ -> {
            viewModel.cancel();
            action.proceed();
        });
        dialog.addCancelListener(_ -> action.cancel());
        dialog.open();
    }

    private void buildParamsForm() {
        paramsForm.setWidthFull();
        paramsForm.setAutoResponsive(true);
        paramsForm.setAutoRows(true);
        paramsForm.setLabelsAside(true);
        paramsForm.setId("fclassify-params");
        uploader.setId("uploader-fclassify");
        uploader.setMaxFiles(2);
        uploader.setAcceptedFileExtensions(".data", ".hdr", ".header");
        Tooltip.forComponent(uploader).setText(
                "Upload exactly two files: one .data file and one .header file. "
                        + "Selecting both at once is recommended.");
        useAbsMatchField.setId("use-abs-match");
        kStopWhenField.setId("kstop-when");
        jeffreysPriorField.setId("jeffreys-prior");
        epsilonField.setId("epsilon");
        buttonBar.setId("fclassify-actions");
        runButton.setId("run-fclassify");
        newSearchButton.setId("new-search");

        useAbsMatchField.setLabel("use-abs-match (-A)");
        useAbsMatchField.setTooltipText(
                "Seed the split with an absolute worst-matching vector pair.");
        kStopWhenField.setLabel("kstop-when (-S)");
        kStopWhenField.setTooltipText(
                "Stop the search when no improvement is seen for this many "
                        + "consecutive cluster counts (default 10).");
        epsilonField.setLabel(EPSILON_LABEL);
        epsilonField.setTooltipText(
                "Convergence threshold in the open interval (0, 0.5).");
        jeffreysPriorField.setLabel("jeffreys-prior (-J)");
        jeffreysPriorField.setTooltipText(
                "Use Jeffreys prior for stochastic complexity.");

        // Bind each field two-way to its view-model signal so edits update the
        // source of truth directly. The signals already hold default values,
        // and
        // bindValue propagates those initial values onto the fields on bind.
        useAbsMatchField.bindValue(viewModel.useAbsMatch(),
                viewModel.useAbsMatch()::set);
        kStopWhenField.bindValue(viewModel.kStopWhen(),
                viewModel.kStopWhen()::set);
        jeffreysPriorField.bindValue(viewModel.jeffreysPrior(),
                viewModel.jeffreysPrior()::set);
        epsilonField.bindValue(viewModel.epsilon(),
                viewModel.epsilon()::set);

        paramsForm.add(uploader, useAbsMatchField, kStopWhenField,
                jeffreysPriorField, epsilonField);

        uploader.setWidthFull();
        paramsForm.setColspan(uploader, 10);
    }

    private void buildTabs() {
        fclassTabs.setId("fclassify-tabs");
        fclassTabs.setWidthFull();

        searchCard.setId("search-panel-fclassify");
        progress.setId("fclassify-progress");
        statusText.setId("fclassify-status");
        logText.setId("fclassify-log");
        graphSC.setId("sc-graph-fclassify");
        partitionView.setId("partition-view-fclassify");
        reportComponent.setId("report-component-fclassify");
        dendrogramScroller.setId("fclassify-dendrogram-scroller");
        dendrogramScroller.addClassName("dendrogram-scroll");

        buildDownloadControls();

        HorizontalLayout searchPanel = new HorizontalLayout(
                new VerticalLayout(progress, statusText, logText),
                downloadControls);
        searchCard.add(searchPanel);
        fclassTabs.add("Search", searchCard);
        graphSC.setWidthFull();
        graphSC.setHeight("500px");
        fclassTabs.add("SC Graph", graphSC);
        fclassTabs.add("Partition", partitionView);
        fclassTabs.add("Report", reportComponent);

        VerticalLayout dendrogramPanel = new VerticalLayout(
                generateTreeButton, dendrogram);
        dendrogramPanel.setSpacing(true);
        dendrogramScroller.setContent(dendrogramPanel);
        fclassTabs.add("Dendrogram", dendrogramScroller);
        fclassTabs.add("Summary", summaryContent);

        renderSummary();
    }

    /**
     * Builds a {@link FastClassifyParametersForm} snapshot from the current
     * field values. Read outside a reactive context (called from the
     * constructor and click handlers), so wrap the computed read in
     * Signal.untracked.
     */
    @SuppressWarnings("null")
    private FastClassifyParametersForm buildForm() {
        return Signal.untracked(() -> viewModel.parameters().get());
    }

    /** Restores the fully initial state used by the New search action. */
    private void resetToForm() {
        // Back to a fully initial state: drop the uploaded file chips and
        // their buffered bytes, then restore the form defaults.
        uploader.clearFileList();
        memoryBuffer.clear();
        viewModel.reset();
        paramsForm.setVisible(true);
        fclassTabs.setVisible(false);
    }

    /**
     * Populates the run-summary tab with the configuration resolved from the
     * form. The New search action lives in the shared action bar below the
     * header instead of inside the summary.
     */
    @SuppressWarnings("null")
    private void renderSummary() {
        summaryContent.removeAll();
        summaryContent.add(new H3("Run summary"));

        FastClassifyParametersForm form = buildForm();
        GLAConfig config = form.toConfig(currentVectorCount());

        addSummaryRow("use-abs-match (-A)",
                Boolean.toString(form.useAbsMatch()));
        addSummaryRow("kstop-when (-S)", Integer.toString(form.kStopWhen()));
        addSummaryRow("jeffreys-prior (-J)",
                Boolean.toString(form.jeffreysPrior()));
        addSummaryRow(EPSILON_LABEL, formatDouble(config.epsilon()));
    }

    private int currentVectorCount() {
        var loaded = viewModel.data().peek();
        return loaded != null && loaded.vectorSet() != null
                ? loaded.vectorSet().size()
                : 0;
    }

    @SuppressWarnings("null")
    private static String formatDouble(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    private void addSummaryRow(String label, String value) {
        Div row = new Div();
        Span labelSpan = new Span(label + ": ");
        labelSpan.getElement().setAttribute(
                "style",
                "font-weight:bold;margin-right:0.5em;");
        row.add(labelSpan, new Span(value));
        summaryContent.add(row);
    }

    /**
     * Builds the partition and centroids download controls shown on the Search
     * tab once a search completes. Each control streams its content in memory
     * from the algorithm writers, so no temp file is written to disk. The
     * controls stay disabled until {@link #refreshDownloadState()} runs after a
     * result arrives.
     */
    private void buildDownloadControls() {
        if (downloadControls != null) {
            return;
        }

        String base = downloadFileName();
        partitionDownload = new DownloadAnchor("Download partition", () -> {
            PartitionModel model = viewModel.partitionModel().peek();
            return model == null ? new byte[0]
                    : PartitionWriter.toBytes(ReportTab.toPartition(model));
        });
        partitionDownload.setDownloadFileName(base + ".partition");
        partitionDownload.setId("fclassify-partition-download");

        centroidsDownload = new DownloadAnchor("Download centroids", () -> {
            InfiniteCentroids c = viewModel.bestCentroids();
            return c == null ? new byte[0] : CentroidWriter.toBytes(c);
        });
        centroidsDownload.setDownloadFileName(base + ".centroids");
        centroidsDownload.setId("fclassify-centroids-download");

        downloadControls = new HorizontalLayout(partitionDownload,
                centroidsDownload);
        downloadControls.setVisible(false);
    }

    /**
     * Refreshes the download controls' visibility and enabled state after a
     * result arrives. The controls appear only when a best partition exists;
     * the centroids control additionally requires carried centroids.
     */
    private void refreshDownloadState() {
        if (downloadControls == null) {
            buildDownloadControls();
        }
        boolean available = viewModel.resultAvailable().peek();
        downloadControls.setVisible(available);
        if (partitionDownload != null) {
            partitionDownload.setEnabled(available);
        }
        if (centroidsDownload != null) {
            centroidsDownload.setEnabled(available
                    && viewModel.bestCentroids() != null);
        }
    }

    /**
     * Derives a download file base name from the loaded vectors, falling back
     * to "binclass" when none are loaded yet.
     */
    private String downloadFileName() {
        String header = memoryBuffer.getHeader();
        if (!header.isBlank()) {
            String firstLine = header.lines().findFirst().orElse("");
            String base = firstLine.trim().replaceAll("\\s+", "_");
            if (!base.isBlank()) {
                return base;
            }
        }
        return "binclass";
    }

    /**
     * Builds the {@link UploadHandler} that buffers each uploaded file's bytes
     * so the view can pair the header and data files before parsing. Replaces
     * the deprecated {@code Receiver}-based upload constructor.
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
            // text is signal-bound (bindText), so the backing signal must be
            // updated — a direct setText throws BindingActiveException.
            viewModel.statusText().set("Upload failed: " + e.getMessage());
        }
    }

    /**
     * Renders a single progress-log entry as a component, bolding the
     * stochastic-complexity portion when present. Called by
     * {@link Div#bindChildren} for each entry in the view model's list signal;
     * must not return {@code null}.
     *
     * @param entry
     *            the value signal holding the raw log line text
     * @return a component rendering the sanitized line, never {@code null}
     */
    private Component renderLogLine(ValueSignal<String> entry) {
        // peek() reads the value without registering a reactive dependency,
        // which is what bindChildren expects from a child factory callback.
        String clean = sanitize(entry.peek());
        int idx = clean.indexOf("(SC = ");
        if (idx >= 0) {
            Div line = new Div();
            Span prefix = new Span(clean.substring(0, idx));
            Span sc = new Span(clean.substring(idx));
            sc.getElement().getStyle().set("font-weight", "bold");
            line.add(prefix, sc);
            return line;
        }
        return new Div(clean);
    }

    /**
     * Sanitizes a raw log line with JSoup content mode so any markup carried by
     * the text is stripped before it is shown to the user.
     *
     * @param raw
     *            the raw log line; may be {@code null} or blank
     * @return the sanitized plain-text line, never {@code null}
     */
    private static String sanitize(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return Jsoup.parseBodyFragment(raw).body().text();
    }

    @Override
    protected void onDetach(DetachEvent detachEvent) {
        super.onDetach(detachEvent);
        if (unregisterRegistration != null) {
            unregisterRegistration.remove();
            unregisterRegistration = null;
        }
        if (reportBinding != null) {
            reportBinding.remove();
            reportBinding = null;
        }
        viewModel.cancel();
    }
}

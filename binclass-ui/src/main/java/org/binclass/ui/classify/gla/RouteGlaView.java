/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.gla;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;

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
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.component.slider.IntegerRangeSliderValue;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.server.streams.UploadHandler;
import com.vaadin.flow.component.tabs.TabSheet;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.router.BeforeLeaveEvent;
import com.vaadin.flow.router.BeforeLeaveObserver;
import com.vaadin.flow.router.Menu;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.shared.Registration;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.gla.GLAConfig;
import org.binclass.algorithms.gla.SearchType;
import org.binclass.algorithms.io.CentroidWriter;
import org.binclass.algorithms.io.PartitionWriter;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.components.graph.Graph;
import org.binclass.components.partition.Partition;
import org.binclass.components.partition.PartitionModel;
import org.binclass.components.report.ReportComponent;
import org.binclass.components.slider.ZoomingRangeSlider;
import org.binclass.components.tree.Tree;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.NewSearchSupport;
import org.binclass.ui.RunSearchBar;
import org.binclass.ui.UploadedDataLoader;
import org.binclass.ui.classify.CentroidType;
import org.binclass.ui.help.HelpSupport;
import org.binclass.ui.classify.DistanceType;
import org.binclass.ui.classify.EmptyCellFix;
import org.binclass.ui.classify.ReportTab;

/**
 * GLA Search display — the flagship view. Mirrors {@code ClassifyCommand} and
 * offers both range and automatic search controlled by the same switches.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §1.6: owns a
 * {@link GlaViewModel}, binds its components to the VM's signals once, forwards
 * user actions as commands, and reacts to events through the VM's listener. The
 * view does not populate models or handle search lifecycle itself — updating a
 * signal in the VM rebuilds the bound component automatically.
 */
@NullMarked
@Route("gla")
@Menu(title = "GLA Search", order = 1, icon = "vaadin:search")
public class RouteGlaView extends VerticalLayout
        implements BeforeLeaveObserver {

    private final GlaViewModel viewModel = new GlaViewModel();

    private final FormLayout paramsForm = new FormLayout();
    private final MultiFileMemoryBuffer memoryBuffer = new MultiFileMemoryBuffer();
    private final Upload uploader = new Upload(createUploadHandler());
    /**
     * Explicit search-strategy selector: automatic SC minimizer (with
     * kstopwhen/kcStopWhen bounds) or range search over the slider-selected
     * k-range. Toggles which range controls are visible below.
     */
    private final Select<SearchType> searchModeSelect = new Select<>();
    /**
     * Single compact two-thumb control replacing the separate kstart (-b) and
     * kstop (-s) fields, used only in range-search mode. The bound tracks the
     * loaded dataset's distinct-vector count; the visible window defaults to a
     * heuristic subset of it and can be widened or narrowed with the built-in
     * zoom buttons.
     */
    private final ZoomingRangeSlider kRangeSlider = new ZoomingRangeSlider();
    /**
     * True while the signal-driven repaint effect writes the slider on its
     * own initiative. The forwarded value-change listener must ignore those
     * echo events: writing back into {@code kStart}/{@code kStop} while the
     * same effect is mid-run would dispose it as an "infinite loop" between
     * effect updates.
     */
    private boolean repaintingSlider;
    private final IntegerField kStopWhenField = new IntegerField(
            "kstopwhen (-S)");
    private final IntegerField kcStopWhenField = new IntegerField(
            "kcStopWhen (-W)");
    private final NumberField epsilonField = new NumberField(
            "epsilon (-E)");
    private final Checkbox decreasingEpsCheckbox = new Checkbox(
            "decreasing-epsilon");
    private final Select<DistanceType> distanceTypeSelect = new Select<>();
    private final Select<CentroidType> centroidTypeSelect = new Select<>();
    private final Select<EmptyCellFix> emptyCellFixSelect = new Select<>();
    private final IntegerField maxIterField = new IntegerField(
            "maxIter (-n)");
    private final Checkbox classWeightsField = new Checkbox(
            "class-weights");
    private final RunSearchBar buttonBar = RunSearchBar.withNewSearch();
    private final Button runButton = buttonBar.getRunButton();
    private final Button newSearchButton = buttonBar.getNewSearchButton();

    private final TabSheet glaTabs = new TabSheet();
    private final Card searchCard = new Card();
    // Range [0, 1] so the view model's fractional progress maps directly to
    // a
    // percentage; setValue(1.0) shows a full bar on completion.
    private final ProgressBar progress = new ProgressBar(0, 1);
    private final Div statusText = new Div();
    private final VerticalLayout summaryContent = new VerticalLayout();
    private final Graph graphSC = new Graph();
    private final Partition partitionView = new Partition();
    private final ReportComponent reportComponent = new ReportComponent();
    private final Tree dendrogram = new Tree();
    private final Button generateTreeButton = new Button("Generate dendrogram");
    private final Scroller dendrogramScroller = new Scroller();

    // Download controls for the best partition and its logged centroids,
    // shown
    // once a search completes. Built lazily so they only exist after a
    // result.
    private DownloadAnchor partitionDownload;

    private DownloadAnchor centroidsDownload;

    /**
     * Downloads the best centroids for every searched k as one log file under a
     * {@code .centroids} extension, so Function Plot and Identify can load it
     * directly.
     */
    private DownloadAnchor centroidLogDownload;
    private HorizontalLayout downloadControls;

    @Nullable
    private Registration unregisterRegistration;

    @Nullable
    private Registration reportBinding;

    @SuppressWarnings("null")
    public RouteGlaView() {
        setId("gla-view");
        setSpacing(true);
        setPadding(true);
        setSizeFull();

        buildParamsForm();
        buildTabs();

        add(HelpSupport.headerRow("gla", "GLA Search"), buttonBar,
                paramsForm, glaTabs);

        // Bind signals to components.
        runButton.setEnabled(true);
        runButton.bindEnabled(viewModel.canRun());
        graphSC.bindModel(viewModel.graphPoints());
        partitionView.bindPartitionModel(viewModel.partitionModel());
        reportComponent.setId("report-component-gla");
        reportBinding = ReportTab.bind(reportComponent,
                viewModel.partitionModel());

        generateTreeButton.setEnabled(true);
        generateTreeButton.setId("generate-tree-gla");
        generateTreeButton.bindEnabled(viewModel.canGenerateTree());
        generateTreeButton.addClickListener(_ -> viewModel.generateTree());
        dendrogram.setId("dendrogram-gla");
        dendrogram.bindModel(viewModel.treeModel());

        // Progress bar: indeterminate for automatic searches, a
        // fraction of the
        // evaluated k-range otherwise. The status text Div is driven by
        // its own
        // signal so search progress and completion stay in sync.
        progress.bindValue(viewModel.progress());
        Signal.effect(progress,
                () -> progress.setIndeterminate(
                        viewModel.progressIndeterminate()
                                .get()));
        statusText.bindText(viewModel.statusText());

        // Refresh the download controls whenever a best partition
        // appears or is
        // cleared, or the search's per-k centroid log becomes
        // available. The controls are built lazily on first refresh so
        // they only
        // exist after a result arrives.
        Signal.effect(this, () -> {
            viewModel.resultAvailable().get();
            viewModel.centroidLogAvailable().get();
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
            glaTabs.setVisible(true);
        });
        // Cancelling an in-flight long search is destructive, so New search
        // routes through the shared confirmation guard; an idle reset skips
        // the dialog.
        newSearchButton.addClickListener(_ -> NewSearchSupport.confirmNewSearch(
                viewModel.running(), "The GLA search", this::resetToForm));

        viewModel.register();
        unregisterRegistration = () -> viewModel.unregister();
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
                "A GLA search is still running. Cancel it and navigate away?");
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
        paramsForm.setId("gla-params");
        uploader.setId("uploader-gla");
        uploader.setMaxFiles(2);
        // A Receiver is set (MultiFileMemoryBuffer), so server-side
        // extension
        // validation would require an UploadHandler. Use
        // client-side-only hints
        // instead; the view validates the exact file pair on upload
        // finished.
        uploader.setAcceptedFileExtensions(".data", ".hdr", ".header");
        Tooltip.forComponent(uploader).setText(
                "Upload exactly two files: one .data file and one .header file. "
                        + "Selecting both at once is recommended.");
        searchModeSelect.setId("search-mode");
        kRangeSlider.setId("k-range");
        kStopWhenField.setId("kstop-when");
        kcStopWhenField.setId("kc-stop-when");
        epsilonField.setId("epsilon");
        decreasingEpsCheckbox.setId("decreasing-eps");
        distanceTypeSelect.setId("distance-type");
        centroidTypeSelect.setId("centroid-type");
        emptyCellFixSelect.setId("empty-cell-fix");
        maxIterField.setId("maxiter");
        classWeightsField.setId("class-weights");
        buttonBar.setId("gla-actions");
        runButton.setId("run-gla");
        newSearchButton.setId("new-search");

        // Labels and tooltips for every control.
        searchModeSelect.setLabel("search mode");
        searchModeSelect.setTooltipText(
                "Automatic runs the two-phase SC minimizer bounded by the "
                        + "kstopwhen/kcStopWhen thresholds. Range search scans "
                        + "every cluster count in the selected k-range.");
        kRangeSlider.setLabel("k-range (-b/-s)");
        kRangeSlider.setTooltipText(
                "Cluster-count range to scan in range-search mode. The visible "
                        + "window defaults to a fraction of the dataset's distinct "
                        + "vector count; use the zoom buttons to narrow or widen it.");
        kStopWhenField.setLabel("kstopwhen (-S)");
        kStopWhenField.setTooltipText(
                "Maximum clusters to search for Split-GLA.");
        kcStopWhenField.setLabel("kcStopWhen (-W)");
        kcStopWhenField.setTooltipText(
                "Steps without SC improvement before stopping the search.");
        epsilonField.setLabel("epsilon (-E)");
        epsilonField.setTooltipText(
                "Convergence threshold in the open interval (0, 0.5). Toggle "
                        + "decreasing-epsilon to reset and halve it each iteration.");
        decreasingEpsCheckbox.setLabel("decreasing-epsilon");
        decreasingEpsCheckbox.setTooltipText(
                "When checked, epsilon is treated as a bare value that resets and "
                        + "halves each GLA iteration instead of being validated.");
        distanceTypeSelect.setLabel("distance type (-f)");
        distanceTypeSelect.setTooltipText(
                "Distance metric used to measure vectors. Hybrids combine a metric "
                        + "with Shannon codelength.");
        centroidTypeSelect.setLabel("centroid type (-c)");
        centroidTypeSelect.setTooltipText(
                "Strategy used to build initial centroids.");
        emptyCellFixSelect.setLabel("empty cell fix (-eX)");
        emptyCellFixSelect.setTooltipText(
                "How to fill an empty cluster: replace its centroid by the worst-match "
                        + "vector, a random vector, or either plus an extra iteration.");
        maxIterField.setLabel("maxIter (-n)");
        maxIterField.setTooltipText(
                "How many times GLA is trialed with different centroids. "
                        + "Supported in both search modes.");
        classWeightsField.setLabel("class weights (-w)");
        classWeightsField.setTooltipText(
                "When checked, weighted codelength is used for assignment: "
                        + "clusters are weighted by their class frequency "
                        + "instead of uniformly.");
        // Enum selects with friendly labels instead of bare numeric
        // codes.
        searchModeSelect.setItems(SearchType.AUTO, SearchType.NAUTO);
        searchModeSelect.setItemLabelGenerator(RouteGlaView::searchModeLabel);
        distanceTypeSelect.setItems(DistanceType.values());
        distanceTypeSelect.setItemLabelGenerator(DistanceType::label);
        centroidTypeSelect.setItems(CentroidType.values());
        centroidTypeSelect.setItemLabelGenerator(CentroidType::label);
        emptyCellFixSelect.setItems(EmptyCellFix.values());
        emptyCellFixSelect.setItemLabelGenerator(EmptyCellFix::label);

        // Bind each field two-way to its view-model signal so edits
        // update the
        // source of truth directly. The signals already hold
        // GLAConfig.DEFAULT
        // values, and bindValue propagates those initial values onto
        // the fields
        // on bind; items are set above before binding so they are not
        // cleared.
        bindParameterFields();

        paramsForm.add(uploader, searchModeSelect,
                kStopWhenField, kcStopWhenField, epsilonField,
                decreasingEpsCheckbox,
                distanceTypeSelect,
                centroidTypeSelect, emptyCellFixSelect,
                maxIterField,
                classWeightsField,
                // The slider is the last form entry: placing it after every
                // other field keeps the two-thumb control wide enough to grab.
                kRangeSlider);

        uploader.setWidthFull();
        kRangeSlider.setWidthFull();
        paramsForm.setColspan(uploader, 10);
        paramsForm.setColspan(kRangeSlider, 10);
    }

    /**
     * Returns the friendly label shown in the search-mode select.
     *
     * @param type
     *            the selected strategy
     * @return "Automatic" for {@link SearchType#AUTO}, otherwise the enum
     *         constant's name in title case
     */
    private static String searchModeLabel(SearchType type) {
        return switch (type) {
        case AUTO -> "Automatic";
        case NAUTO -> "Range search";
        default -> Character.toUpperCase(type.name().charAt(0))
                + type.name().substring(1).toLowerCase(Locale.ROOT);
        };
    }

    private void buildTabs() {
        glaTabs.setId("gla-tabs");
        glaTabs.setWidthFull();

        searchCard.setId("search-panel");
        progress.setId("gla-progress");
        statusText.setId("gla-status");
        graphSC.setId("sc-graph");
        partitionView.setId("partition-view");
        reportComponent.setId("report-component-gla");
        dendrogramScroller.setId("gla-dendrogram-scroller");
        dendrogramScroller.addClassName("dendrogram-scroll");

        // Build the download controls up front so they are non-null
        // when the
        // search panel is assembled; refreshDownloadState() later
        // toggles their
        // visibility once a result arrives.
        buildDownloadControls();

        HorizontalLayout searchPanel = new HorizontalLayout(
                new VerticalLayout(progress, statusText),
                downloadControls);
        searchCard.add(searchPanel);
        glaTabs.add("Search", searchCard);
        // A taller chart makes the SC curve easier to read and lets the
        // global
        // minimum stand out; the web component clamps its own height
        // lower.
        graphSC.setWidthFull();
        graphSC.setHeight("500px");
        glaTabs.add("SC Graph", graphSC);
        glaTabs.add("Partition", partitionView);
        glaTabs.add("Report", reportComponent);

        VerticalLayout dendrogramPanel = new VerticalLayout(
                generateTreeButton, dendrogram);
        dendrogramPanel.setSpacing(true);
        dendrogramScroller.setContent(dendrogramPanel);
        glaTabs.add("Dendrogram", dendrogramScroller);
        glaTabs.add("Summary", summaryContent);

        renderSummary();
    }

    /**
     * Builds a {@link GlaParametersForm} snapshot from the current field
     * values, falling back to {@link GlaParametersForm#defaults()} for controls
     * that are not exposed on the form.
     *
     * @return the resolved parameter form used to build the run configuration
     */
    @SuppressWarnings("null")
    private GlaParametersForm buildForm() {
        // Build from the bound parameter signals so a search always
        // reflects
        // the latest field values rather than reading fields directly.
        // Read
        // outside a reactive context (called from the constructor and
        // click
        // handlers), so wrap the computed read in Signal.untracked.
        return Signal.untracked(() -> viewModel.parameters().get());
    }

    /**
     * Binds every exposed form field two-way to its view-model signal. The
     * write callback ({@code signal::set}) keeps the field and signal in sync,
     * so editing a field updates the source of truth and updating a signal
     * repaints the field.
     */
    private void bindParameterFields() {
        searchModeSelect
                .bindValue(viewModel.searchMode(),
                        viewModel.searchMode()::set);
        // Seed the slider from the signals, treating the "unset" kstop
        // default (0) as the full pre-upload range: the component rejects a
        // start value greater than the end value.
        Integer stopSeed = viewModel.kStop().peek();
        int seedStart = viewModel.kStart().peek() == null ? 1
                : Math.max(1, viewModel.kStart().peek());
        int seedEnd = stopSeed == null || stopSeed < 1
                ? GlaViewModel.PRELOAD_MAX_K
                : Math.min(stopSeed, GlaViewModel.PRELOAD_MAX_K);
        kRangeSlider.setValue(new IntegerRangeSliderValue(seedStart,
                Math.max(seedStart, seedEnd)));
        kRangeSlider.bindMax(viewModel.maxK());
        // Slider edits push into the two source-of-truth signals; user drags
        // only happen while the slider is visible (range-search mode).
        kRangeSlider.addValueChangeListener(event -> {
            if (repaintingSlider) {
                // Echo of the repaint effect's own programmatic write.
                return;
            }
            IntegerRangeSliderValue value = event.getValue();
            if (value != null) {
                int start = value.start() == null ? 1
                        : Math.max(1,
                                value.start());
                viewModel.kStart().set(start);
                viewModel.kStop().set(
                        value.end() == null ? start
                                : Math.max(start,
                                        value.end()));
            }
        });
        // Programmatic signal changes (New search reset, setForm) repaint the
        // slider. The re-writing setValue is a no-op after user drags because
        // the round-tripped value equals the one just pushed.
        Signal.effect(this, () -> {
            int max = viewModel.maxK().get();
            int start = viewModel.kStart().get() == null ? 1
                    : Math.max(1, viewModel.kStart().get());
            int stop = viewModel.kStop().get() == null ? max
                    : viewModel.kStop().get();
            repaintingSlider = true;
            try {
                int lo = Math.min(start, max);
                // A slider event writes kStart before kStop, so a tracked
                // re-run can transiently see start > stop; keep the value
                // well-formed (the record rejects start above end).
                int hi = stop <= 0 || stop > max ? max : stop;
                kRangeSlider.setValue(new IntegerRangeSliderValue(lo,
                        Math.max(lo, hi)));
            } finally {
                repaintingSlider = false;
            }
        });
        // Mode-dependent visibility: automatic hides the slider and shows the
        // -S/-W bounds; range search does the opposite.
        Signal.effect(this, () -> {
            boolean rangeMode = viewModel.searchMode()
                    .get() == SearchType.NAUTO;
            kRangeSlider.setVisible(rangeMode);
            kStopWhenField.setVisible(!rangeMode);
            kcStopWhenField.setVisible(!rangeMode);
        });
        kStopWhenField
                .bindValue(viewModel.kStopWhen(),
                        viewModel.kStopWhen()::set);
        kcStopWhenField
                .bindValue(viewModel.kcStopWhen(),
                        viewModel.kcStopWhen()::set);
        epsilonField.bindValue(viewModel.epsilon(),
                viewModel.epsilon()::set);
        decreasingEpsCheckbox
                .bindValue(viewModel.decreasingEpsilon(),
                        viewModel.decreasingEpsilon()::set);
        distanceTypeSelect
                .bindValue(viewModel.distanceType(),
                        viewModel.distanceType()::set);
        centroidTypeSelect
                .bindValue(viewModel.centroidType(),
                        viewModel.centroidType()::set);
        emptyCellFixSelect
                .bindValue(viewModel.emptyCellFix(),
                        viewModel.emptyCellFix()::set);
        maxIterField.bindValue(viewModel.maxIter(),
                viewModel.maxIter()::set);
        classWeightsField.bindValue(viewModel.classWeights(),
                viewModel.classWeights()::set);
    }

    /** Restores the fully initial state used by the New search action. */
    private void resetToForm() {
        // Back to a fully initial state: drop the uploaded file chips and
        // their buffered bytes, then restore the form defaults.
        uploader.clearFileList();
        memoryBuffer.clear();
        viewModel.reset();
        paramsForm.setVisible(true);
        glaTabs.setVisible(false);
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

        GlaParametersForm form = buildForm();
        GLAConfig config = form.toConfig(currentVectorCount());
        SearchType type = form.determineSearchType();

        addSummaryRow("Search type", String.valueOf(type));
        addSummaryRow("kstart (-b)", Integer.toString(form.kStart()));
        addSummaryRow("kstop (-s)", Integer.toString(form.kStop()));
        addSummaryRow("kstopwhen (-S)",
                Integer.toString(form.kStopWhen()));
        addSummaryRow("kcStopWhen (-W)",
                Integer.toString(form.kcStopWhen()));
        addSummaryRow("epsilon (-E)", formatDouble(config.epsilon()));
        addSummaryRow("decreasing-epsilon",
                Boolean.toString(form.decreasingEpsilon()));
        addSummaryRow("empty cell fix (-eX)",
                EmptyCellFix.fromCode(form.alternateMode())
                        .label());
        addSummaryRow("centroid type (-c)",
                CentroidType.fromCode(form.centroidType())
                        .label());
        addSummaryRow("distance type (-f)",
                DistanceType.fromCode(form.distanceType())
                        .label());
        addSummaryRow("maxIter (-n)",
                Integer.toString(config.maxIter()));
        addSummaryRow("class weights (-w)",
                Boolean.toString(form.classWeights()));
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
            byte[] bytes = model == null ? new byte[0]
                    : PartitionWriter.toBytes(ReportTab.toPartition(model));
            return bytes;
        });
        partitionDownload.setDownloadFileName(base + ".partition");
        partitionDownload.setId("gla-partition-download");

        centroidsDownload = new DownloadAnchor("Download centroids", () -> {
            InfiniteCentroids c = viewModel.bestCentroids();
            byte[] bytes = c == null ? new byte[0] : CentroidWriter.toBytes(c);
            return bytes;
        });
        centroidsDownload.setDownloadFileName(base + ".centroids");
        centroidsDownload.setId("gla-centroids-download");

        // The centroid log is downloadable as .centroids: the same multi-record
        // format Function Plot and Identify parse, so the file round-trips
        // directly into those views' uploads.
        centroidLogDownload = new DownloadAnchor("Download centroid log",
                () -> CentroidWriter.toBytesBestPerK(viewModel.centroidLog()));
        centroidLogDownload.setDownloadFileName(base + ".centroids");
        centroidLogDownload.setId("gla-centroid-log-download");

        downloadControls = new HorizontalLayout(partitionDownload,
                centroidsDownload, centroidLogDownload);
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
        if (centroidLogDownload != null) {
            centroidLogDownload.setEnabled(available
                    && viewModel.centroidLogAvailable().peek());
        }
    }

    /**
     * Derives a download file base name from the loaded vectors, falling back
     * to "binclass" when none are loaded yet.
     */
    private String downloadFileName() {
        String header = memoryBuffer.getHeader();
        if (!header.isBlank()) {
            String firstLine = header.lines().findFirst()
                    .orElse("");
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
     *
     * @return an upload handler storing each uploaded file under its name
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

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.localsearch;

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
import org.binclass.ui.classify.DistanceType;
import org.binclass.ui.classify.EmptyCellFix;
import org.binclass.ui.classify.Heuristic;
import org.binclass.ui.classify.ReportTab;
import org.binclass.ui.help.HelpSupport;

/**
 * Local Search display — focused on heuristic local search (cycler {@code -r7},
 * adaptive {@code -r8}). Reuses the GLA parameter form shape but narrows scope
 * to heuristic-related flags and shows per-operator progress. Follows the MVVM
 * pattern from {@code docs/WebUI.PRD.md} §1.6: owns a
 * {@link LocalSearchViewModel}, binds its components to the VM's signals once,
 * forwards user actions as commands, and reacts to events through the VM's
 * listener.
 */
@NullMarked
@Route("local-search")
@Menu(title = "Local Search", order = 2, icon = "vaadin:crosshairs")
public class RouteLocalSearchView extends VerticalLayout
        implements BeforeLeaveObserver {

    private final LocalSearchViewModel viewModel = new LocalSearchViewModel();

    private final FormLayout paramsForm = new FormLayout();
    private final MultiFileMemoryBuffer memoryBuffer = new MultiFileMemoryBuffer();
    private final Upload uploader = new Upload(createUploadHandler());
    private final Select<Heuristic> heuristicSelect = new Select<>();
    /**
     * Explicit search-strategy selector: automatic SC minimizer (with
     * kstopwhen/kcStopWhen bounds) or range search over the slider-selected
     * k-range. Toggles which range controls are visible below.
     */
    private final Select<SearchType> searchModeSelect = new Select<>();
    /**
     * Single compact two-thumb control for the kstart/kstop range bounds, used
     * only in range-search mode. The bound tracks the loaded dataset's
     * distinct-vector count; the visible window defaults to a heuristic subset
     * of it and can be widened or narrowed with the built-in zoom buttons.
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
    private final IntegerField heuristicCountField = new IntegerField(
            "heuristicCount (-j)");
    private final NumberField epsilonField = new NumberField("epsilon (-E)");
    private final Checkbox decreasingEpsCheckbox = new Checkbox(
            "decreasing-epsilon");
    private final Select<DistanceType> distanceTypeSelect = new Select<>();
    private final Select<CentroidType> centroidTypeSelect = new Select<>();
    private final Select<EmptyCellFix> emptyCellFixSelect = new Select<>();
    private final Checkbox jeffreysPriorCheckbox = new Checkbox(
            "jeffreysPrior (-J)");
    private final Checkbox classWeightsField = new Checkbox(
            "class-weights");
    private final RunSearchBar buttonBar = RunSearchBar.withNewSearch();
    private final Button runButton = buttonBar.getRunButton();
    private final Button newSearchButton = buttonBar.getNewSearchButton();

    private final TabSheet localTabs = new TabSheet();
    private final Card searchCard = new Card();
    // Range [0, 1] so the view model's fractional progress maps directly to a
    // percentage; setValue(1.0) shows a full bar on completion.
    private final ProgressBar progress = new ProgressBar(0, 1);
    private final Div statusText = new Div();
    private final Span operatorLabel = new Span("Operator improvements");
    private final OperatorLog operatorLog = new OperatorLog();
    private final VerticalLayout summaryContent = new VerticalLayout();
    private final Graph graphSC = new Graph();
    private final Partition partitionView = new Partition();
    private final ReportComponent reportComponent = new ReportComponent();
    private final Tree dendrogram = new Tree();
    private final Button generateTreeButton = new Button("Generate dendrogram");
    private final Scroller dendrogramScroller = new Scroller();

    // Download controls for the best partition and its logged centroids, shown
    // once a search completes. Built lazily so they only exist after a result.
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
    public RouteLocalSearchView() {
        setId("local-search-view");
        setSizeFull();
        setSpacing(true);
        setPadding(true);

        buildParamsForm();
        buildTabs();

        add(HelpSupport.headerRow("local-search", "Local Search"),
                buttonBar, paramsForm, localTabs);

        // Bind signals to components.
        runButton.setEnabled(true);
        runButton.bindEnabled(viewModel.canRun());
        graphSC.bindModel(viewModel.graphPoints());
        partitionView.bindPartitionModel(viewModel.partitionModel());
        reportComponent.setId("report-component-localsearch");
        reportBinding = ReportTab.bind(reportComponent,
                viewModel.partitionModel());

        generateTreeButton.setEnabled(true);
        generateTreeButton.setId("generate-tree-local");
        generateTreeButton.bindEnabled(viewModel.canGenerateTree());
        generateTreeButton.addClickListener(_ -> viewModel.generateTree());
        dendrogram.setId("dendrogram-local");
        dendrogram.bindModel(viewModel.treeModel());

        // Progress bar: indeterminate for automatic searches, a fraction of the
        // evaluated k-range otherwise. The status text Div is driven by its own
        // signal so search progress and completion stay in sync.
        progress.bindValue(viewModel.progress());
        Signal.effect(progress,
                () -> progress.setIndeterminate(
                        viewModel.progressIndeterminate().get()));
        statusText.bindText(viewModel.statusText());

        // Visual operator log: legend, per-{@code k} success squares and the
        // completion statistic bars. Bound to its own model signal so it
        // re-renders live as operators succeed and finalises on completion.
        operatorLog.setId("local-operator-log");
        operatorLog.bindModel(viewModel.operatorLogModel());

        // Refresh the download controls whenever a best partition appears or is
        // cleared, or the search's per-k centroid log becomes available. The
        // controls are built lazily on first refresh so they only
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
            localTabs.setVisible(true);
        });
        // Cancelling an in-flight long search is destructive, so New search
        // routes through the shared confirmation guard; an idle reset skips
        // the dialog.
        newSearchButton.addClickListener(_ -> NewSearchSupport.confirmNewSearch(
                viewModel.running(), "The local search", this::resetToForm));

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
                "A local search is still running. Cancel it and navigate away?");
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
        paramsForm.setId("local-params");
        uploader.setId("uploader-gla");
        uploader.setMaxFiles(2);
        // A Receiver is set (MultiFileMemoryBuffer), so server-side extension
        // validation would require an UploadHandler. Use client-side-only hints
        // instead; the view validates the exact file pair on upload finished.
        uploader.setAcceptedFileExtensions(".data", ".hdr", ".header");
        Tooltip.forComponent(uploader).setText(
                "Upload exactly two files: one .data file and one .header file. "
                        + "Selecting both at once is recommended.");
        heuristicSelect.setId("heuristic");
        searchModeSelect.setId("search-mode");
        kRangeSlider.setId("k-range");
        kStopWhenField.setId("kstop-when");
        kcStopWhenField.setId("kc-stop-when");
        heuristicCountField.setId("heuristic-count");
        epsilonField.setId("epsilon");
        decreasingEpsCheckbox.setId("decreasing-eps");
        distanceTypeSelect.setId("distance-type");
        centroidTypeSelect.setId("centroid-type");
        emptyCellFixSelect.setId("empty-cell-fix");
        jeffreysPriorCheckbox.setId("jeffreys-prior");
        classWeightsField.setId("class-weights");
        buttonBar.setId("localsearch-actions");
        runButton.setId("run-local");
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
                "Maximum clusters to search for Split-GLA (automatic mode).");
        kcStopWhenField.setLabel("kcStopWhen (-W)");
        kcStopWhenField.setTooltipText(
                "Steps without SC improvement before stopping the search "
                        + "(automatic mode).");
        heuristicSelect.setLabel("heuristic (-r)");
        heuristicSelect.setTooltipText(
                "Local search operator (1..8). 7 cycles through all operators, "
                        + "8 adapts selection by success rate.");
        heuristicCountField.setLabel("heuristicCount (-j)");
        heuristicCountField.setTooltipText(
                "Number of operator applications. One is added internally.");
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
        jeffreysPriorCheckbox.setLabel("jeffreysPrior (-J)");
        jeffreysPriorCheckbox.setTooltipText(
                "Use the Jeffreys prior for stochastic complexity instead of a "
                        + "uniform prior.");
        classWeightsField.setLabel("class weights (-w)");
        classWeightsField.setTooltipText(
                "When checked, weighted codelength is used for assignment: "
                        + "clusters are weighted by their class frequency "
                        + "instead of uniformly.");

        // Enum selects with friendly labels instead of bare numeric codes.
        heuristicSelect.setItems(Heuristic.values());
        heuristicSelect.setItemLabelGenerator(Heuristic::label);
        searchModeSelect.setItems(SearchType.AUTO, SearchType.NAUTO);
        searchModeSelect.setItemLabelGenerator(
                RouteLocalSearchView::searchModeLabel);
        distanceTypeSelect.setItems(DistanceType.values());
        distanceTypeSelect.setItemLabelGenerator(DistanceType::label);
        centroidTypeSelect.setItems(CentroidType.values());
        centroidTypeSelect.setItemLabelGenerator(CentroidType::label);
        emptyCellFixSelect.setItems(EmptyCellFix.values());
        emptyCellFixSelect.setItemLabelGenerator(EmptyCellFix::label);

        // Bind each field two-way to its view-model signal so edits update the
        // source of truth directly. The signals already hold GLAConfig.DEFAULT
        // values, and bindValue propagates those initial values onto the fields
        // on bind; items are set above before binding so they are not cleared.
        bindParameterFields();

        paramsForm.add(uploader, heuristicSelect, searchModeSelect,
                kStopWhenField, kcStopWhenField,
                heuristicCountField,
                epsilonField, decreasingEpsCheckbox, distanceTypeSelect,
                centroidTypeSelect, emptyCellFixSelect, jeffreysPriorCheckbox,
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
        localTabs.setId("local-tabs");
        localTabs.setWidthFull();

        searchCard.setId("local-search-panel");
        progress.setId("local-progress");
        statusText.setId("local-status");
        graphSC.setId("sc-graph");
        partitionView.setId("partition-view");
        reportComponent.setId("report-component-localsearch");
        dendrogramScroller.setId("local-dendrogram-scroller");
        dendrogramScroller.addClassName("dendrogram-scroll");

        // Build the download controls up front so they are non-null when the
        // search panel is assembled; refreshDownloadState() later toggles their
        // visibility once a result arrives.
        buildDownloadControls();

        HorizontalLayout searchPanel = new HorizontalLayout(
                new VerticalLayout(progress, statusText, operatorLabel,
                        operatorLog),
                downloadControls);
        searchCard.add(searchPanel);
        localTabs.add("Search", searchCard);
        // A taller chart makes the SC curve easier to read and lets the global
        // minimum stand out; the web component clamps its own height lower.
        graphSC.setWidthFull();
        graphSC.setHeight("500px");
        localTabs.add("SC Graph", graphSC);
        localTabs.add("Partition", partitionView);

        VerticalLayout dendrogramPanel = new VerticalLayout(
                generateTreeButton, dendrogram);
        dendrogramPanel.setSpacing(true);
        dendrogramScroller.setContent(dendrogramPanel);
        localTabs.add("Dendrogram", dendrogramScroller);
        localTabs.add("Summary", summaryContent);
        localTabs.add("Report", reportComponent);

        renderSummary();
    }

    /**
     * Binds every exposed form field two-way to its view-model signal. The
     * write callback ({@code signal::set}) keeps the field and signal in sync,
     * so editing a field updates the source of truth and updating a signal
     * repaints the field.
     */
    private void bindParameterFields() {
        heuristicSelect.bindValue(viewModel.heuristic(),
                viewModel.heuristic()::set);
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
                ? org.binclass.ui.classify.gla.GlaViewModel.PRELOAD_MAX_K
                : Math.min(stopSeed,
                        org.binclass.ui.classify.gla.GlaViewModel.PRELOAD_MAX_K);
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
            Integer start = viewModel.kStart().get();
            Integer stop = viewModel.kStop().get();
            repaintingSlider = true;
            try {
                int lo = start == null || start < 1 ? 1
                        : Math.min(start, max);
                // A slider event writes kStart before kStop, so a tracked
                // re-run can transiently see start > stop; keep the value
                // well-formed (the record rejects start above end).
                int hi = stop == null || stop <= 0 || stop > max ? max
                        : stop;
                kRangeSlider.setValue(
                        new IntegerRangeSliderValue(lo, Math.max(lo, hi)));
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
        heuristicCountField.bindValue(viewModel.heuristicCount(),
                viewModel.heuristicCount()::set);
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
        localTabs.setVisible(false);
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

        LocalSearchParametersForm form = buildForm();
        GLAConfig config = form.toConfig(currentVectorCount());

        addSummaryRow("Search type",
                String.valueOf(form.searchMode()));
        addSummaryRow("k-range (-b/-s)",
                form.kStart() + ".." + form.kStop());
        addSummaryRow("Heuristic",
                Heuristic.fromCode(form.heuristic()).label());
        addSummaryRow("heuristicCount (-j)",
                Integer.toString(form.heuristicCount()));
        addSummaryRow("epsilon (-E)", formatDouble(config.epsilon()));
        addSummaryRow("decreasing-epsilon",
                Boolean.toString(form.decreasingEpsilon()));
        addSummaryRow("distance type (-f)",
                DistanceType.fromCode(form.distanceType()).label());
        addSummaryRow("centroid type (-c)",
                CentroidType.fromCode(form.centroidType()).label());
        addSummaryRow("empty cell fix (-eX)",
                EmptyCellFix.fromCode(form.alternateMode()).label());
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
        partitionDownload.setId("local-partition-download");

        centroidsDownload = new DownloadAnchor("Download centroids", () -> {
            InfiniteCentroids c = viewModel.bestCentroids();
            byte[] bytes = c == null ? new byte[0] : CentroidWriter.toBytes(c);
            return bytes;
        });
        centroidsDownload.setDownloadFileName(base + ".centroids");
        centroidsDownload.setId("local-centroids-download");

        // The centroid log is downloadable as .centroids: the same multi-record
        // format Function Plot and Identify parse, so the file round-trips
        // directly into those views' uploads.
        centroidLogDownload = new DownloadAnchor("Download centroid log",
                () -> CentroidWriter.toBytesBestPerK(viewModel.centroidLog()));
        centroidLogDownload.setDownloadFileName(base + ".centroids");
        centroidLogDownload.setId("local-centroid-log-download");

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
            centroidsDownload.setEnabled(
                    available && viewModel.bestCentroids() != null);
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

    /**
     * Builds a {@link LocalSearchParametersForm} snapshot from the current
     * field values, falling back to
     * {@link LocalSearchParametersForm#defaults()} for controls that are not
     * exposed on the form.
     *
     * @return the resolved parameter form used to build the run configuration
     */
    @SuppressWarnings("null")
    private LocalSearchParametersForm buildForm() {
        // Build from the bound parameter signals so a search always reflects
        // the
        // latest field values rather than reading fields directly. Read outside
        // a
        // reactive context (called from the constructor and click handlers), so
        // wrap the computed read in Signal.untracked to allow inner
        // signal.get()
        // calls.
        return Signal.untracked(() -> viewModel.parameters().get());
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

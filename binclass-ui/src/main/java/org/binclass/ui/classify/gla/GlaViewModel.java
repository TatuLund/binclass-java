/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.gla;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.signals.local.ValueSignal;

import org.binclass.components.slider.SearchRangeWindow;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.TreeNode;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.events.AbstractEvent;
import org.binclass.algorithms.events.PartitionResult;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.algorithms.events.SearchCompleted;
import org.binclass.algorithms.events.SearchProgress;
import org.binclass.algorithms.eventbus.EventBus;
import org.binclass.algorithms.gla.AutomaticSearch;
import org.binclass.algorithms.gla.GLAConfig;
import org.binclass.algorithms.gla.RangeSearch;
import org.binclass.algorithms.gla.SearchType;
import org.binclass.algorithms.tree.TreeBuilder;
import org.binclass.components.graph.GraphModel;
import org.binclass.components.graph.GraphPoint;
import org.binclass.components.partition.PartitionModel;
import org.binclass.components.tree.TreeModel;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.classify.AutomaticSearchProgressTracker;
import org.binclass.ui.classify.CentroidType;
import org.binclass.ui.classify.DistanceType;
import org.binclass.ui.classify.EmptyCellFix;

/**
 * UI-free view model for the GLA Search display. Hosts all state as
 * {@link ValueSignal}s, runs searches on a single-threaded virtual-thread
 * executor so one user's searches are serialized, and implements
 * {@link EventBus#EventBusListener()} so it can react to per-{@code k} progress
 * and best-partition snapshots pushed by the algorithms.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §1.6: the view binds
 * its components to these signals once and forwards user actions as commands;
 * updating a signal here rebuilds the bound component automatically. No Vaadin
 * component is referenced inside, so it stays unit-testable in plain JUnit 6.
 * </p>
 */
@NullMarked
public final class GlaViewModel implements EventBus.EventBusListener {

    /**
     * Display key attached to this view's searches; filters the shared bus.
     * Matches the default key of {@code RangeSearch(vectorSet, config)}.
     */
    private static final String DISPLAY = "gla";

    /**
     * Placeholder upper bound for the range-search slider before any data has
     * been loaded. Replaced with the count of distinct bit patterns
     * ({@link VectorSet#uniqueSize()}) as soon as a vector set arrives, so the
     * slider never allows scanning far beyond the largest meaningful k.
     */
    public static final int PRELOAD_MAX_K = 256;

    /** Loaded vectors plus their configuration, held as a single signal. */
    public record LoadedData(VectorSet vectorSet) {
    }

    private final ValueSignal<LoadedData> data;
    private final ValueSignal<Boolean> running;
    private final ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid;
    private final ValueSignal<PartitionModel> partitionModel;
    private final ValueSignal<GraphModel> graphPoints;
    private final ValueSignal<String> statusText;

    /**
     * Exposed parameter signals, bound two-way to the form fields by the view.
     */
    private final ValueSignal<Integer> kStart = new ValueSignal<>(1);
    private final ValueSignal<Integer> kStop = new ValueSignal<>(0);
    private final ValueSignal<Integer> kStopWhen = new ValueSignal<>(
            GLAConfig.DEFAULT.kstopwhen());
    private final ValueSignal<Integer> kcStopWhen = new ValueSignal<>(
            GLAConfig.DEFAULT.kcStopWhen());
    private final ValueSignal<Double> epsilon = new ValueSignal<>(
            GLAConfig.DEFAULT.epsilon());
    private final ValueSignal<Boolean> decreasingEpsilon = new ValueSignal<>(
            false);
    private final ValueSignal<DistanceType> distanceType = new ValueSignal<>(
            DistanceType.HAMMING);
    private final ValueSignal<CentroidType> centroidType = new ValueSignal<>(
            CentroidType.CLASSIC);
    private final ValueSignal<EmptyCellFix> emptyCellFix = new ValueSignal<>(
            EmptyCellFix.WORST_MATCH);
    private final ValueSignal<Integer> maxIter = new ValueSignal<>(0);
    /** Use class weights instead of uniform weights ({@code -w}). */
    private final ValueSignal<Boolean> classWeights = new ValueSignal<>(
            false);
    /**
     * Explicitly selected search strategy, toggled by the view's mode select.
     * {@link SearchType#AUTO} shows the when-to-stop bounds ({@code -S}/{@code
     * -W}); {@link SearchType#NAUTO} shows the k-range slider instead.
     */
    private final ValueSignal<SearchType> searchMode = new ValueSignal<>(
            SearchType.AUTO);
    /**
     * Upper bound for the range-search slider, refreshed from
     * {@link VectorSet#uniqueSize()} whenever a vector set is loaded. Starts at
     * {@link #PRELOAD_MAX_K} so the control has a sane value pre-upload.
     */
    private final ValueSignal<Integer> maxK = new ValueSignal<>(
            PRELOAD_MAX_K);

    /**
     * Reactive form validity derived from the parameter signals above. Only the
     * epsilon range is checked: with the explicit mode selector, kstop
     * ({@code -s}) and kstopwhen ({@code -S}) belong to different modes and can
     * no longer conflict on the same submission.
     */
    private final Signal<Boolean> formValid = Signal.computed(() -> {
        double eps = epsilon.get();
        return decreasingEpsilon.get() || (eps > 0.0 && eps < 0.5);
    });

    private final ValueSignal<Double> progress = new ValueSignal<>(0.0);
    private final ValueSignal<Boolean> resultAvailable = new ValueSignal<>(
            false);

    /**
     * Progress tracker for the running automatic search: computes a determinate
     * fraction whose assumed endpoint grows as new best partitions reveal
     * higher cluster counts. {@code null} while a range search runs or when no
     * search is active.
     */
    @Nullable
    AutomaticSearchProgressTracker autoProgress;

    /**
     * Whether the most recent search left a per-{@code k} centroid log
     * available for download. Flipped when the search future completes and the
     * log is captured, so the view can refresh its download controls
     * deterministically after the asynchronous completion event.
     */
    private final ValueSignal<Boolean> centroidLogAvailable = new ValueSignal<>(
            false);

    /**
     * Best partition found so far, kept for on-demand dendrogram generation.
     */
    @Nullable
    private Partition bestPartition;

    /**
     * Centroids matching the best partition found so far, carried by the search
     * events. Set whenever a result carries them and consumed when applying a
     * best-partition snapshot so the Partition tab can render real centroids
     * instead of empty ones.
     */
    @Nullable
    private InfiniteCentroids bestCentroids;

    /**
     * Best centroids found for each cluster count {@code k} searched by the
     * most recent search (one centroid set per k), captured from the search
     * result when it completes. Backs the centroid-log download.
     */
    @Nullable
    private Map<Integer, InfiniteCentroids> centroidLog;

    /**
     * Whether jeffreys prior was requested for the current search, threaded
     * through to {@code TreeBuilder.makeTreePnn} when a dendrogram is built.
     */
    private boolean jeffreysPrior;

    private final ValueSignal<TreeModel> treeModel = new ValueSignal<>(null);

    /**
     * Whether the current search has finished or been cancelled, so late events
     * arriving after {@link #cancel()} are ignored and do not resurrect a dead
     * result on the Partition tab. Volatile because the worker thread reads it
     * while the UI thread writes it in {@link #cancel()}.
     */
    private volatile boolean finished;

    /**
     * The in-flight search (or tree generation) as a plain executor
     * {@link Future}, so {@link #cancel()} can interrupt the worker thread. A
     * {@code
     * CompletableFuture} created with {@code supplyAsync} cannot be used here:
     * {@code cancel(true)} on it ignores {@code mayInterruptIfRunning} and the
     * GLA loop keeps running to completion after cancellation.
     */
    @Nullable
    Future<?> task;

    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().factory());

    /** Lowest cluster count of the current range search, for progress. */
    private int kstart = 1;
    /** Highest cluster count of the current range search, for progress. */
    private int kstop = 1;

    @Nullable
    private GlaParametersForm form;

    /**
     * Creates a view model with empty data, not running, and no results yet.
     */
    public GlaViewModel() {
        this.data = new ValueSignal<>(null);
        this.running = new ValueSignal<>(false);
        this.uploadValid = new ValueSignal<>(
                new MultiFileMemoryBuffer.UploadValidation(false, ""));
        // Start with a non-empty model so the Partition component's initial
        // effect run (model.get().clusters()) does not NPE before any result
        // arrives, mirroring how graphPoints starts as an empty-but-valid
        // model.
        this.partitionModel = new ValueSignal<>(emptyPartition());
        this.graphPoints = new ValueSignal<>(emptyGraph());
        this.statusText = new ValueSignal<>("");
    }

    /**
     * Returns a valid non-empty placeholder graph model used before any data
     * has been loaded, so the bound chart never sees {@code null}.
     *
     * @return an empty-but-valid {@link GraphModel}
     * 
     * 
     *         /** Returns a valid non-empty placeholder partition model used
     *         before any result arrives, so the bound Partition component's
     *         initial effect run does not dereference a {@code null} value.
     *
     * @return an empty-but-valid {@link PartitionModel}
     */
    /**
     * Returns a valid non-empty placeholder graph model used before any data
     * has been loaded, so the bound chart never sees {@code null}.
     *
     * @return an empty-but-valid {@link GraphModel}
     */
    private static GraphModel emptyGraph() {
        return GraphModel.empty();
    }

    /**
     * Returns a valid non-empty placeholder partition model used before any
     * result arrives, so the bound Partition component's initial effect run
     * does not dereference a {@code null} value.
     *
     * @return an empty-but-valid {@link PartitionModel}
     */
    private static PartitionModel emptyPartition() {
        return new PartitionModel(Double.NaN, 0, 0, Double.NaN, List.of());
    }

    /**
     * Returns the signal holding the loaded vectors, or {@code null} when none
     * are loaded yet.
     *
     * @return the loaded-data signal
     */
    public ValueSignal<LoadedData> data() {
        return data;
    }

    /**
     * Returns the signal tracking whether a search is currently running.
     *
     * @return the running signal (initially {@code false})
     */
    public ValueSignal<Boolean> running() {
        return running;
    }

    /**
     * Returns the signal holding the best-partition presentation model, updated
     * live during a search and on completion.
     *
     * @return the partition-model signal (initially {@code null})
     */
    public ValueSignal<PartitionModel> partitionModel() {
        return partitionModel;
    }

    /**
     * Returns the signal holding the ordered SC-curve points, appended to as
     * each {@code k} is evaluated.
     *
     * @return the graph-model signal (initially an empty placeholder)
     */
    public ValueSignal<GraphModel> graphPoints() {
        return graphPoints;
    }

    /**
     * Returns the signal holding human-readable status text for the Search tab.
     *
     * @return the status-text signal (initially blank)
     */
    public ValueSignal<String> statusText() {
        return statusText;
    }

    /**
     * Derives whether a search can start: vectors are loaded and no other
     * search is running. Bound to the Run button's enabled state by the view.
     *
     * @return a signal that is {@code true} when a search may run
     */
    public Signal<Boolean> canRun() {
        return Signal.computed(() -> {
            // Read each leaf via tracked get() so the effect that binds this
            // signal registers a dependency on all four; peek() would leave
            // zero usages and Vaadin throws MissingSignalUsageException.
            LoadedData loaded = data.get();
            return loaded != null && loaded.vectorSet() != null
                    && !running.get()
                    && uploadValid.get().valid()
                    && formValid.get();
        });
    }

    /**
     * Returns the signal tracking whether every exposed field holds a valid
     * value. Bound to the Run button's enabled state by the view so a search
     * can start only once the form is valid, not merely after upload.
     *
     * @return the form-validity signal (initially invalid)
     */
    public Signal<Boolean> formValid() {
        return formValid;
    }

    /**
     * Returns the signal bound to the {@code kstart (-b)} field.
     */
    public ValueSignal<Integer> kStart() {
        return kStart;
    }

    /**
     * Returns the signal bound to the {@code kstop (-s)} field.
     */
    public ValueSignal<Integer> kStop() {
        return kStop;
    }

    /**
     * Returns the signal bound to the {@code kstopwhen (-S)} field.
     */
    public ValueSignal<Integer> kStopWhen() {
        return kStopWhen;
    }

    /**
     * Returns the signal bound to the {@code kcStopWhen (-W)} field.
     */
    public ValueSignal<Integer> kcStopWhen() {
        return kcStopWhen;
    }

    /**
     * Returns the signal bound to the {@code epsilon (-E)} field.
     */
    public ValueSignal<Double> epsilon() {
        return epsilon;
    }

    /**
     * Returns the signal bound to the {@code decreasing-epsilon} checkbox.
     */
    public ValueSignal<Boolean> decreasingEpsilon() {
        return decreasingEpsilon;
    }

    /**
     * Returns the signal bound to the distance-type select.
     */
    public ValueSignal<DistanceType> distanceType() {
        return distanceType;
    }

    /**
     * Returns the signal bound to the centroid-type select.
     */
    public ValueSignal<CentroidType> centroidType() {
        return centroidType;
    }

    /**
     * Returns the signal bound to the empty-cell-fix select.
     */
    public ValueSignal<EmptyCellFix> emptyCellFix() {
        return emptyCellFix;
    }

    /**
     * Returns the signal bound to the {@code maxIter (-n)} field.
     */
    public ValueSignal<Integer> maxIter() {
        return maxIter;
    }

    /**
     * Returns the signal for the {@code -w} class-weights option: when true,
     * codelength assignments weight clusters by their class frequency.
     */
    public ValueSignal<Boolean> classWeights() {
        return classWeights;
    }

    /**
     * Returns the signal bound to the search-mode select:
     * {@link SearchType#AUTO} (automatic SC minimizer) or
     * {@link SearchType#NAUTO} (range search over the slider-selected k-range).
     */
    public ValueSignal<SearchType> searchMode() {
        return searchMode;
    }

    /**
     * Returns the signal holding the maximum allowed final cluster count for
     * the range-search slider. Updated to the count of distinct vectors
     * whenever new data is loaded.
     */
    public ValueSignal<Integer> maxK() {
        return maxK;
    }

    /**
     * Builds the current {@link GlaParametersForm} snapshot from the bound
     * parameter signals, falling back to {@link GLAConfig#DEFAULT} for values
     * not exposed on the form. Reactive: reads every signal so effects that
     * depend on it recompute when any field changes.
     */
    public Signal<GlaParametersForm> parameters() {
        return Signal.computed(() -> new GlaParametersForm(
                "",
                kStart.get(),
                kStop.get(),
                kStopWhen.get(),
                kcStopWhen.get(),
                epsilon.get(),
                decreasingEpsilon.get(),
                GLAConfig.DEFAULT.heuristic(),
                emptyCellFix.get().code(),
                false,
                centroidType.get().code(),
                false,
                false,
                classWeights.get(),
                false,
                false,
                0.0,
                false,
                false,
                distanceType.get().code(),
                maxIter.get(),
                GLAConfig.DEFAULT.heuristicCount(),
                GLAConfig.DEFAULT.safetyLimit(),
                GLAConfig.DEFAULT.iterBase(),
                "",
                searchMode.get()));
    }

    /**
     * Returns the signal carrying search progress as a fraction in
     * {@code [0, 1]}. Both search modes report determinate values: range
     * searches advance through the evaluated {@code kstart..kstop} interval,
     * automatic searches follow the growing-endpoint estimate from
     * {@link AutomaticSearchProgressTracker}.
     *
     * @return the progress signal (initially {@code 0})
     */
    public ValueSignal<Double> progress() {
        return progress;
    }

    /**
     * Stores the resolved parameter form and publishes its validity so the Run
     * button can gate on it. Called by the view after the user fills in (or
     * resets) the controls.
     *
     * @param newForm
     *            the current form values, or {@code null} to clear them
     */
    public void setForm(@Nullable GlaParametersForm newForm) {
        this.form = newForm;
        if (newForm != null) {
            kStart.set(newForm.kStart());
            kStop.set(newForm.kStop());
            kStopWhen.set(newForm.kStopWhen());
            kcStopWhen.set(newForm.kcStopWhen());
            epsilon.set(newForm.epsilon());
            decreasingEpsilon.set(newForm.decreasingEpsilon());
            distanceType.set(DistanceType.fromCode(newForm.distanceType()));
            centroidType.set(CentroidType.fromCode(newForm.centroidType()));
            emptyCellFix.set(EmptyCellFix.fromCode(newForm.alternateMode()));
            maxIter.set(newForm.maxIter());
            classWeights.set(newForm.classWeights());
            searchMode.set(newForm.searchMode());
        }
    }

    /**
     * Returns the signal tracking whether exactly one header and one data file
     * were uploaded. Bound to the Run button's enabled state by the view so a
     * search can start only once the upload set is valid.
     *
     * @return the upload-validation signal (initially invalid)
     */
    public ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid() {
        return uploadValid;
    }

    /**
     * Stores the loaded vectors so subsequent searches have something to
     * cluster.
     *
     * @param vectorSet
     *            the parsed vectors (must not be {@code null})
     */
    public void setData(VectorSet vectorSet) {
        data.update(_ -> new LoadedData(vectorSet));
        // Clamp the range-search slider to the largest meaningful k: the count
        // of distinct bit patterns, since duplicate vectors never change the
        // achievable partition.
        int uniqueSize = Math.max(1, vectorSet.uniqueSize());
        maxK.set(uniqueSize);
        clampSelectionToDefaultWindow();
        statusText.update(_ -> "Loaded " + vectorSet.size() + " vectors.");
    }

    /**
     * Refits the committed k-start/k-stop into the slider's heuristic default
     * window ({@link SearchRangeWindow#defaultUpper}) so a newly arrived
     * dataset always shows in-window choices. Doing this at the source keeps
     * the view's repaint effect and the component's own bound clamping from
     * ping-ponging value-change events across effects.
     */
    private void clampSelectionToDefaultWindow() {
        if (maxK.peek() == null || maxK.peek() >= Integer.MAX_VALUE) {
            return;
        }
        int upper = Math.max(2,
                SearchRangeWindow.defaultUpper(maxK.peek()));
        // peek() rather than get(): setData runs outside any effect's
        // reactive context, so a tracked read would be denied.
        Integer startNow = kStart.peek();
        Integer stopNow = kStop.peek();
        int lo = startNow == null ? 1
                : Math.max(1,
                        Math.min(startNow, upper));
        int stop = stopNow == null || stopNow <= 0 ? upper
                : Math.min(stopNow, upper);
        kStart.set(lo);
        kStop.set(Math.max(lo, stop));
    }

    /**
     * Returns the stored parameter form, if any.
     *
     * @return the last form passed to {@link #setForm}, or {@code null}
     */
    @Nullable
    public GlaParametersForm getForm() {
        return form;
    }

    /**
     * Runs a search on the single-threaded executor. The Run button's enabled
     * state is bound to {@link #canRun()} by the view, which disables it while
     * a search runs and re-enables it on completion or cancellation, so no
     * explicit per-button disable is needed here. Builds the config from the
     * stored form and submits either an automatic or range search depending on
     * the resolved {@link SearchType}. Progress and best-partition events
     * update the graph and partition signals; completion sets the final result
     * signal.
     */
    public void run() {
        if (data.peek() == null) {
            return;
        }
        running.set(true);
        finished = false;
        bestCentroids = null;
        bestPartition = null;
        centroidLog = null;
        centroidLogAvailable.update(_ -> false);
        treeModel.update(_ -> null);
        // Start each run from an empty SC curve and partition: unlike other
        // search engines this VM appends progress points to the carried-over
        // model, so a stale curve from a previous run would otherwise blend
        // into (garble) the new one.
        graphPoints.update(_ -> emptyGraph());
        partitionModel.update(_ -> emptyPartition());
        statusText.set("Search started…");

        VectorSet vectorSet = data.peek().vectorSet();
        // Build from the bound parameter signals so a search always reflects
        // the latest field values rather than a stale snapshot. Read outside a
        // reactive context (run() is called from a click handler), so wrap the
        // computed read in Signal.untracked to allow inner signal.get() calls.
        GlaParametersForm boundForm = Signal
                .untracked(() -> parameters().get());
        GLAConfig config = boundForm.toConfig(vectorSet.size());
        SearchType type = boundForm.determineSearchType();

        // Track the evaluated range so range searches report a fraction of
        // the selected k-width; automatic searches instead get a determinate
        // tracker whose assumed endpoint (the kstopwhen step margin) grows as
        // new best partitions reveal higher cluster counts.
        this.kstart = Math.max(1, boundForm.kStart());
        this.kstop = (type == SearchType.NAUTO && boundForm.kStop() > 0)
                ? boundForm.kStop()
                : vectorSet.size();
        progress.set(0.0);
        autoProgress = type == SearchType.NAUTO ? null
                : new AutomaticSearchProgressTracker(config.kstopwhen(),
                        Math.max(1, vectorSet.uniqueSize()));

        // Submit as a plain Future so cancel() can interrupt the virtual
        // thread running the search: the GLA loops check
        // Thread.currentThread().isInterrupted() and unwind promptly, which a
        // CompletableFuture.cancel(true) never achieves.
        task = executor.submit(() -> {
            try {
                Object result = type == SearchType.NAUTO
                        ? new RangeSearch(vectorSet, config)
                                .run(kstart, kstop)
                        : new AutomaticSearch(vectorSet, config).run();
                if (!finished) {
                    // Capture the per-k centroid log before clearing the
                    // running flag so observers that wake up on
                    // running == false already see the log (and its
                    // availability signal) for the download anchor.
                    captureCentroidLog(result);
                    statusText.set("Search complete.");
                }
                return result;
            } catch (RuntimeException failure) {
                if (!finished) {
                    statusText.set(
                            "Search failed: " + failure.getMessage());
                }
                return null;
            } finally {
                running.set(false);
                // A naturally completed search always reports a full bar (the
                // view's ProgressBar spans [0, 1]); a cancelled one freezes at
                // its last fraction, honestly reflecting how much of the
                // assumed range it covered before cancellation.
                if (!finished) {
                    progress.set(1.0);
                }
            }
        });
    }

    /**
     * Captures the per-{@code k} best-centroid log from a completed search
     * result so the view can offer it as a download. Both search flavors expose
     * the same shape through {@code centroidLog()}.
     *
     * @param result
     *            the value the search future completed with (may be
     *            {@code null})
     */
    private void captureCentroidLog(@Nullable Object result) {
        Map<Integer, InfiniteCentroids> log = switch (result) {
        case AutomaticSearch.Result auto -> auto.centroidLog();
        case RangeSearch.Result range -> range.centroidLog();
        default -> Map.of();
        };
        centroidLog = log;
        centroidLogAvailable.update(_ -> !log.isEmpty());
    }

    /**
     * Cancels the in-flight search, if any, and re-enables the Run button.
     * Called by the view's {@code onDetach} so no stray task outlives the UI.
     */
    public void cancel() {
        finished = true;
        bestCentroids = null;
        bestPartition = null;
        centroidLog = null;
        centroidLogAvailable.update(_ -> false);
        treeModel.update(_ -> null);
        if (task != null) {
            // FutureTask from ExecutorService.submit propagates the interrupt
            // to the worker thread, stopping the GLA loops.
            task.cancel(true);
            task = null;
        }
        // Clear the flag unconditionally: running can be forced true (e.g. in
        // tests) without a task, and no task may ever outlive cancel().
        running.set(false);
    }

    /**
     * Restores every form field to its default value, drops the loaded data and
     * invalidates the upload so a fresh GLA search starts from the initial
     * state. Called by the view's New search action.
     */
    public void reset() {
        cancel();
        data.set(null);
        statusText.set("");
        // Clear the result views immediately so the Graph/Partition tabs do
        // not keep rendering the previous run's models until the next run
        // starts (run() clears them again defensively).
        graphPoints.update(_ -> emptyGraph());
        partitionModel.update(_ -> emptyPartition());
        kStart.set(1);
        kStop.set(0);
        kStopWhen.set(GLAConfig.DEFAULT.kstopwhen());
        kcStopWhen.set(GLAConfig.DEFAULT.kcStopWhen());
        epsilon.set(GLAConfig.DEFAULT.epsilon());
        decreasingEpsilon.set(false);
        distanceType.set(DistanceType.HAMMING);
        centroidType.set(CentroidType.CLASSIC);
        emptyCellFix.set(EmptyCellFix.WORST_MATCH);
        maxIter.set(0);
        classWeights.set(false);
        searchMode.set(SearchType.AUTO);
        maxK.set(PRELOAD_MAX_K);
        uploadValid.set(new MultiFileMemoryBuffer.UploadValidation(false, ""));
    }

    /**
     * Registers this view model as an event-bus listener. Called by the view on
     * attach.
     */
    public void register() {
        EventBus.get().registerEventBusListener(this);
    }

    /**
     * Unregisters the listener. Called by the view on detach.
     */
    public void unregister() {
        EventBus.get().unregisterEventBusListener(this);
    }

    @Override
    public void eventFired(AbstractEvent event) {
        if (finished) {
            return;
        }
        // The EventBus is a JVM-wide singleton; ignore search events emitted
        // under a different display key so other views' searches cannot
        // overwrite this view's signals.
        if (event instanceof SearchBestPartition(String display, var result)
                && DISPLAY.equals(display)) {
            if (autoProgress != null) {
                // The automatic scan is still running: grow the determinate
                // bar's assumed endpoint so it tracks bestK plus the engine's
                // stop margin instead of stalling at the initial guess.
                autoProgress.extend(result.kmin());
            }
            applyResult(result);
        } else if (event instanceof SearchCompleted(String display, var result)
                && DISPLAY.equals(display)) {
            applyResult(result);
        } else if (event instanceof SearchProgress(String display, int k,
                double sc, _) && DISPLAY.equals(display)) {
            appendPoint(k, sc);
            statusText.set("Evaluated k=" + k + " (SC = "
                    + String.format(Locale.ROOT, "%.2f", sc) + ")");
            updateProgress(k);
        }
    }

    /**
     * Applies a best-partition snapshot: builds the partition model from the
     * carried {@link Partition} and updates both the partition and graph
     * signals.
     *
     * @param result
     *            the event payload (must not be {@code null})
     */
    private void applyResult(PartitionResult result) {
        if (finished) {
            return;
        }
        Partition partition = result.partition();
        // The search events now carry the best-partition centroids alongside
        // the partition, so remember them for the next model rebuild.
        bestCentroids = result.centroids();
        bestPartition = partition;
        jeffreysPrior = form != null && form.jeffreysPrior();
        boolean available = partition != null;
        resultAvailable.update(_ -> available);
        if (available) {
            assert bestCentroids != null
                    : "Best centroids must not be null when partition is available";
            partitionModel.update(_ -> GlaViewTranslator.toPartitionModel(
                    partition, bestCentroids, result.scmin()));
        }
    }

    /**
     * Returns whether a best partition has been produced by the current search,
     * so the view can show or hide its download controls. Bound to the same
     * signal that drives the Partition tab.
     *
     * @return the result-availability signal (initially {@code false})
     */
    public ValueSignal<Boolean> resultAvailable() {
        return resultAvailable;
    }

    /**
     * Returns the best-partition centroids captured from the most recent search
     * event, or {@code null} when none were carried. Used to build a centroid
     * download after completion.
     *
     * @return the best partition's centroids, or {@code null} if unavailable
     */
    @Nullable
    public InfiniteCentroids bestCentroids() {
        return bestCentroids;
    }

    /**
     * Returns the best centroids found for each cluster count {@code k} of the
     * most recent search (one centroid set per k searched), ascending by
     * cluster count, or an empty map when no search has completed yet. Backs
     * the centroid-log download offered by the view.
     *
     * @return the per-{@code k} best centroids (never {@code null})
     */
    public Map<Integer, InfiniteCentroids> centroidLog() {
        return centroidLog == null ? Map.of() : centroidLog;
    }

    /**
     * Returns whether a per-{@code k} centroid log is available from the most
     * recent completed search. The view binds its download controls to this
     * signal so they update deterministically when the search future completes,
     * independently of the asynchronous event-bus delivery.
     *
     * @return the centroid-log-availability signal (initially {@code false})
     */
    public ValueSignal<Boolean> centroidLogAvailable() {
        return centroidLogAvailable;
    }

    /**
     * Returns the signal holding the flattened dendrogram model, populated when
     * {@link #generateTree()} completes. Bound to the Tree component by the
     * view so it re-renders automatically once generation finishes.
     *
     * @return the tree-model signal (initially {@code null})
     */
    public ValueSignal<TreeModel> treeModel() {
        return treeModel;
    }

    /**
     * Derives whether a dendrogram may be generated: a best partition exists
     * and no search is running. Bound to the Generate button's enabled state by
     * the view.
     *
     * @return a signal that is {@code true} when a dendrogram can be built
     */
    public Signal<Boolean> canGenerateTree() {
        return Signal.computed(() -> resultAvailable.get()
                && !running.get());
    }

    /**
     * Builds the dendrogram for the best partition on the single-threaded
     * executor. Reads the stored partition and centroids outside a reactive
     * context so it can be called from a click handler, then flattens the
     * resulting {@link TreeNode} into a {@link TreeModel} that updates the
     * bound signal when generation completes. A no-op when no result is
     * available yet.
     */
    public void generateTree() {
        Partition partition = bestPartition;
        if (partition == null || bestCentroids == null) {
            return;
        }
        boolean prior = jeffreysPrior;
        // Snapshot each cluster's label and size before makeTreePnn mutates the
        // partition in place, so leaf sizes reflect the true dataset rather
        // than
        // the post-merge counts makeTreePnn leaves behind.
        Map<String, String> labels = new HashMap<>();
        Map<String, Integer> sizes = new HashMap<>();
        GlaViewTranslator.buildLeafMaps(partition, labels, sizes);
        // Capture the centroids in a local so a cancel() that nulls the field
        // before the task starts cannot break the generator.
        InfiniteCentroids centroids = bestCentroids;
        task = executor.submit(() -> {
            try {
                TreeNode root = TreeBuilder.makeTreePnn(partition, centroids,
                        prior);
                treeModel.update(_ -> GlaViewTranslator.toTreeModel(
                        partition, root, labels, sizes));
            } catch (RuntimeException failure) {
                statusText.set(
                        "Dendrogram failed: " + failure.getMessage());
            }
        });
    }

    /**
     * Appends a single SC point to the curve signal when its value is finite.
     *
     * @param k
     *            the cluster count just evaluated
     * @param sc
     *            the stochastic complexity for that count
     */
    private void appendPoint(int k, double sc) {
        if (!Double.isFinite(sc)) {
            return;
        }
        graphPoints.update(model -> {
            List<GraphPoint> next = new ArrayList<>(model.points());
            next.add(new GraphPoint(k, sc));
            return new GraphModel(next);
        });
    }

    /**
     * Advances the progress bar for one evaluated cluster count: automatic
     * searches consult their growing-endpoint tracker (whose position is
     * monotonic across ping-pong rescans), range searches report a fraction of
     * the selected {@code kstart..kstop} interval.
     *
     * @param k
     *            the cluster count just evaluated
     */
    private void updateProgress(int k) {
        // Ignore progress events that arrive late (after the search finished),
        // so a completed bar stays at 100% instead of being reset to a stale
        // fraction by an event still draining from the event bus.
        if (!running.peek()) {
            return;
        }
        AutomaticSearchProgressTracker tracker = autoProgress;
        if (tracker != null) {
            progress.set(tracker.position(k));
            return;
        }
        int span = Math.max(1, kstop - kstart);
        double fraction = Math.min(1.0,
                Math.max(0.0, (k - kstart) / (double) span));
        progress.set(fraction);
    }

    /**
     * Convenience entry point mirroring {@link AutomaticSearch#run()} that
     * posts events through the event bus and returns the finished result.
     *
     * @param vectorSet
     *            the vectors to cluster (must not be {@code null})
     * @param config
     *            the GLA configuration (must not be {@code null})
     * @return the automatic-search result
     */
    public static AutomaticSearch.Result runAutomatic(VectorSet vectorSet,
            GLAConfig config) {
        return new AutomaticSearch(vectorSet, config).run();
    }

    /**
     * Convenience entry point mirroring {@link RangeSearch#run(int, int)} that
     * posts events through the event bus and returns the finished result.
     *
     * @param vectorSet
     *            the vectors to cluster (must not be {@code null})
     * @param config
     *            the GLA configuration (must not be {@code null})
     * @param kstart
     *            lowest cluster count to try (>= 1)
     * @param kstop
     *            highest cluster count to try (inclusive)
     * @return the range-search result
     */
    public static RangeSearch.Result runRange(VectorSet vectorSet,
            GLAConfig config,
            int kstart, int kstop) {
        return new RangeSearch(vectorSet, config).run(kstart, kstop);
    }
}

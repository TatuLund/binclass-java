/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.semicumulative;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.signals.local.ValueSignal;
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
import org.binclass.algorithms.gla.GLAConfig;
import org.binclass.algorithms.gla.JoinGLA;
import org.binclass.algorithms.gla.GLAEngine;
import org.binclass.components.graph.GraphModel;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.components.partition.PartitionModel;
import org.binclass.components.tree.TreeModel;

/**
 * UI-free view model for the Semi-Cumulative (join-GLA) display. Hosts all
 * state as {@link ValueSignal}s, runs join-GLA on a single-threaded
 * virtual-thread executor so one user's searches are serialized, and implements
 * {@link EventBus#EventBusListener()} so it can react to the per-{@code k}
 * progress and best-partition snapshots pushed by the search.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §1.6: the view binds
 * its components to these signals once and forwards user actions as commands;
 * updating a signal here rebuilds the bound component automatically. No Vaadin
 * component is referenced inside, so it stays unit-testable in plain JUnit 6.
 * </p>
 */
@NullMarked
public final class SemiCumulativeViewModel
        implements EventBus.EventBusListener {

    /** Loaded vectors plus their configuration, held as a single signal. */
    public record LoadedData(VectorSet vectorSet) {
    }

    private final ValueSignal<LoadedData> data;
    private final ValueSignal<Boolean> running;
    private final ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid;
    private final ValueSignal<PartitionModel> partitionModel;
    private final ValueSignal<GraphModel> graphPoints;
    private final ValueSignal<String> statusText;

    /** Parameter signals bound two-way to the form fields by the view. */
    private final ValueSignal<Boolean> useAbsMatch = new ValueSignal<>(false);
    private final ValueSignal<Double> epsilon = new ValueSignal<>(
            GLAConfig.DEFAULT.epsilon());
    private final ValueSignal<Boolean> decreasingEpsilon = new ValueSignal<>(
            false);
    private final ValueSignal<Boolean> jeffreysPrior = new ValueSignal<>(false);
    private final ValueSignal<Integer> joinTarget = new ValueSignal<>(2);
    /** Defaults to C's {@code gla_treshold} initial value (vars.c: 1.1). */
    private final ValueSignal<Double> glaThreshold = new ValueSignal<>(1.1);

    /** Reactive form validity derived from the parameter signals above. */
    private final Signal<Boolean> formValid = Signal.computed(() -> {
        double eps = epsilon.get();
        boolean epsOk = decreasingEpsilon.get() || (eps > 0.0 && eps < 0.5);
        // C's parse_sclassify validates -T > 1.0.
        return epsOk && joinTarget.get() >= 2 && glaThreshold.get() > 1.0;
    });

    private final ValueSignal<Double> progress = new ValueSignal<>(0.0);
    private final ValueSignal<Boolean> progressIndeterminate = new ValueSignal<>(
            false);
    private final ValueSignal<Boolean> resultAvailable = new ValueSignal<>(
            false);

    /**
     * Best partition found so far, kept for on-demand dendrogram generation.
     */
    @Nullable
    private Partition bestPartition;

    /** Centroids matching the best partition found so far, computed from it. */
    @Nullable
    private InfiniteCentroids bestCentroids;

    /**
     * Whether jeffreys prior was requested for the current search, threaded
     * through to {@code TreeBuilder.makeTreePnn} when a dendrogram is built.
     */
    private boolean jeffreysPriorUsed;

    private final ValueSignal<TreeModel> treeModel = new ValueSignal<>(null);

    /**
     * Whether the current search has finished or been cancelled, so late events
     * arriving after {@link #cancel()} are ignored and do not resurrect a dead
     * result on the Partition tab. Volatile because the worker thread reads it
     * while the UI thread writes it in {@link #cancel()}.
     */
    private volatile boolean finished;

    /** Display name used for all events posted by this view model. */
    private static final String DISPLAY = "sclassify";

    /**
     * Monotonic counter that stamps every search's events with a unique per-run
     * key ({@code DISPLAY + "#n"}), so events posted by an earlier run — or by
     * another view model's search on the JVM-wide bus — can be told apart from
     * this run's own events.
     */
    private final AtomicLong runCounter = new AtomicLong();

    /**
     * Key of the search currently running (or last run) on this view model, or
     * {@code null} when it never ran one. Events carry it as their display key;
     * {@link #ownSearch(String)} uses it to reject stale events.
     */
    @Nullable
    private String searchKey;

    /**
     * The in-flight search as a plain executor {@link Future}, so
     * {@link #cancel()} can interrupt the worker thread. A
     * {@code CompletableFuture} created with {@code supplyAsync} cannot be used
     * here: {@code
     * cancel(true)} on it ignores {@code mayInterruptIfRunning} and the
     * Join-GLA loop keeps running to completion after cancellation.
     */
    @Nullable
    Future<?> task;

    @SuppressWarnings("null")
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().factory());

    @Nullable
    private SemiCumulativeParametersForm form;

    public SemiCumulativeViewModel() {
        this.data = new ValueSignal<>(null);
        this.running = new ValueSignal<>(false);
        this.uploadValid = new ValueSignal<>(
                new MultiFileMemoryBuffer.UploadValidation(false, ""));
        // Start with a non-empty model so the Partition component's initial
        // effect run (model.get().clusters()) does not NPE before any result
        // arrives.
        this.partitionModel = new ValueSignal<>(emptyPartition());
        this.graphPoints = new ValueSignal<>(GraphModel.empty());
        this.statusText = new ValueSignal<>("");
    }

    private static PartitionModel emptyPartition() {
        return new PartitionModel(Double.NaN, 0, 0, Double.NaN, List.of());
    }

    /**
     * Returns the signal holding the loaded vectors, or {@code null} when none
     * are loaded yet.
     */
    public ValueSignal<LoadedData> data() {
        return data;
    }

    /** Returns the signal tracking whether a search is currently running. */
    public ValueSignal<Boolean> running() {
        return running;
    }

    /**
     * Returns the signal holding the best-partition presentation model, updated
     * live during a search and on completion.
     */
    public ValueSignal<PartitionModel> partitionModel() {
        return partitionModel;
    }

    /**
     * Returns the signal holding the ordered SC-curve points, appended to as
     * each {@code k} is evaluated.
     */
    public ValueSignal<GraphModel> graphPoints() {
        return graphPoints;
    }

    /**
     * Returns the signal holding human-readable status text for the Search tab.
     */
    public ValueSignal<String> statusText() {
        return statusText;
    }

    /**
     * Derives whether a search can start: vectors are loaded, the form is
     * valid, and no other search is running. Bound to the Run button's enabled
     * state by the view.
     */
    public Signal<Boolean> canRun() {
        return Signal.computed(() -> {
            LoadedData loaded = data.get();
            return loaded != null && loaded.vectorSet() != null
                    && !running.get()
                    && uploadValid.get().valid()
                    && formValid.get();
        });
    }

    /**
     * Returns the signal tracking whether every exposed field holds a valid
     * value.
     */
    public Signal<Boolean> formValid() {
        return formValid;
    }

    /** Returns the signal bound to the {@code -A} checkbox. */
    public ValueSignal<Boolean> useAbsMatch() {
        return useAbsMatch;
    }

    /** Returns the signal bound to the {@code -E} field. */
    public ValueSignal<Double> epsilon() {
        return epsilon;
    }

    /** Returns the signal bound to the {@code decreasing-epsilon} checkbox. */
    public ValueSignal<Boolean> decreasingEpsilon() {
        return decreasingEpsilon;
    }

    /** Returns the signal bound to the {@code -J} checkbox. */
    public ValueSignal<Boolean> jeffreysPrior() {
        return jeffreysPrior;
    }

    /** Returns the signal bound to the {@code -j} field. */
    public ValueSignal<Integer> joinTarget() {
        return joinTarget;
    }

    /** Returns the signal bound to the {@code -T} field. */
    public ValueSignal<Double> glaThreshold() {
        return glaThreshold;
    }

    /**
     * Builds the current {@link SemiCumulativeParametersForm} snapshot from the
     * bound parameter signals. Reactive: reads every signal so effects that
     * depend on it recompute when any field changes.
     */
    public Signal<SemiCumulativeParametersForm> parameters() {
        return Signal.computed(() -> new SemiCumulativeParametersForm(
                "",
                useAbsMatch.get(),
                epsilon.get(),
                decreasingEpsilon.get(),
                jeffreysPrior.get(),
                joinTarget.get(),
                glaThreshold.get()));
    }

    /**
     * Returns the signal tracking search progress as a fraction in
     * {@code [0, 1]} for range searches; automatic searches keep an
     * indeterminate bar and this value is ignored while running.
     */
    public ValueSignal<Double> progress() {
        return progress;
    }

    /**
     * Returns whether the progress bar should animate indeterminate while a
     * search runs.
     */
    public ValueSignal<Boolean> progressIndeterminate() {
        return progressIndeterminate;
    }

    /**
     * Stores the resolved parameter form and publishes its validity so the Run
     * button can gate on it. Called by the view after the user fills in (or
     * resets) the controls.
     */
    public void setForm(@Nullable SemiCumulativeParametersForm newForm) {
        this.form = newForm;
        if (newForm != null) {
            useAbsMatch.set(newForm.useAbsMatch());
            epsilon.set(newForm.epsilon());
            decreasingEpsilon.set(newForm.decreasingEpsilon());
            jeffreysPrior.set(newForm.jeffreysPrior());
            joinTarget.set(newForm.joinTarget());
            glaThreshold.set(newForm.glaThreshold());
        }
    }

    /**
     * Returns the signal tracking whether exactly one header and one data file
     * were uploaded.
     */
    public ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid() {
        return uploadValid;
    }

    /**
     * Stores the loaded vectors so subsequent searches have something to
     * cluster.
     */
    public void setData(VectorSet vectorSet) {
        data.update(_ -> new LoadedData(vectorSet));
        statusText.update(_ -> "Loaded " + vectorSet.size() + " vectors.");
    }

    /** Returns the stored parameter form, if any. */
    @Nullable
    public SemiCumulativeParametersForm getForm() {
        return form;
    }

    /**
     * Runs join-GLA on the single-threaded executor. The Run button's enabled
     * state is bound to {@link #canRun()} by the view, which disables it while
     * a search runs and re-enables it on completion or cancellation. Builds the
     * config from the stored form and runs {@link JoinGLA#joinGLA}, which posts
     * per-k progress and best-partition snapshots live as it evaluates them;
     * this method then posts a final completed event carrying the recomputed
     * centroids.
     */
    @SuppressWarnings("unused")
    public void run() {
        if (data.peek() == null) {
            return;
        }
        running.set(true);
        finished = false;
        bestCentroids = null;
        bestPartition = null;
        treeModel.update(_ -> null);
        graphPoints.update(_ -> GraphModel.empty());
        partitionModel.update(_ -> emptyPartition());
        statusText.set("Search started…");

        VectorSet vectorSet = data.peek().vectorSet();
        SemiCumulativeParametersForm boundForm = Signal.untracked(
                () -> parameters().get());
        @SuppressWarnings("null")
        GLAConfig config = boundForm.toConfig(vectorSet.size());
        this.jeffreysPriorUsed = boundForm.jeffreysPrior();

        // Stamp this search with a unique key so its events can no longer be
        // confused with those of an earlier run or another view model.
        String runKey = DISPLAY + "#" + runCounter.incrementAndGet();
        this.searchKey = runKey;

        // A bounded k-range reports a fraction of the work left; join-GLA's
        // merge-down scan is indeterminate.
        progressIndeterminate.set(true);
        progress.set(0.0);

        double[] scmin = new double[1];
        int n = vectorSet.size();
        double[] scs = new double[n + 1];

        // Submit as a plain Future so cancel() can interrupt the virtual
        // thread running the search: the Join-GLA loop checks
        // Thread.currentThread().isInterrupted() and unwinds promptly, which a
        // CompletableFuture.cancel(true) never achieves.
        task = executor.submit(() -> {
            try {
                // The 6-arg overload mirrors C use_join_gla(): the -A checkbox
                // selects the deterministic join (1 replication) vs the random
                // join (10 replications), and the per-run key makes the search
                // post live progress/snapshot events on this same bus that only
                // this view model's current run accepts.
                Partition partition = JoinGLA.joinGLA(vectorSet, scmin, scs,
                        config, boundForm.useAbsMatch(), runKey);

                int k = partition.size();
                int l = vectorSet.getVectorLength();
                InfiniteCentroids centroids = new InfiniteCentroids(k, l);
                GLAEngine.recomputeCentroids(partition, centroids,
                        config.rounded(), n);

                int[] ks = new int[scs.length];
                for (int i = 0; i < ks.length; i++) {
                    ks[i] = i;
                }
                PartitionResult result = new PartitionResult(
                        k, scmin[0], k, scs, ks, partition, centroids);

                EventBus.get().post(
                        new SearchBestPartition(runKey, result));
                EventBus.get().post(
                        new SearchCompleted(runKey, result));
                if (!finished) {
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
                progressIndeterminate.set(false);
                progress.set(1.0);
            }
        });
    }

    /**
     * Cancels the in-flight search, if any, and re-enables the Run button.
     * Called by the view's {@code onDetach} so no stray task outlives the UI.
     */
    public void cancel() {
        finished = true;
        bestCentroids = null;
        bestPartition = null;
        treeModel.update(_ -> null);
        if (task != null) {
            // FutureTask from ExecutorService.submit propagates the interrupt
            // to the worker thread, stopping the Join-GLA loop.
            task.cancel(true);
            task = null;
        }
        // Clear the flag unconditionally: running can be forced true (e.g. in
        // tests) without a task, and no task may ever outlive cancel().
        running.set(false);
    }

    /**
     * Restores every form field to its default value, drops the loaded data and
     * invalidates the upload so a fresh semi-cumulative run starts from the
     * initial state. Called by the view's New search action.
     */
    public void reset() {
        cancel();
        data.set(null);
        statusText.set("");
        // Clear the result views immediately so the Graph/Partition tabs do
        // not keep rendering the previous run's models until the next run
        // starts (run() clears them again defensively).
        graphPoints.update(_ -> GraphModel.empty());
        partitionModel.update(_ -> emptyPartition());
        useAbsMatch.set(false);
        epsilon.set(GLAConfig.DEFAULT.epsilon());
        decreasingEpsilon.set(false);
        jeffreysPrior.set(false);
        joinTarget.set(2);
        glaThreshold.set(1.1);
        uploadValid.set(new MultiFileMemoryBuffer.UploadValidation(false, ""));
    }

    /**
     * Registers this view model as an event-bus listener. Called by the view on
     * attach.
     */
    public void register() {
        EventBus.get().registerEventBusListener(this);
    }

    /** Unregisters the listener. Called by the view on detach. */
    public void unregister() {
        EventBus.get().unregisterEventBusListener(this);
    }

    @Override
    public void eventFired(AbstractEvent event) {
        if (finished) {
            return;
        }
        // The EventBus is a JVM-wide singleton with asynchronous delivery, so
        // events from an earlier run — or from another view model's search —
        // can arrive late and find this view model already registered. Every
        // search stamps its events with a per-run key (see {@link #run()}),
        // so only this run's own events and the bare display key (used by
        // tests posting events directly) are accepted.
        if (event instanceof SearchBestPartition(String display, var result)
                && ownSearch(display)) {
            applyResult(result);
        } else if (event instanceof SearchCompleted(String display, var result)
                && ownSearch(display)) {
            applyResult(result);
        } else if (event instanceof SearchProgress(String display, int k,
                double sc, _) && ownSearch(display)) {
            appendPoint(k, sc);
            statusText.set("Evaluated k=" + k + " (SC = "
                    + String.format(Locale.ROOT, "%.2f", sc) + ")");
        }
    }

    /**
     * Whether an event display key belongs to this view model's current (or
     * last) search, or is the bare {@link #DISPLAY} key that tests and the
     * Playwright view tests post directly.
     */
    private boolean ownSearch(String display) {
        String key = searchKey;
        return DISPLAY.equals(display) || (key != null && key.equals(display));
    }

    /**
     * Applies a best-partition snapshot: builds the partition model from the
     * carried {@link Partition} and centroids and marks the result available.
     */
    private void applyResult(PartitionResult result) {
        if (finished) {
            return;
        }
        Partition partition = result.partition();
        bestCentroids = result.centroids();
        bestPartition = partition;
        boolean available = partition != null;
        resultAvailable.update(_ -> available);
        if (available) {
            partitionModel
                    .update(_ -> SemiCumulativeViewTranslator.toPartitionModel(
                            partition, bestCentroids, result.scmin()));
        }
    }

    /**
     * Returns whether a best partition has been produced by the current search.
     * Bound to the same signal that drives the Partition tab and the download
     * controls.
     */
    public ValueSignal<Boolean> resultAvailable() {
        return resultAvailable;
    }

    /**
     * Returns the best-partition centroids captured from the most recent
     * search, or {@code null} when none were computed.
     */
    @Nullable
    public InfiniteCentroids bestCentroids() {
        return bestCentroids;
    }

    /**
     * Returns the signal holding the flattened dendrogram model, populated when
     * {@link #generateTree()} completes.
     */
    public ValueSignal<TreeModel> treeModel() {
        return treeModel;
    }

    /**
     * Derives whether a dendrogram may be generated: a best partition exists
     * and no search is running. Bound to the Generate button's enabled state by
     * the view.
     */
    public Signal<Boolean> canGenerateTree() {
        return Signal.computed(() -> resultAvailable.get()
                && !running.get());
    }

    /**
     * Builds the dendrogram for the best partition on the single-threaded
     * executor, then flattens the resulting {@link TreeNode} into a
     * {@link TreeModel} that updates the bound signal. A no-op when no result
     * is available yet.
     */
    public void generateTree() {
        Partition partition = bestPartition;
        if (partition == null || bestCentroids == null) {
            return;
        }
        boolean prior = jeffreysPriorUsed;
        // Capture the centroids in a local so a cancel() that nulls the field
        // before the task starts cannot break the generator.
        InfiniteCentroids centroids = bestCentroids;
        task = executor.submit(() -> {
            try {
                TreeNode root = org.binclass.algorithms.tree.TreeBuilder
                        .makeTreePnn(partition, centroids, prior);
                treeModel.update(_ -> SemiCumulativeViewTranslator
                        .toTreeModel(partition, root));
            } catch (RuntimeException failure) {
                statusText.set(
                        "Dendrogram failed: " + failure.getMessage());
            }
        });
    }

    /**
     * Appends a single SC point to the curve signal when its value is finite.
     */
    private void appendPoint(int k, double sc) {
        if (!Double.isFinite(sc)) {
            return;
        }
        graphPoints.update(model -> {
            List<org.binclass.components.graph.GraphPoint> next = new java.util.ArrayList<>(
                    model.points());
            next.add(new org.binclass.components.graph.GraphPoint(k, sc));
            return new GraphModel(next);
        });
    }
}

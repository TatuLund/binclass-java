/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.fastclassify;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.signals.local.ListSignal;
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
import org.binclass.algorithms.gla.GLAEngine;
import org.binclass.algorithms.gla.SplitGLA;
import org.binclass.components.graph.GraphModel;
import org.binclass.components.graph.GraphPoint;
import org.binclass.components.partition.PartitionModel;
import org.binclass.components.tree.TreeModel;
import org.binclass.ui.MultiFileMemoryBuffer;

/**
 * UI-free view model for the Fast Classify (Split-GLA) display. Hosts all state
 * as {@link ValueSignal}s, runs split-GLA on a single-threaded virtual-thread
 * executor so one user's searches are serialized, and implements
 * {@link EventBus#EventBusListener()} so it can react to per-{@code k} progress
 * and best-partition snapshots pushed by the search.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §1.6: the view binds
 * its components to these signals once and forwards user actions as commands;
 * updating a signal here rebuilds the bound component automatically. No Vaadin
 * component is referenced inside, so it stays unit-testable in plain JUnit 6.
 * </p>
 */
@NullMarked
public final class FastClassifyViewModel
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

    /**
     * Progress log entries, one formatted line per evaluated cluster count and
     * per new best partition found by the live search. Kept separate from
     * {@link #statusText} so the Search tab can show the full history instead
     * of a single overwriting line.
     */
    private final ListSignal<String> logLines = new ListSignal<>();

    /** Parameter signals bound two-way to the form fields by the view. */
    private final ValueSignal<Boolean> useAbsMatch = new ValueSignal<>(false);
    private final ValueSignal<Integer> kStopWhen = new ValueSignal<>(
            SplitGLA.DEFAULT_KSTOPWHEN);
    private final ValueSignal<Boolean> jeffreysPrior = new ValueSignal<>(false);
    private final ValueSignal<Double> epsilon = new ValueSignal<>(
            GLAConfig.DEFAULT.epsilon());

    /** Reactive form validity derived from the parameter signals above. */
    private final Signal<Boolean> formValid = Signal.computed(() -> {
        double eps = epsilon.get();
        return (eps > 0.0 && eps < 0.5) && kStopWhen.get() >= 2;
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
    private static final String DISPLAY = "fclassify";

    /**
     * The in-flight search as a plain executor {@link Future}, so
     * {@link #cancel()} can interrupt the worker thread. A
     * {@code CompletableFuture} created with {@code supplyAsync} cannot be used
     * here: {@code cancel(true)} on it ignores {@code mayInterruptIfRunning}
     * and the Split-GLA loop keeps running to completion after cancellation.
     */
    @Nullable
    Future<?> task;

    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().factory());

    @Nullable
    private FastClassifyParametersForm form;

    public FastClassifyViewModel() {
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
     * Returns the list signal holding one formatted log line per evaluated
     * cluster count and per new best partition. Appended as search events
     * arrive and cleared when a new run starts, so the Search tab can render
     * the progress history next to the status text.
     */
    public ListSignal<String> logLines() {
        return logLines;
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

    /** Returns the signal bound to the {@code -S} field. */
    public ValueSignal<Integer> kStopWhen() {
        return kStopWhen;
    }

    /** Returns the signal bound to the {@code -J} checkbox. */
    public ValueSignal<Boolean> jeffreysPrior() {
        return jeffreysPrior;
    }

    /** Returns the signal bound to the {@code -E} field. */
    public ValueSignal<Double> epsilon() {
        return epsilon;
    }

    /**
     * Builds the current {@link FastClassifyParametersForm} snapshot from the
     * bound parameter signals. Reactive: reads every signal so effects that
     * depend on it recompute when any field changes.
     */
    public Signal<FastClassifyParametersForm> parameters() {
        return Signal.computed(() -> new FastClassifyParametersForm(
                "",
                useAbsMatch.get(),
                kStopWhen.get(),
                jeffreysPrior.get(),
                epsilon.get()));
    }

    /**
     * Returns the signal tracking search progress as a fraction in
     * {@code [0, 1]}; split-GLA's split-and-refine scan is indeterminate.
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
    public void setForm(@Nullable FastClassifyParametersForm newForm) {
        this.form = newForm;
        if (newForm != null) {
            useAbsMatch.set(newForm.useAbsMatch());
            kStopWhen.set(newForm.kStopWhen());
            jeffreysPrior.set(newForm.jeffreysPrior());
            epsilon.set(newForm.epsilon());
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
    public FastClassifyParametersForm getForm() {
        return form;
    }

    /**
     * Runs split-GLA on the single-threaded executor. The Run button's enabled
     * state is bound to {@link #canRun()} by the view, which disables it while
     * a search runs and re-enables it on completion or cancellation. Builds the
     * config from the stored form, runs {@link SplitGLA#splitGLA}, posts per-k
     * progress for every finite SC value, then best-partition and completed
     * events carrying the recomputed centroids.
     */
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
        logLines.clear();
        statusText.set("Search started…");

        VectorSet vectorSet = data.peek().vectorSet();
        FastClassifyParametersForm boundForm = Signal.untracked(
                () -> parameters().get());
        GLAConfig config = boundForm.toConfig(vectorSet.size());
        this.jeffreysPriorUsed = boundForm.jeffreysPrior();

        // Split-GLA's split-and-refine scan is indeterminate.
        progressIndeterminate.set(true);
        progress.set(0.0);

        int n = vectorSet.size();
        double[] scmin = new double[1];
        double[] scs = new double[n + 1];

        // Submit as a plain Future so cancel() can interrupt the virtual
        // thread running the search: the Split-GLA loop checks
        // Thread.currentThread().isInterrupted() and unwinds promptly, which a
        // CompletableFuture.cancel(true) never achieves.
        task = executor.submit(() -> {
            try {
                // The live search posts SearchProgress and
                // SearchBestPartition events itself as each k is evaluated, so
                // the graph, log and partition tab update during the run.
                Partition partition = SplitGLA.splitGLA(vectorSet, scmin, scs,
                        config, boundForm.useAbsMatch(), DISPLAY);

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
                        new SearchBestPartition(DISPLAY, result));
                EventBus.get().post(
                        new SearchCompleted(DISPLAY, result));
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
            // to the worker thread, stopping the Split-GLA loop.
            task.cancel(true);
            task = null;
        }
        // Clear the flag unconditionally: running can be forced true (e.g. in
        // tests) without a task, and no task may ever outlive cancel().
        running.set(false);
    }

    /**
     * Restores every form field to its default value, drops the loaded data and
     * invalidates the upload so a fresh fast-classify run starts from the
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
        kStopWhen.set(SplitGLA.DEFAULT_KSTOPWHEN);
        jeffreysPrior.set(false);
        epsilon.set(GLAConfig.DEFAULT.epsilon());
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
        // The EventBus is a JVM-wide singleton; ignore search events emitted
        // under a different display key so other views' searches cannot
        // overwrite this view's signals.
        if (event instanceof SearchBestPartition(String display, var result)
                && DISPLAY.equals(display)) {
            logLines.insertLast("New best partition: k=" + result.kmin()
                    + " (SC = "
                    + String.format(java.util.Locale.ROOT, "%.2f",
                            result.scmin())
                    + ")");
            applyResult(result);
        } else if (event instanceof SearchCompleted(String display, var result)
                && DISPLAY.equals(display)) {
            applyResult(result);
        } else if (event instanceof SearchProgress(String display, int k,
                double sc, _) && DISPLAY.equals(display)) {
            appendPoint(k, sc);
            String line = "Evaluated k=" + k + " (SC = "
                    + String.format(java.util.Locale.ROOT, "%.2f", sc) + ")";
            logLines.insertLast(line);
            statusText.set(line);
        }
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
                    .update(_ -> FastClassifyViewTranslator.toPartitionModel(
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
                treeModel.update(_ -> FastClassifyViewTranslator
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
            List<GraphPoint> next = new ArrayList<>(model.points());
            next.add(new GraphPoint(k, sc));
            return new GraphModel(next);
        });
    }
}

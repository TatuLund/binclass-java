/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.bootstrap;

import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.signals.local.ValueSignal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.bootstrap.BootstrapConfig;
import org.binclass.algorithms.bootstrap.BootstrapEngine;
import org.binclass.algorithms.bootstrap.BootstrapResult;
import org.binclass.algorithms.bootstrap.BootstrapResult.Stats;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.eventbus.EventBus;
import org.binclass.algorithms.events.AbstractEvent;
import org.binclass.algorithms.events.BootstrapProgress;
import org.binclass.algorithms.events.PartitionResult;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.algorithms.events.SearchError;
import org.binclass.components.graph.GraphModel;
import org.binclass.components.partition.PartitionModel;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.classify.CentroidType;
import org.binclass.ui.classify.DistanceType;
import org.binclass.ui.classify.gla.GlaViewTranslator;

/**
 * UI-free view model for the Bootstrap Analysis display (PRD §10.4). Hosts all
 * state as {@link ValueSignal}s, runs the shared {@link BootstrapEngine} on a
 * single-threaded virtual-thread executor so one user's runs are serialized,
 * and implements {@link EventBus.EventBusListener} so per-trial progress,
 * best-partition snapshots and failures pushed by the engine update the
 * signals.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §1.6: the view binds
 * its components to these signals once and forwards user actions as commands;
 * updating a signal here rebuilds the bound component automatically. No Vaadin
 * component is referenced inside, so it stays unit-testable in plain JUnit 6.
 * </p>
 */
@NullMarked
public final class BootstrapViewModel implements EventBus.EventBusListener {

    /** Loaded vectors plus the upload validation state. */
    public record LoadedData(VectorSet vectorSet) {
    }

    /** Display key this view model listens to and matches on the EventBus. */
    static final String DISPLAY = "bootstrap";

    private final ValueSignal<LoadedData> data;
    private final ValueSignal<Boolean> running;
    private final ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid;
    private final ValueSignal<String> statsText;

    /**
     * The statistical summary of the most recent completed run, rendered by the
     * Bootstrap display's stats table; {@code null} while no run has completed
     * (or when a new one starts).
     */
    private final ValueSignal<@Nullable Stats> statsResult;

    private final ValueSignal<Boolean> resultAvailable = new ValueSignal<>(
            false);

    /**
     * Determinate progress as a fraction in {@code [0, 1]}: trials done divided
     * by the total trial count (PRD §10.0 decision 5).
     */
    private final ValueSignal<Double> progress = new ValueSignal<>(0.0);

    /** SC-distribution histogram model bound to the Graph component. */
    private final ValueSignal<GraphModel> graphModel = new ValueSignal<>(
            GraphModel.empty());

    /**
     * Best-partition presentation model; starts empty so the Partition
     * component's initial effect does not NPE before any result arrives.
     */
    private final ValueSignal<PartitionModel> partitionModel;

    /**
     * The {@link BootstrapResult} of the most recent completed run, kept for
     * the partition download.
     */
    @Nullable
    private volatile BootstrapResult lastResult;

    /**
     * Whether the current run has finished or been cancelled, so late events
     * are ignored.
     */
    private volatile boolean finished;

    /**
     * The in-flight run as a plain executor {@link Future}, so
     * {@link #cancel()} can interrupt the worker thread. A
     * {@code CompletableFuture} created with {@code supplyAsync} cannot be used
     * here: {@code cancel(true)} on it ignores {@code mayInterruptIfRunning}.
     */
    @Nullable
    Future<?> task;

    @SuppressWarnings("null")
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().factory());

    @Nullable
    private BootstrapParametersForm form;

    // Raw parameter value signals bound two-way by the view.
    private final ValueSignal<Integer> bootstrapK = new ValueSignal<>(2);
    private final ValueSignal<Integer> bootstrapSize = new ValueSignal<>(50);
    private final ValueSignal<Double> epsilon = new ValueSignal<>(0.001);
    private final ValueSignal<Integer> bootstrapI = new ValueSignal<>(0);
    private final ValueSignal<DistanceType> distanceType = new ValueSignal<>(
            DistanceType.HAMMING);
    private final ValueSignal<CentroidType> centroidType = new ValueSignal<>(
            CentroidType.CLASSIC);
    private final ValueSignal<Boolean> jeffreysPrior = new ValueSignal<>(
            false);
    private final ValueSignal<Boolean> classWeights = new ValueSignal<>(false);

    /** Reactive form validity derived from the parameter signals above. */
    private final Signal<Boolean> formValid;

    public BootstrapViewModel() {
        this.data = new ValueSignal<>(null);
        this.running = new ValueSignal<>(false);
        this.uploadValid = new ValueSignal<>(
                new MultiFileMemoryBuffer.UploadValidation(false, ""));
        this.statsText = new ValueSignal<>("");
        this.statsResult = new ValueSignal<>(null);
        this.partitionModel = new ValueSignal<>(emptyPartition());
        this.formValid = Signal.computed(() -> {
            BootstrapParametersForm snapshot = parameters().get();
            return snapshot != null && snapshot.isValid();
        });
    }

    @SuppressWarnings("null")
    private static PartitionModel emptyPartition() {
        return new PartitionModel(Double.NaN, 0, 0, Double.NaN, List.of());
    }

    /** Returns the signal holding the loaded vectors. */
    public ValueSignal<LoadedData> data() {
        return data;
    }

    /**
     * Returns the signal tracking whether exactly one header and one data file
     * were uploaded.
     */
    public ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid() {
        return uploadValid;
    }

    /** Returns the signal tracking whether a bootstrap run is in flight. */
    public ValueSignal<Boolean> running() {
        return running;
    }

    /** Returns the signal bound to the {@code -K} field. */
    public ValueSignal<Integer> bootstrapK() {
        return bootstrapK;
    }

    /** Returns the signal bound to the {@code -N} field. */
    public ValueSignal<Integer> bootstrapSize() {
        return bootstrapSize;
    }

    /** Returns the signal bound to the {@code -E} field. */
    public ValueSignal<Double> epsilon() {
        return epsilon;
    }

    /** Returns the signal bound to the {@code -I} field. */
    public ValueSignal<Integer> bootstrapI() {
        return bootstrapI;
    }

    /** Returns the signal bound to the distance-type select. */
    public ValueSignal<DistanceType> distanceType() {
        return distanceType;
    }

    /** Returns the signal bound to the centroid-type select. */
    public ValueSignal<CentroidType> centroidType() {
        return centroidType;
    }

    /** Returns the signal bound to the {@code -J} checkbox. */
    public ValueSignal<Boolean> jeffreysPrior() {
        return jeffreysPrior;
    }

    /** Returns the signal bound to the {@code -w} checkbox. */
    public ValueSignal<Boolean> classWeights() {
        return classWeights;
    }

    /**
     * Returns the signal tracking whether every exposed field holds a valid
     * value ({@link BootstrapParametersForm#isValid()}).
     */
    public Signal<Boolean> formValid() {
        return formValid;
    }

    /**
     * Derives whether a run can start: vectors are loaded, the upload
     * validates, the form is valid and no other run is in flight. Bound to the
     * Run button's enabled state by the view.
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

    /** Returns the determinate progress signal (trials done / total). */
    public ValueSignal<Double> progress() {
        return progress;
    }

    /** Returns the signal holding the SC-histogram graph model. */
    public ValueSignal<GraphModel> graphModel() {
        return graphModel;
    }

    /** Returns the signal holding the best-partition presentation model. */
    public ValueSignal<PartitionModel> partitionModel() {
        return partitionModel;
    }

    /**
     * Returns the signal holding the JSoup-plain run-status text (data load
     * confirmation, per-trial progress, or the failure message). The
     * statistical summary itself is carried by {@link #statsResult()}.
     */
    public ValueSignal<String> statsText() {
        return statsText;
    }

    /**
     * Returns the signal holding the statistical summary of the most recent
     * completed run, or {@code null} when none exists yet.
     */
    public ValueSignal<@Nullable Stats> statsResult() {
        return statsResult;
    }

    /** Returns the signal tracking whether a completed result exists. */
    public ValueSignal<Boolean> resultAvailable() {
        return resultAvailable;
    }

    /**
     * Derives whether the best-partition download may be clicked: a result
     * exists and no run is in flight.
     */
    public Signal<Boolean> canDownload() {
        return Signal.computed(() -> resultAvailable.get()
                && !running.get());
    }

    /**
     * Builds the current parameter form snapshot from the bound parameter
     * signals.
     */
    public Signal<BootstrapParametersForm> parameters() {
        return Signal.computed(() -> new BootstrapParametersForm(
                bootstrapK.get(), bootstrapSize.get(), epsilon.get(),
                bootstrapI.get(), distanceType.get(), centroidType.get(),
                jeffreysPrior.get(), classWeights.get()));
    }

    /**
     * Stores the resolved parameter form; the signals already hold the field
     * values, so this only records the snapshot for diagnostics.
     *
     * @param newForm
     *            the form snapshot at run time, or {@code null} to clear
     */
    public void setForm(@Nullable BootstrapParametersForm newForm) {
        this.form = newForm;
    }

    /** Returns the stored parameter form, if any. */
    @Nullable
    public BootstrapParametersForm getForm() {
        return form;
    }

    /** Stores the loaded vectors so the run has something to resample. */
    public void setData(VectorSet vectorSet) {
        data.update(_ -> new LoadedData(vectorSet));
        statsText.update(_ -> "Loaded " + vectorSet.size() + " vectors.");
    }

    /**
     * Runs the bootstrap analysis on the single-threaded executor. Per-trial
     * {@link BootstrapProgress} events advance the determinate progress bar and
     * {@link SearchBestPartition} snapshots refresh the partition component
     * live; completion sets the stats / histogram / partition signals from the
     * engine's {@link BootstrapResult}. Failure surfaces in
     * {@link #statsText()} and the Run button re-enables through
     * {@link #canRun()}.
     */
    @SuppressWarnings("null")
    public void run() {
        LoadedData loaded = data.peek();
        if (loaded == null) {
            return;
        }
        VectorSet vectorSet = loaded.vectorSet();
        running.set(true);
        finished = false;
        lastResult = null;
        resultAvailable.update(_ -> false);
        partitionModel.update(_ -> emptyPartition());
        graphModel.update(_ -> GraphModel.empty());
        progress.set(0.0);
        statsText.set("Bootstrap analysis started…");

        statsResult.update(_ -> null);

        BootstrapParametersForm boundForm = Signal.untracked(
                () -> parameters().get());
        BootstrapConfig config = boundForm.toConfig(vectorSet.size());

        // Submit as a plain Future so cancel() can interrupt the virtual
        // thread running the trials: BootstrapEngine checks
        // Thread.currentThread().isInterrupted() and stops early, which a
        // CompletableFuture.cancel(true) never achieves.
        task = executor.submit(() -> {
            try {
                BootstrapResult result = BootstrapEngine.run(vectorSet,
                        config);
                if (!finished) {
                    finished = true;
                    lastResult = result;
                    statsText.set("Bootstrap analysis finished.");
                    statsResult.update(_ -> result.stats());
                    graphModel.update(_ -> toHistogram(result));
                    partitionModel.update(_ -> toPartitionModel(result));
                    resultAvailable.update(_ -> true);
                }
                return result;
            } catch (RuntimeException failure) {
                if (!finished) {
                    statsText.set(
                            "Bootstrap failed: " + failure.getMessage());
                }
                return null;
            } finally {
                running.set(false);
            }
        });
    }

    /**
     * Builds the histogram graph model from the finished run's SC values.
     *
     * @param result
     *            the completed result (must not be null)
     * @return the histogram model
     */
    static GraphModel toHistogram(BootstrapResult result) {
        double[] values = new double[result.scValues().size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = result.scValues().get(i);
        }
        return BootstrapViewTranslator.toHistogramModel(values);
    }

    /**
     * Builds the best-partition presentation model from the finished run.
     *
     * @param result
     *            the completed result (must not be null)
     * @return the partition model, or an empty model when no trial scored
     */
    static PartitionModel toPartitionModel(BootstrapResult result) {
        var best = result.bestPartition();
        if (best == null) {
            return emptyPartition();
        }
        return GlaViewTranslator.toPartitionModel(best,
                result.bestCentroids(), result.minSC());
    }

    /**
     * Returns the {@link BootstrapResult} of the most recent completed run, or
     * {@code null} when none exists yet.
     */
    @Nullable
    public BootstrapResult result() {
        return lastResult;
    }

    /**
     * Cancels the in-flight run, if any, and clears the run state. Called by
     * the view's onDetach.
     */
    public void cancel() {
        finished = true;
        if (task != null) {
            // FutureTask from ExecutorService.submit propagates the interrupt
            // to the worker thread, stopping the trial loop.
            task.cancel(true);
            task = null;
        }
        // Clear the flag unconditionally: running can be forced true (e.g. in
        // tests) without a task, and no task may ever outlive cancel().
        running.set(false);
    }

    /**
     * Restores every form field to its default value, drops the loaded data and
     * result state so a fresh bootstrap starts from the initial state. Called
     * by the view's New search action.
     */
    public void reset() {
        cancel();
        data.set(null);
        form = null;
        bootstrapK.set(2);
        bootstrapSize.set(50);
        epsilon.set(0.001);
        bootstrapI.set(0);
        distanceType.set(DistanceType.HAMMING);
        centroidType.set(CentroidType.CLASSIC);
        jeffreysPrior.set(false);
        classWeights.set(false);
        statsText.set("");
        statsResult.update(_ -> null);
        resultAvailable.set(false);
        partitionModel.update(_v -> emptyPartition());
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
    @SuppressWarnings("null")
    public void eventFired(AbstractEvent event) {
        if (finished) {
            return;
        }
        // The EventBus is a JVM-wide singleton; only react to events emitted
        // under this display key so other searches cannot overwrite the
        // signals.
        if (event instanceof BootstrapProgress(String display, int trial, int totalTrials, double sc)
                && DISPLAY.equals(display) && totalTrials > 0) {
            progress.update(_ -> (double) trial / totalTrials);
            statsText.set("Trial " + trial + "/" + totalTrials
                    + " (SC = " + String.format(java.util.Locale.ROOT,
                            "%.2f", sc)
                    + ")");
            return;
        }
        if (event instanceof SearchBestPartition(String display, PartitionResult result)
                && DISPLAY.equals(display)) {
            applySnapshot(result);
        } else if (event instanceof SearchError(String display, String message)
                && DISPLAY.equals(display)) {
            statsText.set(message);
            progress.update(_ -> 0.0);
        }
    }

    /**
     * Applies a live best-partition snapshot so the Partition component
     * refreshes during the run.
     *
     * @param result
     *            the event payload (must not be null)
     */
    private void applySnapshot(PartitionResult result) {
        if (finished || result.partition() == null) {
            return;
        }
        partitionModel.update(_ -> GlaViewTranslator.toPartitionModel(
                result.partition(), result.centroids(), result.scmin()));
    }
}
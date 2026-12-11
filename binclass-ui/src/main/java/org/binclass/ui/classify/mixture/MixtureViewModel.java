/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.mixture;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.signals.local.ValueSignal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.classify.MixtureClassifier;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.TreeNode;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.events.AbstractEvent;
import org.binclass.algorithms.events.PartitionResult;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.algorithms.events.SearchCompleted;
import org.binclass.algorithms.tree.TreeBuilder;
import org.binclass.algorithms.eventbus.EventBus;
import org.binclass.components.partition.PartitionModel;
import org.binclass.components.tree.TreeModel;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.classify.ReportTab;
import org.binclass.ui.classify.gla.GlaViewTranslator;

/**
 * UI-free view model for the Mixture Classifier (EM) display. Hosts all state
 * as {@link ValueSignal}s, runs EM fitting on a single-threaded virtual-thread
 * executor so one user's fits are serialized, and implements
 * {@link EventBus#EventBusListener()} so it can react to best-partition and
 * completion events pushed by the classifier.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §1.6: the view binds
 * its components to these signals once and forwards user actions as commands;
 * updating a signal here rebuilds the bound component automatically. No Vaadin
 * component is referenced inside, so it stays unit-testable in plain JUnit 6.
 * </p>
 */
@NullMarked
public final class MixtureViewModel implements EventBus.EventBusListener {

    /** Loaded vectors plus their configuration, held as a single signal. */
    public record LoadedData(VectorSet vectorSet) {
    }

    private final ValueSignal<LoadedData> data;
    private final ValueSignal<Boolean> running;
    private final ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid;
    private final ValueSignal<PartitionModel> partitionModel;
    private final ValueSignal<String> statusText;
    private final ValueSignal<Double> progress = new ValueSignal<>(0.0);
    private final ValueSignal<Boolean> progressIndeterminate = new ValueSignal<>(
            false);
    private final ValueSignal<Boolean> resultAvailable = new ValueSignal<>(
            false);
    private final ValueSignal<TreeModel> treeModel = new ValueSignal<>(null);
    private final ValueSignal<InfiniteCentroids> centroids = new ValueSignal<>(
            null);

    /**
     * Fitted centroids from the most recent EM fit, kept for the centroid view.
     */
    @Nullable
    private InfiniteCentroids bestCentroids;

    /**
     * Whether jeffreys prior was requested for the current fit, threaded to
     * TreeBuilder.
     */
    private boolean jeffreysPriorUsed;

    /**
     * Whether the current fit has finished or been cancelled, so late events
     * are ignored. Volatile because the worker thread reads it while the UI
     * thread writes it in {@link #cancel()}.
     */
    private volatile boolean finished;

    /** Display name used for all events posted by this view model. */
    private static final String DISPLAY = "mixture";

    /**
     * The in-flight fit as a plain executor {@link Future}, so {@link
     * #cancel()} can interrupt the worker thread. A {@code CompletableFuture}
     * created with {@code supplyAsync} cannot be used here:
     * {@code cancel(true)} on it ignores {@code mayInterruptIfRunning}.
     */
    @Nullable
    Future<?> task;

    @SuppressWarnings("null")
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().factory());

    @Nullable
    private MixtureParametersForm form;

    public MixtureViewModel() {
        this.data = new ValueSignal<>(null);
        this.running = new ValueSignal<>(false);
        this.uploadValid = new ValueSignal<>(
                new MultiFileMemoryBuffer.UploadValidation(false, ""));
        // Start with a non-empty model so the Partition component's initial
        // effect run (model.get().clusters()) does not NPE before any result
        // arrives.
        this.partitionModel = new ValueSignal<>(emptyPartition());
        this.statusText = new ValueSignal<>("");
    }

    @SuppressWarnings("null")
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

    /**
     * Returns the signal tracking whether exactly one header and one data file
     * were uploaded.
     */
    public ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid() {
        return uploadValid;
    }

    /** Returns the signal tracking whether a fit is currently running. */
    public ValueSignal<Boolean> running() {
        return running;
    }

    /**
     * Returns the signal holding the partition presentation model, updated on
     * completion.
     */
    public ValueSignal<PartitionModel> partitionModel() {
        return partitionModel;
    }

    /**
     * Returns the signal holding human-readable status text for the Search tab.
     */
    public ValueSignal<String> statusText() {
        return statusText;
    }

    /** Returns the signal bound to the {@code -E} field. */
    public ValueSignal<Double> epsilon() {
        return epsilon;
    }

    /** Returns the signal bound to the {@code -k} field. */
    public ValueSignal<Integer> mixtureClasses() {
        return mixtureClasses;
    }

    /** Returns the signal bound to the {@code -s} field. */
    public ValueSignal<Integer> sampleMixture() {
        return sampleMixture;
    }

    private final ValueSignal<Double> epsilon = new ValueSignal<>(0.001);
    private final ValueSignal<Integer> mixtureClasses = new ValueSignal<>(2);
    private final ValueSignal<Integer> sampleMixture = new ValueSignal<>(2);

    /** Reactive form validity derived from the parameter signals above. */
    private final Signal<Boolean> formValid = Signal.computed(() -> {
        double eps = epsilon.get();
        boolean epsOk = eps > 0.0 && eps < 0.5;
        return epsOk && mixtureClasses.get() >= 1
                && sampleMixture.get() >= 1;
    });

    /**
     * Returns the signal tracking whether every exposed field holds a valid
     * value.
     */
    public Signal<Boolean> formValid() {
        return formValid;
    }

    /**
     * Derives whether a fit can start: vectors are loaded, the form is valid,
     * and no other fit is running. Bound to the Run button's enabled state by
     * the view.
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
     * Returns the signal tracking search progress as a fraction in
     * {@code [0, 1]}.
     */
    public ValueSignal<Double> progress() {
        return progress;
    }

    /**
     * Returns whether the progress bar should animate indeterminate while a fit
     * runs.
     */
    public ValueSignal<Boolean> progressIndeterminate() {
        return progressIndeterminate;
    }

    /**
     * Returns the signal tracking whether a result has been produced by the
     * current fit.
     */
    public ValueSignal<Boolean> resultAvailable() {
        return resultAvailable;
    }

    /**
     * Stores the resolved parameter form and publishes its validity so the Run
     * button can gate on it.
     */
    public void setForm(@Nullable MixtureParametersForm newForm) {
        this.form = newForm;
        if (newForm != null) {
            epsilon.set(newForm.epsilon());
            mixtureClasses.set(newForm.mixtureClasses());
            sampleMixture.set(newForm.sampleMixture());
        }
    }

    /** Returns the signal bound to the {@code -J} field. */
    public ValueSignal<Boolean> jeffreysPrior() {
        return jeffreysPrior;
    }

    private final ValueSignal<Boolean> jeffreysPrior = new ValueSignal<>(false);

    /** Stores the loaded vectors so subsequent fits have something to fit. */
    public void setData(VectorSet vectorSet) {
        data.update(_ -> new LoadedData(vectorSet));
        statusText.update(_ -> "Loaded " + vectorSet.size() + " vectors.");
    }

    /** Returns the stored parameter form, if any. */
    @Nullable
    public MixtureParametersForm getForm() {
        return form;
    }

    /**
     * Runs EM fitting on the single-threaded executor. The Run button's enabled
     * state is bound to {@link #canRun()} by the view, which disables it while
     * a fit runs and re-enables it on completion or cancellation. Runs the EM
     * fit {@link MixtureParametersForm#trials()} times with fresh random
     * initializations (mirroring the repeated fits of the original C code) and
     * keeps the fit with the highest log-likelihood, then posts best-partition
     * and completed events carrying the fitted centroids.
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
        bestCentroids = null;
        treeModel.update(_ -> null);
        partitionModel.update(_ -> emptyPartition());
        statusText.set("Fit started…");

        MixtureParametersForm boundForm = Signal.untracked(
                () -> parameters().get());
        this.jeffreysPriorUsed = boundForm.jeffreysPrior();

        progressIndeterminate.set(true);
        progress.set(0.0);

        // C: the EM loop uses mixture_classes - 1 = -k components, and -s
        // repeats the fit keeping the highest-likelihood result.
        int k = boundForm.numComponents();
        int trials = boundForm.trials();
        int l = vectorSet.getVectorLength();

        // Submit as a plain Future so cancel() can interrupt the virtual
        // thread running the fit: the trial loop checks
        // Thread.currentThread().isInterrupted() and stops early, which a
        // CompletableFuture.cancel(true) never achieves.
        task = executor.submit(() -> {
            try {
                InfiniteCentroids best = null;
                double bestLikelihood = Double.NEGATIVE_INFINITY;
                for (int trial = 0; trial < trials; trial++) {
                    if (Thread.currentThread().isInterrupted()) {
                        return null;
                    }
                    InfiniteCentroids fitted = new InfiniteCentroids(k, l);
                    MixtureClassifier.applyMixtureClassifier(vectorSet,
                            fitted, k);
                    double likelihood = MixtureClassifier
                            .mixtureLogLikelihood(vectorSet, fitted);
                    if (likelihood > bestLikelihood) {
                        bestLikelihood = likelihood;
                        best = fitted;
                    }
                }
                if (!finished && best != null) {
                    bestCentroids = best;
                    resultAvailable.update(_ -> true);
                    statusText.set("Fit complete.");
                    EventBus.get().post(new SearchBestPartition(DISPLAY,
                            new PartitionResult(1, Double.NaN, k, emptyScs(),
                                    emptyKs(), null, best)));
                    EventBus.get().post(new SearchCompleted(DISPLAY,
                            new PartitionResult(1, Double.NaN, k, emptyScs(),
                                    emptyKs(), null, best)));
                }
                return best;
            } catch (RuntimeException failure) {
                if (!finished) {
                    statusText.set("Fit failed: " + failure.getMessage());
                }
                return null;
            } finally {
                running.set(false);
                progressIndeterminate.set(false);
                progress.set(1.0);
            }
        });
    }

    private static double[] emptyScs() {
        return new double[0];
    }

    private static int[] emptyKs() {
        return new int[0];
    }

    /**
     * Cancels the in-flight fit, if any, and re-enables the Run button. Called
     * by the view's onDetach.
     */
    public void cancel() {
        finished = true;
        bestCentroids = null;
        treeModel.update(_ -> null);
        if (task != null) {
            // FutureTask from ExecutorService.submit propagates the interrupt
            // to the worker thread, stopping the EM trial loop.
            task.cancel(true);
            task = null;
        }
        // Clear the flag unconditionally: running can be forced true (e.g. in
        // tests) without a task, and no task may ever outlive cancel().
        running.set(false);
    }

    /**
     * Restores every form field to its default value, drops the loaded data and
     * invalidates the upload so a fresh mixture run starts from the initial
     * state. Called by the view's New search action.
     */
    public void reset() {
        cancel();
        data.set(null);
        statusText.set("");
        epsilon.set(0.001);
        mixtureClasses.set(2);
        sampleMixture.set(2);
        jeffreysPrior.set(false);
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
        // The EventBus is a JVM-wide singleton; only react to events emitted
        // under this view model's own display key so searches from other
        // views cannot overwrite its signals when their events arrive late.
        if (event instanceof SearchBestPartition(String display, var result)
                && DISPLAY.equals(display)) {
            applyResult(result);
        } else if (event instanceof SearchCompleted(String display, var result)
                && DISPLAY.equals(display)) {
            applyResult(result);
        }
    }

    @SuppressWarnings("null")
    private void applyResult(PartitionResult result) {
        if (finished) {
            return;
        }
        bestCentroids = result.centroids();
        centroids.update(_ -> bestCentroids);
        boolean available = result.centroids() != null;
        resultAvailable.update(_ -> available);
        VectorSet vectorSet = data.peek() != null ? data.peek().vectorSet()
                : new VectorSet();
        partitionModel.update(_ -> MixtureViewTranslator.toPartitionModel(
                vectorSet, result.centroids()));
    }

    /**
     * Returns the fitted centroids captured from the most recent fit, or
     * {@code null} when none were computed.
     */
    @Nullable
    public InfiniteCentroids bestCentroids() {
        return bestCentroids;
    }

    /**
     * Returns the signal holding the fitted centroids for the centroid view,
     * updated on completion.
     */
    public ValueSignal<InfiniteCentroids> centroids() {
        return centroids;
    }

    /**
     * Builds the current parameter form snapshot from the bound parameter
     * signals.
     */
    public Signal<MixtureParametersForm> parameters() {
        return Signal.computed(() -> new MixtureParametersForm(
                "",
                epsilon.get(),
                mixtureClasses.get(),
                sampleMixture.get(),
                jeffreysPrior.get()));
    }

    /**
     * Returns the signal holding the flattened dendrogram model, populated when
     * {@link #generateTree()} completes.
     */
    public ValueSignal<TreeModel> treeModel() {
        return treeModel;
    }

    /**
     * Derives whether a dendrogram may be generated: a result exists and no fit
     * is running.
     */
    public Signal<Boolean> canGenerateTree() {
        return Signal.computed(() -> resultAvailable.get() && !running.get());
    }

    /**
     * Builds the dendrogram for the fitted partition on the single-threaded
     * executor, then flattens the resulting TreeNode into a TreeModel.
     */
    public void generateTree() {
        if (bestCentroids == null) {
            return;
        }
        boolean prior = jeffreysPriorUsed;
        // Capture the centroids in a local so a cancel() that nulls the field
        // before the task starts cannot break the generator.
        InfiniteCentroids centroids = bestCentroids;
        task = executor.submit(() -> {
            try {
                TreeNode root = TreeBuilder.makeTreePnn(
                        ReportTab.toPartition(partitionModel().peek()),
                        centroids, prior);
                treeModel.update(_ -> GlaViewTranslator.toTreeModel(
                        ReportTab.toPartition(partitionModel().peek()), root));
            } catch (RuntimeException failure) {
                statusText.set(
                        "Dendrogram failed: " + failure.getMessage());
            }
        });
    }
}

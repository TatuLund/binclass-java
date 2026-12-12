/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.identify;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.signals.local.ValueSignal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.classify.Classifier;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.TreeNode;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.dist.DistanceCalculator;
import org.binclass.algorithms.dist.NearestNeighbor;
import org.binclass.algorithms.io.CentroidReader;
import org.binclass.algorithms.io.FormatParser;
import org.binclass.algorithms.tree.TreeBuilder;
import org.binclass.components.partition.PartitionModel;
import org.binclass.components.tree.TreeModel;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.UploadedDataLoader;
import org.binclass.ui.classify.gla.GlaViewTranslator;

/**
 * UI-free view model for the Identify nearest centroid display. Hosts all state
 * as {@link ValueSignal}s and classifies the uploaded vectors against the
 * selected centroid record synchronously on the UI thread — identifying vectors
 * against a fixed centroid model is fast enough that no background executor or
 * event-bus wiring is needed for the classify step itself, mirroring
 * {@code CompareViewModel} (§12.6). Only the optional dendrogram generation
 * runs on a single-threaded executor.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §8.5: the view binds
 * its components to these signals once and forwards user actions as commands;
 * updating a signal here rebuilds the bound component automatically. No Vaadin
 * component is referenced inside, so it stays unit-testable in plain JUnit 6.
 * </p>
 */
@NullMarked
public final class IdentifyViewModel {

    /**
     * Result of parsing the three buffered files against the shared header.
     * Carries the data vectors and every centroid record on success, or a
     * human-readable error message (empty when both lists are non-null) so
     * callers can react to parse failures without catching exceptions.
     */
    private static final class ParseState {
        final @Nullable VectorSet vectors;
        final @Nullable List<InfiniteCentroids> records;
        final String error;

        ParseState(@Nullable VectorSet vectors,
                @Nullable List<InfiniteCentroids> records,
                @Nullable String error) {
            this.vectors = vectors;
            this.records = records;
            this.error = error == null ? "" : error;
        }

        static ParseState failure(String message) {
            return new ParseState(null, null, message);
        }
    }

    /** Buffered uploads for the header, data and centroid log files. */
    private final MultiFileMemoryBuffer memoryBuffer = new MultiFileMemoryBuffer();

    /** Upload validation state for the three-file identify set. */
    private final ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid = new ValueSignal<>(
            new MultiFileMemoryBuffer.UploadValidation(false, ""));

    /** Epsilon bound two-way to the {@code -E} number field. */
    private final ValueSignal<Double> epsilon = new ValueSignal<>(0.001);

    /**
     * Distance metric bound two-way to the distance-type select; picks which
     * classification entry point {@link #run()} dispatches to.
     */
    private final ValueSignal<IdentifyDistanceType> distanceType = new ValueSignal<>(
            IdentifyDistanceType.SHANNON);

    /**
     * Cluster count ({@code k}) of the centroid set to classify against. Only
     * meaningful when the centroid log holds more than one record; the sole
     * record of a single-set log is used as-is. {@code null} until a valid
     * upload populates the available counts.
     */
    private final ValueSignal<Integer> selectedK = new ValueSignal<>(null);

    /**
     * Cluster counts of every record in the buffered centroid log, refreshed by
     * {@link #refreshUpload()}. More than one entry enables the view's
     * {@code k} selector.
     */
    private final ValueSignal<List<Integer>> availableKs = new ValueSignal<>(
            List.of());

    /**
     * Result of the most recent classification, set synchronously by
     * {@link #run()}.
     */
    private final ValueSignal<Partition> result = new ValueSignal<>(null);

    /** Presentation model of the latest result, for the Partition tab. */
    private final ValueSignal<PartitionModel> partitionModel = new ValueSignal<>(
            emptyPartition());

    /**
     * Parse error from the last parse, shown as a notification when non-empty.
     */
    private final ValueSignal<String> parseError = new ValueSignal<>("");

    /** Short human-readable summary of the most recent run, JSoup-sanitized. */
    private final ValueSignal<String> log = new ValueSignal<>("");

    /** Flattened dendrogram model, populated by {@link #generateTree()}. */
    private final ValueSignal<TreeModel> treeModel = new ValueSignal<>(null);

    /**
     * The centroid record selected by {@link #run()}; kept so the dendrogram
     * can be generated against the same model that produced the partition.
     */
    @Nullable
    private InfiniteCentroids selectedCentroids;

    @SuppressWarnings("null")
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().factory());

    /**
     * The in-flight dendrogram generation as a plain executor {@link Future},
     * so {@link #cancel()} and {@link #generateTree()} can interrupt the worker
     * thread. A {@code CompletableFuture} created with {@code
     * supplyAsync} cannot be used here: {@code cancel(true)} on it ignores
     * {@code mayInterruptIfRunning}.
     */
    @Nullable
    private Future<?> task;

    private static PartitionModel emptyPartition() {
        return new PartitionModel(Double.NaN, 0, 0, Double.NaN, List.of());
    }

    /**
     * Returns the buffer that holds the uploaded header, data and centroid
     * files.
     */
    public MultiFileMemoryBuffer memoryBuffer() {
        return memoryBuffer;
    }

    /**
     * Returns the signal holding upload validation for the three-file identify
     * set, updated by the view after every file finishes uploading.
     */
    public ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid() {
        return uploadValid;
    }

    /** Returns the signal bound to the {@code -E} epsilon field. */
    public ValueSignal<Double> epsilon() {
        return epsilon;
    }

    /** Returns the signal bound to the distance-type select. */
    public ValueSignal<IdentifyDistanceType> distanceType() {
        return distanceType;
    }

    /**
     * Returns the signal holding the selected cluster count {@code k}. The view
     * keeps it in sync with the {@code k} field and consults it when a centroid
     * log holds more than one record.
     */
    public ValueSignal<Integer> selectedK() {
        return selectedK;
    }

    /**
     * Returns the signal holding the cluster counts of every record in the
     * buffered centroid log; more than one entry means the {@code k} selector
     * becomes enabled.
     */
    public ValueSignal<List<Integer>> availableKs() {
        return availableKs;
    }

    /**
     * Returns the signal holding the latest classified partition, or
     * {@code null} when no run has succeeded yet.
     */
    public ValueSignal<Partition> result() {
        return result;
    }

    /**
     * Returns the signal holding the presentation model of the latest result
     * for the Partition and Report tabs.
     */
    public ValueSignal<PartitionModel> partitionModel() {
        return partitionModel;
    }

    /** Returns the signal holding the last parse error, empty when none. */
    public ValueSignal<String> parseError() {
        return parseError;
    }

    /** Returns the signal holding the run summary log text, empty when none. */
    public ValueSignal<String> log() {
        return log;
    }

    /**
     * Returns the signal holding the flattened dendrogram model, populated when
     * {@link #generateTree()} completes.
     */
    public ValueSignal<TreeModel> treeModel() {
        return treeModel;
    }

    /**
     * Returns the centroid record most recently classified against, or
     * {@code null} when no run has succeeded yet.
     */
    public @Nullable InfiniteCentroids selectedCentroids() {
        return selectedCentroids;
    }

    /**
     * Re-validates the buffered upload set and refreshes the available cluster
     * counts. Called by the view after every file finishes uploading: it
     * updates the {@code uploadValid} signal (which gates the Run button) and
     * the {@code availableKs}/{@code selectedK} signals that drive the
     * {@code k} selector.
     */
    @SuppressWarnings("null")
    public void refreshUpload() {
        MultiFileMemoryBuffer.UploadValidation validation = memoryBuffer
                .validateIdentify();
        uploadValid.set(validation);
        if (!validation.valid()) {
            availableKs.set(List.of());
            selectedK.set(null);
            return;
        }

        List<InfiniteCentroids> records;
        try {
            records = CentroidReader.loadAllFromContent(
                    memoryBuffer.getContent(".centroids"));
        } catch (IOException | RuntimeException _) {
            records = List.of();
        }
        if (records.isEmpty()) {
            availableKs.set(List.of());
            selectedK.set(null);
            return;
        }

        List<Integer> counts = records.stream().map(
                InfiniteCentroids::size).toList();
        availableKs.set(counts);
        // A single-set log is used as-is; a multi-set log defaults to the
        // first record's cluster count so the enabled field starts on a value
        // that already selects a valid set.
        selectedK.set(counts.size() > 1 ? counts.get(0) : null);
    }

    /**
     * Derives whether a classification can run: three files are uploaded, the
     * epsilon lies in {@code (0, 0.5)}, every file parses against the shared
     * header, every centroid record declares the header's vector length, and
     * (when the centroid log holds more than one set) the selected {@code k}
     * matches one of the record cluster counts. Bound to the Run button's
     * enabled state by the view.
     */
    public Signal<Boolean> canRun() {
        return Signal.computed(() -> runBlockReason().isEmpty());
    }

    /**
     * Returns the reason a classification cannot run yet — an empty string when
     * {@link #canRun()} is true. The view surfaces it as the Run button tooltip
     * so the user learns why Run is disabled (missing files, length mismatch,
     * unmatched {@code k}, …).
     */
    public Signal<String> canRunReason() {
        return Signal.computed(this::runBlockReason);
    }

    /**
     * Shared run-gate evaluation behind {@link #canRun()} and
     * {@link #canRunReason()}. Reads the buffer contents directly, so it must
     * only be invoked from inside a signal computation or outside a reactive
     * context, never while a signal effect is rebuilding the UI tree.
     *
     * @return an empty string when the run can proceed, otherwise a
     *         human-readable reason
     */
    private String runBlockReason() {
        // Tracked reads: this method runs inside Signal.computed for
        // canRun()/canRunReason(), so uploading, editing epsilon, or changing
        // the selected k must invalidate the cached computation.
        MultiFileMemoryBuffer.UploadValidation validation = uploadValid.get();
        if (!validation.valid()) {
            return validation.reason().isBlank()
                    ? "Upload your .header, .data and .centroids files."
                    : validation.reason();
        }
        Double eps = epsilon.get();
        if (eps == null || !(eps > 0.0 && eps < 0.5)) {
            return "epsilon must be in the open interval (0, 0.5).";
        }
        ParseState state = tryParse();
        if (!state.error.isEmpty()) {
            return state.error;
        }
        List<InfiniteCentroids> records = state.records;
        // Establish the selected-k dependency here so canRun/canRunReason
        // re-evaluate when the user changes the k field; selectCentroids
        // itself only uses the passed value so it also works from the
        // non-reactive run().
        Integer selected = selectedK.get();
        if (records == null || selectCentroids(records, selected) == null) {
            return kMismatchReason(records);
        }
        return "";
    }

    /**
     * Runs the classification synchronously: parses the buffered files, selects
     * the centroid record matching {@code k} (or the sole record), dispatches
     * to the classification entry point for the selected distance metric, and
     * updates the {@code result}, {@code partitionModel} and {@code log}
     * signals so the view re-renders. A parse or selection failure leaves the
     * previous result in place and records its reason in {@code parseError} for
     * the view to surface.
     */
    @SuppressWarnings("null")
    public void run() {
        ParseState state = tryParse();
        if (!state.error.isEmpty()) {
            parseError.set(state.error);
            return;
        }
        List<InfiniteCentroids> records = state.records;
        VectorSet vectors = state.vectors;
        if (records == null || vectors == null) {
            parseError.set("The uploaded files did not parse.");
            return;
        }
        InfiniteCentroids centroids = selectCentroids(records,
                selectedK.peek());
        if (centroids == null) {
            parseError.set(kMismatchReason(records));
            return;
        }
        parseError.set("");
        this.selectedCentroids = centroids;

        Partition partition = new Partition(centroids.size());
        switch (distanceType.peek()) {
        case SHANNON -> Classifier.identifyVectors(vectors, partition,
                centroids, epsilon.peek());
        case HAMMING -> Classifier.identifyVectorsFast(vectors, partition,
                centroids);
        case MSE -> NearestNeighbor.mseNearestNeighbor(vectors, partition,
                centroids);
        }

        result.set(partition);
        partitionModel.update(_ -> GlaViewTranslator.toPartitionModel(
                partition, centroids, partitionComplexity(partition, vectors)));
        treeModel.set(null);
        log.set(String.format(
                "Classified %d vector(s) into %d cluster(s) using %s distance.",
                partition.getNumberOfVectors(), partition.size(),
                distanceType.peek().toString()));
    }

    /**
     * Computes the whole-partition stochastic complexity of a classified
     * partition, shown as the header metric of the Partition component. Java's
     * {@link Partition} has no spare index like C, so an {@code R}-cluster
     * solution is scored with {@code k = R + 1} — the sanctioned convention
     * that makes {@link DistanceCalculator} inspect every real cluster. The
     * uniform-prior path rejects shapes it cannot score (an empty cluster,
     * a single vector); following {@code CumulativeViewTranslator}, any such
     * failure collapses to {@link Double#NaN} and the header renders as n/a.
     *
     * @param partition
     *            the classified partition; one cluster per centroid
     * @param vectors
     *            the classified vectors; supplies the vector length
     * @return the whole-partition SC, or {@link Double#NaN} when it cannot be
     *         computed
     */
    private static double partitionComplexity(Partition partition,
            VectorSet vectors) {
        try {
            return DistanceCalculator.stochasticComplexity(partition,
                    partition.size() + 1, vectors.getVectorLength());
        } catch (RuntimeException _) {
            return Double.NaN;
        }
    }

    /**
     * Derives whether a dendrogram may be generated: a classification result
     * exists. The button stays inert until {@link #run()} succeeds.
     */
    public Signal<Boolean> canGenerateTree() {
        return Signal.computed(() -> result.get() != null);
    }

    /**
     * Builds the dendrogram for the classified partition on the single-threaded
     * executor, then flattens the resulting tree into a {@link TreeModel} bound
     * to the Tree component. The leaf label/size maps are captured before
     * {@code makeTreePnn} mutates the partition in place.
     */
    @SuppressWarnings("null")
    public void generateTree() {
        Partition partition = result.peek();
        InfiniteCentroids centroids = selectedCentroids;
        if (partition == null || centroids == null) {
            return;
        }

        Map<String, String> labels = new HashMap<>();
        Map<String, Integer> sizes = new HashMap<>();
        GlaViewTranslator.buildLeafMaps(partition, labels, sizes);

        if (task != null) {
            task.cancel(true);
        }
        // Submit as a plain Future so cancel() can interrupt the worker
        // thread: the merge loop checks
        // Thread.currentThread().isInterrupted() and stops early, which a
        // CompletableFuture.cancel(true) never achieves.
        task = executor.submit(() -> {
            try {
                TreeNode root = TreeBuilder.makeTreePnn(partition, centroids,
                        false);
                treeModel.set(GlaViewTranslator.toTreeModel(partition, root,
                        labels, sizes));
            } catch (RuntimeException failure) {
                parseError.set(
                        "Dendrogram failed: " + failure.getMessage());
            }
        });
    }

    /**
     * Cancels the in-flight dendrogram task and clears the result so the view
     * can navigate away cleanly. Called from the view's {@code onDetach}.
     */
    public void cancel() {
        if (task != null) {
            task.cancel(true);
            task = null;
        }
    }

    /**
     * Clears the buffered uploads, form fields and result so a fresh identify
     * run can start from an empty state. Called by the view's New search
     * action.
     */
    @SuppressWarnings("null")
    public void reset() {
        memoryBuffer.clear();
        uploadValid.set(new MultiFileMemoryBuffer.UploadValidation(false, ""));
        epsilon.set(0.001);
        distanceType.set(IdentifyDistanceType.SHANNON);
        selectedK.set(null);
        availableKs.set(List.of());
        result.set(null);
        partitionModel.update(_ -> emptyPartition());
        selectedCentroids = null;
        parseError.set("");
        log.set("");
        treeModel.set(null);
    }

    /**
     * Selects the centroid record to classify against: the sole record when the
     * log holds a single set, otherwise the record whose cluster count equals
     * the given {@code k}.
     *
     * @param records
     *            every record in the buffered centroid log (non-empty when the
     *            caller already parsed successfully)
     * @param k
     *            the selected cluster count, read with
     *            {@code ValueSignal.peek()}
     * @return the selected record, or {@code null} when no record matches the
     *         selected {@code k}
     */
    private static @Nullable InfiniteCentroids selectCentroids(
            List<InfiniteCentroids> records, @Nullable Integer k) {
        if (records == null || records.isEmpty()) {
            return null;
        }
        if (records.size() == 1) {
            return records.get(0);
        }
        if (k == null) {
            return null;
        }
        for (InfiniteCentroids candidate : records) {
            if (candidate.size() == k) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * Builds the human-readable reason the selected {@code k} matches no record
     * in a multi-set centroid log, listing the cluster counts the file actually
     * carries.
     */
    private static String kMismatchReason(List<InfiniteCentroids> records) {
        if (records == null || records.isEmpty()) {
            return "The centroid file holds no centroid sets.";
        }
        StringBuilder sb = new StringBuilder(
                "the centroid file has sets for k = ");
        for (int i = 0; i < records.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(records.get(i).size());
        }
        return sb.toString() + " — select one of them.";
    }

    /**
     * Parses the buffered header, data lines and centroid log content against
     * each other. Returns a {@link ParseState} carrying the parsed
     * {@link VectorSet} and every centroid record on success, or a
     * human-readable error message describing which file failed and why, so
     * callers can react without catching exceptions.
     */
    private ParseState tryParse() {
        String headerText = memoryBuffer.getHeader();
        if (headerText.isBlank()) {
            return ParseState.failure("No header uploaded.");
        }
        FormatParser.Header header;
        try {
            header = FormatParser.parseHeader(headerText);
        } catch (RuntimeException e) {
            return ParseState.failure(
                    "Header failed to parse: " + e.getMessage());
        }

        int length = header.getLength();

        List<String> lines = memoryBuffer.getDataLines();
        VectorSet vectors;
        try {
            vectors = UploadedDataLoader.load(headerText, lines);
        } catch (RuntimeException _) {
            return ParseState.failure(
                    "data file does not parse with the shared header.");
        }
        if (vectors.size() < 1) {
            return ParseState.failure("The data file yielded no vectors.");
        }

        String centroidText = memoryBuffer.getContent(".centroids");
        if (centroidText.isBlank()) {
            return ParseState.failure("No centroid log uploaded.");
        }
        List<InfiniteCentroids> records;
        try {
            records = CentroidReader.loadAllFromContent(centroidText);
        } catch (IOException | RuntimeException e) {
            return ParseState.failure(
                    "centroid log failed to parse: " + e.getMessage());
        }
        if (records.isEmpty()) {
            return ParseState
                    .failure("The centroid log holds no centroid sets.");
        }

        for (InfiniteCentroids candidate : records) {
            int declared = candidate.get(0).getLength();
            if (length > 0 && declared > 0 && declared != length) {
                return ParseState.failure("centroid set declares length "
                        + declared + " but header declares " + length);
            }
        }
        return new ParseState(vectors, records, "");
    }
}

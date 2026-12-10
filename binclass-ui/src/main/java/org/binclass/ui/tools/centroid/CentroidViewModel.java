/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.centroid;

import java.util.ArrayList;
import java.util.List;

import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.signals.local.ValueSignal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.gla.GLAEngine;
import org.binclass.algorithms.io.CentroidWriter;
import org.binclass.algorithms.io.FormatParser;
import org.binclass.algorithms.io.PartitionReader;
import org.binclass.components.report.AffinityMatrix;
import org.binclass.ui.MultiFileMemoryBuffer;

/**
 * UI-free view model for the Centroid Manager display. Hosts all state as
 * {@link ValueSignal}s and runs the fast, synchronous
 * {@link GLAEngine#recomputeCentroids} on the UI thread — no EventBus wiring or
 * background executor is needed because recomputing centroids from a partition
 * is quick enough to complete inline, mirroring {@code CompareViewModel}
 * (§12.6) and {@code RouteTreeViewViewModel} (§15).
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §11.5: the view binds
 * its components to these signals once and forwards user actions as commands;
 * updating a signal here rebuilds the bound component automatically. No Vaadin
 * component is referenced inside, so it stays unit-testable in plain JUnit 6.
 * </p>
 */
@NullMarked
public final class CentroidViewModel {

    /**
     * One grid row's leading label: the compact class label ({@code "C" + i})
     * shown in the grid plus the class's dominant vector name carried as a
     * tooltip on the label cell.
     */
    public record RowLabel(String label, String dominantName) {
    }

    /**
     * Result of parsing the buffered partition against the shared header.
     * Carries the partition on success or an empty error message describes the
     * failure so callers can react without catching exceptions.
     */
    private static final class ParseState {
        final @Nullable Partition partition;
        final String error;

        ParseState(@Nullable Partition partition, @Nullable String error) {
            this.partition = partition;
            this.error = error == null ? "" : error;
        }
    }

    /** Buffered uploads for the partition and its shared header. */
    private final MultiFileMemoryBuffer memoryBuffer = new MultiFileMemoryBuffer();

    /**
     * Upload validation state for the two-file set, updated by the view after
     * every file finishes uploading.
     */
    private final ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid = new ValueSignal<>(
            new MultiFileMemoryBuffer.UploadValidation(false, ""));

    /** Rounded-centroid flag bound two-way to the {@code -R} checkbox. */
    private final ValueSignal<Boolean> rounded = new ValueSignal<>(false);

    /**
     * Computed centroids, set synchronously by {@link #run()} or {@code null}
     * when no run has succeeded yet.
     */
    private final ValueSignal<InfiniteCentroids> result = new ValueSignal<>(
            null);

    /**
     * Parse error from the last run, shown as a notification when non-empty.
     */
    private final ValueSignal<String> parseError = new ValueSignal<>("");

    /**
     * Per-class row labels ({@code "C" + i} plus each class's dominant vector
     * name), kept alongside {@link #result} so the grid's label column and
     * tooltips update together.
     */
    private final ValueSignal<List<RowLabel>> rowLabels = new ValueSignal<>(
            List.of());

    /**
     * Returns the signal holding upload validation for the two-file set.
     */
    public ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid() {
        return uploadValid;
    }

    /** Returns the signal bound to the rounded-centroids checkbox. */
    public ValueSignal<Boolean> rounded() {
        return rounded;
    }

    /**
     * Returns the signal holding the computed centroids, or {@code null} when
     * no run has succeeded yet.
     */
    public ValueSignal<InfiniteCentroids> result() {
        return result;
    }

    /** Returns the signal holding the last parse error, empty when none. */
    public ValueSignal<String> parseError() {
        return parseError;
    }

    /** Returns the signal holding the per-class grid row labels. */
    public ValueSignal<List<RowLabel>> rowLabels() {
        return rowLabels;
    }

    /**
     * Returns the buffer that holds the uploaded partition and header files.
     */
    public MultiFileMemoryBuffer memoryBuffer() {
        return memoryBuffer;
    }

    /**
     * Derives whether centroids can be computed: two files are uploaded and the
     * partition parses cleanly with at least one class and one vector. Bound to
     * the Run button's enabled state by the view.
     */
    public Signal<Boolean> canRun() {
        return Signal.computed(() -> {
            if (!uploadValid.get().valid()) {
                return false;
            }
            ParseState state = tryParse();
            if (!state.error.isEmpty()) {
                return false;
            }
            Partition parsed = state.partition;
            if (parsed == null || parsed.size() < 1) {
                return false;
            }
            if (parsed.getNumberOfVectors() < 1) {
                return false;
            }
            return partitionVectorLength(parsed) > 0;
        });
    }

    /**
     * Derives whether the centroids download is enabled: a result exists.
     */
    public Signal<Boolean> canDownload() {
        return Signal.computed(() -> result.get() != null);
    }

    /**
     * Parses the buffered partition against the shared header and recomputes
     * the centroids with the current rounded flag. A parse failure leaves the
     * previous result in place and records its reason for the view to surface
     * as a notification.
     */
    public void run() {
        ParseState state = tryParse();
        if (!state.error.isEmpty()) {
            parseError.set(state.error);
            return;
        }
        parseError.set("");
        Partition partition = state.partition;
        if (partition == null) {
            // tryParse() never returns a null partition alongside a blank
            // error, but the guard keeps run() total.
            return;
        }
        int k = partition.size();
        int length = partitionVectorLength(partition);
        int n = partition.getNumberOfVectors();

        InfiniteCentroids centroids = new InfiniteCentroids(k, length);
        GLAEngine.recomputeCentroids(partition, centroids, rounded.peek(), n);

        List<RowLabel> labels = new ArrayList<>(k);
        for (int i = 1; i <= k; i++) {
            VectorSet cluster = partition.getElements(i);
            labels.add(new RowLabel("C" + i,
                    AffinityMatrix.dominantName(cluster, i)));
        }

        result.set(centroids);
        rowLabels.set(labels);
    }

    /**
     * Produces the bytes for the centroids download control. Returns the empty
     * array when no result exists yet, so the anchor stays safe to click.
     */
    public byte[] centroidBytes() {
        InfiniteCentroids current = result.peek();
        return current == null ? new byte[0]
                : CentroidWriter.toBytes(current);
    }

    /**
     * Parses the buffered header and partition against each other. Returns a
     * {@link ParseState} carrying the parsed partition on success or a
     * human-readable error message describing why parsing failed, so callers
     * can react without catching exceptions.
     */
    private ParseState tryParse() {
        String headerText = memoryBuffer.getHeader();
        if (headerText.isBlank()) {
            return new ParseState(null, "No header uploaded.");
        }
        FormatParser.Header header;
        try {
            header = FormatParser.parseHeader(headerText);
        } catch (RuntimeException e) {
            return new ParseState(null,
                    "Header failed to parse: " + e.getMessage());
        }

        String content = memoryBuffer.getContent("partition");
        if (content.isBlank()) {
            return new ParseState(null, "No partition uploaded.");
        }
        Partition parsed;
        try {
            parsed = PartitionReader.readPartition(content, header.getVecOffs(),
                    header.getIdOffs(), header.getNameLen(),
                    header.getLength());
        } catch (RuntimeException e) {
            return new ParseState(null,
                    "Partition does not parse with the shared header: "
                            + e.getMessage());
        }
        if (parsed == null || parsed.size() < 1) {
            return new ParseState(null, "Partition has no classes.");
        }
        if (parsed.getNumberOfVectors() < 1) {
            return new ParseState(null, "Partition has no vectors.");
        }
        return new ParseState(parsed, "");
    }

    /**
     * Returns the bit-length of vectors stored in the partition's first
     * non-empty cluster, or {@code 0} when every cluster is empty. Mirrors the
     * lookup used by {@link GLAEngine#recomputeCentroids}.
     */
    private static int partitionVectorLength(Partition partition) {
        for (int i = 1; i <= partition.size(); i++) {
            VectorSet cluster = partition.getElements(i);
            if (!cluster.isEmpty()) {
                return cluster.getVectorLength();
            }
        }
        return 0;
    }

    /**
     * Clears the buffered uploads, form fields and result so a fresh compute
     * can start from an empty state.
     */
    public void reset() {
        memoryBuffer.clear();
        rounded.set(false);
        result.set(null);
        rowLabels.set(List.of());
        parseError.set("");
        uploadValid.set(new MultiFileMemoryBuffer.UploadValidation(false, ""));
    }
}
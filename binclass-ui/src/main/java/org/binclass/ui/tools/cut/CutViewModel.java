/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.cut;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.signals.local.ValueSignal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.cut.CutEngine;
import org.binclass.algorithms.gla.GLAEngine;
import org.binclass.algorithms.io.FormatParser;
import org.binclass.algorithms.io.PartitionReader;
import org.binclass.components.partition.PartitionModel;
import org.binclass.ui.MultiFileMemoryBuffer;

/**
 * UI-free view model for the Cut / Interval Analysis display. Hosts all state
 * as {@link ValueSignal}s and intersects two user-provided partitions with one
 * of the {@link CutEngine} interval strategies, following the MVVM pattern from
 * {@code docs/WebUI.PRD.md} §16. The compute is synchronous on the UI thread —
 * parse both buffered partitions against their shared header, dispatch to a
 * strategy, and translate the resulting partition into a presentation model —
 * so no background executor or event bus wiring is needed.
 */
@NullMarked
public final class CutViewModel {

    /**
     * Result of parsing both buffered partitions against the shared header.
     * Carries the two partitions on success or a human-readable error message
     * (empty when both are non-null) so callers can react to parse failures
     * without catching exceptions.
     */
    private static final class ParseState {
        final Partition partition1;
        final Partition partition2;
        final String error;

        @SuppressWarnings("null")
        ParseState(@Nullable Partition p1, @Nullable Partition p2,
                @Nullable String error) {
            this.partition1 = p1;
            this.partition2 = p2;
            this.error = error == null ? "" : error;
        }
    }

    /** Buffered uploads for the two partitions and their shared header. */
    private final MultiFileMemoryBuffer memoryBuffer = new MultiFileMemoryBuffer();

    /** Upload validation state for the three-file cut set. */
    private final ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid = new ValueSignal<>(
            new MultiFileMemoryBuffer.UploadValidation(false, ""));

    /**
     * Selected intersection strategy bound two-way to the strategy select. The
     * strategies are mutually exclusive, so one select replaces the three
     * historical flags ({@code -r}, {@code -s}, {@code -m});
     * {@link CutStrategy#STANDARD} mirrors running with no flag set.
     */
    private final ValueSignal<CutStrategy> strategy = new ValueSignal<>(
            CutStrategy.STANDARD);

    /** Interval stability-analysis flag bound two-way to the {@code -A} box. */
    private final ValueSignal<Boolean> analyseStab = new ValueSignal<>(false);

    /** Stability kstart bound two-way to the {@code kstart-1} field. */
    private final ValueSignal<Integer> kStart1 = new ValueSignal<>(0);

    /** Interval-analysis flag bound two-way to the {@code -a} checkbox. */
    private final ValueSignal<Boolean> analyseInt = new ValueSignal<>(false);

    /** Interval-analysis kstart bound two-way to the {@code kstart-2} field. */
    private final ValueSignal<Integer> kStart2 = new ValueSignal<>(0);

    /** Delta bound two-way to the {@code -D}/{@code -d} number field. */
    private final ValueSignal<Double> delta = new ValueSignal<>(0.0);

    /**
     * Result of the most recent intersection, set synchronously by
     * {@link #run()}.
     */
    private final ValueSignal<Partition> result = new ValueSignal<>(null);

    /** Presentation model of the latest result, for the Partition tab. */
    private final ValueSignal<PartitionModel> partitionModel = new ValueSignal<>(
            emptyPartition());

    /** Short human-readable summary of the most recent run. */
    private final ValueSignal<String> summaryText = new ValueSignal<>("");

    /**
     * Parse error from the last parse, shown as a notification when non-empty.
     */
    private final ValueSignal<String> parseError = new ValueSignal<>("");

    /** The most recently parsed partition 1, kept for translation fallbacks. */
    @Nullable
    private Partition partition1;

    /**
     * Returns the signal holding upload validation for the three-file cut set.
     */
    public ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid() {
        return uploadValid;
    }

    /** Returns the signal bound to the intersection-strategy select. */
    public ValueSignal<CutStrategy> strategy() {
        return strategy;
    }

    /** Returns the signal bound to the stability-analysis checkbox. */
    public ValueSignal<Boolean> analyseStab() {
        return analyseStab;
    }

    /** Returns the signal bound to the stability kstart field. */
    public ValueSignal<Integer> kStart1() {
        return kStart1;
    }

    /** Returns the signal bound to the interval-analysis checkbox. */
    public ValueSignal<Boolean> analyseInt() {
        return analyseInt;
    }

    /** Returns the signal bound to the interval-analysis kstart field. */
    public ValueSignal<Integer> kStart2() {
        return kStart2;
    }

    /** Returns the signal bound to the delta number field. */
    public ValueSignal<Double> delta() {
        return delta;
    }

    /**
     * Returns the signal holding the latest intersection partition, or null.
     */
    public ValueSignal<Partition> result() {
        return result;
    }

    /**
     * Returns the signal holding the presentation model of the latest result.
     */
    public ValueSignal<PartitionModel> partitionModel() {
        return partitionModel;
    }

    /** Returns the signal holding the run summary text, empty when none. */
    public ValueSignal<String> summaryText() {
        return summaryText;
    }

    /** Returns the signal holding the last parse error, empty when none. */
    public ValueSignal<String> parseError() {
        return parseError;
    }

    /**
     * Returns the buffer that holds the uploaded partitions and header files.
     */
    public MultiFileMemoryBuffer memoryBuffer() {
        return memoryBuffer;
    }

    /** Returns the most recently parsed partition 1, or null when none. */
    public @Nullable Partition partition1() {
        return partition1;
    }

    /**
     * Derives whether an intersection can run: three files are uploaded and
     * both partitions parse cleanly with at least one class and vector. Every
     * strategy — including {@link CutStrategy#STANDARD}, which mirrors running
     * with no flag set — is runnable, so a valid upload alone is enough. Bound
     * to the Run button's enabled state by the view.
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
            Partition p1 = state.partition1;
            Partition p2 = state.partition2;
            if (p1 == null || p2 == null) {
                return false;
            }
            if (p1.size() < 1 || p2.size() < 1) {
                return false;
            }
            return p1.getNumberOfVectors() >= 1 && p2.getNumberOfVectors() >= 1;
        });
    }

    /**
     * Derives whether the intersection download is enabled: a result exists.
     * Bound to the download control's enabled state by the view.
     */
    public Signal<Boolean> canDownload() {
        return Signal.computed(() -> result.get() != null);
    }

    /**
     * Parses both buffered partitions against the shared header and dispatches
     * to the selected {@link CutEngine} strategy, storing the resulting
     * partition, its presentation model, a short summary, and any parse error.
     * A parse failure leaves the previous result in place and records its
     * reason for the view to surface as a notification.
     */
    public void run() {
        ParseState state = tryParse();
        if (!state.error.isEmpty()) {
            parseError.set(state.error);
            return;
        }
        parseError.set("");

        Partition p1 = state.partition1;
        Partition p2 = state.partition2;
        this.partition1 = p1;

        Partition intersection = dispatch(p1, p2);
        result.set(intersection);

        partitionModel
                .update(_ -> org.binclass.ui.classify.gla.GlaViewTranslator
                        .toPartitionModel(intersection,
                                computeCentroids(intersection),
                                Double.NaN));

        summaryText.set("Cut complete: intersection produced "
                + intersection.size() + " cluster(s) from "
                + intersection.getNumberOfVectors() + " vector(s).");
    }

    /**
     * Computes the centroid of every cluster of the intersection so the
     * Partition view renders real per-bit frequencies instead of the all-zero
     * placeholder it falls back to without centroids. Reuses the shared
     * recompute routine from {@link GLAEngine}, mirroring the pattern used by
     * the compare view's partition matching.
     *
     * @param intersection
     *            the intersection partition whose clusters define the centroids
     * @return the computed centroids, or {@code null} when the intersection
     *         holds no vectors at all (no bit length can be determined)
     */
    @Nullable
    private static InfiniteCentroids computeCentroids(Partition partition) {
        int length = partitionVectorLength(partition);
        if (length <= 0 || partition.getNumberOfVectors() < 1) {
            return null;
        }
        InfiniteCentroids centroids = new InfiniteCentroids(
                partition.size(), length);
        GLAEngine.recomputeCentroids(partition, centroids, false,
                partition.getNumberOfVectors());
        return centroids;
    }

    /**
     * Dispatches to the requested interval strategy. Priority mirrors the CLI
     * {@code CutCommand}: stability analysis first (it intersects partitions
     * iteratively with a relative intersection), then the explicitly selected
     * strategy, with {@link CutStrategy#STANDARD} running the standard interval
     * analysis like the no-flag CLI default. The two user partitions are
     * intersected directly rather than being generated internally as the CLI
     * does.
     *
     * @param p1
     *            the first partition (its cluster count drives most strategies)
     * @param p2
     *            the second partition used for membership or overlap checks
     * @return a new trimmed intersection partition
     */
    private Partition dispatch(Partition p1, Partition p2) {
        if (analyseStab.peek().booleanValue()) {
            return CutEngine.simpleIntersection(p1, p2);
        }
        return switch (strategy.peek()) {
        case RELATIVE -> CutEngine.simpleIntersection(p1, p2);
        case MINIMAL -> CutEngine.minimalIntersection(p1, p2);
        case MAXIMAL -> CutEngine.maximalIntersection(p1, p2);
        case STANDARD -> CutEngine.minimalInterval(p1, p2);
        };
    }

    /**
     * Parses the buffered header and both partitions against it. Returns a
     * {@link ParseState} carrying the two partitions on success or a
     * human-readable error message describing which partition failed and why,
     * so callers can react without catching exceptions.
     */
    private ParseState tryParse() {
        String headerText = memoryBuffer.getHeader();
        if (headerText.isBlank()) {
            return new ParseState(null, null, "No header uploaded.");
        }
        FormatParser.Header header;
        try {
            header = FormatParser.parseHeader(headerText);
        } catch (RuntimeException e) {
            return new ParseState(null, null,
                    "Header failed to parse: " + e.getMessage());
        }

        int vecOffs = header.getVecOffs();
        int idOffs = header.getIdOffs();
        int nameLen = header.getNameLen();
        int length = header.getLength();

        Partition p1 = readPartition("partition1", vecOffs, idOffs,
                nameLen, length);
        if (p1 == null) {
            return new ParseState(null, null,
                    "partition1 does not parse with the shared header.");
        }
        Partition p2 = readPartition("partition2", vecOffs, idOffs,
                nameLen, length);
        if (p2 == null) {
            return new ParseState(null, null,
                    "partition2 does not parse with the shared header.");
        }

        int length1 = partitionVectorLength(p1);
        int length2 = partitionVectorLength(p2);
        if (length1 > 0 && length2 > 0 && length1 != length2) {
            return new ParseState(null, null, "partition1 has length " + length1
                    + " but partition2 has length " + length2);
        }

        unifyReferences(p1, p2);
        return new ParseState(p1, p2, "");
    }

    /**
     * Unifies vector references between two partitions parsed independently.
     * <p>
     * A {@link VectorSet} stores its members in an {@code IdentityHashMap}, so
     * membership checks used by the intersection strategies are reference-based
     * rather than content-based. Two vectors with identical bits but distinct
     * instances — as produced when partition1 and partition2 are parsed from
     * separate text buffers — never match, yielding an empty result. This
     * rewrites every element of {@code p2} to the reference held by {@code p1}
     * when one is content-equal, mirroring how the CLI shares a single
     * {@link VectorSet} across both generated partitions.
     *
     * @param p1
     *            the first partition whose references become canonical
     * @param p2
     *            the second partition rewritten to share equal references
     */
    private static void unifyReferences(Partition p1, Partition p2) {
        Map<BinaryVector, BinaryVector> canonical = new HashMap<>();
        for (int i = 1; i <= p1.size(); i++) {
            for (BinaryVector bv : p1.getElements(i)) {
                canonical.putIfAbsent(bv, bv);
            }
        }

        for (int i = 1; i <= p2.size(); i++) {
            VectorSet cluster = p2.getElements(i);
            List<BinaryVector> replacement = new ArrayList<>();
            for (BinaryVector bv : cluster) {
                BinaryVector canonicalBv = canonical.get(bv);
                if (canonicalBv == null) {
                    canonical.putIfAbsent(bv, bv);
                    canonicalBv = bv;
                }
                replacement.add(canonicalBv);
            }
            cluster.clear();
            for (BinaryVector bv : replacement) {
                cluster.addElement(bv);
            }
        }
    }

    /**
     * Reads one buffered partition at the shared header's offsets, returning
     * {@code null} when it fails to parse so the caller can report which file
     * was at fault.
     *
     * @param suffix
     *            the case-insensitive filename suffix of the partition
     * @return the parsed partition, or {@code null} on failure
     */
    private @Nullable Partition readPartition(String suffix, int vecOffs,
            int idOffs, int nameLen, int length) {
        String content = memoryBuffer.getContent(suffix);
        if (content.isBlank()) {
            return null;
        }
        try {
            return PartitionReader.readPartition(content, vecOffs, idOffs,
                    nameLen, length);
        } catch (RuntimeException _) {
            return null;
        }
    }

    /**
     * Returns the bit-length of vectors stored in a partition's first non-empty
     * cluster, or {@code 0} when every cluster is empty. Mirrors the lookup
     * used by {@link CutEngine}.
     */
    private static int partitionVectorLength(Partition partition) {
        for (int i = 1; i <= partition.size(); i++) {
            var cluster = partition.getElements(i);
            if (!cluster.isEmpty()) {
                return cluster.getVectorLength();
            }
        }
        return 0;
    }

    /**
     * Returns a valid non-empty placeholder partition model used before any
     * result arrives, so the bound
     * {@link org.binclass.components.partition.Partition} component's initial
     * effect run does not dereference a {@code null} value.
     *
     * @return an empty-but-valid {@link PartitionModel}
     */
    private static PartitionModel emptyPartition() {
        return new PartitionModel(Double.NaN, 0, 0, Double.NaN, List.of());
    }

    /**
     * Clears the buffered uploads, form fields and result so a fresh cut can
     * start from an empty state. Called by the view's New search action.
     */
    public void reset() {
        memoryBuffer.clear();
        uploadValid.update(_v -> memoryBuffer.validateCompare());
        strategy.set(CutStrategy.STANDARD);
        analyseStab.set(false);
        kStart1.set(0);
        analyseInt.set(false);
        kStart2.set(0);
        delta.set(0.0);
        result.set(null);
        partitionModel.update(_v -> null);
        summaryText.set("");
        parseError.set("");
        partition1 = null;
    }
}

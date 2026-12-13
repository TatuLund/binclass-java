/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.tree;

import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.signals.local.ValueSignal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.TreeNode;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.gla.GLAEngine;
import org.binclass.algorithms.io.FormatParser;
import org.binclass.algorithms.io.PartitionReader;
import org.binclass.algorithms.tree.TreeBuilder;
import org.binclass.components.tree.TreeModel;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.classify.gla.GlaViewTranslator;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * UI-free view model for the Tree / Dendrogram display. Hosts all state as
 * {@link ValueSignal}s and builds a dendrogram from an uploaded partition plus
 * its shared header, following the MVVM pattern described in
 * {@code docs/WebUI.PRD.md} §15. The compute is synchronous on the UI thread —
 * recompute centroids then flatten the resulting {@link TreeNode} into a
 * {@link TreeModel} — so no background executor or event bus wiring is needed.
 */
@NullMarked
public final class RouteTreeViewViewModel {

    /**
     * Result of parsing the buffered partition against the shared header.
     * Carries the parsed partition on success or a human-readable error message
     * (empty when the partition is non-null) so callers can react to parse
     * failures without catching exceptions.
     */
    private static final class ParseState {
        final Partition partition;
        final String error;

        ParseState(@Nullable Partition partition, @Nullable String error) {
            this.partition = partition;
            this.error = error == null ? "" : error;
        }
    }

    /** Buffered uploads for the partition and its shared header. */
    private final MultiFileMemoryBuffer memoryBuffer = new MultiFileMemoryBuffer();

    /** Upload validation state for the two-file tree set. */
    private final ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid = new ValueSignal<>(
            new MultiFileMemoryBuffer.UploadValidation(false, ""));

    /**
     * Tree forming distance mode bound two-way to the {@code -H} select (0 =
     * class nearness, 1 = Hellinger distance, 2 = average minimum distance, 4 =
     * stochastic complexity).
     */
    private final ValueSignal<Integer> useHellinger = new ValueSignal<>(0);

    /** Jefferys prior flag bound two-way to the {@code -J} checkbox. */
    private final ValueSignal<Boolean> jeffreysPrior = new ValueSignal<>(
            false);

    /**
     * {@code -H} mode value selecting the stochastic-complexity tree forming
     * criterion; the only mode for which the Jeffreys prior flag is relevant.
     */
    private static final int MODE_STOCHASTIC_COMPLEXITY = 4;

    /**
     * Result of the most recent dendrogram build, set synchronously by
     * {@link #run()}.
     */
    private final ValueSignal<TreeModel> treeModel = new ValueSignal<>(null);

    /**
     * Parse error from the last parse, shown as a notification when non-empty.
     */
    private final ValueSignal<String> parseError = new ValueSignal<>("");

    /**
     * The most recently parsed partition, kept so labels can be rebuilt on
     * re-run.
     */
    @Nullable
    private Partition partition;

    /**
     * Returns the signal holding upload validation for the two-file tree set,
     * updated by the view after every file finishes uploading.
     */
    public ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid() {
        return uploadValid;
    }

    /** Returns the signal bound to the tree-forming-distance select field. */
    public ValueSignal<Integer> useHellinger() {
        return useHellinger;
    }

    /** Returns the signal bound to the Jefferys-prior checkbox. */
    public ValueSignal<Boolean> jeffreysPrior() {
        return jeffreysPrior;
    }

    /**
     * Returns whether the Jeffreys prior flag is meaningful, i.e. {@code true}
     * only when stochastic complexity is selected as the tree forming distance.
     * The other criteria build their trees without stochastic complexity, so
     * the {@code -J} switch has no effect with them; bound to the
     * Jefferys-prior checkbox's enabled state by the view.
     */
    public Signal<Boolean> jeffreysPriorEnabled() {
        return Signal.computed(
                () -> useHellinger.get() == MODE_STOCHASTIC_COMPLEXITY);
    }

    /**
     * Returns the signal holding the flattened dendrogram model, or
     * {@code null}.
     */
    public ValueSignal<TreeModel> treeModel() {
        return treeModel;
    }

    /** Returns the signal holding the last parse error, empty when none. */
    public ValueSignal<String> parseError() {
        return parseError;
    }

    /**
     * Returns the buffer that holds the uploaded partition and header files.
     */
    public MultiFileMemoryBuffer memoryBuffer() {
        return memoryBuffer;
    }

    /**
     * Returns the most recently parsed partition, or {@code null} when no
     * successful parse has happened yet.
     */
    public @Nullable Partition partition() {
        return partition;
    }

    /**
     * Derives whether a dendrogram can be built: two files are uploaded, the
     * Hellinger mode is in range, and the partition parses cleanly with at
     * least one class and vector. Bound to the Run button's enabled state by
     * the view.
     */
    public Signal<Boolean> canRun() {
        return Signal.computed(() -> {
            if (!uploadValid.get().valid()) {
                return false;
            }
            int mode = useHellinger.get();
            if (mode != 0 && mode != 1 && mode != 2 && mode != 4) {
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
            return parsed.getNumberOfVectors() >= 1;
        });
    }

    /**
     * Parses the buffered partition against the shared header, recomputes its
     * centroids and flattens the resulting dendrogram into the tree-model
     * signal. A parse failure leaves the previous model in place and records
     * its reason for the view to surface as a notification.
     */
    public void run() {
        ParseState state = tryParse();
        if (!state.error.isEmpty()) {
            parseError.set(state.error);
            return;
        }
        parseError.set("");
        Partition parsed = state.partition;
        this.partition = parsed;

        int vectorLength = partitionVectorLength(parsed);
        InfiniteCentroids centroids = new InfiniteCentroids(parsed.size(),
                vectorLength);
        if (useHellinger.peek() == 1) {
            // C make_tree() re-derives every class with inf_average12() — the
            // Bayes posterior predictive average (ones + 1) / (size + 2) —
            // before building a Hellinger tree, so the distances use smoothed
            // probabilities. Raw frequencies would both distort the leaf
            // distances and break makeTreePnn's un-smoothing merge step.
            TreeBuilder.recomputePosteriorPredictiveCentroids(parsed,
                    centroids);
        } else {
            GLAEngine.recomputeCentroids(parsed, centroids, false,
                    parsed.getNumberOfVectors());
        }

        Map<String, String> labels = new HashMap<>();
        Map<String, Integer> sizes = new HashMap<>();
        buildLeafMaps(parsed, labels, sizes);

        TreeNode root = useHellinger.peek() != 0
                ? TreeBuilder.makeTreePnn(parsed, centroids,
                        jeffreysPrior.peek())
                : TreeBuilder.makeTreePnn2(parsed, centroids,
                        jeffreysPrior.peek());

        treeModel.update(_ -> GlaViewTranslator.toTreeModel(parsed, root,
                labels, sizes));
    }

    /**
     * Parses the buffered header and partition against it. Returns a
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

        int vecOffs = header.getVecOffs();
        int idOffs = header.getIdOffs();
        int nameLen = header.getNameLen();
        int length = header.getLength();

        String content = memoryBuffer.getContent("partition");
        if (content.isBlank()) {
            return new ParseState(null, "No partition uploaded.");
        }
        Partition parsed;
        try {
            parsed = PartitionReader.readPartition(content, vecOffs, idOffs,
                    nameLen, length);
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
     * Fills the given maps with each cluster's dominant label and size, keyed
     * by the {@code "C" + (i + 1)} names {@link TreeBuilder} uses for its
     * leaves. Called before {@code makeTreePnn} mutates the partition in place
     * so leaf sizes reflect the true dataset rather than the post-merge counts.
     */
    private static void buildLeafMaps(Partition partition,
            Map<String, String> labels,
            Map<String, Integer> sizes) {
        int k = partition.size();
        for (int i = 1; i <= k; i++) {
            List<BinaryVector> vectors = toList(partition.getElements(i));
            labels.put("C" + i, mostFrequentName(vectors, i));
            sizes.put("C" + i, partition.getClusterSize(i));
        }
    }

    /** Converts a {@link VectorSet} into an ordered list. */
    private static List<BinaryVector> toList(VectorSet set) {
        return List.of(set.toArray(new BinaryVector[0]));
    }

    /**
     * Returns the dominant label inside a cluster, preferring the most frequent
     * class-name and falling back to the most common strain identifier, then to
     * the one-based index when neither is present.
     */
    @SuppressWarnings("null")
    private static String mostFrequentName(List<BinaryVector> vectors,
            int fallbackIndex) {
        Map<String, Integer> counts = new HashMap<>();
        for (BinaryVector bv : vectors) {
            String name = bv.getClassName();
            if (name == null || name.isBlank()) {
                name = bv.getStrain();
            }
            if (name == null || name.isBlank()) {
                name = String.valueOf(fallbackIndex);
            }
            counts.merge(name, 1, Integer::sum);
        }
        String best = null;
        int bestCount = -1;
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (entry.getValue() > bestCount) {
                bestCount = entry.getValue();
                best = entry.getKey();
            }
        }
        return best == null ? String.valueOf(fallbackIndex) : best;
    }

    /**
     * Clears the buffered uploads, form fields and result so a fresh build can
     * start.
     */
    public void reset() {
        memoryBuffer.clear();
        uploadValid.update(_v -> memoryBuffer.validatePartition());
        useHellinger.set(0);
        jeffreysPrior.set(false);
        treeModel.update(_v -> null);
        parseError.set("");
        partition = null;
    }
}

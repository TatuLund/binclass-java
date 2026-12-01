/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.semicumulative;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Centroid;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.TreeNode;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.components.partition.CentroidData;
import org.binclass.components.partition.ClusterData;
import org.binclass.components.partition.PartitionModel;
import org.binclass.components.partition.VectorData;
import org.binclass.components.tree.TreeModel;
import org.binclass.components.tree.TreeModelBuilder;

/**
 * Translation layer for the Semi-Cumulative (join-GLA) display. Maps algorithm
 * objects from {@code binclass-algorithms} into the presentation records
 * consumed by {@code binclass-components}, following the convention described
 * in {@code docs/WebUI.PRD.md} §1.3 — done here in the UI module, never inside
 * the components so they stay free of an algorithms dependency.
 * <p>
 * Two mappings are provided:
 * </p>
 * <ul>
 * <li>{@link #toPartitionModel(Partition, InfiniteCentroids, double)} turns a
 * best partition plus its centroids into a {@link PartitionModel} with one
 * {@link ClusterData} per cluster (centroid probabilities, rounded centroid for
 * hover, and lazy {@link VectorData}).</li>
 * <li>{@link #toTreeModel(Partition, TreeNode)} flattens a dendrogram root into
 * an indexed {@link TreeModel} for the Tree component.</li>
 * </ul>
 */
@NullMarked
public final class SemiCumulativeViewTranslator {

    private SemiCumulativeViewTranslator() {
        // Utility class — prevent instantiation.
    }

    /**
     * Builds a {@link PartitionModel} from an algorithm partition and its
     * centroids. Each cluster becomes one {@link ClusterData}: the centroid's
     * probability array, the rounded centroid used for hover highlight, and the
     * assigned vectors as {@link VectorData}.
     * <p>
     * Cluster names use the most frequent strain label inside the cluster,
     * falling back to a one-based index when no strain is present.
     * </p>
     *
     * @param partition
     *            the best partition found (must not be {@code null})
     * @param centroids
     *            the matching centroid array; may be {@code null} when only a
     *            partition is available, in which case each cluster gets an
     *            empty-probability centroid of the right length
     * @param stochasticComplexity
     *            the SC value for the whole partition (header metric)
     * @return a {@link PartitionModel} ready to bind to the Partition component
     */
    public static PartitionModel toPartitionModel(Partition partition,
            @Nullable InfiniteCentroids centroids,
            double stochasticComplexity) {
        int k = partition.size();
        int totalVectors = Math.max(1, partition.getNumberOfVectors());

        List<ClusterData> clusters = new ArrayList<>(k);
        for (int i = 0; i < k; i++) {
            var clusterSet = partition.getCluster(i);
            @SuppressWarnings("null")
            List<BinaryVector> vectors = toList(clusterSet);
            Centroid centroid = centroids != null && i < centroids.size()
                    ? centroids.get(i)
                    : null;

            String name = mostFrequentName(vectors, i + 1);
            double weight = clusterSet.size() / (double) totalVectors;
            @SuppressWarnings("null")
            double distortion = averageDistortion(vectors, centroid);

            @SuppressWarnings("null")
            CentroidData centroidData = new CentroidData(
                    centroid != null ? centroid.getArray().clone()
                            : emptyArray(vectors),
                    name, distortion, weight, clusterSet.size());

            @SuppressWarnings("null")
            List<VectorData> vectorData = vectors.stream()
                    .map(bv -> toVectorData(bv, centroid))
                    .toList();

            clusters.add(new ClusterData(name, distortion, weight,
                    clusterSet.size(), centroidData, vectorData));
        }

        return new PartitionModel(stochasticComplexity, k,
                partition.getNumberOfVectors(), Double.NaN, clusters);
    }

    /**
     * Flattens a dendrogram built from the best partition into an indexed
     * {@link TreeModel} for the Tree component. Leaf names come from each
     * cluster's most-frequent strain (falling back to its one-based index) and
     * leaf sizes are the cluster sizes; internal nodes sum their children's
     * sizes and derive a dominant label.
     * <p>
     * The partition clusters are keyed by the {@code "C" + (i + 1)} names that
     * {@link org.binclass.algorithms.tree.TreeBuilder} uses for its leaves, so
     * the builder can look each one up. A single-cluster partition yields a
     * lone leaf node.
     * </p>
     *
     * @param partition
     *            the best partition to build the dendrogram from (must not be
     *            {@code null})
     * @param root
     *            the dendrogram root produced by
     *            {@code TreeBuilder.makeTreePnn(...)}; may be {@code null} for
     *            an empty partition, in which case a single-leaf model is built
     * @return a non-empty {@link TreeModel} ready to bind to the Tree component
     */
    public static TreeModel toTreeModel(Partition partition,
            @Nullable TreeNode root) {
        Map<String, String> labels = new HashMap<>(partition.size());
        Map<String, Integer> sizes = new HashMap<>(partition.size());
        buildLeafMaps(partition, labels, sizes);
        return new TreeModelBuilder(labels, sizes).build(
                convert(root != null ? root : singleLeaf(partition)));
    }

    /**
     * Fills the given maps with each cluster's dominant label and size. Called
     * before {@code makeTreePnn} mutates the partition in place, so leaf names
     * and sizes reflect the true dataset rather than the post-merge counts
     * makeTreePnn leaves behind. Keys are the {@code "C" + (i + 1)} names it
     * uses for its leaves; a cluster with no vectors falls back to its
     * one-based index as name and size zero.
     *
     * @param partition
     *            the best partition (must not be {@code null})
     * @param labels
     *            map to fill: leaf name -> dominant strain label
     * @param sizes
     *            map to fill: leaf name -> cluster size
     */
    public static void buildLeafMaps(Partition partition,
            Map<String, String> labels, Map<String, Integer> sizes) {
        int k = partition.size();
        for (int i = 0; i < k; i++) {
            var clusterSet = partition.getCluster(i);
            @SuppressWarnings("null")
            List<BinaryVector> vectors = toList(clusterSet);
            labels.put("C" + (i + 1), mostFrequentName(vectors, i + 1));
            sizes.put("C" + (i + 1), clusterSet.size());
        }
    }

    /**
     * Wraps an algorithms {@link TreeNode} as a components {@code TreeNode}.
     */
    private static org.binclass.components.tree.TreeNode convert(
            org.binclass.algorithms.core.TreeNode node) {
        return new org.binclass.components.tree.TreeNode() {
            @Override
            public String getName() {
                return node.getName();
            }

            @Override
            public double getSC() {
                return node.getSC();
            }

            @Override
            public boolean isLeaf() {
                return node.isLeaf();
            }

            @Override
            public org.binclass.components.tree.TreeNode getLeft() {
                return node.getLeft() == null ? null : convert(node.getLeft());
            }

            @Override
            public org.binclass.components.tree.TreeNode getRight() {
                return node.getRight() == null ? null
                        : convert(node.getRight());
            }
        };
    }

    /** Builds a single-leaf model for an empty or one-cluster partition. */
    private static org.binclass.algorithms.core.TreeNode singleLeaf(
            Partition partition) {
        return new org.binclass.algorithms.core.TreeNode(
                partition.getNumberOfVectors(), "C1");
    }

    /**
     * Converts a cluster's vectors into {@link VectorData}, carrying each
     * vector's bits, strain/class-name identifiers, Hamming distance to the
     * centroid, and the rounded centroid used for hover highlight.
     */
    private static VectorData toVectorData(BinaryVector bv, Centroid centroid) {
        int[] bits = bv.getEl();
        int distance = centroid != null
                ? bv.hammingDistance(centroidToBinary(centroid))
                : 0;
        return new VectorData(bits, classNameOrNull(bv), strainOrNull(bv),
                distance, roundedCentroid(centroid, bits.length));
    }

    /**
     * Returns the dominant label inside a cluster, preferring the most frequent
     * class-name (the group label such as {@code "ESCH COLI"}) and falling back
     * to the most common strain identifier when no vector carries a class-name.
     * When neither is present it returns the one-based index.
     */
    @SuppressWarnings("null")
    private static String mostFrequentName(List<BinaryVector> vectors,
            int fallbackIndex) {
        @SuppressWarnings("null")
        String name = dominantLabel(vectors, BinaryVector::getClassName);
        if (name == null) {
            name = dominantLabel(vectors, BinaryVector::getStrain);
        }
        return (name != null && !name.isBlank()) ? name
                : String.valueOf(fallbackIndex);
    }

    /**
     * Returns the most frequent non-blank label produced by {@code labelOf} for
     * the given vectors, or {@code null} when every vector carries a blank
     * label. Ties keep whichever label was seen first.
     */
    @SuppressWarnings("null")
    private static @Nullable String dominantLabel(List<BinaryVector> vectors,
            Function<BinaryVector, String> labelOf) {
        Map<String, Integer> counts = new HashMap<>();
        for (BinaryVector bv : vectors) {
            String label = labelOf.apply(bv);
            if (label == null || label.isBlank()) {
                continue;
            }
            counts.merge(label, 1, Integer::sum);
        }
        String best = null;
        int bestCount = 0;
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (entry.getValue() > bestCount) {
                bestCount = entry.getValue();
                best = entry.getKey();
            }
        }
        return best;
    }

    /**
     * Computes the average Hamming distance from each vector to its centroid,
     * or {@code NaN} when no centroid is available.
     */
    private static double averageDistortion(List<BinaryVector> vectors,
            Centroid centroid) {
        if (vectors.isEmpty() || centroid == null) {
            return Double.NaN;
        }
        long total = 0;
        for (BinaryVector bv : vectors) {
            total += bv.hammingDistance(centroidToBinary(centroid));
        }
        return (double) total / vectors.size();
    }

    /**
     * Rounds a centroid's probability array into {@code 0}/{@code 1} values for
     * hover highlight, returning an empty array when the centroid is absent.
     */
    private static int[] roundedCentroid(Centroid centroid, int length) {
        if (centroid == null) {
            return new int[length];
        }
        int[] rounded = new int[centroid.getLength()];
        for (int i = 0; i < rounded.length; i++) {
            rounded[i] = centroid.get(i) >= 0.5 ? 1 : 0;
        }
        return rounded;
    }

    /**
     * Returns an empty probability array matching the vectors' length, used
     * when a cluster has no centroid to render.
     */
    private static double[] emptyArray(List<BinaryVector> vectors) {
        if (vectors.isEmpty()) {
            return new double[0];
        }
        return new double[vectors.get(0).length()];
    }

    /** Returns the vector's strain label, or {@code null} when blank. */
    private static String strainOrNull(BinaryVector bv) {
        String strain = bv.getStrain();
        return (strain == null || strain.isBlank()) ? null : strain;
    }

    /** Returns the vector's class-name label, or {@code null} when blank. */
    private static String classNameOrNull(BinaryVector bv) {
        String className = bv.getClassName();
        return (className == null || className.isBlank()) ? null : className;
    }

    /**
     * Converts a centroid into a binary vector of the same length so its
     * Hamming distance can be compared against cluster members.
     */
    private static BinaryVector centroidToBinary(Centroid centroid) {
        int len = centroid.getLength();
        int[] bits = new int[len];
        for (int i = 0; i < len; i++) {
            bits[i] = centroid.get(i) >= 0.5 ? 1 : 0;
        }
        return new BinaryVector(bits);
    }

    /** Copies a {@link VectorSet} into an ordered list for iteration. */
    private static List<BinaryVector> toList(VectorSet set) {
        return new ArrayList<>(set.getElements());
    }
}

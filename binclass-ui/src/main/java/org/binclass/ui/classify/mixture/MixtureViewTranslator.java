/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.mixture;

import org.jspecify.annotations.NullMarked;
import org.binclass.algorithms.classify.MixtureClassifier;
import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.dist.DistanceCalculator;
import org.binclass.components.partition.PartitionModel;
import org.binclass.ui.classify.gla.GlaViewTranslator;

/**
 * Translation layer for the Mixture Classifier (EM) display. Maps the fitted
 * {@link InfiniteCentroids} produced by
 * {@link MixtureClassifier#applyMixtureClassifier(VectorSet, InfiniteCentroids, int)}
 * into a presentation {@link PartitionModel}.
 * <p>
 * Unlike a GLA search, EM fitting returns centroids without an explicit cluster
 * assignment, so this translator builds the assignment the same way the
 * original C code does: every vector is placed into the component with the
 * highest posterior probability of belonging, via
 * {@link MixtureClassifier#computeAssignments(VectorSet, InfiniteCentroids)}
 * (the Java twin of C {@code build_cluster()} / {@code class_of_vector()}).
 * The resulting partition is then delegated for the per-cluster presentation
 * work — names, distortion, lazy vectors — to
 * {@link GlaViewTranslator#toPartitionModel}. The header metric is the
 * stochastic complexity of the assignment computed with
 * {@link DistanceCalculator#stochasticComplexity(Partition, int, int)}.
 * </p>
 */
@NullMarked
public final class MixtureViewTranslator {

    private MixtureViewTranslator() {
        // Utility class — prevent instantiation.
    }

    /**
     * Assigns every vector in the set to its most probable mixture component
     * and builds a presentation partition model from the result.
     * <p>
     * Each vector is placed into the one-based cluster of the component with
     * the highest posterior probability of belonging; ties keep the lowest
     * index. This mirrors the final clustering phase of the original C
     * mixture classifier. The resulting partition's stochastic complexity
     * (uniform prior) becomes the header metric shown on the Partition tab.
     * </p>
     *
     * @param vectors
     *            the input vectors that were fitted by EM (must not be null)
     * @param centroids
     *            the fitted centroids (must not be null); one cluster per entry
     * @return a {@link PartitionModel} ready to bind to the Partition
     *         component, tolerating an empty vector set
     */
    @SuppressWarnings("null")
    public static PartitionModel toPartitionModel(
            VectorSet vectors, InfiniteCentroids centroids) {
        int k = centroids.size();
        int l = vectors.getVectorLength();

        Partition partition = new Partition(k, l);
        int[] assignments = MixtureClassifier.computeAssignments(vectors,
                centroids);
        int index = 0;
        for (BinaryVector bv : vectors.getElements()) {
            partition.addElement(assignments[index++] + 1, bv);
        }

        double sc = DistanceCalculator.stochasticComplexity(partition, k, l);
        return GlaViewTranslator.toPartitionModel(partition, centroids, sc);
    }

    /**
     * Convenience overload used by tests and callers that only need the fitted
     * centroids, building a model over an empty partition with zero header SC.
     *
     * @param centroids
     *            the fitted centroids (must not be null)
     * @return a partition model whose clusters are populated from an empty set
     */
    public static PartitionModel toPartitionModel(
            InfiniteCentroids centroids) {
        return toPartitionModel(new VectorSet(), centroids);
    }

}

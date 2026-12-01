/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.mixture;

import org.jspecify.annotations.NullMarked;
import org.binclass.algorithms.classify.MixtureClassifier;
import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Centroid;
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
 * assignment, so this translator assigns every input vector to its nearest
 * centroid (by Hamming distance) and builds the resulting partition before
 * delegating the per-cluster presentation work — names, distortion, lazy
 * vectors — to {@link GlaViewTranslator#toPartitionModel}. The header metric is
 * the stochastic complexity of the assignment computed with
 * {@link DistanceCalculator#stochasticComplexity(Partition, int, int)}.
 * </p>
 */
@NullMarked
public final class MixtureViewTranslator {

    private MixtureViewTranslator() {
        // Utility class — prevent instantiation.
    }

    /**
     * Assigns every vector in the set to its nearest fitted centroid and builds
     * a presentation partition model from the result.
     * <p>
     * Each vector is placed into the one-based cluster of the centroid with the
     * smallest Hamming distance; ties keep the lowest index. The resulting
     * partition's stochastic complexity (uniform prior) becomes the header
     * metric shown on the Partition tab.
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
        for (BinaryVector bv : vectors.getElements()) {
            int nearest = nearestCentroid(bv, centroids);
            partition.addElement(nearest + 1, bv);
        }

        double sc = DistanceCalculator.stochasticComplexity(partition, k, l);
        return GlaViewTranslator.toPartitionModel(partition, centroids, sc);
    }

    /**
     * Returns the index of the centroid nearest to a vector by Hamming
     * distance. Ties keep the lowest index. An empty set of vectors is not
     * expected here; callers guard against it before calling.
     *
     * @param bv
     *            the binary vector to assign (must not be null)
     * @param centroids
     *            the fitted centroids (must not be null)
     * @return a zero-based centroid index in {@code [0, k)}
     */
    private static int nearestCentroid(BinaryVector bv,
            InfiniteCentroids centroids) {
        int best = 0;
        long bestDistance = Long.MAX_VALUE;
        for (int i = 0; i < centroids.size(); i++) {
            Centroid c = centroids.get(i);
            long distance = hamming(bv, c);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        return best;
    }

    /**
     * Computes the Hamming distance between a vector and a centroid's rounded
     * binary representation. Counts bit positions where they differ, clamping
     * to the shorter length so mismatched lengths never overflow.
     *
     * @param bv
     *            the binary vector (must not be null)
     * @param centroid
     *            the fitted centroid (must not be null)
     * @return the number of differing bit positions, always finite
     */
    private static long hamming(BinaryVector bv, Centroid centroid) {
        int len = Math.min(bv.length(), centroid.getLength());
        long distance = 0;
        for (int i = 0; i < len; i++) {
            if ((bv.get(i) == 1 ? 1 : 0) != (centroid.get(i) >= 0.5 ? 1 : 0)) {
                distance++;
            }
        }
        return distance;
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

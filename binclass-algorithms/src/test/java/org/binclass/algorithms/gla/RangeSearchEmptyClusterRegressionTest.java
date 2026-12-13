/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.gla;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.centroid.CentroidInitializer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Regression test for the "Empty cluster in stochastic_complexity_u" flake: a
 * centroid can lose all of its vectors on the final reassignment inside a GLA
 * convergence loop, leaving an empty cluster between non-empty ones. The C
 * counterparts (fast_gla and friends in glainf.c) run remove_empty() once more
 * after the loop to prevent exactly that; the Java engines only kept it for
 * standard gla(). With the post-loop cleanup restored, range searches over the
 * degenerate duplicated one-hot data below (which occasionally produced a
 * [2,0,4]-shaped partition on random centroids) no longer throw when scored,
 * and every engine returns a partition whose in-range slots are all populated.
 */
class RangeSearchEmptyClusterRegressionTest {

    private static final int CLUSTER_COUNT = 3;
    private static final int VECTOR_LENGTH = 3;

    /** Builds the duplicated one-hot vector set that triggered the flake. */
    private static VectorSet oneHotDuplicates() {
        VectorSet set = new VectorSet(6);
        for (int i = 0; i < 6; i++) {
            int[] bits = new int[VECTOR_LENGTH];
            bits[i % VECTOR_LENGTH] = 1;
            BinaryVector bv = new BinaryVector(bits, VECTOR_LENGTH);
            bv.setStrain("s" + i);
            set.addElement(bv);
        }
        return set;
    }

    @Test
    void rangeSearchOverOneHotDataNeverThrowsEmptyCluster() {
        // Pre-fix, each full scan failed roughly 5-9% of the time on this
        // degenerate data because a random centroid draw could leave an empty
        // cluster between non-empty ones. With the trailing cleanup restored,
        // every scan must complete; one failure already fails the test.
        for (int attempt = 0; attempt < 150; attempt++) {
            try {
                new RangeSearch(oneHotDuplicates(), GLAConfig.DEFAULT)
                        .run(1, 5);
            } catch (RuntimeException ex) {
                fail("range search attempt " + attempt + " threw: " + ex);
            }
        }
    }

    @Test
    void glaEnginesLeaveNoEmptySlotsInReturnedPartition() {
        // The post-loop remove_empty() guarantees that every returned
        // partition slot within 1..size holds at least one vector; a count
        // mismatch means an empty cluster survived somewhere in range and
        // DistanceCalculator would reject the partition.
        for (int attempt = 0; attempt < 150; attempt++) {
            int k = CLUSTER_COUNT;
            Partition partition = new Partition(k + 1);
            InfiniteCentroids centroids = CentroidInitializer.randomInit(k,
                    VECTOR_LENGTH);
            double[] dmin = new double[1];
            GLAEngine.fastGla(oneHotDuplicates(), partition, centroids, dmin,
                    GLAConfig.DEFAULT);
            assertNoEmptySlots(partition, "fastGla attempt " + attempt);

            Partition mae = new Partition(k);
            InfiniteCentroids maeC = CentroidInitializer.randomInit(k,
                    VECTOR_LENGTH);
            GLAEngine.maeGla(oneHotDuplicates(), mae, maeC, dmin,
                    GLAConfig.DEFAULT);
            assertNoEmptySlots(mae, "maeGla attempt " + attempt);

            Partition mse = new Partition(k);
            InfiniteCentroids mseC = CentroidInitializer.randomInit(k,
                    VECTOR_LENGTH);
            GLAEngine.mseGla(oneHotDuplicates(), mse, mseC, dmin,
                    GLAConfig.DEFAULT);
            assertNoEmptySlots(mse, "mseGla attempt " + attempt);

            Partition l1 = new Partition(k);
            InfiniteCentroids l1C = CentroidInitializer.randomInit(k,
                    VECTOR_LENGTH);
            GLAEngine.hybridGlaL1(oneHotDuplicates(), l1, l1C, dmin,
                    GLAConfig.DEFAULT);
            assertNoEmptySlots(l1, "hybridGlaL1 attempt " + attempt);

            Partition l2 = new Partition(k);
            InfiniteCentroids l2C = CentroidInitializer.randomInit(k,
                    VECTOR_LENGTH);
            GLAEngine.hybridGlaL2(oneHotDuplicates(), l2, l2C, dmin,
                    GLAConfig.DEFAULT);
            assertNoEmptySlots(l2, "hybridGlaL2 attempt " + attempt);
        }
    }

    /** Asserts every cluster slot within 1..size of the partition is filled. */
    private static void assertNoEmptySlots(Partition partition, String where) {
        for (int i = 1; i <= partition.size(); i++) {
            assertTrue(partition.getClusterSize(i) > 0, where
                    + " left cluster " + i + " empty (size="
                    + partition.size() + ")");
        }
    }
}
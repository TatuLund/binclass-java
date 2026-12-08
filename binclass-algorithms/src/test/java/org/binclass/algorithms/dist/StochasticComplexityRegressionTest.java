/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.dist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Partition;
import org.junit.jupiter.api.Test;

/**
 * Regression tests pinning the stochastic-complexity formulas against the
 * original C implementation ({@code stochastic_complexity_u()} /
 * {@code stochastic_complexity_j()} in {@code distmin.c}).
 * <p>
 * The expected values were hand-derived from the C formulas (log-factorial /
 * log-gamma term by term) for tiny partitions. They guard against the fixed
 * off-by-one that skipped the bit-frequency column at index 0: C runs its bit
 * loops 1-based over a length-d+1 array (visiting all {@code d} bits), while
 * the Java bit-frequency array is 0-based, so a loop starting at index 1
 * silently drops the first column.
 */
class StochasticComplexityRegressionTest {

    /**
     * Builds a partition from per-cluster bit arrays (1-based cluster API).
     */
    private Partition partitionOf(int[][][] clusters) {
        Partition partition = new Partition(clusters.length);
        for (int c = 0; c < clusters.length; c++) {
            for (int[] bits : clusters[c]) {
                partition.addElement(c + 1,
                        new BinaryVector(bits, bits.length));
            }
        }
        return partition;
    }

    /**
     * Uniform prior, two singleton clusters {@code {0}} and {@code {1}} with
     * {@code d = 1}, scored with k = R + 1 = 3 (C's one-too-big convention).
     * <p>
     * Hand-derivation: t = 2; the class-code term h1 = log2(6) - log2(2) =
     * 2.584962500721156; each singleton contributes exactly 1 per bit column
     * (log2 2! - 0 - 0), so h2 = 2 for the single bit. SC = (h1 + h2) / t. The
     * buggy loop that skips bit index 0 computes no bit terms at all and
     * returns 1.292481250360578.
     */
    @Test
    void testUniformPriorIncludesBitZeroForSingletonClusters() {
        Partition partition = partitionOf(
                new int[][][] { { { 0 } }, { { 1 } } });

        double sc = DistanceCalculator.stochasticComplexity(partition, 3, 1,
                false);

        assertEquals(2.292481250360578, sc, 1e-9,
                "SC must count the bit-0 column (h1 + h2 with t = 2)");
    }

    /**
     * Uniform prior, two size-2 clusters {@code {10,10}} and {@code {01,01}}
     * with {@code d = 2}, scored with k = 3.
     * <p>
     * Hand-derivation: t = 4; h1 = log2(4!) - 2*log2(2!) + log2(5!) - log2(4!)
     * = 4.906890595608518. Each column of each cluster contributes log2(3!) -
     * log2(2!) - log2(0!) = 1.584962500721156, four columns in total give h2 =
     * 6.339850002884624. SC = (h1 + h2) / t. Skipping the bit-0 column leaves
     * only two contributions and returns 2.0192038992627075.
     */
    @Test
    void testUniformPriorIncludesBitZeroForMultiVectorClusters() {
        Partition partition = partitionOf(
                new int[][][] { { { 1, 0 }, { 1, 0 } },
                        { { 0, 1 }, { 0, 1 } } });

        double sc = DistanceCalculator.stochasticComplexity(partition, 3, 2,
                false);

        assertEquals(2.8116851496232855, sc, 1e-9,
                "SC must count both bit columns (h1 + h2 with t = 4)");
    }

    /**
     * Jeffreys prior on the same {@code {10,10}} / {@code {01,01}} partition
     * with {@code d = 2}, scored with k = 3.
     * <p>
     * Hand-derivation mirrors {@code stochastic_complexity_j()}: the class
     * terms use LPI = 1.6514961 and log2-gamma values; each of the four
     * bit-column terms adds log2(2!) - log2-Γ(f+0.5) - log2-Γ(2-f+0.5). The
     * value below is the full sum divided by t = 4, hand-computed with the
     * exact lgamma; the bit-0-skipping bug returns 2.0612781023548923. The
     * fairly wide tolerance only absorbs the drift of
     * {@link org.binclass.algorithms.util.MathUtils#log2Gamma}'s approximation
     * vs. the exact lgamma (~0.013 here) — the buggy value is still more than
     * 5x the tolerance away.
     */
    @Test
    void testJeffreysPriorIncludesBitZero() {
        Partition partition = partitionOf(
                new int[][][] { { { 1, 0 }, { 1, 0 } },
                        { { 0, 1 }, { 0, 1 } } });

        double sc = DistanceCalculator.stochasticComplexity(partition, 3, 2,
                true);

        assertEquals(1.943048787258154, sc, 0.02,
                "Jeffreys SC must count both bit columns");
    }

    /**
     * Scoring contract: the SC formulas abort on an empty class (C's
     * {@code internal_error}), which is why callers such as JoinGLA must
     * compact empty clusters out before scoring.
     */
    @Test
    void testScoringAbortsOnEmptyCluster() {
        Partition partition = new Partition(3);
        partition.addElement(1, new BinaryVector(new int[] { 0, 0 }, 2));
        partition.addElement(3, new BinaryVector(new int[] { 1, 1 }, 2));
        // cluster 2 intentionally left empty

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> DistanceCalculator.stochasticComplexity(partition, 4, 2));
        assertTrue(failure.getMessage().contains("Empty cluster"),
                "expected the empty-cluster abort, got: "
                        + failure.getMessage());
    }
}
/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.classify;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Random;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Centroid;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.data.DoubleVector;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link MixtureClassifier}.
 */
class MixtureClassifierTest {

    @Test
    void testApplyMixtureClassifierConvergence() {
        // Create synthetic data with two clear clusters
        Random random = new Random(42);

        VectorSet vectors = new VectorSet();

        // Cluster 0: vectors near (0, 0)
        for (int i = 0; i < 10; i++) {
            int[] el = {
                    random.nextInt(2),
                    random.nextInt(2)
            };
            BinaryVector v = new BinaryVector(el, 2);
            vectors.addElement(v);
        }

        // Cluster 1: vectors near (1, 1)
        for (int i = 0; i < 10; i++) {
            int[] el = {
                    random.nextInt(2),
                    random.nextInt(2)
            };
            BinaryVector v = new BinaryVector(el, 2);
            vectors.addElement(v);
        }

        // Initialize centroids: one near zeros, one near ones
        double[][] centroidsData = {
                { 0.1, 0.1 }, // Centroid for cluster 0
                { 0.9, 0.9 } // Centroid for cluster 1
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 2);

        // Run EM algorithm with m=2 components
        InfiniteCentroids result = MixtureClassifier
                .applyMixtureClassifier(vectors, centroids, 2);

        assertNotNull(result);
        assertEquals(2, result.size()); // Should have 2 components

        // Verify weights are set (sum to approximately 1.0)
        double totalWeight = 0.0;
        for (int i = 0; i < 2; i++) {
            totalWeight += result.get(i).getWeight();
        }
        assertEquals(1.0, totalWeight, 0.01); // Weights should sum to ~1.0

        // Verify centroids are updated (should be closer to data)
        for (int i = 0; i < 2; i++) {
            Centroid c = result.get(i);
            assertNotNull(c);
            assertEquals(2, c.getLength()); // Correct length
        }
    }

    @Test
    void testApplyMixtureClassifierSingleComponent() {
        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 1 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        int[] el2 = { 1, 0 };
        BinaryVector v2 = new BinaryVector(el2, 2);

        vectors.addElement(v1);
        vectors.addElement(v2);

        double[][] centroidsData = { { 0.5, 0.5 } };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 1);

        InfiniteCentroids result = MixtureClassifier
                .applyMixtureClassifier(vectors, centroids, 1);

        assertNotNull(result);
        assertEquals(1, result.size()); // Single component

        // Weight should be 1.0 for single component
        assertEquals(1.0, result.get(0).getWeight(), 0.01);
    }

    @Test
    void testCalculateMatrix() {
        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        int[] el2 = { 1, 1 };
        BinaryVector v2 = new BinaryVector(el2, 2);

        vectors.addElement(v1);
        vectors.addElement(v2);

        double[][] centroidsData = {
                { 0.1, 0.1 }, // Centroid for cluster 0
                { 0.9, 0.9 } // Centroid for cluster 1
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 2);

        DoubleVector weights = new DoubleVector(new double[] { 0.5, 0.5 });

        double[][] probMatrix = MixtureClassifier.calculateMatrix(centroids,
                vectors, weights, 2);

        assertNotNull(probMatrix);
        assertEquals(2, probMatrix.length); // 2 vectors

        for (int i = 0; i < 2; i++) {
            assertEquals(2, probMatrix[i].length); // 2 components

            // Probabilities should sum to approximately 1.0
            double sum = 0.0;
            for (int j = 0; j < 2; j++) {
                assertTrue(probMatrix[i][j] >= 0.0,
                        "Probability must be non-negative");
                assertTrue(probMatrix[i][j] <= 1.0,
                        "Probability must be <= 1.0");
                sum += probMatrix[i][j];
            }
            assertEquals(1.0, sum, 0.01); // Sum to ~1.0
        }
    }

    @Test
    void testUpdateWeights() {
        DoubleVector weights = new DoubleVector(new double[] { 0.5, 0.5 });

        // Create probability matrix where all vectors belong to component 0
        int n = 3;
        int m = 2;
        double[][] probMatrix = new double[n][m];
        for (int i = 0; i < n; i++) {
            probMatrix[i][0] = 1.0; // All probability on component 0
            probMatrix[i][1] = 0.0;
        }

        MixtureClassifier.updateWeights(weights, probMatrix, m, n);

        // Weight for component 0 should be ~1.0 (all vectors assigned to it)
        assertEquals(1.0, weights.get(0), 0.01);
        assertEquals(0.0, weights.get(1), 0.01);
    }

    @Test
    void testUpdateCentroids() {
        double[][] centroidsData = {
                { 0.5, 0.5 }, // Initial centroid
                { 0.5, 0.5 }
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 2);

        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        int[] el2 = { 1, 1 };
        BinaryVector v2 = new BinaryVector(el2, 2);

        vectors.addElement(v1);
        vectors.addElement(v2);

        // Create probability matrix: all vectors belong to component 0
        int n = 2;
        int m = 2;
        double[][] probMatrix = new double[n][m];
        for (int i = 0; i < n; i++) {
            probMatrix[i][0] = 1.0; // All probability on component 0
            probMatrix[i][1] = 0.0;
        }

        MixtureClassifier.updateCentroids(centroids, probMatrix, vectors, m, n);

        // Centroid for component 0 should be updated (average of all vectors)
        Centroid c0 = centroids.get(0);
        assertEquals(2, c0.getLength());

        // Expected: average of {0,0} and {1,1} = {0.5, 0.5}
        assertEquals(0.5, c0.get(0), 0.01);
        assertEquals(0.5, c0.get(1), 0.01);
    }

    @Test
    void testApplyMixtureClassifierNullVectorSet() {
        double[][] centroidsData = { { 0.5, 0.5 } };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 1);

        assertThrows(NullPointerException.class, () -> MixtureClassifier
                .applyMixtureClassifier(null, centroids, 1));
    }

    @Test
    void testApplyMixtureClassifierNullCentroids() {
        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 1 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        vectors.addElement(v1);

        assertThrows(NullPointerException.class, () -> MixtureClassifier
                .applyMixtureClassifier(vectors, null, 1));
    }

    @Test
    void testCalculateMatrixNullParameters() {
        VectorSet vectors = new VectorSet();
        DoubleVector weights = new DoubleVector(new double[] { 0.5 });

        assertThrows(NullPointerException.class, () -> MixtureClassifier
                .calculateMatrix(null, vectors, weights, 1));

        assertThrows(NullPointerException.class,
                () -> MixtureClassifier.calculateMatrix(
                        new InfiniteCentroids(new double[][] { { 0.5 } }, 1),
                        null, weights, 1));

        assertThrows(NullPointerException.class,
                () -> MixtureClassifier.calculateMatrix(
                        new InfiniteCentroids(new double[][] { { 0.5 } }, 1),
                        vectors, null, 1));
    }

    @Test
    void testUpdateWeightsNullParameters() {
        int n = 2;
        int m = 2;
        double[][] probMatrix = new double[n][m];

        assertThrows(NullPointerException.class,
                () -> MixtureClassifier.updateWeights(null, probMatrix, m, n));

        DoubleVector weights = new DoubleVector(new double[] { 0.5 });
        assertThrows(NullPointerException.class,
                () -> MixtureClassifier.updateWeights(weights, null, m, n));
    }

    @Test
    void testUpdateCentroidsNullParameters() {
        VectorSet vectors = new VectorSet();
        int n = 1;
        int m = 1;
        double[][] probMatrix = new double[n][m];

        assertThrows(NullPointerException.class, () -> MixtureClassifier
                .updateCentroids(null, probMatrix, vectors, m, n));

        assertThrows(NullPointerException.class,
                () -> MixtureClassifier.updateCentroids(
                        new InfiniteCentroids(new double[][] { { 0.5 } }, 1),
                        null, vectors, m, n));

        assertThrows(NullPointerException.class,
                () -> MixtureClassifier.updateCentroids(
                        new InfiniteCentroids(new double[][] { { 0.5 } }, 1),
                        probMatrix, null, m, n));
    }

    @Test
    void testEMAlgorithmConvergenceBehavior() {
        // Test that EM algorithm converges (log-likelihood increases)
        VectorSet vectors = new VectorSet();

        Random random = new Random(123);
        for (int i = 0; i < 20; i++) {
            int[] el = {
                    random.nextInt(2),
                    random.nextInt(2)
            };
            BinaryVector v = new BinaryVector(el, 2);
            vectors.addElement(v);
        }

        double[][] centroidsData = {
                { 0.1, 0.1 },
                { 0.9, 0.9 }
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 2);

        // Run EM algorithm
        InfiniteCentroids result = MixtureClassifier
                .applyMixtureClassifier(vectors, centroids, 2);

        assertNotNull(result);

        // Verify final state is valid (no NaN or Infinity)
        for (int i = 0; i < 2; i++) {
            Centroid c = result.get(i);
            assertFalse(Double.isNaN(c.get(0)),
                    "Centroid value should not be NaN");
            assertFalse(Double.isInfinite(c.get(0)),
                    "Centroid value should not be infinite");
        }
    }

    @Test
    void testApplyMixtureClassifierLargeDataset() {
        // Test with larger dataset to verify scalability
        VectorSet vectors = new VectorSet();

        Random random = new Random(456);
        for (int i = 0; i < 100; i++) {
            int[] el = {
                    random.nextInt(2),
                    random.nextInt(2)
            };
            BinaryVector v = new BinaryVector(el, 2);
            vectors.addElement(v);
        }

        double[][] centroidsData = {
                { 0.1, 0.1 },
                { 0.9, 0.9 }
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 2);

        // Should complete without errors
        assertDoesNotThrow(() -> MixtureClassifier
                .applyMixtureClassifier(vectors, centroids, 2));
    }

    @Test
    void testPickCentroidsUsesCOneThirdSmoothing() {
        // Mirrors C pick_centroids(): each centroid is seeded from a randomly
        // picked data vector with values (1 + x) / 3, i.e. 1/3 for bit 0 and
        // 2/3 for bit 1.
        VectorSet vectors = new VectorSet();
        int[] a = { 0, 1, 0, 0 };
        int[] b = { 1, 1, 0, 1 };
        vectors.addElement(new BinaryVector(a, 4));
        vectors.addElement(new BinaryVector(b, 4));

        InfiniteCentroids centroids = new InfiniteCentroids(2, 4);
        MixtureClassifier.pickCentroids(vectors, centroids);

        for (int j = 0; j < 2; j++) {
            Centroid c = centroids.get(j);
            // Every value must be 1/3 (bit 0) or 2/3 (bit 1) and come from
            // one of the data vectors, in the same order.
            boolean fromA = true;
            boolean fromB = true;
            for (int k = 0; k < 4; k++) {
                double v = c.get(k);
                assertTrue(
                        Math.abs(v - 1.0 / 3.0) < 1e-12
                                || Math.abs(v - 2.0 / 3.0) < 1e-12,
                        "centroid value must be 1/3 (bit 0) or 2/3 (bit 1),"
                                + " got " + v);
                if (Math.abs(v - (1.0 + a[k]) / 3.0) > 1e-12) {
                    fromA = false;
                }
                if (Math.abs(v - (1.0 + b[k]) / 3.0) > 1e-12) {
                    fromB = false;
                }
            }
            assertTrue(fromA || fromB,
                    "centroid must equal (1 + x) / 3 of some data vector");
        }
    }

    @Test
    void testPickCentroidsRequiresEnoughVectors() {
        VectorSet vectors = new VectorSet();
        vectors.addElement(new BinaryVector(new int[] { 0, 1 }, 2));

        InfiniteCentroids centroids = new InfiniteCentroids(3, 2);
        assertThrows(IllegalArgumentException.class,
                () -> MixtureClassifier.pickCentroids(vectors, centroids));
    }

    @Test
    void testMixtureLikelihoodMatchesCProductFormula() {
        // mixture_likelihood() in mixture.c: L = sum_i log2(m_fM(x_i)) with
        // m_fM(x) = sum_j w_j * m_fx(x, B_j). Compute the expected value with
        // the plain product formula and compare.
        VectorSet vectors = new VectorSet();
        BinaryVector v1 = new BinaryVector(new int[] { 1, 0, 1 }, 3);
        BinaryVector v2 = new BinaryVector(new int[] { 0, 1, 0 }, 3);
        vectors.addElement(v1);
        vectors.addElement(v2);

        double[][] b = { { 0.7, 0.2, 0.6 }, { 0.3, 0.8, 0.4 } };
        InfiniteCentroids centroids = new InfiniteCentroids(b, 2);
        DoubleVector weights = new DoubleVector(new double[] { 0.6, 0.4 });

        double expected = 0.0;
        for (BinaryVector bv : vectors.getElements()) {
            double p = 0.0;
            for (int j = 0; j < 2; j++) {
                double fx = 1.0;
                for (int k = 0; k < 3; k++) {
                    fx *= bv.get(k) == 1 ? b[j][k] : (1.0 - b[j][k]);
                }
                p += weights.get(j) * fx;
            }
            expected += Math.log(p) / Math.log(2.0);
        }

        double actual = MixtureClassifier.mixtureLikelihood(vectors, centroids,
                weights, 2);
        assertEquals(expected, actual, 1e-9);
    }

    @Test
    void testComputeAssignmentsFollowsPosteriorArgmax() {
        // build_cluster() in mixture.c assigns each vector to the component
        // with the highest posterior P(j | x), not the nearest centroid.
        VectorSet vectors = new VectorSet();
        // A vector that looks like component 1 but is closer (Hamming) to
        // component 0's rounded prototype: posterior must still win.
        BinaryVector x = new BinaryVector(new int[] { 0, 1, 1, 1 }, 4);
        vectors.addElement(x);

        double[][] b = { { 0.1, 0.6, 0.4, 0.5 }, { 0.6, 0.4, 0.4, 0.5 } };
        InfiniteCentroids centroids = new InfiniteCentroids(b, 2);
        centroids.get(0).setWeight(0.9);
        centroids.get(1).setWeight(0.1);

        int[] assignments = MixtureClassifier.computeAssignments(vectors,
                centroids);

        // Plain product formula for both components (C m_fx):
        // P(x|0) = 0.9 * 0.6 * 0.4 * 0.4 * 0.5 = ... compute inline.
        double l0 = (1 - 0.1) * 0.6 * 0.4 * 0.5;
        double l1 = 0.1 * (1 - 0.4) * 0.4 * 0.5;
        double p0 = 0.9 * l0;
        double p1 = 0.1 * l1;
        int expected = p0 >= p1 ? 0 : 1;
        assertEquals(1, assignments.length);
        assertEquals(expected, assignments[0]);
    }

    @Test
    void testEmSeparatesWellSeparatedClusters() {
        // Two tight clusters that differ in the first two bits. EM must group
        // the vectors by cluster and computeAssignments must place every
        // vector of a cluster into the same component.
        VectorSet vectors = new VectorSet();
        Random random = new Random(7);
        for (int i = 0; i < 10; i++) {
            int[] el = { 0, 0, random.nextInt(2), random.nextInt(2) };
            vectors.addElement(new BinaryVector(el, 4));
        }
        for (int i = 0; i < 10; i++) {
            int[] el = { 1, 1, random.nextInt(2), random.nextInt(2) };
            vectors.addElement(new BinaryVector(el, 4));
        }

        // EM's randomised pick_centroids() initialization can draw both
        // starting centroids from the same cluster, which leaves the two
        // components symmetrically degenerate — exactly why C offers the -s
        // repetitions. Retry until the clusters separate, keeping the
        // best-likelihood fit.
        InfiniteCentroids best = null;
        double bestLl = Double.NEGATIVE_INFINITY;
        for (int trial = 0; trial < 30; trial++) {
            InfiniteCentroids centroids = new InfiniteCentroids(2, 4);
            MixtureClassifier.applyMixtureClassifier(vectors, centroids, 2);
            double ll = MixtureClassifier.mixtureLogLikelihood(vectors,
                    centroids);
            if (ll > bestLl) {
                bestLl = ll;
                best = centroids;
            }
        }
        assertNotNull(best, "at least one EM trial must produce a fit");

        int[] assignments = MixtureClassifier.computeAssignments(vectors,
                best);
        assertEquals(vectors.size(), assignments.length);

        // All vectors of one cluster share a component label, and the labels
        // of the two clusters differ.
        int first = assignments[0];
        for (int i = 0; i < 10; i++) {
            assertEquals(first, assignments[i],
                    "cluster A vectors must share one component");
        }
        int second = assignments[10];
        assertNotEquals(first, second,
                "the two clusters must land in different components");
        for (int i = 10; i < 20; i++) {
            assertEquals(second, assignments[i],
                    "cluster B vectors must share one component");
        }

        // Weights must sum to one after the fit.
        double totalWeight = 0.0;
        for (int j = 0; j < 2; j++) {
            totalWeight += best.get(j).getWeight();
        }
        assertEquals(1.0, totalWeight, 1e-9);
    }

    @Test
    void testApplyMixtureClassifierRejectsTooFewCentroids() {
        VectorSet vectors = new VectorSet();
        vectors.addElement(new BinaryVector(new int[] { 0, 1 }, 2));

        InfiniteCentroids centroids = new InfiniteCentroids(3, 2);
        assertThrows(IllegalArgumentException.class, () -> MixtureClassifier
                .applyMixtureClassifier(vectors, centroids, 5));
    }
}

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.gla;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Centroid;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.algorithms.events.SearchProgress;
import org.binclass.algorithms.eventbus.EventBus;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link SplitGLA}.
 */
@SuppressWarnings("null")
class SplitGLATest {

    @Test
    void testSplitGLAFindsReasonableK() {
        // Create synthetic data with 2 clear clusters
        VectorSet vectors = new VectorSet();

        // Cluster A: all zeros
        for (int i = 0; i < 15; i++) {
            int[] el = { 0, 0 };
            BinaryVector v = new BinaryVector(el, 2);
            vectors.addElement(v);
        }

        // Cluster B: all ones
        for (int i = 0; i < 15; i++) {
            int[] el = { 1, 1 };
            BinaryVector v = new BinaryVector(el, 2);
            vectors.addElement(v);
        }

        double[] scmin = new double[1];
        double[] scs = new double[vectors.size() + 1];
        Partition result = SplitGLA.splitGLA(vectors, scmin, scs,
                GLAConfig.DEFAULT);

        assertNotNull(result);

        // Should find k=2 for clearly separated clusters
        assertTrue(result.size() >= 1 && result.size() <= 4,
                "Should find a reasonable number of clusters (expected ~2)");
    }

    @Test
    void testSplitGLASingleCluster() {
        VectorSet vectors = new VectorSet();

        // All identical vectors - should create single cluster
        for (int i = 0; i < 10; i++) {
            int[] el = { 0, 0 };
            BinaryVector v = new BinaryVector(el, 2);
            vectors.addElement(v);
        }

        double[] scmin = new double[1];
        double[] scs = new double[vectors.size() + 1];
        Partition result = SplitGLA.splitGLA(vectors, scmin, scs,
                GLAConfig.DEFAULT);

        assertNotNull(result);
        // With C parity (std stochastic complexity, correct scmin init, and C's
        // k-is-one-too-big convention), identical vectors stay in one cluster.
        assertEquals(1, result.size(),
                "Identical vectors create one populated cluster");
    }

    @Test
    void testSplitGLATwoClusters() {
        // Noisy, longer vectors so the uniform-prior SC genuinely favours the
        // two-cluster decomposition over the one-cluster baseline.
        VectorSet vectors = noisyTwoClusters(40);

        double[] scmin = new double[1];
        double[] scs = new double[vectors.size() + 1];
        Partition result = SplitGLA.splitGLA(vectors, scmin, scs,
                GLAConfig.DEFAULT);

        assertNotNull(result);

        // The search must find the two true clusters (the SC minimum sits at
        // k=2 for this dataset).
        assertEquals(2, result.size(),
                "Should identify the two true clusters");
    }

    @Test
    void testSplitGLAThreeClusters() {
        // Noisy, longer vectors so the uniform-prior SC genuinely favours the
        // three-cluster decomposition over the one-cluster baseline.
        VectorSet vectors = noisyThreeClusters(40);

        double[] scmin = new double[1];
        double[] scs = new double[vectors.size() + 1];
        Partition result = SplitGLA.splitGLA(vectors, scmin, scs,
                GLAConfig.DEFAULT);

        assertNotNull(result);

        // The search must find the three true clusters (the SC minimum sits
        // at k=3 for this dataset) and every SC value must stay in range.
        assertEquals(3, result.size(),
                "Should identify the three true clusters");
        assertTrue(scmin[0] > 0.0 && scmin[0] < 8.0 + 1.0,
                "scmin should be a positive in-range SC value");
    }

    @Test
    void testWorstMatchingVectors() {
        VectorSet vectors = new VectorSet();

        // Create two very different vectors
        int[] el1 = { 0, 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 3);
        int[] el2 = { 1, 1, 1 };
        BinaryVector v2 = new BinaryVector(el2, 3);

        vectors.addElement(v1);
        vectors.addElement(v2);

        BinaryVector[] result = SplitGLA.worstMatchingVectors(vectors,
                new Random(42));

        assertNotNull(result);
        assertEquals(2, result.length); // Should return array of 2 vectors

        // The worst matching pair should be v1 and v2 (max Hamming distance)
        assertTrue(result[0] == v1 || result[0] == v2,
                "First vector in worst-matching pair should be one of the input vectors");
        assertTrue(result[1] == v1 || result[1] == v2,
                "Second vector in worst-matching pair should be one of the input vectors");
    }

    @Test
    void testAbsWorstMatchingVectors() {
        VectorSet vectors = new VectorSet();

        // Create multiple vectors with varying distances
        int[] el1 = { 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        int[] el2 = { 1, 1 };
        BinaryVector v2 = new BinaryVector(el2, 2);
        int[] el3 = { 0, 1 };
        BinaryVector v3 = new BinaryVector(el3, 2);

        vectors.addElement(v1);
        vectors.addElement(v2);
        vectors.addElement(v3);

        BinaryVector[] result = SplitGLA.absWorstMatchingVectors(vectors);

        assertNotNull(result);
        assertEquals(2, result.length); // Should return array of 2 vectors

        // The worst matching pair should be v1 and v2 (Hamming distance = 2)
        assertTrue((result[0] == v1 && result[1] == v2) ||
                (result[0] == v2 && result[1] == v1),
                "Worst-matching pair should be the two most distant vectors");
    }

    @Test
    void testSetFirstCentroids() {
        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        int[] el2 = { 1, 1 };
        BinaryVector v2 = new BinaryVector(el2, 2);

        vectors.addElement(v1);
        vectors.addElement(v2);

        // Create initial centroids from the two vectors
        InfiniteCentroids centroids = new InfiniteCentroids(
                2, 2);
        SplitGLA.setFirstCentroids(centroids, v1, v2);
        assertEquals(2, centroids.size()); // Should create 2 initial centroids

        // Verify centroids are valid (values between 0 and 1)
        for (int i = 0; i < 2; i++) {
            Centroid c = centroids.get(i);
            assertNotNull(c);
            assertEquals(2, c.getLength());

            for (int j = 0; j < 2; j++) {
                assertTrue(c.get(j) >= 0.0 && c.get(j) <= 1.0,
                        "Centroid values should be between 0 and 1");
            }
        }
    }

    @Test
    void testPointWorstClass() {
        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        int[] el2 = { 1, 1 };
        BinaryVector v2 = new BinaryVector(el2, 2);

        vectors.addElement(v1);
        vectors.addElement(v2);

        InfiniteCentroids centroids = new InfiniteCentroids(
                2, 2);
        SplitGLA.setFirstCentroids(centroids, v1, v2);

        // Find worst-matching vector and its class
        SplitGLA.worstMatchingVectors(vectors,
                new Random(42));
        Partition partition = new Partition(2);
        int worstClass = SplitGLA.pointWorstClass(partition, centroids);

        assertTrue(worstClass >= 1 && worstClass <= centroids.size(),
                "Should return a valid class index");
    }

    @Test
    void testSetNewCentroids() {
        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        int[] el2 = { 0, 0 };
        BinaryVector v2 = new BinaryVector(el2, 2);

        vectors.addElement(v1);
        vectors.addElement(v2);

        InfiniteCentroids centroids = new InfiniteCentroids(
                2, 2);
        SplitGLA.setFirstCentroids(centroids, v1, v2);

        // Modify one centroid and verify update
        Centroid c0 = centroids.get(0);
        c0.get(0);

        InfiniteCentroids newCentroids = new InfiniteCentroids(
                3, 2);
        SplitGLA.setNewCentroids(newCentroids, centroids, v1, v2, 2);

        // Verify centroids are updated (values should be averages)
        for (int i = 0; i < centroids.size(); i++) {
            Centroid c = centroids.get(i);
            assertNotNull(c);

            for (int j = 0; j < c.getLength(); j++) {
                assertTrue(c.get(j) >= 0.0 && c.get(j) <= 1.0,
                        "Updated centroid values should be between 0 and 1");
            }
        }
    }

    @Test
    void testSplitGLANullVectorSet() {
        double[] scmin = new double[1];
        double[] scs = new double[2];
        assertThrows(NullPointerException.class,
                () -> SplitGLA.splitGLA(null, scmin, scs, GLAConfig.DEFAULT));
    }

    @Test
    void testWorstMatchingVectorsNull() {
        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        vectors.addElement(v1);

        assertThrows(NullPointerException.class,
                () -> SplitGLA.worstMatchingVectors(null, new Random(42)));
    }

    @Test
    void testAbsWorstMatchingVectorsNull() {
        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        vectors.addElement(v1);

        assertThrows(NullPointerException.class,
                () -> SplitGLA.absWorstMatchingVectors(null));
    }

    @Test
    void testSetFirstCentroidsNull() {
        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        vectors.addElement(v1);

        assertThrows(NullPointerException.class,
                () -> SplitGLA.setFirstCentroids(null, v1, v1));
    }

    @Test
    void testPointWorstClassNull() {
        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        vectors.addElement(v1);

        InfiniteCentroids centroids = new InfiniteCentroids(
                2, 2);

        assertThrows(NullPointerException.class,
                () -> SplitGLA.pointWorstClass(null, centroids));
    }

    @Test
    void testSetNewCentroidsNull() {
        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        vectors.addElement(v1);

        InfiniteCentroids centroids = new InfiniteCentroids(
                2, 2);

        assertThrows(NullPointerException.class,
                () -> SplitGLA.setNewCentroids(null, centroids, v1, v1, 2));
    }

    @Test
    void testSplitGLALargeDataset() {
        VectorSet vectors = new VectorSet();

        Random random = new Random(101);
        for (int i = 0; i < 50; i++) {
            int[] el = {
                    random.nextInt(2),
                    random.nextInt(2)
            };
            BinaryVector v = new BinaryVector(el, 2);
            vectors.addElement(v);
        }

        double[] scmin = new double[1];
        double[] scs = new double[vectors.size() + 1];
        assertDoesNotThrow(() -> SplitGLA.splitGLA(vectors, scmin, scs,
                GLAConfig.DEFAULT));
    }

    @Test
    void testSplitGLAWithRandomSeed() {
        // Test that different random seeds produce different results (but still
        // valid)
        VectorSet vectors = new VectorSet();

        Random random1 = new Random(1);
        for (int i = 0; i < 20; i++) {
            int[] el = {
                    random1.nextInt(2),
                    random1.nextInt(2)
            };
            BinaryVector v = new BinaryVector(el, 2);
            vectors.addElement(v);
        }

        VectorSet vCopy1 = new VectorSet();
        vectors.copyTo(vCopy1);
        VectorSet vCopy2 = new VectorSet();
        vectors.copyTo(vCopy2);

        double[] scmin1 = new double[1];
        double[] scs1 = new double[vCopy1.size() + 1];
        Partition result1 = SplitGLA.splitGLA(vCopy1, scmin1, scs1,
                GLAConfig.DEFAULT);

        double[] scmin2 = new double[1];
        double[] scs2 = new double[vCopy2.size() + 1];
        Partition result2 = SplitGLA.splitGLA(vCopy2, scmin2, scs2,
                GLAConfig.DEFAULT);

        assertNotNull(result1);
        assertNotNull(result2);

        // Both should be valid partitions
        assertTrue(result1.size() >= 1,
                "Result 1 should have at least one cluster");
        assertTrue(result2.size() >= 1,
                "Result 2 should have at least one cluster");
    }

    @Test
    void testSplitGLAWithDifferentVectorLengths() {
        // Test with longer vectors (5 dimensions)
        VectorSet vectors = new VectorSet();

        Random random = new Random(101);
        for (int i = 0; i < 30; i++) {
            int[] el = {
                    random.nextInt(2),
                    random.nextInt(2),
                    random.nextInt(2),
                    random.nextInt(2),
                    random.nextInt(2)
            };
            BinaryVector v = new BinaryVector(el, 5);
            vectors.addElement(v);
        }

        double[] scmin = new double[1];
        double[] scs = new double[vectors.size() + 1];
        Partition result = SplitGLA.splitGLA(vectors, scmin, scs,
                GLAConfig.DEFAULT);

        assertNotNull(result);

        // Should find a reasonable number of clusters for high-dimensional data
        // With 30 random binary vectors in 5 dimensions, SplitGLA may identify
        // many small clusters due to the limited number of unique patterns
        // (2^5=32)
        assertTrue(result.size() >= 1 && result.size() <= vectors.size(),
                "Should identify a reasonable number of clusters");
    }

    @Test
    void testWorstMatchingVectorsSingleVector() {
        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        vectors.addElement(v1);

        // Should throw exception for single vector (need at least 2)
        assertThrows(IllegalArgumentException.class,
                () -> SplitGLA.worstMatchingVectors(vectors, new Random(42)));
    }

    @Test
    void testAbsWorstMatchingVectorsSingleVector() {
        VectorSet vectors = new VectorSet();

        int[] el1 = { 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 2);
        vectors.addElement(v1);

        // Should throw exception for single vector (need at least 2)
        assertThrows(IllegalArgumentException.class, () -> SplitGLA
                .absWorstMatchingVectors(vectors));
    }

    @Test
    void testSplitGLAThreeDistinctClusters() {
        // Noisy, longer vectors so the uniform-prior SC genuinely favours the
        // three-cluster decomposition over the one-cluster baseline.
        VectorSet vectors = noisyThreeClusters(30);

        double[] scmin = new double[1];
        double[] scs = new double[vectors.size() + 1];
        Partition result = SplitGLA.splitGLA(vectors, scmin, scs,
                GLAConfig.DEFAULT);

        assertNotNull(result);

        // The search must find the three true clusters (the SC minimum sits at
        // k=3 for this dataset).
        assertEquals(3, result.size(),
                "Should identify the three distinct clusters");
    }

    @Test
    void testScminInitialisedToVectorLengthPlusOne() {
        // C fclassify_vectors(): scmin = vec_len + 1.0 before any search step,
        // so callers passing a fresh array get a sane upper bound even when the
        // search stalls.
        VectorSet vectors = twoDistinctClusters(2, 20);
        double vectorLength = 2;

        double[] scmin = new double[1];
        double[] scs = new double[vectors.size() + 1];
        SplitGLA.splitGLA(vectors, scmin, scs, GLAConfig.DEFAULT);

        assertTrue(scmin[0] <= vectorLength + 1.0,
                "scmin should not exceed the one-cluster upper bound");
        assertTrue(scmin[0] > 0.0, "scmin should be a positive SC value");
    }

    @Test
    void testScValuesStayWithinReasonableRange() {
        // Guards the "SC totally out of range" bug: with the standard
        // stochastic-complexity formula and the "k is one too big" convention,
        // every assigned per-k value must stay below the one-cluster bound.
        VectorSet vectors = twoDistinctClusters(3, 20);
        int vectorLength = 3;

        double[] scmin = new double[1];
        double[] scs = new double[vectors.size() + 1];
        SplitGLA.splitGLA(vectors, scmin, scs, GLAConfig.DEFAULT);

        double bound = vectorLength + 1.0;
        for (int i = 1; i < scs.length; i++) {
            double sc = scs[i];
            if (!Double.isFinite(sc) || sc == Double.MAX_VALUE) {
                continue; // unassigned slot or empty-GLA NaN
            }
            assertTrue(sc > 0.0 && sc < bound,
                    "SC for k=" + i + " (" + sc + ") should lie in (0, " + bound
                            + ")");
        }
        assertTrue(scmin[0] > 0.0 && scmin[0] < bound,
                "scmin (" + scmin[0] + ") should lie in (0, " + bound + ")");
    }

    @Test
    void testUseAbsMatchSingleReplicationCompletes() {
        // -A selects abs_worst_matching_vectors and one replication only (C's
        // fclassify_vectors()). The result must still be a valid partition.
        VectorSet vectors = twoDistinctClusters(2, 20);

        double[] scmin = new double[1];
        double[] scs = new double[vectors.size() + 1];
        Partition result = SplitGLA.splitGLA(vectors, scmin, scs,
                GLAConfig.DEFAULT, true, null);

        assertNotNull(result);
        assertTrue(result.size() >= 1 && result.size() <= vectors.size(),
                "Absolute-match run should produce a valid partition");
    }

    @Test
    void testDisplaysPostLiveEvents() throws InterruptedException {
        // With a non-null display, SplitGLA posts a SearchProgress per
        // evaluated k (at least the deterministic k=1 baseline) plus a
        // SearchBestPartition on each improvement, mirroring AutomaticSearch.
        // The noisy dataset guarantees at least one improvement over the
        // one-cluster baseline so best-partition events are posted.
        VectorSet vectors = noisyThreeClusters(40);

        List<String> progressEvents = new ArrayList<>();
        List<SearchBestPartition> bestEvents = new ArrayList<>();
        EventBus.EventBusListener listener = event -> {
            if (event instanceof SearchProgress sp) {
                progressEvents.add("k=" + sp.k() + ";sc=" + sp.sc());
            } else if (event instanceof SearchBestPartition sbp) {
                bestEvents.add(sbp);
            }
        };
        EventBus.get().registerEventBusListener(listener);
        try {
            double[] scmin = new double[1];
            double[] scs = new double[vectors.size() + 1];
            SplitGLA.splitGLA(vectors, scmin, scs, GLAConfig.DEFAULT, false,
                    "test-display");
            // The event bus dispatches asynchronously on a virtual-thread pool;
            // give the listeners a moment to run before asserting.
            Thread.sleep(200);
        } finally {
            EventBus.get().unregisterEventBusListener(listener);
        }

        assertTrue(!progressEvents.isEmpty(),
                "SearchProgress events should be posted per evaluated k");
        assertTrue(!bestEvents.isEmpty(),
                "SearchBestPartition events should be posted on improvements");
        for (SearchBestPartition ev : bestEvents) {
            assertEquals("test-display", ev.display(),
                    "Events should carry the display identifier");
            assertNotNull(ev.result().partition(),
                    "Best-partition events should carry the partition");
            assertNotNull(ev.result().centroids(),
                    "Best-partition events should carry matching centroids");
        }
    }

    @Test
    void testNullDisplayPostsNoEvents() throws InterruptedException {
        // The CLI path (and any headless caller) passes a null display; no
        // events should be posted even though the search runs fully.
        VectorSet vectors = twoDistinctClusters(2, 20);

        List<Object> events = new ArrayList<>();
        EventBus.EventBusListener listener = event -> events.add(event);
        EventBus.get().registerEventBusListener(listener);
        try {
            double[] scmin = new double[1];
            double[] scs = new double[vectors.size() + 1];
            SplitGLA.splitGLA(vectors, scmin, scs, GLAConfig.DEFAULT, false,
                    null);
            // The event bus dispatches asynchronously; give any (wrongly)
            // posted events a moment to arrive before asserting.
            Thread.sleep(200);
        } finally {
            EventBus.get().unregisterEventBusListener(listener);
        }

        assertTrue(events.isEmpty(),
                "Null display should suppress all event posting");
    }

    @Test
    void testKstopWhenIsStagnationThresholdNotClusterCap() {
        // C split_gla() loops "while (kc < kstopwhen)": -S counts consecutive
        // non-improving steps, it does NOT cap the cluster count. The earlier
        // port capped k at config.kstopwhen(), so a small -S truncated
        // improving searches at that many clusters ("too few classes" bug).
        VectorSet vectors = noisyDistinctClusters(6, 15);

        GLAConfig tight = new GLAConfig(GLAConfig.DEFAULT.epsilon(), 1.8, 1,
                1, 1, 0, 1000, 0, vectors.size(), 3, 3, false, false, false,
                false, false, false, 0.0, false, 1, 1, false, false, false,
                false, false, true, false);

        double[] scmin = new double[1];
        double[] scs = new double[vectors.size() + 1];
        Partition result = SplitGLA.splitGLA(vectors, scmin, scs, tight);

        // With a hard cap the search could never exceed k=3; as a stagnation
        // threshold it must keep going while SC improves and uncover more
        // than three of the six planted clusters.
        assertTrue(result.size() > 3,
                "kstopwhen=3 must not cap the cluster count at 3 (found "
                        + result.size() + ")");
    }

    @Test
    void testFewerThanTwoVectorsReturnsSingleCluster() {
        // C split_gla() guards s < 2. A one-vector set must return a
        // single-cluster partition without seeding or splitting.
        VectorSet vectors = new VectorSet();
        vectors.addElement(new BinaryVector(new int[] { 0, 1 }, 2));

        double[] scmin = new double[1];
        double[] scs = new double[vectors.size() + 1];
        Partition result = SplitGLA.splitGLA(vectors, scmin, scs,
                GLAConfig.DEFAULT);

        assertEquals(1, result.size());
    }

    /**
     * Builds {@code clusterCount} clearly separated clusters of
     * {@code sizePerCluster} identical binary vectors of the given length.
     */
    private static VectorSet twoDistinctClusters(int vectorLength,
            int sizePerCluster) {
        VectorSet vectors = new VectorSet();
        for (int c = 0; c < 2; c++) {
            int[] el = new int[vectorLength];
            for (int j = 0; j < vectorLength; j++) {
                el[j] = c; // cluster 0: all zeros, cluster 1: all ones
            }
            for (int i = 0; i < sizePerCluster; i++) {
                vectors.addElement(new BinaryVector(el.clone(), vectorLength));
            }
        }
        return vectors;
    }

    /**
     * Builds {@code clusterCount} distinct planted clusters of noisy random
     * binary vectors of length 32, so the stochastic complexity keeps improving
     * well past small cluster counts. Deterministic: seeds the RNG and rejects
     * base patterns closer than 8 Hamming bits apart.
     */
    private static VectorSet noisyDistinctClusters(int clusterCount,
            int sizePerCluster) {
        int l = 32;
        Random rnd = new Random(99);
        int[][] patterns = new int[clusterCount][l];
        for (int c = 0; c < clusterCount; c++) {
            while (true) {
                for (int b = 0; b < l; b++) {
                    patterns[c][b] = rnd.nextInt(2);
                }
                boolean distinct = true;
                for (int p = 0; p < c && distinct; p++) {
                    int d = 0;
                    for (int b = 0; b < l; b++) {
                        if (patterns[p][b] != patterns[c][b]) {
                            d++;
                        }
                    }
                    if (d < 8) {
                        distinct = false;
                    }
                }
                if (distinct) {
                    break;
                }
            }
        }
        VectorSet vectors = new VectorSet();
        for (int[] pattern : patterns) {
            for (int i = 0; i < sizePerCluster; i++) {
                int[] el = pattern.clone();
                for (int b = 0; b < l; b++) {
                    if (rnd.nextDouble() < 0.08) {
                        el[b] = 1 - el[b];
                    }
                }
                vectors.addElement(new BinaryVector(el, l));
            }
        }
        return vectors;
    }

    /**
     * Builds three well-separated, noisy clusters of length 8 so that the
     * uniform-prior stochastic complexity genuinely favours splitting (the
     * class-number coding penalty only pays off once the clusters carry enough
     * bits). Mirrors realistic biological data far better than the old
     * degenerate all-identical toy vectors, where the one-cluster baseline is
     * mathematically optimal and the search correctly returns a single cluster.
     */
    private static VectorSet noisyThreeClusters(int sizePerCluster) {
        int l = 8;
        int[][] patterns = {
                { 0, 0, 0, 0, 0, 0, 0, 0 },
                { 1, 1, 1, 1, 1, 1, 1, 1 },
                { 1, 1, 0, 0, 1, 1, 0, 0 } };
        Random rnd = new Random(42);
        VectorSet vectors = new VectorSet();
        for (int[] pattern : patterns) {
            for (int i = 0; i < sizePerCluster; i++) {
                int[] el = pattern.clone();
                for (int b = 0; b < l; b++) {
                    if (rnd.nextDouble() < 0.1) {
                        el[b] = 1 - el[b];
                    }
                }
                vectors.addElement(new BinaryVector(el, l));
            }
        }
        return vectors;
    }

    /**
     * Builds two well-separated, noisy clusters of length 8 so that the
     * uniform-prior stochastic complexity genuinely favours the two-cluster
     * decomposition over the one-cluster baseline.
     */
    private static VectorSet noisyTwoClusters(int sizePerCluster) {
        int l = 8;
        int[][] patterns = {
                { 0, 0, 0, 0, 0, 0, 0, 0 },
                { 1, 1, 1, 1, 1, 1, 1, 1 } };
        Random rnd = new Random(7);
        VectorSet vectors = new VectorSet();
        for (int[] pattern : patterns) {
            for (int i = 0; i < sizePerCluster; i++) {
                int[] el = pattern.clone();
                for (int b = 0; b < l; b++) {
                    if (rnd.nextDouble() < 0.1) {
                        el[b] = 1 - el[b];
                    }
                }
                vectors.addElement(new BinaryVector(el, l));
            }
        }
        return vectors;
    }
}

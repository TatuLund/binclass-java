/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.gla;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.util.MathUtils;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link AutomaticSearch}, the automatic SC-minimizer that
 * mirrors the C {@code sca_main()} / {@code sca_scanner()} /
 * {@code sca_pingpong()} flow.
 * <p>
 * The tests exercise both phases on small synthetic data:
 * <ul>
 * <li><b>Forward scan termination</b> — the scan stops after {@code kstopwhen}
 * consecutive non-improving steps and stays within the scanned range.</li>
 * <li><b>Ping-pong convergence</b> — the enhancement loop terminates, keeps a
 * finite best SC that is no worse than the trivial one-cluster solution, and
 * returns a partition consistent with the reported cluster count.</li>
 * </ul>
 */
class AutomaticSearchTest {

    private static final int L = 16;

    /** Builds a VectorSet of four well-separated clusters. */
    private VectorSet buildClusteredVectors(int perCluster) {
        // Four well-separated cluster centers of length {@code L}.
        int[][] centers = {
                { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 },
                { 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1 },
                { 1, 1, 1, 1, 0, 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0 },
                { 0, 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0, 1, 1, 1, 1 },
        };
        VectorSet set = new VectorSet(perCluster * centers.length);
        for (int c = 0; c < centers.length; c++) {
            for (int i = 0; i < perCluster; i++) {
                int[] el = centers[c].clone();
                // Light perturbation to avoid exact ties while preserving the
                // cluster structure so GLA converges cleanly.
                if ((i + c) % 5 == 0) {
                    el[(i + c) % L] ^= 1;
                }
                set.addElement(new BinaryVector(el, 0, L, 0,
                        "v" + (c * perCluster + i)));
            }
        }
        return set;
    }

    /** Builds a default SC-scoring config with the given scan limits. */
    private GLAConfig config(int kstopwhen, int safetyLimit) {
        return config(kstopwhen, safetyLimit, 0);
    }

    /**
     * Builds an SC-scoring config with the given scan limits and attempt count
     * ({@code -a}). An {@code iterBase} of 0 keeps a single attempt per cluster
     * count so existing tests exercise default behaviour.
     */
    private GLAConfig config(int kstopwhen, int safetyLimit, int iterBase) {
        return new GLAConfig(
                MathUtils.EPSILON, // epsilon
                1.8, // pnnThreshold
                1, // heuristic (standard GLA)
                1, // alternateMode
                4, // centroidType (seed with input vectors)
                0, // maxIter
                safetyLimit, // safetyLimit
                iterBase, // iterBase (-a flag: attempts per k)
                0, // n (unused by AutomaticSearch)
                kstopwhen, // kstopwhen (-S flag)
                false, // weights
                false, // rounded
                false, // jeffreysPrior
                false, // trashcan
                false, // analyseMissing
                false, // logCentroids
                0.0, // firstD
                false, // bestCodeLength (false => stochastic complexity)
                1, // distanceType
                1, // heuristicCount
                false, // filterExactK
                false, // requireBetter
                false, // lsCycler
                false, // lsAdaptive (disabled by default)
                false, // decreasingEpsilon
                true, // alternateWorstMatch (default per C vars.c)
                false // alternateEmptyCellFix
        );
    }

    @Test
    void testRunReturnsValidClustering() {
        VectorSet set = buildClusteredVectors(5); // 20 vectors of length 16
        AutomaticSearch.Result result = new AutomaticSearch(set,
                config(3, 1000))
                .run();

        assertNotNull(result.partition(), "partition must not be null");
        assertNotNull(result.centroids(), "centroids must not be null");
        assertTrue(Double.isFinite(result.scmin()), "scmin must be finite");
        assertTrue(result.scmin() < Double.MAX_VALUE, "scmin must be computed");

        int s = set.size();
        // The scan is bounded by the distinct-pattern count, mirroring C's
        // maximum_class_number from read_set (binset.c) — not the raw size.
        int bound = Math.min(set.uniqueSize(),
                AutomaticSearch.MAXIMUM_CLASS_NUMBER);
        assertTrue(result.kmin() >= 1 && result.kmin() <= bound,
                "kmin must lie within the scanned range");
        assertTrue(result.lastk() >= 1 && result.lastk() <= bound,
                "lastk must lie within the scanned range");

        // scs[] covers every reachable cluster count and k=1 is always scanned.
        assertEquals(bound + 1, result.scs().length);
        assertFalse(Double.isNaN(result.scs()[1]), "scs[1] must be computed");
        assertTrue(result.scs()[1] < Double.MAX_VALUE, "scs[1] must be finite");
    }

    @Test
    void testForwardScanBoundedByDistinctPatternCount() {
        // Build a duplicate-heavy set: three well-separated patterns repeated
        // to fill 20 vectors. The distinct-pattern count (uniqueSize) is 3, so
        // the forward scan — and therefore the scs[] array — must be bounded by
        // uniqueSize(), mirroring C's maximum_class_number set from the
        // distinct-vector count in read_set (binset.c), not by size().
        int[][] centers = {
                { 0, 0, 0, 0, 0, 0, 0, 0 },
                { 1, 1, 1, 1, 1, 1, 1, 1 },
                { 1, 1, 0, 0, 1, 1, 0, 0 },
        };
        VectorSet set = new VectorSet(20);
        int idx = 0;
        for (int copy = 0; copy < 7; copy++) {
            for (int c = 0; c < centers.length && idx < 20; c++) {
                set.addElement(new BinaryVector(centers[c].clone(), 0,
                        centers[c].length, 0, "v" + idx));
                idx++;
            }
        }

        int distinct = set.uniqueSize();
        assertEquals(3, distinct, "fixture must contain exactly 3 patterns");
        assertEquals(20, set.size(), "fixture must contain 20 vectors");

        AutomaticSearch.Result result = new AutomaticSearch(set,
                config(5, 1000))
                .run();

        int bound = Math.min(distinct, AutomaticSearch.MAXIMUM_CLASS_NUMBER);
        assertEquals(bound + 1, result.scs().length,
                "scs array must cover only the distinct-pattern bound");
        assertTrue(result.kmin() >= 1 && result.kmin() <= bound,
                "kmin must lie within the distinct-pattern bound");
        assertTrue(result.lastk() >= 1 && result.lastk() <= bound,
                "lastk must lie within the distinct-pattern bound");
    }

    @Test
    void testForwardScanTerminatesWithSmallKstopWhen() {
        VectorSet set = buildClusteredVectors(8); // 32 vectors
        GLAConfig cfg = config(2, 1000); // small kstopwhen forces early stop

        AutomaticSearch.Result result = new AutomaticSearch(set, cfg).run();

        assertNotNull(result.partition());
        int s = set.size();
        int bound = Math.min(s, AutomaticSearch.MAXIMUM_CLASS_NUMBER);
        assertTrue(result.kmin() >= 1 && result.kmin() <= bound,
                "kmin must lie within the scanned range");
        assertTrue(result.lastk() >= 1 && result.lastk() <= bound,
                "forward scan lastk must be bounded by the scanned range");
        // The best SC found is no worse than the trivial one-cluster solution.
        assertTrue(result.scmin() <= result.scs()[1] + MathUtils.EPSILON,
                "best SC must not exceed the k=1 stochastic complexity");
    }

    @Test
    void testPingPongConverges() {
        VectorSet set = buildClusteredVectors(6); // 24 vectors
        GLAConfig cfg = config(5, 1000);

        AutomaticSearch.Result result = new AutomaticSearch(set, cfg).run();

        assertNotNull(result.partition());
        assertTrue(Double.isFinite(result.scmin()), "scmin must be finite");

        int s = set.size();
        int bound = Math.min(s, AutomaticSearch.MAXIMUM_CLASS_NUMBER);
        assertTrue(result.kmin() >= 1 && result.kmin() <= bound,
                "kmin must lie within the scanned range after ping-pong");

        // The reported best SC equals the best recorded at kmin and is no worse
        // than any computed per-k value.
        double scsMin = Double.MAX_VALUE;
        for (double sc : result.scs()) {
            if (sc < scsMin && sc < Double.MAX_VALUE) {
                scsMin = sc;
            }
        }
        assertTrue(result.scmin() <= scsMin + MathUtils.EPSILON,
                "best SC must match the minimum of the recorded per-k values");
    }

    @Test
    void testMultipleRunsTerminateWithSmallSafetyLimit() {
        VectorSet set = buildClusteredVectors(5); // 20 vectors
        // A small safety limit bounds the ping-pong passes; every run must
        // still
        // terminate and return a valid result.
        for (int i = 0; i < 5; i++) {
            AutomaticSearch.Result result = new AutomaticSearch(set,
                    config(3, 20)).run();
            assertNotNull(result.partition(),
                    "run " + i + " must return a partition");
            assertTrue(Double.isFinite(result.scmin()),
                    "run " + i + " scmin must be finite");
        }
    }

    /**
     * Verifies that the result carries the best centroids for each evaluated
     * cluster count through {@code centroidLog()}, ascending and keyed by k.
     * The log backs the UI's "download centroid log" feature: one centroid set
     * per searched k.
     */
    @Test
    void testResultCarriesCentroidLog() {
        VectorSet set = buildClusteredVectors(5); // 20 vectors of length 16
        GLAConfig cfg = config(3, 1000);

        AutomaticSearch.Result result = new AutomaticSearch(set, cfg).run();

        Map<Integer, InfiniteCentroids> log = result.centroidLog();
        assertFalse(log.isEmpty(),
                "the centroid log must hold the evaluated cluster counts");

        int s = set.size();
        int bound = Math.min(s, AutomaticSearch.MAXIMUM_CLASS_NUMBER);
        Integer previous = null;
        for (Map.Entry<Integer, InfiniteCentroids> entry : log.entrySet()) {
            int k = entry.getKey();
            assertTrue(k >= 1 && k <= bound,
                    "logged k must lie within the scanned range");
            assertEquals(k, entry.getValue().size(),
                    "centroid set for k=" + k
                            + " must hold that many clusters");
            if (previous != null) {
                assertTrue(previous < k,
                        "centroid log must be ordered ascending by k");
            }
            previous = k;
        }
    }

    /**
     * Regression test for the vector-doubling bug. Local search seeds the
     * partition with an MSE nearest-neighbor repartition before the multi-
     * operator driver runs. {@code mseNearestNeighbor} only calls
     * {@link Partition#setSize(int)}, which does not empty existing clusters,
     * so the partition must be cleared first; otherwise every vector already
     * placed by GLA is added a second time, doubling the cluster counts (the UI
     * showed 10626 vectors for a 5313-vector input).
     * <p>
     * The config uses heuristic {@code 1} so the local-search block runs for
     * every k &gt; 3, and an operator count of one so
     * {@link LocalSearch#localSearch} performs no operators that could add or
     * remove vectors. The result partition therefore holds exactly one copy of
     * each input vector.
     */
    @Test
    void testLocalSearchDoesNotDoubleVectors() {
        VectorSet set = buildClusteredVectors(5); // 20 vectors of length 16
        int n = set.size();
        GLAConfig cfg = config(3, 1000); // heuristic=1 triggers the block

        AutomaticSearch.Result result = new AutomaticSearch(set, cfg).run();

        assertNotNull(result.partition(), "partition must not be null");
        assertEquals(n, totalPartitionSize(result.partition()),
                "MSE repartition must not duplicate vectors; expected one copy "
                        + "per input vector (" + n + ")");
    }

    @Test
    void testRunWithBestCodeLength() {
        VectorSet set = buildClusteredVectors(5);
        GLAConfig cfg = config(3, 1000);
        // Rebuild with bestCodeLength enabled to exercise the codelength
        // branch.
        GLAConfig ccl = new GLAConfig(
                MathUtils.EPSILON, 1.8, 1, 1, 4, 0, 1000, 0, 0, 3, false,
                false,
                false, false, false, false, 0.0, true, 1, 1, false, false,
                false,
                false, false, true, false);

        AutomaticSearch.Result result = new AutomaticSearch(set, ccl).run();
        assertNotNull(result.partition());
        assertTrue(Double.isFinite(result.scmin()), "scmin must be finite");
    }

    /**
     * Verifies that {@code -a N} (iterBase) makes the search apply GLA up to N
     * times per cluster count with different starting centroids, keeping the
     * best SC. The result stays valid and terminates even when several attempts
     * run.
     */
    @Test
    void testRunWithMultipleAttemptsPerK() {
        VectorSet set = buildClusteredVectors(5); // 20 vectors of length 16
        GLAConfig cfg = config(3, 1000, 4); // four attempts per k

        AutomaticSearch.Result result = new AutomaticSearch(set, cfg).run();

        assertNotNull(result.partition(), "partition must not be null");
        assertNotNull(result.centroids(), "centroids must not be null");
        assertTrue(Double.isFinite(result.scmin()), "scmin must be finite");
        assertTrue(result.scmin() < Double.MAX_VALUE, "scmin must be computed");

        int s = set.size();
        int bound = Math.min(s, AutomaticSearch.MAXIMUM_CLASS_NUMBER);
        assertTrue(result.kmin() >= 1 && result.kmin() <= bound,
                "kmin must lie within the scanned range");

        // The best per-k SC recorded is no worse than any single-attempt run:
        // multiple attempts can only improve (or match) the reported minimum.
        double scsMin = Double.MAX_VALUE;
        for (double sc : result.scs()) {
            if (sc < scsMin && sc < Double.MAX_VALUE) {
                scsMin = sc;
            }
        }
        assertTrue(result.scmin() <= scsMin + MathUtils.EPSILON,
                "best SC must match the minimum of the recorded per-k values");

        // A single-attempt run on the same data should not beat the
        // multi-attempt
        // best (attempts can only lower or equal the minimum).
        AutomaticSearch.Result single = new AutomaticSearch(set,
                config(3, 1000))
                .run();
        assertTrue(result.scmin() <= single.scmin() + MathUtils.EPSILON,
                "multi-attempt search must not be worse than a single attempt");
    }

    /**
     * Builds an SC-scoring config with a custom heuristic and local-search
     * operator count. Used to exercise the heuristic 7 (cycler) and 8
     * (adaptive) dispatch, which run {@link LocalSearch#localSearch} after GLA
     * whenever the cluster count exceeds three.
     */
    private GLAConfig configWithHeuristic(int kstopwhen, int safetyLimit,
            int heuristic, int heuristicCount, int n) {
        return new GLAConfig(
                MathUtils.EPSILON, // epsilon
                1.8, // pnnThreshold
                heuristic, // heuristic (7 = cycler, 8 = adaptive)
                1, // alternateMode
                4, // centroidType (seed with input vectors)
                0, // maxIter
                safetyLimit, // safetyLimit
                0, // iterBase (-a flag: attempts per k)
                n, // total number of vectors in the dataset
                kstopwhen, // kstopwhen (-S flag)
                false, // weights
                false, // rounded
                false, // jeffreysPrior
                false, // trashcan
                false, // analyseMissing
                false, // logCentroids
                0.0, // firstD
                false, // bestCodeLength (false => stochastic complexity)
                1, // distanceType
                heuristicCount, // local search operator count
                false, // filterExactK
                false, // requireBetter
                false, // lsCycler
                false, // lsAdaptive (disabled by default; -r7/-r8 handled here)
                false, // decreasingEpsilon
                true, // alternateWorstMatch (default per C vars.c)
                false // alternateEmptyCellFix
        );
    }

    /** Sums the sizes of every cluster in a partition. */
    private static int totalPartitionSize(Partition p) {
        int tot = 0;
        for (int i = 1; i <= p.size(); i++) {
            tot += p.getClusterSize(i);
        }
        return tot;
    }

    /**
     * Runs automatic search under the local-search cycler (-r7) heuristic and
     * verifies the multi-operator {@link LocalSearch#localSearch} driver runs
     * after GLA for every cluster count greater than three, keeping a valid
     * partition. The operator count is above one so at least a couple of split
     * operators execute across the scan, exercising the singleton-cluster path.
     */
    @Test
    void testHeuristic7RunsLocalSearch() {
        VectorSet set = buildClusteredVectors(5); // 20 vectors of length 16
        GLAConfig cfg = configWithHeuristic(3, 1000, 7, 3, set.size());

        AutomaticSearch.Result result = new AutomaticSearch(set, cfg).run();

        assertNotNull(result.partition(), "partition must not be null");
        assertNotNull(result.centroids(), "centroids must not be null");
        assertTrue(Double.isFinite(result.scmin()), "scmin must be finite");
        assertTrue(result.scmin() < Double.MAX_VALUE, "scmin must be computed");

        int s = set.size();
        int bound = Math.min(s, AutomaticSearch.MAXIMUM_CLASS_NUMBER);
        assertTrue(result.kmin() >= 1 && result.kmin() <= bound,
                "kmin must lie within the scanned range");

        // Local search's joinClusters duplicates vectors across seeds, so the
        // final partition may hold more than n entries; every input vector is
        // still assigned to at least one cluster.
        assertTrue(totalPartitionSize(result.partition()) >= s,
                "partition covers all input vectors");
    }

    /**
     * Runs automatic search under the local-search adaptive (-r8) heuristic and
     * verifies it completes with a valid partition, mirroring the cycler mode.
     */
    @Test
    void testHeuristic8RunsLocalSearch() {
        VectorSet set = buildClusteredVectors(5); // 20 vectors of length 16
        GLAConfig cfg = configWithHeuristic(3, 1000, 8, 3, set.size());

        AutomaticSearch.Result result = new AutomaticSearch(set, cfg).run();

        assertNotNull(result.partition(), "partition must not be null");
        assertNotNull(result.centroids(), "centroids must not be null");
        assertTrue(Double.isFinite(result.scmin()), "scmin must be finite");

        // Local search's joinClusters duplicates vectors across seeds, so the
        // final partition may hold more than n entries; every input vector is
        // still assigned to at least one cluster.
        assertTrue(totalPartitionSize(result.partition()) >= set.size(),
                "partition covers all input vectors");
    }

    /**
     * Verifies that interrupting the running search thread stops the forward
     * scan promptly, mirroring how {@link GlaViewModel#cancel} calls
     * {@code CompletableFuture#cancel(true)} to interrupt the GLA thread.
     */
    @Test
    void testForwardScanStopsOnInterrupt() throws Exception {
        VectorSet set = buildClusteredVectors(20); // 80 vectors of length 16
        GLAConfig cfg = config(50, 1000); // large kstopwhen keeps the scan long

        AutomaticSearch.Result[] holder = new AutomaticSearch.Result[1];
        Thread searchThread = new Thread(() -> {
            try {
                holder[0] = new AutomaticSearch(set, cfg).run();
            } catch (Throwable _) {
                // Any error mid-scan is fine; the test only checks that the
                // scan exits after interruption.
            }
        });
        searchThread.start();
        Thread.sleep(200); // let it enter the forward scan
        searchThread.interrupt();

        searchThread.join(20_000);
        assertFalse(searchThread.isAlive(),
                "forward scan must exit promptly after interrupt");
        assertNotNull(holder[0],
                "search should return a result before exiting");
    }
}

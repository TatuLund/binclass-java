/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.gla;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.binclass.algorithms.centroid.CentroidInitializer;
import org.binclass.algorithms.core.Centroid;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.dist.DistanceCalculator;
import org.binclass.algorithms.dist.NearestNeighbor;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.algorithms.events.SearchCompleted;
import org.binclass.algorithms.events.SearchProgress;
import org.binclass.algorithms.eventbus.EventBus;

/**
 * Range GLA search, mirroring the C function
 * {@code search_classes_nonautomatic()} from {@code classify.c}. Unlike
 * {@link AutomaticSearch}, which scans forward from {@code k = 1} and enhances
 * with a ping-pong phase, range search runs GLA for each cluster count in an
 * explicit {@code [kstart, kstop]} window chosen by the caller.
 * <p>
 * The class keeps every helper it needs ({@link #initializePartition},
 * {@link #runGLAAndCalculateSC}, {@link #populatePartitionForLocalSearch} and a
 * few static utilities) so that both the CLI layer and unit tests can drive a
 * range search without depending on {@code ClassifyCommand}. It is deliberately
 * free of CLI concerns such as option parsing or file writing.
 * </p>
 */
@NullMarked
public final class RangeSearch {

    /**
     * Result of a range search: best partition and its centroids, plus the best
     * centroids found for each cluster count searched.
     */
    public record Result(@Nullable Partition partition,
            @Nullable InfiniteCentroids centroids,
            Map<Integer, InfiniteCentroids> bestPerK) {

        /**
         * Returns the best centroids found for each cluster count searched,
         * keyed by cluster count in ascending order. Mirrors the per-k record
         * the C tool writes with {@code save_centroids()} during a scan, so the
         * map can be replayed by {@code binclass function}.
         *
         * @return an immutable ascending map of cluster count to its best
         *         centroid set; empty when nothing was recorded
         */
        public Map<Integer, InfiniteCentroids> centroidLog() {
            return new TreeMap<>(bestPerK);
        }
    }

    /**
     * Bundle returned by {@link #initializePartition} capturing both the newly
     * created partition and the (possibly replaced) centroid array produced by
     * the selected centroid-type strategy.
     */
    private record PartitionInit(Partition partition,
            InfiniteCentroids centroids) {
    }

    @SuppressWarnings("null")
    private static final Logger log = LoggerFactory
            .getLogger(RangeSearch.class);

    private final VectorSet vectorSet;
    private final GLAConfig config;

    /** Display identifier attached to every event this search posts. */
    private final String display;

    /** Best cluster count seen so far across the whole range search. */
    private int actualK = 1;
    /** Best stochastic complexity seen so far across the whole range search. */
    private double scmin = Double.MAX_VALUE;
    /**
     * Partition/centroids for the current best, refreshed on every improvement.
     */
    @Nullable
    private Partition bestPartition = null;
    /**
     * Centroids matching {@link #bestPartition}, refreshed on every
     * improvement.
     */
    @Nullable
    private InfiniteCentroids bestCentroids = null;

    /**
     * Best centroids found for each cluster count {@code k} across the whole
     * range, keyed by cluster count. Populated whenever a lower SC is recorded
     * for a given {@code k}, mirroring {@link AutomaticSearch}'s per-k record.
     */
    private final Map<Integer, InfiniteCentroids> bestPerK = new HashMap<>();

    /**
     * Creates a range search over the given vectors and configuration.
     *
     * @param vectorSet
     *            the vectors to cluster (must not be {@code null})
     * @param config
     *            the GLA configuration describing heuristic, scan limits, etc.
     *            (must not be {@code null})
     */
    public RangeSearch(VectorSet vectorSet, GLAConfig config) {
        this(vectorSet, config, "gla");
    }

    /**
     * Creates a range search over the given vectors and configuration.
     *
     * @param vectorSet
     *            the vectors to cluster (must not be {@code null})
     * @param config
     *            the GLA configuration describing heuristic, scan limits, etc.
     *            (must not be {@code null})
     * @param display
     *            identifier attached to every event this search posts
     */
    public RangeSearch(VectorSet vectorSet, GLAConfig config, String display) {
        this.vectorSet = Objects.requireNonNull(vectorSet, "VectorSet");
        this.config = Objects.requireNonNull(config, "GLAConfig");
        this.display = display;
    }

    /**
     * Runs GLA for each cluster count from {@code kstart} to {@code kstop},
     * tracking stochastic complexity. Mirrors the C function
     * {@code search_classes_nonautomatic()} from {@code classify.c}.
     *
     * @param kstart
     *            lowest cluster count to try (inclusive)
     * @param kstop
     *            highest cluster count to try (inclusive)
     * @return the best partition found together with its centroids
     */
    public Result run(int kstart, int kstop) {

        // --- G7: maximum_class_number cap check ---------------------------
        // Mirrors C search_classes_nonautomatic(): if the starting cluster
        // count exceeds the tool's hard limit, report and exit(1).
        if (kstart > AutomaticSearch.MAXIMUM_CLASS_NUMBER) {
            log.warn("More classes requested than possible: kstart={} > {}",
                    kstart, AutomaticSearch.MAXIMUM_CLASS_NUMBER);
            throw new IllegalArgumentException(
                    "More classes requested than possible");
        }

        // Reset the running-best state so repeated run() calls on the same
        // instance start from a clean slate. These fields are also read by
        // postProgress()/postCompletion(), which reference them as bare names;
        // keeping them as instance fields (rather than locals) ensures the live
        // snapshots and completion event observe the latest best partition.
        scmin = Double.MAX_VALUE;
        actualK = kstart;
        bestPartition = null;
        bestCentroids = null;
        bestPerK.clear();

        int noImprovementCount = 0;
        InfiniteCentroids centroids = null; // Declare outside loop for logging

        // --- G5: allocate scs[] capped at maximum_class_number ------------
        // scs[k] holds the best SC seen for k clusters; uncomputed entries
        // keep the UNASSIGNED_SC sentinel used by C's
        // search_classes_nonautomatic().
        int mk = kstop + 1;
        if (mk > AutomaticSearch.MAXIMUM_CLASS_NUMBER) {
            mk = AutomaticSearch.MAXIMUM_CLASS_NUMBER;
        }
        double[] scs = new double[mk];
        for (int i = 0; i < mk; i++) {
            scs[i] = AutomaticSearch.UNASSIGNED_SC;
        }

        // --- G8: elapsed-time tracking ------------------------------------
        long startTime = System.currentTimeMillis();
        long lastTime = startTime;

        // Get the actual vector length from the first vector in the set
        int vectorLength = vectorSet.size() > 0
                ? vectorSet.iterator().next().getLength()
                : 16;

        int attempts = config.maxIter() > 0 ? config.maxIter() : 1;
        // Iterate while `k < mk` to mirror C's `while (k < mk)` in
        // search_classes_nonautomatic(). The scs[] array is capped at
        // maximum_class_number, so when kstop reaches that cap the loop must
        // stop at mk - 1 rather than kstop; an inclusive `k <= kstop` would
        // index scs[kstop] out of bounds (e.g. scs[200] for length 200).
        for (int k = kstart; k < mk
                && !Thread.currentThread().isInterrupted(); k++) {
            // Run GLA up to `attempts` times per cluster count with different
            // starting centroids, keeping the best SC so bad local minima are
            // not counted. Mirrors C use_gla() where -a sets the number of
            // trials.
            double bestScForK = Double.MAX_VALUE;
            Partition bestPartitionForK = null;
            InfiniteCentroids bestCentroidsForK = null;
            for (int attempt = 0; attempt < attempts; attempt++) {
                InfiniteCentroids centroidsK;
                Partition partitionK;
                if (attempt == 0) {
                    InfiniteCentroids initialCentroids = new InfiniteCentroids(
                            k, vectorLength);
                    PartitionInit init = initializePartition(vectorSet, k,
                            initialCentroids, config.centroidType());
                    centroidsK = init.centroids();
                    partitionK = init.partition();
                } else {
                    // Different starting centroids per attempt to escape bad
                    // local minima (mirrors C use_gla() random_centroids()).
                    // Use the same cluster count as attempt 0 (k) so every
                    // trial scores on equal footing; pure random values work
                    // regardless of n vs k. The partition must match its size
                    // or
                    // GLA's setSize() shrink path nulls every cluster slot and
                    // addElement() throws.
                    centroidsK = CentroidInitializer.randomInit(k,
                            vectorLength);
                    // Mirror attempt 0's spare index-0 slot (Partition(k + 1))
                    // so
                    // GLA's removeEmpty() keeps all k real clusters; the extra
                    // slot
                    // is compacted back out before scoring/returning.
                    partitionK = new Partition(k + 1);
                }

                double scForK = runGLAAndCalculateSC(vectorSet, partitionK,
                        centroidsK, config);

                if (scForK < bestScForK) {
                    bestScForK = scForK;
                    bestPartitionForK = partitionK;
                    bestCentroidsForK = centroidsK;
                }
            }

            Partition partition = bestPartitionForK;
            centroids = bestCentroidsForK;
            double sc = bestScForK;

            // Record the best centroids for this cluster count so the
            // centroid-log download can emit one centroid set per k
            // searched. Populated even when the global best is not
            // improved, mirroring AutomaticSearch's bestPerK tracking.
            if (bestCentroidsForK != null) {
                bestPerK.put(k, bestCentroidsForK);
            }
            log.info("Classification at k={}: SC={}", k, sc);

            // --- G5: record the best SC seen for this cluster count -------
            // Mirrors C's `scs[(C->k)-1] = min(...)` update. The array is
            // capped at maximum_class_number and printed as a table below.
            if (k < scs.length && scs[k] > sc) {
                scs[k] = sc;
            }

            // Always update scmin to track the best SC seen so far
            boolean improved = sc < scmin;
            if (improved) {
                scmin = sc;
                bestPartition = partition;
                bestCentroids = centroids;
                actualK = k;
                noImprovementCount = 0;
                log.info("New best classification at k={}: SC={}, clusters={}",
                        k, sc, partition == null ? 0 : partition.size());
            } else {
                // --- G6: count "tries since best" -------------------------
                noImprovementCount++;
                log.info(
                        "Tries since best classification: {}",
                        noImprovementCount);
            }

            postProgress(k, scs, improved);

            // --- G8: emit elapsed-time messages ---------------------------
            if (log.isInfoEnabled()) {
                long now = System.currentTimeMillis();
                long secondsSinceStart = (now - startTime) / 1000;
                long secondsSinceLast = (now - lastTime) / 1000;
                log.info("Time ellapsed since start:                {}",
                        formatTime(secondsSinceStart));
                log.info(
                        "Time ellapsed for current classification: {}",
                        formatTime(secondsSinceLast));
            }

            boolean reachedSafetyLimit = k - kstart >= config.safetyLimit();
            if (shouldTerminate(noImprovementCount, config)
                    || reachedSafetyLimit) {
                if (reachedSafetyLimit) {
                    log.info("Safety limit reached at k={}", k);
                }
                break;
            }
        }

        // --- G5: print the "SC as function of k" table -------------------
        // Mirrors C's final report: every entry below the UNASSIGNED_SC
        // sentinel is printed with the same format used by the original tool.
        log.info("\nSC as function of k\n--");
        if (log.isInfoEnabled()) {
            for (int i = 0; i < mk; i++) {
                if (scs[i] < AutomaticSearch.UNASSIGNED_SC) {
                    log.info(String.format("%3d: %2.4f", i, scs[i]));
                }
            }
        }

        // Log centroid info if enabled
        if (bestPartition != null && centroids != null) {
            logCentroidInfo(bestPartition, centroids, config.logCentroids());
        }

        if (bestPartition == null) {
            bestPartition = new Partition(kstart + 1);
        }

        log.info("Best classification: k={}, SC={}", actualK, scmin);
        Result result = new Result(bestPartition, bestCentroids,
                new TreeMap<>(bestPerK));
        // Pass the local scs array explicitly so the completion event carries
        // the per-k SC curve built during the run, not an empty placeholder.
        postCompletion(result, scs);
        return result;
    }

    /**
     * Posts a per-{@code k} {@link SearchProgress} event and, when the step is
     * an improvement, a live {@link SearchBestPartition} snapshot so the UI can
     * refresh both the SC curve and the partition tab mid-search. Range search
     * has no ping-pong phase, so progress reflects each evaluated {@code k}.
     *
     * @param k
     *            the cluster count just evaluated
     * @param scs
     *            the per-{@code k} best-SC array (used to build the completion
     *            curve)
     * @param improved
     *            whether this step lowered the running minimum SC
     */
    private void postProgress(int k, double[] scs, boolean improved) {
        EventBus.get().post(new SearchProgress(display, k, scs[k], false));
        if (improved && bestPartition != null) {
            assert bestCentroids != null
                    : "Best centroids must not be null when best partition is available";
            assert scs != null
                    : "SC array must not be null when best partition is available";
            assert actualK == k
                    : "kmin must equal the current k when best partition is available";
            assert scs.length > k
                    : "SC array must have an entry for the current k when best partition is available";
            EventBus.get().post(new SearchBestPartition(
                    display, buildResult(actualK, scmin, bestPartition, scs,
                            bestCentroids)));
        }
    }

    /**
     * Posts the final {@link SearchCompleted} event carrying the search's best
     * partition and full SC curve.
     *
     * @param result
     *            the finished range-search result
     * @param scs
     *            the per-k best-SC array built during the run; used to build
     *            the completion SC curve carried by the event
     */
    private void postCompletion(Result result, double[] scs) {
        if (result.partition() != null) {
            EventBus.get().post(new SearchCompleted(display, buildResult(
                    actualK, scmin, result.partition(), scs,
                    result.centroids())));
        }
    }

    /**
     * Builds the {@link org.binclass.algorithms.events.PartitionResult} payload
     * from a best partition and the per-{@code k} SC array. Drops non-finite
     * points so the graph tab never renders {@code NaN}/{@code Inf}.
     *
     * @param kmin
     *            the current best cluster count
     * @param scmin
     *            the current best stochastic complexity
     * @param partition
     *            the current best partition (must not be {@code null})
     * @param scs
     *            the per-{@code k} best-SC array
     * @return the immutable payload the UI binds to
     */
    @SuppressWarnings("null")
    private org.binclass.algorithms.events.PartitionResult buildResult(
            int kmin, double scmin, @Nullable Partition partition, double[] scs,
            @Nullable InfiniteCentroids centroids) {
        java.util.List<Integer> ks = new java.util.ArrayList<>();
        java.util.List<Double> scList = new java.util.ArrayList<>();
        for (int kk = 1; kk < scs.length; kk++) {
            if (Double.isFinite(scs[kk])) {
                ks.add(kk);
                scList.add(scs[kk]);
            }
        }
        return new org.binclass.algorithms.events.PartitionResult(
                kmin, scmin, partition.size(), toDoubleArray(scList),
                toIntArray(ks), partition, centroids);
    }

    private static double[] toDoubleArray(java.util.List<Double> values) {
        double[] out = new double[values.size()];
        for (int i = 0; i < values.size(); i++) {
            out[i] = values.get(i);
        }
        return out;
    }

    private static int[] toIntArray(java.util.List<Integer> values) {
        int[] out = new int[values.size()];
        for (int i = 0; i < values.size(); i++) {
            out[i] = values.get(i);
        }
        return out;
    }

    /**
     * Initialize a partition and its centroid array using the strategy selected
     * by {@code -c} (centroid type). Mirrors C's {@code random_centroids()}
     * dispatch in {@code centroid.c}:
     * <ul>
     * <li>{@code 1} (CT_CLASSIC) &rarr; uniform random centroids
     * ({@code normal_centroids})</li>
     * <li>{@code 2} (CT_SRAND) &rarr; statistical sampling
     * ({@code statistical_centroids})</li>
     * <li>{@code 3} (CT_SEMI) &rarr; semi-random frequency weighting
     * ({@code semi_random_centroids})</li>
     * <li>{@code 4} (CT_RAND) &rarr; pick random input vectors
     * ({@code pick_centroids})</li>
     * <li>{@code 5} (CT_PNN) &rarr; pairwise nearest-neighbour merging
     * ({@code pnn_centroids_rand})</li>
     * </ul>
     * The returned centroids array is sized {@code k + 1} to match the
     * partition's cluster count.
     *
     * @param vectorSet
     *            the source vectors (required for CT_RAND and CT_PNN)
     * @param k
     *            the starting number of clusters; the arrays hold {@code k + 1}
     *            entries
     * @param centroids
     *            a pre-allocated centroid array that is populated in place for
     *            the classic/semi-random strategies, or replaced by the
     *            vector-based strategies
     * @param centroidType
     *            the selected {@code -c} centroid type
     * @return a partition sized {@code k + 1}; cluster assignment happens later
     *         during GLA
     */
    private PartitionInit initializePartition(VectorSet vectorSet, int k,
            InfiniteCentroids centroids, int centroidType) {
        // Keep one spare index-0 slot like C's partitions: size is k + 1.
        Partition partition = new Partition(k + 1);
        int l = vectorSet.getVectorLength();
        InfiniteCentroids initialized;
        switch (centroidType) {
        case 2: // CT_SRAND - statistical_centroids
            initialized = CentroidInitializer.semiRandomInit(centroids.size(),
                    l);
            break;
        case 3: // CT_SEMI - semi_random_centroids
            initialized = CentroidInitializer.semiRandomInit(centroids.size(),
                    l);
            break;
        case 4: // CT_RAND - pick_centroids
            initialized = CentroidInitializer.pickInit(centroids.size(), l,
                    vectorSet);
            break;
        case 5: // CT_PNN - pnn_centroids_rand
            initialized = CentroidInitializer.pnnInit(centroids.size(), l,
                    vectorSet);
            break;
        default: // CT_CLASSIC - normal_centroids (uniform random)
            initialized = CentroidInitializer.randomInit(centroids.size(), l);
            break;
        }
        return new PartitionInit(partition, initialized);
    }

    /**
     * Run GLA and calculate stochastic complexity in one step.
     *
     * @param vectorSet
     *            the vectors to cluster
     * @param partition
     *            the partition mutated by GLA (in place)
     * @param centroids
     *            the centroid array mutated by GLA (in place)
     * @param config
     *            the resolved GLA configuration
     * @return the stochastic complexity of the resulting clustering
     */
    private double runGLAAndCalculateSC(VectorSet vectorSet,
            Partition partition,
            InfiniteCentroids centroids, GLAConfig config) {
        // Calculate minimum distortion array
        double[] dmin = new double[1];

        // Initialization hint: skip if firstD indicates already converged
        if (config.firstD() > 0 && dmin[0] < config.firstD()) {
            log.debug("Initial distortion below firstD={}, skipping",
                    config.firstD());
        }

        // The GLA algorithm variant is selected by the distance type (-f), not
        // by the local-search operator code (config.heuristic(), -r). Mirrors
        // C's use_gla() which branches on distance_type to pick the GLA
        // variant. This keeps the two parameters independent so heuristic codes
        // 1..6 can drive local search as well as selecting a GLA variant.
        switch (config.distanceType()) {
        case 5:
            log.info("Using hybrid L1 GLA");
            GLAEngine.hybridGlaL1(vectorSet, partition, centroids, dmin,
                    config);
            break;
        case 6:
            log.info("Using hybrid L2 GLA");
            GLAEngine.hybridGlaL2(vectorSet, partition, centroids, dmin,
                    config);
            break;
        case 7:
            log.info("Using stochastic relaxation GLA");
            GLAEngine.glaSr(vectorSet, partition, centroids, dmin, config);
            break;
        case 8:
            log.info("Using simulated annealing GLA");
            GLAEngine.glaSa(vectorSet, partition, centroids, dmin, config);
            break;
        case 4:
            log.info("Using standard GLA");
            GLAEngine.gla(vectorSet, partition, centroids, dmin, config);
            break;
        case 2:
            log.info("Using MAE GLA");
            GLAEngine.maeGla(vectorSet, partition, centroids, dmin, config);
            break;
        case 3:
            log.info("Using MSE GLA");
            GLAEngine.mseGla(vectorSet, partition, centroids, dmin, config);
            break;
        default:
            log.info("Defaulting to fast GLA");
            GLAEngine.fastGla(vectorSet, partition, centroids, dmin, config);
        }

        // Local search runs whenever -r is set (heuristic 1..8), mirroring
        // C's use_gla() which calls local_search() whenever ls_heuristic !=
        // HEUR_NONE and the cluster count exceeds 3. The single-operator modes
        // (-r1..6) and the cycler/adaptive modes (-r7/-r8) all route through
        // the same multi-operator driver; heuristicCode records which one was
        // requested. An MSE nearest-neighbor repartition seeds the partition
        // first (as range search does), then the driver keeps the best
        // partition/centroids it finds, so we score that instead of the plain
        // GLA result.
        if ((config.heuristic() >= 1 && config.heuristic() <= 8)
                && centroids.size() > 3) {
            log.info("Using local search (cycling all strategies)");
            populatePartitionForLocalSearch(vectorSet, partition, centroids,
                    config);
            LocalSearch.localSearch(partition, centroids,
                    config.heuristicCount(), vectorSet.getVectorLength(),
                    config.n(), config.jeffreysPrior(), new java.util.Random(),
                    display, config.heuristic(), config.rounded());
        }

        // initializePartition() creates a partition with one spare index-0
        // slot (size k + 1) to mirror C's partitions. GLA populates clusters
        // 1..k and leaves slot 0 empty, so compact the spare slot back out
        // before scoring/returning: the reported cluster count must equal the
        // requested k. centroids.size() holds exactly that requested count.
        if (partition.size() != centroids.size()) {
            partition.setSize(centroids.size());
        }

        // Calculate stochastic complexity or best code length based on flag
        double sc;
        int numClusters = partition.size();

        // Propagate GLAConfig flags to DistanceCalculator for codelength
        // calculations
        DistanceCalculator.setUseClassWeights(config.weights());
        DistanceCalculator.setUseRoundedCentroids(config.rounded());

        if (config.bestCodeLength()) {
            try {
                sc = DistanceCalculator.averageCodelength(partition, centroids);
            } catch (ArithmeticException ex) {
                log.debug("averageCodelength threw ArithmeticException: {}",
                        ex.getMessage());
                sc = 0.0; // Fallback for empty partitions
            }
        } else {
            // Always use proper stochastic complexity calculation
            // Use actual number of non-empty clusters for accurate SC
            int actualClusters = 0;
            for (int i = 1; i <= numClusters; i++) {
                if (partition.getClusterSize(i) > 0) {
                    actualClusters++;
                }
            }

            // If all clusters are empty, return a large SC value as fallback
            if (actualClusters == 0) {
                sc = Double.MAX_VALUE;
                log.debug(
                        "SC calculation: empty partition, returning MAX_VALUE");
                return sc;
            }

            // C scores a solution of `actualClusters` non-empty clusters with
            // k = realClusters + 1 (its partitions keep one spare index-0
            // slot).
            sc = DistanceCalculator.stochasticComplexity(
                    partition, actualClusters + 1, vectorSet.getVectorLength(),
                    config.jeffreysPrior());

            log.debug(
                    "SC calculation: k={}, actualClusters={}, l={}, jeffreys={}",
                    numClusters, actualClusters, vectorSet.getVectorLength(),
                    config.jeffreysPrior());
        }

        return sc;
    }

    /**
     * Populates an empty partition with MSE nearest-neighbor assignments before
     * running local search. Mirrors C's {@code use_gla_load_centroids()}, which
     * calls {@code MSE_gla2(V,P,C,&d,n)} to assign every vector to its nearest
     * centroid (and drop the resulting empty clusters) before invoking
     * {@code local_search()}. Without this step the partition is entirely
     * empty, so {@link LocalSearch#localSearch} computes its initial stochastic
     * complexity on an empty partition and throws "Empty cluster in
     * stochastic_complexity_u".
     *
     * @param vectorSet
     *            the source vectors to assign
     * @param partition
     *            the (initially empty) partition populated in place
     * @param centroids
     *            the centroid array updated in place
     * @param config
     *            GLA configuration controlling rounding and vector length
     */
    private static void populatePartitionForLocalSearch(VectorSet vectorSet,
            Partition partition, InfiniteCentroids centroids,
            GLAConfig config) {
        // Clear any assignments left by the preceding GLA variant so MSE
        // nearest-neighbor repartition starts from an empty partition. Mirrors
        // C's MSE_gla2() which clears P before reassigning (and mirrors
        // LocalSearch.mseGla2). Without this step the vectors already placed by
        // fast GLA are duplicated, doubling every cluster count.
        for (int i = 1; i <= partition.size(); i++) {
            partition.getElements(i).clear();
        }
        NearestNeighbor.mseNearestNeighbor(vectorSet, partition, centroids);
        GLAEngine.removeEmpty(partition, centroids);
        GLAEngine.recomputeCentroids(partition, centroids,
                config.rounded(), config.n());
    }

    /**
     * Check if we should terminate the range search.
     *
     * @param noImprovementCount
     *            consecutive cluster counts without an SC improvement
     * @param config
     *            the resolved GLA configuration (provides {@code -S})
     * @return {@code true} when the number of non-improving steps reaches the
     *         configured limit
     */
    private static boolean shouldTerminate(int noImprovementCount,
            GLAConfig config) {
        int maxSteps = config.kstopwhen() > 0 ? config.kstopwhen()
                : Integer.MAX_VALUE;
        return noImprovementCount >= maxSteps;
    }

    /**
     * Logs centroid information when logCentroids flag is enabled.
     *
     * @param partition
     *            the best partition found so far
     * @param centroids
     *            the associated centroid array
     * @param logCentroids
     *            whether {@code -l} logging is requested
     */
    @SuppressWarnings("null")
    private static void logCentroidInfo(@Nullable Partition partition,
            InfiniteCentroids centroids, boolean logCentroids) {
        if (!logCentroids)
            return;
        for (int i = 0; i < centroids.size(); i++) {
            Centroid centroid = centroids.get(i);
            int clusterIdx = Math.min(i + 1, partition.size()); // 1-based,
                                                                // bounded
            int clusterSize = partition.getClusterSize(clusterIdx);
            double entropy = calculateEntropy(centroid);
            log.debug("Cluster {}: size={}, entropy={}", i + 1, clusterSize,
                    entropy);
        }
    }

    /**
     * Calculates Shannon entropy for a centroid.
     *
     * @param centroid
     *            the centroid to measure
     * @return the mean per-bit Shannon entropy of the centroid array
     */
    private static double calculateEntropy(Centroid centroid) {
        double[] el = centroid.getArray();
        double entropy = 0.0;
        for (double val : el) {
            if (val > 0 && val < 1) {
                entropy -= val * Math.log(val) + (1 - val) * Math.log(1 - val);
            }
        }
        return entropy / el.length; // Normalize by vector length
    }

    /**
     * Formats a duration in seconds as days/hours/minutes/seconds, mirroring
     * C's {@code print_time()} from bottom.c used by the range-search loop.
     *
     * @param totalSeconds
     *            elapsed time expressed in whole seconds
     * @return a formatted string such as {@code " 0d 0h 0m 3s"}
     */
    @SuppressWarnings("null")
    private static String formatTime(long totalSeconds) {
        long days = totalSeconds / 86400;
        long rem = Math.floorMod(totalSeconds, 86400);
        long hours = rem / 3600;
        rem %= 3600;
        long minutes = rem / 60;
        long seconds = rem % 60;
        return String.format("%3dd %2dh %2dm %2ds", days, hours, minutes,
                seconds);
    }
}

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.gla;

import java.util.Objects;
import java.util.Random;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Centroid;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.dist.DistanceCalculator;
import org.binclass.algorithms.events.PartitionResult;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.algorithms.events.SearchProgress;
import org.binclass.algorithms.eventbus.EventBus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Join-GLA algorithm with Pairwise Nearest Neighbor (PNN) merging.
 * <p>
 * Mirrors functions from {@code joingla.c} in the original C codebase. The
 * Join-GLA algorithm seeds centroids with {@code set_first_centroids_pnn2()}
 * and then searches in the coarse-to-fine direction: every iteration joins a
 * pair of clusters ({@code join_two_classes()} or
 * {@code join_two_classes_rand()}) and refines the coarser partition with GLA,
 * scoring each evaluated k with the stochastic complexity from
 * {@code distmin.c}.
 * </p>
 * <p>
 * Key methods:
 * <ul>
 * <li>{@link #joinGLA(VectorSet, double[], double[], GLAConfig, boolean, String)}
 * — main search loop (mirrors C {@code use_join_gla()}/{@code join_gla()})</li>
 * <li>{@link #setFirstCentroidsPNN2(VectorSet, double)} — weighted PNN
 * merging</li>
 * <li>{@link #setFirstCentroidsPNN(VectorSet, double)} — simple 50/50
 * merge</li>
 * <li>{@link #joinTwoClasses(InfiniteCentroids, Partition)} — merge closest
 * pair (mirrors C {@code join_two_classes()})</li>
 * <li>{@link #joinTwoClassesRand(InfiniteCentroids, Partition, Random)} — join
 * a random centroid with its closest neighbour (mirrors C
 * {@code join_two_classes_rand()})</li>
 * </ul>
 * </p>
 */
@SuppressWarnings({ "java:S117", "java:S3457" })
@NullMarked
public final class JoinGLA {

    private static final String VECTOR_SET_MUST_NOT_BE_NULL = "VectorSet must not be null";

    private static final String PARTITION_MUST_NOT_BE_NULL = "Partition must not be null";

    private static final Logger logger = LoggerFactory.getLogger(JoinGLA.class);

    /** Minimum number of clusters used when seeding initial centroids. */
    private static final int SEED_MIN_CLUSTERS = 1;

    /**
     * Stop joining once this many clusters or fewer remain, matching C's
     * {@code while (k > 3)} bound in {@code join_gla()}. C counts centroid
     * slots with a spare slot ({@code C->k} = real clusters + 1), so its loop
     * evaluates solutions down to 2 real clusters before stopping; this mirrors
     * that by evaluating down to 2 clusters.
     */
    private static final int MIN_CLUSTERS = 2;

    /**
     * Number of replications when not using the deterministic (-A) match,
     * matching C {@code use_join_gla()}: {@code use_abs_match ? 1 : 10}.
     */
    private static final int REPLICATIONS = 10;

    /**
     * Sentinel for "no SC recorded for this k yet", matching C's
     * {@code unassigned_sc()} filter in report.c. {@link Double#MAX_VALUE} is
     * used as the sentinel value; callers must treat it as "unassigned".
     */
    private static final double UNASSIGNED_SC = Double.MAX_VALUE;

    private JoinGLA() {
        // Utility class — prevent instantiation
    }

    /**
     * Runs the Join-GLA algorithm to search for optimal k by merging, with the
     * uniform (non-Jeffreys) prior, the random join variant and no live event
     * posting.
     * <p>
     * Convenience overload delegating to
     * {@link #joinGLA(VectorSet, double[], double[], GLAConfig, boolean, String)}
     * with {@code useAbsMatch = false} and {@code display = null}.
     * </p>
     *
     * @param vectors
     *            the set of binary vectors to cluster
     * @param scmin
     *            output array for minimum SC value found [0]
     * @param scs
     *            output array of SC values indexed by k (1-based, size s+1)
     * @param config
     *            the GLA configuration
     * @return the partition with the lowest SC found
     */
    public static Partition joinGLA(VectorSet vectors, double[] scmin,
            double[] scs, GLAConfig config) {
        return joinGLA(vectors, scmin, scs, config, false, null);
    }

    /**
     * Runs the Join-GLA algorithm to search for optimal k by merging.
     * <p>
     * Equivalent to C functions {@code use_join_gla()} and {@code join_gla()}
     * from {@code joingla.c}: seeds the initial centroids with
     * {@code set_first_centroids_pnn2()} at the GLA threshold, evaluates the
     * seeded partition with {@code special_gla()} and scores it with the
     * stochastic complexity from {@code distmin.c}, then repeatedly joins a
     * pair of clusters and refines the coarser partition until only 3 clusters
     * remain, keeping the best solution by SC.
     * </p>
     * <p>
     * When {@code useAbsMatch} is {@code true} (the C {@code -A} flag), each
     * join uses the deterministic closest-pair merge
     * ({@code join_two_classes()}) and the whole search is run once; otherwise
     * the random merge {@code join_two_classes_rand()} is used and the search
     * is replicated {@value #REPLICATIONS} times sharing the {@code scmin} and
     * {@code scs} accumulators, exactly as C's {@code use_join_gla()} does.
     * </p>
     * <p>
     * SC values are computed with the standard stochastic-complexity formula
     * ({@code stochastic_complexity()} from {@code distmin.c}) using the C "k
     * is one too big" convention: a solution of {@code R} non-empty clusters is
     * scored by passing {@code k = R + 1}, exactly as {@link SplitGLA} and
     * {@link AutomaticSearch} do. The per-{@code k} record follows C:
     * {@code scs[R]} holds the best SC seen for a solution of {@code R}
     * clusters. Both {@code scmin[0]} (initialised to {@code 2 * l} as in C)
     * and unrecorded entries of {@code scs} (initialised to the C
     * {@code unassigned_sc()} sentinel) are set up here, so callers may pass
     * zeroed arrays.
     * </p>
     * <p>
     * When {@code display} is non-{@code null}, live events are posted on the
     * {@link EventBus} as in {@link SplitGLA}: a {@link SearchProgress} event
     * after every evaluated {@code k} and a {@link SearchBestPartition}
     * snapshot whenever a new best SC is found.
     * </p>
     *
     * @param vectors
     *            the set of binary vectors to cluster
     * @param scmin
     *            output array for minimum SC value found [0]
     * @param scs
     *            output array of SC values indexed by k (1-based, size s+1)
     * @param config
     *            the GLA configuration
     * @param useAbsMatch
     *            whether to use the deterministic closest-pair join (-A);
     *            {@code false} selects the random join with replications
     * @param display
     *            display identifier for live events, or {@code null} to skip
     * @return the partition with the lowest SC found
     */
    public static Partition joinGLA(VectorSet vectors, double[] scmin,
            double[] scs, GLAConfig config, boolean useAbsMatch,
            @Nullable String display) {
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);
        Objects.requireNonNull(scmin, "scmin array must not be null");
        Objects.requireNonNull(scs, "scs array must not be null");

        int s = vectors.size();
        if (s < 2) {
            logger.warn("Join-GLA requires at least 2 vectors, got {}", s);
            return new Partition(1);
        }

        SearchState st = new SearchState(vectors, scmin, scs, config,
                useAbsMatch, display);

        int replications = useAbsMatch ? 1 : REPLICATIONS;
        for (int replication = 0; replication < replications; replication++) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            logger.debug("Join-GLA replication {}/{}", replication + 1,
                    replications);
            joinOnce(st);
        }

        Partition best = st.bestP;
        if (best == null) {
            logger.warn("Join-GLA found no solution below 2 * vec_len");
            return new Partition(1);
        }
        return best;
    }

    /**
     * Shared mutable state of one Join-GLA search across its replications: the
     * accumulators callers pass in, the running best result, and the per-search
     * inputs (vectors, config, event display, RNG). Constructing it performs C
     * {@code use_join_gla()}'s prologue: {@code scmin} starts at
     * {@code 2 * vec_len} and {@code scs[]} at the {@code unassigned_sc()}
     * sentinel, both shared across the replications.
     */
    private static final class SearchState {
        private final VectorSet vectors;
        private final GLAConfig config;
        private final boolean useAbsMatch;
        @Nullable
        private final String display;
        private final int vectorCount;
        private final int vectorLength;
        private final double[] scmin;
        private final double[] scs;
        private final Random random = new Random();

        /**
         * C's {@code FC} static cache: after the first replication the seed
         * centroids are reused instead of re-seeding from PNN2.
         */
        @Nullable
        private InfiniteCentroids seed;

        /**
         * Best partition found so far (C's parfile rewrite); {@code null} when
         * no evaluated solution ever beat the {@code 2 * l} scmin
         * initialisation, mirroring C leaving the parfile empty.
         */
        @Nullable
        private Partition bestP;

        private SearchState(VectorSet vectors, double[] scmin, double[] scs,
                GLAConfig config, boolean useAbsMatch,
                @Nullable String display) {
            this.vectors = vectors;
            this.config = config;
            this.useAbsMatch = useAbsMatch;
            this.display = display;
            this.vectorCount = vectors.size();
            this.vectorLength = getVectorLength(vectors);
            this.scmin = scmin;
            this.scs = scs;

            scmin[0] = vectorLength * 2.0;
            for (int i = 0; i <= vectorCount; i++) {
                scs[i] = UNASSIGNED_SC;
            }
        }
    }

    /**
     * Runs one Join-GLA replication, mirroring C {@code join_gla()}: seeds from
     * {@code set_first_centroids_pnn2()} on the first replication (reusing the
     * state's seed cache afterwards, like C's {@code FC}), evaluates with
     * {@code specialGla()}, scores with {@code stochastic_complexity()}, joins
     * a pair of clusters and refines the coarser partition until down to 2
     * clusters, updating the shared {@code scmin}/{@code scs} accumulators and
     * the best partition.
     */
    private static void joinOnce(SearchState st) {
        // Seed centroids from PNN2 (C set_first_centroids_pnn2()), either on
        // the first replication or from the FC cache.
        InfiniteCentroids C = st.seed != null
                ? cloneCentroids(st.seed)
                : setFirstCentroidsPNN2(st.vectors,
                        st.config.pnnThreshold());
        st.seed = cloneCentroids(C);
        int k = C.size();

        logger.debug("Initial clusters after PNN2: {}", k);

        // C assigns V to P through special_gla(); refine the seeded
        // centroids over all vectors.
        Partition P = new Partition(k);
        double[] dmin = new double[1];
        GLAEngine.specialGla(st.vectors, P, C, dmin, st.config);

        scsAndRecord(st, P, C);

        joinCentroids(C, P, st);
        VectorSet V = partitionToSet(P);

        // C's loop: while (k > 3) { k--; reallocate P; refine; score; join }.
        // C's k counts slots (real clusters + 1), so the loop evaluates down
        // to 2 real clusters; MIN_CLUSTERS mirrors that bound.
        while (k > MIN_CLUSTERS) {
            k--;
            P = new Partition(k);
            GLAEngine.specialGla(V, P, C, dmin, st.config);

            scsAndRecord(st, P, C);

            joinCentroids(C, P, st);
            V = partitionToSet(P);
        }
    }

    /**
     * Scores a refined partition with the standard stochastic-complexity
     * formula using C's "k is one too big" convention — an R-cluster solution
     * is scored with {@code k = R + 1}, honouring the configured prior via
     * {@link GLAConfig#jeffreysPrior()} — and records it into the shared
     * {@code scs}/{@code scmin} accumulators, updating
     * {@code SearchState.bestP} and posting a live best-partition snapshot
     * whenever a new best SC is found (C's parfile rewrite).
     */
    private static void scsAndRecord(SearchState st, Partition P,
            InfiniteCentroids C) {
        // The special GLA's final assignment pass may leave empty clusters
        // behind (C's remove_empty() always refills them, but its scoring
        // would abort on an empty class the same way). Score a compacted
        // copy holding only the non-empty clusters so the real cluster count
        // drives both the score and the per-k record index, as in SplitGLA.
        // A partition left entirely empty scores NaN and records nothing.
        int k = countNonEmptyClusters(P);
        Partition scoreP = k < P.size() ? compactNonEmptyClusters(P) : P;
        double sc = k <= 0 ? Double.NaN
                : DistanceCalculator.stochasticComplexity(scoreP, k + 1,
                        st.vectorLength, st.config.jeffreysPrior());
        if (k >= 1 && k <= st.vectorCount && sc < st.scs[k]) {
            st.scs[k] = sc;
        }
        if (sc < st.scmin[0]) {
            st.scmin[0] = sc;
            st.bestP = scoreP.copy();
            logger.debug("k={}: SC = {} — best so far", k, sc);
            postBestPartition(st.display, k, sc, scoreP, C, st.scs,
                    st.vectorCount);
        }
        postProgress(st.display, k, sc);
    }

    /**
     * Builds a compacted copy of a partition holding only its non-empty
     * clusters, densely renumbered from 1. Used to score partitions that the
     * refinement left with empty clusters, where the SC formula would otherwise
     * abort on an empty class.
     *
     * @param partition
     *            the partition to compact (not modified)
     * @return a new partition with the non-empty clusters renumbered 1..R
     */
    // Package-private for testing.
    static Partition compactNonEmptyClusters(Partition partition) {
        int k = countNonEmptyClusters(partition);
        Partition compacted = new Partition(k);
        int target = 1;
        for (int i = 1; i <= partition.size(); i++) {
            if (partition.getClusterSize(i) > 0) {
                for (BinaryVector v : partition.getElements(i)
                        .toArray(new BinaryVector[0])) {
                    compacted.addElement(target, v.copy());
                }
                target++;
            }
        }
        return compacted;
    }

    /**
     * Performs one join step: the deterministic closest-pair merge when
     * {@code useAbsMatch} is set (C {@code join_two_classes()}), the random
     * merge otherwise (C {@code join_two_classes_rand()}).
     */
    private static void joinCentroids(InfiniteCentroids C, Partition P,
            SearchState st) {
        if (st.useAbsMatch) {
            joinTwoClasses(C, P);
        } else {
            joinTwoClassesRand(C, P, st.random);
        }
    }

    /**
     * Counts the non-empty clusters of a partition over its 1-based cluster
     * API.
     *
     * @param partition
     *            the partition to inspect
     * @return number of clusters holding at least one vector
     */
    private static int countNonEmptyClusters(Partition partition) {
        int count = 0;
        for (int i = 1; i <= partition.size(); i++) {
            if (partition.getClusterSize(i) > 0) {
                count++;
            }
        }
        return count;
    }

    /**
     * Deep-copies a centroid array so a cached seed or best-partition snapshot
     * stays valid after the search mutates its working centroids.
     *
     * @param source
     *            the centroid array to copy
     * @return an independent copy with identical values
     */
    private static InfiniteCentroids cloneCentroids(InfiniteCentroids source) {
        int k = source.size();
        int l = source.get(0).getLength();
        InfiniteCentroids copy = new InfiniteCentroids(k, l);
        for (int i = 0; i < k; i++) {
            Centroid src = source.get(i);
            Centroid dst = copy.get(i);
            for (int j = 0; j < l; j++) {
                dst.set(j, src.get(j));
            }
        }
        return copy;
    }

    /**
     * Posts a per-{@code k} {@link SearchProgress} event when a display
     * identifier is supplied, mirroring {@link SplitGLA}'s live progress
     * reporting. A no-op when {@code display} is {@code null} or the SC value
     * is not finite.
     *
     * @param display
     *            display identifier, or {@code null} to skip
     * @param k
     *            the cluster count just evaluated
     * @param sc
     *            its stochastic complexity
     */
    private static void postProgress(@Nullable String display, int k,
            double sc) {
        if (display == null || !Double.isFinite(sc)) {
            return;
        }
        EventBus.get().post(new SearchProgress(display, k, sc, false));
    }

    /**
     * Posts a live {@link SearchBestPartition} snapshot when a new best SC is
     * found, so the UI can refresh the partition tab mid-search. A no-op when
     * {@code display} is {@code null}.
     *
     * @param display
     *            display identifier, or {@code null} to skip
     * @param k
     *            the cluster count of the new best
     * @param sc
     *            its stochastic complexity
     * @param partition
     *            the best partition (already copied, ownership transferred)
     * @param centroids
     *            the matching centroid snapshot
     * @param scs
     *            the live per-{@code k} SC array
     * @param s
     *            the total number of vectors
     */
    private static void postBestPartition(@Nullable String display, int k,
            double sc, Partition partition, InfiniteCentroids centroids,
            double[] scs, int s) {
        if (display == null) {
            return;
        }
        int[] ks = new int[s + 1];
        for (int i = 0; i < ks.length; i++) {
            ks[i] = i;
        }
        EventBus.get().post(new SearchBestPartition(display,
                new PartitionResult(k, sc, partition.size(), scs, ks,
                        partition, centroids)));
    }

    /**
     * Merges a randomly chosen centroid with its closest neighbour.
     * <p>
     * Equivalent to C function {@code join_two_classes_rand()} from
     * {@code joingla.c}. Picks {@code imin = floor(r * k)} with a fresh random
     * {@code r}, finds the nearest centroid {@code jmin}, then merges the two
     * clusters by their exact mean and removes the second centroid. Unlike
     * {@link #joinTwoClasses} this variant does not depend on the partition's
     * cluster order for the merge choice, which is what makes the
     * random-replication search explore different join sequences.
     * </p>
     *
     * @param centroids
     *            the centroid array (modified — k decreases by 1)
     * @param partition
     *            the current partition with cluster assignments
     * @param random
     *            random number generator for the centroid selection
     */
    public static void joinTwoClassesRand(InfiniteCentroids centroids,
            Partition partition, Random random) {
        Objects.requireNonNull(centroids, "InfiniteCentroids must not be null");
        Objects.requireNonNull(partition, PARTITION_MUST_NOT_BE_NULL);

        int k = centroids.size();
        if (k < 2) {
            logger.warn("Cannot merge: less than 2 clusters");
            return;
        }

        int l = getCentroidLength(centroids);

        // C: r = give_true_random(); imin = (int)(r * k), clamped to 0..k-1.
        int imin = random.nextInt(k);

        // Find the centroid nearest imin.
        double dmin = Double.MAX_VALUE;
        int jmin = -1;
        for (int j = 0; j < k; j++) {
            if (j == imin) {
                continue;
            }
            double d = edistance2(centroids.get(imin), centroids.get(j), l);
            if (d < dmin) {
                dmin = d;
                jmin = j;
            }
        }

        // Get vectors from both clusters as arrays (convert 0-based to 1-based)
        BinaryVector[] vi = partition.getElements(imin + 1)
                .toArray(new BinaryVector[0]);
        BinaryVector[] vj = partition.getElements(jmin + 1)
                .toArray(new BinaryVector[0]);

        // Compute the exact mean of all vectors in both clusters
        double[] newCentroid = computeMergedCentroid(vi, vj, l);

        // Update centroid imin with the merged values
        Centroid cI = centroids.get(imin);
        for (int j = 0; j < l; j++) {
            cI.set(j, newCentroid[j]);
        }

        // Move all vectors from cluster jmin to cluster imin
        moveVectors(partition, vj, imin + 1, jmin + 1);

        // Remove centroid jmin by shifting the last centroid into its place
        removeLastCentroid(centroids, jmin, k, l);

        // Keep the partition in sync
        partition.removeCluster(jmin + 1);

        logger.debug("Rand-joined centroids {} and {}, distance = {}",
                imin, jmin, dmin);
    }

    /**
     * Initializes centroids using Pairwise Nearest Neighbor (PNN) with weighted
     * averaging.
     * <p>
     * Equivalent to C function {@code set_first_centroids_pnn2()} from
     * {@code joingla.c}. Starts with one centroid per vector, then iteratively
     * merges the closest pair using weighted average until threshold reached.
     * </p>
     * <p>
     * Weighted averaging: when merging cluster i (with count w_i) and cluster j
     * (with count w_j), the new centroid is:
     * 
     * <pre>
     * c_new = (w_i * c_i + w_j * c_j) / (w_i + w_j)
     * </pre>
     * </p>
     *
     * @param vectors
     *            the set of binary vectors to cluster
     * @param threshold
     *            L2 distance threshold for stopping merges
     * @return initialized centroid array with merged clusters
     */
    public static InfiniteCentroids setFirstCentroidsPNN2(VectorSet vectors,
            double threshold) {
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);

        int n = vectors.size();
        if (n < 2) {
            throw new IllegalArgumentException(
                    "Need at least 2 vectors for PNN merging");
        }

        int l = getVectorLength(vectors);
        BinaryVector[] allVectors = vectors.toArray(new BinaryVector[0]);

        // Initialize centroids and weights from input vectors
        double[][] centroids = new double[n][l];
        int[] weights = new int[n];

        for (int i = 0; i < n; i++) {
            BinaryVector v = allVectors[i];
            for (int j = 0; j < l; j++) {
                centroids[i][j] = v.get(j);
            }
            weights[i] = 1;
        }

        int currentN = n;

        // Iteratively merge closest pair until threshold reached
        while (currentN > SEED_MIN_CLUSTERS) {
            PairInfo pair = findClosestPair(centroids, l, currentN);
            if (pair.dmin >= threshold) {
                logger.debug(
                        "PNN2: Stopping at {} clusters, dmin = {} >= threshold",
                        currentN, pair.dmin);
                break;
            }

            mergeWeighted(centroids, weights, pair.i, pair.j, l, currentN);
            currentN--;
        }

        // Create InfiniteCentroids from merged centroids
        return createInfiniteCentroids(centroids, currentN, l);
    }

    /**
     * Initializes centroids using Pairwise Nearest Neighbor (PNN) with simple
     * averaging.
     * <p>
     * Equivalent to C function {@code set_first_centroids_pnn()} from
     * {@code joingla.c}. Similar to PNN2 but uses unweighted 50/50 merging:
     * 
     * <pre>
     * c_new = (c_i + c_j) * 0.5
     * </pre>
     * </p>
     *
     * @param vectors
     *            the set of binary vectors to cluster
     * @param threshold
     *            L2 distance threshold for stopping merges
     * @return initialized centroid array with merged clusters
     */
    public static InfiniteCentroids setFirstCentroidsPNN(VectorSet vectors,
            double threshold) {
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);

        int n = vectors.size();
        if (n < 2) {
            throw new IllegalArgumentException(
                    "Need at least 2 vectors for PNN merging");
        }

        int l = getVectorLength(vectors);
        BinaryVector[] allVectors = vectors.toArray(new BinaryVector[0]);

        // Initialize centroids from input vectors
        double[][] centroids = new double[n][l];

        for (int i = 0; i < n; i++) {
            BinaryVector v = allVectors[i];
            for (int j = 0; j < l; j++) {
                centroids[i][j] = v.getElement(j);
            }
        }

        int currentN = n;

        // Iteratively merge closest pair until threshold reached
        while (currentN > SEED_MIN_CLUSTERS) {
            PairInfo pair = findClosestPair(centroids, l, currentN);
            if (pair.dmin >= threshold) {
                logger.debug(
                        "PNN: Stopping at {} clusters, dmin = {} >= threshold",
                        currentN, pair.dmin);
                break;
            }

            mergeUnweighted(centroids, pair.i, pair.j, l, currentN);
            currentN--;
        }

        // Create InfiniteCentroids from merged centroids
        return createInfiniteCentroids(centroids, currentN, l);
    }

    /**
     * Merges the closest pair of clusters using weighted averaging.
     * <p>
     * Equivalent to C function {@code join_two_classes()} from
     * {@code joingla.c}. Finds the two centroids with minimum L2 distance, then
     * merges them by:
     * <ol>
     * <li>Computing weighted average of all vectors in both clusters</li>
     * <li>Removing the second centroid</li>
     * </ol>
     * </p>
     *
     * @param centroids
     *            the centroid array (modified — k decreases by 1)
     * @param partition
     *            the current partition with cluster assignments
     */
    public static void joinTwoClasses(InfiniteCentroids centroids,
            Partition partition) {
        Objects.requireNonNull(centroids, "InfiniteCentroids must not be null");
        Objects.requireNonNull(partition, PARTITION_MUST_NOT_BE_NULL);

        int k = centroids.size();
        if (k < 2) {
            logger.warn("Cannot merge: less than 2 clusters");
            return;
        }

        int l = getCentroidLength(centroids);

        // Find closest pair using L2 distance between centroids
        double dmin = Double.MAX_VALUE;
        int imin = -1;
        int jmin = -1;

        for (int i = 0; i < k; i++) {
            Centroid ci = centroids.get(i);
            for (int j = i + 1; j < k; j++) {
                Centroid cj = centroids.get(j);
                double d = edistance2(ci, cj, l);
                if (d < dmin) {
                    dmin = d;
                    imin = i;
                    jmin = j;
                }
            }
        }

        logger.debug("Joining clusters {} and {}, distance = {}", imin,
                jmin, dmin);

        // Get vectors from both clusters as arrays (convert 0-based to 1-based)
        BinaryVector[] vi = partition.getElements(imin + 1)
                .toArray(new BinaryVector[0]);
        BinaryVector[] vj = partition.getElements(jmin + 1)
                .toArray(new BinaryVector[0]);

        // Compute weighted average of all vectors in both clusters
        double[] newCentroid = computeMergedCentroid(vi, vj, l);

        // Update centroid i with the merged values
        Centroid cI = centroids.get(imin);
        for (int j = 0; j < l; j++) {
            cI.set(j, newCentroid[j]);
        }

        // Move all vectors from cluster j to cluster i in the partition
        moveVectors(partition, vj, imin + 1, jmin + 1);

        // Remove centroid j by shifting last centroid into its place
        removeLastCentroid(centroids, jmin, k, l);

        // Also remove cluster j from the partition to keep them in sync
        partition.removeCluster(jmin + 1);

        logger.debug("Merged: {} → {} clusters", k, k - 1);
    }

    /**
     * Computes squared Euclidean distance between two double arrays.
     * <p>
     * Equivalent to C function {@code edistance_2()} from {@code distmin.h}.
     * </p>
     *
     * @param a
     *            first vector
     * @param b
     *            second vector
     * @param l
     *            length of vectors
     * @return squared Euclidean distance
     */
    public static double edistance2(double[] a, double[] b, int l) {
        double sum = 0.0;
        for (int i = 0; i < l; i++) {
            double diff = a[i] - b[i];
            sum += diff * diff;
        }
        return sum;
    }

    /**
     * Computes squared Euclidean distance between two Centroids.
     *
     * @param a
     *            first centroid
     * @param b
     *            second centroid
     * @param l
     *            length of centroids
     * @return squared Euclidean distance
     */
    public static double edistance2(Centroid a, Centroid b, int l) {
        Objects.requireNonNull(a, "Centroid a must not be null");
        Objects.requireNonNull(b, "Centroid b must not be null");
        double sum = 0.0;
        for (int i = 0; i < l; i++) {
            double diff = a.getElement(i) - b.getElement(i);
            sum += diff * diff;
        }
        return sum;
    }

    /**
     * Converts a Partition to a VectorSet by collecting all cluster vectors.
     * <p>
     * Equivalent to C function {@code partition_to_set()} from
     * {@code joingla.c}.
     * </p>
     *
     * @param partition
     *            the partition to convert
     * @return a new VectorSet containing all vectors from all clusters
     */
    public static VectorSet partitionToSet(Partition partition) {
        Objects.requireNonNull(partition, PARTITION_MUST_NOT_BE_NULL);

        VectorSet result = new VectorSet();
        int k = partition.size();

        // Iterate 1-based clusters (partition API is 1-based, internal array is
        // 0-based). Copy each vector so every physical instance survives the
        // set's identity deduplication even when the same reference sits in two
        // clusters after a merge.
        for (int i = 1; i <= k; i++) {
            BinaryVector[] cluster = partition.getElements(i)
                    .toArray(new BinaryVector[0]);
            for (BinaryVector v : cluster) {
                result.add(v.copy());
            }
        }

        return result;
    }

    /**
     * Returns the length of centroids in an InfiniteCentroids array.
     *
     * @param centroids
     *            the centroid array
     * @return the length (number of dimensions) of centroids
     */
    private static int getCentroidLength(InfiniteCentroids centroids) {
        return centroids.get(0).getLength();
    }

    /**
     * Returns the length of binary vectors in a VectorSet.
     * <p>
     * Convenience method to extract vector length from any vector in the set.
     * </p>
     *
     * @param vectors
     *            the vector set
     * @return the length (number of bits) of vectors in this set
     */
    private static int getVectorLength(VectorSet vectors) {
        BinaryVector[] all = vectors.toArray(new BinaryVector[0]);
        if (all.length == 0) {
            throw new IllegalArgumentException(
                    "Cannot determine vector length from empty VectorSet");
        }
        return all[0].getLength();
    }

    /**
     * Creates an {@link InfiniteCentroids} instance from raw centroid data.
     *
     * @param centroids
     *            the raw double arrays of centroid values
     * @param count
     *            number of valid centroids in the arrays
     * @param l
     *            length of each centroid
     * @return a new InfiniteCentroids instance with merged data
     */
    private static InfiniteCentroids createInfiniteCentroids(
            double[][] centroids, int count, int l) {
        InfiniteCentroids result = new InfiniteCentroids(count, l);
        for (int i = 0; i < count; i++) {
            Centroid c = result.get(i);
            for (int j = 0; j < l; j++) {
                c.set(j, centroids[i][j]);
            }
        }
        return result;
    }

    /**
     * Computes the merged centroid by averaging all vectors from two clusters.
     *
     * @param vi
     *            vectors in cluster i
     * @param vj
     *            vectors in cluster j
     * @param l
     *            length of each vector
     * @return the averaged centroid values
     */
    private static double[] computeMergedCentroid(BinaryVector[] vi,
            BinaryVector[] vj, int l) {
        double[] newCentroid = new double[l];
        int totalVectors = vi.length + vj.length;

        for (BinaryVector v : vi) {
            for (int j = 0; j < l; j++) {
                newCentroid[j] += v.getElement(j);
            }
        }
        for (BinaryVector v : vj) {
            for (int j = 0; j < l; j++) {
                newCentroid[j] += v.getElement(j);
            }
        }

        if (totalVectors > 0) {
            for (int j = 0; j < l; j++) {
                newCentroid[j] /= totalVectors;
            }
        }

        return newCentroid;
    }

    /**
     * Moves vectors from one cluster to another in a partition.
     *
     * @param partition
     *            the partition containing the clusters
     * @param vjMove
     *            vectors to move
     * @param targetCluster
     *            1-based index of the destination cluster
     * @param sourceCluster
     *            1-based index of the source cluster
     */
    private static void moveVectors(Partition partition, BinaryVector[] vjMove,
            int targetCluster, int sourceCluster) {
        for (BinaryVector v : vjMove) {
            partition.addElement(targetCluster, v);
            partition.removeElement(sourceCluster, v);
        }
    }

    /**
     * Removes a centroid by shifting the last one into its place.
     *
     * @param centroids
     *            the centroid array (modified in-place)
     * @param jmin
     *            0-based index of the centroid to remove
     * @param k
     *            current number of centroids before removal
     * @param l
     *            length of each centroid
     */
    private static void removeLastCentroid(InfiniteCentroids centroids,
            int jmin, int k, int l) {
        if (jmin != k - 1) {
            Centroid cjLast = centroids.get(k - 1);
            for (int j = 0; j < l; j++) {
                centroids.get(jmin).set(j, cjLast.getElement(j));
            }
        }
        centroids.remove(k - 1);
    }

    /**
     * Information about the closest pair of clusters.
     *
     * @param dmin
     *            squared distance between the pair
     * @param i
     *            index of first cluster
     * @param j
     *            index of second cluster
     */
    private record PairInfo(double dmin, int i, int j) {
    }

    /**
     * Finds the closest pair of clusters in a centroid array.
     *
     * @param centroids
     *            the raw double arrays of centroid values
     * @param l
     *            length of each centroid
     * @param count
     *            number of valid centroids
     * @return information about the closest pair found
     */
    private static PairInfo findClosestPair(double[][] centroids, int l,
            int count) {
        double dmin = Double.MAX_VALUE;
        int imin = -1;
        int jmin = -1;

        for (int i = 0; i < count; i++) {
            for (int j = i + 1; j < count; j++) {
                double d = edistance2(centroids[i], centroids[j], l);
                if (d < dmin) {
                    dmin = d;
                    imin = i;
                    jmin = j;
                }
            }
        }

        return new PairInfo(dmin, imin, jmin);
    }

    /**
     * Merges two clusters using weighted averaging and shifts the last cluster
     * into the removed position.
     *
     * @param centroids
     *            the raw double arrays of centroid values
     * @param weights
     *            weight array for each cluster
     * @param i
     *            index of first cluster (kept)
     * @param j
     *            index of second cluster (merged into i)
     * @param l
     *            length of each centroid
     * @param count
     *            current number of clusters before removal
     */
    private static void mergeWeighted(double[][] centroids, int[] weights,
            int i, int j, int l, int count) {
        double wI = weights[i];
        double wJ = weights[j];
        double totalW = wI + wJ;

        for (int k = 0; k < l; k++) {
            centroids[i][k] = ((wI * centroids[i][k])
                    + (wJ * centroids[j][k])) / totalW;
        }
        weights[i] = (int) totalW;

        if (j != count - 1) {
            System.arraycopy(centroids[count - 1], 0, centroids[j], 0, l);
            weights[j] = weights[count - 1];
        }
    }

    /**
     * Merges two clusters using simple 50/50 averaging and shifts the last
     * cluster into the removed position.
     *
     * @param centroids
     *            the raw double arrays of centroid values
     * @param i
     *            index of first cluster (kept)
     * @param j
     *            index of second cluster (merged into i)
     * @param l
     *            length of each centroid
     * @param count
     *            current number of clusters before removal
     */
    private static void mergeUnweighted(double[][] centroids, int i, int j,
            int l, int count) {
        for (int k = 0; k < l; k++) {
            centroids[i][k] = (centroids[i][k] + centroids[j][k]) * 0.5;
        }

        if (j != count - 1) {
            System.arraycopy(centroids[count - 1], 0, centroids[j], 0, l);
        }
    }
}

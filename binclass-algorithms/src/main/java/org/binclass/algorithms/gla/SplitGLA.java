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
 * Split-GLA hybrid algorithm for fast search of optimal k.
 * <p>
 * Mirrors functions from {@code splitgla.c} in the original C codebase. The
 * Split-GLA algorithm searches for the best number of clusters by iteratively
 * splitting the worst-matching cluster and refining with GLA until no further
 * improvement is found (SC stagnation).
 * </p>
 * <p>
 * Key methods:
 * <ul>
 * <li>{@link #splitGLA(VectorSet, double[], double[], String)} — main search
 * loop</li>
 * <li>{@link #worstMatchingVectors(VectorSet, Random)} — find worst pair from
 * random start</li>
 * <li>{@link #absWorstMatchingVectors(VectorSet, Random)} — brute-force worst
 * pair</li>
 * <li>{@link #setFirstCentroids(InfiniteCentroids, BinaryVector, BinaryVector)}
 * — initialize centroids</li>
 * <li>{@link #pointWorstClass(Partition, InfiniteCentroids)} — find class with
 * max distortion</li>
 * <li>{@link #setNewCentroids(InfiniteCentroids, InfiniteCentroids, BinaryVector, BinaryVector, int)}
 * — update after split</li>
 * </ul>
 * </p>
 */
@NullMarked
@SuppressWarnings({ "java:S117", "java:S3457" })
public final class SplitGLA {

    private static final String VECTOR_SET_MUST_NOT_BE_NULL = "VectorSet must not be null";

    /**
     * Default split-GLA stagnation threshold: the number of consecutive
     * non-improving steps C's {@code kstopwhen} global allows before
     * {@code split_gla()} stops (default 10, see {@code vars.c}; exposed as the
     * {@code -S} flag meaning "stop if no improvement in XX classes").
     */
    public static final int DEFAULT_KSTOPWHEN = 10;

    private static final Logger logger = LoggerFactory
            .getLogger(SplitGLA.class);

    private SplitGLA() {
        // Utility class — prevent instantiation
    }

    /**
     * Runs the Split-GLA algorithm to search for optimal k with the uniform
     * prior, random worst-match seeding, and no live event posting.
     * <p>
     * Convenience overload delegating to
     * {@link #splitGLA(VectorSet, double[], double[], GLAConfig, boolean, String)}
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
    public static Partition splitGLA(VectorSet vectors, double[] scmin,
            double[] scs, GLAConfig config) {
        return splitGLA(vectors, scmin, scs, config, false, null);
    }

    /**
     * Runs the Split-GLA algorithm to search for optimal k.
     * <p>
     * Equivalent to C functions {@code split_gla()} and
     * {@code fclassify_vectors()} from {@code splitgla.c}: starts with a
     * one-class evaluation, seeds two centroids from a worst-matching vector
     * pair ({@code abs_worst_matching_vectors()} when {@code useAbsMatch},
     * otherwise {@code worst_matching_vectors()}), then iteratively splits the
     * worst-matching cluster and refines with GLA ({@code special_gla()}) until
     * SC stagnates or the cluster bound is reached. As in C's
     * {@code fclassify_vectors()}, the whole search is replicated
     * {@code useAbsMatch ? 1 : 10} times sharing the {@code scmin} and
     * {@code scs} accumulators, re-seeding from a fresh worst match each
     * replication.
     * </p>
     * <p>
     * SC values are computed with the standard stochastic-complexity formula
     * ({@code stochastic_complexity()} from {@code distmin.c}) using the C "k
     * is one too big" convention: a solution of {@code R} non-empty clusters is
     * scored by passing {@code k = R + 1}, exactly as {@link AutomaticSearch}
     * does. The per-{@code k} record follows C: {@code scs[R]} holds the best
     * SC seen for a solution of {@code R} clusters, and {@code scs[1]} the
     * one-cluster baseline.
     * </p>
     * <p>
     * When {@code display} is non-{@code null}, live events are posted on the
     * {@link EventBus} as in {@link AutomaticSearch}: a {@link SearchProgress}
     * event after every evaluated {@code k} and a {@link SearchBestPartition}
     * snapshot whenever a new best SC is found, so the UI can update the SC
     * curve, the progress log and the partition tab while the search runs.
     * </p>
     * <p>
     * Note on the loop bound: exactly as in C ({@code while (kc <
     * kstopwhen)}), the search runs until the SC stagnation counter reaches
     * {@code config.kstopwhen()}; there is no maximum-cluster cap beyond the
     * vector count itself. Reading {@code -S} as a cluster-count ceiling would
     * stop still-improving searches too early and yield partitions with too few
     * classes (the historical mis-port of this flag).
     * </p>
     *
     * @param vectors
     *            the set of binary vectors to cluster
     * @param scmin
     *            output array for minimum SC value found [0]; initialised to
     *            {@code vectorLength + 1.0} as in C's
     *            {@code fclassify_vectors()}
     * @param scs
     *            output array of SC values indexed by k (1-based, size s+1);
     *            filled with the sentinel {@code Double.MAX_VALUE} first
     * @param config
     *            the GLA configuration
     * @param useAbsMatch
     *            when true, seed and split with the absolute worst-matching
     *            pair and run a single replication (C's {@code use_abs_match},
     *            {@code -A} flag); otherwise random worst matches with 10
     *            replications
     * @param display
     *            display identifier for posted events, or {@code null} to skip
     *            event posting
     * @return the partition with the lowest SC found
     */
    public static Partition splitGLA(VectorSet vectors, double[] scmin,
            double[] scs, GLAConfig config, boolean useAbsMatch,
            @Nullable String display) {
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);
        Objects.requireNonNull(scmin, "scmin array must not be null");
        Objects.requireNonNull(scs, "scs array must not be null");
        Objects.requireNonNull(config, "GLAConfig must not be null");

        int s = vectors.size();
        if (s < 2) {
            logger.warn("Split-GLA requires at least 2 vectors, got {}", s);
            return new Partition(1);
        }

        SearchState st = new SearchState(vectors, config, useAbsMatch,
                display, scmin, scs);

        // C fclassify_vectors(): replications = use_abs_match ? 1 : 10, each
        // sharing the scmin/scs accumulators and re-seeding from a fresh
        // worst-matching pair.
        int replications = useAbsMatch ? 1 : 10;
        for (int replication = 0; replication < replications; replication++) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            logger.debug("Split-GLA replication {}/{}", replication + 1,
                    replications);
            splitOnce(st);
        }

        return st.bestP;
    }

    /**
     * Shared mutable state of one split-GLA search across its replications: the
     * accumulators callers pass in, the running best result, and the per-search
     * inputs (vectors, config, event display, RNG). Initialising it performs
     * C's {@code split_gla()} prologue: the {@code scmin} and {@code scs}
     * sentinels and the deterministic one-cluster evaluation.
     */
    @SuppressWarnings("java:S6665")
    private static final class SearchState {
        private final VectorSet vectors;
        private final GLAConfig config;
        private final boolean useAbsMatch;
        @Nullable
        private final String display;
        private final int vectorCount;
        private final int vectorLength;
        /** One-cluster baseline SC; seeds C's per-replication {@code scm}. */
        private final double baseline;
        private final double[] scmin;
        private final double[] scs;
        private final Random random = new Random();

        /** Best partition found so far across all replications. */
        private Partition bestP;

        private SearchState(VectorSet vectors, GLAConfig config,
                boolean useAbsMatch, @Nullable String display, double[] scmin,
                double[] scs) {
            this.vectors = vectors;
            this.config = config;
            this.useAbsMatch = useAbsMatch;
            this.display = display;
            this.vectorCount = vectors.size();
            this.vectorLength = getVectorLength(vectors);
            this.scmin = scmin;
            this.scs = scs;

            // C fclassify_vectors(): scmin = vec_len + 1.0; scs[i] =
            // unassigned.
            scmin[0] = vectorLength + 1.0;
            for (int i = 0; i <= vectorCount; i++) {
                scs[i] = Double.MAX_VALUE;
            }

            // C split_gla() prologue: allocate_partition(2) holding all
            // vectors in el[1], then stochastic_complexity(P, 2, l).
            // Deterministic, so it runs once rather than per replication.
            Partition oneCluster = new Partition(1);
            VectorSet only = oneCluster.getElements(1); // 1-based cluster API
            vectors.copyTo(only);
            baseline = DistanceCalculator.stochasticComplexity(oneCluster, 2,
                    vectorLength, config.jeffreysPrior());
            scs[1] = Math.min(scs[1], baseline);
            if (baseline < scmin[0]) {
                scmin[0] = baseline;
            }
            bestP = oneCluster.copy();

            postProgress(display, 1, baseline);
            logger.debug("k=1: SC = {}", baseline);
        }

        /**
         * Returns the length of binary vectors in a VectorSet.
         *
         * @param vs
         *            the vector set
         * @return the length (number of bits) of vectors in this set
         */
        private static int getVectorLength(VectorSet vs) {
            BinaryVector[] all = vs.toArray(new BinaryVector[0]);
            if (all.length == 0) {
                throw new IllegalArgumentException(
                        "Cannot determine vector length from empty VectorSet");
            }
            return all[0].length();
        }
    }

    /**
     * Runs one split-GLA replication (C's {@code split_gla()} body): seeds
     * centroids from a fresh worst-matching pair, then iteratively refines with
     * GLA, scores with the standard stochastic-complexity formula, and splits
     * the worst-matching cluster until stagnation or the cluster bound.
     *
     * @param st
     *            the shared search state to update
     */
    private static void splitOnce(SearchState st) {
        // C: the use_abs_match switch selects abs_worst_matching_vectors()
        // for BOTH the initial seed and every later class split. C allocates
        // k+1 centroids for k = 2 but only uses two of them (its spare slot);
        // Java arrays are 0-based with no spare, so k real clusters map to
        // exactly k centroids.
        BinaryVector[] xy = st.useAbsMatch
                ? absWorstMatchingVectors(st.vectors)
                : worstMatchingVectors(st.vectors, st.random);
        InfiniteCentroids centroids = new InfiniteCentroids(2,
                st.vectorLength);
        setFirstCentroids(centroids, xy[0], xy[1]);

        int kc = 0; // stagnation counter (C's kc)
        double scm = st.baseline; // C: scm = sc after the k=1 evaluation

        // C split_gla() loops "while (kc < kstopwhen)": SC stagnation on
        // config.kstopwhen() is the ONLY exit besides the vector count, past
        // which a partition cannot usefully split further. The old port also
        // capped k at config.kstopwhen() itself, mistaking C's "stop if no
        // improvement in XX classes" flag for a maximum cluster count and
        // cutting improving searches short with too few clusters.
        for (int k = 2; kc < st.config.kstopwhen()
                && k < st.vectorCount; k++) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }

            // C: P = allocate_partition(k+1) → k real classes.
            Partition partition = new Partition(k);

            // C: special_gla(V, P, C, &dmin) — the MAE-then-codelength
            // variant, which GLAEngine.gla() mirrors. GLA compacts empty
            // clusters out of both the partition and the centroid array, so
            // they stay consistent.
            double[] dmin = new double[1];
            GLAEngine.gla(st.vectors, partition, centroids, dmin, st.config);

            // C: sc = stochastic_complexity(P, k+1, l). Java scores a
            // solution of R non-empty clusters with k = R + 1; a partition
            // GLA left entirely empty scores NaN and simply stalls.
            int kActual = countNonEmptyClusters(partition);
            double sc = kActual == 0 ? Double.NaN
                    : DistanceCalculator.stochasticComplexity(partition,
                            kActual + 1, st.vectorLength,
                            st.config.jeffreysPrior());
            logger.debug("k={}: SC = {}", kActual, sc);

            // C keeps the per-k minimum, indexed by the real cluster count.
            if (kActual > 0 && kActual <= st.vectorCount
                    && sc < st.scs[kActual]) {
                st.scs[kActual] = sc;
            }
            postProgress(st.display, kActual, sc);

            kc = updateBest(st,
                    new Evaluated(k, kActual, sc, partition, centroids), scm,
                    kc);
            scm = Math.min(scm, sc);

            // C: wp = point_worst_class(P, C); split the worst class.
            InfiniteCentroids next = splitWorstClass(st, partition, centroids,
                    k);
            if (next != null) {
                centroids = next;
            } else {
                kc++; // an unsplitable cluster counts as a stalled step
            }
        }
        logger.debug("Stagnation or vector-count bound reached at kc={}", kc);
    }

    /**
     * Applies C's improvement bookkeeping for one evaluated solution and
     * reports whether the loop should continue.
     *
     * @param st
     *            the shared search state
     * @param k
     *            the requested cluster count (for logging)
     * @param kActual
     *            the non-empty cluster count just scored
     * @param sc
     *            its stochastic complexity
     * @param partition
     *            the partition just refined
     * @param st
     *            the shared search state
     * @param eval
     *            the solution just scored
     * @param scm
     *            the replication's current relative best
     * @param kc
     *            the current stagnation counter, carried over from previous
     *            iterations (C's {@code kc})
     * @return the updated stagnation counter (reset to 0 on any improvement,
     *         incremented otherwise), mirroring C's bookkeeping; the
     *         stagnation-based loop exit itself lives in the caller's loop
     *         condition ({@code kc < config.kstopwhen()})
     */
    private static int updateBest(SearchState st, Evaluated eval, double scm,
            int kc) {
        if (Double.isFinite(eval.sc()) && eval.sc() < st.scmin[0]) {
            Partition snapshot = eval.partition().copy();
            InfiniteCentroids centroidSnapshot = cloneCentroids(
                    eval.centroids());
            st.scmin[0] = eval.sc();
            st.bestP = snapshot;
            postBestPartition(st.display, eval.kActual(), eval.sc(), snapshot,
                    centroidSnapshot, st.scs, st.vectorCount);
            logger.debug("k={}: SC = {} — new best", eval.kActual(), eval.sc());
            kc = 0;
        } else if (Double.isFinite(eval.sc()) && eval.sc() < scm) {
            kc = 0;
        } else {
            kc++;
        }
        return kc;
    }

    /**
     * One GLA-refined solution ready for scoring and improvement checks.
     *
     * @param k
     *            the requested cluster count
     * @param kActual
     *            the non-empty cluster count after GLA
     * @param sc
     *            its stochastic complexity
     * @param partition
     *            the refined partition
     * @param centroids
     *            the centroids matching it
     */
    private record Evaluated(int k, int kActual, double sc, Partition partition,
            InfiniteCentroids centroids) {
    }

    /**
     * Splits the worst-matching class of {@code partition} (C's
     * {@code point_worst_class} plus {@code set_new_centroids}) and returns the
     * centroid array for the next iteration's {@code k + 1} clusters.
     *
     * @param st
     *            the shared search state
     * @param partition
     *            the current partition with {@code k} clusters
     * @param centroids
     *            the centroids matching it
     * @param k
     *            the current cluster count
     * @return the new centroid array, or {@code null} when the worst class
     *         holds fewer than two vectors and cannot be split
     */
    @Nullable
    private static InfiniteCentroids splitWorstClass(SearchState st,
            Partition partition, InfiniteCentroids centroids, int k) {
        int wp = pointWorstClass(partition, centroids); // 1-based
        VectorSet cluster = partition.getCluster(wp - 1);

        // Skip clusters with fewer than 2 vectors (need at least 2 for
        // splitting); defensive deviation from C.
        if (cluster.size() < 2) {
            logger.debug("Skipping cluster {} with only {} vector(s)", wp,
                    cluster.size());
            return null;
        }

        BinaryVector[] xyNew = st.useAbsMatch
                ? absWorstMatchingVectors(cluster)
                : worstMatchingVectors(cluster, st.random);

        // C: k++; Cn = allocate_centroids(k+1, l);
        // set_new_centroids(Cn, C, x, y, wp). One extra centroid for the next
        // iteration's k + 1 clusters.
        InfiniteCentroids next = new InfiniteCentroids(k + 1,
                st.vectorLength);
        setNewCentroids(next, centroids, xyNew[0], xyNew[1], wp);
        return next;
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
     * Deep-copies a centroid array so a best-partition event snapshot stays
     * valid after the search mutates its working centroids.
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
     * identifier is supplied, mirroring {@link AutomaticSearch#run()}'s live
     * progress reporting. A no-op when {@code display} is {@code null} or the
     * SC value is not finite.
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
     * found, so the UI can refresh the partition tab mid-search, mirroring
     * {@link AutomaticSearch}'s improvement reporting. A no-op when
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
     * Finds the worst-matching vector pair using a random start + L2 search.
     * <p>
     * Equivalent to C function {@code worst_matching_vectors()} from
     * {@code splitgla.c}. Picks a random vector, then finds the most distant
     * vector from it (maximizing Hamming distance).
     * </p>
     *
     * @param vectors
     *            the set of binary vectors to search in
     * @param random
     *            random number generator for initial selection
     * @return array [x, y] where x is the starting vector and y is its worst
     *         match
     */
    public static BinaryVector[] worstMatchingVectors(VectorSet vectors,
            Random random) {
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);

        int n = vectors.size();
        if (n < 2) {
            throw new IllegalArgumentException(
                    "Need at least 2 vectors for worst matching");
        }

        // Pick a random vector as starting point
        int ind = random.nextInt(n);
        BinaryVector[] allVectors = vectors.toArray(new BinaryVector[0]);
        BinaryVector x = allVectors[ind];

        // Find the most distant vector from x (max Hamming distance)
        double dm = -1;
        BinaryVector y = null;
        for (BinaryVector c : allVectors) {
            int d = DistanceCalculator.hammingDistanceVectors(x, c);
            if (d >= dm) {
                y = c;
                dm = d;
            }
        }

        return new BinaryVector[] { x, y };
    }

    /**
     * Finds the absolute worst-matching vector pair via brute-force O(n²)
     * search.
     * <p>
     * Equivalent to C function {@code abs_worst_matching_vectors()} from
     * {@code splitgla.c}. Exhaustively searches all pairs to find the one with
     * maximum Hamming distance.
     * </p>
     *
     * @param vectors
     *            the set of binary vectors to search in
     * @return array [x, y] forming the worst-matching pair
     */
    public static BinaryVector[] absWorstMatchingVectors(VectorSet vectors) {
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);

        int n = vectors.size();
        if (n < 2) {
            throw new IllegalArgumentException(
                    "Need at least 2 vectors for worst matching");
        }

        BinaryVector[] allVectors = vectors.toArray(new BinaryVector[0]);
        double dm = -1;
        BinaryVector xBest = null;
        BinaryVector yBest = null;

        // O(n²) exhaustive search for maximum Hamming distance pair. C's
        // nested loops assign *y to the OUTER-loop vector and *x to the
        // INNER-loop one ("*y = c1; *x = c2;"); the same orientation is kept
        // here so that seeded centroid roles match the original on ties.
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                if (i != j) {
                    int d = DistanceCalculator.hammingDistanceVectors(
                            allVectors[i], allVectors[j]);
                    if (d >= dm) {
                        yBest = allVectors[i]; // C: *y = c1 (outer)
                        xBest = allVectors[j]; // C: *x = c2 (inner)
                        dm = d;
                    }
                }
            }
        }

        return new BinaryVector[] { xBest, yBest };
    }

    /**
     * Sets the first two centroids from a pair of binary vectors.
     * <p>
     * Equivalent to C function {@code set_first_centroids()} from
     * {@code splitgla.c}. Initializes centroid 0 with vector x and centroid 1
     * with vector y, using their raw bit values as probability distributions.
     * </p>
     *
     * @param centroids
     *            the centroid array to initialize (must have at least 2
     *            centroids)
     * @param x
     *            first binary vector → centroid[0]
     * @param y
     *            second binary vector → centroid[1]
     */
    public static void setFirstCentroids(InfiniteCentroids centroids,
            BinaryVector x, BinaryVector y) {
        Objects.requireNonNull(centroids, "InfiniteCentroids must not be null");
        Objects.requireNonNull(x, "BinaryVector x must not be null");
        Objects.requireNonNull(y, "BinaryVector y must not be null");

        int l = x.getLength();
        Centroid c0 = centroids.get(0);
        Centroid c1 = centroids.get(1);

        // Set centroid values from raw bit arrays (0.0 or 1.0)
        for (int i = 0; i < l; i++) {
            c0.set(i, x.get(i));
            c1.set(i, y.get(i));
        }
    }

    /**
     * Finds the class with the worst distortion relative to its centroid.
     * <p>
     * Equivalent to C function {@code point_worst_class()} from
     * {@code splitgla.c}. Returns the 1-based index of the cluster whose
     * vectors have maximum average distance to their centroid
     * (class_distortion).
     * </p>
     *
     * @param partition
     *            the current partition with k clusters
     * @param centroids
     *            the corresponding centroid array
     * @return 1-based index of the worst-matching class
     */
    public static int pointWorstClass(Partition partition,
            InfiniteCentroids centroids) {
        Objects.requireNonNull(partition, "Partition must not be null");
        Objects.requireNonNull(centroids, "InfiniteCentroids must not be null");

        int k = partition.size();
        double dm = -1.0;
        int worst = 0; // 0-based index

        for (int i = 0; i < k; i++) {
            VectorSet cluster = partition.getCluster(i);
            Centroid centroid = centroids.get(i);
            double d = DistanceCalculator.classDistortion(cluster, centroid);
            if (d >= dm) {
                worst = i;
                dm = d;
            }
        }

        return worst + 1; // Convert to 1-based index for C compatibility
    }

    /**
     * Creates a new centroid array by splitting the worst class.
     * <p>
     * Equivalent to C function {@code set_new_centroids()} from
     * {@code splitgla.c}. Copies existing centroids, replaces the worst class
     * with one of the split vectors, and adds the other as a new cluster.
     * </p>
     *
     * @param cnew
     *            output centroid array (must have k+1 centroids)
     * @param c
     *            existing centroid array (k centroids)
     * @param x
     *            first split vector → replaces worst class centroid
     * @param y
     *            second split vector → becomes new cluster centroid
     * @param wp
     *            1-based index of the worst-matching class to split
     */
    public static void setNewCentroids(InfiniteCentroids cnew,
            InfiniteCentroids c, BinaryVector x,
            BinaryVector y, int wp) {
        Objects.requireNonNull(cnew, "cnew must not be null");
        Objects.requireNonNull(c, "c must not be null");
        Objects.requireNonNull(x, "x must not be null");
        Objects.requireNonNull(y, "y must not be null");

        int l = x.length();
        int kOld = c.size(); // number of old centroids (1-based)
        int wp0 = wp - 1; // convert to 0-based index

        // Copy existing centroids, replacing the worst class with x
        for (int i = 0; i < kOld; i++) {
            Centroid n = cnew.get(i);
            if (i == wp0) {
                // Replace worst class centroid with vector x
                for (int j = 0; j < l; j++) {
                    n.set(j, x.getElement(j));
                }
            } else {
                // Copy existing centroid from old array
                Centroid o = c.get(i);
                for (int j = 0; j < l; j++) {
                    n.set(j, o.getElement(j));
                }
            }
        }

        // Set the last centroid to vector y (new cluster)
        Centroid nLast = cnew.get(kOld);
        for (int j = 0; j < l; j++) {
            nLast.set(j, y.get(j));
        }
    }

}

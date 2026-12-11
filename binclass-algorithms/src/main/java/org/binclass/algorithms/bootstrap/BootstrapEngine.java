package org.binclass.algorithms.bootstrap;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Centroid;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.dist.DistanceCalculator;
import org.binclass.algorithms.eventbus.EventBus;
import org.binclass.algorithms.events.BootstrapProgress;
import org.binclass.algorithms.events.PartitionResult;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.algorithms.events.SearchCompleted;
import org.binclass.algorithms.events.SearchError;
import org.binclass.algorithms.gla.GLAEngine;
import org.binclass.algorithms.util.MathUtils;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shared bootstrap analysis engine (PRD §10.1).
 * <p>
 * Runs many single-pass GLA trials over the same vector set — mirroring the C
 * {@code bootstraper()} — each on a fresh partition seeded from k vectors drawn
 * uniformly at random (mirroring C {@code random_centroids()} /
 * {@code pick_centroids()}), scores every result with stochastic complexity,
 * keeps the best-scoring partition together with its centroids, and computes
 * the statistical summary the CLI (and, since the shared-engine extraction of
 * decision 1, the Bootstrap display) needs. The per-trial progress, best
 * partition and completion events are posted on the EventBus from here, so the
 * view model only listens.
 * </p>
 */
@NullMarked
@SuppressWarnings("null")
public final class BootstrapEngine {

    private static final Logger log = LoggerFactory
            .getLogger(BootstrapEngine.class);

    /** Display key used for all events this engine posts. */
    public static final String DISPLAY = "bootstrap";

    private static final Random RANDOM = new Random();

    private BootstrapEngine() {
        // Utility class — prevent instantiation.
    }

    /**
     * Runs every bootstrap trial described by the given config and returns the
     * aggregated result.
     * <p>
     * Each of {@code numTrials} trials builds a fresh {@link Partition}, seeds
     * its centroids from k uniformly random input vectors, runs one standard
     * GLA pass and scores the result with stochastic complexity over the
     * non-empty cluster count (degenerate single-cluster results are treated as
     * the worst model). The best partition and its centroids are copied on
     * every improvement. After every trial a {@link BootstrapProgress} event is
     * posted; best-partition snapshots use {@link SearchBestPartition},
     * completion posts {@link SearchCompleted} and failure posts
     * {@link SearchError} before the exception is rethrown.
     * </p>
     *
     * @param vectorSet
     *            the vectors being clustered (must not be null)
     * @param config
     *            the bootstrap configuration (k &gt;= 1, per-trial
     *            {@code GLAConfig})
     * @return the aggregated trial results, best partition and statistics
     */
    public static BootstrapResult run(VectorSet vectorSet,
            BootstrapConfig config) {
        return run(vectorSet, config, RANDOM);
    }

    /**
     * Runs every bootstrap trial described by the given config with an
     * explicitly supplied random source. Exposed (package visibility) so tests
     * can make a run deterministic by fixing the seed.
     *
     * @param vectorSet
     *            the vectors being clustered (must not be null)
     * @param config
     *            the bootstrap configuration (k &gt;= 1, per-trial
     *            {@code GLAConfig})
     * @param random
     *            the random source used to seed the per-trial centroids
     * @return the aggregated trial results, best partition and statistics
     */
    @SuppressWarnings("null")
    static BootstrapResult run(VectorSet vectorSet,
            BootstrapConfig config, Random random) {
        int k = config.k() > 0 ? config.k() : 3;
        int numTrials = Math.max(1, config.numTrials());

        // Size the log2-factorial lookup table used by stochastic complexity
        // (PRD §10.1).
        MathUtils.prepareLog2Factorials(vectorSet.size() + k);

        log.info("Running {} bootstrap GLA trials with k={}", numTrials, k);

        List<Double> scValues = new ArrayList<>();
        List<Partition> partitions = new ArrayList<>();
        Partition bestPartition = null;
        @Nullable
        InfiniteCentroids bestCentroids = null;
        double minSC = Double.MAX_VALUE;

        // Centroids must be as wide as the vectors themselves.
        int vectorLength = vectorSet.getVectorLength();

        for (int trial = 1; trial <= numTrials; trial++) {
            // Stop the trial loop promptly when the UI cancels the run.
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            Partition partition = new Partition(k);
            InfiniteCentroids centroids = new InfiniteCentroids(k,
                    vectorLength);

            // Seed centroids from k distinct vectors drawn uniformly at random
            // without replacement (mirrors C pick_centroids' random_index /
            // is_in_set rejection), so every trial explores a different GLA
            // trajectory.
            seedCentroidsRandomly(centroids, vectorSet, k, random);

            double[] dmin = new double[1];

            // One standard GLA pass per trial (heuristic pinned to 1, PRD
            // decision 3).
            GLAEngine.gla(vectorSet, partition, centroids, dmin,
                    config.glaConfig());

            int nonEmptyClusters = countNonEmptyClusters(partition);
            double sc = nonEmptyClusters >= 2
                    ? DistanceCalculator.stochasticComplexity(partition,
                            nonEmptyClusters, vectorSet.getVectorLength(),
                            config.glaConfig().jeffreysPrior())
                    : Double.MAX_VALUE;
            scValues.add(sc);
            partitions.add(partition);

            log.info("Trial {} completed with SC={}", trial, sc);

            EventBus.get().post(new BootstrapProgress(DISPLAY, trial,
                    numTrials, sc));

            // Track the best partition and copy its centroids on every
            // improvement, and publish a live snapshot for the Partition view.
            // The first trial always seeds the best slot: when every trial
            // scores the Double.MAX_VALUE sentinel (degenerate runs with fewer
            // than two populated clusters), no strict improvement would ever
            // occur.
            if (bestPartition == null || sc < minSC) {
                minSC = sc;
                bestPartition = partition.copy();
                InfiniteCentroids best = new InfiniteCentroids(k,
                        vectorLength);
                best.copyFrom(centroids);
                bestCentroids = best;
                log.debug("New best partition at trial {}: SC={}", trial, sc);
                EventBus.get().post(new SearchBestPartition(DISPLAY,
                        new PartitionResult(k, sc, k, new double[0],
                                new int[0], bestPartition,
                                bestCentroids)));
            }
        }

        BootstrapResult.Stats stats = computeStats(scValues, config
                .resampleCount());

        EventBus.get().post(new SearchCompleted(DISPLAY, new PartitionResult(
                k, minSC, k, new double[0], new int[0], bestPartition,
                bestCentroids)));

        return new BootstrapResult(List.copyOf(scValues),
                List.copyOf(partitions), bestPartition, bestCentroids,
                minSC, stats);
    }

    /**
     * Seeds the trial's centroids from k distinct input vectors drawn uniformly
     * at random without replacement, mirroring C {@code pick_centroids()}
     * (which uses {@code random_index()} plus an {@code is_in_set()} rejection
     * test in {@code bootstra.c}). If the vector set holds fewer than k
     * vectors, every available vector is used and the remaining centroids keep
     * their default values.
     *
     * @param centroids
     *            the (empty) trial centroids to seed (must not be null)
     * @param vectorSet
     *            the vectors to draw the seeds from (must not be null)
     * @param k
     *            the number of centroids to seed
     * @param random
     *            the random source used for the draw (must not be null)
     */
    static void seedCentroidsRandomly(InfiniteCentroids centroids,
            VectorSet vectorSet, int k, Random random) {
        List<BinaryVector> all = List.copyOf(vectorSet.getElements());
        List<Integer> indices = new ArrayList<>(all.size());
        for (int i = 0; i < all.size(); i++) {
            indices.add(i);
        }
        java.util.Collections.shuffle(indices, random);
        int picks = Math.min(k, all.size());
        for (int idx = 0; idx < picks; idx++) {
            Centroid centroid = centroids.get(idx);
            centroid.setEl(all.get(indices.get(idx)).getEl());
        }
    }

    /**
     * Counts the number of non-empty clusters in a partition. Stochastic
     * complexity is only defined for partitions with at least two populated
     * clusters, so this mirrors the actual cluster count used when scoring via
     * {@link DistanceCalculator#stochasticComplexity}.
     *
     * @param partition
     *            the partition to inspect (1-based cluster indices)
     * @return number of clusters containing at least one vector
     */
    private static int countNonEmptyClusters(Partition partition) {
        int nonEmpty = 0;
        for (int i = 1; i <= partition.size(); i++) {
            if (partition.getClusterSize(i) > 0) {
                nonEmpty++;
            }
        }
        return nonEmpty;
    }

    /**
     * Computes the statistical summary over the collected SC values: mean,
     * standard deviation, min/max, the Pearson correlation between trial number
     * and SC, and the resampling correlation loop when
     * {@code resampleCount > 0} (mirroring C {@code boots_resample}).
     *
     * @param scValues
     *            the per-trial SC values (must not be null)
     * @param resampleCount
     *            number of resampling iterations; zero disables the section
     * @return the computed statistics record
     */
    static BootstrapResult.Stats computeStats(List<Double> scValues,
            int resampleCount) {
        int numTrials = scValues.size();
        if (numTrials == 0) {
            return new BootstrapResult.Stats(0, 0, 0, 0, 0, 0,
                    Math.max(0, resampleCount), 0);
        }

        // Resampling summary (mirrors C boots_resample), only when -I > 0.
        double meanResampleCorrelation = resampleMeanCorrelation(scValues,
                resampleCount);

        double sum = 0;
        for (double sc : scValues) {
            sum += sc;
        }
        double mean = sum / numTrials;

        double varianceSum = 0;
        for (double sc : scValues) {
            varianceSum += Math.pow(sc - mean, 2);
        }
        double stdDev = Math.sqrt(varianceSum / numTrials);

        double minSC = Double.MAX_VALUE;
        double maxSC = Double.MIN_VALUE;
        for (double sc : scValues) {
            if (sc < minSC) {
                minSC = sc;
            }
            if (sc > maxSC) {
                maxSC = sc;
            }
        }

        log.info("Bootstrap Statistical Summary:");
        log.info("  Number of trials: {}", numTrials);
        log.info("  Mean SC: " + format4(mean));
        log.info("  Std Dev: " + format4(stdDev));
        log.info("  Min SC: " + format4(minSC));
        log.info("  Max SC: " + format4(maxSC));

        double correlation = numTrials > 1
                ? correlation(toDoubleArray(scValues))
                : 0;
        if (numTrials > 1) {
            log.info("  Correlation (trial vs SC): " + format4(correlation));
        }

        return new BootstrapResult.Stats(numTrials, mean, stdDev, minSC,
                maxSC, correlation, resampleCount,
                meanResampleCorrelation);
    }

    /**
     * Performs the bootstrap resampling loop over the collected SC values and
     * returns the mean resampled correlation, mirroring C
     * {@code boots_resample}. Each iteration draws a sample with replacement
     * and records the correlation between trial position and the resampled SC
     * value. Returns 0 when {@code resampleCount <= 0}.
     *
     * @param scValues
     *            the per-trial SC values (must not be null)
     * @param resampleCount
     *            number of resampling iterations; zero disables the section
     * @return the mean correlation across the resampled runs
     */
    private static double resampleMeanCorrelation(List<Double> scValues,
            int resampleCount) {
        if (resampleCount <= 0) {
            return 0;
        }
        double sumCorrelation = 0;
        for (int r = 1; r <= resampleCount; r++) {
            double[] resampled = new double[scValues.size()];
            for (int i = 0; i < resampled.length; i++) {
                int idx = RANDOM.nextInt(resampled.length);
                resampled[i] = scValues.get(idx);
            }
            sumCorrelation += correlation(resampled);
        }
        double mean = sumCorrelation / resampleCount;
        log.info("Bootstrap Resampling Summary:");
        log.info("  Number of resamplings: {}", resampleCount);
        log.info("  Mean correlation: " + format4(mean));
        return mean;
    }

    /**
     * Calculates the Pearson correlation coefficient between 1-indexed trial
     * numbers and the given SC values.
     *
     * @param values
     *            the SC values (must not be null); fewer than two entries yield
     *            0
     * @return the correlation coefficient, or 0 when undefined
     */
    static double correlation(double[] values) {
        int n = values.length;
        if (n < 2) {
            return 0;
        }

        double sumX = 0;
        double sumY = 0;
        for (int i = 0; i < n; i++) {
            sumX += i + 1; // trial number (1-indexed)
            sumY += values[i];
        }
        double meanX = sumX / n;
        double meanY = sumY / n;

        double numerator = 0;
        double denomX = 0;
        double denomY = 0;
        for (int i = 0; i < n; i++) {
            double x = (i + 1) - meanX;
            double y = values[i] - meanY;
            numerator += x * y;
            denomX += x * x;
            denomY += y * y;
        }

        double denominator = Math.sqrt(denomX * denomY);
        if (denominator == 0) {
            return 0;
        }
        return numerator / denominator;
    }

    /**
     * Formats a double to four decimals with the root locale so logged summary
     * values are stable.
     *
     * @param value
     *            the value to format
     * @return the formatted string
     */
    private static String format4(double value) {
        return String.format(java.util.Locale.ROOT, "%.4f", value);
    }

    /**
     * Boxes a {@link List} of {@link Double} into a primitive array so the
     * correlation helper can consume it.
     *
     * @param values
     *            the boxed values to convert
     * @return the primitive array
     */
    private static double[] toDoubleArray(List<Double> values) {
        double[] result = new double[values.size()];
        for (int i = 0; i < values.size(); i++) {
            result[i] = values.get(i);
        }
        return result;
    }
}
package org.binclass.algorithms.bootstrap;

import java.util.List;

import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Immutable outcome of a bootstrap analysis run.
 * <p>
 * Carries every trial's stochastic-complexity values and partitions, the
 * best-scoring partition together with the centroids seeded alongside it, and
 * the full statistical summary (mean/std/min/max SC, Pearson trial-number-vs-SC
 * correlation and the optional resampling summary). Independent of
 * {@code binclass-ui}; the presentation layer formats these values.
 * </p>
 *
 * @param scValues
 *            stochastic-complexity score collected per trial, in trial order
 * @param partitions
 *            every generated partition, in trial order
 * @param bestPartition
 *            a copy of the lowest-SC partition, or {@code null} when every
 *            trial degenerated to a single empty cluster
 * @param bestCentroids
 *            the centroids seeded alongside the best partition, or {@code null}
 *            when no trial produced a best
 * @param minSC
 *            the minimum stochastic-complexity score across all trials
 */
@NullMarked
public record BootstrapResult(List<Double> scValues,
        List<Partition> partitions, @Nullable Partition bestPartition,
        @Nullable InfiniteCentroids bestCentroids, double minSC,
        Stats stats) {

    /**
     * Statistical summary of the collected trial SC values — the same
     * quantities the CLI's original analysis logged: trial count,
     * mean/standard-deviation/min/max stochastic complexity, the Pearson
     * correlation between trial number and SC, and the resampling summary
     * performed when {@code resampleCount > 0}.
     *
     * @param numTrials
     *            number of completed trials
     * @param meanSC
     *            mean stochastic complexity across trials
     * @param stdDev
     *            population standard deviation of the trial SC values
     * @param minSC
     *            minimum trial SC
     * @param maxSC
     *            maximum trial SC
     * @param correlation
     *            Pearson correlation between trial number (1-indexed) and SC;
     *            {@code 0} for a single trial
     * @param resampleCount
     *            number of bootstrap resampling iterations run (0 when
     *            disabled)
     * @param meanResampleCorrelation
     *            mean correlation across the resampled runs (0 when
     *            {@code resampleCount == 0})
     */
    public record Stats(int numTrials, double meanSC, double stdDev,
            double minSC, double maxSC, double correlation,
            int resampleCount, double meanResampleCorrelation) {
    }
}
/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.fastclassify;

import org.jspecify.annotations.NullMarked;
import org.binclass.algorithms.gla.GLAConfig;
import org.binclass.algorithms.gla.SplitGLA;

/**
 * Immutable snapshot of every raw value the Fast Classify (Split-GLA) form
 * exposes, plus the logic that turns it into a {@link GLAConfig}.
 * <p>
 * Mirrors the flag-to-control mapping in {@code docs/WebUI.PRD.md} §7.2 and the
 * split-GLA construction in {@code SplitGLA}: the {@code -S} flag sets the SC
 * stagnation threshold (stop when no improvement in XX classes), {@code -J}
 * requests a Jeffreys prior for stochastic complexity, and {@code -E} sets the
 * convergence threshold. The record holds only plain field values so it can be
 * unit tested in isolation.
 * </p>
 */
@NullMarked
public record FastClassifyParametersForm(
        /** Filebase (or generated name) of the uploaded data files. */
        String filebase,
        /** Use absolute best match for the seed pair ({@code -A}). */
        boolean useAbsMatch,
        /**
         * Stop after this many consecutive non-improving steps ({@code -S}),
         * mirroring C's {@code kstopwhen}.
         */
        int kStopWhen,
        /** Use Jeffreys prior for stochastic complexity ({@code -J}). */
        boolean jeffreysPrior,
        /**
         * Convergence threshold ({@code -E}); validated in {@link #toConfig()}.
         */
        double epsilon) {

    /**
     * Returns the default form values matching the split-GLA command defaults.
     *
     * @return a fresh defaults instance with an empty filebase
     */
    public static FastClassifyParametersForm defaults() {
        return new FastClassifyParametersForm(
                "",
                false,
                SplitGLA.DEFAULT_KSTOPWHEN, // C default kstopwhen = 10
                false,
                GLAConfig.DEFAULT.epsilon());
    }

    /**
     * Translates the form values into a {@link GLAConfig} for split-GLA. The
     * vector count is supplied by the caller once data is loaded and stored in
     * {@code n} for weighted codelength calculations.
     *
     * @param vectorCount
     *            total number of vectors in the loaded set (sets {@code n})
     * @return a validated {@link GLAConfig}
     */
    public GLAConfig toConfig(int vectorCount) {
        double eps = validateEpsilon(epsilon);
        return new GLAConfig(
                eps, // epsilon threshold
                1.8, // pnnThreshold (default squared L2 merge distance)
                1, // heuristic (standard)
                1, // alternateMode
                1, // centroidType (CLASSIC)
                0, // maxIter (use default)
                1000, // safetyLimit
                0, // iterBase
                vectorCount, // total vectors
                kStopWhen, // -S flag: stop after N non-improving steps (C)
                kStopWhen, // kcStopWhen (unused by Split-GLA; keep in sync)
                false, // weights (not used in split-GLA)
                // C's fclassify/split_gla clusters with fractional (mean)
                // centroids; rounding is a separate opt-in (-R) and was never
                // part of the split-GLA path. Rounding here made noisy-class
                // centroid bits hit exactly 0/1, whose log2(0) term turned
                // the GLA codelength into +Infinity and stalled refinement.
                false, // rounded (fractional centroids, per
                       // C/GLAConfig.DEFAULT)
                jeffreysPrior, // Jeffreys prior from -J flag
                false, // trashcan mode not enabled
                false, // analyseMissing disabled
                false, // logCentroids disabled
                0.0, // firstD default
                false, // bestCodeLength disabled
                1, // distanceType (HAM)
                GLAConfig.DEFAULT.heuristicCount(), // heuristicCount
                false, // filterExactK (disabled by default)
                false, // requireBetter (disabled by default)
                false, // lsCycler (disabled by default)
                false, // lsAdaptive (disabled by default)
                false, // decreasingEpsilon (-E two-char form)
                true, // alternateWorstMatch (default per C vars.c)
                false // alternateEmptyCellFix
        );
    }

    /**
     * Convenience overload that leaves {@code n} unset. Intended for tests and
     * callers that do not need the vector count populated.
     *
     * @return a config with {@code n = 0}
     */
    public GLAConfig toConfig() {
        return toConfig(0);
    }

    /**
     * Validates the convergence threshold lies in the open interval
     * {@code (0, 0.5)}.
     *
     * @param candidate
     *            the epsilon value to check
     * @return the validated threshold
     */
    private static double validateEpsilon(double candidate) {
        if (candidate <= 0.0 || candidate >= 0.5) {
            throw new IllegalArgumentException(
                    "epsilon must be in (0, 0.5): " + candidate);
        }
        return candidate;
    }

    /**
     * Whether the convergence threshold is valid for split-GLA: it must lie in
     * the open interval {@code (0, 0.5)}.
     *
     * @return {@code true} when epsilon may be used as-is
     */
    public boolean isValidEpsilon() {
        return epsilon > 0.0 && epsilon < 0.5;
    }

    /**
     * Whether every exposed field holds a valid value. Combines the epsilon
     * range check with the k-stop lower bound so callers can gate the Run
     * button on a single predicate.
     *
     * @return {@code true} when the form is fully valid
     */
    public boolean isValid() {
        return isValidEpsilon() && kStopWhen >= 2;
    }
}

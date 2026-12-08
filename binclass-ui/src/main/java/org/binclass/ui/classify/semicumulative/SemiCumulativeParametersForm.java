/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.semicumulative;

import org.jspecify.annotations.NullMarked;
import org.binclass.algorithms.gla.GLAConfig;

/**
 * Immutable snapshot of every raw value the Semi-Cumulative (join-GLA) form
 * exposes, plus the logic that turns it into a {@link GLAConfig}.
 * <p>
 * Mirrors the flag-to-control mapping in {@code docs/WebUI.PRD.md} §6.2 and the
 * join-GLA construction in {@code SemiCumulativeCommand}: rounded binary
 * centroids, {@code heuristicCount = joinTarget}, and a bare PNN merge
 * threshold from {@code -T}. The record holds only plain field values so it can
 * be unit tested in isolation.
 * </p>
 */
@NullMarked
public record SemiCumulativeParametersForm(
        /** Filebase (or generated name) of the uploaded data files. */
        String filebase,
        /** Use absolute match instead of worst-match join ({@code -A}). */
        boolean useAbsMatch,
        /**
         * Convergence threshold ({@code -E}); validated in {@link #toConfig()}.
         */
        double epsilon,
        /** Bare {@code -E}: decreasing-epsilon mode toggles the threshold. */
        boolean decreasingEpsilon,
        /** Use Jeffreys prior for stochastic complexity ({@code -J}). */
        boolean jeffreysPrior,
        /** Join target / heuristic count ({@code -j}). */
        int joinTarget,
        /** PNN merge threshold ({@code -T}). */
        double glaThreshold) {

    /**
     * Returns the default form values matching the join-GLA command defaults.
     *
     * @return a fresh defaults instance with an empty filebase
     */
    public static SemiCumulativeParametersForm defaults() {
        return new SemiCumulativeParametersForm(
                "",
                false,
                GLAConfig.DEFAULT.epsilon(),
                false,
                false,
                2,
                // C vars.c initialises gla_treshold to 1.1.
                1.1);
    }

    /**
     * Translates the form values into a {@link GLAConfig} for join-GLA. The
     * vector count is supplied by the caller once data is loaded and stored in
     * {@code n} for weighted codelength calculations.
     *
     * @param vectorCount
     *            total number of vectors in the loaded set (sets {@code n})
     * @return a validated {@link GLAConfig}
     */
    public GLAConfig toConfig(int vectorCount) {
        double eps = decreasingEpsilon ? epsilon : validateEpsilon(epsilon);
        validateGlaThreshold(glaThreshold);
        return new GLAConfig(
                eps, // epsilon threshold
                glaThreshold, // pnnThreshold (-T)
                1, // heuristic (standard)
                1, // alternateMode
                1, // centroidType (CLASSIC)
                0, // maxIter (use default)
                1000, // safetyLimit
                0, // iterBase
                vectorCount, // total vectors
                20, // kstopwhen (-S flag, default 20)
                5, // kcStopWhen (-W flag, default 5)
                false, // weights (C use_class_weights, set only by -w)
                false, // rounded (C rounded_centroids, set only by -R)
                jeffreysPrior, // Jeffreys prior from -J flag
                false, // trashcan mode not enabled
                false, // analyseMissing disabled
                false, // logCentroids disabled
                0.0, // firstD default
                false, // bestCodeLength disabled
                1, // distanceType (HAM)
                joinTarget, // heuristicCount from -j flag
                false, // filterExactK (disabled by default)
                false, // requireBetter (disabled by default)
                false, // lsCycler (disabled by default)
                false, // lsAdaptive (disabled by default)
                decreasingEpsilon, // -E two-char form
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
     * Validates the convergence threshold, allowing a bare decreasing-epsilon
     * value through unchanged.
     *
     * @param candidate
     *            the epsilon value to check
     * @return the validated threshold in the open interval {@code (0, 0.5)}
     */
    private static double validateEpsilon(double candidate) {
        if (candidate <= 0.0 || candidate >= 0.5) {
            throw new IllegalArgumentException(
                    "epsilon must be in (0, 0.5): " + candidate);
        }
        return candidate;
    }

    /**
     * Validates the PNN merge threshold against C's parse_sclassify rule that
     * {@code -T} must be greater than 1.0.
     *
     * @param candidate
     *            the glaThreshold value to check
     * @throws IllegalArgumentException
     *             when the threshold is not greater than 1.0
     */
    private static void validateGlaThreshold(double candidate) {
        if (candidate <= 1.0) {
            throw new IllegalArgumentException(
                    "glaThreshold must be greater than 1.0: " + candidate);
        }
    }

    /**
     * Whether the convergence threshold is valid for the current
     * decreasing-epsilon mode: a bare value passes through unchanged when
     * {@code -E} toggling is on, otherwise it must lie in the open interval
     * {@code (0, 0.5)}.
     *
     * @return {@code true} when epsilon may be used as-is
     */
    public boolean isValidEpsilon() {
        return decreasingEpsilon || (epsilon > 0.0 && epsilon < 0.5);
    }

    /**
     * Whether every exposed field holds a valid value. Combines the epsilon
     * range check, the join-target lower bound and C's {@code -T > 1.0} rule
     * so callers can gate the Run button on a single predicate.
     *
     * @return {@code true} when the form is fully valid
     */
    public boolean isValid() {
        return isValidEpsilon() && joinTarget >= 2 && glaThreshold > 1.0;
    }
}

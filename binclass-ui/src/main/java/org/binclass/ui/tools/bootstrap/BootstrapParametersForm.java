/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.bootstrap;

import org.binclass.algorithms.bootstrap.BootstrapConfig;
import org.binclass.algorithms.gla.GLAConfig;
import org.binclass.ui.classify.CentroidType;
import org.binclass.ui.classify.DistanceType;
import org.jspecify.annotations.NullMarked;

/**
 * Immutable snapshot of every raw value the Bootstrap Analysis form exposes,
 * plus the logic that turns it into the parameters consumed by
 * {@link org.binclass.algorithms.bootstrap.BootstrapEngine#run}.
 * <p>
 * Mirrors the flag-to-control mapping in {@code docs/WebUI.PRD.md} §10.2:
 * {@code -K} is the required fixed cluster count (the engine receives it
 * unchanged as its cluster count — unlike the C parser's {@code +1}, no slot is
 * reserved for a trashcan), {@code -N} is the trial count (clamped to at least
 * one), {@code -E} epsilon is validated in the open interval {@code (0, 0.5)}
 * with no decreasing-epsilon mode (unlike GLA Search), {@code -I} counts
 * resampling iterations (0 disables the resampling summary), and the
 * distance/centroid selects reuse the shared presentation enums. The per-trial
 * {@link GLAConfig} is built exactly as the CLI command builds it — heuristic
 * pinned to 1 (standard GLA), alternateMode 1 and alternateWorstMatch true,
 * everything else default — with the chosen distance/centroid codes and the two
 * prior/weight flags propagated.
 * </p>
 */
@NullMarked
public record BootstrapParametersForm(
        /**
         * Fixed cluster count ({@code -K}); validated in {@link #isValid()}.
         * The engine receives {@code bootstrapK} clusters.
         */
        int bootstrapK,
        /**
         * Number of bootstrap trials ({@code -N}); clamped to at least one.
         */
        int bootstrapSize,
        /**
         * Convergence threshold ({@code -E}); validated in {@link #isValid()}.
         */
        double epsilon,
        /**
         * Resampling iterations ({@code -I}); 0 disables the resampling
         * summary. Validated in {@link #isValid()}.
         */
        int bootstrapI,
        /**
         * Distance metric select (codes 1–6 only).
         */
        DistanceType distanceType,
        /**
         * Centroid strategy select (codes 1/2/3/5 only).
         */
        CentroidType centroidType,
        /**
         * Use Jeffreys prior for stochastic complexity ({@code -J}).
         */
        boolean jeffreysPrior,
        /**
         * Use class weights instead of uniform weights ({@code -w}).
         */
        boolean classWeights) {

    /**
     * Returns the default form values matching the bootstrap command defaults:
     * {@code -K = 2} (the smallest non-degenerate cluster count — a single
     * cluster yields no stochastic complexity), {@code -N = 50},
     * {@code epsilon = 0.001}, {@code -I = 0}, Hamming distance and Classic
     * centroids.
     *
     * @return a fresh defaults instance
     */
    public static BootstrapParametersForm defaults() {
        return new BootstrapParametersForm(2, 50, 0.001, 0,
                DistanceType.HAMMING, CentroidType.CLASSIC, false, false);
    }

    /**
     * Builds the {@link BootstrapConfig} for the engine. The number of clusters
     * is {@code bootstrapK} itself — the C parser's {@code +1} reserved an
     * array slot for the optional trashcan, but every Java Partition cluster is
     * a real one; the trial count is {@code max(1, bootstrapSize)}; the
     * per-trial {@link GLAConfig} carries the selected distance/centroid codes
     * and flag values with the heuristic pinned to standard GLA.
     *
     * @param vectorCount
     *            the number of vectors in the loaded dataset, threaded into the
     *            {@link GLAConfig} {@code n} parameter
     * @return the engine configuration derived from this form
     */
    public BootstrapConfig toConfig(int vectorCount) {
        GLAConfig gla = new GLAConfig(
                epsilon, // convergence threshold
                1.8, // pnnThreshold (default)
                1, // heuristic (pinned to standard GLA, PRD §10.0 decision 3)
                1, // alternateMode (default)
                centroidType.code(), // centroid type from the select
                0, // maxIter (use default)
                1000, // safetyLimit
                0, // iterBase
                vectorCount, // n: total vectors
                20, // kstopwhen (-S flag)
                5, // kcStopWhen (-W flag)
                classWeights, // use class weights or uniform
                false, // rounded (fractional centroids by default)
                jeffreysPrior, // use Jeffreys prior for stochastic complexity
                false, // trashcan (disabled by default)
                false, // analyseMissing (disabled by default)
                false, // logCentroids (disabled by default)
                0.0, // firstD (no initial distance)
                false, // bestCodeLength (false by default)
                distanceType.code(), // distance type from the select
                1, // heuristicCount (default)
                false, // filterExactK (disabled by default)
                false, // requireBetter (disabled by default)
                false, // lsCycler (disabled by default)
                false, // lsAdaptive (disabled by default)
                false, // decreasingEpsilon (no decreasing mode, PRD §10.2)
                true, // alternateWorstMatch (default per C vars.c)
                false // alternateEmptyCellFix
        );
        return new BootstrapConfig(bootstrapK,
                Math.max(1, bootstrapSize), bootstrapI, gla);
    }

    /**
     * Validates the form: {@code bootstrapK >= 1}, epsilon in the open interval
     * {@code (0, 0.5)} and {@code bootstrapI >= 0}. Used to gate the Run
     * button.
     *
     * @return {@code true} when all fields hold usable values
     */
    public boolean isValid() {
        return bootstrapK >= 1 && epsilon > 0.0 && epsilon < 0.5
                && bootstrapI >= 0;
    }
}
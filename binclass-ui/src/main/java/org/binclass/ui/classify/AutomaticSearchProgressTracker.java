/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify;

import org.binclass.algorithms.gla.GLAConfig;
import org.jspecify.annotations.NullMarked;

/**
 * Computes a determinate progress fraction for an <em>automatic</em> search,
 * whose true end cluster count is only discovered while the scan runs.
 * <p>
 * {@code AutomaticSearch} stops after {@code kstopwhen} consecutive k-values
 * without SC improvement and then ping-pong rescans lower k values, so the
 * fraction of work done cannot be known up front. This tracker gives the bar an
 * initial guess — the configured {@code kstopwhen} — grows its assumed endpoint
 * when a new best partition reveals a higher cluster count
 * ({@code bestK + kstopwhen}), and never reports a shrinking position even when
 * lower k values are revisited.
 * </p>
 * <p>
 * The class is UI-free and single-threaded per search: exactly one view model
 * owns no more than one tracker instance across sequential runs.
 * </p>
 */
@NullMarked
public final class AutomaticSearchProgressTracker {

    /**
     * Absolute endpoint cap: cluster counts beyond the number of (distinct)
     * vectors never change the achievable classification, so the assumed
     * endpoint is capped at that value. Must stay positive; {@code 1} is used
     * for degenerate/unknown vector sets.
     */
    private final int vectorCap;

    /** Assumed endpoint of the scan; only ever grows (see {@link #extend}). */
    private int expectedMaxK;

    /** Last reported fraction; positions never decrease (ping-pong phases). */
    private double lastFraction;

    /**
     * Steps without improvement after which the engine stops; doubles as the
     * margin added to a new best cluster count when extending. Falls back to
     * {@link GLAConfig#DEFAULT}'s {@code kstopwhen} when unconfigured.
     */
    private final int stopBound;

    /**
     * Creates a tracker for one automatic search run.
     *
     * @param kStopWhenConfigured
     *            the configured {@code -S} value; values {@code <= 0} mean
     *            "unbounded" and fall back to the engine's default stop step
     *            count ({@link GLAConfig#DEFAULT})
     * @param uniqueVectorCount
     *            the loaded dataset's distinct-vector count, used as the hard
     *            endpoint cap (values {@code <= 0} degrade the cap to a single
     *            k rather than dividing by zero)
     */
    public AutomaticSearchProgressTracker(int kStopWhenConfigured,
            int uniqueVectorCount) {
        this.stopBound = kStopWhenConfigured > 0
                ? kStopWhenConfigured
                : GLAConfig.DEFAULT.kstopwhen();
        this.vectorCap = Math.max(1, uniqueVectorCount);
        this.expectedMaxK = Math.min(Math.max(2, stopBound), vectorCap);
    }

    /**
     * Reports the progress fraction for a just-evaluated cluster count. The
     * value is clamped to {@code [lastFraction, 1]}: revisiting lower k values
     * during ping-pong enhancements must never rewind the bar.
     *
     * @param k
     *            the cluster count the engine has just evaluated
     * @return the monotonic progress fraction in {@code [0, 1]}
     */
    public double position(int k) {
        double raw = Math.min(1.0, (double) k / expectedMaxK);
        lastFraction = Math.max(lastFraction, raw);
        return lastFraction;
    }

    /**
     * Extends the assumed endpoint after a new best partition arrives at
     * {@code bestK}: the scan is presumed to continue for another full stop
     * margin beyond the best count, capped at the vector count. The endpoint
     * never shrinks, so a lower-k best found in a later ping-pong pass leaves
     * the bar as it was.
     *
     * @param bestK
     *            the current lowest-SC cluster count carried by the new best
     *            partition snapshot
     */
    public void extend(int bestK) {
        int grown = Math.min(bestK + stopBound, vectorCap);
        expectedMaxK = Math.max(expectedMaxK, grown);
    }

    /**
     * Returns the assumed endpoint of the scan in cluster counts. Exposed for
     * diagnostics and tests; the view binds only to {@link #position}.
     *
     * @return the current assumed endpoint (never below its initial value)
     */
    public int expectedMaxK() {
        return expectedMaxK;
    }
}
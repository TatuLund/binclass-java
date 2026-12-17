/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.binclass.algorithms.gla.GLAConfig;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link AutomaticSearchProgressTracker}: the initial endpoint
 * guess, the vector-count cap, growth on new best partitions, and monotonicity
 * across ping-pong rescans of lower k values.
 */
class AutomaticSearchProgressTrackerTest {

    @Test
    void initialEndpointIsTheStopMarginGuess() {
        AutomaticSearchProgressTracker tracker = new AutomaticSearchProgressTracker(
                20, 4000);
        assertEquals(20, tracker.expectedMaxK());
    }

    @Test
    void unconfiguredStopFallsBackToEngineDefault() {
        // -S <= 0 means "unbounded"; the tracker must not use zero or a huge
        // number but GLAConfig.DEFAULT's kstopwhen step margin instead.
        AutomaticSearchProgressTracker tracker = new AutomaticSearchProgressTracker(
                0, 4000);
        assertEquals(GLAConfig.DEFAULT.kstopwhen(), tracker.expectedMaxK());
    }

    @Test
    void initialEndpointIsCappedByTheVectorCount() {
        AutomaticSearchProgressTracker tracker = new AutomaticSearchProgressTracker(
                20, 5);
        assertEquals(5, tracker.expectedMaxK());
        // The first k already reaches the capped endpoint's fraction.
        assertTrue(tracker.position(1) >= 0.19 && tracker.position(1) < 0.21,
                "fraction should reflect k=1 of a 5-k endpoint");
    }

    @Test
    void extendGrowsTheEndpointByTheStopMarginUnderTheCap() {
        AutomaticSearchProgressTracker tracker = new AutomaticSearchProgressTracker(
                20, 4000);
        // A new best at k=35 presumes the scan continues for another 20 steps.
        tracker.extend(35);
        assertEquals(55, tracker.expectedMaxK());
    }

    @Test
    void extendNeverExceedsTheVectorCountOrShrinksTheEndpoint() {
        AutomaticSearchProgressTracker tracker = new AutomaticSearchProgressTracker(
                20, 60);
        tracker.extend(50);
        assertEquals(60, tracker.expectedMaxK(),
                "endpoint must be capped at the unique-vector count");
        // A lower-k best found in a later ping-pong pass must not shrink it.
        tracker.extend(3);
        assertEquals(60, tracker.expectedMaxK());
    }

    @Test
    void positionNeverDecreasesWhenLowerKValuesAreRevisited() {
        AutomaticSearchProgressTracker tracker = new AutomaticSearchProgressTracker(
                20, 4000);
        double high = tracker.position(19);
        double revisited = tracker.position(2);
        assertEquals(high, revisited,
                "ping-pong rescans must not rewind the progress bar");
    }

    @Test
    void positionStaysWithinUnitInterval() {
        AutomaticSearchProgressTracker tracker = new AutomaticSearchProgressTracker(
                20, 4000);
        for (int k = 1; k <= 10_000; k++) {
            double fraction = tracker.position(k);
            assertTrue(fraction >= 0.0 && fraction <= 1.0,
                    "fraction must stay in [0,1] but was " + fraction);
        }
        assertEquals(1.0, tracker.position(Integer.MAX_VALUE));
    }

    @Test
    void progressAdvancesAsKAdvancesBeforeAnyNewBest() {
        AutomaticSearchProgressTracker tracker = new AutomaticSearchProgressTracker(
                20, 4000);
        double first = tracker.position(1);
        double second = tracker.position(2);
        assertEquals(1.0 / 20, first, 1e-9);
        assertEquals(2.0 / 20, second, 1e-9);
    }

    @Test
    void endpointGrowthMakesSubsequentFractionsSmallerNotBackwards() {
        AutomaticSearchProgressTracker tracker = new AutomaticSearchProgressTracker(
                20, 4000);
        tracker.position(20); // fraction 1.0 against the initial guess
        tracker.extend(35);
        // The endpoint grew to 55; a later per-k event must still report the
        // higher of old and new positions (never rewinding).
        assertEquals(1.0, tracker.position(21));
        tracker.position(55);
        assertEquals(1.0, tracker.position(55));
    }
}
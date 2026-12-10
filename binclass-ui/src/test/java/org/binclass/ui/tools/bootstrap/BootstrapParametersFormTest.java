/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.binclass.algorithms.bootstrap.BootstrapConfig;
import org.binclass.algorithms.gla.GLAConfig;
import org.binclass.ui.classify.CentroidType;
import org.binclass.ui.classify.DistanceType;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link BootstrapParametersForm} (PRD §10.2): the form maps to
 * the engine configuration with k = K (the C parser's {@code +1} was a
 * trashcan-slot offset the Java engine does not need), a trial count clamped to
 * at least one, propagated distance/centroid codes and flags, and a heuristic
 * pinned to standard GLA.
 */
class BootstrapParametersFormTest {

    @Test
    void defaultsMatchCommandDefaults() {
        BootstrapParametersForm form = BootstrapParametersForm.defaults();

        // K defaults to the smallest non-degenerate cluster count.
        assertEquals(2, form.bootstrapK());
        assertEquals(50, form.bootstrapSize());
        assertEquals(0.001, form.epsilon(), 1e-12);
        assertEquals(0, form.bootstrapI());
        assertEquals(DistanceType.HAMMING, form.distanceType());
        assertEquals(CentroidType.CLASSIC, form.centroidType());
        assertFalse(form.jeffreysPrior());
        assertFalse(form.classWeights());
        assertTrue(form.isValid());
    }

    @Test
    void toConfigUsesKDirectlyAndClampedTrialCount() {
        BootstrapParametersForm form = new BootstrapParametersForm(4, 10,
                0.01, 3, DistanceType.HAMMING, CentroidType.CLASSIC, false,
                false);

        BootstrapConfig config = form.toConfig(42);

        // k = K 1:1 — no trashcan slot is reserved in Java partitions.
        assertEquals(4, config.k());
        assertEquals(10, config.numTrials());
        assertEquals(3, config.resampleCount());
    }

    @Test
    void toConfigClampsZeroTrialCountToOne() {
        BootstrapParametersForm form = new BootstrapParametersForm(1, 0,
                0.001, 0, DistanceType.HAMMING, CentroidType.CLASSIC, false,
                false);

        assertEquals(1, form.toConfig(10).numTrials());
    }

    @Test
    void toConfigPropagatesDistanceCentroidAndFlagCodes() {
        BootstrapParametersForm form = new BootstrapParametersForm(1, 5,
                0.05, 2, DistanceType.L2_EUCLIDEAN, CentroidType.SRAND, true,
                true);

        GLAConfig gla = form.toConfig(7).glaConfig();

        assertEquals(DistanceType.L2_EUCLIDEAN.code(), gla.distanceType());
        assertEquals(CentroidType.SRAND.code(), gla.centroidType());
        assertTrue(gla.jeffreysPrior());
        assertTrue(gla.weights());
        assertEquals(7, gla.n());
        assertEquals(0.05, gla.epsilon(), 1e-12);
    }

    @Test
    void toConfigPinsHeuristicToStandardGla() {
        BootstrapParametersForm form = new BootstrapParametersForm(1, 5,
                0.001, 0, DistanceType.HAMMING, CentroidType.CLASSIC, false,
                false);

        assertEquals(1, form.toConfig(10).glaConfig().heuristic());
        // No decreasing-epsilon mode in the bootstrap form.
        assertFalse(form.toConfig(10).glaConfig().decreasingEpsilon());
    }

    @Test
    void validationGatesRun() {
        assertFalse(new BootstrapParametersForm(0, 10, 0.001, 0,
                DistanceType.HAMMING, CentroidType.CLASSIC, false, false)
                .isValid(), "bootstrap K must be at least 1");
        assertFalse(new BootstrapParametersForm(1, 10, 0.0, 0,
                DistanceType.HAMMING, CentroidType.CLASSIC, false, false)
                .isValid(), "epsilon must be strictly positive");
        assertFalse(new BootstrapParametersForm(1, 10, 0.6, 0,
                DistanceType.HAMMING, CentroidType.CLASSIC, false, false)
                .isValid(), "epsilon must stay below 0.5");
        assertFalse(new BootstrapParametersForm(1, 10, 0.001, -1,
                DistanceType.HAMMING, CentroidType.CLASSIC, false, false)
                .isValid(), "resampling count must not be negative");
    }
}
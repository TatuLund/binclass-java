/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.semicumulative;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.binclass.algorithms.gla.GLAConfig;

/**
 * Unit tests for {@link SemiCumulativeParametersForm}, covering the
 * flag-to-config translation for join-GLA described in
 * {@code docs/WebUI.PRD.md} §6.2 — rounded binary centroids,
 * {@code heuristicCount = joinTarget}, and a bare PNN merge threshold from
 * {@code -T}.
 */
class SemiCumulativeParametersFormTest {

    @Test
    void defaultsMatchJoinGlaDefaults() {
        SemiCumulativeParametersForm form = SemiCumulativeParametersForm
                .defaults();

        assertEquals("", form.filebase());
        assertFalse(form.useAbsMatch());
        assertEquals(GLAConfig.DEFAULT.epsilon(), form.epsilon());
        assertFalse(form.jeffreysPrior());
        assertEquals(2, form.joinTarget());
        // C vars.c initialises gla_treshold to 1.1.
        assertEquals(1.1, form.glaThreshold());
    }

    @Test
    void toConfigSetsVectorCount() {
        GLAConfig config = SemiCumulativeParametersForm.defaults()
                .toConfig(128);

        assertEquals(128, config.n());
    }

    @Test
    void toConfigDoesNotRoundCentroids() {
        // C's rounded_centroids defaults to FALSE and is only enabled by the
        // -R flag, which sclassify does not expose.
        GLAConfig config = SemiCumulativeParametersForm.defaults().toConfig(32);

        assertFalse(config.rounded());
    }

    @Test
    void toConfigMapsJoinTargetToHeuristicCount() {
        SemiCumulativeParametersForm form = new SemiCumulativeParametersForm(
                "test", false, 0.1, false, false, 5, 1.1);

        GLAConfig config = form.toConfig(32);

        assertEquals(5, config.heuristicCount());
    }

    @Test
    void toConfigMapsGlaThresholdToPnnThreshold() {
        SemiCumulativeParametersForm form = new SemiCumulativeParametersForm(
                "test", false, 0.1, false, false, 2, 2.5);

        GLAConfig config = form.toConfig(32);

        assertEquals(2.5, config.pnnThreshold());
    }

    @Test
    void toConfigCarriesFlagsThrough() {
        SemiCumulativeParametersForm form = new SemiCumulativeParametersForm(
                "test", true, 0.1, false, true, 3, 1.5);

        GLAConfig config = form.toConfig(32);

        assertEquals(0.1, config.epsilon());
        assertTrue(config.jeffreysPrior());
    }

    @Test
    void toConfigValidatesEpsilon() {
        SemiCumulativeParametersForm form = new SemiCumulativeParametersForm(
                "test", false, 0.6, false, false, 2, 1.0);

        assertThrows(IllegalArgumentException.class, () -> form.toConfig(10));
    }

    @Test
    void decreasingEpsilonSkipsValidation() {
        SemiCumulativeParametersForm form = new SemiCumulativeParametersForm(
                "test", false, 0.6, true, false, 2, 1.1);

        // A bare decreasing-epsilon value passes validation unchanged.
        assertEquals(0.6, form.toConfig().epsilon());
    }

    @Test
    void isValidEpsilonRespectsDecreasingMode() {
        assertTrue(SemiCumulativeParametersForm.defaults().isValidEpsilon());

        SemiCumulativeParametersForm outOfRange = new SemiCumulativeParametersForm(
                "test", false, 0.9, false, false, 2, 1.0);
        assertFalse(outOfRange.isValidEpsilon());

        SemiCumulativeParametersForm bareOut = new SemiCumulativeParametersForm(
                "test", false, 0.9, true, false, 2, 1.0);
        assertTrue(bareOut.isValidEpsilon());
    }

    @Test
    void isValidRequiresJoinTargetAtLeastTwo() {
        assertTrue(SemiCumulativeParametersForm.defaults().isValid());

        SemiCumulativeParametersForm lowTarget = new SemiCumulativeParametersForm(
                "test", false, 0.1, false, false, 1, 1.1);
        assertFalse(lowTarget.isValid());
    }

    @Test
    void toConfigValidatesGlaThresholdAboveOne() {
        // C parse_sclassify rejects -T values that are not > 1.0.
        SemiCumulativeParametersForm tooLow = new SemiCumulativeParametersForm(
                "test", false, 0.1, false, false, 2, 1.0);

        assertThrows(IllegalArgumentException.class,
                () -> tooLow.toConfig(10));
    }

    @Test
    void isValidRequiresGlaThresholdAboveOne() {
        SemiCumulativeParametersForm tooLow = new SemiCumulativeParametersForm(
                "test", false, 0.1, false, false, 2, 0.5);
        assertFalse(tooLow.isValid());
    }
}

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.fastclassify;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.binclass.algorithms.gla.GLAConfig;
import org.binclass.algorithms.gla.SplitGLA;

/**
 * Unit tests for {@link FastClassifyParametersForm}, covering the
 * flag-to-config translation for split-GLA described in
 * {@code docs/WebUI.PRD.md} §7.2 — the {@code -S} SC-stagnation threshold, a bare
 * epsilon range check, and the jeffreys prior flag.
 */
class FastClassifyParametersFormTest {

    @Test
    void defaultsMatchSplitGlaDefaults() {
        FastClassifyParametersForm form = FastClassifyParametersForm.defaults();

        assertEquals("", form.filebase());
        assertFalse(form.useAbsMatch());
        assertEquals(SplitGLA.DEFAULT_KSTOPWHEN, form.kStopWhen());
        assertFalse(form.jeffreysPrior());
        assertEquals(GLAConfig.DEFAULT.epsilon(), form.epsilon());
    }

    @Test
    void toConfigSetsVectorCount() {
        GLAConfig config = FastClassifyParametersForm.defaults().toConfig(128);

        assertEquals(128, config.n());
    }

    @Test
    void toConfigUsesFractionalCentroids() {
        // C's split-GLA clusters with fractional mean centroids; rounded
        // centroids produced log2(0) codelength infinities that stalled the
        // GLA refinement on noisy data (one dominant class + small leftovers).
        GLAConfig config = FastClassifyParametersForm.defaults().toConfig(32);

        assertFalse(config.rounded());
    }

    @Test
    void toConfigMapsKStopWhenToStagnationThreshold() {
        FastClassifyParametersForm form = new FastClassifyParametersForm(
                "test", false, 8, false, 0.1);

        GLAConfig config = form.toConfig(32);

        // C's -S is the "stop if no improvement in XX classes" counter;
        // Split-GLA reads it from kstopwhen and keeps kcStopWhen in sync.
        assertEquals(8, config.kstopwhen());
        assertEquals(8, config.kcStopWhen());
    }

    @Test
    void toConfigCarriesFlagsThrough() {
        FastClassifyParametersForm form = new FastClassifyParametersForm(
                "test", true, 5, true, 0.1);

        GLAConfig config = form.toConfig(32);

        assertEquals(0.1, config.epsilon());
        assertTrue(form.useAbsMatch());
        assertTrue(config.jeffreysPrior());
    }

    @Test
    void toConfigValidatesEpsilon() {
        FastClassifyParametersForm form = new FastClassifyParametersForm(
                "test", false, 5, false, 0.6);

        assertThrows(IllegalArgumentException.class, () -> form.toConfig(10));
    }

    @Test
    void isValidEpsilonRespectsRange() {
        assertTrue(FastClassifyParametersForm.defaults().isValidEpsilon());

        FastClassifyParametersForm outOfRange = new FastClassifyParametersForm(
                "test", false, 5, false, 0.9);
        assertFalse(outOfRange.isValidEpsilon());
    }

    @Test
    void isValidRequiresKStopAtLeastTwo() {
        assertTrue(FastClassifyParametersForm.defaults().isValid());

        FastClassifyParametersForm low = new FastClassifyParametersForm(
                "test", false, 1, false, 0.1);
        assertFalse(low.isValid());
    }
}

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.mixture;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link MixtureParametersForm}, covering the flag-to-parameter
 * translation for EM mixture fitting described in {@code docs/WebUI.PRD.md}
 * §9.2 — the {@code -k}+1 initial-centroid mapping, the {@code -s}
 * sample-mixture default, and epsilon validation.
 */
class MixtureParametersFormTest {

    @Test
    void defaultsMatchMixtureDefaults() {
        MixtureParametersForm form = MixtureParametersForm.defaults();

        assertEquals("", form.filebase());
        assertEquals(0.001, form.epsilon());
        assertEquals(2, form.mixtureClasses());
        assertEquals(2, form.sampleMixture());
        assertFalse(form.jeffreysPrior());
    }

    @Test
    void numComponentsMapsKToOneBasedCount() {
        MixtureParametersForm form = new MixtureParametersForm(
                "test", 0.001, 2, 2, false);

        // -k = 2 maps to a one-based internal count of three.
        assertEquals(3, form.numComponents());
    }

    @Test
    void numComponentsClampsToTwo() {
        MixtureParametersForm form = new MixtureParametersForm(
                "test", 0.001, 1, 2, false);

        // -k = 1 maps to two; the minimum initial centroid count.
        assertEquals(2, form.numComponents());
    }

    @Test
    void componentsUsesSampleMixtureWhenPositive() {
        MixtureParametersForm form = new MixtureParametersForm(
                "test", 0.001, 3, 4, false);

        assertEquals(4, form.components());
    }

    @Test
    void componentsDefaultsToTwoForZeroSampleMixture() {
        MixtureParametersForm form = new MixtureParametersForm(
                "test", 0.001, 2, 0, false);

        assertEquals(2, form.components());
    }

    @Test
    void isValidTrueForDefaults() {
        assertTrue(MixtureParametersForm.defaults().isValid());
    }

    @Test
    void isValidRejectsEpsilonAtLowerBound() {
        MixtureParametersForm form = new MixtureParametersForm(
                "test", 0.0, 2, 2, false);

        assertFalse(form.isValid());
    }

    @Test
    void isValidRejectsEpsilonAtUpperBound() {
        MixtureParametersForm form = new MixtureParametersForm(
                "test", 0.5, 2, 2, false);

        assertFalse(form.isValid());
    }

    @Test
    void isValidRejectsNonPositiveCounts() {
        MixtureParametersForm form = new MixtureParametersForm(
                "test", 0.1, 1, 0, false);

        assertFalse(form.isValid());
    }
}

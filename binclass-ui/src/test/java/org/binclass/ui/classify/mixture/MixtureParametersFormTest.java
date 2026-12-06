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
 * §9.2 — the C {@code -k} component mapping ({@code -k} states the number of
 * components directly), the {@code -s} EM-repetition count, and epsilon
 * validation.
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
    void numComponentsUsesRawKValue() {
        MixtureParametersForm form = new MixtureParametersForm(
                "test", 0.001, 2, 2, false);

        // C stores mixture_classes = -k + 1 but its EM loop uses
        // mixture_classes - 1 = -k components, so -k = 2 yields two
        // components.
        assertEquals(2, form.numComponents());
    }

    @Test
    void numComponentsClampsToOne() {
        MixtureParametersForm form = new MixtureParametersForm(
                "test", 0.001, 0, 2, false);

        // A nonsensical -k = 0 clamps to a single component.
        assertEquals(1, form.numComponents());
    }

    @Test
    void trialsUsesSampleMixtureWhenPositive() {
        MixtureParametersForm form = new MixtureParametersForm(
                "test", 0.001, 3, 4, false);

        // -s = 4 runs four EM repetitions, mirroring the C robustness test.
        assertEquals(4, form.trials());
    }

    @Test
    void trialsDefaultsToOneForZeroSampleMixture() {
        MixtureParametersForm form = new MixtureParametersForm(
                "test", 0.001, 2, 0, false);

        // Without -s the C code runs a single fit.
        assertEquals(1, form.trials());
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

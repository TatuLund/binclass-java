/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.mixture;

import org.jspecify.annotations.NullMarked;

/**
 * Immutable snapshot of every raw value the Mixture Classifier (EM) form
 * exposes, plus the logic that turns it into the parameters consumed by
 * {@link org.binclass.algorithms.classify.MixtureClassifier#applyMixtureClassifier}.
 * <p>
 * Mirrors the flag-to-control mapping in {@code docs/WebUI.PRD.md} §9.2 and the
 * original C {@code parse_mixture()} in {@code parser.c}: {@code -k} is the
 * number of mixture classes — C stores {@code mixture_classes = k + 1} and its
 * EM loop then uses {@code mixture_classes - 1 = k} components, so this port
 * passes {@code k} directly — {@code -s} sample mixture selects the number of
 * EM trial repetitions (the fit with the highest likelihood wins, mirroring the
 * C robustness test), and {@code -E} epsilon is validated in the open interval
 * {@code (0, 0.5)}. The record holds only plain field values so it can be unit
 * tested in isolation.
 * </p>
 */
@NullMarked
public record MixtureParametersForm(
        /** Filebase (or generated name) of the uploaded data files. */
        String filebase,
        /**
         * Convergence threshold ({@code -E}); validated in {@link #isValid()}.
         */
        double epsilon,
        /**
         * Number of mixture classes ({@code -k}). In the original C code this
         * is the number of clusters produced by the EM fit.
         */
        int mixtureClasses,
        /**
         * Sample mixture / number of EM trial repetitions ({@code -s}). The fit
         * with the highest likelihood is kept, mirroring the C robustness test.
         */
        int sampleMixture,
        /** Use Jeffreys prior for stochastic complexity ({@code -J}). */
        boolean jeffreysPrior) {

    /**
     * Returns the default form values matching the mixture command defaults:
     * {@code epsilon = 0.001}, two mixture classes and two EM components.
     *
     * @return a fresh defaults instance with an empty filebase
     */
    public static MixtureParametersForm defaults() {
        return new MixtureParametersForm(
                "",
                0.001,
                2,
                2,
                false);
    }

    /**
     * Returns the number of mixture components (clusters) used for the EM fit.
     * Mirrors the original C code, where {@code -k} states the number of
     * classes: C stores {@code mixture_classes = k + 1} and its EM loop uses
     * {@code mixture_classes - 1 = k} components (see the {@code for
     * (j = 1; j < m; ...)} loops in {@code mixture.c}), so this port passes the
     * raw {@code -k} value directly.
     *
     * @return the component count, never below one
     */
    public int numComponents() {
        return Math.max(1, mixtureClasses());
    }

    /**
     * Returns the number of EM trial repetitions. The original C code runs the
     * EM fit {@code sample_mixture} times (each with fresh random
     * initialization) and keeps the fit with the highest likelihood; this port
     * mirrors that selection.
     *
     * @return the number of EM fits to run, never below one
     */
    public int trials() {
        return Math.max(1, sampleMixture());
    }

    /**
     * Validates the form: epsilon must lie in the open interval
     * {@code (0, 0.5)} and every count must be positive. Used to gate the Run
     * button.
     *
     * @return {@code true} when all fields hold usable values
     */
    public boolean isValid() {
        return epsilon > 0.0 && epsilon < 0.5
                && mixtureClasses() >= 1
                && sampleMixture() >= 1;
    }
}

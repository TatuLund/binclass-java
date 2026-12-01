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
 * {@code MixtureCommand} parsing: {@code -k} mixture classes map to the initial
 * centroid count with a one-based internal offset, {@code -s} sample mixture
 * selects the number of EM components (defaulting to two), and {@code -E}
 * epsilon is validated in the open interval {@code (0, 0.5)}. The record holds
 * only plain field values so it can be unit tested in isolation.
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
         * Number of mixture classes ({@code -k}). Maps to a one-based internal
         * count.
         */
        int mixtureClasses,
        /** Sample mixture / number of EM components ({@code -s}). */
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
     * Returns the number of mixture components used to seed the initial
     * centroids. Mirrors {@code MixtureCommand}, which adds one to the raw
     * {@code -k} value and clamps the result to at least two.
     *
     * @return the initial centroid count, never below two
     */
    public int numComponents() {
        int k = mixtureClasses() + 1;
        return Math.max(2, k);
    }

    /**
     * Returns the number of EM components passed to the classifier. Mirrors
     * {@code MixtureCommand}, which uses {@code -s} when positive and falls
     * back to two otherwise.
     *
     * @return the number of mixture components, never below one
     */
    public int components() {
        return sampleMixture() > 0 ? sampleMixture() : 2;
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

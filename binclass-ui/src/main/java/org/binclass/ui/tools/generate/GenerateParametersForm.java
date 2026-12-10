/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.generate;

import org.jspecify.annotations.NullMarked;

/**
 * Immutable snapshot of every raw value the Data Generator form exposes.
 * <p>
 * Mirrors the flag-to-control mapping in {@code docs/WebUI.PRD.md} §14.2:
 * {@code -v} is the required vector count (validated in {@link #isValid()} to
 * the inclusive range [{@value #MIN_VECS}, {@value #MAX_VECS}]), {@code -u}
 * toggles the algorithm-side {@code uniqueVectors} deduplication and {@code -G}
 * selects the generator (1 = RAND, 2 = MARKOV, 3 = BERN). The CLI-only
 * {@code -o} output flag is replaced by the download control and has no UI
 * counterpart. Mirrors {@code BootstrapParametersForm} /
 * {@code MixtureParametersForm}.
 * </p>
 */
@NullMarked
public record GenerateParametersForm(
        /**
         * Number of vectors to generate ({@code -v}); validated in
         * {@link #isValid()} to {@code [1, 10000]}.
         */
        int vecsToGen,
        /**
         * Drop duplicate vectors ({@code -u}); passed straight through to the
         * {@code DataGenerator} overloads.
         */
        boolean uniqueVectors,
        /**
         * Generator type ({@code -G}); validated in {@link #isValid()} to
         * {@code {1, 2, 3}}.
         */
        int dataGenType) {

    /** RAND — random binary vectors from the reference set length. */
    public static final int GENERATOR_RAND = 1;
    /** MARKOV — Markov chain sequences learned from the reference set. */
    public static final int GENERATOR_MARKOV = 2;
    /** BERN — Bernoulli model fitted to the reference set. */
    public static final int GENERATOR_BERN = 3;

    /** Smallest accepted vector count. */
    public static final int MIN_VECS = 1;
    /** Largest accepted vector count (§14.2 caps the preview at 10000). */
    public static final int MAX_VECS = 10000;

    /**
     * Returns the default form values matching the generate command defaults:
     * no vector count yet (the field is required) and RAND generation without
     * deduplication.
     *
     * @return a fresh defaults instance
     */
    public static GenerateParametersForm defaults() {
        return new GenerateParametersForm(0, false, GENERATOR_RAND);
    }

    /**
     * Validates the form: {@code vecsToGen} lies in the inclusive range
     * {@code [1, 10000]} and {@code dataGenType} is one of {@code {1, 2, 3}}.
     * Used to gate the Run button.
     *
     * @return {@code true} when all fields hold usable values
     */
    public boolean isValid() {
        return vecsToGen >= MIN_VECS && vecsToGen <= MAX_VECS
                && dataGenType >= GENERATOR_RAND
                && dataGenType <= GENERATOR_BERN;
    }

    /**
     * Returns the generator's public name ({@code RAND}, {@code MARKOV} or
     * {@code BERN}) used in the summary text and the radio-button labels.
     *
     * @return the generator label for this form's {@code -G} code
     */
    public String generatorName() {
        return switch (dataGenType) {
        case GENERATOR_MARKOV -> "MARKOV";
        case GENERATOR_BERN -> "BERN";
        default -> "RAND";
        };
    }
}
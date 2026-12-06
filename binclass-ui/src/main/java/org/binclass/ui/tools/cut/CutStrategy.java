/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.cut;

import org.jspecify.annotations.NullMarked;

/**
 * The mutually exclusive intersection strategies offered by the Cut / Interval
 * Analysis view. Exactly one strategy is active at a time, so the form exposes
 * a single select control instead of three independent checkboxes whose
 * combinations would need extra validation.
 * <p>
 * {@link #STANDARD} corresponds to running the analysis with no CLI flag set,
 * matching the historical fallback of the Cut command; the remaining entries
 * map to the {@code -r}, {@code -s} and {@code -m} switches. Each entry's
 * display text is its {@link #toString()}.
 * </p>
 */
@NullMarked
public enum CutStrategy {

    /** No CLI flag: the standard interval analysis. */
    STANDARD("Standard interval analysis"),

    /** Relative / naive intersection ({@code -r}). */
    RELATIVE("Relative interval (-r)"),

    /** Minimal intersection ({@code -s}). */
    MINIMAL("Minimal interval (-s)"),

    /** Maximal intersection ({@code -m}). */
    MAXIMAL("Maximal interval (-m)");

    private final String label;

    CutStrategy(String label) {
        this.label = label;
    }

    /**
     * Returns the human-readable label shown for this strategy in the select.
     */
    @Override
    public String toString() {
        return label;
    }
}
/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.components.graph;

import org.jspecify.annotations.NullMarked;

/**
 * A single point of a chart rendered by the {@link Graph} component: an
 * {@code x} coordinate (a cluster count for SC-vs-k curves) and its measure
 * value {@code y} (the stochastic complexity by default).
 * <p>
 * The x coordinate is a {@code double} so the same model serves curve charts
 * (whole-integer cluster counts, widened automatically) and histogram-style
 * charts whose x values are fractional bin centres. Cluster counts are whole
 * integers while SC values are decimals, and a given {@code k} may have no
 * finite SC (a failed run), so points need not form a contiguous integer range.
 * The explicit pair model captures that directly — the client derives the
 * x-axis range from the data itself and needs no separate "start index".
 * Independent of {@code binclass-algorithms}; the translation layer in
 * {@code binclass-ui} maps an automatic/range/local search result into a list
 * of these records.
 * </p>
 */
@NullMarked
public record GraphPoint(double x, double y) {

    /**
     * Creates a graph point, requiring the SC value to be finite so rendering
     * never has to special-case {@code NaN} / {@code Infinity}.
     *
     * @param x
     *            the x coordinate (cluster count or fractional bin centre)
     * @param y
     *            the stochastic complexity; must be a finite number
     */
    public GraphPoint {
        if (!Double.isFinite(x)) {
            throw new IllegalArgumentException(
                    "GraphPoint x value must be finite");
        }
        if (!Double.isFinite(y)) {
            throw new IllegalArgumentException(
                    "GraphPoint SC value must be finite");
        }
    }
}

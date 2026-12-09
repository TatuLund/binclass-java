/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.bootstrap;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.binclass.algorithms.bootstrap.BootstrapResult;
import org.binclass.components.graph.GraphModel;
import org.binclass.components.graph.GraphPoint;
import org.jspecify.annotations.NullMarked;

/**
 * Translation layer for the Bootstrap Analysis display (PRD §10.3/§10.5).
 * Builds the SC-distribution histogram model from the collected trial SC values
 * and formats the full CLI-equivalent statistical summary shown in
 * {@code #bootstrap-stats}. The engine computes the numbers; this class only
 * shapes them for presentation, following the §1.3 convention that the
 * translation happens in the UI module.
 * <p>
 * Since bootstrap fixes k, the SC-vs-k curve does not apply — the graph shows
 * the distribution of trial SC values as a binned histogram instead.
 * </p>
 */
@NullMarked
@SuppressWarnings("null")
public final class BootstrapViewTranslator {

    /** Maximum number of fixed-width bins in the histogram. */
    static final int MAX_BINS = 10;

    private BootstrapViewTranslator() {
        // Utility class — prevent instantiation.
    }

    /**
     * Bins the collected SC values into a histogram {@link GraphModel}. Non
     * -finite values (e.g. the {@code Double.MAX_VALUE} sentinels degenerate
     * single-cluster trials record) are dropped; the values are binned into at
     * most {@value #MAX_BINS} fixed-width bins over {@code [min, max]} and each
     * bin contributes one {@link GraphPoint} of the rounded bin centre and its
     * count. A degenerate range (all values equal, or a single value) yields a
     * single point; an empty input yields an empty model.
     *
     * @param scValues
     *            the per-trial stochastic-complexity values (must not be null)
     * @return a non-null {@link GraphModel} ready to bind to the Graph
     *         component
     */
    public static GraphModel toHistogramModel(double[] scValues) {
        List<Double> values = new ArrayList<>();
        for (double sc : scValues) {
            if (Double.isFinite(sc)) {
                values.add(sc);
            }
        }
        if (values.isEmpty()) {
            return GraphModel.empty();
        }

        double min = values.get(0);
        double max = values.get(0);
        for (double v : values) {
            if (v < min) {
                min = v;
            }
            if (v > max) {
                max = v;
            }
        }

        // Degenerate range: every value equal — one point over it.
        if (max - min < 1e-12) {
            return new GraphModel(List.of(new GraphPoint(toBinX(min),
                    values.size())));
        }

        double width = (max - min) / MAX_BINS;
        int[] counts = new int[MAX_BINS];
        for (double v : values) {
            int idx = (int) ((v - min) / width);
            if (idx >= MAX_BINS) {
                idx = MAX_BINS - 1;
            }
            counts[idx]++;
        }

        List<GraphPoint> points = new ArrayList<>(MAX_BINS);
        for (int i = 0; i < MAX_BINS; i++) {
            double centre = min + width * (i + 0.5);
            points.add(new GraphPoint(toBinX(centre), counts[i]));
        }
        return new GraphModel(points);
    }

    /**
     * Converts a (possibly fractional) bin centre to the integer x coordinate
     * the shared {@link GraphPoint} model requires, clamping to avoid overflow
     * from the {@code Double.MAX_VALUE} sentinel range.
     *
     * @param value
     *            the bin centre
     * @return the rounded integer x coordinate
     */
    private static int toBinX(double value) {
        return (int) Math.round(Math.clamp(value, Integer.MIN_VALUE,
                Integer.MAX_VALUE));
    }

    /**
     * Formats the full CLI-equivalent statistical summary (PRD §10.3) from the
     * engine's statistics record, JSoup-plain-text friendly (plain lines, no
     * markup):
     * <ul>
     * <li>always: trial count, mean/std/min/max SC;</li>
     * <li>when {@code numTrials > 1}: the trial-vs-SC correlation;</li>
     * <li>when {@code resampleCount > 0}: the resampling count and mean
     * correlation.</li>
     * </ul>
     *
     * @param stats
     *            the engine-computed statistics (must not be null)
     * @return the formatted multi-line summary
     */
    public static String toStatsText(BootstrapResult.Stats stats) {
        StringBuilder text = new StringBuilder();
        text.append("Trials: ").append(stats.numTrials()).append('\n');
        text.append("Mean SC: ").append(format(stats.meanSC())).append('\n');
        text.append("Std Dev: ").append(format(stats.stdDev())).append('\n');
        text.append("Min SC: ").append(format(stats.minSC())).append('\n');
        text.append("Max SC: ").append(format(stats.maxSC()));
        if (stats.numTrials() > 1) {
            text.append("\nCorrelation (trial vs SC): ")
                    .append(format(stats.correlation()));
        }
        if (stats.resampleCount() > 0) {
            text.append("\nNumber of resamplings: ")
                    .append(stats.resampleCount());
            text.append("\nMean correlation: ")
                    .append(format(stats.meanResampleCorrelation()));
        }
        return text.toString();
    }

    /**
     * Formats a double to four decimals with the root locale so the summary is
     * stable across environments.
     *
     * @param value
     *            the value to format
     * @return the formatted string
     */
    private static String format(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }
}
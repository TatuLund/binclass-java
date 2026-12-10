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
 * and shapes the full CLI-equivalent statistical summary for the
 * {@link BootstrapStatsTable} shown in {@code #bootstrap-stats}. The engine
 * computes the numbers; this class only shapes them for presentation, following
 * the §1.3 convention that the translation happens in the UI module.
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
     * -finite values and the engine's {@code Double.MAX_VALUE} sentinel
     * (recorded by degenerate single-cluster trials, which the plain is-finite
     * test would NOT reject) are dropped; the remaining values are binned into
     * at most {@value #MAX_BINS} fixed-width bins over {@code [min, max]} and
     * each bin contributes one {@link GraphPoint} of its real (possibly
     * fractional) bin centre and its count. A degenerate range (all values
     * equal, or a single value) yields a single point; an empty input yields an
     * empty model.
     *
     * @param scValues
     *            the per-trial stochastic-complexity values (must not be null)
     * @return a non-null {@link GraphModel} ready to bind to the Graph
     *         component
     */
    public static GraphModel toHistogramModel(double[] scValues) {
        List<Double> values = new ArrayList<>();
        for (double sc : scValues) {
            // Double.isFinite(MAX_VALUE) is true, so the engine's sentinel
            // must be excluded explicitly; otherwise one sentinel would
            // stretch the bin range to ~1.8e308 and squash every real SC
            // value into the first bin.
            if (Double.isFinite(sc) && sc != Double.MAX_VALUE) {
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
            return new GraphModel(List.of(new GraphPoint(min, values.size())));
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
            points.add(new GraphPoint(centre, counts[i]));
        }
        return new GraphModel(points);
    }

    /**
     * One label/value pair of the statistical summary, rendered as a single row
     * of the {@link BootstrapStatsTable}.
     *
     * @param label
     *            the human-readable statistic name
     * @param value
     *            the formatted statistic value
     */
    public record StatsRow(String label, String value) {
    }

    /**
     * Builds the full CLI-equivalent statistical summary (PRD §10.3) as ordered
     * label/value rows from the engine's statistics record:
     * <ul>
     * <li>always: trial count, mean/std/min/max SC;</li>
     * <li>when {@code numTrials > 1}: the trial-vs-SC correlation;</li>
     * <li>when {@code resampleCount > 0}: the resampling count and mean
     * correlation.</li>
     * </ul>
     *
     * @param stats
     *            the engine-computed statistics (must not be null)
     * @return the ordered summary rows, never null
     */
    public static List<StatsRow> statsRows(BootstrapResult.Stats stats) {
        List<StatsRow> rows = new ArrayList<>(8);
        rows.add(new StatsRow("Trials",
                Integer.toString(stats.numTrials())));
        rows.add(new StatsRow("Mean SC", format(stats.meanSC())));
        rows.add(new StatsRow("Std Dev", format(stats.stdDev())));
        rows.add(new StatsRow("Min SC", format(stats.minSC())));
        rows.add(new StatsRow("Max SC", format(stats.maxSC())));
        if (stats.numTrials() > 1) {
            rows.add(new StatsRow("Correlation (trial vs SC)",
                    format(stats.correlation())));
        }
        if (stats.resampleCount() > 0) {
            rows.add(new StatsRow("Number of resamplings",
                    Integer.toString(stats.resampleCount())));
            rows.add(new StatsRow("Mean correlation",
                    format(stats.meanResampleCorrelation())));
        }
        return List.copyOf(rows);
    }

    /**
     * Formats a double to four decimals with the root locale so the summary is
     * stable across environments.
     *
     * @param value
     *            the value to format
     * @return the formatted string
     */
    static String format(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }
}
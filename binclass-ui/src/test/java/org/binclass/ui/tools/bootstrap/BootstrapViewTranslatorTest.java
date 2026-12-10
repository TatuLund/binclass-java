/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.binclass.algorithms.bootstrap.BootstrapResult.Stats;
import org.binclass.components.graph.GraphModel;
import org.binclass.components.graph.GraphPoint;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link BootstrapViewTranslator}: the SC-distribution histogram
 * must keep real (possibly fractional) bin centres — the C-to-int binning once
 * collapsed a 22.x–23.x distribution onto "k 20–23" — and the statistical
 * summary must list every engine-computed statistic as an ordered label/value
 * row.
 */
class BootstrapViewTranslatorTest {

    @Test
    void histogramKeepsFractionalBinCentres() {
        GraphModel model = BootstrapViewTranslator.toHistogramModel(
                new double[] { 22.2, 22.4, 22.6, 22.8, 22.9, 23.0 });
        List<GraphPoint> points = model.points();
        assertFalse(points.isEmpty(), "a real distribution must bin");
        assertEquals(6.0,
                points.stream().mapToDouble(GraphPoint::y).sum(), 0.0,
                "every value must land in exactly one bin");
        assertTrue(points.stream()
                .allMatch(p -> p.x() >= 22.2 && p.x() <= 23.0),
                "bin centres must stay inside the observed range");
        assertTrue(points.stream().anyMatch(p -> p.x() != Math.rint(p.x())),
                "fractional bin centres must survive, not collapse to ints");
    }

    @Test
    void histogramDropsSentinelValues() {
        GraphModel model = BootstrapViewTranslator.toHistogramModel(
                new double[] { Double.MAX_VALUE, 23.0, 23.0 });
        List<GraphPoint> points = model.points();
        assertEquals(1, points.size(),
                "equal finite values form one degenerate point");
        assertEquals(23.0, points.get(0).x(), 0.0);
        assertEquals(2.0, points.get(0).y(), 0.0);
    }

    @Test
    void histogramHandlesEmptyAndAllSentinelInputs() {
        assertTrue(BootstrapViewTranslator
                .toHistogramModel(new double[] { Double.MAX_VALUE }).points()
                .isEmpty(),
                "all-sentinel input must yield an empty model");
        assertTrue(BootstrapViewTranslator.toHistogramModel(new double[0])
                .points().isEmpty(),
                "empty input must yield an empty model");
    }

    @Test
    void statsRowsCoverAlwaysPresentStatistics() {
        // A single trial with no resampling omits the correlation and
        // resampling rows.
        Stats stats = new Stats(1, 22.5, 0.5, 22.2, 23.0, 0.75, 0, 0.0);
        List<BootstrapViewTranslator.StatsRow> rows = BootstrapViewTranslator
                .statsRows(stats);
        assertEquals(
                List.of("Trials", "Mean SC", "Std Dev", "Min SC", "Max SC"),
                rows.stream().map(BootstrapViewTranslator.StatsRow::label)
                        .toList(),
                "no single trial nor resampling: only the base statistics");
        assertEquals("1", rows.get(0).value());
    }

    @Test
    void statsRowsIncludeCorrelationAndResamplingRows() {
        Stats stats = new Stats(3, 22.5, 0.5, 22.2, 23.0, 0.75, 4, 0.1);
        List<String> labels = BootstrapViewTranslator.statsRows(stats).stream()
                .map(BootstrapViewTranslator.StatsRow::label).toList();
        assertEquals(
                List.of("Trials", "Mean SC", "Std Dev", "Min SC", "Max SC",
                        "Correlation (trial vs SC)", "Number of resamplings",
                        "Mean correlation"),
                labels,
                "multiple trials and resampling add their rows");
    }
}

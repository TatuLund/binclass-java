/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-200
 */
package org.binclass.ui.tools.function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import org.binclass.algorithms.info.InfoFunctions.FunctionResult;
import org.binclass.algorithms.info.InfoFunctions.FunctionRow;
import org.binclass.components.graph.GraphModel;

/**
 * Unit tests for {@link FunctionViewTranslator}: the grid-row conversion keeps
 * one formatted row per curve row, the CSV writer honors the locale's list
 * separator (semicolon for comma-decimal locales like Finnish), and the
 * never-scored sentinel turns into an empty CSV cell or {@code Infinity} in the
 * table.
 */
@SuppressWarnings("null")
class FunctionViewTranslatorTest {

    /** A two-row curve with one unscored measure. */
    private static FunctionResult sample() {
        return new FunctionResult(List.of(
                new FunctionRow(1, 34.43028, 34.43182, Double.MAX_VALUE,
                        30.41145),
                new FunctionRow(2, 30.60989, 31.99123, 29.23456, 28.87654)));
    }

    @Test
    void tableRowsCarryOneFormattedRowPerCurveRow() {
        List<FunctionViewTranslator.FunctionTableRow> rows = FunctionViewTranslator
                .toTableRowList(sample());

        assertEquals(2, rows.size());
        assertEquals(1, rows.get(0).k());
        assertEquals("34.43028", rows.get(0).scUniform());
        assertEquals("Infinity", rows.get(0).shannonEntropy(),
                "the never-scored sentinel renders as Infinity");
        assertEquals("28.87654", rows.get(1).averageCodelength());
    }

    @Test
    void emptyResultYieldsEmptyRowsList() {
        assertTrue(FunctionViewTranslator
                .toTableRowList(FunctionResult.empty()).isEmpty());
    }

    @Test
    void csvUsesCommaListSeparatorForDotDecimalLocale() {
        String csv = new String(FunctionViewTranslator.toCsvBytes(sample(),
                Locale.US), StandardCharsets.UTF_8);

        assertTrue(csv.startsWith("k,SC(uniform),"), csv);
        assertTrue(csv.contains("34.43028"), csv);
    }

    @Test
    void csvUsesSemicolonListSeparatorForCommaDecimalLocale() {
        String csv = new String(FunctionViewTranslator.toCsvBytes(sample(),
                Locale.FRANCE), StandardCharsets.UTF_8);

        assertTrue(csv.startsWith("k;SC(uniform);"), csv);
        // The decimal separator switches to a comma with the locale.
        assertTrue(csv.contains("34,43028"), csv);
    }

    @Test
    void csvLeavesNeverScoredCellEmpty() {
        String csv = new String(
                FunctionViewTranslator.toCsvBytes(sample(), Locale.US),
                StandardCharsets.UTF_8);

        // The k=1 row leaves its Shannon cell empty between two separators.
        assertTrue(csv.contains("34.43182,,30.41145"), csv);
    }

    @Test
    void listSeparatorDerivedFromDecimalSeparator() {
        assertEquals(',', FunctionViewTranslator.csvListSeparator(Locale.US));
        assertEquals(';',
                FunctionViewTranslator.csvListSeparator(Locale.FRANCE));
        assertEquals(';',
                FunctionViewTranslator
                        .csvListSeparator(new Locale.Builder().setLanguage("fi")
                                .setRegion("FI").build()));
    }

    @Test
    void graphModelDropsNeverScoredSentinel() {
        GraphModel model = FunctionViewTranslator.toGraphModel(sample(),
                FunctionRow::shannonEntropy);

        assertEquals(1, model.points().size(),
                "only the scored k = 2 point survives");
        assertEquals(2.0, model.points().get(0).x());
    }
}
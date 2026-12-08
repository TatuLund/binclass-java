/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.function;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.ToDoubleFunction;

import com.opencsv.CSVWriter;
import org.binclass.algorithms.info.InfoFunctions.FunctionResult;
import org.binclass.algorithms.info.InfoFunctions.FunctionRow;
import org.binclass.components.graph.GraphModel;
import org.binclass.components.graph.GraphPoint;

/**
 * Translation layer for the Function Plot display: turns the structured
 * {@link FunctionResult} produced by
 * {@code InfoFunctions.calculateFunctionValues} into the presentation models
 * the view binds — one {@link GraphModel} per measure, a human-readable table
 * text and a CSV byte stream for the download control.
 */
public final class FunctionViewTranslator {

    /** Column headers of the CSV table, in row order. */
    private static final String[] CSV_HEADER = { "k", "SC(uniform)",
            "SC(Jeffreys)", "Shannon entropy", "Codelength" };

    private FunctionViewTranslator() {
        // Utility class — prevent instantiation
    }

    /**
     * Builds a {@link GraphModel} for one measure from the curve rows, pairing
     * each row's cluster count with the extracted measure. Points whose value
     * is non-finite or still the "never scored" sentinel
     * ({@link Double#MAX_VALUE}) are dropped, mirroring
     * {@code GlaViewTranslator.toGraphModel}.
     *
     * @param result
     *            the computed curve rows (must not be {@code null})
     * @param extractor
     *            picks the measure to plot from a row
     * @return a graph model that is always safe to bind; empty when no row
     *         carries a finite value
     */
    public static GraphModel toGraphModel(FunctionResult result,
            ToDoubleFunction<FunctionRow> extractor) {
        List<GraphPoint> points = new ArrayList<>();
        for (FunctionRow row : result.rows()) {
            double value = extractor.applyAsDouble(row);
            if (!Double.isFinite(value) || value == Double.MAX_VALUE) {
                continue;
            }
            points.add(new GraphPoint(row.k(), value));
        }
        return new GraphModel(points);
    }

    /**
     * Renders the curve as a human-readable table: one header row followed by
     * one line per cluster count with the four measures formatted to five
     * decimals, matching the CLI's FUNCTION section precision.
     *
     * @param result
     *            the computed curve rows (must not be {@code null})
     * @return the table text; empty when the result carries no rows
     */
    public static String renderTable(FunctionResult result) {
        if (result.rows().isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(
                "k\tSC(uniform)\tSC(Jeffreys)\tShannon entropy\tCodelength\n");
        for (FunctionRow row : result.rows()) {
            sb.append(String.format(Locale.ROOT, "%d\t%s\t%s\t%s\t%s%n",
                    row.k(), fmt(row.scUniform()), fmt(row.scJeffreys()),
                    fmt(row.shannonEntropy()), fmt(row.averageCodelength())));
        }
        return sb.toString();
    }

    /**
     * Renders the curve as CSV bytes via OpenCSV, carrying header
     * {@code k,SC(uniform),SC(Jeffreys),Shannon entropy,Codelength} and one
     * data row per cluster count. Never-scored measures stream as an empty cell
     * rather than a 309-digit sentinel.
     *
     * @param result
     *            the computed curve rows (must not be {@code null})
     * @return the CSV file content; never {@code null}
     */
    public static byte[] toCsvBytes(FunctionResult result) {
        StringWriter writer = new StringWriter();
        try (CSVWriter csv = new CSVWriter(writer)) {
            csv.writeNext(CSV_HEADER);
            for (FunctionRow row : result.rows()) {
                csv.writeNext(new String[] { String.valueOf(row.k()),
                        csvValue(row.scUniform()), csvValue(row.scJeffreys()),
                        csvValue(row.shannonEntropy()),
                        csvValue(row.averageCodelength()) });
            }
        } catch (IOException e) {
            // StringWriter never throws; keep the compiler happy.
            throw new IllegalStateException("CSV writer failed", e);
        }
        return writer.toString()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /**
     * Formats a measure for CSV: five decimals like the CLI output, or an empty
     * cell when the value was never scored.
     */
    private static String csvValue(double value) {
        if (!Double.isFinite(value) || value == Double.MAX_VALUE) {
            return "";
        }
        return String.format(Locale.ROOT, "%1.5f", value);
    }

    /**
     * Formats a measure for display, rendering the unassigned sentinel as
     * {@code Infinity} exactly like the CLI's FUNCTION section.
     */
    private static String fmt(double value) {
        return value == Double.MAX_VALUE ? "Infinity"
                : String.format(Locale.ROOT, "%1.5f", value);
    }
}
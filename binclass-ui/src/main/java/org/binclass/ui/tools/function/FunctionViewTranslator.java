/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.function;

import java.io.IOException;
import java.io.StringWriter;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.ToDoubleFunction;

import com.opencsv.ICSVWriter;
import com.opencsv.CSVWriterBuilder;
import com.vaadin.flow.server.VaadinServletRequest;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.info.InfoFunctions.FunctionResult;
import org.binclass.algorithms.info.InfoFunctions.FunctionRow;
import org.binclass.components.graph.GraphModel;
import org.binclass.components.graph.GraphPoint;

/**
 * Translation layer for the Function Plot display: turns the structured
 * {@link FunctionResult} produced by
 * {@code InfoFunctions.calculateFunctionValues} into the presentation models
 * the view binds — one {@link GraphModel} per measure, formatted grid rows for
 * the data table and a CSV byte stream for the download control.
 */
@NullMarked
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
     * One display row of the Function Plot data table: the cluster count and
     * the four measures pre-formatted for
     * {@link com.vaadin.flow.component.grid.Grid}, with never-scored measures
     * rendered as the CLI does ({@code Infinity}).
     *
     * @param k
     *            the cluster count of this row
     * @param scUniform
     *            SC (uniform), formatted to five decimals
     * @param scJeffreys
     *            SC (Jeffreys), formatted to five decimals
     * @param shannonEntropy
     *            Shannon entropy, formatted to five decimals
     * @param averageCodelength
     *            codelength, formatted to five decimals
     */
    public record FunctionTableRow(int k, String scUniform,
            String scJeffreys, String shannonEntropy,
            String averageCodelength) {
    }

    /**
     * Converts the curve rows into the formatted, in-memory row list the
     * Function Plot data table ({@link com.vaadin.flow.component.grid.Grid})
     * binds, one display row per cluster count.
     *
     * @param result
     *            the computed curve rows (must not be {@code null})
     * @return an immutable list of grid rows; empty when the result carries no
     *         rows
     */
    public static List<FunctionTableRow> toTableRowList(FunctionResult result) {
        List<FunctionTableRow> rows = new ArrayList<>();
        for (FunctionRow row : result.rows()) {
            rows.add(new FunctionTableRow(row.k(), fmt(row.scUniform()),
                    fmt(row.scJeffreys()), fmt(row.shannonEntropy()),
                    fmt(row.averageCodelength())));
        }
        return List.copyOf(rows);
    }

    /**
     * Renders the curve as CSV bytes via OpenCSV, carrying header
     * {@code k,SC(uniform),SC(Jeffreys),Shannon entropy,Codelength} and one
     * data row per cluster count. Never-scored measures stream as an empty cell
     * rather than a 309-digit sentinel. Numeric cells are formatted with the
     * locale's decimal separator and the columns are written with the locale's
     * list separator, so spreadsheet programs on e.g. Finnish and other
     * comma-decimal locales detect the delimiters and split the data into cells
     * correctly.
     *
     * @param result
     *            the computed curve rows (must not be {@code null})
     * @return the CSV file content; never {@code null}
     */
    public static byte[] toCsvBytes(FunctionResult result) {
        return toCsvBytes(result, Locale.getDefault());
    }

    /**
     * Resolves the locale the CSV export should follow: the end user's
     * preferred locale taken from the current HTTP request's
     * {@code Accept-Language} header, so the export matches the client's
     * spreadsheet conventions (e.g. semicolon-separated cells for a Finnish
     * browser) even when the server JVM runs under a different default locale.
     * Outside an HTTP request — on the CLI, or in browserless tests —
     * {@code VaadinServletRequest.getCurrent()} is {@code null} and the JVM
     * default locale is used instead.
     *
     * @return the user's locale when inside a request,
     *         {@link Locale#getDefault() otherwise}
     */
    public static Locale userLocale() {
        VaadinServletRequest request = VaadinServletRequest.getCurrent();
        @Nullable
        Locale locale = request == null ? null : request.getLocale();
        return locale == null ? Locale.getDefault() : locale;
    }

    /**
     * Locale-aware overload of {@link #toCsvBytes(FunctionResult)}: formats
     * numeric cells with the given locale's decimal separator and writes the
     * rows with the list separator that separates them in that locale, which is
     * what spreadsheet auto-detection on the user's machine expects.
     *
     * @param result
     *            the computed curve rows (must not be {@code null})
     * @param locale
     *            the locale deciding the cell and list formats
     * @return the CSV file content; never {@code null}
     */
    public static byte[] toCsvBytes(FunctionResult result, Locale locale) {
        char listSeparator = csvListSeparator(locale);
        StringWriter writer = new StringWriter();
        try (ICSVWriter csv = new CSVWriterBuilder(writer)
                .withSeparator(listSeparator)
                .withQuoteChar(ICSVWriter.NO_QUOTE_CHARACTER).build()) {
            csv.writeNext(CSV_HEADER);
            for (FunctionRow row : result.rows()) {
                csv.writeNext(new String[] { String.valueOf(row.k()),
                        csvValue(row.scUniform(), locale),
                        csvValue(row.scJeffreys(), locale),
                        csvValue(row.shannonEntropy(), locale),
                        csvValue(row.averageCodelength(), locale) });
            }
        } catch (IOException e) {
            // StringWriter never throws; keep the compiler happy.
            throw new IllegalStateException("CSV writer failed", e);
        }
        return writer.toString()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /**
     * Derives the list separator for one locale: the comma-decimal locales
     * Excel and friends rely on (Finnish, German, French, …) expect a semicolon
     * between columns, while every other locale keeps the standard comma.
     *
     * @param locale
     *            the locale deciding the list separator
     * @return {@code ';'} when the locale's decimal separator is a comma,
     *         {@code ','} otherwise
     */
    static char csvListSeparator(Locale locale) {
        char decimal = DecimalFormatSymbols.getInstance(locale)
                .getDecimalSeparator();
        return decimal == ',' ? ';' : ',';
    }

    /**
     * Formats a measure for CSV with the given locale: five decimals like the
     * CLI output but with the locale's decimal separator, or an empty cell when
     * the value was never scored.
     */
    private static String csvValue(double value, Locale locale) {
        if (!Double.isFinite(value) || value == Double.MAX_VALUE) {
            return "";
        }
        return String.format(locale, "%1.5f", value);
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
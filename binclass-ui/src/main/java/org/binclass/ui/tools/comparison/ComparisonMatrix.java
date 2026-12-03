/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.comparison;

import java.util.ArrayList;
import java.util.List;

import com.vaadin.flow.component.dependency.StyleSheet;
import com.vaadin.flow.component.html.Table;
import com.vaadin.flow.component.html.TableCell;
import com.vaadin.flow.component.html.TableRow;
import com.vaadin.flow.component.shared.Tooltip;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.compare.ComparisonResult;
import org.binclass.algorithms.core.Partition;
import org.binclass.components.report.AffinityMatrix;

/**
 * A styled HTML table that renders the contingency matrix produced by comparing
 * two partitions. Rows are P2 classes and columns are P1 classes, so the grid
 * is {@code rows()} tall and {@code columns()} wide with a numeric header on
 * each axis, a left label column naming each class, and one integer-count cell
 * per cluster pair. The diagonal (row index equals column index) reads as an
 * identity line across the rectangular grid; every non-zero data cell carries
 * an inline background color interpolated across the observed count range so
 * the whole grid reads as a heat map. Zero-count cells are left empty — no
 * background colour and no text — so sparse cells read as blank space.
 */
@NullMarked
@StyleSheet("/comparisonmatrix.css")
public class ComparisonMatrix extends Table {

    /**
     * CSS class applied to the table element for styling and test selection.
     */
    public static final String CLASS_NAME = "comparison-matrix";

    /**
     * Creates an empty comparison matrix carrying its {@code comparison-matrix}
     * class and the {@code compare-matrix} id used by tests. Call
     * {@link #render(ComparisonResult, Partition, Partition)} to populate it.
     */
    public ComparisonMatrix() {
        addClassName(CLASS_NAME);
        setId("compare-matrix");
    }

    /**
     * Renders the contingency grid, clearing any previous content. The matrix
     * is indexed {@code matrix[p2 - 1][p1 - 1]} (P2 class × P1 class) and holds
     * integer counts. Rows are reordered so each P2 class sits near its
     * strongest cross-class P1 partner, dense cells cluster by the identity
     * line instead of scattering, and every non-zero cell is color-coded to the
     * observed count range. Zero-count cells stay empty.
     *
     * @param result
     *            the structured comparison result; may be {@code null} or carry
     *            a zero-size matrix
     * @param partition1
     *            P1, whose clusters supply each column's dominant name tooltip,
     *            or {@code null} to fall back to bare indices
     * @param partition2
     *            P2, whose clusters supply each row's dominant name tooltip, or
     *            {@code null} to fall back to bare indices
     */
    public void render(@Nullable ComparisonResult result,
            @Nullable Partition partition1,
            @Nullable Partition partition2) {
        removeAllRows();
        if (result == null) {
            return;
        }

        int rows = result.rows();
        if (rows <= 0) {
            return;
        }
        int cols = result.columns();
        if (cols <= 0) {
            return;
        }

        // Reorder axes so each class sits near its strongest cross-class
        // partner.
        int[] rowOrder = reorderAxis(rows,
                p2 -> strongestColumn(result, p2, cols));
        int[] colOrder = reorderAxis(cols,
                p1 -> strongestRow(result, p1, rows));

        String[] rowNames = dominantNames(partition2, rows);
        String[] colNames = dominantNames(partition1, cols);

        // Header row: corner cell plus one P1 class per column.
        buildHeaderRow(cols, colOrder, colNames);

        // Body: one P2 class per row with a label and colour-coded cells.
        colorBody(rows, cols, rowOrder, colOrder, result, rowNames);
    }

    /**
     * Permutes the axis so each class is placed next to its strongest
     * cross-class partner. The greedy pass walks classes in order and appends
     * each one after its designated partner from the previous step, keeping the
     * first class at index 0. Deterministic so tests can assert exact cell
     * positions.
     *
     * @param size
     *            number of classes on the axis (1-based)
     * @param partnerOf
     *            maps a class to the class it should sit beside
     * @return a permutation mapping each output position to the 1-based class
     *         at that position, never {@code null}
     */
    private static int[] reorderAxis(int size,
            java.util.function.IntFunction<Integer> partnerOf) {
        if (size <= 0) {
            return new int[0];
        }
        boolean[] placed = new boolean[size + 1];
        List<Integer> order = new ArrayList<>();
        order.add(1);
        placed[1] = true;
        for (int cls = 2; cls <= size; cls++) {
            if (placed[cls]) {
                continue;
            }
            int partner = clamp(partnerOf.apply(cls), 1, size);
            // Insert the class beside its strongest cross-class partner so
            // dense
            // cells cluster near the identity line. When the partner has not
            // been
            // placed yet the class is appended and located later by the greedy
            // pass; this keeps order non-empty for every size >= 2.
            int pos = order.indexOf(partner);
            if (pos < 0) {
                order.add(cls);
            } else {
                order.add(pos + 1, cls);
            }
            placed[cls] = true;
        }
        int[] result = new int[size];
        for (int i = 0; i < size; i++) {
            result[i] = order.get(i);
        }
        return result;
    }

    /** Clamps a value to the inclusive {@code [low, high]} range. */
    private static int clamp(int value, int low, int high) {
        return Math.clamp(value, low, high);
    }

    /** Returns the class at a header cell position (1-based), or -1. */
    private static int headerColumnClass(int j, int[] colOrder) {
        return j >= 1 && j <= colOrder.length ? colOrder[j - 1] : -1;
    }

    /**
     * Returns the dominant vector name for each class (1-based), used as a
     * tooltip. Prefers class-name, then strain identifier, then the one-based
     * index when a cluster carries no names at all. Mirrors
     * {@link AffinityMatrix#dominantName}.
     *
     * @param partition
     *            the partition whose clusters supply each class's vectors; may
     *            be {@code null} to fall back to bare indices
     * @param k
     *            number of classes (1-based)
     * @return a 1-based array of class names, never {@code null}
     */
    private static String[] dominantNames(@Nullable Partition partition,
            int k) {
        String[] names = new String[k + 1];
        for (int i = 1; i <= k; i++) {
            var cluster = partition == null ? null
                    : partition.getCluster(i - 1);
            names[i] = AffinityMatrix.dominantName(cluster, i);
        }
        return names;
    }

    /**
     * Maps a count to an interpolated background color between green (the
     * observed minimum), orange (the midpoint) and red (the observed maximum).
     * When the range collapses every value maps to the midpoint color.
     * Zero-count cells are left with no colour, so this is only called for
     * positive counts.
     *
     * @param count
     *            the cell's integer count
     * @param min
     *            the smallest observed non-zero count in the matrix
     * @param max
     *            the largest observed non-zero count in the matrix
     * @return an {@code #rrggbb} color string
     */
    protected static String colorFor(int count, int min, int max) {
        double t = (max == min) ? 0.5 : (double) (count - min) / (max - min);
        t = Math.clamp(t, 0.0, 1.0);
        int red;
        int green;
        int blue;
        if (t <= 0.5) {
            double f = t / 0.5;
            red = clamp((int) Math.round(0xa0 + (0xf0 - 0xa0) * f));
            green = clamp(0xf0);
            blue = clamp(0xa0);
        } else {
            double f = (t - 0.5) / 0.5;
            red = clamp(0xf0);
            green = clamp((int) Math.round(0xf0 + (0xa0 - 0xf0) * f));
            blue = clamp(0xa0);
        }
        return String.format("#%02x%02x%02x", red, green, blue);
    }

    /** Clamps a channel value to the valid {@code 0..255} range. */
    private static int clamp(int v) {
        return Math.clamp(v, 0, 255);
    }

    /**
     * Finds the P1 class with the strongest cross-class count for a given P2
     * class. Used to reorder rows so dense cells cluster near the identity
     * line.
     *
     * @param result
     *            the comparison matrix, 1-based on both axes
     * @param p2
     *            the P2 class whose partner column is sought
     * @param cols
     *            number of P1 classes
     * @return the 1-based column with the largest count for {@code p2}
     */
    private static int strongestColumn(ComparisonResult result, int p2,
            int cols) {
        int bestCol = 1;
        int bestCount = -1;
        for (int c = 1; c <= cols; c++) {
            int count = result.count(c, p2);
            if (count > bestCount) {
                bestCount = count;
                bestCol = c;
            }
        }
        return bestCol;
    }

    /**
     * Finds the P2 class with the strongest cross-class count for a given P1
     * class. Used to reorder columns so dense cells cluster near the identity
     * line.
     *
     * @param result
     *            the comparison matrix, 1-based on both axes
     * @param p1
     *            the P1 class whose partner row is sought
     * @param rows
     *            number of P2 classes
     * @return the 1-based row with the largest count for {@code p1}
     */
    private static int strongestRow(ComparisonResult result, int p1,
            int rows) {
        int bestRow = 1;
        int bestCount = -1;
        for (int r = 1; r <= rows; r++) {
            int count = result.count(p1, r);
            if (count > bestCount) {
                bestCount = count;
                bestRow = r;
            }
        }
        return bestRow;
    }

    /**
     * Builds and adds the header row: a corner cell followed by one P1 class
     * label per column. The corner carries the {@code matrix-corner} class and
     * each label carries {@code matrix-header-cell} with a tooltip naming the
     * dominant vector of its cluster.
     *
     * @param cols
     *            number of P1 classes (1-based)
     * @param colOrder
     *            the permutation mapping column position to class
     * @param colNames
     *            1-based tooltip names for each P1 class
     */
    private void buildHeaderRow(int cols, int[] colOrder, String[] colNames) {
        String[] header = new String[cols + 1];
        for (int j = 0; j <= cols; j++) {
            header[j] = j == 0 ? "" : Integer.toString(colOrder[j - 1]);
        }
        TableRow headerRow = addHeaderRow(header);
        List<TableCell> headerCells = headerRow.getCells();
        headerCells.get(0).addClassName("matrix-corner");
        for (int k = 1; k < headerCells.size(); k++) {
            TableCell cell = headerCells.get(k);
            cell.addClassName("matrix-header-cell");
            int colIndex = headerColumnClass(k, colOrder);
            if (colIndex >= 0) {
                cell.setTitle(colNames[colIndex]);
            }
        }
    }

    /**
     * Scans the off-diagonal cells for the observed count range and then draws
     * one P2 class per body row. Each row is added once as a full
     * {@code String[]} so its cells line up in a single {@link TableRow}; the
     * label cell carries the class name tooltip and every non-zero off-diagonal
     * cell is colour-coded to that range. The diagonal reads as an identity
     * line.
     *
     * @param rows
     *            number of P2 classes (1-based)
     * @param cols
     *            number of P1 classes (1-based)
     * @param rowOrder
     *            the permutation mapping row position to class
     * @param colOrder
     *            the permutation mapping column position to class
     * @param result
     *            the comparison matrix, 1-based on both axes
     * @param rowNames
     *            1-based tooltip names for each P2 class
     */
    private void colorBody(int rows, int cols, int[] rowOrder, int[] colOrder,
            ComparisonResult result, String[] rowNames) {
        ColorRange range = scanColorRange(rows, cols, rowOrder, colOrder,
                result);

        for (int i = 0; i < rows; i++) {
            String[] rowData = new String[cols + 1];
            rowData[0] = Integer.toString(rowOrder[i]);
            for (int j = 0; j < cols; j++) {
                int count = result.count(colOrder[j], rowOrder[i]);
                rowData[j + 1] = count > 0 ? Integer.toString(count) : "";
            }
            TableRow dataRow = addRow(rowData);
            styleCells(cols, dataRow, colOrder, result,
                    new RowInfo(i, rowNames[rowOrder[i]], rowOrder[i]), range);
        }
    }

    /**
     * Scans the off-diagonal cells for the observed count range so a zero cell
     * never skews it.
     *
     * @param rows
     *            number of P2 classes (1-based)
     * @param cols
     *            number of P1 classes (1-based)
     * @param rowOrder
     *            the permutation mapping row position to class
     * @param colOrder
     *            the permutation mapping column position to class
     * @param result
     *            the comparison matrix, 1-based on both axes
     * @return the smallest and largest observed non-zero count
     */
    private static ColorRange scanColorRange(int rows, int cols, int[] rowOrder,
            int[] colOrder, ComparisonResult result) {
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (r == c) {
                    continue;
                }
                int count = result.count(colOrder[c], rowOrder[r]);
                if (count > 0) {
                    min = Math.min(min, count);
                    max = Math.max(max, count);
                }
            }
        }
        return new ColorRange(min, max);
    }

    /**
     * Styles one body row: the label cell carries the class name tooltip and
     * each column cell is marked diagonal or colour-coded to the observed count
     * range. Non-zero off-diagonal cells are coloured; zero-count cells stay
     * blank — no class, no text, no colour.
     *
     * @param cols
     *            number of P1 classes (1-based)
     * @param dataRow
     *            the row whose cells are being styled
     * @param colOrder
     *            the permutation mapping column position to class
     * @param result
     *            the comparison matrix, 1-based on both axes
     * @param info
     *            the position, tooltip name and class of this rendered row
     * @param range
     *            the observed non-zero count range used for colour
     *            interpolation
     */
    private void styleCells(int cols, TableRow dataRow,
            int[] colOrder, ComparisonResult result, RowInfo info,
            ColorRange range) {
        List<TableCell> cells = dataRow.getCells();

        TableCell labelCell = cells.get(0);
        labelCell.addClassName("matrix-label");
        labelCell.setTitle(info.name());

        for (int j = 0; j < cols; j++) {
            int count = result.count(colOrder[j], info.rowClass());
            TableCell cell = cells.get(j + 1);
            if (info.position() == j) {
                cell.addClassName("matrix-diagonal");
            } else if (count > 0) {
                cell.addClassName("matrix-cell");
                cell.getStyle().set("background-color",
                        colorFor(count, range.min(), range.max()));
            }
        }
    }

    /** The smallest and largest observed non-zero counts in the matrix. */
    private record ColorRange(int min, int max) {
    }

    /** The rendered position, tooltip name and class of one body row. */
    private record RowInfo(int position, @Nullable String name, int rowClass) {
    }
}

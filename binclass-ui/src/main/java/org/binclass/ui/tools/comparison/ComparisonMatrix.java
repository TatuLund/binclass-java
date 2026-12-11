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
 * identity line across the rectangular grid; every non-zero data cell —
 * diagonal included — carries an inline background color interpolated across
 * the observed count range of its own row and column, scaled locally instead of
 * globally so a small cluster's best match still shows up green. Each row's
 * strongest partner cell additionally gets a thicker border. Larger counts
 * (more common vectors, i.e. closer classes) map to green and smaller counts to
 * red. Every non-zero cell carries a tooltip in the form {@code NAME vs. NAME}
 * where each NAME is the dominant vector name of the row's or column's class.
 * Zero-count cells are left empty — no background colour, no text, no tooltip —
 * so sparse cells read as blank space.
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
     * line instead of scattering, and every non-zero cell is color-coded
     * against the observed count range of its own row and column, scaling the
     * scale locally so the best match of each axis pair shows up green. Each
     * row's strongest partner cell additionally gets a thicker border.
     * Zero-count cells stay empty.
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
        colorBody(rows, cols, rowOrder, colOrder, result, rowNames, colNames);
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
     * Maps a count to an interpolated background color between red (the
     * observed minimum for the cell's row and column — few common vectors,
     * farther classes), orange (the midpoint) and green (the observed maximum —
     * more common vectors, closer classes). The range is local to the cell's
     * axis pair, so the best match of a small cluster still shows up green
     * within its row and column. When the range collapses every value maps to
     * the midpoint color. Zero-count cells are left with no colour, so this is
     * only called for positive counts.
     *
     * @param count
     *            the cell's integer count
     * @param min
     *            the smallest observed non-zero count for the cell's row and
     *            column
     * @param max
     *            the largest observed non-zero count for the cell's row and
     *            column
     * @return an {@code #rrggbb} color string
     */
    protected static String colorFor(int count, int min, int max) {
        double t = (max == min) ? 0.5 : (double) (count - min) / (max - min);
        return colorForT(Math.clamp(t, 0.0, 1.0));
    }

    /**
     * Maps a normalized position {@code t} in {@code [0, 1]} to the heat-map
     * color: red at 0, orange at 0.5 and green at 1.
     *
     * @param t
     *            the clamped normalized position
     * @return an {@code #rrggbb} color string
     */
    private static String colorForT(double t) {
        int red;
        int green;
        int blue;
        if (t <= 0.5) {
            // Red (minimum) toward orange (midpoint).
            double f = t / 0.5;
            red = clamp(0xf0);
            green = clamp((int) Math.round(0xa0 + (0xf0 - 0xa0) * f));
            blue = clamp(0xa0);
        } else {
            // Orange (midpoint) toward green (maximum).
            double f = (t - 0.5) / 0.5;
            red = clamp((int) Math.round(0xf0 + (0xa0 - 0xf0) * f));
            green = clamp(0xf0);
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
     * Draws one P2 class per body row. Each row is added once as a full
     * {@code String[]} so its cells line up in a single {@link TableRow}; the
     * label cell carries the class name tooltip and every non-zero cell — the
     * diagonal included — is colour-coded against the observed count range of
     * its own row and column, so the best match of each axis pair always shows
     * up green. Each row's strongest partner cell additionally gets a thicker
     * border. The diagonal is additionally marked as the identity line.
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
     * @param colNames
     *            1-based tooltip names for each P1 class
     */
    private void colorBody(int rows, int cols, int[] rowOrder, int[] colOrder,
            ComparisonResult result, String[] rowNames, String[] colNames) {
        // Each row's strongest partner (highest count) is drawn with a
        // thicker border so the cluster pair with the largest overlap per
        // row stands out. Ties keep the first partner found so the marking
        // stays deterministic.
        int[] bestColPerRow = new int[rows + 1];
        for (int r = 1; r <= rows; r++) {
            bestColPerRow[r] = strongestColumn(result, r, cols);
        }

        for (int i = 0; i < rows; i++) {
            String[] rowData = new String[cols + 1];
            rowData[0] = Integer.toString(rowOrder[i]);
            for (int j = 0; j < cols; j++) {
                int count = result.count(colOrder[j], rowOrder[i]);
                rowData[j + 1] = count > 0 ? Integer.toString(count) : "";
            }
            TableRow dataRow = addRow(rowData);
            styleCells(cols, dataRow, colOrder, result,
                    new RowInfo(i, rowNames[rowOrder[i]], rowOrder[i]),
                    bestColPerRow[rowOrder[i]], colNames);
        }
    }

    /**
     * Styles one body row: the label cell carries the class name tooltip and
     * each column cell is marked diagonal and/or colour-coded against the
     * observed count range of this row and its column pair, so a small
     * cluster's best match still shows up green within its axis. Non-zero cells
     * are coloured, the diagonal included; larger counts get greener shades and
     * smaller counts redder ones. This row's strongest partner cell gets the
     * {@code matrix-best} class for a thicker border. Every non-zero cell also
     * carries a {@code NAME vs. NAME} tooltip pairing this row's class name
     * with the column's. Zero-count cells stay blank — no class, no text, no
     * colour, no tooltip.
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
     * @param bestCol
     *            the 1-based P1 class with the strongest count for this row,
     *            whose cell is drawn with a thicker border
     * @param colNames
     *            1-based tooltip names for each P1 class
     */
    private void styleCells(int cols, TableRow dataRow,
            int[] colOrder, ComparisonResult result, RowInfo info, int bestCol,
            String[] colNames) {
        List<TableCell> cells = dataRow.getCells();

        TableCell labelCell = cells.get(0);
        labelCell.addClassName("matrix-label");
        labelCell.setTitle(info.name());

        for (int j = 0; j < cols; j++) {
            int p1 = colOrder[j];
            int count = result.count(p1, info.rowClass());
            TableCell cell = cells.get(j + 1);
            if (info.position() == j) {
                cell.addClassName("matrix-diagonal");
            }
            if (count > 0) {
                cell.addClassName("matrix-cell");
                // Scale locally: the color is driven by the cell's position
                // within its own row's and within its own column's count
                // ranges, taking the more favorable of the two axes, so the
                // best match of a small cluster still shows up green within
                // its axes.
                double t = Math.max(
                        relativePosition(count,
                                scanLine(result, true, info.rowClass(), cols)),
                        relativePosition(count,
                                scanLine(result, false, p1, result.rows())));
                cell.getStyle().set("background-color", colorForT(t));
                cell.setTitle(info.name() + " vs. " + colNames[p1]);
                if (p1 == bestCol) {
                    cell.addClassName("matrix-best");
                }
            }
        }
    }

    /**
     * Maps a count to its position within a line's observed count range: 0 at
     * the line's smallest non-zero count, 1 at its largest, collapsing to the
     * midpoint (0.5) when the line carries a single distinct count.
     *
     * @param count
     *            the cell's integer count
     * @param range
     *            the line's smallest and largest observed non-zero count
     * @return the clamped position in {@code [0, 1]}
     */
    private static double relativePosition(int count, ColorRange range) {
        if (range.max() == range.min()) {
            return 0.5;
        }
        double t = (double) (count - range.min())
                / (range.max() - range.min());
        return Math.clamp(t, 0.0, 1.0);
    }

    /**
     * Scans one whole line — a row when {@code horizontal}, otherwise a column
     * — for its smallest and largest observed non-zero count. The scanned line
     * always contains the cell being styled, so that cell's count lies within
     * the returned range.
     *
     * @param result
     *            the comparison matrix, 1-based on both axes
     * @param horizontal
     *            whether to scan the row rather than the column
     * @param fixedClass
     *            the 1-based class whose row (or column) is scanned
     * @param length
     *            number of classes on the scanned axis
     * @return the smallest and largest observed non-zero count
     */
    private static ColorRange scanLine(ComparisonResult result,
            boolean horizontal, int fixedClass, int length) {
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (int c = 1; c <= length; c++) {
            int count = horizontal ? result.count(c, fixedClass)
                    : result.count(fixedClass, c);
            if (count > 0) {
                min = Math.min(min, count);
                max = Math.max(max, count);
            }
        }
        if (min == Integer.MAX_VALUE) {
            return new ColorRange(0, 0);
        }
        return new ColorRange(min, max);
    }

    /** The smallest and largest observed non-zero counts of an axis pair. */
    private record ColorRange(int min, int max) {
    }

    /** The rendered position, tooltip name and class of one body row. */
    private record RowInfo(int position, @Nullable String name, int rowClass) {
    }
}

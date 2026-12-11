/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.comparison;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vaadin.flow.component.html.Table;
import com.vaadin.flow.component.html.TableCell;
import com.vaadin.flow.component.html.TableRow;
import org.binclass.algorithms.compare.ComparisonResult;
import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Partition;

/**
 * Unit tests for {@link ComparisonMatrix}, covering the contingency-grid shape,
 * axis reordering, diagonal marking, zero-cell emptiness and dominant-name
 * tooltips described in {@code docs/WebUI.PRD.md} §12.5.
 */
class ComparisonMatrixTest {

    /** Builds a result with the given matrix, distance and print mode. */
    private static ComparisonResult result(int[][] matrix, double distance) {
        return new ComparisonResult(matrix, distance, 1);
    }

    @Test
    void renderBuildsExpectedRowsAndColumns() {
        ComparisonMatrix matrix = new ComparisonMatrix();
        int[][] grid = {
                { 0, 5, 0 },
                { 6, 0, 4 },
                { 0, 0, 0 },
        };
        matrix.render(result(grid, 3.0), null, null);

        Table table = (Table) matrix;
        // Header row: one cell per column plus the leading corner cell.
        assertEquals(4, table.getHeaderRows().get(0).getCells().size());
        // One data row per P2 class.
        assertEquals(3, table.getBodyRows().size());
        for (TableRow bodyRow : table.getBodyRows()) {
            assertEquals(4, bodyRow.getCells().size());
        }
    }

    @Test
    void diagonalCellsAreMarked() {
        ComparisonMatrix matrix = new ComparisonMatrix();
        int[][] grid = {
                { 2, 1 },
                { 3, 4 },
        };
        matrix.render(result(grid, 0.0), null, null);

        Table table = (Table) matrix;
        // Row index i has its diagonal at column index i.
        for (int i = 0; i < table.getBodyRows().size(); i++) {
            TableRow bodyRow = table.getBodyRows().get(i);
            TableCell diagonal = bodyRow.getCells().get(i + 1);
            assertTrue(diagonal.hasClassName("matrix-diagonal"),
                    "diagonal cell at row " + i + " should be marked");
        }
    }

    @Test
    void zeroOffDiagonalCellsAreEmptyAndUncoloured() {
        ComparisonMatrix matrix = new ComparisonMatrix();
        int[][] grid = {
                { 2, 0 },
                { 3, 4 },
        };
        matrix.render(result(grid, 0.0), null, null);

        Table table = (Table) matrix;
        // Row 0, column 1 holds count(2,1)=grid[0][1]=0: empty text, no colour.
        TableRow rowZero = table.getBodyRows().get(0);
        TableCell zeroCell = rowZero.getCells().get(2);
        assertEquals("", zeroCell.getText());
        assertFalse(zeroCell.hasClassName("matrix-cell"));
        assertTrue(zeroCell.getStyle().get("background-color") == null
                || zeroCell.getStyle().get("background-color").isBlank());

        // Row 1, column 0 holds count(1,2)=grid[1][0]=3: non-zero, coloured.
        TableRow rowOne = table.getBodyRows().get(1);
        TableCell filledCell = rowOne.getCells().get(1);
        assertTrue(filledCell.hasClassName("matrix-cell"));
        assertFalse(filledCell.getStyle().get("background-color") == null);
    }

    @Test
    void nonZeroOffDiagonalCellsCarryBackgroundColour() {
        ComparisonMatrix matrix = new ComparisonMatrix();
        int[][] grid = {
                { 2, 1 },
                { 3, 4 },
        };
        matrix.render(result(grid, 0.0), null, null);

        Table table = (Table) matrix;
        // Off-diagonal cells: row 0 col 1 and row 1 col 0.
        TableCell a = table.getBodyRows().get(0).getCells().get(2);
        TableCell b = table.getBodyRows().get(1).getCells().get(1);
        assertTrue(a.hasClassName("matrix-cell"));
        assertTrue(b.hasClassName("matrix-cell"));
        assertFalse(a.getStyle().get("background-color") == null);
        assertFalse(b.getStyle().get("background-color") == null);
    }

    @Test
    void nonZeroDiagonalCellsCarryBackgroundColour() {
        ComparisonMatrix matrix = new ComparisonMatrix();
        int[][] grid = {
                { 2, 1 },
                { 3, 4 },
        };
        matrix.render(result(grid, 0.0), null, null);

        Table table = (Table) matrix;
        // Diagonal cells keep the identity marking and are colour-coded too.
        TableCell diagonal = table.getBodyRows().get(0).getCells().get(1);
        assertTrue(diagonal.hasClassName("matrix-diagonal"));
        assertTrue(diagonal.hasClassName("matrix-cell"));
        assertFalse(diagonal.getStyle().get("background-color") == null);
    }

    @Test
    void largerCountsMapToGreenAndSmallerCountsToRed() {
        // Bigger counts mean more common vectors, i.e. closer clusters, so
        // they map to the green end of the scale and smaller counts to red.
        assertEquals("#f0a0a0", ComparisonMatrix.colorFor(2, 2, 8));
        assertEquals("#a0f0a0", ComparisonMatrix.colorFor(8, 2, 8));
        assertEquals("#f0f0a0", ComparisonMatrix.colorFor(5, 2, 8));
    }

    @Test
    void colorScaleIsLocalToTheCellRowAndColumnPair() {
        // With a global range the whole second row (counts 2..3) would be
        // mostly red, but its axes scale locally: the row/column best
        // matches bound a tight range, so the row's 3 is the local max
        // (green) and its 2 is the local min (red), even though both counts
        // are small compared to the matrix maximum of 20.
        ComparisonMatrix matrix = new ComparisonMatrix();
        int[][] grid = {
                { 4, 5, 20 },
                { 3, 1, 2 },
                { 7, 6, 8 },
        };
        matrix.render(result(grid, 0.0), null, null);

        Table table = (Table) matrix;
        // Locate the rendered cell holding count 3 (row class 2, column 1).
        TableCell target = null;
        for (TableRow bodyRow : table.getBodyRows()) {
            for (int j = 1; j < bodyRow.getCells().size(); j++) {
                TableCell cell = bodyRow.getCells().get(j);
                if ("3".equals(cell.getText())
                        && !cell.hasClassName("matrix-diagonal")) {
                    target = cell;
                }
            }
        }
        assertFalse(target == null, "fixture must render a cell with count 3");
        // Locally, count 3 is its row's best match, so the cell is green —
        // the same background a globally scaled small count would not get.
        assertEquals("#a0f0a0",
                target.getStyle().get("background-color"));
    }

    @Test
    void eachRowStrongestPartnerCellGetsThickerBorderClass() {
        ComparisonMatrix matrix = new ComparisonMatrix();
        int[][] grid = {
                { 4, 1 },
                { 2, 15 },
        };
        matrix.render(result(grid, 0.0), null, null);

        Table table = (Table) matrix;
        // Row 1's strongest partner is column 1 (count 4), row 2's is
        // column 2 (count 15): every row must mark exactly its own maximum.
        for (TableRow bodyRow : table.getBodyRows()) {
            List<Integer> markedCounts = new ArrayList<>();
            int rowMax = -1;
            for (int j = 1; j < bodyRow.getCells().size(); j++) {
                TableCell cell = bodyRow.getCells().get(j);
                int count = Integer.parseInt(cell.getText());
                if (cell.hasClassName("matrix-best")) {
                    markedCounts.add(count);
                }
                rowMax = Math.max(rowMax, count);
            }
            assertEquals(List.of(rowMax), markedCounts,
                    "each row marks exactly its strongest partner");
        }
    }

    @Test
    void labelCellsCarryDominantNameTooltips() {
        ComparisonMatrix matrix = new ComparisonMatrix();
        Partition partition1 = namedPartition("alpha", "beta");
        Partition partition2 = namedPartition("gamma", "delta");
        int[][] grid = {
                { 2, 1 },
                { 3, 4 },
        };
        matrix.render(result(grid, 0.0), partition1, partition2);

        Table table = (Table) matrix;
        // Row labels carry the P2 dominant names in order.
        assertEquals("gamma",
                table.getBodyRows().get(0).getCells().get(0)
                        .getTitle().orElse(""));
        assertEquals("delta",
                table.getBodyRows().get(1).getCells().get(0)
                        .getTitle().orElse(""));

        // Column headers carry the P1 dominant names as tooltips.
        TableRow header = table.getHeaderRows().get(0);
        assertEquals("alpha", header.getCells().get(1)
                .getTitle().orElse(""));
        assertEquals("beta", header.getCells().get(2)
                .getTitle().orElse(""));
    }

    @Test
    void nonZeroCellsCarryNameVsNameTooltips() {
        ComparisonMatrix matrix = new ComparisonMatrix();
        Partition partition1 = namedPartition("alpha", "beta");
        Partition partition2 = namedPartition("gamma", "delta");
        int[][] grid = {
                { 2, 0 },
                { 3, 4 },
        };
        matrix.render(result(grid, 0.0), partition1, partition2);

        Table table = (Table) matrix;
        // Every non-zero data cell carries a "<rowName> vs. <colName>"
        // tooltip pairing the dominant names of the two compared classes.
        int nonZero = 0;
        for (TableRow bodyRow : table.getBodyRows()) {
            String rowName = bodyRow.getCells().get(0).getTitle().orElse("");
            for (int j = 1; j < bodyRow.getCells().size(); j++) {
                TableCell cell = bodyRow.getCells().get(j);
                boolean zero = cell.getText().isEmpty();
                if (zero) {
                    assertTrue(cell.getTitle().isEmpty(),
                            "zero-count cell should stay without tooltip");
                } else {
                    nonZero++;
                    String title = cell.getTitle().orElse("");
                    assertTrue(title.startsWith(rowName + " vs. "),
                            "tooltip should start with the row name, got "
                                    + title);
                    assertTrue(
                            title.endsWith("alpha") || title.endsWith("beta"),
                            "tooltip should end with a P1 name, got " + title);
                }
            }
        }
        assertTrue(nonZero >= 3, "fixture has three non-zero cells");
    }

    @Test
    void emptyResultLeavesTableWithNoBodyRows() {
        ComparisonMatrix matrix = new ComparisonMatrix();
        matrix.render(result(new int[][] {}, 0.0), null, null);
        Table table = (Table) matrix;
        assertEquals(0, table.getBodyRows().size());
    }

    /** Builds a two-class partition whose clusters carry the given names. */
    private static Partition namedPartition(String name1, String name2) {
        Partition partition = new Partition(2);
        BinaryVector v1 = new BinaryVector(new int[] { 1, 0 }, 2);
        v1.setClassName(name1);
        BinaryVector v2 = new BinaryVector(new int[] { 0, 1 }, 2);
        v2.setClassName(name2);
        partition.addElement(1, v1);
        partition.addElement(2, v2);
        return partition;
    }
}

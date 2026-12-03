/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.comparison;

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

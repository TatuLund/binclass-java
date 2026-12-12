/*
* Copyright (c) 2024 BinClass Contributors
* SPDX-License-Identifier: Apache-2.0
*/
package org.binclass.components.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import com.vaadin.flow.component.html.Table;
import com.vaadin.flow.component.html.TableCell;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Partition;

/**
 * Unit tests for the {@link AffinityMatrix} helpers that are extracted so they
 * can be exercised directly: {@code matrixRange} (the observed distance span)
 * and {@code colorFor} (the interpolated background color), plus the per-row
 * ({@code bestColumnPerRow}) and per-column ({@code bestRowPerColumn})
 * best-match marking and the rendering of the thick-bordered
 * {@code NAME vs. NAME} best-match cells. All live on {@link AffinityMatrix}
 * behind package-private / protected access so this test in the same package
 * can call them.
 */
@NullMarked
class AffinityMatrixTest {

    /** Parses an {@code #rrggbb} string into its three channel values. */
    private static int[] parseColor(String color) {
        assertEquals(7, color.length(), "expected an #rrggbb hex color");
        return new int[] {
                Integer.parseInt(color.substring(1, 3), 16),
                Integer.parseInt(color.substring(3, 5), 16),
                Integer.parseInt(color.substring(5, 7), 16),
        };
    }

    /** Asserts every channel of {@code color} lies within the valid range. */
    private static void assertValidColor(String color) {
        for (int channel : parseColor(color)) {
            assertTrue(channel >= 0 && channel <= 255,
                    "channel out of range: " + color);
        }
    }

    @Test
    void matrixRangeFindsMinAndMaxAcrossDataRegion() {
        double[][] matrix = new double[3][3];
        // 1-based data region; diagonal holds its default self-distance.
        matrix[1][1] = 5;
        matrix[2][1] = 9;
        matrix[1][2] = 9;
        matrix[2][2] = 2;

        AffinityMatrix.MatrixRange range = AffinityMatrix.matrixRange(matrix,
                2);

        assertEquals(2.0, range.min());
        assertEquals(9.0, range.max());
    }

    @Test
    void matrixRangeHandlesSingleCluster() {
        double[][] matrix = new double[2][2];
        matrix[1][1] = 7;

        AffinityMatrix.MatrixRange range = AffinityMatrix.matrixRange(matrix,
                1);

        assertEquals(7.0, range.min());
        assertEquals(7.0, range.max());
    }

    @Test
    void matrixRangeExcludesZeroDistances() {
        double[][] matrix = new double[3][3];
        // Diagonal holds zeros; off-diagonals are the real separations.
        matrix[1][2] = 6;
        matrix[2][1] = 6;

        AffinityMatrix.MatrixRange range = AffinityMatrix.matrixRange(matrix,
                2);

        assertEquals(6.0, range.min());
        assertEquals(6.0, range.max());
    }

    @Test
    void matrixRangeExcludesExplicitZeroCells() {
        double[][] matrix = new double[3][3];
        // A non-diagonal cell may also be exactly zero; it must be skipped.
        matrix[1][2] = 6;
        matrix[2][1] = 6;
        matrix[2][2] = 0.0;

        AffinityMatrix.MatrixRange range = AffinityMatrix.matrixRange(matrix,
                2);

        assertEquals(6.0, range.min());
        assertEquals(6.0, range.max());
    }

    @Test
    void matrixRangeHandlesNegativeAffinityValues() {
        double[][] matrix = new double[3][3];
        // Affinity transform can produce negative similarities.
        matrix[1][2] = -3;
        matrix[2][1] = -3;
        matrix[2][2] = 4;

        AffinityMatrix.MatrixRange range = AffinityMatrix.matrixRange(matrix,
                2);

        assertEquals(-3.0, range.min());
        assertEquals(4.0, range.max());
    }

    @Test
    void colorForMapsMinToGreen() {
        String color = AffinityMatrix.colorFor(2.0, 2.0, 9.0);
        assertValidColor(color);
        int[] rgb = parseColor(color);
        // Green anchor is #a0f0a0.
        assertEquals(0xa0, rgb[0]);
        assertEquals(0xf0, rgb[1]);
        assertEquals(0xa0, rgb[2]);
    }

    @Test
    void colorForMapsMaxToRed() {
        String color = AffinityMatrix.colorFor(9.0, 2.0, 9.0);
        assertValidColor(color);
        int[] rgb = parseColor(color);
        // Red anchor is #f0a0a0.
        assertEquals(0xf0, rgb[0]);
        assertEquals(0xa0, rgb[1]);
        assertEquals(0xa0, rgb[2]);
    }

    @Test
    void colorForMapsMidpointToOrange() {
        String color = AffinityMatrix.colorFor(5.5, 2.0, 9.0);
        assertValidColor(color);
        int[] rgb = parseColor(color);
        // Orange anchor is #f0f0a0.
        assertEquals(0xf0, rgb[0]);
        assertEquals(0xf0, rgb[1]);
        assertEquals(0xa0, rgb[2]);
    }

    @Test
    void colorForInterpolatesChannelsMonotonically() {
        double min = 2.0;
        double max = 9.0;
        int[] green = parseColor(AffinityMatrix.colorFor(min, min, max));
        int[] orange = parseColor(
                AffinityMatrix.colorFor((min + max) / 2, min, max));
        int[] red = parseColor(AffinityMatrix.colorFor(max, min, max));

        // Red channel rises from green to red.
        assertTrue(red[0] >= orange[0] && orange[0] >= green[0],
                "red channel should increase toward the red anchor");
        // Blue channel falls from green to red.
        assertTrue(green[2] >= orange[2] && orange[2] >= red[2],
                "blue channel should decrease toward the red anchor");
    }

    @Test
    void colorForClampsOutOfRangeValues() {
        double min = 2.0;
        double max = 9.0;
        // Values below the minimum or above it still yield valid hex colors.
        assertValidColor(AffinityMatrix.colorFor(min - 10, min, max));
        assertValidColor(AffinityMatrix.colorFor(max + 10, min, max));
    }

    @Test
    void colorForUsesMidpointWhenRangeCollapses() {
        String color = AffinityMatrix.colorFor(4.0, 4.0, 4.0);
        int[] rgb = parseColor(color);
        // A collapsed range maps every value to the midpoint (orange) anchor.
        assertEquals(0xf0, rgb[0]);
        assertEquals(0xf0, rgb[1]);
        assertEquals(0xa0, rgb[2]);
    }

    @Test
    void colorForProducesLowercaseHex() {
        String color = AffinityMatrix.colorFor(5.0, 0.0, 10.0);
        assertTrue(color.equals(color.toLowerCase(Locale.ROOT)),
                "hex color should be lowercase: " + color);
    }

    @Test
    void bestColumnPerRowReturnsShortestNonZeroDistancePerRow() {
        double[][] matrix = new double[5][5];
        matrix[1][2] = 3;
        matrix[2][1] = 3;
        matrix[1][3] = 5;
        matrix[3][1] = 5;
        matrix[2][3] = 7;
        matrix[3][2] = 7;
        // Row/column 4 stays all zero: no best match for row 4.

        int[] best = AffinityMatrix.bestColumnPerRow(matrix, 4);

        assertEquals(2, best[1]);
        assertEquals(1, best[2]);
        assertEquals(1, best[3]);
        assertEquals(0, best[4], "all-zero row has no best match");
    }

    @Test
    void bestColumnPerRowKeepsFirstOnTiesAndHandlesSingleCluster() {
        double[][] matrix = new double[4][4];
        // Ties keep the first column seen so the marking is deterministic.
        matrix[1][2] = 4;
        matrix[2][1] = 4;
        matrix[1][3] = 4;
        matrix[3][1] = 4;

        int[] best = AffinityMatrix.bestColumnPerRow(matrix, 3);
        assertEquals(2, best[1]);

        int[] single = AffinityMatrix.bestColumnPerRow(new double[2][2], 1);
        assertEquals(0, single[1], "single cluster has no best match");
    }

    @Test
    void bestRowPerColumnReturnsShortestNonZeroDistancePerColumn() {
        double[][] matrix = new double[5][5];
        matrix[1][2] = 3;
        matrix[2][1] = 3;
        matrix[1][3] = 5;
        matrix[3][1] = 5;
        matrix[2][3] = 7;
        matrix[3][2] = 7;
        // Row/column 4 stays all zero: no best match for column 4.

        int[] best = AffinityMatrix.bestRowPerColumn(matrix, 4);

        assertEquals(1, best[2]);
        assertEquals(2, best[1]);
        assertEquals(1, best[3]);
        assertEquals(0, best[4], "all-zero column has no best match");
    }

    @Test
    void bestRowPerColumnHandlesAsymmetricMatrixAndSingleCluster() {
        double[][] matrix = new double[4][4];
        // Asymmetric: column 3's closest pair sits in row 1 even though
        // row 1's overall best match is column 2.
        matrix[1][2] = 1;
        matrix[2][1] = 9;
        matrix[1][3] = 4;
        matrix[3][1] = 2;
        matrix[2][3] = 6;
        matrix[3][2] = 5;

        int[] best = AffinityMatrix.bestRowPerColumn(matrix, 3);
        assertEquals(3, best[1]); // column 1: row 3 is closest (2 < 9)
        assertEquals(1, best[2]); // column 2: row 1 is closest (1 < 5)
        assertEquals(1, best[3]); // column 3: row 1 is closest (4 < 6)

        int[] single = AffinityMatrix.bestRowPerColumn(new double[2][2], 1);
        assertEquals(0, single[1], "single cluster has no best match");
    }

    /** Builds the fixture distances of a three-cluster report. */
    private static double[][] threeClusterDistances() {
        double[][] matrix = new double[4][4];
        matrix[1][2] = 3;
        matrix[2][1] = 3;
        matrix[1][3] = 5;
        matrix[3][1] = 5;
        matrix[2][3] = 7;
        matrix[3][2] = 7;
        return matrix;
    }

    @Test
    void renderMarksEachRowsBestMatchWithThickBorderAndTooltip() {
        AffinityMatrix matrix = new AffinityMatrix();
        matrix.render(threeClusterDistances(), 3, null);

        Table table = (Table) matrix;
        // Row 1's best match is column 2 (distance 3 < 5); with no partition
        // the names fall back to the bare one-based indices.
        TableCell bestOfRowOne = table.getBodyRows().get(0).getCells()
                .get(2);
        assertTrue(bestOfRowOne.hasClassName("matrix-best"),
                "row 1's shortest cell should be marked best");
        assertEquals("1 vs. 2", bestOfRowOne.getTitle().orElse(""));

        // Cell (2, 3) is neither row 2's best (column 1 is closer) nor
        // column 3's best (row 1 is closer), so it stays unmarked and
        // tooltip-free.
        TableCell unmarked = table.getBodyRows().get(1).getCells().get(3);
        assertFalse(unmarked.hasClassName("matrix-best"));
        assertTrue(unmarked.getTitle().isEmpty());

        // Row 3's best match is column 1 (distance 5 < 7).
        TableCell bestOfRowThree = table.getBodyRows().get(2).getCells().get(1);
        assertTrue(bestOfRowThree.hasClassName("matrix-best"));
        assertEquals("3 vs. 1", bestOfRowThree.getTitle().orElse(""));

        // Diagonal cells never carry the best marking.
        for (int i = 0; i < table.getBodyRows().size(); i++) {
            TableCell diagonal = table.getBodyRows().get(i).getCells()
                    .get(i + 1);
            assertTrue(diagonal.hasClassName("matrix-diagonal"));
            assertFalse(diagonal.hasClassName("matrix-best"));
        }
    }

    @Test
    void renderMarksColumnBestCellOfAsymmetricMatrix() {
        // Asymmetric distances: cell (1, 3) is not row 1's best match
        // (column 2 at distance 1 is closer) but is column 3's closest pair,
        // so it must still be marked.
        double[][] matrix = new double[4][4];
        matrix[1][2] = 1;
        matrix[2][1] = 9;
        matrix[1][3] = 4;
        matrix[3][1] = 2;
        matrix[2][3] = 6;
        matrix[3][2] = 5;

        AffinityMatrix rendered = new AffinityMatrix();
        rendered.render(matrix, 3, null);

        Table table = (Table) rendered;
        TableCell columnBest = table.getBodyRows().get(0).getCells().get(3);
        assertTrue(columnBest.hasClassName("matrix-best"),
                "column 3's closest cell should be marked best");
        assertEquals("1 vs. 3", columnBest.getTitle().orElse(""));

        // Row 1's best match (column 2) is marked as well.
        TableCell rowBest = table.getBodyRows().get(0).getCells().get(2);
        assertTrue(rowBest.hasClassName("matrix-best"));
    }

    @Test
    void bestMatchTooltipUsesDominantClusterNames() {
        Partition partition = new Partition(2);
        BinaryVector v1 = new BinaryVector(new int[] { 1, 0 }, 2);
        v1.setClassName("alpha");
        BinaryVector v2 = new BinaryVector(new int[] { 0, 1 }, 2);
        v2.setClassName("beta");
        partition.addElement(1, v1);
        partition.addElement(2, v2);

        double[][] matrix = new double[3][3];
        matrix[1][2] = 3;
        matrix[2][1] = 3;

        AffinityMatrix rendered = new AffinityMatrix();
        rendered.render(matrix, 2, partition);

        Table table = (Table) rendered;
        // The matrix is symmetric, so both mirrored best-match cells carry a
        // tooltip pairing the clusters' dominant names.
        assertEquals("alpha vs. beta", table.getBodyRows().get(0).getCells()
                .get(2).getTitle().orElse(""));
        assertEquals("beta vs. alpha", table.getBodyRows().get(1).getCells()
                .get(1).getTitle().orElse(""));
    }
}

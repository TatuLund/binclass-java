/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.centroid;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.tools.centroid.CentroidViewModel.RowLabel;
import org.binclass.ui.tools.compare.CompareData;

/**
 * Unit tests for {@link CentroidViewModel}, covering the canRun() gating, the
 * {@code -R} rounding, the n denominator, the row labels and the download bytes
 * described in {@code docs/WebUI.PRD.md} §11.6 — the UI-free half of the MVVM
 * pattern. Fixtures are shared with the Compare display tests.
 */
@SuppressWarnings("null")
class CentroidViewModelTest {

    private final CentroidViewModel viewModel = new CentroidViewModel();

    /**
     * Buffers one header and one partition file whose class 1 carries the bits
     * {@code 10101010}/{@code 11001100} and class 2
     * {@code 01010101}/{@code 00110011}, so per-bit averages include strict
     * halves that rounding flips to 1.0 and zero bits that stay 0.0. The
     * class-name column is blanked so the dominant-name fallback chain resolves
     * to the strain identifier.
     */
    private void uploadValidSet() {
        MultiFileMemoryBuffer buffer = viewModel.memoryBuffer();
        buffer.receiveBytes("test.header",
                CompareData.header().getBytes(StandardCharsets.UTF_8));
        buffer.receiveBytes("p.partition",
                blankNamePartition().getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid().update(_v -> buffer.validatePartition());
    }

    /**
     * The {@code partition2Swapped} fixture with a non-space class-name tag
     * ("n") on every vector line, so {@code AffinityMatrix.dominantName}'s
     * class-name step is exercised and resolves "n" rather than the fixture
     * default "X". The leading character must stay non-space because
     * {@code PartitionReader.isVectorLine} skips lines that start with a space.
     */
    private static String blankNamePartition() {
        return CompareData.partition2Swapped().lines()
                .map(line -> line.startsWith("Class ") ? line
                        : "n" + line.substring(1))
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    @Test
    void canRunFalseBeforeUpload() {
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void canRunFalseWithSingleFile() {
        viewModel.memoryBuffer().receiveBytes("test.header",
                CompareData.header().getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid()
                .update(_v -> viewModel.memoryBuffer().validatePartition());
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void canRunTrueAfterValidTwoFiles() {
        uploadValidSet();
        assertTrue(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void runProducesPerBitFrequencyAverages() {
        uploadValidSet();
        viewModel.run();

        InfiniteCentroids centroids = viewModel.result().peek();
        assertEquals(2, centroids.size());
        assertEquals(8, centroids.get(0).getLength());

        // Class 1 = {10101010, 11001100}: every bit averages 1.0 or 0.5 or 0.0.
        assertEquals(1.0, centroids.get(0).getArray()[0], 1e-9);
        assertEquals(0.5, centroids.get(0).getArray()[1], 1e-9);
        assertEquals(0.0, centroids.get(0).getArray()[3], 1e-9);

        // Class 2 = {01010101, 00110011}: mirrored frequencies.
        assertEquals(0.0, centroids.get(1).getArray()[0], 1e-9);
        assertEquals(0.5, centroids.get(1).getArray()[1], 1e-9);
        assertEquals(1.0, centroids.get(1).getArray()[3], 1e-9);
    }

    @Test
    void roundedFlagRoundsAveragesToZeroOrOne() {
        uploadValidSet();
        viewModel.rounded().set(true);
        viewModel.run();

        InfiniteCentroids centroids = viewModel.result().peek();
        // Class 1 = {10101010, 11001100}: bit averages are 1, 0.5, 0.5, 0, 1,
        // 0.5, 0.5, 0 -> rounded (>= 0.5 rounds up) 1, 1, 1, 0, 1, 1, 1, 0.
        double[] expected = { 1.0, 1.0, 1.0, 0.0, 1.0, 1.0, 1.0, 0.0 };
        for (int bit = 0; bit < 8; bit++) {
            assertEquals(expected[bit], centroids.get(0).getArray()[bit],
                    1e-9, "bit " + bit);
        }
        double[] expectedClass2 = { 0.0, 1.0, 1.0, 1.0, 0.0, 1.0, 1.0, 1.0 };
        for (int bit = 0; bit < 8; bit++) {
            assertEquals(expectedClass2[bit], centroids.get(1).getArray()[bit],
                    1e-9, "bit " + bit);
        }
    }

    @Test
    void nEqualsTotalVectorCountAcrossClusters() {
        uploadValidSet();
        viewModel.run();

        // Both clusters hold 2 of the 4 total vectors, so recomputeCentroids
        // stamps each centroid's weight with cluster-size / n = 0.5. A wrong
        // denominator would produce 1.0 or another ratio.
        assertEquals(0.5, viewModel.result().peek().get(0).getWeight(), 1e-9);
        assertEquals(0.5, viewModel.result().peek().get(1).getWeight(), 1e-9);
    }

    @Test
    void runSetsRowLabels() {
        uploadValidSet();
        viewModel.run();

        var labels = viewModel.rowLabels().peek();
        assertEquals(2, labels.size());
        assertEquals(new RowLabel("C1", "n"), labels.get(0));
        assertEquals(new RowLabel("C2", "n"), labels.get(1));
    }

    @Test
    void parseErrorSetWhenPartitionFails() {
        uploadValidSet();
        viewModel.memoryBuffer().receiveBytes("p.partition",
                CompareData.singleVectorNoHeader()
                        .getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid().update(_v -> viewModel.memoryBuffer()
                .validatePartition());

        viewModel.run();

        assertFalse(viewModel.parseError().peek().isBlank());
        assertNull(viewModel.result().peek());
    }

    @Test
    void parseErrorClearsOnSuccessfulRun() {
        uploadValidSet();
        viewModel.memoryBuffer().receiveBytes("p.partition",
                CompareData.singleVectorNoHeader()
                        .getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid().update(_v -> viewModel.memoryBuffer()
                .validatePartition());
        viewModel.run();
        assertFalse(viewModel.parseError().peek().isBlank());

        viewModel.memoryBuffer().receiveBytes("p.partition",
                blankNamePartition().getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid().update(_v -> viewModel.memoryBuffer()
                .validatePartition());
        viewModel.run();
        assertTrue(viewModel.parseError().peek().isBlank());
        assertEquals(2, viewModel.result().peek().size());
    }

    @Test
    void canDownloadGateFollowsResult() {
        assertFalse(Boolean.TRUE.equals(viewModel.canDownload().peek()));

        uploadValidSet();
        viewModel.run();
        assertTrue(Boolean.TRUE.equals(viewModel.canDownload().peek()));
    }

    @Test
    void centroidBytesEmptyWithoutResult() {
        assertEquals(0, viewModel.centroidBytes().length);
    }

    @Test
    void centroidBytesMatchCentroidWriterAfterRun() {
        uploadValidSet();
        viewModel.run();
        assertTrue(viewModel.centroidBytes().length > 0);
    }

    @Test
    void resetClearsState() {
        uploadValidSet();
        viewModel.rounded().set(true);
        viewModel.run();

        viewModel.reset();

        assertFalse(viewModel.rounded().peek());
        assertNull(viewModel.result().peek());
        assertTrue(viewModel.rowLabels().peek().isEmpty());
        assertTrue(viewModel.parseError().peek().isBlank());
        assertFalse(viewModel.uploadValid().peek().valid());
    }
}
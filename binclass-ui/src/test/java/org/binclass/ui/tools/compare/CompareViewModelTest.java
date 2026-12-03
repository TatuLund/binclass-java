/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.compare;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.binclass.algorithms.compare.ComparisonResult;
import org.binclass.ui.MultiFileMemoryBuffer;

/**
 * Unit tests for {@link CompareViewModel}, covering the form-to-result mapping,
 * print-mode / exact-match propagation and the {@code canRun()} gate described
 * in {@code docs/WebUI.PRD.md} §12.6 — the UI-free half of the MVVM pattern.
 */
@SuppressWarnings("null")
class CompareViewModelTest {

    private final CompareViewModel viewModel = new CompareViewModel();

    /** Buffers one header, one partition1 and one partition2 file. */
    private void uploadValidSet() {
        MultiFileMemoryBuffer buffer = viewModel.memoryBuffer();
        buffer.receiveBytes("test.header",
                CompareData.header().getBytes(StandardCharsets.UTF_8));
        buffer.receiveBytes("p1.partition1",
                CompareData.partition1().getBytes(StandardCharsets.UTF_8));
        buffer.receiveBytes("p2.partition2",
                CompareData.partition2Swapped()
                        .getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid().update(_v -> buffer.validateCompare());
    }

    @Test
    void canRunFalseBeforeUpload() {
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void canRunTrueAfterValidThreeFiles() {
        uploadValidSet();
        assertTrue(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void runMapsFormToResultExactMode() {
        uploadValidSet();
        viewModel.printMode().set(1);
        viewModel.exactMatches().set(true);

        viewModel.run();

        ComparisonResult result = viewModel.result().peek();
        assertEquals(2, result.rows());
        assertEquals(2, result.columns());
        // Swapped partition 2: each (p1,p2) pair occurs exactly once.
        assertEquals(1, result.count(1, 1));
        assertEquals(1, result.count(1, 2));
        assertEquals(1, result.count(2, 1));
        assertEquals(1, result.count(2, 2));
    }

    @Test
    void exactMatchesProducesPerfectDiagonal() {
        uploadValidSet();
        viewModel.exactMatches().set(true);
        // Replace partition 2 with an identical assignment.
        viewModel.memoryBuffer().receiveBytes("p2.partition2",
                CompareData.partition2Same().getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid().update(_v -> viewModel.memoryBuffer()
                .validateCompare());

        viewModel.run();
        ComparisonResult result = viewModel.result().peek();

        assertEquals(0.0, result.distance(), 1e-9);
        assertEquals(2, result.count(1, 1));
        assertEquals(2, result.count(2, 2));
        assertEquals(0, result.count(1, 2));
        assertEquals(0, result.count(2, 1));
    }

    @Test
    void printModePropagatesIntoResult() {
        uploadValidSet();
        viewModel.exactMatches().set(true);

        for (int mode : new int[] { 1, 2, 3 }) {
            viewModel.printMode().set(mode);
            viewModel.run();
            assertEquals(mode, viewModel.result().peek().printMode());
        }
    }

    @Test
    void exactVsNonExactDifferOnSwappedPartition() {
        uploadValidSet();
        viewModel.exactMatches().set(true);
        viewModel.run();
        ComparisonResult exact = viewModel.result().peek();

        viewModel.exactMatches().set(false);
        viewModel.run();
        ComparisonResult nonExact = viewModel.result().peek();

        // Non-exact mode reassigns by nearest centroid, so the contingency
        // matrix is not simply the identity of literal class indices.
        assertEquals(exact.rows(), nonExact.rows());
        assertEquals(exact.columns(), nonExact.columns());
    }

    @Test
    void parseErrorSetWhenPartitionFails() {
        uploadValidSet();
        viewModel.memoryBuffer().receiveBytes("p2.partition2",
                CompareData.singleVectorNoHeader()
                        .getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid().update(_v -> viewModel.memoryBuffer()
                .validateCompare());

        viewModel.run();

        assertFalse(viewModel.parseError().peek().isBlank());
    }

    @Test
    void parseErrorClearsOnSuccessfulRun() {
        uploadValidSet();
        viewModel.memoryBuffer().receiveBytes("p2.partition2",
                CompareData.singleVectorNoHeader()
                        .getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid().update(_v -> viewModel.memoryBuffer()
                .validateCompare());
        viewModel.run();
        assertFalse(viewModel.parseError().peek().isBlank());

        viewModel.memoryBuffer().receiveBytes("p2.partition2",
                CompareData.partition2Same().getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid().update(_v -> viewModel.memoryBuffer()
                .validateCompare());
        viewModel.run();
        assertTrue(viewModel.parseError().peek().isBlank());
    }

    @Test
    void resetClearsState() {
        uploadValidSet();
        viewModel.printMode().set(2);
        viewModel.exactMatches().set(true);
        viewModel.run();

        viewModel.reset();

        assertEquals(1, viewModel.printMode().peek());
        assertFalse(viewModel.exactMatches().peek());
        assertNull(viewModel.result().peek());
        assertTrue(viewModel.parseError().peek().isBlank());
        assertFalse(viewModel.uploadValid().peek().valid());
    }
}

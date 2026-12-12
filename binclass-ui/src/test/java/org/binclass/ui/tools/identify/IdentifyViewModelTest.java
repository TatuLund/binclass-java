/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.identify;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.binclass.algorithms.core.Partition;
import org.binclass.ui.MultiFileMemoryBuffer;

/**
 * Unit tests for {@link IdentifyViewModel}, covering the form-to-result
 * mapping, the distance-type branch selection, the {@code k} selection gate and
 * the {@code canRun()} transitions described in {@code
 * docs/WebUI.PRD.md} §8.6 — the UI-free half of the MVVM pattern.
 */
@SuppressWarnings("null")
class IdentifyViewModelTest {

    private final IdentifyViewModel viewModel = new IdentifyViewModel();

    /** Buffers the three fixture files and refreshes the upload state. */
    private void upload(String centroidsContent) {
        MultiFileMemoryBuffer buffer = viewModel.memoryBuffer();
        buffer.receiveBytes("identify.header",
                IdentifyData.header().getBytes(StandardCharsets.UTF_8));
        buffer.receiveBytes("identify.data",
                IdentifyData.data().getBytes(StandardCharsets.UTF_8));
        buffer.receiveBytes("identify.centroids",
                centroidsContent.getBytes(StandardCharsets.UTF_8));
        viewModel.refreshUpload();
    }

    /** Buffers a valid single-set (k = 2) identify triple. */
    private void uploadValidSet() {
        upload(IdentifyData.centroids());
    }

    @Test
    void canRunFalseBeforeUpload() {
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void canRunTrueAfterValidThreeFiles() {
        uploadValidSet();
        assertTrue(Boolean.TRUE.equals(viewModel.canRun().peek()));
        assertEquals(List.of(2), viewModel.availableKs().peek());
        // A single-set log leaves the k selector unset — the sole record is
        // used as-is.
        assertNull(viewModel.selectedK().peek());
    }

    @Test
    void canRunFalseWithOnlyTwoFiles() {
        MultiFileMemoryBuffer buffer = viewModel.memoryBuffer();
        buffer.receiveBytes("identify.header",
                IdentifyData.header().getBytes(StandardCharsets.UTF_8));
        buffer.receiveBytes("identify.data",
                IdentifyData.data().getBytes(StandardCharsets.UTF_8));
        viewModel.refreshUpload();

        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
        assertFalse(viewModel.uploadValid().peek().valid());
    }

    @Test
    void canRunFalseOnCentroidLengthMismatch() {
        upload(IdentifyData.mismatchCentroids());

        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
        String reason = viewModel.canRunReason().peek();
        assertTrue(reason.contains("length 5"), reason);
        assertTrue(reason.contains("8"), reason);
    }

    @Test
    void runProducesAssignedPartition() {
        uploadValidSet();

        viewModel.run();

        Partition result = viewModel.result().peek();
        assertNotNull(result);
        assertEquals(2, result.size());
        assertEquals(4, result.getNumberOfVectors());
        // The 10101010 pattern (strains 0 and 2) lands in cluster 1, the
        // 01010101 pattern (strains 1 and 3) in cluster 2.
        assertEquals(2, result.getClusterSize(1));
        assertEquals(2, result.getClusterSize(2));
        assertTrue(viewModel.parseError().peek().isBlank());
        assertNotNull(viewModel.selectedCentroids());
        assertEquals(2, viewModel.selectedCentroids().size());
    }

    @Test
    void runPopulatesStochasticComplexityHeaderMetric() {
        uploadValidSet();

        viewModel.run();

        // The Partition component's header metric (Stochastic Complexity) is
        // computed for the classified partition, not left as NaN/n.a.
        double sc = viewModel.partitionModel().peek().stochasticComplexity();
        assertTrue(Double.isFinite(sc), "SC must be finite, was " + sc);
        assertTrue(sc > 0, "SC of the alternating fixture must be positive");
    }

    @Test
    void distanceTypeSelectsExpectedBranch() {
        for (IdentifyDistanceType type : IdentifyDistanceType.values()) {
            uploadValidSet();
            viewModel.distanceType().set(type);

            viewModel.run();

            Partition result = viewModel.result().peek();
            assertNotNull(result, "no result for " + type);
            assertEquals(2, result.size(), "wrong size for " + type);
            assertEquals(4, result.getNumberOfVectors(),
                    "lost vectors for " + type);
            assertTrue(viewModel.log().peek().contains(type.toString()));
        }
    }

    @Test
    void epsilonValidationGatesRun() {
        uploadValidSet();

        viewModel.epsilon().set(0.9);
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
        assertTrue(viewModel.canRunReason().peek().contains("0.5"));

        viewModel.epsilon().set(0.001);
        assertTrue(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void multiSetKSelectionPicksMatchingRecord() {
        upload(IdentifyData.multiCentroids());

        assertEquals(List.of(2, 3), viewModel.availableKs().peek());
        // A multi-set log defaults to the first record's cluster count.
        assertEquals(2, viewModel.selectedK().peek());
        assertTrue(Boolean.TRUE.equals(viewModel.canRun().peek()));

        viewModel.selectedK().set(3);
        assertTrue(Boolean.TRUE.equals(viewModel.canRun().peek()));

        viewModel.run();
        Partition result = viewModel.result().peek();
        assertNotNull(result);
        assertEquals(3, result.size());
        assertEquals(3, viewModel.selectedCentroids().size());
    }

    @Test
    void unmatchedKDisablesRunWithReason() {
        upload(IdentifyData.multiCentroids());

        viewModel.selectedK().set(5);
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
        String reason = viewModel.canRunReason().peek();
        assertTrue(reason.contains("k = 2, 3"), reason);

        viewModel.run();
        assertFalse(viewModel.parseError().peek().isBlank());
        assertNull(viewModel.result().peek());
    }

    @Test
    void generateTreePopulatesTreeModel() throws Exception {
        uploadValidSet();
        viewModel.run();
        assertNotNull(viewModel.result().peek());
        assertTrue(Boolean.TRUE.equals(viewModel.canGenerateTree().peek()));

        viewModel.generateTree();
        var model = viewModel.treeModel();
        for (int i = 0; i < 200 && model.peek() == null; i++) {
            Thread.sleep(10);
        }
        assertNotNull(model.peek(), "treeModel should be populated");
    }

    @Test
    void resetClearsState() {
        uploadValidSet();
        viewModel.distanceType().set(IdentifyDistanceType.HAMMING);
        viewModel.run();
        assertNotNull(viewModel.result().peek());

        viewModel.reset();

        assertNull(viewModel.result().peek());
        assertFalse(viewModel.uploadValid().peek().valid());
        assertEquals(IdentifyDistanceType.SHANNON,
                viewModel.distanceType().peek());
        assertEquals(0.001, viewModel.epsilon().peek());
        assertNull(viewModel.selectedCentroids());
        assertTrue(viewModel.log().peek().isBlank());
    }
}
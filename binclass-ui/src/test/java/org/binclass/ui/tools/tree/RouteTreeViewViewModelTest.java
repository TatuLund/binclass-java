/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.tree;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Partition;
import org.binclass.components.tree.TreeModel;
import org.binclass.components.tree.TreeNodeData;
import org.binclass.ui.MultiFileMemoryBuffer;

/**
 * Unit tests for {@link RouteTreeViewViewModel}, covering the form-to-model
 * mapping, the {@code canRun()} gate and the synchronous dendrogram build
 * described in {@code docs/WebUI.PRD.md} §15.6 — the UI-free half of the MVVM
 * pattern.
 */
class RouteTreeViewViewModelTest {

    private final RouteTreeViewViewModel viewModel = new RouteTreeViewViewModel();

    /** Buffers one partition and one header file, then validates. */
    private void uploadValidSet() {
        MultiFileMemoryBuffer buffer = viewModel.memoryBuffer();
        buffer.receiveBytes("test.header",
                "vecoffs=23\nveclen=8\nidoffs=15\nnamelen=9\n"
                        .getBytes(StandardCharsets.UTF_8));
        buffer.receiveBytes("tree.partition", treePartition()
                .getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid().update(_v -> buffer.validatePartition());
    }

    /**
     * Partition file content: strains 0-1 in class 1, strains 2-3 in class 2.
     */
    private static String treePartition() {
        StringBuilder sb = new StringBuilder();
        sb.append("Class 1\n");
        for (int i = 0; i < 2; i++) {
            sb.append(formatVectorLine("strain" + i, bits(i))).append('\n');
        }
        sb.append("Class 2\n");
        for (int i = 2; i < 4; i++) {
            sb.append(formatVectorLine("strain" + i, bits(i))).append('\n');
        }
        return sb.toString();
    }

    private static String formatVectorLine(String strain, String b) {
        String name = "XXXXXXXXX";
        StringBuilder sb = new StringBuilder(name);
        while (sb.length() < 15) {
            sb.append(' ');
        }
        sb.append(strain);
        while (sb.length() < 23) {
            sb.append(' ');
        }
        sb.append(b);
        return sb.toString();
    }

    private static String bits(int i) {
        return new String[] { "10101010", "01010101", "11001100",
                "00110011" }[i];
    }

    /** Builds a two-cluster partition with labelled vectors for translation. */
    private static Partition samplePartition() {
        Partition partition = new Partition(2, 3);
        partition.addElement(1, new BinaryVector(new int[] { 0, 1, 1 }, 3));
        partition.addElement(1, new BinaryVector(new int[] { 1, 1, 0 }, 3));
        partition.addElement(2, new BinaryVector(new int[] { 1, 0, 0 }, 3));
        return partition;
    }

    @Test
    void canRunFalseBeforeUpload() {
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void canRunTrueAfterValidTwoFiles() {
        uploadValidSet();
        assertTrue(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void runBuildsTreeModelFromPartition() {
        uploadValidSet();
        viewModel.run();

        TreeModel model = viewModel.treeModel().peek();
        assertNotNull(model);
        assertFalse(model.nodes().isEmpty());
        // Two clusters -> two leaves plus one root.
        assertEquals(3, model.nodes().size());
        TreeNodeData root = model.nodes().get(model.nodes().size() - 1);
        assertFalse(root.isLeaf());
        assertEquals(4, root.size());
    }

    @Test
    void runRecordsParseErrorWhenNoHeader() {
        viewModel.memoryBuffer().receiveBytes("tree.partition",
                treePartition().getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid().update(_v -> viewModel.memoryBuffer()
                .validatePartition());
        viewModel.run();
        assertFalse(viewModel.parseError().peek().isBlank());
    }

    @Test
    void runMapsHellingerModeToBuild() {
        uploadValidSet();
        viewModel.useHellinger().set(1);
        viewModel.run();

        TreeModel model = viewModel.treeModel().peek();
        assertNotNull(model);
        assertFalse(model.nodes().get(model.nodes().size() - 1).isLeaf());
    }

    @Test
    void runMapsJeffreysPriorFlag() {
        uploadValidSet();
        viewModel.jeffreysPrior().set(true);
        viewModel.run();

        TreeModel model = viewModel.treeModel().peek();
        assertNotNull(model);
    }

    @Test
    void jeffreysPriorEnabledOnlyForStochasticComplexityMode() {
        assertFalse(Boolean.TRUE
                .equals(viewModel.jeffreysPriorEnabled().peek()),
                "The default class-nearness mode does not use stochastic complexity");

        viewModel.useHellinger().set(1);
        assertFalse(Boolean.TRUE
                .equals(viewModel.jeffreysPriorEnabled().peek()));
        viewModel.useHellinger().set(2);
        assertFalse(Boolean.TRUE
                .equals(viewModel.jeffreysPriorEnabled().peek()));

        viewModel.useHellinger().set(4);
        assertTrue(Boolean.TRUE
                .equals(viewModel.jeffreysPriorEnabled().peek()),
                "Stochastic complexity is the only mode with a relevant Jeffreys prior");
    }

    @Test
    void resetClearsState() {
        uploadValidSet();
        viewModel.useHellinger().set(2);
        viewModel.jeffreysPrior().set(true);
        viewModel.run();

        viewModel.reset();

        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
        assertEquals(0, viewModel.useHellinger().peek());
        assertFalse(viewModel.jeffreysPrior().peek());
        assertNull(viewModel.treeModel().peek());
        assertNull(viewModel.partition());
    }
}

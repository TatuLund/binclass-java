/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.cut;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.binclass.algorithms.core.Partition;
import org.binclass.ui.MultiFileMemoryBuffer;

/**
 * Unit tests for {@link CutViewModel}, covering the form-to-result mapping, the
 * {@code canRun()} gate and the interval-strategy dispatch described in
 * {@code docs/WebUI.PRD.md} §16 — the UI-free half of the MVVM pattern.
 */
@SuppressWarnings("null")
class CutViewModelTest {

    /** Offset to the start of the binary portion of a partition line. */
    private static final int VEC_OFFS = 23;
    /** Number of bits stored in each vector. */
    private static final int VECLEN = 8;
    /** Offset to the start of the strain identifier within a partition line. */
    private static final int ID_OFFS = 15;
    /** Length of the leading class-name field parsed from a partition line. */
    private static final int NAME_LEN = 9;

    private final CutViewModel viewModel = new CutViewModel();

    /** Buffers one header, one partition1 and one partition2 file. */
    private void uploadValidSet() {
        MultiFileMemoryBuffer buffer = viewModel.memoryBuffer();
        buffer.receiveBytes("cut.header",
                header().getBytes(StandardCharsets.UTF_8));
        buffer.receiveBytes("p1.partition1",
                partition1().getBytes(StandardCharsets.UTF_8));
        buffer.receiveBytes("p2.partition2",
                partition2().getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid().update(_v -> buffer.validateCompare());
    }

    private static String header() {
        return "vecoffs=" + VEC_OFFS + "\n"
                + "veclen=" + VECLEN + "\n"
                + "idoffs=" + ID_OFFS + "\n"
                + "namelen=" + NAME_LEN + "\n";
    }

    private static String formatVectorLine(String strain, String bits) {
        StringBuilder sb = new StringBuilder();
        sb.append('X');
        while (sb.length() < ID_OFFS) {
            sb.append(' ');
        }
        sb.append(strain);
        while (sb.length() < VEC_OFFS) {
            sb.append(' ');
        }
        sb.append(bits);
        return sb.toString();
    }

    private static String partition(List<Integer> classes, List<String> strains,
            List<String> bits) {
        StringBuilder sb = new StringBuilder();
        Integer prev = null;
        for (int i = 0; i < strains.size(); i++) {
            int c = classes.get(i);
            if (prev == null || prev != c) {
                sb.append("Class ").append(c).append('\n');
            }
            sb.append(formatVectorLine(strains.get(i), bits.get(i)))
                    .append('\n');
            prev = c;
        }
        return sb.toString();
    }

    /** Partition 1: strains 0-1 in class 1, strain 2 in class 2. */
    private static String partition1() {
        return partition(List.of(1, 1, 2),
                List.of("strain0", "strain1", "strain2"),
                List.of("10101010", "01010101", "11001100"));
    }

    /** Partition 2: strain 0 in class 1, strains 1-2 in class 2. */
    private static String partition2() {
        return partition(List.of(1, 2, 2),
                List.of("strain0", "strain1", "strain2"),
                List.of("10101010", "01010101", "11001100"));
    }

    @Test
    void canRunFalseBeforeUpload() {
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void canRunTrueAfterValidThreeFilesWithFlag() {
        uploadValidSet();
        viewModel.relativeInt().set(true);
        assertTrue(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void canRunTrueWithValidUploadAndNoFlag() {
        uploadValidSet();
        viewModel.relativeInt().set(false);
        viewModel.minimalInt().set(false);
        viewModel.maximalInt().set(false);
        viewModel.analyseStab().set(false);
        viewModel.analyseInt().set(false);
        // PRD §16: Run enables once three files are present; with no strategy
        // flag set the standard interval analysis (minimalInterval) runs.
        assertTrue(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void runDispatchesSimpleIntersectionForRelativeInt() {
        uploadValidSet();
        viewModel.relativeInt().set(true);

        viewModel.run();

        Partition result = viewModel.result().peek();
        assertNotNull(result);
        // Every vector is shared between the two partitions, so relative
        // intersection keeps all of them grouped by partition1 clusters.
        assertEquals(3, result.getNumberOfVectors());
        assertTrue(viewModel.summaryText().peek().contains("Cut complete"));
    }

    @Test
    void runRecordsParseErrorWhenNoHeader() {
        viewModel.memoryBuffer().receiveBytes("p1.partition1",
                partition1().getBytes(StandardCharsets.UTF_8));
        viewModel.memoryBuffer().receiveBytes("p2.partition2",
                partition2().getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid().update(_v -> viewModel.memoryBuffer()
                .validateCompare());
        viewModel.run();
        assertFalse(viewModel.parseError().peek().isBlank());
    }

    @Test
    void newSearchClearsForm() {
        uploadValidSet();
        viewModel.relativeInt().set(true);
        viewModel.minimalInt().set(true);
        viewModel.delta().set(1.5);

        viewModel.reset();

        assertEquals(false, viewModel.relativeInt().peek());
        assertEquals(false, viewModel.minimalInt().peek());
        assertEquals(0.0, viewModel.delta().peek());
        assertTrue(viewModel.result().peek() == null);
    }
}

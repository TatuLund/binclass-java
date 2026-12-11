/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.generate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.ui.tools.identify.IdentifyData;

/**
 * Unit tests for {@link GenerateViewModel}, covering the canRun() gating, the
 * per-generator dispatch (including the single-cluster {@code Partition(1)}
 * wrap for BERN), the {@code -u} uniqueVectors pass-through, the summary text
 * and the download bytes described in {@code docs/WebUI.PRID.md} §14.6 — the
 * UI-free half of the MVVM pattern. The random-generator dispatch reuses the
 * shared Identify fixtures; the Markov/Bernoulli tests use purpose-built
 * references whose learned transition/centroid values make the generated output
 * deterministic.
 */
@SuppressWarnings("null")
class GenerateViewModelTest {

    private final GenerateViewModel viewModel = new GenerateViewModel();

    // --- fixture helpers -------------------------------------------------

    /** Buffers a header and data file, then refreshes the upload validation. */
    private void upload(String headerContent, String dataContent) {
        viewModel.memoryBuffer().receiveBytes("gen.header",
                headerContent.getBytes(StandardCharsets.UTF_8));
        viewModel.memoryBuffer().receiveBytes("gen.dat",
                dataContent.getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid()
                .update(_ -> viewModel.memoryBuffer().validate());
    }

    /** Builds a key/value header declaring the given vector length. */
    private static String header(int vecLen) {
        return "vecoffs=23\n"
                + "veclen=" + vecLen + "\n"
                + "idoffs=15\n"
                + "namelen=9\n";
    }

    /**
     * Formats one data line per bit string so the binary portion lands at
     * offset 23, matching {@code UploadedDataLoader}'s expectations.
     */
    private static String data(String... bits) {
        StringBuilder sb = new StringBuilder();
        for (String b : bits) {
            StringBuilder line = new StringBuilder();
            line.append('X');
            while (line.length() < 23) {
                line.append(' ');
            }
            line.append(b);
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    /** Uploads a valid pair and a valid vector count so canRun() is true. */
    private void uploadValidPair() {
        upload(header(IdentifyData.VECLEN), IdentifyData.data());
        viewModel.vecsToGen().set(10);
    }

    // --- canRun() gating --------------------------------------------------

    @Test
    void canRunFalseBeforeUpload() {
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
        assertFalse(viewModel.canRunReason().peek().isBlank());
    }

    @Test
    void canRunFalseWithSingleFile() {
        viewModel.memoryBuffer().receiveBytes("gen.header",
                header(IdentifyData.VECLEN).getBytes(StandardCharsets.UTF_8));
        viewModel.uploadValid()
                .update(_ -> viewModel.memoryBuffer().validate());
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void canRunFalseWithMissingVectorCount() {
        upload(header(IdentifyData.VECLEN), IdentifyData.data());
        // vecsToGen defaults to 0 — the field is required (§14.2).
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
        assertTrue(viewModel.canRunReason().peek().contains("vector count"));

        viewModel.vecsToGen().set(GenerateParametersForm.MAX_VECS + 1);
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));

        viewModel.vecsToGen().set(5);
        assertTrue(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void canRunFalseWithBadGeneratorType() {
        upload(header(IdentifyData.VECLEN), IdentifyData.data());
        viewModel.vecsToGen().set(5);
        assertTrue(Boolean.TRUE.equals(viewModel.canRun().peek()));

        viewModel.dataGenType().set(7);
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void canRunTrueAfterValidUploadAndForm() {
        uploadValidPair();
        assertTrue(Boolean.TRUE.equals(viewModel.canRun().peek()));
        assertTrue(viewModel.canRunReason().peek().isBlank());
    }

    @Test
    void canRunFalseWhenReferenceIsEmpty() {
        // An empty reference set makes the generators return nothing, so Run
        // must stay disabled rather than produce nothing (§14.3).
        upload(header(IdentifyData.VECLEN), "");
        viewModel.vecsToGen().set(5);
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
        assertTrue(
                viewModel.canRunReason().peek().contains("no vectors"));
    }

    // --- generator dispatch ------------------------------------------------

    @Test
    void randomDispatchGeneratesRequestedCount() {
        uploadValidPair();
        viewModel.run();

        VectorSet result = viewModel.result().peek();
        assertNotNull(result);
        assertEquals(10, result.size());
        for (BinaryVector bv : result) {
            assertEquals(IdentifyData.VECLEN, bv.getLength());
        }
        assertTrue(viewModel.summary().peek().contains("Generator: RAND"));
        assertTrue(viewModel.summary().peek()
                .contains("Generated 10 vectors of length "
                        + IdentifyData.VECLEN));
    }

    @Test
    void markovDispatchLearnsTransitionsFromReference() {
        // The automaton built from reference "0111" leaves every node with a
        // single observed next bit, so the Markov generator deterministically
        // reproduces the input pattern — output no uniform-random generator
        // could guarantee.
        upload(header(4), data("0111"));
        viewModel.vecsToGen().set(10);
        viewModel.dataGenType().set(GenerateParametersForm.GENERATOR_MARKOV);
        viewModel.run();

        VectorSet result = viewModel.result().peek();
        assertNotNull(result);
        assertEquals(10, result.size());
        for (BinaryVector bv : result) {
            assertArrayEquals(new int[] { 0, 1, 1, 1 }, bv.getEl());
        }
        assertTrue(viewModel.summary().peek().contains("Generator: MARKOV"));
    }

    @Test
    void bernoulliDispatchWrapsReferenceInSingleClusterPartition() {
        // Reference "11" gives an all-ones centroid, so Bernoulli generation
        // (which reads the reference through a single-cluster Partition(1),
        // exactly as the CLI does) reproduces "11" deterministically.
        upload(header(2), data("11"));
        viewModel.vecsToGen().set(10);
        viewModel.dataGenType().set(GenerateParametersForm.GENERATOR_BERN);
        viewModel.run();

        VectorSet result = viewModel.result().peek();
        assertNotNull(result);
        assertEquals(10, result.size());
        for (BinaryVector bv : result) {
            assertArrayEquals(new int[] { 1, 1 }, bv.getEl());
        }
        assertTrue(viewModel.summary().peek().contains("Generator: BERN"));
    }

    // --- uniqueVectors pass-through ----------------------------------------

    @Test
    void uniqueVectorsFlagRemovesDuplicates() {
        // The all-ones reference generates identical "11" vectors; with -u the
        // duplicates collapse to a single vector, and without it every
        // generated vector is kept.
        upload(header(2), data("11"));
        viewModel.vecsToGen().set(10);
        viewModel.dataGenType().set(GenerateParametersForm.GENERATOR_BERN);

        viewModel.uniqueVectors().set(true);
        viewModel.run();
        assertEquals(1, viewModel.result().peek().size());

        viewModel.uniqueVectors().set(false);
        viewModel.run();
        assertEquals(10, viewModel.result().peek().size());
    }

    // --- parse errors, download bytes and reset -----------------------------

    @Test
    void parseFailureDisablesRunAndSetsParseError() {
        // A non-numeric veclen makes the shared header fail to parse.
        upload("veclen=abc\nvecoffs=23\n", IdentifyData.data());
        viewModel.vecsToGen().set(5);

        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));

        viewModel.run();
        assertFalse(viewModel.parseError().peek().isBlank());
        assertTrue(viewModel.parseError().peek().contains("Reference data"));
        assertNull(viewModel.result().peek());
    }

    @Test
    void generatedBytesAlignWithNameIdAndVectorColumns() {
        uploadValidPair();
        viewModel.run();

        byte[] bytes = viewModel.generatedBytes();
        String content = new String(bytes, StandardCharsets.UTF_8);
        List<String> lines = content.lines().toList();
        // One row per generated vector — no "<count> <length>" metadata line,
        // exactly like the input data file (§14.6).
        assertEquals(10, lines.size());

        HashSet<String> ids = new HashSet<>();
        for (String line : lines) {
            // Each row mirrors the aligned input format declared by the
            // header (idoffs=15, vecoffs=23): the generator's name label
            // left-justified up to the id offset, the sequential id up to
            // the vector offset, then one contiguous bit strip.
            assertEquals("RAND VECT", line.substring(0, 15).trim());
            assertTrue(line.substring(15, 23).trim().matches("\\d{5}"));
            assertTrue(line.substring(23).matches("[01]+"));
            assertEquals(23 + IdentifyData.VECLEN, line.length());
            ids.add(line.substring(15, 23).trim());
        }
        // Ids are unique and sequential across the rows.
        assertEquals(10, ids.size());
        assertTrue(ids.contains("00001"));
    }

    @Test
    void generatedBytesEmptyBeforeRun() {
        assertEquals(0, viewModel.generatedBytes().length);
    }

    @Test
    void resetClearsEverything() {
        uploadValidPair();
        viewModel.uniqueVectors().set(true);
        viewModel.dataGenType().set(GenerateParametersForm.GENERATOR_BERN);
        viewModel.run();
        assertNotNull(viewModel.result().peek());

        viewModel.reset();

        assertNull(viewModel.result().peek());
        assertEquals("", viewModel.summary().peek());
        assertEquals("", viewModel.parseError().peek());
        assertFalse(viewModel.uploadValid().peek().valid());
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
        assertEquals(GenerateParametersForm.defaults(),
                viewModel.parameters().peek());
        assertFalse(viewModel.memoryBuffer().validate().valid(),
                "buffer must be empty after reset");
    }
}
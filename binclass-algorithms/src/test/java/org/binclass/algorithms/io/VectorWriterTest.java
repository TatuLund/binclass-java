/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.io;

import static org.junit.jupiter.api.Assertions.*;

import org.binclass.algorithms.core.BinaryVector;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link VectorWriter} covering vector serialization formats.
 */
final class VectorWriterTest {

    @Test
    void writePicFormatWithSingleVector() {
        int[] el = { 1, 0, 1 };
        String result = VectorWriter.writePicFormat(el);

        assertNotNull(result);
        assertEquals("1 0 1", result);
    }

    @Test
    void writeEmpiricalFormatWithSingleVector() {
        int[] el = { 1, 0, 1 };
        String result = VectorWriter.writeEmpiricalFormat(el);

        assertNotNull(result);
        assertEquals("1 0 1", result);
    }

    @Test
    void writeBinaryFormatWithSingleVector() {
        int[] el = { 1, 0, 1 };
        String result = VectorWriter.writeBinaryFormat(el);

        assertNotNull(result);
        assertFalse(result.isEmpty());
    }

    @Test
    void writeWithStrainPrefix() {
        int[] el = { 1, 0, 1 };
        String strain = "strain_A";
        String result = VectorWriter.writeWithStrain(el, strain);

        assertNotNull(result);
        assertTrue(result.startsWith("strain_A\t"));
        assertTrue(result.contains("1 0 1"));
    }

    @Test
    void writeBatchMultipleVectors() {
        int[][] vectors = { { 1, 0 }, { 0, 1 } };
        String result = VectorWriter.writeBatch(vectors);

        assertNotNull(result);
        // Should contain both vectors separated by newline
        assertTrue(result.contains("1 0"));
        assertTrue(result.contains("0 1"));
    }

    @Test
    void writeWithHeaderIncludesMetadata() {
        int[][] vectors = { { 1, 0 }, { 0, 1 } };
        String result = VectorWriter.writeWithHeader(vectors);

        assertNotNull(result);
        // Header should contain vector count and length
        assertTrue(result.startsWith("2 2"));
    }

    @Test
    void writePicFormatNullVectorThrows() {
        assertThrows(NullPointerException.class,
                () -> VectorWriter.writePicFormat(null));
    }

    @Test
    void writeBatchNullVectorsThrows() {
        assertThrows(NullPointerException.class,
                () -> VectorWriter.writeBatch((int[][]) null));
    }

    @Test
    void writeWithHeaderEmptyVectors() {
        int[][] vectors = {};
        String result = VectorWriter.writeWithHeader(vectors);

        assertNotNull(result);
        assertEquals("", result); // Empty array produces empty string
    }

    @Test
    void writePicFormatSingleElement() {
        int[] el = { 0 };
        String result = VectorWriter.writePicFormat(el);

        assertNotNull(result);
        assertEquals("0", result);
    }

    @Test
    void writeWithStrainNullStrain() {
        int[] el = { 1, 0, 1 };
        String result = VectorWriter.writeWithStrain(el, null);

        assertNotNull(result);
        assertFalse(result.startsWith("\t")); // No prefix when strain is null
        assertEquals("1 0 1", result);
    }

    // writeAligned — input-format aligned rows (§14.6)

    @Test
    void writeAlignedPadsNameAndIdToHeaderOffsets() {
        // Header mirrors the project's test.header: id at 15, bits at 23.
        FormatParser.Header header = new FormatParser.Header(-1, 4, null, 23,
                15, 9);
        BinaryVector bv = new BinaryVector(new int[] { 1, 0, 1, 0 }, 4);
        bv.setClassName("RAND VECT");
        bv.setStrain("00001");

        String result = VectorWriter.writeAligned(new BinaryVector[] { bv },
                header);

        assertEquals("RAND VECT      00001   1010\n", result);
    }

    @Test
    void writeAlignedTruncatesOverlongFields() {
        FormatParser.Header header = new FormatParser.Header(-1, 2, null, 23,
                15, 9);
        BinaryVector bv = new BinaryVector(new int[] { 1, 1 }, 2);
        bv.setClassName("VERY LONG NAME");
        bv.setStrain("0123456789");

        String result = VectorWriter.writeAligned(new BinaryVector[] { bv },
                header);

        // The 14-char name is padded to the 15-char id-offset field, the
        // 10-char id is truncated to the 8-char id field, and the bits still
        // start at column 23.
        assertEquals("VERY LONG NAME 0123456711\n", result);
        assertEquals("11", result.substring(23, 25));
    }

    @Test
    void writeAlignedEmptyVectorSetProducesEmptyString() {
        FormatParser.Header header = new FormatParser.Header(-1, 4, null, 23,
                15, 9);

        assertEquals("",
                VectorWriter.writeAligned(new BinaryVector[0], header));
    }
}

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.generate;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link DataGenerator} covering data generation algorithms.
 */
final class DataGeneratorTest {

    @Test
    void bernoulliGenWithSingleCluster() {
        Partition partition = createPartition(new int[][] { { 1, 0, 1 } },
                new int[] { 5 });

        VectorSet result = DataGenerator.bernoulliGen(partition, 3);

        assertNotNull(result);
        assertEquals(3, result.size()); // 3 vectors generated
    }

    @Test
    void bernoulliGenWithMultipleClusters() {
        Partition partition = createPartition(
                new int[][] { { 1, 0 }, { 0, 1 } }, new int[] { 4, 4 });

        VectorSet result = DataGenerator.bernoulliGen(partition, 2);

        assertNotNull(result);
        assertEquals(4, result.size()); // 2 vectors per cluster * 2 clusters
    }

    @Test
    void markovGenWithEmptyVectorSet() {
        VectorSet empty = new VectorSet();

        VectorSet result = DataGenerator.markovGen(empty, 5);

        assertNotNull(result);
        assertEquals(0, result.size()); // Empty input produces empty output
    }

    @Test
    void markovGenWithSingleVector() {
        int[] el = { 1, 0, 1, 0 };
        BinaryVector bv = new BinaryVector(el, 4);
        VectorSet vectors = new VectorSet();
        vectors.addElement(bv);

        VectorSet result = DataGenerator.markovGen(vectors, 3);

        assertNotNull(result);
        assertEquals(3, result.size()); // Generated 3 vectors
        // The automaton built from a single vector has one observed next
        // bit per node, so every generated vector reproduces the input.
        for (BinaryVector generated : result) {
            assertArrayEquals(new int[] { 1, 0, 1, 0 }, generated.getEl());
        }
    }

    @Test
    void vectorGenWithEmptyVectorSet() {
        VectorSet empty = new VectorSet();

        VectorSet result = DataGenerator.vectorGen(empty, 5);

        assertNotNull(result);
        assertEquals(0, result.size()); // Empty input produces empty output
    }

    @Test
    void vectorGenWithSingleVector() {
        int[] el = { 1, 0, 1 };
        BinaryVector bv = new BinaryVector(el, 3);
        VectorSet vectors = new VectorSet();
        vectors.addElement(bv);

        VectorSet result = DataGenerator.vectorGen(vectors, 4);

        assertNotNull(result);
        assertEquals(4, result.size()); // Generated 4 random vectors
    }

    @Test
    void vectorGenProducesCorrectLength() {
        int[] el = { 1, 0, 1, 0, 1 };
        BinaryVector bv = new BinaryVector(el, 5);
        VectorSet vectors = new VectorSet();
        vectors.addElement(bv);

        VectorSet result = DataGenerator.vectorGen(vectors, 2);

        for (BinaryVector generated : result) {
            assertEquals(5, generated.getLength()); // Same length as input
        }
    }

    @Test
    void randomGenWithPositiveLength() {
        BinaryVector result = DataGenerator.randomGen(10);

        assertNotNull(result);
        assertEquals(10, result.getLength());
    }

    @Test
    void randomGenWithNegativeLength() {
        assertThrows(IllegalArgumentException.class,
                () -> DataGenerator.randomGen(-5));
    }

    @Test
    void randomGenProducesBinaryValues() {
        BinaryVector result = DataGenerator.randomGen(100);
        int[] el = result.getEl();

        for (int value : el) {
            assertTrue(value == 0 || value == 1); // All values should be 0 or 1
        }
    }

    @Test
    void bernoulliGenWithNullPartition() {
        assertThrows(NullPointerException.class,
                () -> DataGenerator.bernoulliGen(null, 5));
    }

    @Test
    void markovGenWithNullVectors() {
        assertThrows(NullPointerException.class,
                () -> DataGenerator.markovGen(null, 5));
    }

    @Test
    void vectorGenWithNullVectors() {
        assertThrows(NullPointerException.class,
                () -> DataGenerator.vectorGen(null, 5));
    }

    // uniqueVectors overloads

    @Test
    void vectorGenWithUniqueFlagDropsDuplicates() {
        // A length-1 reference admits only the patterns "0" and "1", so
        // generating 50 random vectors and deduplicating keeps at most 2.
        VectorSet vectors = new VectorSet();
        vectors.addElement(new BinaryVector(new int[] { 1 }, 1));

        VectorSet result = DataGenerator.vectorGen(vectors, 50, true);

        assertTrue(result.size() <= 2);
        assertNoDuplicateBits(result);
        for (BinaryVector generated : result) {
            assertEquals(1, generated.getLength()); // Length preserved
        }
    }

    @Test
    void vectorGenWithoutUniqueFlagKeepsAllGeneratedVectors() {
        // The existing two-arg signature must keep every generated vector
        // even when bit patterns repeat (VectorSet dedupes by identity).
        VectorSet vectors = new VectorSet();
        vectors.addElement(new BinaryVector(new int[] { 1 }, 1));

        VectorSet result = DataGenerator.vectorGen(vectors, 50);

        assertEquals(50, result.size());
    }

    @Test
    void markovGenWithUniqueFlagDropsDuplicates() {
        // Reference vectors "00" and "11" leave the automaton with the
        // observed prefix "" -> {0,1} but a deterministically forced second
        // bit per branch, so every generated vector is "00" or "11" and
        // deduplication collapses the 50 draws to those two patterns.
        VectorSet vectors = new VectorSet();
        vectors.addElement(new BinaryVector(new int[] { 0, 0 }, 2));
        vectors.addElement(new BinaryVector(new int[] { 1, 1 }, 2));

        VectorSet result = DataGenerator.markovGen(vectors, 50, true);

        assertEquals(2, result.size());
        assertNoDuplicateBits(result);
        Set<String> patterns = new HashSet<>();
        for (BinaryVector generated : result) {
            String key = Arrays.toString(generated.getEl());
            assertTrue(key.equals("[0, 0]") || key.equals("[1, 1]"),
                    "unexpected pattern: " + key);
            patterns.add(key);
        }
        assertEquals(2, patterns.size());
    }

    @Test
    void bernoulliGenWithUniqueFlagDropsDuplicates() {
        // The centroid of {1, 0} is [0.25, 0.0]: bit 1 is generated 0 with
        // probability 1, so only the "00"/"10" patterns can occur and
        // deduplication keeps at most 2.
        Partition partition = createPartition(new int[][] { { 1, 0 } },
                new int[] { 4 });

        VectorSet result = DataGenerator.bernoulliGen(partition, 50, true);

        assertTrue(result.size() <= 2);
        assertNoDuplicateBits(result);
    }

    // Generator naming metadata (gendat.c bv_set_name / bv_set_id mirror)

    @Test
    void allGeneratorsStampLabelAndSequentialIds() {
        VectorSet reference = new VectorSet();
        reference.addElement(new BinaryVector(new int[] { 1, 0 }, 2));

        Partition partition = new Partition(1);
        partition.getElements(1).add(reference.iterator().next());

        assertLabelsAndIds(DataGenerator.vectorGen(reference, 3),
                "RAND VECT");
        assertLabelsAndIds(DataGenerator.markovGen(reference, 3),
                "MARC PROC");
        assertLabelsAndIds(DataGenerator.bernoulliGen(partition, 3),
                "BERN DATA");
    }

    @Test
    void randomGenStampsLabelAndId() {
        BinaryVector bv = DataGenerator.randomGen(5);

        assertEquals("RAND VECT", bv.getClassName());
        assertEquals("00001", bv.getStrain());
    }

    /**
     * Asserts every generated vector carries the generator's label and a
     * unique, five-digit sequential id starting at {@code 00001}.
     */
    private static void assertLabelsAndIds(VectorSet vectors, String label) {
        assertFalse(vectors.isEmpty());
        Set<String> ids = new HashSet<>();
        int index = 1;
        for (BinaryVector bv : vectors) {
            assertEquals(label, bv.getClassName());
            assertEquals(String.format("%05d", index++), bv.getStrain());
            assertTrue(ids.add(bv.getStrain()),
                    "duplicate id: " + bv.getStrain());
        }
    }

    /**
     * Asserts the set holds no two vectors with identical bits — the
     * equality-by-bit-content semantics of the {@code uniqueVectors} flag.
     */
    private static void assertNoDuplicateBits(VectorSet vectors) {
        Set<String> seen = new HashSet<>();
        for (BinaryVector bv : vectors) {
            assertTrue(seen.add(Arrays.toString(bv.getEl())),
                    "duplicate vector found: "
                            + Arrays.toString(bv.getEl()));
        }
    }

    // Helper methods

    private Partition createPartition(int[][] vectors, int[] sizes) {
        Partition partition = new Partition(vectors.length, vectors[0].length);
        for (int c = 0; c < vectors.length; c++) {
            for (int v = 0; v < sizes[c]; v++) {
                BinaryVector bv = new BinaryVector(vectors[c],
                        vectors[c].length);
                partition.addElement(c + 1, bv); // 1-based index
            }
        }
        return partition;
    }
}

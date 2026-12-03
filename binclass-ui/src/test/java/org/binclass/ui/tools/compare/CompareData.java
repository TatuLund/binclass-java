/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.compare;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.jspecify.annotations.NullMarked;

/**
 * Shared fixtures for the Compare display tests. Provides a fixed header format
 * and helpers that build {@code .partition1}/{@code .partition2} file content
 * at the configured offsets, so unit tests, browserless tests and Playwright
 * ITs all parse against identical data.
 */
@NullMarked
public final class CompareData {

    /** Offset to the start of the binary portion of a partition line. */
    public static final int VEC_OFFS = 23;
    /** Number of bits stored in each vector. */
    public static final int VECLEN = 8;
    /** Offset to the start of the strain identifier within a partition line. */
    public static final int ID_OFFS = 15;
    /** Length of the leading class-name field parsed from a partition line. */
    public static final int NAME_LEN = 9;

    /**
     * Encodes text to UTF-8 bytes for buffering into the upload memory buffer.
     */
    public static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private CompareData() {
        // Utility class — prevent instantiation.
    }

    /** Four shared strains used by every fixture partition. */
    public static final List<String> STRAINS = List.of("strain0", "strain1",
            "strain2", "strain3");

    /**
     * The eight-bit vectors carried by every fixture, in {@link #STRAINS}
     * order.
     */
    public static final List<String> BITS = List.of("10101010", "01010101",
            "11001100", "00110011");

    /** Literal cluster assignment of each strain in partition 1. */
    public static final List<Integer> P1_CLASSES = List.of(1, 1, 2, 2);

    /**
     * The shared header text parsed by {@code FormatParser}: key=value pairs
     * for the vector offsets and length used to read both partitions.
     */
    public static String header() {
        return "vecoffs=" + VEC_OFFS + "\n"
                + "veclen=" + VECLEN + "\n"
                + "idoffs=" + ID_OFFS + "\n"
                + "namelen=" + NAME_LEN + "\n";
    }

    /**
     * Formats a single partition vector line so the strain identifier lands at
     * {@link #ID_OFFS} and the binary bits land at {@link #VEC_OFFS}, matching
     * what {@code PartitionReader} expects.
     */
    public static String formatVectorLine(String strain, String bits) {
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

    /**
     * Builds partition file content grouping the given vectors by class. A
     * {@code Class N} header precedes each run of vectors sharing a class
     * index, mirroring the on-disk layout read by {@code PartitionReader}.
     */
    public static String partition(List<Integer> classes, List<String> strains,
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

    /** Partition 1 content: strains 0-1 in class 1, strains 2-3 in class 2. */
    public static String partition1() {
        return partition(P1_CLASSES, STRAINS, BITS);
    }

    /**
     * Partition 2 content with the swapped assignment (strains 0 and 2 in class
     * 1, strains 1 and 3 in class 2) used to produce a non-trivial matrix. The
     * vectors are grouped by target class so the file carries exactly two
     * {@code Class} headers rather than one per row.
     */
    public static String partition2Swapped() {
        return partition(List.of(1, 1, 2, 2),
                List.of("strain0", "strain2", "strain1", "strain3"),
                List.of("10101010", "11001100", "01010101", "00110011"));
    }

    /** Partition 2 content identical to partition 1 (perfect diagonal). */
    public static String partition2Same() {
        return partition(P1_CLASSES, STRAINS, BITS);
    }

    /**
     * A one-class partition (no length mismatch) so Run stays enabled for the
     * browserless parse-error notification test, which expects a successful
     * run. Carries a {@code Class} header and therefore parses cleanly.
     */
    public static String singleVectorPartition() {
        return "Class 1\n"
                + formatVectorLine("strain0", "10101010") + "\n";
    }

    /**
     * A one-vector partition with no {@code Class} header, so
     * {@code buildPartition} throws {@code "No classes in partition content"}
     * and the view model records a parse error. Used by unit tests that expect
     * partition 2 to fail parsing.
     */
    public static String singleVectorNoHeader() {
        return formatVectorLine("strain0", "10101010") + "\n";
    }
}

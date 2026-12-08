/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.identify;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.jspecify.annotations.NullMarked;

/**
 * Shared fixtures for the Identify display tests. Provides a fixed 8-bit
 * header/data pair and single-set, multi-set and length-mismatch centroid log
 * content, so unit tests, browserless tests and Playwright ITs all parse
 * against identical data.
 */
@NullMarked
public final class IdentifyData {

    /** Offset to the start of the binary portion of a data line. */
    public static final int VEC_OFFS = 23;
    /** Number of bits stored in each vector. */
    public static final int VECLEN = 8;
    /** Offset to the start of the strain identifier within a data line. */
    public static final int ID_OFFS = 15;
    /** Length of the leading class-name field parsed from a data line. */
    public static final int NAME_LEN = 9;

    /** Four shared strains used by every fixture. */
    public static final List<String> STRAINS = List.of("strain0", "strain1",
            "strain2", "strain3");

    /**
     * The eight-bit vectors carried by every fixture. Strains 0 and 2 share a
     * pattern matching the first centroid; strains 1 and 3 match the second.
     */
    public static final List<String> BITS = List.of("10101010", "01010101",
            "10101010", "01010101");

    /**
     * Encodes text to UTF-8 bytes for buffering into the upload memory buffer.
     */
    public static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private IdentifyData() {
        // Utility class — prevent instantiation.
    }

    /**
     * The shared header text parsed by {@code FormatParser}: key=value pairs
     * for the vector offsets and length used to read the data file.
     */
    public static String header() {
        return "vecoffs=" + VEC_OFFS + "\n"
                + "veclen=" + VECLEN + "\n"
                + "idoffs=" + ID_OFFS + "\n"
                + "namelen=" + NAME_LEN + "\n";
    }

    /**
     * Formats a single data vector line so the strain identifier lands at
     * {@link #ID_OFFS} and the binary bits land at {@link #VEC_OFFS}, matching
     * what {@code UploadedDataLoader} expects.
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

    /** Data file content carrying the four fixture vectors. */
    public static String data() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < STRAINS.size(); i++) {
            sb.append(formatVectorLine(STRAINS.get(i), BITS.get(i)))
                    .append('\n');
        }
        return sb.toString();
    }

    /**
     * A single-set (k = 2) centroid log: the first centroid favours the
     * 10101010 pattern, the second the 01010101 pattern, so every fixture
     * vector has an unambiguous nearest centroid under all three metrics.
     */
    public static String centroids() {
        return record(2, List.of(ALTERNATING_HIGH, ALTERNATING_LOW));
    }

    /**
     * A multi-set centroid log holding a k = 2 set (the same as
     * {@link #centroids()}) followed by a k = 3 set that adds a flat 0.5
     * centroid, so the multi-set {@code k} selector has two valid choices.
     */
    public static String multiCentroids() {
        String first = record(2, List.of(ALTERNATING_HIGH, ALTERNATING_LOW));
        String second = record(3,
                List.of(ALTERNATING_HIGH, ALTERNATING_LOW, FLAT));
        return first + "\n" + second;
    }

    /**
     * A centroid log whose records declare a vector length (5) that differs
     * from the header's declared length (8), so Run must disable with a
     * length-mismatch reason.
     */
    public static String mismatchCentroids() {
        return "2\n"
                + "5\n"
                + "0.90000 0.10000 0.90000 0.10000 0.90000\n"
                + "0.10000 0.90000 0.10000 0.90000 0.10000\n";
    }

    /** Centroid row favouring the 1-high bit positions of 10101010. */
    private static final String ALTERNATING_HIGH = "0.90000 0.10000 0.90000 "
            + "0.10000 0.90000 0.10000 0.90000 0.10000";

    /** Centroid row favouring the 1-high bit positions of 01010101. */
    private static final String ALTERNATING_LOW = "0.10000 0.90000 0.10000 "
            + "0.90000 0.10000 0.90000 0.10000 0.90000";

    /** Centroid row with flat 0.5 probabilities (matches nothing). */
    private static final String FLAT = "0.50000 0.50000 0.50000 0.50000 "
            + "0.50000 0.50000 0.50000 0.50000";

    /**
     * Builds one centroid record: a cluster-count line, a vector-length line,
     * then one line per centroid.
     */
    private static String record(int k, List<String> centroidRows) {
        StringBuilder sb = new StringBuilder();
        sb.append(k).append('\n');
        sb.append(VECLEN).append('\n');
        for (String row : centroidRows) {
            sb.append(row).append('\n');
        }
        return sb.toString();
    }
}
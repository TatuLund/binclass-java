/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.function;

import java.util.Arrays;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.binclass.algorithms.dist.DistanceCalculator;

/**
 * The distance metrics offered by the Function Plot display, mirroring the
 * CLI's numeric {@code -f} flag (codes 1–5). Each entry carries its wire code
 * and a friendly label; the view builds the config by calling {@link #code()},
 * so no translation layer change is needed. {@link #CODELENGTH_L1_HYBRID} is
 * the default, matching C's global {@code eDist distance_type = DT_L1_CL}.
 */
@NullMarked
public enum FunctionDistanceType {

    /** Hamming distance ({@code DT_HAM}, code 1). */
    HAMMING(1, "Hamming (1)"),

    /** L1 / Manhattan distance ({@code DT_L1}, code 2). */
    L1(2, "L1 / Manhattan (2)"),

    /** L2 / squared Euclidean distance ({@code DT_L2}, code 3). */
    L2(3, "L2 / Euclidean (3)"),

    /** Codelength distance ({@code DT_CL_START}, code 4). */
    CODELENGTH(4, "Codelength (4)"),

    /** Codelength L1 hybrid ({@code DT_L1_CL}, code 5) — the CLI default. */
    CODELENGTH_L1_HYBRID(5, "Codelength L1 hybrid (5)");

    /** Distance type code for {@link #HAMMING}. */
    public static final int CODE_HAMMING = DistanceCalculator.DISTANCE_HAM;

    private final int code;
    private final String label;

    FunctionDistanceType(int code, String label) {
        this.code = code;
        this.label = label;
    }

    /**
     * Returns the numeric distance-type code forwarded to
     * {@code InfoFunctions.calculateFunctionValues}.
     */
    public int code() {
        return code;
    }

    /**
     * Returns the human-readable label shown for this metric in the select.
     */
    @Override
    public String toString() {
        return label;
    }

    /**
     * Resolves a distance type from its numeric code.
     *
     * @param code
     *            the wire code (1–5)
     * @return the matching distance type
     * @throws IllegalArgumentException
     *             when no entry carries the given code
     */
    public static FunctionDistanceType fromCode(int code) {
        return Objects.requireNonNull(
                Arrays.stream(values())
                        .filter(candidate -> candidate.code == code)
                        .findFirst()
                        .orElse(null),
                () -> "Unknown distance type code: " + code);
    }
}
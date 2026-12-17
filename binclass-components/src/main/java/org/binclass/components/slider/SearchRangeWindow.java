/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.components.slider;

import org.jspecify.annotations.NullMarked;

/**
 * Pure math for the zoomable k-range slider's visible window.
 * <p>
 * The slider's axis spans {@code [1, datasetMax]} where {@code datasetMax} is
 * the count of distinct vectors in the loaded set (values above it never change
 * the achievable partition). Showing that whole axis makes fine selection hard,
 * so the initial window only covers a heuristic default upper bound and the
 * user can widen or tighten it with zoom buttons. All calculations here are
 * static and side-effect-free so they can be unit-tested without any UI.
 * </p>
 */
@NullMarked
public final class SearchRangeWindow {

    /** Smallest window span {@link #zoomIn} may collapse the axis to. */
    public static final int MIN_ZOOM_SPAN = 10;

    /**
     * Default upper bound is datasetMax divided by this factor (4000 &rarr;
     * 200).
     */
    private static final int DEFAULT_UPPER_DIVISOR = 20;

    /**
     * Small datasets still get at least this many cluster counts on the axis.
     */
    private static final int DEFAULT_UPPER_FLOOR = 16;

    /**
     * Datasets larger than this never show more than this many k values by
     * default.
     */
    private static final int DEFAULT_UPPER_CEILING = 2000;

    private SearchRangeWindow() {
        // Utility class, do not instantiate.
    }

    /**
     * An inclusive axis window {@code [min, max]} over positive integers. The
     * span is defined as {@code max - min}; a full axis over a dataset of
     * {@code maxK} distinct patterns has span {@code maxK - 1}.
     *
     * @param min
     *            the left edge (at least 1)
     * @param max
     *            the right edge (at least {@code min})
     */
    public record Window(int min, int max) {

        public Window {
            if (min < 1) {
                throw new IllegalArgumentException(
                        "Window min must be at least 1 but was " + min);
            }
            if (max < min) {
                throw new IllegalArgumentException(
                        "Window max (" + max + ") is below its min (" + min
                                + ")");
            }
        }

        /** Returns the span {@code max - min} of this window. */
        public long span() {
            return (long) max - (long) min;
        }
    }

    /**
     * Computes the default visible upper limit for a dataset: roughly one
     * twentieth of the absolute maximum with a floor and ceiling applied, so a
     * 4000-pattern dataset defaults to 1..200 while tiny datasets keep their
     * full range.
     *
     * @param datasetMax
     *            the largest meaningful k (distinct-vector count), clamped to
     *            at least 1 internally
     * @return the default axis upper bound, never above {@code datasetMax} and
     *         never below 1
     */
    public static int defaultUpper(int datasetMax) {
        int limit = Math.max(1, datasetMax);
        long upper = limit / DEFAULT_UPPER_DIVISOR;
        if (upper < DEFAULT_UPPER_FLOOR) {
            upper = DEFAULT_UPPER_FLOOR;
        }
        if (upper > DEFAULT_UPPER_CEILING) {
            upper = DEFAULT_UPPER_CEILING;
        }
        return (int) Math.min(upper, limit);
    }

    /**
     * Builds the default window {@code [1, defaultUpper(datasetMax)]}.
     *
     * @param datasetMax
     *            the largest meaningful k for the loaded dataset
     * @return a fresh default window
     */
    public static Window reset(int datasetMax) {
        return new Window(1, Math.max(2, defaultUpper(datasetMax)));
    }

    /**
     * Widens the visible axis: doubles the span (capped at the full dataset
     * range) and re-centres it on the current selection.
     *
     * @param current
     *            the window being zoomed
     * @param selStart
     *            the committed selection's start, used as the zoom centre;
     *            ignored when outside {@code [1, datasetMax]}
     * @param selStop
     *            the committed selection's end (inclusive)
     * @param datasetMax
     *            the largest meaningful k for the loaded dataset
     * @return the new window; equals {@code current} when the axis is already
     *         full
     */
    public static Window zoomOut(Window current, int selStart, int selStop,
            int datasetMax) {
        return rescaleAround(current, selStart, selStop, datasetMax,
                span -> Math.max(span * 2L, MIN_ZOOM_SPAN));
    }

    /**
     * Narrows the visible axis: halves the span but never below
     * {@link #MIN_ZOOM_SPAN} and never below one and a half times the current
     * selection width, then re-centres on the selection.
     *
     * @param current
     *            the window being zoomed
     * @param selStart
     *            the committed selection's start, used as the zoom centre
     * @param selStop
     *            the committed selection's end (inclusive)
     * @param datasetMax
     *            the largest meaningful k for the loaded dataset
     * @return the new window; equals {@code current} when it is already at the
     *         smallest allowed span
     */
    public static Window zoomIn(Window current, int selStart, int selStop,
            int datasetMax) {
        long selectionWidth = Math.max(1L,
                (long) selStop - (long) selStart + 1L);
        long floorSpan = Math.max(MIN_ZOOM_SPAN,
                selectionWidth * 3 / 2);
        return rescaleAround(current, selStart, selStop, datasetMax,
                span -> Math.max(span / 2, floorSpan));
    }

    /**
     * Applies a span transformation to {@code current}, re-centring the result
     * on the selection when it is valid and shifting as little as possible when
     * that would push the window outside {@code [1, datasetMax]}.
     *
     * @param targetSpanRule
     *            maps the current span to the desired one; must be monotonic
     * @return the clamped new window
     */
    private static Window rescaleAround(Window current, int selStart,
            int selStop, int datasetMax,
            java.util.function.LongUnaryOperator targetSpanRule) {
        long limit = Math.max(1L, (long) datasetMax);
        long maxSpan = Math.max(0L, limit - 1L);
        long targetSpan = clamp(targetSpanRule.applyAsLong(current.span()),
                1L, maxSpan > 0 ? maxSpan : 1L);
        long centre = selectionIsValid(selStart, selStop, limit)
                ? ((long) selStart + (long) selStop) / 2
                : ((long) current.min() + (long) current.max()) / 2;
        long newMin = clamp(centre - targetSpan / 2, 1L, Math.max(1L, limit
                - targetSpan));
        return new Window((int) newMin, (int) newMin + (int) targetSpan);
    }

    /** Checks that a selection lies on the dataset axis and is ordered. */
    private static boolean selectionIsValid(int selStart, int selStop,
            long limit) {
        return selStart >= 1 && selStop >= selStart && selStop <= limit;
    }

    /** Clamps {@code value} into the inclusive range {@code [lo, hi]}. */
    private static long clamp(long value, long lo, long hi) {
        return Math.max(lo, Math.min(value, hi));
    }
}
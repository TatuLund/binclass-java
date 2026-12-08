/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.events;

/**
 * Posted while the Function Plot display scores centroid records, once per
 * scored record so the view can advance a determinate progress bar and update
 * its status text.
 *
 * @param display
 *            the display key that owns the run (for example {@code "function"})
 * @param scored
 *            the number of centroid records scored so far
 * @param total
 *            the total number of centroid records to score
 */
public record FunctionProgress(String display, int scored, int total)
        implements
            AbstractEvent {
}
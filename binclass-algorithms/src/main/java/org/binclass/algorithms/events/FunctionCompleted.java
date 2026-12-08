/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.events;

import org.jspecify.annotations.NullMarked;
import org.binclass.algorithms.info.InfoFunctions.FunctionResult;

/**
 * Posted when the Function Plot display finishes computing the SC/entropy
 * functions; carries the structured curve so the view can populate its graphs
 * and table.
 *
 * @param display
 *            the display key that owns the run (for example {@code "function"})
 * @param result
 *            the computed FUNCTION curve rows; never {@code null}
 */
@NullMarked
public record FunctionCompleted(String display, FunctionResult result)
        implements
            AbstractEvent {
}
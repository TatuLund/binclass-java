/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.events;

/**
 * Posted when computing the Function Plot functions fails, so the view can
 * surface the failure instead of leaving the run indicator spinning.
 *
 * @param display
 *            the display key that owns the run (for example {@code "function"})
 * @param message
 *            a human-readable description of the failure
 */
public record FunctionError(String display, String message)
        implements
            AbstractEvent {
}
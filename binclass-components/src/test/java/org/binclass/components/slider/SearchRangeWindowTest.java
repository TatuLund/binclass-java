/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.components.slider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.binclass.components.slider.SearchRangeWindow.Window;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the zoom-window math of {@link SearchRangeWindow}: the
 * heuristic default upper bound, and the clamp/centre behaviour of the two zoom
 * steps around a selection.
 */
class SearchRangeWindowTest {

    @Test
    void defaultUpperShrinksLargeDatasetsToAVentieth() {
        // The motivating case: 4000 distinct patterns must default to 1..200.
        assertEquals(200, SearchRangeWindow.defaultUpper(4000));
        assertEquals(50, SearchRangeWindow.defaultUpper(1000));
    }

    @Test
    void defaultUpperFloorsTinyDatasetsToSixteen() {
        assertEquals(16, SearchRangeWindow.defaultUpper(300));
        // Very small datasets never grow past their own limit.
        assertEquals(5, SearchRangeWindow.defaultUpper(5));
        assertEquals(1, SearchRangeWindow.defaultUpper(1));
    }

    @Test
    void defaultUpperCapsHugeDatasetsAtTwoThousand() {
        assertEquals(2000, SearchRangeWindow.defaultUpper(1_000_000));
    }

    @Test
    void resetReturnsDefaultWindowWithMinimumSpan() {
        Window window = SearchRangeWindow.reset(4000);
        assertEquals(new Window(1, 200), window);
        // Even a degenerate dataset yields an ordered window.
        assertEquals(1, SearchRangeWindow.reset(1).min());
    }

    @Test
    void zoomOutDoublesTheSpanAroundTheSelectionCentre() {
        Window current = new Window(20, 36); // span 16
        Window zoomed = SearchRangeWindow.zoomOut(current, 27, 29, 4000);
        // Span doubles to 32 and re-centres on the selection midpoint 28.
        assertEquals(new Window(12, 44), zoomed);
    }

    @Test
    void zoomOutStopsAtTheFullDatasetAxis() {
        Window full = new Window(1, 100);
        assertEquals(full, SearchRangeWindow.zoomOut(full, 50, 60, 100));
    }

    @Test
    void zoomOutClampsAgainstTheLeftEdge() {
        // Centre 4 cannot fit a span of 38 below 1: the window slides right.
        Window current = new Window(1, 20); // span 19 -> 38
        Window zoomed = SearchRangeWindow.zoomOut(current, 3, 5, 100);
        assertEquals(new Window(1, 39), zoomed);
    }

    @Test
    void zoomOutFallsBackToTheWindowCentreForInvalidSelections() {
        // Selection above the dataset limit is ignored; the window (centre 25,
        // span 31) doubles to span 62 around 25 and clamps its min to 1.
        Window current = new Window(10, 41);
        Window zoomed = SearchRangeWindow.zoomOut(current, 500, 600, 100);
        assertEquals(new Window(1, 63), zoomed);
    }

    @Test
    void zoomInHalvesTheSpanTowardTheSelection() {
        Window current = new Window(1, 201); // span 200 -> 100
        Window zoomed = SearchRangeWindow.zoomIn(current, 90, 110, 4000);
        // Re-centres on the selection midpoint 100: [50, 150].
        assertEquals(new Window(50, 150), zoomed);
    }

    @Test
    void zoomInNeverNarrowsBelowTheSelectionFloor() {
        // Selection width 21 forces a floor span of 31 (1.5x) even though the
        // current window is already smaller; the widened window re-centres on
        // the selection midpoint 100.
        Window current = new Window(50, 55); // span 5
        Window zoomed = SearchRangeWindow.zoomIn(current, 90, 110, 4000);
        assertEquals(new Window(85, 116), zoomed);
        assertEquals(31, zoomed.span());
    }

    @Test
    void windowRejectsInvalidBounds() {
        assertThrows(IllegalArgumentException.class, () -> new Window(0, 5));
        assertThrows(IllegalArgumentException.class, () -> new Window(5, 4));
    }
}
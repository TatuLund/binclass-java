/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.components.slider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.slider.IntegerRangeSlider;
import com.vaadin.flow.component.slider.IntegerRangeSliderValue;
import com.vaadin.flow.signals.local.ValueSignal;
import org.junit.jupiter.api.Test;

/**
 * Behaviour tests for {@link ZoomingRangeSlider}: the drop-in value contract,
 * the heuristic default window applied when a dataset bound arrives through
 * {@code bindMax}, clamping of committed selections into the visible window and
 * the zoom buttons' window arithmetic. All assertions go through the public
 * component API (or the nested inner slider) so they double as usage examples.
 */
class ZoomingRangeSliderTest {

    private static Stream<Component> subtree(Component root) {
        return Stream.concat(Stream.of(root),
                root.getChildren().flatMap(ZoomingRangeSliderTest::subtree));
    }

    private static IntegerRangeSlider sliderOf(ZoomingRangeSlider field) {
        return subtree(field).filter(IntegerRangeSlider.class::isInstance)
                .map(IntegerRangeSlider.class::cast).findFirst()
                .orElseThrow();
    }

    private static <T extends Component> T byId(ZoomingRangeSlider field,
            String id, Class<T> type) {
        return subtree(field).filter(type::isInstance)
                .map(type::cast)
                .filter(component -> id.equals(component.getId().orElse(null)))
                .findFirst().orElseThrow();
    }

    @Test
    void startsWithDefaultAxisAndThreeIconButtons() {
        ZoomingRangeSlider field = new ZoomingRangeSlider();
        assertEquals(new IntegerRangeSliderValue(1, 256), field.getValue());
        // The three icon-only controls exist with stable ids.
        for (String id : List.of("k-range-zoom-out", "k-range-zoom-in",
                "k-range-reset")) {
            assertTrue(subtree(field).anyMatch(component -> id
                    .equals(component.getId().orElse(null))),
                    "missing button with id " + id);
        }
    }

    @Test
    void bindMaxSwitchesToTheHeuristicDefaultWindowAndClamps() {
        // Component-scoped signal effects are only live while the owner is
        // attached to a UI, so this exercises the synchronous initial run of
        // the binding; reactive re-runs after signal changes are covered by
        // the views' browserless tests.
        ZoomingRangeSlider field = new ZoomingRangeSlider();
        ValueSignal<Integer> maxK = new ValueSignal<>(4000);
        field.bindMax(maxK);
        IntegerRangeSlider inner = sliderOf(field);
        assertEquals(200, inner.getMax());
        assertEquals(1, inner.getMin());

        // The pre-upload default for 256 patterns divides to 12, floored to 16.
        ZoomingRangeSlider small = new ZoomingRangeSlider();
        ValueSignal<Integer> preload = new ValueSignal<>(256);
        small.bindMax(preload);
        assertEquals(16, sliderOf(small).getMax());

        // The initial binding clamps a stale oversized selection into the
        // smaller window.
        small.setValue(new IntegerRangeSliderValue(10, 300));
        IntegerRangeSliderValue clamped = small.getValue();
        assertEquals(10, clamped.start());
        assertEquals(16, clamped.end());
    }

    @Test
    void committedSelectionsAreClampedIntoTheVisibleWindow() {
        ZoomingRangeSlider field = new ZoomingRangeSlider();
        ValueSignal<Integer> maxK = new ValueSignal<>(4000);
        field.bindMax(maxK); // window is now 1..200

        field.setValue(new IntegerRangeSliderValue(30, 500));
        IntegerRangeSliderValue shown = field.getValue();
        assertEquals(30, shown.start());
        assertEquals(200, shown.end(),
                "selection end beyond the window must clamp to its max");
    }

    @Test
    void zoomButtonsResizeTheWindowAroundTheSelection() {
        ZoomingRangeSlider field = new ZoomingRangeSlider();
        ValueSignal<Integer> maxK = new ValueSignal<>(1000);
        field.bindMax(maxK); // default window 1..50 for 1000 patterns
        IntegerRangeSlider inner = sliderOf(field);

        com.vaadin.flow.component.button.Button zoomOut = byId(field,
                "k-range-zoom-out",
                com.vaadin.flow.component.button.Button.class);
        zoomOut.click();
        assertTrue(inner.getMax() > 50, "zoom-out must widen the visible axis");

        // Repeated zoom-out saturates at the full dataset axis and disables.
        for (int i = 0; i < 10 && inner.getMax() < 1000; i++) {
            zoomOut.click();
        }
        assertEquals(1000, inner.getMax());
        assertFalse(zoomOut.isEnabled());

        com.vaadin.flow.component.button.Button zoomIn = byId(field,
                "k-range-zoom-in",
                com.vaadin.flow.component.button.Button.class);
        assertTrue(zoomIn.isEnabled());
        int before = inner.getMax();
        zoomIn.click();
        assertTrue(inner.getMax() < before, "zoom-in must narrow the axis");
    }

    @Test
    void resetRestoresTheDefaultWindow() {
        ZoomingRangeSlider field = new ZoomingRangeSlider();
        ValueSignal<Integer> maxK = new ValueSignal<>(4000);
        field.bindMax(maxK);
        IntegerRangeSlider inner = sliderOf(field);

        com.vaadin.flow.component.button.Button zoomOut = byId(field,
                "k-range-zoom-out",
                com.vaadin.flow.component.button.Button.class);
        zoomOut.click();
        assertTrue(inner.getMax() > 200);

        com.vaadin.flow.component.button.Button reset = byId(field,
                "k-range-reset",
                com.vaadin.flow.component.button.Button.class);
        reset.click();
        assertEquals(200, inner.getMax());
    }

    @Test
    void innerSliderDrivesTheFieldValue() {
        ZoomingRangeSlider field = new ZoomingRangeSlider();
        ValueSignal<Integer> maxK = new ValueSignal<>(4000);
        field.bindMax(maxK);
        IntegerRangeSlider inner = sliderOf(field);

        List<Integer> seenStarts = new java.util.ArrayList<>();
        field.addValueChangeListener(event -> {
            if (event.getValue() != null) {
                seenStarts.add(event.getValue().start());
            }
        });
        inner.setValue(new IntegerRangeSliderValue(10, 40));
        assertTrue(seenStarts.contains(10),
                "inner slider changes must reach outer listeners");
    }
}
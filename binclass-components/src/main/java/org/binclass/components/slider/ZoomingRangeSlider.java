/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.components.slider;

import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.button.ButtonVariant;
import com.vaadin.flow.component.customfield.CustomField;
import com.vaadin.flow.component.icon.VaadinIcon;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.component.slider.IntegerRangeSlider;
import com.vaadin.flow.component.slider.IntegerRangeSliderValue;
import com.vaadin.flow.dom.SignalBinding;
import com.vaadin.flow.signals.Signal;
import org.binclass.components.slider.SearchRangeWindow.Window;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * A range slider for cluster-count search bounds with zoom buttons.
 * <p>
 * Drop-in replacement for {@link IntegerRangeSlider} that wraps a plain slider
 * in a {@link CustomField} sharing the same value type, so views only swap the
 * field class instead of rewiring field plumbing. The visible axis starts at a
 * heuristic default window ({@link SearchRangeWindow#defaultUpper}) covering
 * roughly one twentieth of the dataset's maximum k; three icon-only buttons —
 * zoom-out (widen 2x), zoom-in (narrow 2x) and reset — let the user move the
 * axis around the current selection instead of forcing them to drag a knob
 * across thousands of ticks.
 * </p>
 * <p>
 * {@link #bindMax(Signal)} treats its signal as the absolute upper bound (the
 * count of distinct vectors after a data load), resets the visible window to
 * the default for that limit whenever the value changes, and clamps every
 * committed selection into the visible window so the control always shows what
 * will actually be searched.
 * </p>
 */
@NullMarked
public class ZoomingRangeSlider extends CustomField<IntegerRangeSliderValue> {

    /**
     * Axis upper bound used until the first {@link #bindMax(Signal)} call, kept
     * aligned with the views' pre-upload PRELOAD constant semantics.
     */
    public static final int INITIAL_MAX = 256;

    private final IntegerRangeSlider slider = new IntegerRangeSlider(1,
            INITIAL_MAX);
    private final Button zoomOutButton = createIconButton(
            VaadinIcon.EXPAND, "k-range-zoom-out",
            "Zoom out the k-range: double the visible range around the current selection.");
    private final Button zoomInButton = createIconButton(
            VaadinIcon.COMPRESS, "k-range-zoom-in",
            "Zoom in the k-range: halve the visible range around the current selection.");
    private final Button resetButton = createIconButton(
            VaadinIcon.HOME, "k-range-reset",
            "Reset the k-range to its default window.");

    /**
     * The largest meaningful k for the loaded dataset (distinct-vector count);
     * refreshed through {@link #bindMax(Signal)}.
     */
    private int limit = INITIAL_MAX;

    /**
     * True while this component writes the inner slider on purpose, so the
     * forwarding listener can skip {@link #updateValue()} and break the echo
     * cycle (inner change &rarr; updateValue &rarr; setPresentationValue &rarr;
     * inner change &hellip;).
     */
    private boolean applyingPresentation;

    /** Builds the composite with a full default-size axis. */
    public ZoomingRangeSlider() {
        super(new IntegerRangeSliderValue(1, INITIAL_MAX));
        HorizontalLayout bar = new HorizontalLayout(slider, zoomOutButton,
                zoomInButton, resetButton);
        bar.setWidthFull();
        bar.expand(slider);
        add(bar);
        // Any inner change (user drag or a programmatic write) must refresh the
        // custom field's own value so external listeners see it; disabled-state
        // bookkeeping always runs.
        slider.addValueChangeListener(event -> {
            if (!applyingPresentation) {
                updateValue();
            }
            updateDisabledStates();
        });
        zoomOutButton.addClickListener(event -> applyWindow(SearchRangeWindow
                .zoomOut(currentWindow(), selectionStart(), selectionEnd(),
                        limit)));
        zoomInButton.addClickListener(event -> applyWindow(SearchRangeWindow
                .zoomIn(currentWindow(), selectionStart(), selectionEnd(),
                        limit)));
        resetButton.addClickListener(
                event -> applyWindow(SearchRangeWindow.reset(limit)));
        updateDisabledStates();
    }

    @Override
    protected IntegerRangeSliderValue generateModelValue() {
        return slider.getValue();
    }

    /**
     * Applies an externally set selection, clamped into the visible window so
     * the control can never show a value outside its axis; a clamped result is
     * pushed back through {@link #updateValue()} to keep listeners consistent.
     */
    @Override
    protected void setPresentationValue(
            @Nullable IntegerRangeSliderValue newPresentationValue) {
        if (newPresentationValue == null) {
            return;
        }
        int start = newPresentationValue.start() == null ? 1
                : Math.max(1, newPresentationValue.start());
        int end = newPresentationValue.end() == null ? start
                : Math.max(start, newPresentationValue.end());
        boolean clamped = writeWindow(currentWindow(), start, end);
        if (clamped) {
            // Keep the model in sync with what the control now displays.
            propagateClamp();
        }
    }

    /** Returns the current selection start, never below the window's min. */
    private int selectionStart() {
        IntegerRangeSliderValue value = slider == null ? null
                : slider.getValue();
        if (value == null || value.start() == null) {
            return getSliderMin();
        }
        return Math.max(getSliderMin(), value.start());
    }

    /** Returns the current selection end, never below the start. */
    private int selectionEnd() {
        IntegerRangeSliderValue value = slider == null ? null
                : slider.getValue();
        if (value == null || value.end() == null) {
            return getSliderMax();
        }
        return Math.max(selectionStart(), value.end());
    }

    private int getSliderMin() {
        // The inner slider is null only while the super constructor replays a
        // default value through setPresentationValue before field init.
        return slider == null || slider.getMin() == null ? 1 : slider.getMin();
    }

    private int getSliderMax() {
        return slider == null || slider.getMax() == null ? Math.max(2, limit)
                : slider.getMax();
    }

    /** Reads the current visible window from the inner slider. */
    private Window currentWindow() {
        int min = Math.max(1, getSliderMin());
        return new Window(min, Math.max(min, getSliderMax()));
    }

    /**
     * Applies a window computed by {@link SearchRangeWindow}, moving the
     * current selection into it. Deliberately silent: views repaint their
     * slider from their own signals immediately after the dataset bound
     * changes, so echoing every adjustment as a new value-change event would
     * only add effect round-trips (and risk Flow's infinite-effect detector
     * during data loads).
     */
    private void applyWindow(Window window) {
        writeWindow(window, selectionStart(), selectionEnd());
    }

    /**
     * Writes the given window onto the inner slider and moves a selection into
     * it.
     *
     * @param window
     *            the new visible bounds
     * @param start
     *            the desired selection start (raw, pre-clamp)
     * @param end
     *            the desired selection end (raw, pre-clamp)
     * @return {@code true} when the selection had to be clamped into the window
     */
    private boolean writeWindow(Window window, int start, int end) {
        // No-op until the inner slider exists (super-constructor ordering);
        // the default value already lives in the model from super().
        if (slider == null) {
            return false;
        }
        slider.setMin(window.min());
        slider.setMax(window.max());
        int clampedStart = Math.max(window.min(),
                Math.min(Math.max(start, window.min()), window.max()));
        int clampedEnd = Math.max(clampedStart, Math.min(end, window.max()));
        boolean clamped = clampedStart != start || clampedEnd != end;
        applyingPresentation = true;
        try {
            slider.setValue(new IntegerRangeSliderValue(clampedStart,
                    clampedEnd));
        } finally {
            applyingPresentation = false;
        }
        // A same-value write fires no listener event, so refresh button states
        // explicitly for saturation cases (already at the full axis).
        updateDisabledStates();
        return clamped;
    }

    /**
     * Pushes the (possibly clamped) inner value to the custom field's model.
     */
    private void propagateClamp() {
        applyingPresentation = true;
        try {
            updateValue();
        } finally {
            applyingPresentation = false;
        }
    }

    /** Enables/disables each zoom button based on what its step could do. */
    private void updateDisabledStates() {
        Window window = currentWindow();
        zoomOutButton.setEnabled(window.max() < limit);
        // Zoom-in floors at MIN_ZOOM_SPAN or one and a half times the
        // selection width, whichever is larger.
        long selectionSpan = Math.max(1L,
                (long) selectionEnd() - (long) selectionStart() + 1L);
        long floorSpan = Math.max(SearchRangeWindow.MIN_ZOOM_SPAN,
                selectionSpan * 3 / 2);
        zoomInButton.setEnabled(window.span() > floorSpan);
        resetButton.setEnabled(!window.equals(
                SearchRangeWindow.reset(limit)));
    }

    /**
     * Binds this slider's dataset upper bound to a signal the same way
     * {@code IntegerRangeSlider.bindMax} does, so existing view code stays
     * unchanged. Every change of the bound — typically a new file upload
     * raising it to the distinct-vector count — also resets the visible window
     * to {@link SearchRangeWindow#reset}'s heuristic default for that limit and
     * clamps the committed selection into it.
     *
     * @param signal
     *            the absolute upper bound signal; values are read reactively
     * @return a binding object kept for API compatibility (its callbacks are
     *         already owned by this component's scope)
     */
    public SignalBinding<Integer> bindMax(Signal<Integer> signal) {
        Signal.effect(this, () -> {
            Integer bound = signal.get();
            limit = Math.max(1, bound == null ? INITIAL_MAX : bound);
            applyWindow(SearchRangeWindow.reset(limit));
        });
        return new SignalBinding<>();
    }

    /** Creates one tooltip-carrying, icon-only action button. */
    private static Button createIconButton(VaadinIcon icon, String id,
            String description) {
        Button button = new Button(icon.create());
        button.setId(id);
        button.addThemeVariants(ButtonVariant.LUMO_TERTIARY_INLINE);
        button.getElement().setAttribute("aria-label", description);
        Tooltip.forComponent(button).setText(description);
        return button;
    }
}
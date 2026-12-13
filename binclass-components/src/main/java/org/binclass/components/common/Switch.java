/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.components.common;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.vaadin.flow.component.ClickEvent;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.dependency.StyleSheet;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.shared.Registration;
import org.jspecify.annotations.NullMarked;

/**
 * An on/off toggle switch: a pill-shaped button styled as a sliding toggle with
 * its label placed beside it. Vaadin ships no dedicated Switch component, so
 * this wraps a native {@link Button} that carries {@code role="switch"} plus
 * the {@code aria-checked} state and applies the slider appearance from
 * {@code switchtoggle.css}. Clicking anywhere on the control — the pill or its
 * label — flips the value; keyboard activation of the inner button works
 * through the same click path.
 * <p>
 * The API mirrors the small subset of Vaadin's value-holder contracts that
 * callers need: {@link #getValue()}, {@link #setValue(boolean)} and
 * {@link #addValueChangeListener(Consumer)}.
 */
@NullMarked
@StyleSheet("/switchtoggle.css")
public class Switch extends Div {

    /** CSS class applied to the pill element for styling and tests. */
    public static final String CLASS_NAME = "toggle-switch";

    /** The pill-shaped toggle button carrying the switch semantics. */
    private final Button toggle;

    /** Current on/off state; the single source of truth. */
    private boolean value;

    /** Change listeners notified whenever {@link #setValue} flips the state. */
    private final List<Consumer<Boolean>> changeListeners = new ArrayList<>();

    /**
     * Builds a switch with the given visible label. The label is rendered next
     * to the pill and doubles as its accessible name.
     *
     * @param labelText
     *            the human-readable label shown beside the toggle
     */
    public Switch(String labelText) {
        addClassName("switch-field");
        toggle = new Button();
        toggle.addClassName(CLASS_NAME);
        toggle.getElement().setAttribute("type", "button");
        toggle.getElement().setAttribute("role", "switch");
        toggle.getElement().setAttribute("aria-label", labelText);
        updatePresentation();
        // One listener on the container catches clicks on both the pill and
        // the label (clicks bubble), so a click can never flip twice, and
        // keyboard activation of the inner button flows through the same path.
        addClickListener(this::flip);
        add(toggle, new Span(labelText));
    }

    /** Returns the current on/off state. */
    public boolean getValue() {
        return value;
    }

    /**
     * Sets the switch state and notifies change listeners when it differs from
     * the current one.
     *
     * @param newValue
     *            the new on/off state
     */
    public void setValue(boolean newValue) {
        if (value == newValue) {
            return;
        }
        value = newValue;
        updatePresentation();
        for (Consumer<Boolean> listener : List.copyOf(changeListeners)) {
            listener.accept(value);
        }
    }

    /**
     * Registers a listener invoked with the new state whenever the switch is
     * flipped or its value set programmatically.
     *
     * @param listener
     *            the change listener to add
     * @return a registration removing the listener again
     */
    public Registration addValueChangeListener(Consumer<Boolean> listener) {
        changeListeners.add(listener);
        return () -> changeListeners.remove(listener);
    }

    private void flip(ClickEvent<?> event) {
        setValue(!value);
    }

    /** Reflects the current state onto the DOM for CSS and assistive tech. */
    private void updatePresentation() {
        if (value) {
            toggle.getElement().setAttribute("aria-checked", "true");
            toggle.getElement().setAttribute("checked", "true");
        } else {
            toggle.getElement().setAttribute("aria-checked", "false");
            toggle.getElement().removeAttribute("checked");
        }
    }
}
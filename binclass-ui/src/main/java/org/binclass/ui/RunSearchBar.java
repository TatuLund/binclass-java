/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui;

import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.button.ButtonVariant;
import com.vaadin.flow.component.icon.VaadinIcon;
import com.vaadin.flow.component.orderedlayout.FlexComponent.Alignment;
import com.vaadin.flow.component.orderedlayout.FlexComponent.JustifyContentMode;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;

import org.jspecify.annotations.NullMarked;

/**
 * Full-width action row shared by every display: the primary Run button with a
 * play icon pinned to the start slot and an optional New search button with a
 * recycle icon pinned to the end slot. It mirrors the placement pattern of
 * {@code HelpSupport.headerRow}, so the two buttons sit in exactly the same
 * position across all route views instead of drifting between the responsive
 * columns of each view's {@code FormLayout}.
 * <p>
 * The New search button starts disabled and is enabled as soon as Run has been
 * clicked; clicking New search disables it again, so the pair automatically
 * returns to its initial state after a view resets the form through New search.
 * </p>
 */
@NullMarked
public class RunSearchBar extends HorizontalLayout {

    private final Button runButton = new Button("Run",
            VaadinIcon.PLAY.create());
    private final Button newSearchButton = new Button("New search",
            VaadinIcon.RECYCLE.create());

    private RunSearchBar(boolean withNewSearch) {
        setWidthFull();
        setAlignItems(Alignment.CENTER);
        // BETWEEN puts every gap between items: Run stays at the start and
        // New search lands in the end slot, with no manual spacer.
        setJustifyContentMode(JustifyContentMode.BETWEEN);

        runButton.addThemeVariants(ButtonVariant.PRIMARY);
        add(runButton);

        if (withNewSearch) {
            // Disabled until a search has been started: New search is only
            // meaningful once there is a form state or result to discard.
            newSearchButton.setEnabled(false);
            add(newSearchButton);
            runButton.addClickListener(_ -> newSearchButton.setEnabled(true));
            newSearchButton.addClickListener(
                    _ -> newSearchButton.setEnabled(false));
        }
    }

    /**
     * Creates an action bar with both the Run and the New search buttons.
     *
     * @return a full-width action row with Run at the start and New search in
     *         the end slot
     */
    public static RunSearchBar withNewSearch() {
        return new RunSearchBar(true);
    }

    /**
     * Creates an action bar carrying only the Run button, for displays that
     * compute synchronously and have no meaningful "new search" reset.
     *
     * @return a full-width action row with only the Run button at the start
     */
    public static RunSearchBar runOnly() {
        return new RunSearchBar(false);
    }

    /**
     * Returns the primary Run button pinned to the start slot. Views keep
     * binding its enabled state to their view model and attach their own action
     * listener; this bar only owns the initial New search enablement cycle.
     *
     * @return the Run button of this bar
     */
    public Button getRunButton() {
        return runButton;
    }

    /**
     * Returns the New search button pinned to the end slot. Only part of this
     * layout when created via {@link #withNewSearch()}, in which case it is
     * initially disabled and toggles its own enabled state on Run and New
     * search clicks.
     *
     * @return the New search button of this bar
     */
    public Button getNewSearchButton() {
        return newSearchButton;
    }
}
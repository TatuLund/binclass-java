/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vaadin.flow.component.button.ButtonVariant;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link RunSearchBar}: the primary-variant styling of the Run
 * button, the icons carried by both buttons, and the New search enablement
 * cycle (disabled initially, enabled on a Run click, disabled again on a New
 * search click). The buttons fire their click listeners synchronously when
 * {@code click()} is invoked, so no UI or test-framework setup is needed.
 */
class RunSearchBarTest {

    @Test
    void withNewSearchRendersPrimaryRunAndDisabledNewSearch() {
        RunSearchBar bar = RunSearchBar.withNewSearch();

        var run = bar.getRunButton();
        assertEquals("Run", run.getText());
        assertTrue(run.getThemeNames().contains(ButtonVariant.PRIMARY
                .getVariantName()), "Run button uses the primary variant");
        assertNotNull(run.getIcon(), "Run button carries a play icon");

        var newSearch = bar.getNewSearchButton();
        assertEquals("New search", newSearch.getText());
        assertNotNull(newSearch.getIcon(),
                "New search button carries a recycle icon");
        assertFalse(newSearch.isEnabled(),
                "New search starts disabled until Run has been clicked");
        assertTrue(run.isEnabled(), "Run button is enabled by default");
    }

    @Test
    void runClickEnablesNewSearchAndNewSearchClickDisablesItAgain() {
        RunSearchBar bar = RunSearchBar.withNewSearch();
        var run = bar.getRunButton();
        var newSearch = bar.getNewSearchButton();

        run.click();
        assertTrue(newSearch.isEnabled(),
                "A Run click enables the New search button");

        newSearch.click();
        assertFalse(newSearch.isEnabled(),
                "Clicking New search disables it again after the reset");
    }

    @Test
    void runOnlyBarContainsNothingButTheRunButton() {
        RunSearchBar bar = RunSearchBar.runOnly();

        assertEquals(1, bar.getChildren().count(),
                "A run-only bar holds exactly the Run button");
        assertTrue(bar.getRunButton().isEnabled());
    }
}
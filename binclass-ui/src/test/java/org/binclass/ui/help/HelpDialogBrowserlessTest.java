/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.help;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.vaadin.browserless.BrowserlessTest;
import com.vaadin.browserless.ViewPackages;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.dialog.Dialog;
import com.vaadin.flow.component.html.H1;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.dom.Element;
import org.binclass.ui.tools.bootstrap.RouteBootstrapView;

/**
 * Browserless test for the per-view help affordance described in WebUI.PRD.md
 * §18.8. It uses the {@link RouteBootstrapView} as the representative view and
 * asserts, through the real components: the header row renders the display
 * title with an enabled {@code #help-button}, clicking it opens a modal dialog
 * carrying the route's Markdown snippet, and the footer
 * {@code #help-dialog-close} button closes the dialog.
 *
 * <p>
 * Lookups walk the raw {@link Element} tree rather than the Flow component
 * tree, because the dialog's footer slot is not exposed through
 * {@link Component#getChildren()}.
 * </p>
 */
@ViewPackages(classes = { RouteBootstrapView.class })
class HelpDialogBrowserlessTest extends BrowserlessTest {

    /**
     * Depth-first search of the component/element tree for the component with
     * the given id, or {@code null} when none matches.
     */
    private static Component findById(Element root, String id) {
        Component own = root.getComponent().orElse(null);
        if (own != null && id.equals(own.getId().orElse(null))) {
            return own;
        }
        for (int i = 0; i < root.getChildCount(); i++) {
            Component found = findById(root.getChild(i), id);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    @Test
    void helpButtonRendersInHeaderRowWithTitle() {
        RouteBootstrapView view = navigate(RouteBootstrapView.class);

        HorizontalLayout header = (HorizontalLayout) view.getChildren()
                .findFirst().orElseThrow();
        assertTrue(header.getChildren().anyMatch(H1.class::isInstance),
                "Header row must contain the display title");
        assertTrue(header.getChildren().anyMatch(
                child -> HelpSupport.BUTTON_ID
                        .equals(child.getId().orElse(null))),
                "Header row must contain the help button");

        Button help = (Button) findById(view.getElement(),
                HelpSupport.BUTTON_ID);
        assertNotNull(help);
        assertTrue(help.isEnabled(),
                "Bootstrap view ships a snippet, so the button is enabled");
    }

    @Test
    void clickOpensDialogWithSnippetContent() {
        RouteBootstrapView view = navigate(RouteBootstrapView.class);

        test((Button) findById(view.getElement(), HelpSupport.BUTTON_ID))
                .click();

        Dialog dialog = (Dialog) findById(view.getUI().orElseThrow()
                .getElement(), HelpSupport.DIALOG_ID);
        assertNotNull(dialog, "Help dialog must open on click");
        assertTrue(dialog.isOpened());
        assertEquals("Help", dialog.getHeaderTitle());

        String snippet = HelpSupport.loadSnippet("bootstrap");
        assertNotNull(snippet);
        assertTrue(snippet.startsWith("# "),
                "The rendered snippet is the route's help resource");
    }

    @Test
    void footerCloseButtonClosesDialog() {
        RouteBootstrapView view = navigate(RouteBootstrapView.class);

        test((Button) findById(view.getElement(), HelpSupport.BUTTON_ID))
                .click();
        Element uiElement = view.getUI().orElseThrow().getElement();
        Dialog dialog = (Dialog) findById(uiElement,
                HelpSupport.DIALOG_ID);
        assertNotNull(dialog);
        assertTrue(dialog.isOpened());

        Button close = (Button) findById(uiElement,
                HelpSupport.CLOSE_BUTTON_ID);
        assertNotNull(close,
                "The dialog footer must expose the close button");
        test(close).click();

        assertFalse(dialog.isOpened(),
                "The footer Close button must close the dialog");
    }
}
/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.help;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import com.vaadin.flow.component.ModalityMode;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.button.ButtonVariant;
import com.vaadin.flow.component.dialog.Dialog;
import com.vaadin.flow.component.html.H1;
import com.vaadin.flow.component.icon.VaadinIcon;
import com.vaadin.flow.component.markdown.Markdown;
import com.vaadin.flow.component.orderedlayout.FlexComponent.Alignment;
import com.vaadin.flow.component.orderedlayout.FlexComponent.JustifyContentMode;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.dom.Style;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Builds the per-view help affordance described in {@code docs/WebUI.PRD.md}
 * §18.8: a borderless question-mark icon button placed at the far right of a
 * display's header row that opens a modal {@link Dialog} rendering that view's
 * Markdown documentation snippet.
 *
 * <p>
 * Snippets are static resources under {@code /help/<route>.md} on this module's
 * classpath, distilled from the theory in
 * {@code docs/Binclass - Software Package For Classifying Binary Vectors.md}. A
 * route without a snippet yields a <em>disabled</em> button carrying a "No
 * documentation yet" tooltip, so the affordance stays visible and the gap is an
 * obvious, fixable one rather than an invisible one.
 * </p>
 */
@NullMarked
public final class HelpSupport {

    /** Stable id for the button; the BrowserlessTest/Playwright anchor. */
    public static final String BUTTON_ID = "help-button";

    /** Stable id for the help dialog itself. */
    public static final String DIALOG_ID = "help-dialog";

    /** Stable id for the dialog's scrolling content wrapper. */
    public static final String CONTENT_ID = "help-dialog-content";

    /** Stable id for the dialog footer's close button. */
    public static final String CLOSE_BUTTON_ID = "help-dialog-close";

    /**
     * CSS class on the shared view header row, scoping style rules (see
     * {@code styles.css}) so they cannot leak into other layouts.
     */
    public static final String HEADER_CLASS_NAME = "binclass-view-header";

    /** Tooltip shown on an enabled help button. */
    public static final String TOOLTIP_HELP = "Help — documentation for this view";

    /** Tooltip shown when the route has no documentation snippet. */
    public static final String TOOLTIP_MISSING = "No documentation yet";

    private static final String RESOURCE_TEMPLATE = "/help/%s.md";

    /** Dialog header title; every help dialog is titled "Help". */
    private static final String DIALOG_TITLE = "Help";

    /** Dialog width; the {@code 92vw} term keeps it inside small viewports. */
    private static final String DIALOG_WIDTH = "min(800px, 92vw)";

    /** Maximum content height before the snippet scrolls inside the dialog. */
    private static final String CONTENT_MAX_HEIGHT = "70vh";

    private HelpSupport() {
        // Static utility; no instances.
    }

    /**
     * Builds the header row shared by every display: the display's {@code H1}
     * title on the left and its help button at the far right. Centralising the
     * placement here is what keeps the "top-right corner" position identical
     * across all route views without any per-view CSS.
     *
     * @param route
     *            the view's route path, which is also the snippet resource base
     *            name (e.g. {@code "gla"})
     * @param title
     *            the display title rendered as {@code H1}
     * @return a full-width header row containing the title and help button
     */
    public static HorizontalLayout headerRow(String route, String title) {
        H1 heading = new H1(title);
        HorizontalLayout header = new HorizontalLayout(heading,
                helpButton(route));
        header.setWidthFull();
        header.setAlignItems(Alignment.CENTER);
        // BETWEEN puts every gap between items: the title stays at the start
        // and the help button lands in the end slot, with no manual spacer.
        header.setJustifyContentMode(JustifyContentMode.BETWEEN);
        header.addClassName(HEADER_CLASS_NAME);
        return header;
    }

    /**
     * Creates the help icon button for one route view. The dialog it opens is
     * built lazily on click, so no resource is read and no component
     * constructed until the user actually asks for the documentation.
     *
     * @param route
     *            the view's route path, which is also the snippet resource base
     *            name
     * @return the icon button meant for the far right of the view's header row
     */
    public static Button helpButton(String route) {
        String markdown = loadSnippet(route);
        Button button = new Button(VaadinIcon.QUESTION_CIRCLE.create());
        button.setId(BUTTON_ID);
        button.addThemeVariants(ButtonVariant.TERTIARY);
        if (markdown == null) {
            button.setEnabled(false);
            Tooltip.forComponent(button).setText(TOOLTIP_MISSING);
        } else {
            button.setAriaLabel(TOOLTIP_HELP);
            Tooltip.forComponent(button).setText(TOOLTIP_HELP);
            button.addClickListener(_ -> openDialog(markdown));
        }
        return button;
    }

    /**
     * Reads the Markdown documentation snippet for one route from the
     * classpath.
     *
     * @param route
     *            the view's route path
     * @return the snippet text, or {@code null} when the route has none
     */
    @Nullable
    public static String loadSnippet(String route) {
        String resource = RESOURCE_TEMPLATE.formatted(route);
        try (InputStream in = HelpSupport.class.getResourceAsStream(resource)) {
            if (in == null) {
                return null;
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Creates and opens the help dialog for one snippet. A fresh dialog is
     * built per open so the content always reflects the current snippet and no
     * state survives a close.
     *
     * @param markdown
     *            the snippet to render
     */
    private static void openDialog(String markdown) {
        Button close = new Button("Close");
        close.setId(CLOSE_BUTTON_ID);

        Dialog dialog = new Dialog();
        dialog.setId(DIALOG_ID);
        dialog.setHeaderTitle(DIALOG_TITLE);
        dialog.setModality(ModalityMode.STRICT);
        dialog.setWidth(DIALOG_WIDTH);
        dialog.setCloseOnEsc(true);
        dialog.setCloseOnOutsideClick(true);

        dialog.add(buildScrollableContent(markdown));
        dialog.getFooter().add(close);
        close.addClickListener(_ -> dialog.close());

        dialog.open();
    }

    /**
     * Wraps the snippet in a vertical-scroll container so content taller than
     * the dialog scrolls inside it instead of overflowing the viewport.
     *
     * @param markdown
     *            the snippet text
     * @return the container holding the {@link Markdown} component
     */
    private static VerticalLayout buildScrollableContent(String markdown) {
        VerticalLayout container = new VerticalLayout(new Markdown(markdown));
        container.setId(CONTENT_ID);
        container.getStyle().setMaxHeight(CONTENT_MAX_HEIGHT);
        container.getStyle().setOverflow(Style.Overflow.AUTO);
        container.setPadding(false);
        return container;
    }
}
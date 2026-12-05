/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.help;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Verifies the per-view documentation snippets required by WebUI.PRD.md §18.8:
 * every algorithm/tool route must ship a non-empty Markdown resource under
 * {@code /help/<route>.md} that starts with a top-level heading, and an unknown
 * route must resolve to no snippet (so the button degrades to the disabled "No
 * documentation yet" state instead of failing).
 */
class HelpSupportTest {

    /** All algorithm/tool route views that must ship a help snippet. */
    static Stream<String> routes() {
        return Stream.of("gla", "local-search", "cumulative", "sclassify",
                "fclassify", "identify", "mixture", "bootstrap", "centroids",
                "compare", "function", "generate", "tree", "cut");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("routes")
    void snippetExistsAndStartsWithHeading(String route) {
        String snippet = HelpSupport.loadSnippet(route);

        assertNotNull(snippet, "Missing help snippet for route: " + route);
        assertTrue(!snippet.isBlank(),
                "Blank help snippet for route: " + route);
        assertTrue(snippet.stripLeading().startsWith("# "),
                "Help snippet for " + route
                        + " must start with a top-level heading");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = { "no-such-route", "", "gla/extra" })
    void missingSnippetReturnsNull(String route) {
        assertNull(HelpSupport.loadSnippet(route),
                "Unknown route must not resolve a snippet: " + route);
    }
}
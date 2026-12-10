/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.bootstrap;

import com.vaadin.flow.component.dependency.StyleSheet;
import com.vaadin.flow.component.html.Table;
import com.vaadin.flow.component.html.TableRow;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.bootstrap.BootstrapResult;
import org.binclass.algorithms.bootstrap.BootstrapResult.Stats;

/**
 * A styled two-column HTML table that renders the bootstrap statistical summary
 * (rows from {@link BootstrapViewTranslator#statsRows}) instead of the old
 * single run-on text line: every statistic is its own row with a right-aligned,
 * tabular-numeric value cell. Hidden while no run has completed;
 * {@link #render(BootstrapResult.Stats)} populates and shows it, and
 * {@code null} hides it again.
 */
@NullMarked
@StyleSheet("/bootstrapstats.css")
public class BootstrapStatsTable extends Table {

    /**
     * CSS class applied to the table element for styling and test selection.
     */
    public static final String CLASS_NAME = "bootstrap-stats-table";

    /**
     * Creates an empty, hidden stats table carrying its
     * {@code bootstrap-stats-table} class.
     */
    public BootstrapStatsTable() {
        addClassName(CLASS_NAME);
        setVisible(false);
    }

    /**
     * Renders the statistical summary, clearing any previous content. Each row
     * is a labelled statistic with its formatted value.
     *
     * @param stats
     *            the engine-computed statistics, or {@code null} to hide the
     *            table (e.g. when a new run starts)
     */
    public void render(@Nullable Stats stats) {
        removeAllRows();
        if (stats == null) {
            setVisible(false);
            return;
        }
        for (BootstrapViewTranslator.StatsRow row : BootstrapViewTranslator
                .statsRows(stats)) {
            TableRow tableRow = addRow(row.label(), row.value());
            tableRow.getCells().get(0).addClassName("bootstrap-stats-label");
            tableRow.getCells().get(1).addClassName("bootstrap-stats-value");
        }
        setVisible(true);
    }

    /**
     * Returns the value cell text of the row whose label matches, or the empty
     * string when the row is absent. Used by tests to assert rendered content
     * without parsing markup.
     *
     * @param label
     *            the statistic label to look up
     * @return the rendered value text, never null
     */
    public String valueOf(String label) {
        for (TableRow row : getAllRows()) {
            if (!row.getCells().isEmpty()
                    && label.equals(row.getCells().get(0).getText())) {
                String value = row.getCells().get(1).getText();
                return value == null ? "" : value;
            }
        }
        return "";
    }
}
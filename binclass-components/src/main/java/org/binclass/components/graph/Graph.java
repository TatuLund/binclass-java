/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.components.graph;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.HasSize;
import com.vaadin.flow.component.dependency.JsModule;
import com.vaadin.flow.component.Tag;
import com.vaadin.flow.signals.local.ValueSignal;
import com.vaadin.flow.shared.Registration;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Vaadin wrapper for the {@code binclass-graph} web component.
 * <p>
 * Renders a line chart of a measure (Stochastic Complexity by default) as a
 * function of the number of clusters: an adaptive x/y axis, a connected
 * polyline through the points and a highlighted global-minimum point with
 * crosshairs to both axes. The whole flat point list is pushed to the client
 * under the {@code model} property; when bound through a reactive
 * {@link ValueSignal} it travels reactively instead of being set individually.
 * Charts of other measures can relabel the series via
 * {@link #setValueLabel(String)} and retitle the y axis via
 * {@link #setYAxisTitle(String)}.
 * </p>
 */
@NullMarked
@Tag("binclass-graph")
@JsModule("./src/graph.ts")
public class Graph extends Component implements HasSize {

    /**
     * Property name under which the point list is pushed to the client as a
     * single object ({@code { points: [...] }}).
     */
    public static final String PROPERTY_MODEL = "model";

    /**
     * Property name under which the show-minimum flag is pushed to the client.
     * It mirrors the camelCase {@code showMinimum} field of the web component
     * (whose observed {@code show-minimum} attribute feeds that same field);
     * pushing {@code false} hides the global-minimum knob, its crosshairs and
     * the axis annotations. A dashed {@code show-minimum} JS property, by
     * contrast, would never reach the Lit field.
     */
    public static final String PROPERTY_SHOW_MINIMUM = "showMinimum";

    /**
     * Property name under which the measure's display name is pushed to the
     * client, mirroring the camelCase {@code valueLabel} field of the web
     * component. The label prefixes the axis-range scale label, the
     * minimum-point annotations and the hover tooltip.
     */
    public static final String PROPERTY_VALUE_LABEL = "valueLabel";

    /**
     * Property name under which the y-axis title is pushed to the client,
     * mirroring the camelCase {@code yAxisTitle} field of the web component.
     */
    public static final String PROPERTY_Y_AXIS_TITLE = "yAxisTitle";

    private boolean showMinimum = true;

    private String valueLabel = "SC";

    private String yAxisTitle = "Stochastic complexity";

    @Nullable
    private ValueSignal<GraphModel> modelSignal;

    @Nullable
    private Registration effectRegistration;

    /**
     * Sets all presentation data from a {@link GraphModel}, pushing the flat
     * point list to the client. When a signal is bound through
     * {@link #bindModel(ValueSignal)} the whole object travels reactively
     * through that signal instead of being set individually, so later updates
     * stay in sync with any external changes to the bound value. Passing
     * {@code null} clears the chart.
     *
     * @param model
     *            the immutable graph presentation data; must not be null
     */
    @SuppressWarnings("unused")
    public void setData(GraphModel model) {
        if (model == null) {
            getElement().removeProperty(PROPERTY_MODEL);
            return;
        }
        if (modelSignal != null) {
            modelSignal.set(model);
        } else {
            pushModel(model);
        }
    }

    /**
     * Pushes the point list of a model to the client as a single object. Called
     * when no graph-model signal is bound; ignored when one is, since the whole
     * object travels through {@link #PROPERTY_MODEL}.
     *
     * @param model
     *            the immutable graph presentation data; must not be null
     */
    private void pushModel(GraphModel model) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("points", model.points().stream()
                .map(Graph::toMap)
                .toList());
        getElement().setPropertyMap(PROPERTY_MODEL, payload);
    }

    /**
     * Converts a point record into the flat map pushed to the client. Keys
     * match the TypeScript field names so Jackson serializes them verbatim.
     *
     * @param point
     *            the point to serialize; must not be null
     * @return an ordered map of the point's fields
     */
    private static Map<String, Object> toMap(GraphPoint point) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("x", point.x());
        map.put("y", point.y());
        return map;
    }

    /**
     * Binds the given graph-model signal to this component. The whole
     * {@link GraphModel} is pushed to the client under {@link #PROPERTY_MODEL}
     * whenever the signal value changes, so no manual update is required after
     * a signal change. Passing {@code null} unbinds any existing binding and
     * restores manual property updates.
     *
     * @param model
     *            the signal to bind, or {@code null} to clear a previous
     *            binding; must not be null otherwise
     */
    @SuppressWarnings("unused")
    public void bindModel(ValueSignal<GraphModel> model) {
        if (model == null) {
            if (effectRegistration != null) {
                effectRegistration.remove();
                effectRegistration = null;
            }
            this.modelSignal = null;
            return;
        }
        this.modelSignal = model;
        getElement().bindProperty(PROPERTY_MODEL, model, null);
    }

    /**
     * Controls whether the global-minimum affordance (the highlighted minimum
     * point with crosshairs to both axes and its axis annotations) is drawn.
     * Enabled by default, which suits the SC-vs-k curve the component was built
     * for; histogram-style charts where the minimum carries no meaning should
     * pass {@code false}. Pushing a new value triggers a redraw.
     * <p>
     * The flag travels as a Flow property under the camelCase
     * {@code showMinimum} name so it lands on the web component's Lit field; a
     * Flow property set under the dashed {@code show-minimum} name would only
     * create an unread JS property on the element.
     * </p>
     *
     * @param show
     *            {@code true} to draw the minimum-point knob and crosshairs,
     *            {@code false} to hide them
     */
    public void setShowMinimum(boolean show) {
        this.showMinimum = show;
        getElement().setProperty(PROPERTY_SHOW_MINIMUM, show);
    }

    /**
     * Returns whether the global-minimum affordance is drawn.
     *
     * @return {@code true} when the minimum-point knob and crosshairs are shown
     *         (the default), {@code false} when suppressed
     */
    public boolean isShowMinimum() {
        return showMinimum;
    }

    /**
     * Property name under which the histogram flag is pushed to the client. It
     * mirrors the camelCase {@code bar} field of the web component: pushing
     * {@code true} renders the points as a vertical-bar histogram instead of a
     * connected line and drops every hardcoded "k" prefix from the axis labels,
     * ticks and tooltips so a distribution chart is not misread as a
     * class-count curve.
     */
    public static final String PROPERTY_BAR = "bar";

    private boolean bar = false;

    /**
     * Controls whether the points render as a vertical-bar histogram instead of
     * a connected line. Histogram mode also keeps the real (possibly
     * fractional) x coordinates in every label, tick and tooltip, since a
     * distribution of e.g. stochastic-complexity values must not be labelled "k
     * 20–23" or "k = 22.5". Disabled by default, which suits the SC-vs-k curve
     * the component was built for. Pushing a new value triggers a redraw.
     *
     * @param bar
     *            {@code true} to draw vertical bars per point, {@code false}
     *            for the connected-line default
     */
    public void setBar(boolean bar) {
        this.bar = bar;
        getElement().setProperty(PROPERTY_BAR, bar);
    }

    /**
     * Returns whether the chart draws vertical bars per point.
     *
     * @return {@code true} in histogram mode, {@code false} for the default
     *         connected-line rendering
     */
    public boolean isBar() {
        return bar;
    }

    /**
     * Sets the display name of the plotted measure. The label prefixes the
     * top-right axis-range scale label, the minimum-point annotations and the
     * hover tooltip, so a chart of Shannon entropy or codelength no longer
     * mislabels its series as "SC". Defaults to {@code "SC"}, which matches the
     * stochastic-complexity curve the component was built for.
     * <p>
     * The label travels as a Flow property under the camelCase
     * {@code valueLabel} name so it lands on the web component's Lit field; the
     * dashed {@code value-label} name would only create an unread JS property
     * on the element.
     * </p>
     *
     * @param label
     *            the measure's display name; {@code null} resets it to the
     *            {@code "SC"} default
     */
    public void setValueLabel(String label) {
        this.valueLabel = label == null ? "SC" : label;
        getElement().setProperty(PROPERTY_VALUE_LABEL, this.valueLabel);
    }

    /**
     * Returns the display name of the plotted measure.
     *
     * @return the current label; {@code "SC"} by default, never {@code null}
     */
    public String getValueLabel() {
        return valueLabel;
    }

    /**
     * Sets the rotated y-axis title of the chart. Charts of measures other than
     * stochastic complexity should retitle it so the axis is not mislabeled.
     * Pushing a new value triggers a redraw by the client.
     *
     * @param title
     *            the y-axis title; {@code null} hides the title
     */
    public void setYAxisTitle(String title) {
        this.yAxisTitle = title == null ? "" : title;
        getElement().setProperty(PROPERTY_Y_AXIS_TITLE, this.yAxisTitle);
    }

    /**
     * Returns the rotated y-axis title of the chart.
     *
     * @return the current y-axis title; the default is
     *         {@code "Stochastic complexity"}, empty when suppressed
     */
    public String getYAxisTitle() {
        return yAxisTitle;
    }

    /**
     * Returns the point list currently pushed to the client. Each entry is a
     * map keyed by the TypeScript field names with primitive values.
     *
     * @return an ordered list of point maps, or an empty list when none set
     */
    @SuppressWarnings({ "unchecked", "null" })
    public List<Map<String, Object>> getPoints() {
        Object model = getElement().getPropertyBean(PROPERTY_MODEL,
                Object.class);
        if (!(model instanceof Map)) {
            return List.of();
        }
        Object points = ((Map<?, ?>) model).get("points");
        if (!(points instanceof List)) {
            return List.of();
        }
        return ((List<?>) points).stream()
                .map(point -> (Map<String, Object>) point)
                .toList();
    }

    /**
     * Formats a stochastic-complexity value using the root locale so serialized
     * values are stable. SC axis labels use whole numbers while the global
     * minimum is shown with two decimals.
     *
     * @param value
     *            the value to format; must not be null
     * @return the formatted string, never null
     */
    public static String formatSc(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

}

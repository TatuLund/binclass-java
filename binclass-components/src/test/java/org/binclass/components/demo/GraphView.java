/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.components.demo;

import java.util.List;

import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.Route;
import org.binclass.components.graph.Graph;
import org.binclass.components.graph.GraphModel;
import org.binclass.components.graph.GraphPoint;
import java.util.ArrayList;

/**
 * Minimal Vaadin view that hosts the {@link Graph} component with
 * representative mock data so Playwright tests can drive it. The data does not
 * need to be mathematically correct, only visually representative: a narrow
 * range (1–10), a wide range (1–200), an interior minimum, an endpoint minimum
 * and a flat / single-value series that exercises the zero-range guard.
 */
@Route("graph")
public class GraphView extends VerticalLayout {

    public GraphView() {
        setSpacing(true);
        setPadding(true);

        add(createNarrowSection());
        add(createWideSection());
        add(createInteriorMinimumSection());
        add(createEndpointMinimumSection());
        add(createFlatSection());
        add(createSingleValueSection());
        add(createNoMinimumSection());
        add(createCustomValueLabelSection());
        add(createHistogramSection());
    }

    private VerticalLayout createNarrowSection() {
        VerticalLayout section = new VerticalLayout();
        section.add("Graph — narrow range 1–10");

        Graph graph = new Graph();
        graph.setWidth("700px");
        graph.setHeight("400px");
        graph.setId("graph-narrow");
        graph.setData(new GraphModel(List.of(
                new GraphPoint(1, 32.0),
                new GraphPoint(2, 26.0),
                new GraphPoint(3, 24.5),
                new GraphPoint(4, 23.8),
                new GraphPoint(5, 23.2),
                new GraphPoint(6, 22.9),
                new GraphPoint(7, 22.7),
                new GraphPoint(8, 22.6),
                new GraphPoint(9, 22.5),
                new GraphPoint(10, 22.4))));
        section.add(graph);

        return section;
    }

    private VerticalLayout createWideSection() {
        VerticalLayout section = new VerticalLayout();
        section.add("Graph — wide range 1–200");

        Graph graph = new Graph();
        graph.setId("graph-wide");
        graph.setWidth("700px");
        graph.setHeight("400px");
        List<GraphPoint> points = new ArrayList<>();
        double sc = 35.0;
        for (int k = 1; k <= 200; k++) {
            sc -= 8.0 / Math.sqrt(k);
            if (sc < 21.0) {
                sc = 21.0 + (k % 7) * 0.05;
            }
            points.add(new GraphPoint(k, sc));
        }
        graph.setData(new GraphModel(points));
        section.add(graph);

        return section;
    }

    private VerticalLayout createInteriorMinimumSection() {
        VerticalLayout section = new VerticalLayout();
        section.add("Graph — interior minimum (valley)");

        // Minimum sits at k = 6, not on an endpoint.
        Graph graph = new Graph();
        graph.setId("graph-interior");
        graph.setWidth("700px");
        graph.setHeight("400px");
        graph.setData(new GraphModel(List.of(
                new GraphPoint(1, 30.0),
                new GraphPoint(2, 27.0),
                new GraphPoint(3, 25.0),
                new GraphPoint(4, 24.0),
                new GraphPoint(5, 23.6),
                new GraphPoint(6, 23.1),
                new GraphPoint(7, 23.9),
                new GraphPoint(8, 25.5),
                new GraphPoint(9, 27.0),
                new GraphPoint(10, 28.5))));
        section.add(graph);

        return section;
    }

    private VerticalLayout createEndpointMinimumSection() {
        VerticalLayout section = new VerticalLayout();
        section.add("Graph — minimum at the right endpoint");

        // Monotonically decreasing: minimum is the last point.
        Graph graph = new Graph();
        graph.setId("graph-endpoint");
        graph.setWidth("700px");
        graph.setHeight("400px");
        graph.setData(new GraphModel(List.of(
                new GraphPoint(1, 30.0),
                new GraphPoint(2, 28.5),
                new GraphPoint(3, 27.0),
                new GraphPoint(4, 25.5),
                new GraphPoint(5, 24.0))));
        section.add(graph);

        return section;
    }

    private VerticalLayout createFlatSection() {
        VerticalLayout section = new VerticalLayout();
        section.add("Graph — flat series (zero-range guard)");

        // All y equal: the client expands symmetrically so ticks exist.
        Graph graph = new Graph();
        graph.setId("graph-flat");
        graph.setData(new GraphModel(List.of(
                new GraphPoint(1, 25.0),
                new GraphPoint(2, 25.0),
                new GraphPoint(3, 25.0),
                new GraphPoint(4, 25.0))));
        section.add(graph);

        return section;
    }

    private VerticalLayout createSingleValueSection() {
        VerticalLayout section = new VerticalLayout();
        section.add("Graph — single value");

        // One point: derive x/y bands with symmetric padding around it.
        Graph graph = new Graph();
        graph.setId("graph-single");
        graph.setData(new GraphModel(List.of(new GraphPoint(4, 25.0))));
        section.add(graph);

        return section;
    }

    /**
     * A chart of a non-SC measure (monotonically decreasing codelength-style
     * data) relabelled through the value-label and y-axis-title APIs, so the
     * scale label, annotations and tooltip carry the measure's name instead of
     * the "SC" default.
     */
    private VerticalLayout createCustomValueLabelSection() {
        VerticalLayout section = new VerticalLayout();
        section.add("Graph — custom value label (codelength)");

        Graph graph = new Graph();
        graph.setId("graph-custom-label");
        graph.setWidth("700px");
        graph.setHeight("400px");
        graph.setValueLabel("Codelength");
        graph.setYAxisTitle("Average codelength");
        graph.setData(new GraphModel(List.of(
                new GraphPoint(1, 34.0),
                new GraphPoint(2, 30.0),
                new GraphPoint(3, 27.5),
                new GraphPoint(4, 26.0),
                new GraphPoint(5, 25.0))));
        section.add(graph);

        return section;
    }

    /**
     * A bar histogram of a bootstrap-style SC distribution: fractional x bin
     * centres must appear verbatim in the scale label, tick labels and
     * tooltips, and no "k" prefix may survive anywhere on the chart.
     */
    private VerticalLayout createHistogramSection() {
        VerticalLayout section = new VerticalLayout();
        section.add("Graph — bar histogram (fractional bin centres)");

        Graph graph = new Graph();
        graph.setId("graph-histogram");
        graph.setWidth("700px");
        graph.setHeight("400px");
        graph.setBar(true);
        graph.setShowMinimum(false);
        graph.setValueLabel("Stochastic complexity");
        graph.getElement().setAttribute("x-axis-title",
                "Stochastic complexity");
        graph.getElement().setAttribute("y-axis-title", "Trials");
        graph.setData(new GraphModel(List.of(
                new GraphPoint(22.15, 1),
                new GraphPoint(22.35, 3),
                new GraphPoint(22.55, 8),
                new GraphPoint(22.75, 6),
                new GraphPoint(22.95, 2))));
        section.add(graph);

        return section;
    }

    private VerticalLayout createNoMinimumSection() {
        VerticalLayout section = new VerticalLayout();
        section.add("Graph — show-minimum disabled (histogram use case)");

        // Histogram-style bin counts (e.g. the bootstrap SC distribution):
        // the global-minimum affordance is suppressed.
        Graph graph = new Graph();
        graph.setId("graph-no-min");
        graph.setShowMinimum(false);
        graph.setData(new GraphModel(List.of(
                new GraphPoint(1, 2),
                new GraphPoint(2, 5),
                new GraphPoint(3, 9),
                new GraphPoint(4, 14),
                new GraphPoint(5, 8),
                new GraphPoint(6, 3))));
        section.add(graph);

        return section;
    }
}

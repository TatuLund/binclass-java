/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.components.tree;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import org.binclass.components.ComponentIT;
import org.junit.jupiter.api.Test;

/**
 * Playwright end-to-end tests for the {@link Tree} component.
 * <p>
 * These drive the real web component rendered by Vaadin in a browser and verify
 * that the flat node list pushed from Java produces the expected SVG: edges for
 * each branch, knobs at every branching point with their tooltip text, and one
 * inline label per leaf. The demo view hosts three trees — a single cluster, a
 * two-cluster merge and a deeper ladder — so each shape can be asserted on its
 * own.
 * </p>
 */
class TreeIT extends ComponentIT {

    private static final String TEST_ROUTE = "tree";

    /** Returns the tree element with the given demo id. */
    private Locator tree(Page page, String id) {
        return page.locator("#" + id);
    }

    /** Returns every branch edge drawn inside a tree's SVG canvas. */
    private Locator edges(Locator tree) {
        return tree.locator(".canvas .edge");
    }

    /** Returns every branching-point knob drawn inside a tree's SVG canvas. */
    private Locator knobs(Locator tree) {
        return tree.locator(".canvas .knob");
    }

    /** Returns every inline leaf label drawn inside a tree's SVG canvas. */
    private Locator labels(Locator tree) {
        return tree.locator(".canvas .label");
    }

    /**
     * Waits until each demo tree has rendered its SVG canvas into shadow DOM.
     */
    private void waitForTreesRendered(Page page) {
        page.waitForSelector("#tree-single .canvas");
        page.waitForSelector("#tree-two .canvas");
        page.waitForSelector("#tree-ladder .canvas");
        page.waitForSelector("#tree-large .canvas");
    }

    @Test
    void singleClusterTreeRendersOneLabelAndNoBranches() {
        page.navigate(BASE_URL + "/" + TEST_ROUTE);
        waitForTreesRendered(page);

        assertThat(edges(tree(page, "tree-single"))).hasCount(0);
        assertThat(knobs(tree(page, "tree-single"))).hasCount(0);
        assertThat(labels(tree(page, "tree-single"))).hasCount(1);
    }

    @Test
    void twoClusterTreeRendersOneKnobAndTwoLabels() {
        page.navigate(BASE_URL + "/" + TEST_ROUTE);
        waitForTreesRendered(page);

        Locator tree = tree(page, "tree-two");
        assertThat(edges(tree)).hasCount(2);
        assertThat(knobs(tree)).hasCount(1);
        assertThat(labels(tree)).hasCount(2);
    }

    @Test
    void ladderTreeRendersTwoKnobsAndThreeLabels() {
        page.navigate(BASE_URL + "/" + TEST_ROUTE);
        waitForTreesRendered(page);

        Locator tree = tree(page, "tree-ladder");
        assertThat(edges(tree)).hasCount(4);
        assertThat(knobs(tree)).hasCount(2);
        assertThat(labels(tree)).hasCount(3);
    }

    @Test
    void mergeKnobCarriesTooltipText() {
        page.navigate(BASE_URL + "/" + TEST_ROUTE);
        waitForTreesRendered(page);

        // The two-cluster merge carries strain A, joint size 12 and frequency
        // 1.
        Locator knob = knobs(tree(page, "tree-two")).first();
        assertThat(knob.locator("title")).hasCount(1);
        assertEquals("Name: A\nSize: 12\nFrequency: 1",
                knob.locator("title").textContent());
    }

    @Test
    void leafLabelsRenderStrainNames() {
        page.navigate(BASE_URL + "/" + TEST_ROUTE);
        waitForTreesRendered(page);

        // The two leaves carry strains A and B respectively. Each label's text
        // includes its <title> tooltip, so match on the visible name substring.
        List<String> texts = labels(tree(page, "tree-two")).allTextContents();
        assertTrue(texts.stream().anyMatch(t -> t.contains("A")),
                "expected strain A among leaf labels: " + texts);
        assertTrue(texts.stream().anyMatch(t -> t.contains("B")),
                "expected strain B among leaf labels: " + texts);
    }

    @Test
    void topMostLeafIsInsetByTopMargin() {
        page.navigate(BASE_URL + "/" + TEST_ROUTE);
        waitForTreesRendered(page);

        // The topmost leaf label sits below the canvas edge by TOP_MARGIN
        // rather
        // than flush against it: node.y starts at 0 and the layout adds
        // TOP_MARGIN before rendering, so the first label y is at least that.
        Locator two = tree(page, "tree-two");
        // Every leaf is shifted down by TOP_MARGIN, so any label satisfies the
        // bound; take the first to avoid a strict-mode violation on multiple.
        int topY = Integer.parseInt(labels(two).first().getAttribute("y"));
        assertTrue(topY >= Tree.TOP_MARGIN,
                "topmost leaf should be inset by at least TOP_MARGIN ("
                        + Tree.TOP_MARGIN
                        + ") but was " + topY);
    }

    @Test
    void leafLabelsCarrySizeAndFrequencyTooltips() {
        page.navigate(BASE_URL + "/" + TEST_ROUTE);
        waitForTreesRendered(page);

        // Leaves expose the same Name/Size/Frequency tooltip as merge knobs.
        Locator two = tree(page, "tree-two");
        List<String> titles = labels(two).locator("title").allTextContents();
        assertEquals(2, titles.size());
        assertTrue(titles.get(0).contains("Name: A"));
        assertTrue(titles.get(0).contains("Size: 5"));
        assertTrue(titles.get(0).contains("Frequency: 1"));
        assertTrue(titles.get(1).contains("Name: B"));
        assertTrue(titles.get(1).contains("Size: 7"));
    }

    @Test
    void largeTreeRendersFiftyLabelsAndFortyNineKnobs() {
        page.navigate(BASE_URL + "/" + TEST_ROUTE);
        waitForTreesRendered(page);

        Locator large = tree(page, "tree-large");
        assertThat(labels(large)).hasCount(50);
        assertThat(knobs(large)).hasCount(49);
    }

    @Test
    void knobDotIsEnlargedWithInvisibleHitAreaForTooltip() {
        page.navigate(BASE_URL + "/" + TEST_ROUTE);
        waitForTreesRendered(page);

        // Every knob is a group holding a visible dot at KNOB_RADIUS plus a
        // larger invisible hit circle at KNOB_HIT_RADIUS that carries the
        // native tooltip, so the hover area extends well past the dot.
        Locator knob = knobs(tree(page, "tree-two")).first();
        Locator dot = knob.locator(".knob-dot");
        Locator hit = knob.locator(".knob-hit");
        assertThat(dot).hasCount(1);
        assertThat(hit).hasCount(1);
        assertEquals(Tree.KNOB_RADIUS,
                Integer.parseInt(dot.getAttribute("r")));
        assertEquals(Tree.KNOB_HIT_RADIUS,
                Integer.parseInt(hit.getAttribute("r")));
        assertTrue(Tree.KNOB_HIT_RADIUS > Tree.KNOB_RADIUS,
                "the invisible hit area should extend past the visible dot");
        assertThat(hit.locator("title")).hasCount(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void largeTreeEdgesRouteAtParentColumnWithoutCrossings() {
        page.navigate(BASE_URL + "/" + TEST_ROUTE);
        waitForTreesRendered(page);

        List<String> paths = (List<String>) edges(tree(page, "tree-large"))
                .evaluateAll("els => els.map(el => el.getAttribute('d'))");
        assertTrue(paths.size() >= 2,
                "expected edge paths in the large tree demo");

        // Each edge routes its vertical connector at the parent's own column
        // (M px py V cy H cx); that routing keeps the dendrogram
        // crossing-free, so no two segments may properly cross.
        List<Segment> segments = parseSegments(paths);
        assertEquals(0, crossingPairs(segments),
                "dendrogram edges must not cross each other");
    }

    /**
     * Parses edge path data of the form {@code M px py V cy H cx} into its two
     * orthogonal segments: the vertical connector at the parent column and the
     * horizontal stem at the child row.
     */
    private static List<Segment> parseSegments(List<String> paths) {
        Pattern routing = Pattern.compile(
                "M (\\S+) (\\S+) V (\\S+) H (\\S+)");
        List<Segment> segments = new ArrayList<>();
        for (String path : paths) {
            Matcher matcher = routing.matcher(path);
            assertTrue(matcher.matches(),
                    "edge must route its connector at the parent column: "
                            + path);
            double px = Double.parseDouble(matcher.group(1));
            double py = Double.parseDouble(matcher.group(2));
            double cy = Double.parseDouble(matcher.group(3));
            double cx = Double.parseDouble(matcher.group(4));
            segments.add(new Segment(px, py, px, cy));
            segments.add(new Segment(px, cy, cx, cy));
        }
        return segments;
    }

    /** Counts pairs of segments that properly intersect in their interiors. */
    private static int crossingPairs(List<Segment> segments) {
        final double eps = 1e-9;
        int count = 0;
        for (int i = 0; i < segments.size(); i++) {
            for (int j = i + 1; j < segments.size(); j++) {
                Segment a = segments.get(i);
                Segment b = segments.get(j);
                boolean aHorizontal = a.y1() == a.y2();
                boolean bHorizontal = b.y1() == b.y2();
                if (aHorizontal != bHorizontal) {
                    Segment h = aHorizontal ? a : b;
                    Segment v = aHorizontal ? b : a;
                    double vx = v.x1();
                    double vLow = Math.min(v.y1(), v.y2());
                    double vHigh = Math.max(v.y1(), v.y2());
                    double hLow = Math.min(h.x1(), h.x2());
                    double hHigh = Math.max(h.x1(), h.x2());
                    if (vx > hLow + eps && vx < hHigh - eps
                            && h.y1() > vLow + eps && h.y1() < vHigh - eps) {
                        count++;
                    }
                } else if (aHorizontal && a.y1() == b.y1()) {
                    // Collinear horizontal stems on one leaf row: overlap is
                    // a genuine crossing (distinct leaf rows never share y).
                    double aLow = Math.min(a.x1(), a.x2());
                    double aHigh = Math.max(a.x1(), a.x2());
                    double bLow = Math.min(b.x1(), b.x2());
                    double bHigh = Math.max(b.x1(), b.x2());
                    if (Math.max(aLow, bLow) < Math.min(aHigh, bHigh) - eps) {
                        count++;
                    }
                }
                // Collinear/overlapping verticals are siblings of the same
                // merge connector meeting at the knob, not crossings.
            }
        }
        return count;
    }

    /** An axis-aligned SVG segment. */
    private record Segment(double x1, double y1, double x2, double y2) {
    }
}

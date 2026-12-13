/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.components.report;

import com.vaadin.flow.component.checkbox.Switch;
import com.vaadin.flow.component.dependency.StyleSheet;
import com.vaadin.flow.component.details.Details;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.H3;
import com.vaadin.flow.component.html.H4;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import org.jspecify.annotations.Nullable;
import org.jspecify.annotations.NullMarked;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.gla.GLAEngine;
import org.binclass.algorithms.report.ReportModel;
import org.binclass.algorithms.report.ReportOptions;

/**
 * Reusable report component that each classifier display embeds in its own
 * Report tab. It renders a structured HTML view of the statistical report built
 * directly from the partition it is bound to — an {@code 
 * 
<h3>} title, per-section {@code 
 * 
<h4>} sub-headers, frequency tables and one {@link ClassInfoComponent} per
 * cluster — instead of flattening the generator's monospace string.
 * <p>
 * The sections live in persistent collapsible {@link Details} panels whose open
 * state survives regeneration. The only exposed control is the Hellinger
 * distance {@link Switch} inside the CLASS NEARNESS MATRIX section; the -d
 * digits and -a affinity transforms are fixed (see PRD §17.4).
 * <p>
 * The component recomputes centroids from the partition it is bound to and
 * regenerates on every flag change, so a display only needs to add one instance
 * to its tab and bind its current partition via {@link #bindPartition}.
 * </p>
 */
@NullMarked
@StyleSheet("/affinitymatrix.css")
public class ReportComponent extends VerticalLayout {

    @Nullable
    private Partition partition;

    /**
     * The only user-adjustable reporting flag: switches the nearness matrix
     * between Hamming-based class nearness and Hellinger distance ({@code -h}
     * in C). It lives inside the CLASS NEARNESS MATRIX details section so
     * toggling it never disturbs an open section — the sections are persistent
     * components whose contents, not the {@link Details} wrappers, are rebuilt
     * on every regeneration.
     */
    private final Switch useHellinger = new Switch("Hellinger distance (-h)");

    /** The nearness/affinity matrix, rendered inside a {@link Details}. */
    private final AffinityMatrix affinityMatrixTable = new AffinityMatrix();

    /**
     * Scroll viewport around {@link #affinityMatrixTable}: caps the matrix
     * height so an oversized matrix scrolls inside the wrapper instead of
     * stretching the report and the whole view (see affinitymatrix.css). The
     * {@code 
     * 
    <table>
     * } box ignores overflow in browsers, so the wrapper div is what scrolls.
     */
    private final Div affinityMatrixScroll = new Div();

    /** Contents of the persistent TOTAL FREQUENCIES section. */
    private final VerticalLayout totalFreqContent = new VerticalLayout();

    /** Contents of the persistent LIST OF CLASSES section. */
    private final VerticalLayout classContent = new VerticalLayout();

    /** Contents of the persistent CLASS NEARNESS MATRIX section. */
    private final VerticalLayout nearnessContent = new VerticalLayout();

    /**
     * Persistent collapsible sections; their open state survives regeneration.
     */
    private final Details totalFreqSection;
    private final Details classSection;
    private final Details nearnessSection;

    /** The report title, hidden while no partition is bound. */
    private final H3 header;

    private final VerticalLayout reportBody;

    public ReportComponent() {
        setId("report-component");
        setSpacing(true);
        setPadding(false);

        useHellinger.setId("use-hellinger");

        // Keep the matrix table in the tree from construction so callers can
        // locate it by id even before a partition is bound. It starts empty and
        // is populated whenever nearness output is rendered.
        affinityMatrixTable.setId("report-affinity");
        affinityMatrixScroll.add(affinityMatrixTable);
        affinityMatrixScroll.addClassName("affinity-matrix-scroll");

        // The Hellinger switch heads the nearness section so switching the
        // distance mode happens right where the matrix it affects is shown.
        nearnessContent.add(useHellinger);
        nearnessContent.add(affinityMatrixScroll);

        totalFreqSection = details("TOTAL FREQUENCIES:", totalFreqContent);
        classSection = details("LIST OF CLASSES:", classContent);
        nearnessSection = details("CLASS NEARNESS MATRIX:", nearnessContent);

        header = new H3("STATISTICAL REPORT");
        header.setId("report-header");

        reportBody = new VerticalLayout();
        reportBody.setId("report-body");
        reportBody.add(header, totalFreqSection, classSection,
                nearnessSection);

        add(reportBody);
        regenerate();

        // Regenerate whenever the distance mode changes. The Sections and the
        // switch itself are persistent, so flipping it keeps every Details
        // open exactly as it was.
        useHellinger.addValueChangeListener(_ -> regenerate());
    }

    /**
     * Binds the partition this component reports on. Recomputes centroids from
     * the bound partition and regenerates the report immediately.
     *
     * @param partition
     *            the partition to report on, or {@code null} to clear
     */
    public void bindPartition(@Nullable Partition partition) {
        this.partition = partition;
        regenerate();
    }

    private void regenerate() {
        totalFreqContent.removeAll();
        classContent.removeAll();

        if (partition == null || partition.size() <= 0) {
            header.setVisible(false);
            totalFreqSection.setVisible(false);
            classSection.setVisible(false);
            nearnessSection.setVisible(false);
            // Clear any rows left from a previous render so an unbound report
            // never shows stale values.
            affinityMatrixTable.removeAllRows();
            return;
        }
        Partition bound = partition;

        int k = bound.size();
        int l = getVectorLength(bound);
        if (l <= 0) {
            header.setVisible(false);
            totalFreqSection.setVisible(false);
            classSection.setVisible(false);
            nearnessSection.setVisible(false);
            affinityMatrixTable.removeAllRows();
            return; // No vectors to compute centroids from
        }

        InfiniteCentroids centroids = new InfiniteCentroids(k, l);
        GLAEngine.recomputeCentroids(bound, centroids, false,
                bound.getNumberOfVectors());

        // The -d digits and -a affinity transforms are not exposed as separate
        // controls: the sections always render and their visibility is managed
        // by opening/closing the Details panels. Every section is enabled
        // (reportParams 0), matching C's -p0 default.
        // Vaadin's Switch exposes a nullable Boolean; it is untyped-false by
        // default, so treat null as "off".
        boolean hellinger = Boolean.TRUE.equals(useHellinger.getValue());
        ReportOptions options = new ReportOptions(false, false, hellinger,
                0);

        ReportModel model = ReportModel.of(bound, centroids, options);
        render(model, k);
    }

    @SuppressWarnings("null")
    private void render(ReportModel model, int k) {
        header.setVisible(true);

        if (model.showTotalFrequencies() && !model.totalFrequencies()
                .isEmpty()) {
            totalFreqContent.add(new FrequencyTable(model.totalFrequencies(),
                    model.printDigitsEnabled()));
            totalFreqSection.setVisible(true);
        } else {
            totalFreqSection.setVisible(false);
        }

        for (ReportModel.ClassReport classReport : model.classReports()) {
            classContent.add(new ClassInfoComponent(classReport));
        }
        classSection.setVisible(true);

        if (model.showNearness() && model.matrixValues() != null) {
            affinityMatrixTable.render(model.matrixValues(), k,
                    model.partition());
            nearnessSection.setVisible(true);
        } else {
            // Clear any rows left from a previous render so disabling nearness
            // empties the table instead of showing stale values.
            affinityMatrixTable.removeAllRows();
            nearnessSection.setVisible(false);
        }
    }

    /**
     * Wraps a section body in an expandable {@link Details} so the report can
     * stay compact instead of forcing extensive scrolling (see PRD §17.4).
     *
     * @param summary
     *            the collapsible label shown when closed
     * @param content
     *            the section body to hide/show
     * @return a {@link Details} holding the content under the given summary
     */
    private static Details details(String summary, VerticalLayout content) {
        Details details = new Details(new H4(summary), content);
        details.addClassName("report-section");
        return details;
    }

    /**
     * Returns the maximum vector length across every non-empty cluster in the
     * partition. The report must span all bit positions present in the data, so
     * it uses the longest vector rather than a single representative's length;
     * otherwise a shorter first vector would drop trailing columns and render
     * fewer cells than the actual data (e.g. 46 instead of 47).
     *
     * @param partition
     *            the partition to inspect
     * @return bit-length of vectors, or 0 if all clusters are empty
     */
    private static int getVectorLength(Partition partition) {
        int max = 0;
        for (int i = 1; i <= partition.size(); i++) {
            VectorSet cluster = partition.getElements(i);
            if (!cluster.isEmpty()) {
                for (BinaryVector bv : cluster) {
                    max = Math.max(max, bv.getLength());
                }
            }
        }
        return max;
    }

    /**
     * Sanitizes a raw report string for safe display in a {@code Div}. HTML
     * tags are stripped while newlines and internal spacing are kept so the
     * monospace frequency tables stay aligned when rendered with
     * {@code white-space: pre}. Retained for callers that still need to show a
     * plain-text snapshot.
     *
     * @param raw
     *            the raw report text; may be null or empty
     * @return sanitized text, never null
     */
    @SuppressWarnings("null")
    public static String sanitize(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder cleaned = new StringBuilder(raw.length());
        for (String line : raw.split("\n", -1)) {
            cleaned.append(line.replaceAll("<[^>]*>", ""));
            cleaned.append('\n');
        }
        if (!raw.endsWith("\n")) {
            cleaned.setLength(cleaned.length() - 1);
        }
        return cleaned.toString();
    }

    /**
     * Generates a report model from the given partition and centroids. Exposed
     * for callers that want to inspect or unit-test the structured data without
     * rebuilding centroids themselves.
     *
     * @param partition
     *            the partition to report on, may be {@code null}
     * @param centroids
     *            the centroid array defining cluster probabilities
     * @param options
     *            reporting options controlling which sections are emitted
     * @return a computed {@link ReportModel}, never null
     */
    public static ReportModel buildReportModel(@Nullable Partition partition,
            InfiniteCentroids centroids, ReportOptions options) {
        return ReportModel.of(partition, centroids, options);
    }
}

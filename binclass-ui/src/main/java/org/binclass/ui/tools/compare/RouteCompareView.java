/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.compare;

import com.vaadin.flow.component.accordion.Accordion;
import com.vaadin.flow.component.accordion.AccordionPanel;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.server.streams.UploadHandler;
import com.vaadin.flow.router.Menu;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import com.vaadin.flow.signals.Signal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.compare.ComparisonResult;
import org.binclass.algorithms.core.Partition;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.RunSearchBar;
import org.binclass.ui.help.HelpSupport;
import org.binclass.ui.tools.comparison.ComparisonMatrix;

/**
 * Compare Partitions display — builds a contingency matrix between two
 * partitions and computes the nearness distance. Unlike the classifier displays
 * this view takes three files at once: two partitions plus one shared header,
 * rather than a single filebase, and it does not run a background search.
 * <p>
 * * The display is organised as an accordion with a Parameters panel and a
 * Comparison panel: clicking Run collapses the form and opens the Comparison
 * panel (distance text and matrix); New search flips back to the Parameters
 * panel.
 * <p>
 * * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §12.6: owns a
 * {@link CompareViewModel}, binds its components to the VM's signals once,
 * forwards user actions as commands, and reacts to results through the view
 * model's result signal. The compute is synchronous, so no EventBus wiring or
 * background executor is needed — updating a signal here rebuilds the bound
 * component automatically.
 * </p>
 */
@NullMarked
@Route("compare")
@Menu(title = "Compare", order = 10, icon = "vaadin:table")
public class RouteCompareView extends VerticalLayout {

    private final transient CompareViewModel viewModel = new CompareViewModel();

    private final FormLayout paramsForm = new FormLayout();
    private final Upload uploader = new Upload(createUploadHandler());
    private final Checkbox exactMatchesField = new Checkbox("exact-matches");
    private final Select<Integer> printModeSelect = new Select<>();
    private final RunSearchBar buttonBar = RunSearchBar.withNewSearch();
    private final Button runButton = buttonBar.getRunButton();
    private final Button newSearchButton = buttonBar.getNewSearchButton();

    private final Accordion viewAccordion = new Accordion();
    private final Div distanceText = new Div();
    private final ComparisonMatrix matrixComponent = new ComparisonMatrix();

    /**
     * Scroll viewport around {@link #matrixComponent}: caps the matrix height
     * so an oversized matrix scrolls inside the wrapper instead of stretching
     * the view (see comparisonmatrix.css). The {@code 
     * 
    <table>
     * } box ignores overflow in browsers, so the wrapper div is what scrolls.
     */
    private final Div matrixScroll = new Div();

    public RouteCompareView() {
        setId("compare-view");
        distanceText.setId("compare-distance");
        matrixComponent.setId("compare-matrix");
        matrixScroll.add(matrixComponent);
        matrixScroll.addClassName("comparison-matrix-scroll");
        setSpacing(true);
        setPadding(true);

        add(HelpSupport.headerRow("compare", "Compare Partitions"),
                buttonBar);
        buildParamsForm();
        bindSignals();
        buildPanels();
    }

    /**
     * Organises the display as an accordion: panel 0 holds the parameters form
     * (open initially), panel 1 the comparison results. Run opens the results
     * panel, New search returns to the form.
     */
    private void buildPanels() {
        viewAccordion.setId("compare-accordion");
        viewAccordion.setWidthFull();
        viewAccordion.add("Parameters", paramsForm);

        VerticalLayout results = new VerticalLayout(distanceText,
                matrixScroll);
        results.setId("compare-results");
        results.addClassName("binclass-results-panel");

        AccordionPanel resultsPanel = viewAccordion.add("Comparison",
                results);
        resultsPanel.setId("compare-results-panel");
        resultsPanel.addClassName("binclass-results-panel");

        viewAccordion.open(0);

        add(viewAccordion);
    }

    private void buildParamsForm() {
        paramsForm.setWidthFull();
        paramsForm.setAutoResponsive(true);
        paramsForm.setAutoRows(true);
        paramsForm.setLabelsAside(true);
        paramsForm.setId("compare-params");
        uploader.setId("compare-uploader");
        uploader.setMaxFiles(3);
        uploader.setAcceptedFileExtensions(".partition1", ".partition2",
                ".header", ".hdr");
        Tooltip.forComponent(uploader).setText(
                "Upload exactly three files: one ...partition1, one "
                        + "...partition2 and one shared .header/.hdr file. "
                        + "Selecting all at once is recommended.");

        exactMatchesField.setId("exact-matches");
        printModeSelect.setId("print-mode");
        buttonBar.setId("compare-actions");
        runButton.setId("run-compare");
        newSearchButton.setId("new-search");

        exactMatchesField.setLabel("exact matches (-M)");
        exactMatchesField.setTooltipText(
                "When checked, each vector keeps its literal cluster index "
                        + "(-M); otherwise vectors are reassigned to the nearest "
                        + "centroid by Shannon codelength before matching.");

        printModeSelect.setItems(1, 2, 3);
        printModeSelect.setItemLabelGenerator(mode -> switch (mode) {
        case 1 -> "nearness matrix (1)";
        case 2 -> "total frequencies (2)";
        default -> "partition comparison (3)";
        });
        printModeSelect.setLabel("print mode (-V)");
        printModeSelect.setTooltipText(
                "Output mode: 1=nearness matrix, 2=total frequencies, "
                        + "3=partition comparison.");

        paramsForm.add(uploader, exactMatchesField, printModeSelect);
        // The uploader spans the full form width so all files sit on one row.
        uploader.setWidthFull();
        paramsForm.setColspan(uploader, 10);
    }

    private void bindSignals() {
        exactMatchesField.bindValue(viewModel.exactMatches(),
                viewModel.exactMatches()::set);
        printModeSelect.bindValue(viewModel.printMode(),
                viewModel.printMode()::set);

        uploader.addAllFinishedListener(_ -> viewModel.uploadValid().update(
                _ -> memoryBuffer().validateCompare()));

        runButton.setEnabled(true);
        runButton.bindEnabled(viewModel.canRun());
        runButton.addClickListener(_ -> {
            viewModel.run();
            showParseErrorIfNeeded();
            // Collapse the form and reveal the comparison results; the
            // compute is synchronous, so the matrix is already rendered when
            // the panel opens.
            viewAccordion.open(1);
        });
        newSearchButton.addClickListener(_ -> {
            // Back to a fully initial state: drop the uploaded file chips and
            // their buffered bytes along with the results.
            uploader.clearFileList();
            viewModel.reset();
            viewAccordion.open(0);
        });

        // Re-render the distance text and matrix whenever a result arrives.
        Signal.effect(this, () -> {
            ComparisonResult current = viewModel.result().get();
            renderResult(current);
        });

        // Surface parse errors as notifications so the user knows they picked
        // the wrong files.
        Signal.effect(this, () -> {
            String error = viewModel.parseError().get();
            if (!error.isBlank()) {
                Notification.show(error);
            }
        });
    }

    private MultiFileMemoryBuffer memoryBuffer() {
        return viewModel.memoryBuffer();
    }

    private void renderResult(@Nullable ComparisonResult result) {
        if (result == null) {
            distanceText.setText("");
            matrixComponent.render(null, null, null);
            return;
        }
        Partition partition1 = viewModel.partition1();
        Partition partition2 = viewModel.partition2();
        matrixComponent.render(result, partition1, partition2);

        // Per-cluster detail already lives in the matrix below, so the
        // distance text carries only the overall nearness distance.
        distanceText.setText(String.format(java.util.Locale.ROOT,
                "Overall distance = %.4f", result.distance()));
    }

    private void showParseErrorIfNeeded() {
        String error = viewModel.parseError().peek();
        if (!error.isBlank()) {
            Notification.show(error);
        }
    }

    private UploadHandler createUploadHandler() {
        return event -> {
            try (InputStream in = event.getInputStream()) {
                memoryBuffer().receiveBytes(event.getFileName(),
                        in.readAllBytes());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }
}

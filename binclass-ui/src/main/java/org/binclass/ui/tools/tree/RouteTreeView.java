/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.tree;

import com.vaadin.flow.component.accordion.Accordion;
import com.vaadin.flow.component.accordion.AccordionPanel;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.orderedlayout.Scroller;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.server.streams.UploadHandler;
import com.vaadin.flow.router.Menu;
import com.vaadin.flow.router.Route;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import com.vaadin.flow.signals.Signal;
import org.jspecify.annotations.NullMarked;
import org.binclass.components.tree.Tree;
import org.binclass.components.tree.TreeModel;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.RunSearchBar;
import org.binclass.ui.help.HelpSupport;

/**
 * Tree / Dendrogram display — builds a hierarchical dendrogram from an uploaded
 * partition and its shared header. Unlike the classifier displays this view
 * takes two files at once: one {@code .partition} plus one shared
 * {@code .header}/{@code .hdr}, rather than a single filebase, and it does not
 * run a background search — centroids are recomputed in memory and the
 * dendrogram is built synchronously.
 * <p>
 * The display is organised as an accordion with a Parameters panel and a
 * Dendrogram panel: clicking Run collapses the form and opens the Dendrogram
 * panel; New search flips back to the Parameters panel.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §15.4: owns a
 * {@link RouteTreeViewViewModel}, binds its components to the VM's signals
 * once, forwards user actions as commands, and reacts to results through the
 * view model's tree-model signal. The compute is synchronous, so no EventBus
 * wiring or background executor is needed — updating a signal here rebuilds the
 * bound component automatically.
 * </p>
 */
@NullMarked
@Route("tree")
@Menu(title = "Dendrogram", order = 13, icon = "vaadin:file-tree")
public class RouteTreeView extends VerticalLayout {

    private final transient RouteTreeViewViewModel viewModel = new RouteTreeViewViewModel();

    private final FormLayout paramsForm = new FormLayout();
    private final Upload uploader = new Upload(createUploadHandler());
    private final Select<Integer> useHellingerSelect = new Select<>();
    private final Checkbox jeffreysPriorField = new Checkbox();
    private final RunSearchBar buttonBar = RunSearchBar.withNewSearch();
    private final Button runButton = buttonBar.getRunButton();
    private final Button newSearchButton = buttonBar.getNewSearchButton();

    private final Accordion viewAccordion = new Accordion();
    private final Scroller treeScroller = new Scroller();
    private final Tree dendrogram = new Tree();

    public RouteTreeView() {
        setId("tree-view");
        dendrogram.setId("dendrogram");
        setSpacing(true);
        setPadding(true);

        add(HelpSupport.headerRow("tree", "Dendrogram"), buttonBar);
        buildParamsForm();
        bindSignals();
        buildPanels();
    }

    /**
     * Organises the display as an accordion: panel 0 holds the parameters form
     * (open initially), panel 1 the dendrogram scroller. Run opens the
     * dendrogram panel, New search returns to the form.
     */
    private void buildPanels() {
        viewAccordion.setId("tree-accordion");
        viewAccordion.setWidthFull();
        viewAccordion.add("Parameters", paramsForm);

        treeScroller.setId("tree-scroller");
        treeScroller.addClassName("dendrogram-scroll");
        treeScroller.setContent(dendrogram);

        AccordionPanel treePanel = viewAccordion.add("Dendrogram",
                treeScroller);
        treePanel.setId("tree-results");
        treePanel.addClassName("binclass-results-panel");

        viewAccordion.open(0);

        add(viewAccordion);
    }

    private void buildParamsForm() {
        paramsForm.setWidthFull();
        paramsForm.setAutoResponsive(true);
        paramsForm.setAutoRows(true);
        paramsForm.setLabelsAside(true);
        paramsForm.setId("tree-params");
        uploader.setId("tree-uploader");
        uploader.setMaxFiles(2);
        uploader.setAcceptedFileExtensions(".partition", ".header", ".hdr");
        Tooltip.forComponent(uploader).setText(
                "Upload exactly two files: one .partition file and its shared "
                        + ".header/.hdr file. Selecting both at once is recommended.");

        useHellingerSelect.setId("use-hellinger");
        buttonBar.setId("tree-actions");
        runButton.setId("run-tree");
        newSearchButton.setId("new-search");

        useHellingerSelect.setItems(0, 1, 2, 4);
        // The labels mirror the original binclass tree distance criteria
        // (-H1 Hellinger distance, -H2 average minimum distance, the default
        // class-nearness merge and the SC-based criterion).
        useHellingerSelect.setItemLabelGenerator(mode -> switch (mode) {
        case 0 -> "Class nearness (default)";
        case 1 -> "Hellinger distance";
        case 2 -> "Average minimum distance";
        default -> "Stochastic complexity";
        });
        useHellingerSelect.setLabel("tree forming distance (-H)");
        useHellingerSelect.setTooltipText(
                "Distance criterion used to merge classes into the tree: "
                        + "class nearness (default), Hellinger distance, "
                        + "average minimum distance, or stochastic "
                        + "complexity.");

        jeffreysPriorField.setId("jeffreys-prior");
        jeffreysPriorField.setLabel("Jefferys prior (-J)");
        jeffreysPriorField.setTooltipText(
                "When checked, computes the stochastic complexity with a "
                        + "Jefferys (Laplace-smoothed) prior. Only available "
                        + "when Stochastic complexity is selected as the tree "
                        + "forming distance.");

        paramsForm.add(uploader, useHellingerSelect, jeffreysPriorField);
        // The uploader spans the full form width so both files sit on one row.
        uploader.setWidthFull();
        paramsForm.setColspan(uploader, 10);
    }

    private void bindSignals() {
        useHellingerSelect.bindValue(viewModel.useHellinger(),
                viewModel.useHellinger()::set);
        jeffreysPriorField.bindValue(viewModel.jeffreysPrior(),
                viewModel.jeffreysPrior()::set);

        // The Jeffreys prior is only meaningful for the stochastic-complexity
        // criterion; disable (and clear) the checkbox with the other distances
        // so an irrelevant flag never reaches the tree build. The flag read
        // stays untracked (peek) because the effect writes it — tracking it
        // would make the signals runtime see a self-retriggering loop.
        jeffreysPriorField.bindEnabled(viewModel.jeffreysPriorEnabled());
        Signal.effect(this, () -> {
            boolean jeffreysRelevant = Boolean.TRUE.equals(
                    viewModel.jeffreysPriorEnabled().get());
            boolean jeffreysChecked = Boolean.TRUE.equals(
                    viewModel.jeffreysPrior().peek());
            if (!jeffreysRelevant && jeffreysChecked) {
                viewModel.jeffreysPrior().set(false);
            }
        });

        uploader.addAllFinishedListener(_ -> viewModel.uploadValid().update(
                _ -> memoryBuffer().validatePartition()));

        runButton.setEnabled(true);
        runButton.bindEnabled(viewModel.canRun());
        runButton.addClickListener(_ -> {
            viewModel.run();
            showParseErrorIfNeeded();
            // Collapse the form and reveal the dendrogram; the compute is
            // synchronous, so the model is already set when the panel opens.
            viewAccordion.open(1);
        });
        newSearchButton.addClickListener(_ -> {
            // Back to a fully initial state: drop the uploaded file chips and
            // their buffered bytes along with the results.
            uploader.clearFileList();
            viewModel.reset();
            viewAccordion.open(0);
        });

        // Re-render the dendrogram whenever a model arrives.
        Signal.effect(this, () -> {
            TreeModel model = viewModel.treeModel().get();
            if (model != null) {
                dendrogram.setData(model);
            }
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

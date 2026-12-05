/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.tree;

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
import org.binclass.ui.help.HelpSupport;

/**
 * Tree / Dendrogram display — builds a hierarchical dendrogram from an uploaded
 * partition and its shared header. Unlike the classifier displays this view
 * takes two files at once: one {@code .partition} plus one shared
 * {@code .header}/{@code .hdr}, rather than a single filebase, and it does not
 * run a background search — centroids are recomputed in memory and the
 * dendrogram is built synchronously.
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
    private final Button runButton = new Button("Run");
    private final Button newSearchButton = new Button("New search");

    private final Scroller treeScroller = new Scroller();
    private final Tree dendrogram = new Tree();

    public RouteTreeView() {
        setId("tree-view");
        dendrogram.setId("dendrogram");
        setSpacing(true);
        setPadding(true);

        add(HelpSupport.headerRow("tree", "Dendrogram"));
        buildParamsForm();
        bindSignals();

        add(paramsForm, treeScroller);
    }

    private void buildParamsForm() {
        paramsForm.setId("tree-params");
        uploader.setId("tree-uploader");
        uploader.setMaxFiles(2);
        uploader.setAcceptedFileExtensions(".partition", ".header", ".hdr");
        Tooltip.forComponent(uploader).setText(
                "Upload exactly two files: one .partition file and its shared "
                        + ".header/.hdr file. Selecting both at once is recommended.");

        useHellingerSelect.setId("use-hellinger");
        runButton.setId("run-tree");
        newSearchButton.setId("new-search");

        useHellingerSelect.setItems(0, 1, 2, 4);
        useHellingerSelect.setItemLabelGenerator(mode -> switch (mode) {
        case 0 -> "class-nearness (0)";
        case 1 -> "Hellinger (1)";
        case 2 -> "Hellinger (2)";
        default -> "Hellinger (4)";
        });
        useHellingerSelect.setLabel("use Hellinger (-H)");
        useHellingerSelect.setTooltipText(
                "Distance metric: 0=class-nearness, 1/2/4=Hellinger distance variants.");

        jeffreysPriorField.setId("jeffreys-prior");
        jeffreysPriorField.setLabel("Jefferys prior (-J)");
        jeffreysPriorField.setTooltipText(
                "When checked, uses a Jefferys (Laplace-smoothed) prior for the "
                        + "Hellinger distance tree.");

        runButton.setEnabled(true);
        newSearchButton.setEnabled(true);

        paramsForm.add(uploader, useHellingerSelect, jeffreysPriorField,
                runButton, newSearchButton);
        // The uploader spans the full form width so both files sit on one row.
        paramsForm.setColspan(uploader, 2);
    }

    private void bindSignals() {
        useHellingerSelect.bindValue(viewModel.useHellinger(),
                viewModel.useHellinger()::set);
        jeffreysPriorField.bindValue(viewModel.jeffreysPrior(),
                viewModel.jeffreysPrior()::set);

        uploader.addAllFinishedListener(_ -> viewModel.uploadValid().update(
                _ -> memoryBuffer().validatePartition()));

        runButton.setEnabled(true);
        runButton.bindEnabled(viewModel.canRun());
        runButton.addClickListener(_ -> {
            viewModel.run();
            showParseErrorIfNeeded();
        });
        newSearchButton.addClickListener(_ -> viewModel.reset());

        treeScroller.setId("tree-scroller");
        treeScroller.setContent(dendrogram);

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

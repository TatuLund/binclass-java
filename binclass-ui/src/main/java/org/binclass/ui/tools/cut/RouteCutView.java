/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.cut;

import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.server.streams.UploadHandler;
import com.vaadin.flow.router.Menu;
import com.vaadin.flow.router.Route;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import com.vaadin.flow.signals.Signal;
import org.jsoup.Jsoup;
import org.jspecify.annotations.NullMarked;
import org.binclass.algorithms.io.PartitionWriter;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.components.partition.Partition;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.help.HelpSupport;

/**
 * Cut / Interval Analysis display — trims/partitions two user-provided
 * partitions via interval intersection strategies. Unlike the classifier
 * displays this view takes three files at once: two partitions plus one shared
 * header, rather than a single filebase, and it does not run a background
 * search — the intersection is computed synchronously on the UI thread.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §16: owns a
 * {@link CutViewModel}, binds its components to the VM's signals once, forwards
 * user actions as commands, and reacts to results through the view model's
 * result signal. The compute is synchronous, so no EventBus wiring or
 * background executor is needed — updating a signal here rebuilds the bound
 * component automatically.
 * </p>
 */
@NullMarked
@Route("cut")
@Menu(title = "Cut / Interval", order = 14, icon = "vaadin:scissors")
public class RouteCutView extends VerticalLayout {

    private final transient CutViewModel viewModel = new CutViewModel();

    private final FormLayout paramsForm = new FormLayout();
    private final Upload uploader = new Upload(createUploadHandler());
    private final Checkbox relativeIntField = new Checkbox();
    private final Checkbox minimalIntField = new Checkbox();
    private final Checkbox maximalIntField = new Checkbox();
    private final Checkbox analyseStabField = new Checkbox();
    private final IntegerField kStart1Field = new IntegerField();
    private final Checkbox analyseIntField = new Checkbox();
    private final IntegerField kStart2Field = new IntegerField();
    private final NumberField deltaField = new NumberField("delta (-D/-d)");
    private final Button runButton = new Button("Run");
    private final Button newSearchButton = new Button("New search");

    private final Div summaryText = new Div();
    private final DownloadAnchor downloadResult;
    private final Partition partitionView = new Partition();

    public RouteCutView() {
        setId("cut-view");
        summaryText.setId("cut-summary");
        partitionView.setId("partition-view");
        setSpacing(true);
        setPadding(true);

        add(HelpSupport.headerRow("cut", "Cut / Interval Analysis"));
        downloadResult = createDownloadResult();
        buildParamsForm();
        bindSignals();

        add(paramsForm, summaryText, downloadResult, partitionView);
    }

    private void buildParamsForm() {
        paramsForm.setId("cut-params");
        uploader.setId("cut-uploader");
        uploader.setMaxFiles(3);
        uploader.setAcceptedFileExtensions(".partition1", ".partition2",
                ".header", ".hdr");
        Tooltip.forComponent(uploader).setText(
                "Upload exactly three files: one ...partition1, one "
                        + "...partition2 and one shared .header/.hdr file. "
                        + "Selecting all at once is recommended.");

        relativeIntField.setId("relative-int");
        minimalIntField.setId("minimal-int");
        maximalIntField.setId("maximal-int");
        analyseStabField.setId("analyse-stab");
        kStart1Field.setId("kstart-1");
        analyseIntField.setId("analyse-int");
        kStart2Field.setId("kstart-2");
        deltaField.setId("delta");
        runButton.setId("run-cut");
        newSearchButton.setId("new-search");

        relativeIntField.setLabel("relative interval (-r)");
        minimalIntField.setLabel("minimal interval (-s)");
        maximalIntField.setLabel("maximal interval (-m)");
        analyseStabField.setLabel("analyse int stability (-A)");
        analyseIntField.setLabel("analyse int (-a)");
        deltaField.setLabel("delta (-D/-d)");

        kStart1Field.setLabel("kstart (stability)");
        kStart2Field.setLabel("kstart (interval)");

        runButton.setEnabled(true);
        newSearchButton.setEnabled(true);

        paramsForm.add(uploader, relativeIntField, minimalIntField,
                maximalIntField, analyseStabField, kStart1Field,
                analyseIntField,
                kStart2Field, deltaField, runButton, newSearchButton);
        // The uploader spans the full form width so all files sit on one row.
        paramsForm.setColspan(uploader, 2);
    }

    private void bindSignals() {
        relativeIntField.bindValue(viewModel.relativeInt(),
                viewModel.relativeInt()::set);
        minimalIntField.bindValue(viewModel.minimalInt(),
                viewModel.minimalInt()::set);
        maximalIntField.bindValue(viewModel.maximalInt(),
                viewModel.maximalInt()::set);
        analyseStabField.bindValue(viewModel.analyseStab(),
                viewModel.analyseStab()::set);
        kStart1Field.bindValue(viewModel.kStart1(), viewModel.kStart1()::set);
        analyseIntField.bindValue(viewModel.analyseInt(),
                viewModel.analyseInt()::set);
        kStart2Field.bindValue(viewModel.kStart2(), viewModel.kStart2()::set);
        deltaField.bindValue(viewModel.delta(), viewModel.delta()::set);

        uploader.addAllFinishedListener(_ -> viewModel.uploadValid().update(
                _ -> memoryBuffer().validateCompare()));

        runButton.setEnabled(true);
        runButton.bindEnabled(viewModel.canRun());
        runButton.addClickListener(_ -> {
            viewModel.run();
            showParseErrorIfNeeded();
        });
        newSearchButton.addClickListener(_ -> viewModel.reset());

        partitionView.bindPartitionModel(viewModel.partitionModel());

        // Re-render the summary text whenever a result arrives.
        Signal.effect(this, () -> {
            String text = viewModel.summaryText().get();
            if (text == null || text.isBlank()) {
                summaryText.setText("");
            } else {
                summaryText
                        .setText(Jsoup.parseBodyFragment(text).body().text());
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

    /**
     * Returns the download control for the intersection partition, built lazily
     * so it exists before any result arrives and stays disabled until one does.
     * The anchor streams the serialized partition in memory via
     * {@link PartitionWriter#toBytes(org.binclass.algorithms.core.Partition)},
     * so no temp file is written.
     */
    private DownloadAnchor createDownloadResult() {
        DownloadAnchor download = new DownloadAnchor("Download partition",
                () -> {
                    org.binclass.algorithms.core.Partition partition = viewModel
                            .result().peek();
                    return partition == null ? new byte[0]
                            : PartitionWriter.toBytes(partition);
                });
        download.setDownloadFileName("cut.partition");
        download.setId("cut-download");
        download.setEnabled(true);
        return download;
    }
}

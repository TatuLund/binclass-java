/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.centroid;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.router.Menu;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.streams.UploadHandler;
import com.vaadin.flow.signals.Signal;
import org.jsoup.Jsoup;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.RunSearchBar;
import org.binclass.ui.help.HelpSupport;
import org.binclass.ui.tools.centroid.CentroidViewModel.RowLabel;

/**
 * Centroid Manager display — computes centroids from an uploaded
 * {@code .partition} file plus its shared header (per-bit frequency average),
 * optionally rounded with {@code -R}. Unlike the classifier displays the view
 * takes two files at once and does not run a background search — centroids are
 * recomputed in memory and shown in a probability grid with a download anchor.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §11.5: owns a
 * {@link CentroidViewModel}, binds its components to the VM's signals once,
 * forwards user actions as commands, and reacts to results through the view
 * model's result signal. The compute is synchronous, so no EventBus wiring or
 * background executor is needed — updating a signal here rebuilds the bound
 * component automatically.
 * </p>
 */
@NullMarked
@Route("centroids")
@Menu(title = "Centroids", order = 9, icon = "vaadin:grid")
public class RouteCentroidView extends VerticalLayout {

    /**
     * One probability-grid row: the class label, the dominant vector name
     * carried as a tooltip and the per-bit averages formatted to four decimals.
     */
    record CentroidRow(String label, String dominantName,
            List<String> cells) {
    }

    private final transient CentroidViewModel viewModel = new CentroidViewModel();

    private final FormLayout paramsForm = new FormLayout();
    private final Upload uploader = new Upload(createUploadHandler());
    private final Checkbox roundedField = new Checkbox();
    private final RunSearchBar buttonBar = RunSearchBar.runOnly();
    private final Button runButton = buttonBar.getRunButton();

    private final Div summaryText = new Div();
    private final DownloadAnchor download = new DownloadAnchor(
            "Download centroids", viewModel::centroidBytes);
    private final Grid<CentroidRow> centroidsGrid = new Grid<>();

    public RouteCentroidView() {
        setId("centroid-view");
        summaryText.setId("centroid-summary");
        download.setId("centroids-download");
        centroidsGrid.setId("centroids-grid");
        setSpacing(true);
        setPadding(true);

        add(HelpSupport.headerRow("centroids", "Centroid Manager"),
                buttonBar);
        buildParamsForm();
        buildResults();
        bindSignals();

        add(paramsForm, summaryText, download, centroidsGrid);
    }

    private void buildParamsForm() {
        paramsForm.setWidthFull();
        paramsForm.setAutoResponsive(true);
        paramsForm.setAutoRows(true);
        paramsForm.setLabelsAside(true);
        paramsForm.setId("centroid-params");
        uploader.setId("centroids-uploader");
        uploader.setMaxFiles(2);
        uploader.setAcceptedFileExtensions(".partition", ".header", ".hdr");
        Tooltip.forComponent(uploader).setText(
                "Upload exactly two files: one .partition file and its shared "
                        + ".header/.hdr file. Selecting both at once is recommended.");

        roundedField.setId("rounded-centroids");
        roundedField.setLabel("rounded centroids (-R)");
        roundedField.setTooltipText(
                "When checked, each per-bit frequency average is rounded to "
                        + "0/1 (binary centroids).");
        roundedField.bindValue(viewModel.rounded(),
                viewModel.rounded()::set);

        buttonBar.setId("centroids-actions");
        runButton.setId("run-centroids");
        runButton.addClickListener(_ -> {
            viewModel.run();
            showParseErrorIfNeeded();
        });

        paramsForm.add(uploader, roundedField);
        // The uploader spans the full form width so both files sit on one row.
        uploader.setWidthFull();
        paramsForm.setColspan(uploader, 10);
    }

    private void buildResults() {
        download.setDownloadFileName("centroids.centroids");
        download.setSaveDialog(true);
        // Start disabled: no result exists yet, and the binding in
        // bindSignals() only enables it once centroids are computed (§18.5).
        download.setEnabled(false);

        centroidsGrid.setWidthFull();
    }

    private void bindSignals() {
        uploader.addAllFinishedListener(_ -> viewModel.uploadValid().update(
                _ -> memoryBuffer().validatePartition()));

        runButton.bindEnabled(viewModel.canRun());

        // Surface parse errors as notifications so the user knows they picked
        // the wrong files.
        Signal.effect(this, () -> {
            String error = viewModel.parseError().get();
            if (!error.isBlank()) {
                Notification.show(error);
            }
        });

        // Re-render the summary text and the probability grid whenever a
        // result arrives so both update together.
        Signal.effect(this, () -> {
            InfiniteCentroids current = viewModel.result().get();
            List<RowLabel> labels = viewModel.rowLabels().get();
            renderSummary(current);
            renderGrid(current, labels);
        });

        // The download control is disabled while no result exists and enabled
        // once centroids have been computed (§18.5).
        download.bindEnabled(viewModel.canDownload());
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

    /**
     * Renders the JSoup-sanitized summary line carrying the class count, vector
     * length and rounded flag state, or clears it when no result exists.
     */
    private void renderSummary(@Nullable InfiniteCentroids centroids) {
        if (centroids == null) {
            summaryText.setText("");
            return;
        }
        String text = String.format(Locale.ROOT, "k=%d, vector length=%d, "
                + "rounded=%s", centroids.size(), centroids.get(0).getLength(),
                Boolean.TRUE.equals(viewModel.rounded().peek()) ? "on"
                        : "off");
        // JSoup-sanitized (Agents.md, §18.3) so any markup carried by the
        // formatted text is stripped before rendering.
        summaryText.setText(Jsoup.parseBodyFragment(text).body().text());
    }

    /**
     * Rebuilds the probability grid for the latest result: one leading class
     * label column with the dominant vector name as a cell tooltip, plus one
     * column per bit position whose cell text is the per-bit frequency average
     * formatted {@code %.4f}. Clears both when no result exists.
     */
    private void renderGrid(@Nullable InfiniteCentroids centroids,
            List<RowLabel> labels) {
        centroidsGrid.removeAllColumns();
        centroidsGrid.addColumn(CentroidRow::label)
                .setHeader("Class")
                .setTooltipGenerator(CentroidRow::dominantName);

        List<CentroidRow> rows = new ArrayList<>();
        if (centroids != null) {
            int k = centroids.size();
            int length = centroids.get(0).getLength();
            for (int i = 0; i < k; i++) {
                double[] values = centroids.get(i).getArray();
                List<String> cells = new ArrayList<>(length);
                for (int j = 0; j < length; j++) {
                    cells.add(String.format(Locale.ROOT, "%.4f", values[j]));
                }
                RowLabel label = i < labels.size() ? labels.get(i)
                        : new RowLabel("C" + (i + 1),
                                Integer.toString(i + 1));
                rows.add(new CentroidRow(label.label(), label.dominantName(),
                        cells));
            }
            for (int j = 0; j < length; j++) {
                int bit = j;
                centroidsGrid.addColumn(row -> row.cells().get(bit))
                        .setHeader(Integer.toString(bit + 1));
            }
        }
        centroidsGrid.setItems(rows);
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

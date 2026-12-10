/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.function;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;

import com.vaadin.flow.component.DetachEvent;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.H4;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.progressbar.ProgressBar;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.server.streams.UploadHandler;
import com.vaadin.flow.router.Menu;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.signals.Signal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.info.InfoFunctions.FunctionResult;
import org.binclass.algorithms.info.InfoFunctions.FunctionRow;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.components.graph.Graph;
import org.binclass.components.graph.GraphModel;
import org.binclass.ui.help.HelpSupport;

/**
 * Function Plot display — renders SC (and Shannon entropy) as a function of k
 * from a {@code .centroids} file. Input is provided through an {@code Upload}
 * of three files (centroid log, header, data) rather than a single filebase
 * string; the upload set is validated before *Run* enables.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §13: owns a
 * {@link FunctionViewModel}, binds its components to the VM's signals once,
 * forwards user actions as commands, and reacts to results through the view
 * model's result signal. The computation runs on the VM's executor and posts
 * progress/completion events, like the classifier displays. Results render as
 * one {@link Graph} per measure inside a responsive CSS Grid, a data table
 * ({@link Grid} over formatted, in-memory rows) and a CSV download.
 * </p>
 */
@NullMarked
@Route("function")
@Menu(title = "Function Plot", order = 11, icon = "vaadin:chart-line")
public class RouteFunctionView extends VerticalLayout {

    private final transient FunctionViewModel viewModel = new FunctionViewModel();

    private final FormLayout paramsForm = new FormLayout();
    private final Upload uploader = new Upload(createUploadHandler());
    private final Checkbox classWeightsField = new Checkbox();
    private final Select<FunctionDistanceType> distanceTypeSelect = new Select<>();
    private final Button runButton = new Button("Run");
    private final Button newSearchButton = new Button("New search");

    private final ProgressBar progressBar = new ProgressBar();
    private final Div statusText = new Div();
    private final Div graphGrid = new Div();
    private final Graph scUniformGraph = new Graph();
    private final Graph scJeffreysGraph = new Graph();
    private final Graph shannonGraph = new Graph();
    private final Graph codelengthGraph = new Graph();
    private final Grid<FunctionViewTranslator.FunctionTableRow> tableGrid = new Grid<>();
    private final DownloadAnchor downloadAnchor;

    public RouteFunctionView() {
        setId("function-view");
        setSpacing(true);
        setPadding(true);

        downloadAnchor = createDownloadAnchor();
        buildParamsForm();
        buildResults();
        bindSignals();

        add(HelpSupport.headerRow("function", "Function Plot"), paramsForm,
                progressBar, statusText, graphGrid, tableGrid,
                downloadAnchor);
    }

    private void buildParamsForm() {
        paramsForm.setId("function-params");
        uploader.setId("function-uploader");
        uploader.setMaxFiles(3);
        uploader.setAcceptedFileExtensions(".centroids", ".header", ".hdr",
                ".data", ".dat");
        Tooltip.forComponent(uploader).setText(
                "Upload exactly three files: one .centroids or .centroids.log "
                        + "centroid log, one .header/.hdr file and one "
                        + ".data/.dat file. Selecting all three at once is "
                        + "recommended.");

        classWeightsField.setId("class-weights");
        classWeightsField.setLabel("class weights (-w)");
        classWeightsField.setTooltipText(
                "When checked, weighted codelength is used for assignment "
                        + "and scoring (-w).");
        classWeightsField.bindValue(viewModel.classWeights(),
                viewModel.classWeights()::set);

        distanceTypeSelect.setId("distance-type");
        distanceTypeSelect.setItems(FunctionDistanceType.values());
        distanceTypeSelect.setValue(viewModel.distanceType().peek());
        distanceTypeSelect.setLabel("distance type (-f)");
        distanceTypeSelect.setTooltipText(
                "Distance metric used for nearest-centroid assignment; "
                        + "the default (5) matches the CLI's codelength "
                        + "L1 hybrid.");
        distanceTypeSelect.bindValue(viewModel.distanceType(),
                viewModel.distanceType()::set);

        runButton.setId("run-function");
        runButton.bindEnabled(viewModel.canRun());
        runButton.addClickListener(_ -> {
            viewModel.run();
            showParseErrorIfNeeded();
        });

        newSearchButton.setId("new-search-function");
        newSearchButton.addClickListener(_ -> viewModel.reset());

        paramsForm.add(uploader, classWeightsField, distanceTypeSelect,
                runButton, newSearchButton);
        // The uploader spans the full form width so all files sit on one row.
        paramsForm.setColspan(uploader, 2);
    }

    private void buildResults() {
        progressBar.setId("function-progress");
        progressBar.setMin(0.0);
        progressBar.setMax(1.0);

        statusText.setId("function-status");

        // One graph per measure inside a responsive CSS Grid (see
        // styles.css): one per row on narrow screens, two per row on wide
        // ones.
        graphGrid.setId("function-graphs");
        graphGrid.addClassName("function-graph-grid");
        scUniformGraph.setId("graph-sc-uniform");
        scJeffreysGraph.setId("graph-sc-jeffreys");
        shannonGraph.setId("graph-shannon");
        codelengthGraph.setId("graph-codelength");

        // Label each series with its own measure name instead of the SC
        // default so tooltips, scale labels and annotations are correct, and
        // give the non-SC charts a truthful y-axis title.
        shannonGraph.setValueLabel("Shannon");
        shannonGraph.setYAxisTitle("Shannon entropy");
        codelengthGraph.setValueLabel("Codelength");
        codelengthGraph.setYAxisTitle("Average codelength");
        // Codelength decreases monotonically towards its last k, so its
        // global minimum (the right endpoint) carries no classification
        // signal — suppress the minimum knob and its annotations there.
        codelengthGraph.setShowMinimum(false);

        graphGrid.add(graphCard("SC (uniform)", scUniformGraph),
                graphCard("SC (Jeffreys)", scJeffreysGraph),
                graphCard("Shannon entropy", shannonGraph),
                graphCard("Codelength", codelengthGraph));

        tableGrid.setId("function-table");
        tableGrid.setSizeFull();
        tableGrid.addColumn(FunctionViewTranslator.FunctionTableRow::k)
                .setHeader("k");
        tableGrid
                .addColumn(FunctionViewTranslator.FunctionTableRow::scUniform)
                .setHeader("SC (uniform)");
        tableGrid
                .addColumn(FunctionViewTranslator.FunctionTableRow::scJeffreys)
                .setHeader("SC (Jeffreys)");
        tableGrid
                .addColumn(
                        FunctionViewTranslator.FunctionTableRow::shannonEntropy)
                .setHeader("Shannon entropy");
        tableGrid
                .addColumn(
                        FunctionViewTranslator.FunctionTableRow::averageCodelength)
                .setHeader("Codelength");
    }

    /**
     * Wraps one measure's graph with a caption inside a card Div.
     */
    private static Div graphCard(String caption, Graph graph) {
        Div card = new Div(new H4(caption), graph);
        card.addClassName("function-graph-card");
        return card;
    }

    private DownloadAnchor createDownloadAnchor() {
        // Capture the end user's locale once, while the view is constructed
        // inside their HTTP request, so the CSV follows the client's
        // separators (e.g. ';'-delimited cells for a Finnish browser) even
        // when the server JVM runs under a different default locale.
        Locale csvLocale = FunctionViewTranslator.userLocale();
        DownloadAnchor anchor = new DownloadAnchor("Download CSV",
                () -> viewModel.csvBytes(csvLocale));
        anchor.setId("function-download");
        anchor.setDownloadFileName("function.csv");
        anchor.setSaveDialog(true);
        return anchor;
    }

    private void bindSignals() {
        // The progress bar advances in response to the per-record progress
        // events the run posts.
        statusText.bindText(viewModel.statusText());
        progressBar.bindValue(viewModel.progress());

        // Surface parse errors as notifications so the user knows they picked
        // the wrong files.
        Signal.effect(this, () -> {
            String error = viewModel.parseError().get();
            if (!error.isBlank()) {
                Notification.show(error);
            }
        });

        // Re-render the graphs and the data table whenever a result arrives.
        Signal.effect(this, () -> {
            FunctionResult current = viewModel.result().get();
            renderResult(current);
        });

        // The download control is disabled while running and enabled once a
        // result exists (§18.5).
        downloadAnchor.bindEnabled(viewModel.canDownload());

        viewModel.register();
    }

    @Override
    protected void onDetach(DetachEvent detachEvent) {
        super.onDetach(detachEvent);
        viewModel.cancel();
        viewModel.unregister();
    }

    /**
     * Renders the latest result into the four graphs and the data table. Each
     * measure maps to its own {@link Graph}; non-finite values are dropped by
     * the translator.
     */
    private void renderResult(@Nullable FunctionResult result) {
        if (result == null) {
            scUniformGraph.setData(GraphModel.empty());
            scJeffreysGraph.setData(GraphModel.empty());
            shannonGraph.setData(GraphModel.empty());
            codelengthGraph.setData(GraphModel.empty());
            tableGrid.setItems(List.of());
            return;
        }

        scUniformGraph.setData(FunctionViewTranslator.toGraphModel(result,
                FunctionRow::scUniform));
        scJeffreysGraph.setData(FunctionViewTranslator.toGraphModel(result,
                FunctionRow::scJeffreys));
        shannonGraph.setData(FunctionViewTranslator.toGraphModel(result,
                FunctionRow::shannonEntropy));
        codelengthGraph.setData(FunctionViewTranslator.toGraphModel(result,
                FunctionRow::averageCodelength));

        tableGrid.setItems(FunctionViewTranslator.toTableRowList(result));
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
                viewModel.memoryBuffer().receiveBytes(event.getFileName(),
                        in.readAllBytes());
                viewModel.refreshUpload();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }
}

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.mixture;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;

import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.card.Card;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.DetachEvent;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.H3;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.Scroller;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.progressbar.ProgressBar;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.server.streams.UploadHandler;
import com.vaadin.flow.component.tabs.TabSheet;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.router.BeforeLeaveEvent;
import com.vaadin.flow.router.BeforeLeaveObserver;
import com.vaadin.flow.router.Menu;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.shared.Registration;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.io.CentroidWriter;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.components.partition.Centroid;
import org.binclass.components.partition.CentroidData;
import org.binclass.components.partition.Partition;
import org.binclass.components.report.ReportComponent;
import org.binclass.components.tree.Tree;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.UploadedDataLoader;
import org.binclass.ui.classify.ReportTab;
import org.binclass.ui.help.HelpSupport;

/**
 * Mixture Classifier / EM display — fits a Gaussian-mixture-like (Bernoulli)
 * model via the Expectation-Maximization algorithm and returns fitted
 * centroids. Mirrors {@link RouteSemiCumulativeView} but exposes only the flags
 * that matter for EM fitting: {@code -E}, {@code -k} and {@code -s}.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §1.6: owns a
 * {@link MixtureViewModel}, binds its components to the VM's signals once,
 * forwards user actions as commands, and reacts to events through the VM's
 * listener. The view does not populate models or handle fit lifecycle itself —
 * updating a signal in the VM rebuilds the bound component automatically.
 */
@NullMarked
@Route("mixture")
@Menu(title = "Mixture (EM)", order = 7, icon = "vaadin:flask")
public class RouteMixtureView extends VerticalLayout
        implements BeforeLeaveObserver {

    private final MixtureViewModel viewModel = new MixtureViewModel();

    private final FormLayout paramsForm = new FormLayout();
    private final MultiFileMemoryBuffer memoryBuffer = new MultiFileMemoryBuffer();
    private final Upload uploader = new Upload(createUploadHandler());
    private final NumberField epsilonField = new NumberField("epsilon (-E)");
    private final IntegerField mixtureClassesField = new IntegerField(
            "mixture-classes (-k)");
    private final IntegerField sampleMixtureField = new IntegerField(
            "sample-mixture (-s)");
    private final Checkbox jeffreysPriorField = new Checkbox(
            "jeffreys-prior");
    private final Button runButton = new Button("Run");
    private final Button newSearchButton = new Button("New search");

    private final TabSheet mixTabs = new TabSheet();
    private final Card searchCard = new Card();
    // Range [0, 1] so the view model's fractional progress maps directly to a
    // percentage; setValue(1.0) shows a full bar on completion.
    private final ProgressBar progress = new ProgressBar(0, 1);
    private final Div statusText = new Div();
    private final VerticalLayout summaryContent = new VerticalLayout();
    private final Partition partitionView = new Partition();
    private final VerticalLayout centroidView = new VerticalLayout();
    private final ReportComponent reportComponent = new ReportComponent();
    private final Tree dendrogram = new Tree();
    private final Button generateTreeButton = new Button("Generate dendrogram");
    private final Scroller dendrogramScroller = new Scroller();

    // Download controls for the fitted centroids, shown once a fit completes.
    // Built lazily so they only exist after a result.
    private DownloadAnchor centroidsDownload;
    private HorizontalLayout downloadControls;

    @Nullable
    private Registration unregisterRegistration;

    @Nullable
    private Registration reportBinding;

    @SuppressWarnings("null")
    public RouteMixtureView() {
        setId("mixture-view");
        setSpacing(true);
        setPadding(true);
        setSizeFull();

        buildParamsForm();
        buildTabs();

        add(HelpSupport.headerRow("mixture", "Mixture Classifier"),
                paramsForm, mixTabs);

        // Bind signals to components.
        runButton.setEnabled(true);
        runButton.bindEnabled(viewModel.canRun());
        partitionView.setId("partition-view");
        partitionView.bindPartitionModel(viewModel.partitionModel());
        centroidView.setId("centroid-view");
        reportComponent.setId("report-component-mixture");
        reportBinding = ReportTab.bind(reportComponent,
                viewModel.partitionModel());

        // Rebuild the fitted-centroid view whenever a result arrives. One
        // Centroid is rendered per mixture component, mirroring how the
        // Partition tab shows one centroid per cluster.
        Signal.effect(this, () -> {
            renderCentroids(viewModel.centroids().get());
        });

        generateTreeButton.setEnabled(true);
        generateTreeButton.setId("generate-tree-mixture");
        generateTreeButton.bindEnabled(viewModel.canGenerateTree());
        generateTreeButton.addClickListener(_ -> viewModel.generateTree());
        dendrogram.setId("dendrogram-mixture");
        dendrogram.bindModel(viewModel.treeModel());

        progress.bindValue(viewModel.progress());
        Signal.effect(progress,
                () -> progress.setIndeterminate(
                        viewModel.progressIndeterminate().get()));
        statusText.bindText(viewModel.statusText());

        // Refresh the download controls whenever a result appears or is
        // cleared.
        Signal.effect(this, () -> {
            viewModel.resultAvailable().get();
            refreshDownloadState();
        });

        memoryBuffer.setOnReady(this::loadUploadedData);
        uploader.addAllFinishedListener(_ -> viewModel.uploadValid()
                .update(v -> memoryBuffer.validate()));

        runButton.addClickListener(_ -> {
            viewModel.setForm(buildForm());
            viewModel.run();
            renderSummary();
            paramsForm.setVisible(false);
            mixTabs.setVisible(true);
        });
        newSearchButton.addClickListener(_ -> {
            viewModel.cancel();
            paramsForm.setVisible(true);
            mixTabs.setVisible(false);
        });

        viewModel.register();
        unregisterRegistration = viewModel::unregister;
    }

    @Override
    public void beforeLeave(BeforeLeaveEvent event) {
        if (!viewModel.running().peek()) {
            return;
        }

        BeforeLeaveEvent.ContinueNavigationAction action = event
                .postpone();
        ConfirmDialog dialog = new ConfirmDialog();
        dialog.setHeader("Fit in progress");
        dialog.setText(
                "An EM fit is still running. Cancel it and navigate away?");
        dialog.setConfirmText("Cancel fit");
        dialog.setConfirmButtonTheme("error primary");
        dialog.setCancelable(true);
        dialog.addConfirmListener(_ -> {
            viewModel.cancel();
            action.proceed();
        });
        dialog.addCancelListener(_ -> action.cancel());
        dialog.open();
    }

    private void buildParamsForm() {
        paramsForm.setId("mixture-params");
        uploader.setId("uploader-mixture");
        uploader.setMaxFiles(2);
        uploader.setAcceptedFileExtensions(".data", ".hdr", ".header");
        Tooltip.forComponent(uploader).setText(
                "Upload exactly two files: one .data file and one .header file. "
                        + "Selecting both at once is recommended.");
        epsilonField.setId("epsilon");
        mixtureClassesField.setId("mixture-classes");
        sampleMixtureField.setId("sample-mixture");
        jeffreysPriorField.setId("jeffreys-prior");
        runButton.setId("run-mixture");
        newSearchButton.setId("new-search");

        epsilonField.setLabel("epsilon (-E)");
        epsilonField.setTooltipText(
                "Convergence threshold in the open interval (0, 0.5).");
        mixtureClassesField.setLabel("mixture-classes (-k)");
        mixtureClassesField.setTooltipText(
                "Number of mixture components (clusters) produced by the EM "
                        + "fit, same meaning as the C -k flag.");
        mixtureClassesField.setMin(1);
        sampleMixtureField.setLabel("sample-mixture (-s)");
        sampleMixtureField.setTooltipText(
                "Number of EM repetitions; the fit with the highest "
                        + "likelihood is kept (defaults to 2).");
        sampleMixtureField.setMin(1);
        jeffreysPriorField.setLabel("jeffreys-prior (-J)");
        jeffreysPriorField.setTooltipText(
                "Use Jeffreys prior for stochastic complexity.");

        // Bind each field two-way to its view-model signal so edits update the
        // source of truth directly. The signals already hold default values,
        // and
        // bindValue propagates those initial values onto the fields on bind.
        epsilonField.bindValue(viewModel.epsilon(), viewModel.epsilon()::set);
        mixtureClassesField.bindValue(viewModel.mixtureClasses(),
                viewModel.mixtureClasses()::set);
        sampleMixtureField.bindValue(viewModel.sampleMixture(),
                viewModel.sampleMixture()::set);
        jeffreysPriorField.bindValue(viewModel.jeffreysPrior(),
                viewModel.jeffreysPrior()::set);

        paramsForm.add(uploader, epsilonField, mixtureClassesField,
                sampleMixtureField, jeffreysPriorField, runButton);

        paramsForm.setColspan(uploader, 3);
    }

    private void buildTabs() {
        mixTabs.setId("mixture-tabs");
        mixTabs.setWidthFull();

        searchCard.setId("search-panel-mixture");
        progress.setId("mixture-progress");
        statusText.setId("mixture-status");
        centroidView.setId("centroid-view");
        reportComponent.setId("report-component-mixture");
        dendrogramScroller.setId("mixture-dendrogram-scroller");

        buildDownloadControls();

        HorizontalLayout searchPanel = new HorizontalLayout(
                new VerticalLayout(progress, statusText),
                downloadControls);
        searchCard.add(searchPanel);
        mixTabs.add("Search", searchCard);
        // Partition tab shows the fitted partition (one cluster per component)
        // plus the per-component centroids below it.
        VerticalLayout partitionContent = new VerticalLayout(partitionView,
                centroidView);
        partitionContent.setSpacing(true);
        partitionContent.setSizeFull();
        mixTabs.add("Partition", partitionContent);
        mixTabs.add("Report", reportComponent);

        VerticalLayout dendrogramPanel = new VerticalLayout(
                generateTreeButton, dendrogram);
        dendrogramPanel.setSpacing(true);
        dendrogramScroller.setContent(dendrogramPanel);
        mixTabs.add("Dendrogram", dendrogramScroller);
        mixTabs.add("Summary", summaryContent);

        renderSummary();
    }

    /**
     * Builds a {@link MixtureParametersForm} snapshot from the current field
     * values. Read outside a reactive context (called from the constructor and
     * click handlers), so wrap the computed read in Signal.untracked.
     */
    @SuppressWarnings("null")
    private MixtureParametersForm buildForm() {
        return Signal.untracked(() -> viewModel.parameters().get());
    }

    /**
     * Populates the run-summary tab with the configuration resolved from the
     * form, plus a button that returns to the parameter form.
     */
    @SuppressWarnings("null")
    private void renderSummary() {
        summaryContent.removeAll();
        summaryContent.add(new H3("Run summary"));

        // The constructor already attaches the single "New search" handler,
        // which cancels the in-flight future and returns to the parameter form.
        // Adding another listener here would accumulate across runs and leave a
        // copy that does not cancel the future, so reuse the existing button.
        summaryContent.add(newSearchButton);

        MixtureParametersForm form = buildForm();
        addSummaryRow("epsilon (-E)", formatDouble(form.epsilon()));
        addSummaryRow("mixture-classes (-k)",
                Integer.toString(form.mixtureClasses()));
        addSummaryRow("sample-mixture (-s)",
                Integer.toString(form.sampleMixture()));
        addSummaryRow("jeffreys-prior (-J)",
                Boolean.toString(form.jeffreysPrior()));
    }

    @SuppressWarnings("null")
    private static String formatDouble(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    private void addSummaryRow(String label, String value) {
        Div row = new Div();
        Span labelSpan = new Span(label + ": ");
        labelSpan.getElement().setAttribute(
                "style",
                "font-weight:bold;margin-right:0.5em;");
        row.add(labelSpan, new Span(value));
        summaryContent.add(row);
    }

    /**
     * Renders one {@link Centroid} per fitted mixture component into the
     * centroid area of the Partition tab. Called reactively whenever the view
     * model publishes a new fit; a null result clears the area so it stays
     * unpopulated before a run.
     */
    private void renderCentroids(@Nullable InfiniteCentroids centroids) {
        centroidView.removeAll();
        if (centroids == null) {
            return;
        }
        for (int i = 0; i < centroids.size(); i++) {
            Centroid c = new Centroid();
            c.setId("centroid-view-" + i);
            c.setData(new CentroidData(centroids.get(i).getEl()));
            centroidView.add(c);
        }
    }

    /**
     * Builds the centroids download control shown on the Search tab once a fit
     * completes. Streams its content in memory from the centroid writer, so no
     * temp file is written to disk. The control stays disabled until
     * {@link #refreshDownloadState()} runs after a result arrives.
     */
    private void buildDownloadControls() {
        if (downloadControls != null) {
            return;
        }

        String base = downloadFileName();
        centroidsDownload = new DownloadAnchor("Download centroids", () -> {
            InfiniteCentroids c = viewModel.bestCentroids();
            return c == null ? new byte[0] : CentroidWriter.toBytes(c);
        });
        centroidsDownload.setDownloadFileName(base + ".centroids");
        centroidsDownload.setId("mixture-centroids-download");

        downloadControls = new HorizontalLayout(centroidsDownload);
        downloadControls.setVisible(false);
    }

    /**
     * Refreshes the download controls' visibility and enabled state after a
     * result arrives. The control appears only when a fit has completed; it
     * stays disabled until then.
     */
    private void refreshDownloadState() {
        if (downloadControls == null) {
            buildDownloadControls();
        }
        boolean available = viewModel.resultAvailable().peek();
        downloadControls.setVisible(available);
        if (centroidsDownload != null) {
            centroidsDownload.setEnabled(available);
        }
    }

    /**
     * Derives a download file base name from the loaded vectors, falling back
     * to "binclass" when none are loaded yet.
     */
    private String downloadFileName() {
        String header = memoryBuffer.getHeader();
        if (!header.isBlank()) {
            String firstLine = header.lines().findFirst().orElse("");
            String base = firstLine.trim().replaceAll("\\s+", "_");
            if (!base.isBlank()) {
                return base;
            }
        }
        return "binclass";
    }

    /**
     * Builds the {@link UploadHandler} that buffers each uploaded file's bytes
     * so the view can pair the header and data files before parsing. Replaces
     * the deprecated {@code Receiver}-based upload constructor.
     */
    @SuppressWarnings("null")
    private UploadHandler createUploadHandler() {
        return event -> {
            try (InputStream in = event.getInputStream()) {
                memoryBuffer.receiveBytes(event.getFileName(),
                        in.readAllBytes());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    private void loadUploadedData() {
        try {
            String header = memoryBuffer.getHeader();
            List<String> lines = memoryBuffer.getDataLines();
            var vectorSet = UploadedDataLoader.load(header, lines);
            viewModel.setData(vectorSet);
        } catch (Exception e) {
            statusText.setText("Upload failed: " + e.getMessage());
        }
    }

    @Override
    protected void onDetach(DetachEvent detachEvent) {
        super.onDetach(detachEvent);
        if (unregisterRegistration != null) {
            unregisterRegistration.remove();
            unregisterRegistration = null;
        }
        if (reportBinding != null) {
            reportBinding.remove();
            reportBinding = null;
        }
        viewModel.cancel();
    }
}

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
import org.binclass.algorithms.io.PartitionWriter;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.components.partition.Partition;
import org.binclass.components.partition.PartitionModel;
import org.binclass.components.report.ReportComponent;
import org.binclass.components.tree.Tree;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.NewSearchSupport;
import org.binclass.ui.RunSearchBar;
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
    private final RunSearchBar buttonBar = RunSearchBar.withNewSearch();
    private final Button runButton = buttonBar.getRunButton();
    private final Button newSearchButton = buttonBar.getNewSearchButton();

    private final TabSheet mixTabs = new TabSheet();
    private final Card searchCard = new Card();
    // Range [0, 1] so the view model's fractional progress maps directly to a
    // percentage; setValue(1.0) shows a full bar on completion.
    private final ProgressBar progress = new ProgressBar(0, 1);
    private final Div statusText = new Div();
    private final VerticalLayout summaryContent = new VerticalLayout();
    private final Partition partitionView = new Partition();
    private final ReportComponent reportComponent = new ReportComponent();
    private final Tree dendrogram = new Tree();
    private final Button generateTreeButton = new Button("Generate dendrogram");
    private final Scroller dendrogramScroller = new Scroller();

    // Download controls for the fitted partition and centroids, shown once a
    // fit completes. Built lazily so they only exist after a result.
    private DownloadAnchor partitionDownload;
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
                buttonBar, paramsForm, mixTabs);

        // Bind signals to components.
        runButton.setEnabled(true);
        runButton.bindEnabled(viewModel.canRun());
        partitionView.setId("partition-view");
        partitionView.bindPartitionModel(viewModel.partitionModel());
        reportComponent.setId("report-component-mixture");
        reportBinding = ReportTab.bind(reportComponent,
                viewModel.partitionModel());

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
        // Cancelling an in-flight long fit is destructive, so New search
        // routes through the shared confirmation guard; an idle reset skips
        // the dialog.
        newSearchButton.addClickListener(_ -> NewSearchSupport.confirmNewSearch(
                viewModel.running(), "The mixture fit", this::resetToForm));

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
        paramsForm.setWidthFull();
        paramsForm.setAutoResponsive(true);
        paramsForm.setAutoRows(true);
        paramsForm.setLabelsAside(true);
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
        buttonBar.setId("mixture-actions");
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
                sampleMixtureField, jeffreysPriorField);

        uploader.setWidthFull();
        paramsForm.setColspan(uploader, 10);
    }

    private void buildTabs() {
        mixTabs.setId("mixture-tabs");
        mixTabs.setWidthFull();

        searchCard.setId("search-panel-mixture");
        progress.setId("mixture-progress");
        statusText.setId("mixture-status");
        reportComponent.setId("report-component-mixture");
        dendrogramScroller.setId("mixture-dendrogram-scroller");
        dendrogramScroller.addClassName("dendrogram-scroll");

        buildDownloadControls();

        HorizontalLayout searchPanel = new HorizontalLayout(
                new VerticalLayout(progress, statusText),
                downloadControls);
        searchCard.add(searchPanel);
        mixTabs.add("Search", searchCard);
        // The Partition component renders the fitted partition (one cluster
        // per mixture component), including each cluster's members, so no
        // separate standalone centroid view is needed.
        mixTabs.add("Partition", partitionView);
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

    /** Restores the fully initial state used by the New search action. */
    private void resetToForm() {
        // Back to a fully initial state: drop the uploaded file chips and
        // their buffered bytes, then restore the form defaults.
        uploader.clearFileList();
        memoryBuffer.clear();
        viewModel.reset();
        paramsForm.setVisible(true);
        mixTabs.setVisible(false);
    }

    /**
     * Populates the run-summary tab with the configuration resolved from the
     * form. The New search action lives in the shared action bar below the
     * header instead of inside the summary.
     */
    @SuppressWarnings("null")
    private void renderSummary() {
        summaryContent.removeAll();
        summaryContent.add(new H3("Run summary"));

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
     * Builds the partition and centroids download controls shown on the Search
     * tab once a fit completes. Each control streams its content in memory from
     * the algorithm writers, so no temp file is written to disk. The controls
     * stay disabled until {@link #refreshDownloadState()} runs after a result
     * arrives. The partition download is the more relevant of the two here: the
     * EM partition cannot be reproduced by a later GLA search.
     */
    private void buildDownloadControls() {
        if (downloadControls != null) {
            return;
        }

        String base = downloadFileName();
        partitionDownload = new DownloadAnchor("Download partition", () -> {
            PartitionModel model = viewModel.partitionModel().peek();
            return model == null ? new byte[0]
                    : PartitionWriter.toBytes(ReportTab.toPartition(model));
        });
        partitionDownload.setDownloadFileName(base + ".partition");
        partitionDownload.setId("mixture-partition-download");

        centroidsDownload = new DownloadAnchor("Download centroids", () -> {
            InfiniteCentroids c = viewModel.bestCentroids();
            return c == null ? new byte[0] : CentroidWriter.toBytes(c);
        });
        centroidsDownload.setDownloadFileName(base + ".centroids");
        centroidsDownload.setId("mixture-centroids-download");

        downloadControls = new HorizontalLayout(partitionDownload,
                centroidsDownload);
        downloadControls.setVisible(false);
    }

    /**
     * Refreshes the download controls' visibility and enabled state after a
     * result arrives. The controls appear only when a fit has completed; they
     * stay disabled until then.
     */
    private void refreshDownloadState() {
        if (downloadControls == null) {
            buildDownloadControls();
        }
        boolean available = viewModel.resultAvailable().peek();
        downloadControls.setVisible(available);
        if (partitionDownload != null) {
            partitionDownload.setEnabled(available);
        }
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
            // text is signal-bound (bindText), so the backing signal must be
            // updated — a direct setText throws BindingActiveException.
            viewModel.statusText().set("Upload failed: " + e.getMessage());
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

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.identify;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;

import com.vaadin.flow.component.DetachEvent;
import com.vaadin.flow.component.accordion.Accordion;
import com.vaadin.flow.component.accordion.AccordionPanel;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.orderedlayout.Scroller;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.component.tabs.TabSheet;
import com.vaadin.flow.component.textfield.NumberField;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.server.streams.UploadHandler;
import com.vaadin.flow.router.Menu;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.shared.Registration;
import org.jsoup.Jsoup;
import org.jspecify.annotations.NullMarked;
import org.binclass.algorithms.io.PartitionWriter;
import org.binclass.components.download.DownloadAnchor;
import org.binclass.components.partition.Partition;
import org.binclass.components.report.ReportComponent;
import org.binclass.components.tree.Tree;
import org.binclass.ui.RunSearchBar;
import org.binclass.ui.classify.ReportTab;
import org.binclass.ui.help.HelpSupport;

/**
 * Identify nearest centroid display — classifies a fresh set of vectors against
 * an existing centroid model (no search). Input is provided through an
 * {@code Upload} of three files (header, data, centroids) rather than filebase
 * {@code TextField}s; when the centroid log carries more than one centroid set,
 * a {@code k} select becomes enabled listing the available cluster counts and
 * the chosen {@code k} is validated against the sets present in the file.
 * <p>
 * The display is organised as an accordion with a Parameters panel and a
 * Results panel: clicking Run collapses the form and opens the Results panel;
 * New search flips back to the Parameters panel.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §8: owns an
 * {@link IdentifyViewModel}, binds its components to the VM's signals once,
 * forwards user actions as commands, and reacts to results through the view
 * model's result signals. The classify compute is synchronous, so no EventBus
 * wiring is needed; only the optional dendrogram generation runs on the view
 * model's executor.
 * </p>
 */
@NullMarked
@Route("identify")
@Menu(title = "Identify", order = 6, icon = "vaadin:eye")
public class RouteIdentifyView extends VerticalLayout {

    private final transient IdentifyViewModel viewModel = new IdentifyViewModel();

    private final FormLayout paramsForm = new FormLayout();
    private final Upload uploader = new Upload(createUploadHandler());
    private final Select<Integer> kSelect = new Select<>();
    private final NumberField epsilonField = new NumberField();
    private final Select<IdentifyDistanceType> distanceTypeSelect = new Select<>();
    private final RunSearchBar buttonBar = RunSearchBar.withNewSearch();
    private final Button runButton = buttonBar.getRunButton();
    private final Button newSearchButton = buttonBar.getNewSearchButton();

    private final Accordion viewAccordion = new Accordion();
    private final TabSheet identifyTabs = new TabSheet();
    private final Partition partitionView = new Partition();
    private final ReportComponent reportComponent = new ReportComponent();
    private final Tree dendrogram = new Tree();
    private final Button generateTreeButton = new Button("Generate dendrogram");
    private final Scroller dendrogramScroller = new Scroller();
    private final DownloadAnchor downloadAnchor;
    private final Div logText = new Div();

    @SuppressWarnings("null")
    private Registration reportBinding;

    @SuppressWarnings("null")
    public RouteIdentifyView() {
        setId("identify-view");
        setSpacing(true);
        setPadding(true);
        setSizeFull();

        downloadAnchor = createDownloadAnchor();
        logText.setId("identify-log");
        buildParamsForm();
        buildTabs();
        bindSignals();
        buildPanels();

        add(HelpSupport.headerRow("identify", "Identify"), buttonBar,
                viewAccordion);
    }

    /**
     * Organises the display as an accordion: panel 0 holds the parameters form
     * (open initially), panel 1 the result tabsheet and run log. Run opens the
     * Results panel, New search returns to the form.
     */
    private void buildPanels() {
        viewAccordion.setId("identify-accordion");
        viewAccordion.setWidthFull();
        viewAccordion.add("Parameters", paramsForm);

        VerticalLayout results = new VerticalLayout(identifyTabs, logText);
        results.setId("identify-results");
        results.addClassName("binclass-results-panel");

        AccordionPanel resultsPanel = viewAccordion.add("Results", results);
        resultsPanel.setId("identify-results-panel");
        resultsPanel.addClassName("binclass-results-panel");

        viewAccordion.open(0);
    }

    private void buildParamsForm() {
        paramsForm.setWidthFull();
        paramsForm.setAutoResponsive(true);
        paramsForm.setAutoRows(true);
        paramsForm.setLabelsAside(true);
        paramsForm.setId("identify-params");
        uploader.setId("identify-uploader");
        uploader.setMaxFiles(3);
        uploader.setAcceptedFileExtensions(".header", ".hdr", ".data", ".dat",
                ".centroids");
        Tooltip.forComponent(uploader).setText(
                "Upload exactly three files: one .header/.hdr file, one "
                        + ".data/.dat file and one .centroids centroid log. "
                        + "Selecting all three at once is recommended.");

        kSelect.setId("identify-k");
        kSelect.setLabel("k (cluster count)");
        kSelect.setItemLabelGenerator(k -> "k = " + k);
        kSelect.setEnabled(false);
        kSelect.setTooltipText(
                "Enabled only when the centroid log holds more than one "
                        + "centroid set; pick the cluster count of the set "
                        + "to classify against.");
        kSelect.bindValue(viewModel.selectedK(), viewModel.selectedK()::set);

        epsilonField.setId("epsilon");
        epsilonField.setLabel("epsilon (-E)");
        epsilonField.setValue(viewModel.epsilon().peek());
        epsilonField.setTooltipText(
                "Tolerance threshold for the Shannon codelength distance "
                        + "comparison, in the open interval (0, 0.5).");
        epsilonField.addValueChangeListener(event -> {
            Double value = event.getValue();
            viewModel.epsilon().set(value);
        });

        distanceTypeSelect.setId("distance-type");
        distanceTypeSelect.setLabel("distance type");
        distanceTypeSelect.setItems(IdentifyDistanceType.values());
        distanceTypeSelect.setValue(IdentifyDistanceType.SHANNON);
        distanceTypeSelect
                .setTooltipText(
                        "Distance metric used to pick the nearest centroid: "
                                + "Shannon codelength, Hamming, or mean "
                                + "squared distance.");
        distanceTypeSelect
                .addValueChangeListener(event -> viewModel.distanceType()
                        .set(event.getValue()));

        buttonBar.setId("identify-actions");
        runButton.setId("run-identify");
        newSearchButton.setId("new-search");

        paramsForm.add(uploader, kSelect, epsilonField, distanceTypeSelect);
        // The uploader spans the full form width so all files sit on one row.
        uploader.setWidthFull();
        paramsForm.setColspan(uploader, 10);
    }

    private void buildTabs() {
        identifyTabs.setId("identify-tabs");
        identifyTabs.setWidthFull();

        partitionView.setId("partition-view");
        reportComponent.setId("report-component-identify");
        generateTreeButton.setId("generate-tree-identify");
        dendrogram.setId("dendrogram-identify");
        dendrogramScroller.setId("identify-dendrogram-scroller");
        dendrogramScroller.addClassName("dendrogram-scroll");

        VerticalLayout partitionTab = new VerticalLayout(partitionView,
                downloadAnchor);
        partitionTab.setSpacing(true);
        identifyTabs.add("Partition", partitionTab);
        identifyTabs.add("Report", reportComponent);

        VerticalLayout dendrogramPanel = new VerticalLayout(
                generateTreeButton, dendrogram);
        dendrogramPanel.setSpacing(true);
        dendrogramScroller.setContent(dendrogramPanel);
        identifyTabs.add("Dendrogram", dendrogramScroller);
    }

    private void bindSignals() {
        partitionView.bindPartitionModel(viewModel.partitionModel());
        reportBinding = ReportTab.bind(reportComponent,
                viewModel.partitionModel());

        // Re-validate the buffered triple after every file finishes so the k
        // selector and the Run gate reflect the current upload.
        uploader.addAllFinishedListener(_ -> viewModel.refreshUpload());

        // The k select lists the cluster counts of the buffered centroid
        // log and is enabled only when the log holds more than one set; a
        // single-set log uses its sole record without user choice.
        Signal.effect(this, () -> {
            List<Integer> ks = viewModel.availableKs().get();
            kSelect.setItems(ks.toArray(Integer[]::new));
            kSelect.setEnabled(ks.size() > 1);
        });

        // Surface the run-block reason as the Run button's tooltip so the
        // user learns why Run is disabled (missing files, unmatched k, …).
        Signal.effect(this, () -> Tooltip.forComponent(runButton)
                .setText(viewModel.canRunReason().get()));

        runButton.bindEnabled(viewModel.canRun());
        runButton.addClickListener(_ -> {
            viewModel.run();
            showParseErrorIfNeeded();
            // Collapse the form and reveal the results panel; the classify
            // compute is synchronous, so the tabs are already rendered when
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

        generateTreeButton.bindEnabled(viewModel.canGenerateTree());
        generateTreeButton.addClickListener(_ -> viewModel.generateTree());
        dendrogram.bindModel(viewModel.treeModel());

        // Surface parse errors as notifications so the user knows they picked
        // the wrong files.
        Signal.effect(this, () -> {
            String error = viewModel.parseError().get();
            if (!error.isBlank()) {
                Notification.show(error);
            }
        });

        // Render the sanitized run log whenever it changes.
        Signal.effect(this, () -> {
            String text = viewModel.log().get();
            logText.setText(text == null || text.isBlank() ? ""
                    : Jsoup.parseBodyFragment(text).body().text());
        });
    }

    /**
     * Returns the download control for the classified partition. The anchor
     * streams the serialized partition in memory via
     * {@link PartitionWriter#toBytes(org.binclass.algorithms.core.Partition)},
     * so no temp file is written; it stays disabled until a result exists.
     */
    private DownloadAnchor createDownloadAnchor() {
        DownloadAnchor anchor = new DownloadAnchor("Download partition", () -> {
            org.binclass.algorithms.core.Partition partition = viewModel
                    .result().peek();
            return partition == null ? new byte[0]
                    : PartitionWriter.toBytes(partition);
        });
        anchor.setDownloadFileName("identify.partition");
        anchor.setId("identify-download");
        anchor.setEnabled(true);
        return anchor;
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
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    @Override
    protected void onDetach(DetachEvent detachEvent) {
        super.onDetach(detachEvent);
        if (reportBinding != null) {
            reportBinding.remove();
            reportBinding = null;
        }
        viewModel.cancel();
    }
}

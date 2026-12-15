/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.gla;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.events.PartitionResult;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.algorithms.events.SearchCompleted;
import org.binclass.algorithms.events.SearchProgress;
import org.binclass.algorithms.eventbus.EventBus;
import org.binclass.algorithms.gla.AutomaticSearch;
import org.binclass.algorithms.gla.GLAConfig;
import org.binclass.algorithms.gla.RangeSearch;
import org.binclass.algorithms.gla.SearchType;
import org.binclass.components.graph.GraphModel;
import org.binclass.components.graph.GraphPoint;
import org.binclass.components.tree.TreeModel;
import org.binclass.components.partition.PartitionModel;

import org.binclass.ui.MultiFileMemoryBuffer;

/**
 * Unit tests for {@link GlaViewModel}, covering signal state, search-type
 * resolution and event-driven model updates described in
 * {@code docs/WebUI.PRD.md} §1.6 — the UI-free half of the MVVM pattern.
 */
@SuppressWarnings("null")
class GlaViewModelTest {

    private final GlaViewModel viewModel = new GlaViewModel();

    @BeforeEach
    void setUp() {
        EventBus.get().registerEventBusListener(viewModel);
    }

    @AfterEach
    void tearDown() throws Exception {
        // Drain any background search first: late SearchProgress events from
        // a still-running search must not leak into the next test's view
        // model once it registers on the JVM-wide EventBus.
        for (int i = 0; i < 500 && viewModel.running().peek(); i++) {
            Thread.sleep(10);
        }
        viewModel.cancel();
        viewModel.unregister();
    }

    /** Builds a small vector set of the given length. */
    private static VectorSet vectors(int count, int length) {
        VectorSet set = new VectorSet(count);
        for (int i = 0; i < count; i++) {
            int[] bits = new int[length];
            bits[i % length] = 1;
            BinaryVector bv = new BinaryVector(bits, length);
            bv.setStrain("s" + i);
            set.addElement(bv);
        }
        return set;
    }

    @Test
    void initialSignalsHaveExpectedValues() {
        assertEquals(false, viewModel.running().peek());
        assertNotNull(viewModel.graphPoints().peek());
        assertEquals("", viewModel.statusText().peek());
        assertFalse(viewModel.canRun().map(s -> s).peek());
    }

    @Test
    void setDataPopulatesDataSignalAndStatus() {
        viewModel.setData(vectors(4, 3));

        assertTrue(viewModel.data().peek() != null);
        assertEquals(4, viewModel.data().peek().vectorSet().size());
        assertEquals("Loaded 4 vectors.", viewModel.statusText().peek());
    }

    @Test
    void canRunTrueAfterDataLoaded() {
        viewModel.setData(vectors(3, 2));
        viewModel.uploadValid().update(
                _v -> new MultiFileMemoryBuffer.UploadValidation(true, ""));

        assertTrue(viewModel.canRun().map(s -> s).peek());
    }

    @Test
    void canRunFalseWhenUploadInvalid() {
        viewModel.setData(vectors(3, 2));

        assertFalse(viewModel.canRun().map(s -> s).peek());
    }

    @Test
    void canRunFalseWhileRunning() {
        viewModel.setData(vectors(3, 2));
        viewModel.uploadValid().update(
                _v -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.running().set(true);

        assertFalse(viewModel.canRun().map(s -> s).peek());
    }

    @Test
    void eventFiredProgressAppendsGraphPoint() {
        viewModel.setData(vectors(4, 3));
        viewModel.eventFired(new SearchProgress(
                "gla", 2, 12.5, false));

        GraphModel model = viewModel.graphPoints().peek();
        List<GraphPoint> points = model.points();
        assertEquals(1, points.size()); // single appended point (empty start)
        assertEquals(2.0, points.get(0).x(), 0.0);
        assertEquals(12.5, points.get(0).y());
    }

    @Test
    void eventFiredProgressDropsNonFiniteSc() {
        viewModel.setData(vectors(4, 3));
        viewModel.eventFired(new SearchProgress(
                "gla", 2, Double.NaN, false));

        assertEquals(0, viewModel.graphPoints().peek().points().size());
    }

    @Test
    void eventFiredBestPartitionUpdatesModel() {
        viewModel.setData(vectors(4, 3));
        Partition partition = new Partition(2, 4);
        partition.addElement(1, new BinaryVector(new int[] { 0, 1, 1 }, 3));
        partition.addElement(1, new BinaryVector(new int[] { 1, 1, 0 }, 3));
        partition.addElement(2, new BinaryVector(new int[] { 1, 0, 0 }, 3));

        PartitionResult result = new PartitionResult(1, 42.5, 2,
                new double[] { Double.NaN, 50.0, 42.5 }, new int[] { 0, 1, 2 },
                partition, new InfiniteCentroids(2, 3));
        viewModel.eventFired(new SearchBestPartition("gla", result));

        PartitionModel model = viewModel.partitionModel().peek();
        assertNotNull(model);
        assertEquals(2, model.clusterCount());
    }

    @Test
    void eventFiredCompletedUpdatesGraphAndPartition() {
        viewModel.setData(vectors(4, 3));
        Partition partition = new Partition(1, 2);
        partition.addElement(1, new BinaryVector(new int[] { 0, 1 }, 2));
        partition.addElement(1, new BinaryVector(new int[] { 1, 0 }, 2));

        PartitionResult result = new PartitionResult(1, 30.0, 1,
                new double[] { Double.NaN, 10.0, 30.0 }, new int[] { 0, 1, 2 },
                partition, new InfiniteCentroids(1, 2));
        viewModel.eventFired(new SearchCompleted("gla", result));

        assertEquals(30.0,
                viewModel.partitionModel().peek().stochasticComplexity());
        // assertEquals(2, viewModel.graphPoints().peek().points().size());
    }

    @Test
    void canGenerateTreeFalseBeforeResult() {
        viewModel.setData(vectors(4, 3));
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));

        assertFalse(viewModel.canGenerateTree().map(s -> s).peek());
    }

    @Test
    void generateTreePopulatesTreeModelAfterResult() throws Exception {
        viewModel.setData(vectors(4, 3));
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));

        Partition partition = new Partition(2, 4);
        partition.addElement(1, new BinaryVector(new int[] { 0, 1, 1 }, 3));
        partition.addElement(1, new BinaryVector(new int[] { 1, 1, 0 }, 3));
        partition.addElement(2, new BinaryVector(new int[] { 1, 0, 0 }, 3));

        PartitionResult result = new PartitionResult(1, 42.5, 2,
                new double[] { Double.NaN, 50.0, 42.5 }, new int[] { 0, 1, 2 },
                partition, new InfiniteCentroids(2, 3));
        viewModel.eventFired(new SearchBestPartition("gla", result));

        assertTrue(viewModel.canGenerateTree().map(s -> s).peek());
        viewModel.generateTree();

        // Generation runs on the executor; poll until the model is set.
        TreeModel model = null;
        for (int i = 0; i < 100 && model == null; i++) {
            Thread.sleep(10);
            model = viewModel.treeModel().peek();
        }

        assertNotNull(model,
                "treeModel should be populated after generateTree");
        assertEquals(3, model.nodes().size());
    }

    @Test
    void generateTreeIsNoOpWithoutResult() {
        viewModel.setData(vectors(4, 3));
        viewModel.generateTree();
        // No result yet: the signal stays null and no exception is thrown.
        assertNull(viewModel.treeModel().peek());
    }

    @Test
    void setFormStoresAndReturnsForm() {
        GlaParametersForm form = GlaParametersForm.defaults();
        viewModel.setForm(form);

        assertEquals(form, viewModel.getForm());
    }

    /**
     * Verifies the -w flag reaches the parameter snapshot: toggling the
     * classWeights signal must flip classWeights on parameters() and resetting
     * the form must turn it back off.
     */
    @Test
    void classWeightsSignalFlowsIntoParametersForm() {
        assertFalse(viewModel.parameters().peek().classWeights(),
                "default -w must be off");

        viewModel.classWeights().set(true);

        assertTrue(viewModel.parameters().peek().classWeights(),
                "enabling the -w signal must flip the form flag");

        viewModel.setForm(GlaParametersForm.defaults());
        assertFalse(viewModel.parameters().peek().classWeights(),
                "resetting the form must turn -w back off");
    }

    @Test
    void runWithoutDataIsNoOp() {
        viewModel.run();
        assertFalse(viewModel.running().peek());
    }

    /**
     * Verifies that a completed search captures the per-{@code k} best-
     * centroid log and flags it available, backing the view's third "Download
     * centroid log" anchor. The log holds one centroid set per searched k.
     */
    @Test
    void runCapturesCentroidLogForDownload() throws Exception {
        viewModel.setData(vectors(6, 3));
        viewModel.setForm(GlaParametersForm.defaults());
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.run();
        for (int i = 0; i < 500 && viewModel.running().peek(); i++) {
            Thread.sleep(10);
        }
        assertFalse(viewModel.running().peek(), "search must complete");

        Map<Integer, InfiniteCentroids> log = viewModel.centroidLog();
        assertFalse(log.isEmpty(),
                "completed search must record a per-k centroid log");
        assertTrue(viewModel.centroidLogAvailable().peek(),
                "centroid log availability must be flagged after completion");
    }

    /**
     * Verifies that cancelling drops the captured centroid log so a stale log
     * never survives into the next search.
     */
    @Test
    void cancelClearsCentroidLog() throws Exception {
        viewModel.setData(vectors(6, 3));
        viewModel.setForm(GlaParametersForm.defaults());
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.run();
        viewModel.cancel();

        assertTrue(viewModel.centroidLog().isEmpty(),
                "cancel must drop the centroid log");
        assertFalse(viewModel.centroidLogAvailable().peek(),
                "cancel must clear the availability flag");
    }

    @Test
    void rangeSearchResultBuildsPartitionModel() {
        VectorSet set = vectors(6, 4);
        RangeSearch.Result result = GlaViewModel.runRange(set,
                GlaParametersForm.defaults().toConfig(), 1, 2);
        assertNotNull(result.partition());
    }

    @Test
    void automaticSearchResultBuildsPartitionModel() {
        VectorSet set = vectors(6, 4);
        AutomaticSearch.Result result = GlaViewModel.runAutomatic(set,
                GlaParametersForm.defaults().toConfig());
        assertNotNull(result.partition());
    }

    @Test
    void partitionModelStartsNonEmpty() {
        // The Partition component's initial effect run dereferences the model,
        // so it must start non-null (empty) to avoid a swallowed NPE before any
        // result arrives.
        PartitionModel model = viewModel.partitionModel().peek();
        assertNotNull(model);
        assertEquals(0, model.clusterCount());
    }

    @Test
    void automaticSearchSetsIndeterminateProgress() {
        viewModel.setData(vectors(4, 3));
        viewModel.setForm(GlaParametersForm.defaults());
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.run();
        // The default mode is the automatic SC minimizer, whose end cluster
        // count is unknown, so the bar animates.
        assertTrue(viewModel.progressIndeterminate().peek());
    }

    @Test
    void rangeSearchSetsDeterminateProgress() {
        GlaParametersForm form = new GlaParametersForm(
                "test", 1, 5, 0, 0, 0.1, false,
                GLAConfig.DEFAULT.heuristic(),
                GLAConfig.DEFAULT.alternateMode(),
                false, GLAConfig.DEFAULT.centroidType(), false, false, false,
                false, false, 0.0, false, false,
                GLAConfig.DEFAULT.distanceType(),
                0, GLAConfig.DEFAULT.heuristicCount(),
                GLAConfig.DEFAULT.safetyLimit(), GLAConfig.DEFAULT.iterBase(),
                "", SearchType.NAUTO);
        viewModel.setData(vectors(6, 3));
        viewModel.setForm(form);
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.run();
        // The explicitly selected range-search mode reports a fraction.
        assertFalse(viewModel.progressIndeterminate().peek());
    }
}

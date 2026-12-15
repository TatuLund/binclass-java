/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.fastclassify;

import java.util.List;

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
import org.binclass.algorithms.gla.GLAConfig;
import org.binclass.components.graph.GraphModel;
import org.binclass.components.graph.GraphPoint;
import org.binclass.components.partition.PartitionModel;
import org.binclass.components.tree.TreeModel;

import org.binclass.ui.MultiFileMemoryBuffer;

/**
 * Unit tests for {@link FastClassifyViewModel}, covering signal state, the
 * split-GLA config build and event-driven model updates described in
 * {@code docs/WebUI.PRD.md} §7.2 — the UI-free half of the MVVM pattern.
 */
@SuppressWarnings("null")
class FastClassifyViewModelTest {

    private final FastClassifyViewModel viewModel = new FastClassifyViewModel();

    @BeforeEach
    void setUp() {
        EventBus.get().registerEventBusListener(viewModel);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        // The bus is a JVM-wide singleton and run() executes the search
        // asynchronously: without draining the in-flight search first, its
        // live SearchProgress events would be posted while the *next* test's
        // view model is already registered, leaking into its signals.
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
    void progressIndeterminateStartsDeterminate() {
        // Problem (1): the progress bar must be in its initial determinate
        // state when the view opens, not already animating.
        assertEquals(false, viewModel.progressIndeterminate().peek());
        assertEquals(0.0, viewModel.progress().peek());
    }

    @Test
    void logLinesStartEmpty() {
        assertTrue(viewModel.logLines().peek().isEmpty());
    }

    @Test
    void eventFiredProgressAppendsLogLine() {
        viewModel.eventFired(new SearchProgress("fclassify", 2, 12.5, false));

        var lines = viewModel.logLines().peekValues().toList();
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("Evaluated k=2"),
                "Log line should mention the evaluated k");
        assertTrue(lines.get(0).contains("12.50"),
                "Log line should carry the SC value");
        assertEquals(lines.get(0), viewModel.statusText().peek(),
                "Status text should mirror the latest log line");
    }

    @Test
    void eventFiredBestPartitionAppendsLogLine() {
        Partition partition = new Partition(2, 4);
        partition.addElement(1, new BinaryVector(new int[] { 0, 1 }, 2));
        partition.addElement(1, new BinaryVector(new int[] { 0, 0 }, 2));
        partition.addElement(2, new BinaryVector(new int[] { 1, 1 }, 2));

        PartitionResult result = new PartitionResult(2, 42.5, 2,
                new double[] { Double.NaN, 50.0, 42.5 }, new int[] { 0, 1, 2 },
                partition, new InfiniteCentroids(2, 2));
        viewModel.eventFired(new SearchBestPartition("fclassify", result));

        var lines = viewModel.logLines().peekValues().toList();
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("New best partition"),
                "Log line should flag the improvement");
    }

    @Test
    void runClearsLogLines() {
        viewModel.eventFired(new SearchProgress("fclassify", 2, 12.5, false));
        assertEquals(1, viewModel.logLines().peek().size());

        // A new run must start from an empty log.
        viewModel.setData(vectors(4, 3));
        viewModel.setForm(FastClassifyParametersForm.defaults());
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.run();

        assertTrue(viewModel.logLines().peek().isEmpty(),
                "run() should clear the progress log");
    }

    @Test
    void setDataPopulatesDataSignalAndStatus() {
        viewModel.setData(vectors(4, 3));

        assertNotNull(viewModel.data().peek());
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
        viewModel.eventFired(new SearchProgress("fclassify", 2, 12.5, false));

        GraphModel model = viewModel.graphPoints().peek();
        List<GraphPoint> points = model.points();
        assertEquals(1, points.size());
        assertEquals(2.0, points.get(0).x(), 0.0);
        assertEquals(12.5, points.get(0).y());
    }

    @Test
    void eventFiredProgressDropsNonFiniteSc() {
        viewModel.setData(vectors(4, 3));
        viewModel.eventFired(
                new SearchProgress("fclassify", 2, Double.NaN, false));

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
        viewModel.eventFired(new SearchBestPartition("fclassify", result));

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
        viewModel.eventFired(new SearchCompleted("fclassify", result));

        assertEquals(30.0,
                viewModel.partitionModel().peek().stochasticComplexity());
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
        viewModel.eventFired(new SearchBestPartition("fclassify", result));

        assertTrue(viewModel.canGenerateTree().map(s -> s).peek());
        viewModel.generateTree();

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
        assertNull(viewModel.treeModel().peek());
    }

    @Test
    void setFormStoresAndReturnsForm() {
        FastClassifyParametersForm form = FastClassifyParametersForm.defaults();
        viewModel.setForm(form);

        assertEquals(form, viewModel.getForm());
    }

    @Test
    void runWithoutDataIsNoOp() {
        viewModel.run();
        assertFalse(viewModel.running().peek());
    }

    @Test
    void splitGlaConfigBuildsFractionalCentroidsAndStagnationThreshold() {
        FastClassifyParametersForm form = new FastClassifyParametersForm(
                "test", true, 8, true, 0.1);
        viewModel.setForm(form);

        GLAConfig config = form.toConfig(vectors(6, 3).size());

        // C's split-GLA clusters with fractional mean centroids; rounded=true
        // produced log2(0) codelength infinities that stalled GLA refinement.
        assertFalse(config.rounded());
        assertEquals(8, config.kstopwhen());
        assertTrue(config.jeffreysPrior());
    }

    @Test
    void splitGlaSetsIndeterminateProgress() {
        viewModel.setData(vectors(4, 3));
        viewModel.setForm(FastClassifyParametersForm.defaults());
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.run();

        assertTrue(viewModel.progressIndeterminate().peek());
    }

    @Test
    void partitionModelStartsNonEmpty() {
        PartitionModel model = viewModel.partitionModel().peek();
        assertNotNull(model);
        assertEquals(0, model.clusterCount());
    }
}

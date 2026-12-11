/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.semicumulative;

import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
 * Unit tests for {@link SemiCumulativeViewModel}, covering signal state, the
 * join-GLA config build and event-driven model updates described in
 * {@code docs/WebUI.PRD.md} §6.2 — the UI-free half of the MVVM pattern.
 */
@SuppressWarnings("null")
class SemiCumulativeViewModelTest {

    private final SemiCumulativeViewModel viewModel = new SemiCumulativeViewModel();

    @BeforeEach
    void setUp() {
        EventBus.get().registerEventBusListener(viewModel);
    }

    @AfterEach
    void tearDown() throws Exception {
        // A test may leave a real join-GLA search running on the view
        // model's executor. a plain Future's cancel interrupts the worker, but
        // worker, so wait for the task itself to finish before unregistering;
        // otherwise its Search* events are posted while the next test's view
        // model is already registered on the JVM-wide bus and land on it.
        Future<?> task = viewModel.task;
        if (task != null) {
            try {
                task.get(30, TimeUnit.SECONDS);
            } catch (ExecutionException
                    | CancellationException _) {
                // Task failed or was cancelled; draining is complete.
            }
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
        viewModel.eventFired(new SearchProgress("sclassify", 2, 12.5, false));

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
                new SearchProgress("sclassify", 2, Double.NaN, false));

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
        viewModel.eventFired(new SearchBestPartition("sclassify", result));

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
        viewModel.eventFired(new SearchCompleted("sclassify", result));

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
    void staleRunKeyedEventsAreIgnored() {
        // Every search stamps its events with a per-run key ("sclassify#n").
        // An event from an earlier run — or another view model's search —
        // must not resurrect the result state of an idle view model, even
        // when it arrives late on the JVM-wide event bus. This is the leak
        // that made canGenerateTreeFalseBeforeResult flaky on slow machines.
        Partition partition = new Partition(2, 4);
        partition.addElement(1, new BinaryVector(new int[] { 0, 1, 1 }, 3));
        partition.addElement(1, new BinaryVector(new int[] { 1, 1, 0 }, 3));
        partition.addElement(2, new BinaryVector(new int[] { 1, 0, 0 }, 3));
        PartitionResult result = new PartitionResult(1, 42.5, 2,
                new double[] { Double.NaN, 50.0, 42.5 }, new int[] { 0, 1, 2 },
                partition, new InfiniteCentroids(2, 3));

        viewModel.eventFired(new SearchBestPartition("sclassify#1", result));
        viewModel.eventFired(new SearchCompleted("sclassify#1", result));
        viewModel.eventFired(new SearchProgress("sclassify#1", 2, 12.5, false));

        assertFalse(viewModel.resultAvailable().peek(),
                "a stale run's result must not become available");
        assertEquals(0, viewModel.graphPoints().peek().points().size(),
                "a stale run's progress point must not be appended");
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
        viewModel.eventFired(new SearchBestPartition("sclassify", result));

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
        SemiCumulativeParametersForm form = SemiCumulativeParametersForm
                .defaults();
        viewModel.setForm(form);

        assertEquals(form, viewModel.getForm());
    }

    @Test
    void runWithoutDataIsNoOp() {
        viewModel.run();
        assertFalse(viewModel.running().peek());
    }

    @Test
    void joinGlaConfigBuildsUnroundedHeuristicCountAndThreshold() {
        SemiCumulativeParametersForm form = new SemiCumulativeParametersForm(
                "test", true, 0.1, false, true, 4, 2.5);
        viewModel.setForm(form);

        GLAConfig config = form.toConfig(vectors(6, 3).size());

        assertFalse(config.rounded());
        assertEquals(4, config.heuristicCount());
        assertEquals(2.5, config.pnnThreshold());
    }

    @Test
    void joinGlaSetsIndeterminateProgress() {
        viewModel.setData(vectors(4, 3));
        viewModel.setForm(SemiCumulativeParametersForm.defaults());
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

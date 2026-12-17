/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.localsearch;

import java.util.List;
import java.util.Map;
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
import org.binclass.algorithms.events.OperatorSuccess;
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
import org.binclass.components.partition.PartitionModel;

import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.classify.AutomaticSearchProgressTracker;

/**
 * Unit tests for {@link LocalSearchViewModel}, covering signal state, event-
 * driven model updates and the new per-operator {@link OperatorSuccess} line
 * described in {@code docs/WebUI.PRD.md} §1.6 — the UI-free half of the MVVM
 * pattern.
 */
@SuppressWarnings("null")
class LocalSearchViewModelTest {

    private final LocalSearchViewModel viewModel = new LocalSearchViewModel();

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

    /**
     * Waits (bounded) for a search task whose finally block must have run by
     * now, tolerating the interrupted unwind that {@code cancel(true)} causes.
     */
    private static void awaitQuietly(Future<?> live) throws Exception {
        try {
            live.get(60, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException
                | java.util.concurrent.CancellationException expected) {
            // Either the search unwound via interruption or cancel() settled
            // the task before it started; the progress state is final either
            // way.
        }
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
    void eventFiredProgressAppendsGraphPoint() {
        viewModel.setData(vectors(4, 3));
        viewModel.eventFired(new SearchProgress(
                "localsearch", 2, 12.5, false));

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
                "localsearch", 2, Double.NaN, false));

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
        viewModel.eventFired(new SearchBestPartition("localsearch", result));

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
        viewModel.eventFired(new SearchCompleted("localsearch", result));

        assertEquals(30.0,
                viewModel.partitionModel().peek().stochasticComplexity());
    }

    @Test
    void operatorSuccessAppendsKRowToModel() {
        viewModel.setData(vectors(4, 3));
        viewModel.eventFired(new OperatorSuccess("localsearch", 2, 7, 1.5,
                "SPLITJOIN1"));

        OperatorLogModel model = viewModel.operatorLogModel().peek();
        assertEquals(6, model.legend().size(), model.legend().toString());
        List<OperatorLogModel.KRow> rows = model.rows();
        assertEquals(1, rows.size(), rows.toString());
        assertEquals(2, rows.get(0).k(), rows.get(0).k());
        assertEquals(List.of("SPLITJOIN1"), rows.get(0).operators(),
                rows.get(0).operators().toString());
    }

    @Test
    void operatorSuccessAppendsMultipleKRowsToModel() {
        viewModel.setData(vectors(4, 3));
        viewModel.eventFired(new OperatorSuccess("localsearch", 2, 7, 1.5,
                "SPLITJOIN1"));
        viewModel.eventFired(new OperatorSuccess("localsearch", 3, 8, 0.25,
                "REPLACEWORST"));

        OperatorLogModel model = viewModel.operatorLogModel().peek();
        List<OperatorLogModel.KRow> rows = model.rows();
        assertEquals(2, rows.size(), rows.toString());
        assertEquals(2, rows.get(0).k(), rows.get(0).k());
        assertEquals(List.of("SPLITJOIN1"), rows.get(0).operators(),
                rows.get(0).operators().toString());
        assertEquals(3, rows.get(1).k(), rows.get(1).k());
        assertEquals(List.of("REPLACEWORST"), rows.get(1).operators(),
                rows.get(1).operators().toString());
    }

    @Test
    void runClearsOperatorLogModel() {
        viewModel.setData(vectors(4, 3));
        viewModel.eventFired(new OperatorSuccess("localsearch", 2, 7, 1.5,
                "SPLITJOIN1"));
        assertEquals(1, viewModel.operatorLogModel().peek().rows().size());

        viewModel.run();
        assertTrue(viewModel.operatorLogModel().peek().rows().isEmpty(),
                viewModel.operatorLogModel().peek().rows().toString());
    }

    @Test
    void completionPopulatesOperatorStatistics() {
        viewModel.setData(vectors(4, 3));
        PartitionResult result = new PartitionResult(1, 30.0, 1,
                new double[] { Double.NaN, 10.0, 30.0 }, new int[] { 0, 1, 2 },
                new Partition(1, 2), new InfiniteCentroids(1, 2));

        viewModel.eventFired(new OperatorSuccess("localsearch", 2, 7, 1.5,
                "SPLITJOIN1"));
        viewModel.eventFired(new OperatorSuccess("localsearch", 3, 8, 0.25,
                "REPLACEWORST"));
        viewModel.eventFired(new OperatorSuccess("localsearch", 4, 7, 0.10,
                "SPLITJOIN1"));
        viewModel.eventFired(new SearchCompleted("localsearch", result));

        OperatorLogModel model = viewModel.operatorLogModel().peek();
        List<OperatorLogModel.StatBar> stats = model.stats();
        assertEquals(2, stats.size(), stats.toString());
        assertEquals("SPLITJOIN1", stats.get(0).operator(),
                stats.get(0).operator().toString());
        assertEquals(2, stats.get(0).count(), stats.get(0).count());
        assertEquals("REPLACEWORST", stats.get(1).operator(),
                stats.get(1).operator().toString());
        assertEquals(1, stats.get(1).count(), stats.get(1).count());
    }

    @Test
    void completionOmitsStatisticsWhenNoOperatorsImproved() {
        viewModel.setData(vectors(4, 3));
        PartitionResult result = new PartitionResult(1, 30.0, 1,
                new double[] { Double.NaN, 10.0, 30.0 }, new int[] { 0, 1, 2 },
                new Partition(1, 2), new InfiniteCentroids(1, 2));

        viewModel.eventFired(new SearchCompleted("localsearch", result));

        OperatorLogModel model = viewModel.operatorLogModel().peek();
        assertTrue(model.rows().isEmpty(), model.rows().toString());
        assertTrue(model.stats().isEmpty(), model.stats().toString());
    }

    @Test
    void runClearsOperatorStatistics() {
        viewModel.setData(vectors(4, 3));
        PartitionResult result = new PartitionResult(1, 30.0, 1,
                new double[] { Double.NaN, 10.0, 30.0 }, new int[] { 0, 1, 2 },
                new Partition(1, 2), new InfiniteCentroids(1, 2));

        viewModel.eventFired(new OperatorSuccess("localsearch", 2, 7, 1.5,
                "SPLITJOIN1"));
        viewModel.eventFired(new SearchCompleted("localsearch", result));
        assertEquals(1, viewModel.operatorLogModel().peek().stats().size());

        viewModel.run();
        assertTrue(viewModel.operatorLogModel().peek().stats().isEmpty(),
                viewModel.operatorLogModel().peek().stats().toString());
    }

    @Test
    void setFormStoresAndReturnsForm() {
        LocalSearchParametersForm form = LocalSearchParametersForm.defaults();
        viewModel.setForm(form);

        assertEquals(form, viewModel.getForm());
    }

    /**
     * Verifies the -w flag reaches the parameter snapshot: toggling the
     * classWeights signal must flip classWeights on parameters() while leaving
     * jeffreysPrior (and everything else) untouched.
     */
    @Test
    void classWeightsSignalFlowsIntoParametersForm() {
        assertFalse(viewModel.parameters().peek().classWeights(),
                "default -w must be off");

        viewModel.classWeights().set(true);

        assertTrue(viewModel.parameters().peek().classWeights(),
                "enabling the -w signal must flip the form flag");

        viewModel.setForm(LocalSearchParametersForm.defaults());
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
        viewModel.setForm(LocalSearchParametersForm.defaults());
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
        viewModel.setForm(LocalSearchParametersForm.defaults());
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.run();
        viewModel.cancel();

        assertTrue(viewModel.centroidLog().isEmpty(),
                "cancel must drop the centroid log");
        assertFalse(viewModel.centroidLogAvailable().peek(),
                "cancel must clear the availability flag");
    }

    /**
     * Verifies that {@link LocalSearchViewModel#cancel()} with a real in-flight
     * task actually issues {@code task.cancel(true)}: the saved future reports
     * {@code isCancelled()}, the {@code task} field is nulled, and the running
     * flag drops. This guards against the
     * {@code CompletableFuture.cancel(true)} failure mode where the flag flips
     * false but the worker keeps running.
     */
    @Test
    void cancelInterruptsLiveTaskAndNullsField() throws Exception {
        viewModel.setData(vectors(100, 20));
        viewModel.setForm(LocalSearchParametersForm.defaults());
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.run();

        Future<?> live = viewModel.task;
        assertNotNull(live, "run() must assign a task before returning");
        assertFalse(live.isDone(), "the search must still be running");

        viewModel.cancel();

        assertTrue(live.isCancelled(),
                "cancel(true) must have been propagated to the future");
        assertNull(viewModel.task,
                "cancel() must null the task field so no dead future survives");
        assertFalse(viewModel.running().peek(),
                "cancel() must clear the running flag");
        assertTrue(viewModel.finishedForTest(),
                "cancel() must set finished so late events are ignored");
    }

    @Test
    void rangeSearchResultBuildsPartitionModel() {
        VectorSet set = vectors(6, 4);
        RangeSearch.Result result = LocalSearchViewModel.runRange(set,
                LocalSearchParametersForm.defaults().toConfig(), 1, 2);
        assertNotNull(result.partition());
    }

    @Test
    void automaticSearchResultBuildsPartitionModel() {
        VectorSet set = vectors(6, 4);
        AutomaticSearch.Result result = LocalSearchViewModel.runAutomatic(set,
                LocalSearchParametersForm.defaults().toConfig());
        assertNotNull(result.partition());
    }

    @Test
    void partitionModelStartsNonEmpty() {
        PartitionModel model = viewModel.partitionModel().peek();
        assertNotNull(model);
        assertEquals(0, model.clusterCount());
    }

    @Test
    void resetClearsGraphAndPartitionModels() {
        // Fabricate a completed search's outputs so both result views hold
        // stale models, then New search (reset) must clear them instead of
        // letting the next run append to the old SC curve.
        viewModel.setData(vectors(4, 3));
        viewModel.eventFired(new SearchProgress("localsearch", 2, 12.5, false));
        Partition partition = new Partition(2, 4);
        partition.addElement(1, new BinaryVector(new int[] { 0, 1, 1 }, 3));
        partition.addElement(1, new BinaryVector(new int[] { 1, 1, 0 }, 3));
        partition.addElement(2, new BinaryVector(new int[] { 1, 0, 0 }, 3));
        viewModel.eventFired(new SearchBestPartition("localsearch",
                new PartitionResult(2, 42.5, 2,
                        new double[] { Double.NaN, 50.0, 42.5 },
                        new int[] { 0, 1, 2 }, partition,
                        new InfiniteCentroids(2, 3))));

        assertEquals(1, viewModel.graphPoints().peek().points().size());
        assertEquals(2, viewModel.partitionModel().peek().clusterCount());

        viewModel.reset();

        assertEquals(0, viewModel.graphPoints().peek().points().size(),
                "New search must clear the SC curve for the next run");
        assertEquals(0, viewModel.partitionModel().peek().clusterCount(),
                "New search must clear the partition model");
    }

    @Test
    void automaticSearchInstallsDeterminateProgressTracker() {
        viewModel.setData(vectors(4, 3));
        viewModel.setForm(LocalSearchParametersForm.defaults());
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.run();
        // The default automatic mode installs a growing-endpoint tracker and
        // reports from zero instead of animating an indeterminate bar.
        assertNotNull(viewModel.autoProgress);
    }

    @Test
    void automaticSearchProgressIsMonotonicAndExtendsOnNewBest() {
        // Feed the tracker directly (no background engine) so every event that
        // moves the bar comes from this test only.
        viewModel.autoProgress = new AutomaticSearchProgressTracker(
                GLAConfig.DEFAULT.kstopwhen(), 60);
        viewModel.running().set(true);

        viewModel
                .eventFired(new SearchProgress("localsearch", 10, 42.0, false));
        // Initial endpoint is the kstopwhen step margin (default 20).
        assertEquals(0.5, viewModel.progress().peek(), 1e-9);

        // A new best at k=35 extends the presumed endpoint to min(35+20,60)=55.
        Partition partition = new Partition(2, 4);
        partition.addElement(1, new BinaryVector(new int[] { 0, 1, 1 }, 3));
        partition.addElement(1, new BinaryVector(new int[] { 1, 1, 0 }, 3));
        partition.addElement(2, new BinaryVector(new int[] { 1, 0, 0 }, 3));
        PartitionResult best = new PartitionResult(35, 42.0, 2,
                new double[] { Double.NaN, 50.0, 42.0 }, new int[] { 0, 1, 2 },
                partition, new InfiniteCentroids(2, 3));
        viewModel.eventFired(new SearchBestPartition("localsearch", best));

        // A ping-pong rescan of a lower k must not rewind the bar.
        viewModel.eventFired(new SearchProgress("localsearch", 6, 40.0, false));
        assertEquals(0.5, viewModel.progress().peek(), 1e-9);

        // Reaching the extended endpoint fills the bar.
        viewModel
                .eventFired(new SearchProgress("localsearch", 55, 38.0, false));
        assertEquals(1.0, viewModel.progress().peek(), 1e-9);
    }

    @Test
    void cancelledSearchFreezesTheProgressBar() throws Exception {
        // A dataset with enough work that the search cannot finish before the
        // cancel below lands, so the freeze path is exercised
        // deterministically.
        viewModel.setData(vectors(60, 16));
        viewModel.setForm(LocalSearchParametersForm.defaults());
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.run();
        Future<?> live = viewModel.task;
        assertNotNull(live);

        viewModel.cancel();
        // Wait for the task's finally block (which would snap the bar) to run
        // after cancellation; an interrupted search unwinds via interruption.
        awaitQuietly(live);
        assertTrue(viewModel.progress().peek() < 1.0,
                "a cancelled search must freeze its bar below full, not snap to 100%");
    }

    @Test
    void completedSearchSnapsProgressToFull() throws Exception {
        viewModel.setData(vectors(4, 3));
        viewModel.setForm(LocalSearchParametersForm.defaults());
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.run();
        Future<?> live = viewModel.task;
        assertNotNull(live);
        awaitQuietly(live);

        assertEquals(1.0, viewModel.progress().peek(), 1e-9,
                "natural completion always reports a full bar");
    }

    @Test
    void rangeSearchSetsDeterminateProgress() {
        LocalSearchParametersForm form = new LocalSearchParametersForm(
                "test", 1, GLAConfig.DEFAULT.heuristicCount(), 0.1, false,
                GLAConfig.DEFAULT.alternateMode(),
                GLAConfig.DEFAULT.centroidType(),
                GLAConfig.DEFAULT.distanceType(), false, false,
                1, 5, GLAConfig.DEFAULT.kstopwhen(),
                GLAConfig.DEFAULT.kcStopWhen(), SearchType.NAUTO);
        viewModel.setData(vectors(6, 3));
        viewModel.setForm(form);
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.run();
        // Range search needs no automatic tracker; its fraction is derived
        // from the selected k-width instead.
        assertNull(viewModel.autoProgress);
    }
}

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.classify.mixture;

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
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.events.PartitionResult;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.algorithms.events.SearchCompleted;
import org.binclass.algorithms.eventbus.EventBus;
import org.binclass.components.partition.PartitionModel;
import org.binclass.components.tree.TreeModel;

import org.binclass.ui.MultiFileMemoryBuffer;

/**
 * Unit tests for {@link MixtureViewModel}, covering signal state, the EM fit
 * config build and event-driven model updates described in
 * {@code docs/WebUI.PRD.md} §9 — the UI-free half of the MVVM pattern.
 */
@SuppressWarnings("null")
class MixtureViewModelTest {

    private final MixtureViewModel viewModel = new MixtureViewModel();

    @BeforeEach
    void setUp() {
        EventBus.get().registerEventBusListener(viewModel);
    }

    @AfterEach
    void tearDown() {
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
        assertNotNull(viewModel.partitionModel().peek());
        assertEquals("", viewModel.statusText().peek());
        assertFalse(viewModel.canRun().map(s -> s).peek());
    }

    @Test
    void partitionModelStartsNonEmpty() {
        PartitionModel model = viewModel.partitionModel().peek();
        assertNotNull(model);
        assertEquals(0, model.clusterCount());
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
    void canRunFalseWhenFormInvalid() {
        viewModel.setData(vectors(3, 2));
        viewModel.uploadValid().update(
                _v -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.epsilon().set(0.9);

        assertFalse(viewModel.canRun().map(s -> s).peek());
    }

    @Test
    void eventFiredBestPartitionUpdatesModel() {
        viewModel.setData(vectors(4, 3));

        PartitionResult result = new PartitionResult(1, Double.NaN, 2,
                new double[0], new int[0], null, new InfiniteCentroids(2, 3));
        viewModel.eventFired(new SearchBestPartition("mixture", result));

        PartitionModel model = viewModel.partitionModel().peek();
        assertNotNull(model);
        assertEquals(2, model.clusterCount());
    }

    @Test
    void eventFiredCompletedUpdatesModel() {
        viewModel.setData(vectors(4, 3));

        PartitionResult result = new PartitionResult(1, Double.NaN, 2,
                new double[0], new int[0], null, new InfiniteCentroids(2, 3));
        viewModel.eventFired(new SearchCompleted("mixture", result));

        assertEquals(2, viewModel.partitionModel().peek().clusterCount());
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
        viewModel.setData(vectors(4, 4));
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));

        PartitionResult result = new PartitionResult(1, Double.NaN, 2,
                new double[0], new int[0], null, new InfiniteCentroids(2, 4));
        viewModel.eventFired(new SearchBestPartition("mixture", result));

        assertTrue(viewModel.canGenerateTree().map(s -> s).peek());
        viewModel.generateTree();

        TreeModel model = null;
        for (int i = 0; i < 100 && model == null; i++) {
            Thread.sleep(10);
            model = viewModel.treeModel().peek();
        }

        assertNotNull(model,
                "treeModel should be populated after generateTree");
        // A binary merge tree with two leaves has one internal node.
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
        MixtureParametersForm form = MixtureParametersForm.defaults();
        viewModel.setForm(form);

        assertEquals(form, viewModel.getForm());
    }

    @Test
    void runWithoutDataIsNoOp() {
        viewModel.run();
        assertFalse(viewModel.running().peek());
    }

    @Test
    void numComponentsUsesRawKValue() {
        MixtureParametersForm form = new MixtureParametersForm(
                "test", 0.001, 2, 2, false);

        // The C EM loop uses mixture_classes - 1 = -k components, so -k = 2
        // yields two components.
        assertEquals(2, form.numComponents());
    }

    @Test
    void trialsDefaultsToOneForZeroSampleMixture() {
        MixtureParametersForm form = new MixtureParametersForm(
                "test", 0.001, 2, 0, false);

        assertEquals(1, form.trials());
    }

    @Test
    void runSetsIndeterminateProgress() {
        viewModel.setData(vectors(4, 3));
        viewModel.setForm(MixtureParametersForm.defaults());
        viewModel.uploadValid().update(
                _ -> new MultiFileMemoryBuffer.UploadValidation(true, ""));
        viewModel.run();

        assertTrue(viewModel.progressIndeterminate().peek());
    }
}

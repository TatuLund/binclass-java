/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.function;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.binclass.algorithms.info.InfoFunctions.FunctionResult;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.tools.identify.IdentifyData;

/**
 * Unit tests for {@link FunctionViewModel}: upload validation gates the run,
 * the three uploaded files must parse against the shared header, and a run
 * produces a structured curve plus CSV bytes. Mirrors the
 * {@code IdentifyViewModelTest} pattern without the synchronous-classify
 * assumption — the computation runs on the VM's executor, so completion is
 * polled.
 */
class FunctionViewModelTest {

    private final FunctionViewModel viewModel = new FunctionViewModel();

    @AfterEach
    void tearDown() {
        // Drain any in-flight computation before unregistering so its events
        // cannot leak into the next test (see repo memory on the EventBus
        // test race).
        for (int i = 0; i < 200 && viewModel.running().peek(); i++) {
            assertDoesNotThrow(() -> Thread.sleep(25));
        }
        viewModel.cancel();
        viewModel.unregister();
    }

    /** Uploads the shared header, data and centroid fixtures. */
    private void uploadValidTriple() {
        viewModel.memoryBuffer().receiveBytes("function.header",
                IdentifyData.utf8(IdentifyData.header()));
        viewModel.memoryBuffer().receiveBytes("function.data",
                IdentifyData.utf8(IdentifyData.data()));
        viewModel.memoryBuffer().receiveBytes("function.centroids",
                IdentifyData.utf8(centroidsIncludingK1()));
        viewModel.refreshUpload();
    }

    /**
     * A centroid log that also carries a flat k = 1 record ahead of the
     * Identify fixture's k = 2 set, because the FUNCTION curve is contiguous
     * from k = 1 — a log without k = 1 yields an empty curve (matching the
     * CLI).
     */
    private static String centroidsIncludingK1() {
        StringBuilder sb = new StringBuilder("1\n").append(IdentifyData.VECLEN)
                .append('\n');
        for (int i = 0; i < IdentifyData.VECLEN; i++) {
            sb.append("0.50000 ");
        }
        sb.append('\n').append(IdentifyData.centroids());
        return sb.toString();
    }

    /**
     * Polls until the run has finished AND its completion event has been
     * processed — the VM flips {@code running} before the async EventBus post
     * delivers {@code FunctionCompleted}, so waiting on {@code running} alone
     * would race the result signal.
     */
    private void waitForCompletion() {
        for (int i = 0; i < 200; i++) {
            if (!viewModel.running().peek()
                    && (viewModel.result().peek() != null || viewModel
                            .statusText().peek().startsWith(
                                    "Computation failed"))) {
                return;
            }
            assertDoesNotThrow(() -> Thread.sleep(25));
        }
    }

    @Test
    void canRunDisabledBeforeUpload() {
        viewModel.register();
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
        assertFalse(viewModel.canRunReason().peek().isBlank());
    }

    @Test
    void partialUploadDisablesRun() {
        viewModel.register();
        viewModel.memoryBuffer().receiveBytes("function.header",
                IdentifyData.utf8(IdentifyData.header()));
        viewModel.memoryBuffer().receiveBytes("function.data",
                IdentifyData.utf8(IdentifyData.data()));
        viewModel.refreshUpload();

        MultiFileMemoryBuffer.UploadValidation validation = viewModel
                .uploadValid().peek();
        assertFalse(validation.valid());
        assertTrue(validation.reason().contains(".centroids"),
                validation.reason());
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
    }

    @Test
    void validTripleEnablesRunAndWaitDefaults() {
        viewModel.register();
        assertEquals(FunctionDistanceType.CODELENGTH_L1_HYBRID,
                viewModel.distanceType().peek());
        assertEquals(5, viewModel.distanceType().peek().code());
        assertFalse(viewModel.classWeights().peek());

        uploadValidTriple();

        assertTrue(viewModel.uploadValid().peek().valid());
        assertTrue(Boolean.TRUE.equals(viewModel.canRun().peek()),
                viewModel.canRunReason().peek());
    }

    @Test
    void lengthMismatchDisablesRun() {
        viewModel.register();
        viewModel.memoryBuffer().receiveBytes("function.header",
                IdentifyData.utf8(IdentifyData.header()));
        viewModel.memoryBuffer().receiveBytes("function.data",
                IdentifyData.utf8(IdentifyData.data()));
        viewModel.memoryBuffer().receiveBytes("function.centroids",
                IdentifyData.utf8(IdentifyData.mismatchCentroids()));
        viewModel.refreshUpload();

        assertTrue(viewModel.uploadValid().peek().valid());
        assertFalse(Boolean.TRUE.equals(viewModel.canRun().peek()));
        assertTrue(viewModel.canRunReason().peek().contains("length"),
                viewModel.canRunReason().peek());
    }

    @Test
    void runProducesCurveAndCsvBytes() {
        viewModel.register();
        uploadValidTriple();

        viewModel.run();
        waitForCompletion();

        FunctionResult result = viewModel.result().peek();
        assertNotNull(result, "run should produce a structured result");
        assertFalse(result.rows().isEmpty(), "curve should carry rows");

        String csv = new String(viewModel.csvBytes(),
                StandardCharsets.UTF_8);
        // The locale decides whether cells are comma- or semicolon-separated;
        // assert on the header content instead.
        assertTrue(csv.contains("SC(uniform)"), csv);
        assertTrue(csv.contains("Codelength"), csv);
        assertTrue(csv.lines().count() >= 1 + result.rows().size(), csv);
        assertTrue(viewModel.canDownload().peek());
    }

    @Test
    void csvBytesHonorsTheRequestedLocaleSeparators() {
        viewModel.register();
        uploadValidTriple();

        viewModel.run();
        waitForCompletion();

        // A Finnish (comma-decimal) client gets semicolon-separated cells
        // with comma decimals, independent of the server's default locale.
        String csv = new String(viewModel.csvBytes(Locale.FRANCE),
                StandardCharsets.UTF_8);
        assertTrue(csv.startsWith("k;SC(uniform);"), csv);
        assertTrue(csv.matches("(?s).*\\d,\\d{5}.*"), csv);
        assertEquals(Locale.getDefault(), FunctionViewTranslator.userLocale(),
                "outside an HTTP request the JVM default locale is used");
    }

    @Test
    void resetClearsEverySignal() {
        viewModel.register();
        uploadValidTriple();
        viewModel.classWeights().set(true);
        viewModel.distanceType().set(FunctionDistanceType.HAMMING);

        viewModel.reset();

        assertFalse(viewModel.uploadValid().peek().valid());
        assertFalse(viewModel.classWeights().peek());
        assertEquals(FunctionDistanceType.CODELENGTH_L1_HYBRID,
                viewModel.distanceType().peek());
        assertNull(viewModel.result().peek());
        assertEquals("", viewModel.statusText().peek());
    }
}
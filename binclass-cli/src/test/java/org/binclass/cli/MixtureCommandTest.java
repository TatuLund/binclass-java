package org.binclass.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.binclass.algorithms.classify.MixtureClassifier;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.VectorSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.mockito.ArgumentCaptor;

/**
 * Unit tests for MixtureCommand to verify algorithm execution.
 */
@SuppressWarnings("null")
class MixtureCommandTest {

    private MixtureCommand command;
    private TestCommandArgs args;

    @BeforeEach
    void setUp() {
        command = new MixtureCommand();
        args = TestUtils.createTestArgs("test");
    }

    @AfterEach
    void tearDown() {
        // Clean up static mocks between tests to prevent conflicts
        clearAllCaches();
    }

    @Test
    void testExecuteWithDefaultParameters() throws Exception {
        // Setup - default parameters for EM algorithm with 2 mixture components
        VectorSet mockVectorSet = TestUtils.createMockVectorSet(3, 10);

        try (var mockedLoader = mockStatic(DataLoader.class)) {
            mockedLoader.when(() -> DataLoader.loadVectors(anyString()))
                    .thenReturn(mockVectorSet);

            // Execute - should run EM algorithm with default 2 components
            int result = command.execute(args);

            assertEquals(0, result);
        }
    }

    @Test
    void testExecuteWithEpsilon() throws Exception {
        // Setup - epsilon=0.01 for EM algorithm convergence threshold
        TestUtils.setupOptions(args, TestUtils.createOptions("-E", "0.01"));
        VectorSet mockVectorSet = TestUtils.createMockVectorSet(3, 10);

        try (var mockedLoader = mockStatic(DataLoader.class)) {
            mockedLoader.when(() -> DataLoader.loadVectors(anyString()))
                    .thenReturn(mockVectorSet);

            // Execute - should use epsilon=0.01 for convergence threshold
            int result = command.execute(args);

            assertEquals(0, result);
        }
    }

    @Test
    void testExecuteWithMixtureClasses() throws Exception {
        // Setup - 4 mixture components for EM algorithm
        TestUtils.setupOptions(args, TestUtils.createOptions("-K", "4"));
        VectorSet mockVectorSet = TestUtils.createMockVectorSet(3, 10);

        try (var mockedLoader = mockStatic(DataLoader.class)) {
            mockedLoader.when(() -> DataLoader.loadVectors(anyString()))
                    .thenReturn(mockVectorSet);

            // Execute - should use 4 mixture components
            int result = command.execute(args);

            assertEquals(0, result);
        }
    }

    @Test
    void testExecuteWithSampleMixture() throws Exception {
        // Setup - sample mixture=10 for EM algorithm (CLI switch -s). In the
        // original C code -s is the number of EM repetitions; each repetition
        // refits and the best-likelihood fit is kept.
        TestUtils.setupOptions(args, TestUtils.createOptions("-s", "10"));
        VectorSet mockVectorSet = TestUtils.createMockVectorSet(3, 10);

        try (var mockedLoader = mockStatic(DataLoader.class)) {
            var mockedMixtureClassifier = mockStatic(MixtureClassifier.class);

            mockedLoader.when(() -> DataLoader.loadVectors(anyString()))
                    .thenReturn(mockVectorSet);

            InfiniteCentroids resultCentroids = new InfiniteCentroids(2, 16);
            when(MixtureClassifier.applyMixtureClassifier(any(), any(),
                    anyInt()))
                    .thenReturn(resultCentroids);

            // Capture parameters passed to applyMixtureClassifier
            ArgumentCaptor<VectorSet> vectorSetCaptor = ArgumentCaptor
                    .forClass(VectorSet.class);

            // Execute - should run the EM fit ten times (one per repetition)
            int result = command.execute(args);

            assertEquals(0, result);

            // Verify - each repetition calls applyMixtureClassifier with the
            // default component count of 2 (no -k given)
            mockedMixtureClassifier.verify(
                    () -> MixtureClassifier.applyMixtureClassifier(
                            vectorSetCaptor.capture(), any(), eq(2)),
                    times(10));

            VectorSet capturedVectorSet = vectorSetCaptor.getValue();
            assertEquals(mockVectorSet, capturedVectorSet);
        }
    }

    @Test
    void testExecuteWithDefaultSampleMixture() throws Exception {
        // Setup - no -k or -s specified: a single EM fit with the default
        // component count of 2, mirroring C's apply_mixture_classifier_once
        // path when -s is absent.
        VectorSet mockVectorSet = TestUtils.createMockVectorSet(3, 10);

        try (var mockedLoader = mockStatic(DataLoader.class)) {
            var mockedMixtureClassifier = mockStatic(MixtureClassifier.class);

            mockedLoader.when(() -> DataLoader.loadVectors(anyString()))
                    .thenReturn(mockVectorSet);

            InfiniteCentroids resultCentroids = new InfiniteCentroids(2, 16);
            when(MixtureClassifier.applyMixtureClassifier(any(), any(),
                    anyInt()))
                    .thenReturn(resultCentroids);

            // Capture parameters passed to applyMixtureClassifier
            ArgumentCaptor<VectorSet> vectorSetCaptor = ArgumentCaptor
                    .forClass(VectorSet.class);
            ArgumentCaptor<InfiniteCentroids> centroidsCaptor = ArgumentCaptor
                    .forClass(InfiniteCentroids.class);

            // Execute - should use default sample mixture of 2
            int result = command.execute(args);

            assertEquals(0, result);

            // Verify - should call applyMixtureClassifier once with
            // vectorSet, centroids, and the default component count of 2
            mockedMixtureClassifier
                    .verify(() -> MixtureClassifier.applyMixtureClassifier(
                            vectorSetCaptor.capture(),
                            centroidsCaptor.capture(), eq(Integer.valueOf(2))));

            VectorSet capturedVectorSet = vectorSetCaptor.getValue();
            assertEquals(mockVectorSet, capturedVectorSet);

            // Verify centroids were also passed (captured during first verify)
            InfiniteCentroids capturedCentroids = centroidsCaptor.getValue();
            assertNotNull(capturedCentroids);
        }
    }

    @Test
    void testExecuteWithVerbose() throws Exception {
        // Setup - verbose mode enabled for EM algorithm
        TestUtils.setupOptions(args, new HashMap<>());
        VectorSet mockVectorSet = TestUtils.createMockVectorSet(3, 10);

        try (var mockedLoader = mockStatic(DataLoader.class)) {
            mockedLoader.when(() -> DataLoader.loadVectors(anyString()))
                    .thenReturn(mockVectorSet);

            // Execute - should execute successfully with verbose output
            int result = command.execute(args);

            assertEquals(0, result);
        }
    }

    @Test
    void testGetName() {
        assertEquals("mixture", command.getName());
    }

    @Test
    void testExecuteWritesCentroidsToFile(@TempDir Path tempDir)
            throws Exception {
        // With no -L flag, the fitted centroids must be written to
        // <filebase>.centroids, mirroring C's write_centroids(). This is what
        // was missing before: a plain `mixture data/test` produced no file.
        String filebase = tempDir.resolve("data").toString();
        Map<String, String> opts = new HashMap<>();
        opts.put("filebase", filebase);
        args.setOptions(opts);

        try (var mockedLoader = mockStatic(DataLoader.class);
                var mockedMixtureClassifier = mockStatic(
                        MixtureClassifier.class)) {
            when(DataLoader.loadVectors(anyString()))
                    .thenReturn(TestUtils.createMockVectorSet(3, 10));

            // The EM fit mutates the provided centroids in place (C's
            // apply_mixture_classifier writes into B), so the mock fills the
            // centroids argument instead of returning a fresh object.
            when(MixtureClassifier.applyMixtureClassifier(any(), any(),
                    anyInt()))
                    .thenAnswer(invocation -> {
                        InfiniteCentroids fitted = invocation.getArgument(1);
                        int[] pattern = { 1, 0, 1, 0, 1, 0, 1, 0, 1, 0 };
                        for (int j = 0; j < fitted.size(); j++) {
                            fitted.get(j).setEl(pattern);
                        }
                        return fitted;
                    });

            int result = command.execute(args);
            assertEquals(0, result);

            Path expected = tempDir.resolve("data.centroids");
            assertTrue(Files.exists(expected),
                    "default <filebase>.centroids should be written");
            String content = Files.readString(expected);
            // C format: first line is the number of centroids, second the
            // vector length, then one space-separated line per centroid.
            String[] lines = content.split("\\R");
            assertEquals("2", lines[0].trim(), "header should hold k");
            assertEquals("10", lines[1].trim(),
                    "header should hold the data's vector length");
            assertTrue(lines[2].contains("1.00000"),
                    "first centroid line should hold space-separated values");
        }
    }

    @Test
    void testExecuteHonoursExplicitCentroidFlag(@TempDir Path tempDir)
            throws Exception {
        // An explicit -L path overrides the default <filebase>.centroids.
        String filebase = tempDir.resolve("data").toString();
        TestUtils.setupOptions(args,
                TestUtils.createOptions("-L", tempDir.resolve(
                        "custom.centroids").toString(), "filebase",
                        filebase));

        try (var mockedLoader = mockStatic(DataLoader.class);
                var mockedMixtureClassifier = mockStatic(
                        MixtureClassifier.class)) {
            when(DataLoader.loadVectors(anyString()))
                    .thenReturn(TestUtils.createMockVectorSet(3, 10));

            InfiniteCentroids resultCentroids = new InfiniteCentroids(2, 8);
            resultCentroids.get(0).setEl(new int[] { 1, 0, 1, 0, 1, 0, 1, 0 });
            when(MixtureClassifier.applyMixtureClassifier(any(), any(),
                    anyInt()))
                    .thenReturn(resultCentroids);

            int result = command.execute(args);
            assertEquals(0, result);

            Path expected = tempDir.resolve("custom.centroids");
            assertTrue(Files.exists(expected),
                    "explicit -L path should be used");
        }
    }

    @Test
    void testGetDescription() {
        String desc = command.getDescription();
        assertTrue(desc != null && !desc.isEmpty());
    }
}

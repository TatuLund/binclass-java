/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Centroid;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.eventbus.EventBus;
import org.binclass.algorithms.events.AbstractEvent;
import org.binclass.algorithms.events.BootstrapProgress;
import org.binclass.algorithms.events.SearchBestPartition;
import org.binclass.algorithms.events.SearchCompleted;
import org.binclass.algorithms.gla.GLAConfig;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link BootstrapEngine} (PRD §10.1): the engine runs
 * {@code numTrials} trials over fixed {@code k} clusters, keeps the best
 * partition together with its centroids, computes the statistical summary, and
 * posts the progress / best-partition / completion events the Bootstrap display
 * listens for.
 */
@SuppressWarnings("null")
class BootstrapEngineTest {

    private static VectorSet createRandomVectorSet(int count, int length) {
        Random random = new Random(42);
        VectorSet vectors = new VectorSet();
        for (int i = 0; i < count; i++) {
            int[] el = new int[length];
            for (int j = 0; j < length; j++) {
                el[j] = random.nextInt(2);
            }
            vectors.addElement(new BinaryVector(el, length));
        }
        return vectors;
    }

    private static BootstrapConfig defaultConfig(int k, int numTrials) {
        return new BootstrapConfig(k, numTrials, 0, GLAConfig.DEFAULT);
    }

    @Test
    void runsRequestedTrialsAndCopiesBestPartitionAndCentroids() {
        VectorSet vectors = createRandomVectorSet(20, 10);
        int k = 4;

        BootstrapResult result = BootstrapEngine.run(vectors,
                defaultConfig(k, 3));

        // One SC value and one partition per requested trial.
        assertEquals(3, result.scValues().size());
        assertEquals(3, result.partitions().size());

        // Every trial ran over k clusters.
        for (Partition partition : result.partitions()) {
            assertEquals(k, partition.size());
        }

        // The best partition (and the centroids copied alongside it) exist and
        // carry the minimum SC.
        assertNotNull(result.bestPartition());
        assertNotNull(result.bestCentroids());
        double expectedMin = result.scValues().stream()
                .mapToDouble(Double::doubleValue).min().orElseThrow();
        assertEquals(expectedMin, result.minSC());
    }

    @Test
    void statisticalSummaryMatchesBasicQuantities() {
        VectorSet vectors = createRandomVectorSet(20, 10);

        BootstrapResult result = BootstrapEngine.run(vectors,
                defaultConfig(3, 5));

        BootstrapResult.Stats stats = result.stats();
        assertEquals(5, stats.numTrials());
        assertEquals(result.minSC(), stats.minSC(), 1e-9);

        double sum = 0;
        for (double sc : result.scValues()) {
            sum += sc;
        }
        double mean = sum / result.scValues().size();
        assertEquals(mean, stats.meanSC(), 1e-9);
        assertTrue(stats.maxSC() >= stats.minSC());

        // No resampling requested: the resampling section is omitted.
        assertEquals(0, stats.resampleCount());
        assertEquals(0, stats.meanResampleCorrelation());
    }

    @Test
    void resamplingSectionComputedWhenResampleCountPositive() {
        VectorSet vectors = createRandomVectorSet(20, 10);
        BootstrapConfig config = new BootstrapConfig(3, 5, 2,
                GLAConfig.DEFAULT);

        BootstrapResult result = BootstrapEngine.run(vectors, config);

        assertEquals(2, result.stats().resampleCount());
        assertTrue(Double.isFinite(result.stats().meanResampleCorrelation()));
    }

    @Test
    void postsProgressBestAndCompletionEvents() {
        VectorSet vectors = createRandomVectorSet(20, 10);
        List<AbstractEvent> events = new CopyOnWriteArrayList<>();
        EventBus.EventBusListener collector = event -> events.add(event);
        EventBus.get().registerEventBusListener(collector);

        BootstrapResult result;
        try {
            result = BootstrapEngine.run(vectors, defaultConfig(3, 3));
        } finally {
            EventBus.get().unregisterEventBusListener(collector);
        }

        assertNotNull(result);

        // EventBus posts asynchronously: wait (bounded) for the queued events.
        long deadline = System.currentTimeMillis() + 5000;
        boolean sawProgress = false;
        boolean sawBest = false;
        boolean sawCompletion = false;
        while (System.currentTimeMillis() < deadline
                && !(sawProgress && sawBest && sawCompletion)) {
            for (AbstractEvent e : events) {
                if (e instanceof BootstrapProgress bp
                        && "bootstrap".equals(bp.display()) && bp.trial() == 3
                        && bp.totalTrials() == 3) {
                    sawProgress = true;
                } else if (e instanceof SearchBestPartition sp
                        && "bootstrap".equals(sp.display())) {
                    sawBest = true;
                } else if (e instanceof SearchCompleted sc
                        && "bootstrap".equals(sc.display())) {
                    sawCompletion = true;
                }
            }
            if (!(sawProgress && sawBest && sawCompletion)) {
                try {
                    Thread.sleep(10);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        assertTrue(sawProgress, "every trial must post a progress event");
        assertTrue(sawBest, "an improvement must post a snapshot");
        assertTrue(sawCompletion, "completion must post SearchCompleted");
    }

    @Test
    void seededTrialsDifferBetweenRandomSources() {
        // Each trial must start from randomly drawn initial centroids
        // (mirroring C random_centroids): a fixed seed must produce a
        // reproducible run, and two different seeds must generally produce
        // different per-trial SC sequences — the histogram only becomes
        // meaningful when the trials differ.
        VectorSet vectors = createRandomVectorSet(30, 12);
        BootstrapConfig config = defaultConfig(3, 6);

        BootstrapResult first = BootstrapEngine.run(vectors, config,
                new Random(101));
        BootstrapResult rerun = BootstrapEngine.run(vectors, config,
                new Random(101));
        BootstrapResult other = BootstrapEngine.run(vectors, config,
                new Random(202));

        // Same seed: identical SC sequences (deterministic pipeline).
        assertEquals(first.scValues(), rerun.scValues());

        // Different seeds: at least some trials must diverge — every trial
        // seeded from the same first-k vectors would keep producing the very
        // same partition for all trials and runs.
        boolean anyDifferent = false;
        for (int i = 0; i < first.scValues().size() && !anyDifferent; i++) {
            anyDifferent = Double.compare(first.scValues().get(i),
                    other.scValues().get(i)) != 0;
        }
        assertTrue(anyDifferent,
                "different random seeds must yield different trial results");

        // Within one run the trials themselves must not all be identical.
        boolean trialsDiffer = false;
        double firstSc = first.scValues().get(0);
        for (double sc : first.scValues()) {
            if (Double.compare(sc, firstSc) != 0) {
                trialsDiffer = true;
                break;
            }
        }
        assertTrue(trialsDiffer,
                "bootstrap trials must not all produce the same partition");
    }

    @Test
    void seedingDrawsOnlyDistinctInputVectors() {
        VectorSet vectors = createRandomVectorSet(10, 6);
        int k = 3;

        InfiniteCentroids centroids = new InfiniteCentroids(k, 6);
        BootstrapEngine.seedCentroidsRandomly(centroids, vectors, k,
                new Random(7));

        // Every centroid must equal the element array of some input vector,
        // and all k seeds must be distinct draws.
        int length = vectors.getVectorLength();
        List<String> candidates = vectors.getElements().stream()
                .map(bv -> toString((double[]) convert(bv.getEl()))).toList();
        java.util.Set<String> drawn = new java.util.HashSet<>();
        for (int i = 0; i < k; i++) {
            Centroid centroid = centroids.get(i);
            double[] values = new double[length];
            for (int j = 0; j < length; j++) {
                values[j] = centroid.get(j);
            }
            String rendered = toString(values);
            assertTrue(candidates.contains(rendered),
                    "each seed centroid must be one of the input vectors");
            assertTrue(drawn.add(rendered),
                    "seed centroids must be drawn without replacement");
        }
    }

    private static double[] convert(int[] src) {
        double[] dst = new double[src.length];
        for (int i = 0; i < src.length; i++) {
            dst[i] = src[i];
        }
        return dst;
    }

    private static String toString(double[] values) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(values[i]);
        }
        return sb.append("]").toString();
    }

    @Test
    void degenerateSingleClusterRunStillKeepsBestPartition() {
        // Single-cluster runs score the Double.MAX_VALUE sentinel on every
        // trial, so no strict improvement over the sentinel ever occurs — the
        // first trial must still seed the best-partition slot instead of
        // leaving the result without any partition.
        VectorSet vectors = createRandomVectorSet(10, 6);

        BootstrapResult result = BootstrapEngine.run(vectors,
                new BootstrapConfig(1, 2, 0, GLAConfig.DEFAULT));

        assertNotNull(result.bestPartition(),
                "a degenerate run must still keep a best partition");
        assertEquals(1, result.bestPartition().size());
    }

    @Test
    void zeroTrialsClampedToOne() {
        // numTrials is clamped to at least one: a configuration requesting
        // zero trials still produces exactly one trial's worth of results.
        VectorSet vectors = createRandomVectorSet(10, 6);

        BootstrapResult result = BootstrapEngine.run(vectors,
                defaultConfig(2, 0));

        assertEquals(1, result.scValues().size());
        assertEquals(1, result.stats().numTrials());
    }
}
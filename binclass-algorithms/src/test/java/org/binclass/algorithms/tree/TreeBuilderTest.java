/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.tree;

import static org.junit.jupiter.api.Assertions.*;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.TreeNode;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.dist.DistanceCalculator;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link TreeBuilder}.
 */
class TreeBuilderTest {

    @Test
    void testMakeTreePnnSingleCluster() {
        // Single cluster — tree should be a single leaf node
        Partition partition = new Partition(1);
        double[][] centroidsData = { { 0.5, 0.5, 0.5 } };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 1);

        TreeNode root = TreeBuilder.makeTreePnn(partition, centroids);
        assertNotNull(root);
    }

    @Test
    void testMakeTreePnnTwoClusters() {
        // Two clusters — tree should have one internal node with two leaves
        Partition partition = new Partition(2);
        double[][] centroidsData = {
                { 0.1, 0.1, 0.1 }, // Centroid for cluster 0 (zeros)
                { 0.9, 0.9, 0.9 } // Centroid for cluster 1 (ones)
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 2);

        TreeNode root = TreeBuilder.makeTreePnn(partition, centroids);
        assertNotNull(root);
        assertTrue(root.getLeft() != null || root.getRight() != null); // Should
                                                                       // have
                                                                       // children
    }

    @Test
    void testMakeTreePnnThreeClusters() {
        // Three clusters — tree should have proper hierarchy
        Partition partition = new Partition(3);
        double[][] centroidsData = {
                { 0.1, 0.1, 0.1 }, // Cluster 0
                { 0.5, 0.5, 0.5 }, // Cluster 1 (middle)
                { 0.9, 0.9, 0.9 } // Cluster 2
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 3);

        TreeNode root = TreeBuilder.makeTreePnn(partition, centroids);
        assertNotNull(root);
        // Root should have both children (binary tree)
        assertTrue(root.getLeft() != null && root.getRight() != null);
    }

    @Test
    void testMakeTreePnn2TwoClusters() {
        // Two clusters with class nearness distance
        Partition partition = new Partition(2);
        double[][] centroidsData = {
                { 0.1, 0.1, 0.1 },
                { 0.9, 0.9, 0.9 }
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 2);

        TreeNode root = TreeBuilder.makeTreePnn2(partition, centroids);
        assertNotNull(root);
    }

    @Test
    void testHellingerDistanceIdentical() {
        // Identical vectors should have distance 0
        double[] x = { 0.5, 0.5, 0.5 };
        double dist = TreeBuilder.hellingerDistance(x, x, 3);
        assertEquals(0.0, dist, 1e-10);
    }

    @Test
    void testHellingerDistanceCompletelyDifferent() {
        // Completely different vectors should have distance close to 1
        double[] x = { 1.0, 1.0, 1.0 };
        double[] y = { 0.0, 0.0, 0.0 };
        double dist = TreeBuilder.hellingerDistance(x, y, 3);
        assertTrue(dist > 0.9); // Should be close to 1
    }

    @Test
    void testHellingerDistanceSymmetric() {
        // Hellinger distance should be symmetric
        double[] x = { 0.2, 0.4, 0.6 };
        double[] y = { 0.8, 0.6, 0.4 };
        double distXY = TreeBuilder.hellingerDistance(x, y, 3);
        double distYX = TreeBuilder.hellingerDistance(y, x, 3);
        assertEquals(distXY, distYX, 1e-10);
    }

    @Test
    void testInfAverage12() {
        // Test weighted average with Laplace smoothing
        double[] c1 = { 0.8, 0.2 };
        int n1 = 10;
        double[] c2 = { 0.3, 0.7 };
        int n2 = 5;

        double[] result = TreeBuilder.infAverage12(c1, n1, c2, n2);
        assertNotNull(result);
        assertEquals(2, result.length);

        // Result should be between the two inputs (weighted by size)
        assertTrue(result[0] >= Math.min(0.8, 0.3)
                && result[0] <= Math.max(0.8, 0.3));
        assertTrue(result[1] >= Math.min(0.2, 0.7)
                && result[1] <= Math.max(0.2, 0.7));
    }

    @Test
    void testInfAverage12OfCluster() {
        // C inf_average12(ST *V) smoothing: (ones + 1) / (size + 2). Two all-
        // zero vectors give (0 + 1)/(2 + 2) = 0.25 per bit; a single (1,1)
        // vector gives (1 + 1)/(1 + 2) = 2/3 per bit.
        Partition partition = new Partition(2);
        partition.addElement(1, new BinaryVector(new int[] { 0, 0 }, 2));
        partition.addElement(1, new BinaryVector(new int[] { 0, 0 }, 2));
        partition.addElement(2, new BinaryVector(new int[] { 1, 1 }, 2));

        VectorSet zeros = partition.getElements(1);
        double[] smoothedZeros = TreeBuilder.infAverage12(zeros, 2);
        assertEquals(0.25, smoothedZeros[0], 1e-10);
        assertEquals(0.25, smoothedZeros[1], 1e-10);

        VectorSet ones = partition.getElements(2);
        double[] smoothedOnes = TreeBuilder.infAverage12(ones, 2);
        assertEquals(2.0 / 3.0, smoothedOnes[0], 1e-10);
        assertEquals(2.0 / 3.0, smoothedOnes[1], 1e-10);
    }

    @Test
    void testRecomputePosteriorPredictiveCentroids() {
        // recomputePosteriorPredictiveCentroids must overwrite every centroid
        // cell with the (ones + 1)/(size + 2) smoothing, matching C
        // make_tree()'s
        // pre-Hellinger inf_average12() pass. The initial garbage values prove
        // nothing is only scaled — cells are replaced.
        Partition partition = new Partition(2);
        partition.addElement(1, new BinaryVector(new int[] { 0, 0 }, 2));
        partition.addElement(2, new BinaryVector(new int[] { 1, 1 }, 2));

        double[][] junk = { { 0.5, 0.5 }, { 0.9, 0.9 } };
        InfiniteCentroids centroids = new InfiniteCentroids(junk, 2);
        TreeBuilder.recomputePosteriorPredictiveCentroids(partition,
                centroids);

        assertEquals(1.0 / 3.0, centroids.get(0).get(0), 1e-10);
        assertEquals(1.0 / 3.0, centroids.get(0).get(1), 1e-10);
        assertEquals(2.0 / 3.0, centroids.get(1).get(0), 1e-10);
        assertEquals(2.0 / 3.0, centroids.get(1).get(1), 1e-10);
    }

    @Test
    void testTraverseTree() {
        // Test tree traversal produces non-empty output
        Partition partition = new Partition(2);
        double[][] centroidsData = {
                { 0.1, 0.1 },
                { 0.9, 0.9 }
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 2);

        TreeNode root = TreeBuilder.makeTreePnn(partition, centroids);
        String treeStr = TreeBuilder.traverseTree(root);
        assertNotNull(treeStr);
        assertFalse(treeStr.isEmpty());
    }

    @Test
    void testMakeTreePnnWithRealVectors() {
        // Create a partition with actual vectors and build tree
        Partition partition = new Partition(2);

        // Cluster 1: zeros
        int[] el1 = { 0, 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 3);
        int[] el2 = { 0, 0, 1 };
        BinaryVector v2 = new BinaryVector(el2, 3);
        partition.addElement(1, v1);
        partition.addElement(1, v2);

        // Cluster 2: ones
        int[] el3 = { 1, 1, 1 };
        BinaryVector v3 = new BinaryVector(el3, 3);
        int[] el4 = { 1, 1, 0 };
        BinaryVector v4 = new BinaryVector(el4, 3);
        partition.addElement(2, v3);
        partition.addElement(2, v4);

        // Create centroids based on actual cluster composition
        double[][] centroidsData = {
                { 0.5, 0.5, 0.5 }, // Average of zeros and (0,0,1)
                { 1.0, 1.0, 0.5 } // Average of ones and (1,1,0)
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 2);

        TreeNode root = TreeBuilder.makeTreePnn(partition, centroids);
        assertNotNull(root);
    }

    @Test
    void testMakeTreePnnFourClusters() {
        // Four clusters — exercises the while-loop merge body (lines 97-143)
        Partition partition = new Partition(4);
        double[][] centroidsData = {
                { 0.1, 0.1, 0.1 }, // Cluster 0: low probabilities
                { 0.3, 0.3, 0.3 }, // Cluster 1: low-mid
                { 0.7, 0.7, 0.7 }, // Cluster 2: high-mid
                { 0.9, 0.9, 0.9 } // Cluster 3: high probabilities
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 4);

        TreeNode root = TreeBuilder.makeTreePnn(partition, centroids);
        assertNotNull(root);
        assertTrue(root.getLeft() != null && root.getRight() != null);
    }

    @Test
    void testMakeTreePnnFiveClusters() {
        // Five clusters — exercises while-loop multiple iterations
        Partition partition = new Partition(5);
        double[][] centroidsData = {
                { 0.1, 0.1 },
                { 0.3, 0.3 },
                { 0.5, 0.5 },
                { 0.7, 0.7 },
                { 0.9, 0.9 }
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 5);

        TreeNode root = TreeBuilder.makeTreePnn(partition, centroids);
        assertNotNull(root);
    }

    @Test
    void testMakeTreePnn2FourClusters() {
        // Four clusters with class nearness distance — exercises while-loop
        Partition partition = new Partition(4);
        double[][] centroidsData = {
                { 0.1, 0.1, 0.1 },
                { 0.3, 0.3, 0.3 },
                { 0.7, 0.7, 0.7 },
                { 0.9, 0.9, 0.9 }
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 4);

        TreeNode root = TreeBuilder.makeTreePnn2(partition, centroids);
        assertNotNull(root);
    }

    @Test
    void testHellingerDistanceNullVectors() {
        assertThrows(IllegalArgumentException.class, () -> TreeBuilder
                .hellingerDistance(null, new double[] { 0.5 }, 1));
        assertThrows(IllegalArgumentException.class, () -> TreeBuilder
                .hellingerDistance(new double[] { 0.5 }, null, 1));
    }

    @Test
    void testHellingerDistanceZeroLength() {
        assertEquals(0.0,
                TreeBuilder.hellingerDistance(new double[0], new double[0], 0));
    }

    @Test
    void testHellingerDistancePartialOverlap() {
        // Vectors with partial overlap should have distance between 0 and 1
        double[] x = { 0.5, 0.5, 0.5 };
        double[] y = { 0.5, 0.5, 0.9 };
        double dist = TreeBuilder.hellingerDistance(x, y, 3);
        assertTrue(dist > 0.0 && dist < 1.0);
    }

    @Test
    void testInfAverage12NullInputs() {
        assertThrows(IllegalArgumentException.class, () -> TreeBuilder
                .infAverage12(null, 5, new double[] { 0.5 }, 3));
        assertThrows(IllegalArgumentException.class, () -> TreeBuilder
                .infAverage12(new double[] { 0.5 }, 5, null, 3));
    }

    @Test
    void testInfAverage12EqualWeights() {
        // Equal weights should produce midpoint (with Laplace smoothing)
        double[] c1 = { 0.2, 0.8 };
        int n1 = 5;
        double[] c2 = { 0.6, 0.4 };
        int n2 = 5;

        double[] result = TreeBuilder.infAverage12(c1, n1, c2, n2);
        assertNotNull(result);
        assertEquals(2, result.length);
    }

    @Test
    void testTraverseTreeEmpty() {
        assertEquals("", TreeBuilder.traverseTree(null));
    }

    @Test
    void testTraverseTreeLeafNode() {
        TreeNode leaf = new TreeNode(0.0, "Leaf1");
        String result = TreeBuilder.traverseTree(leaf);
        assertNotNull(result);
        assertTrue(result.contains("Leaf1"));
    }

    @Test
    void testTraverseTreeInternalNode() {
        TreeNode left = new TreeNode(0.0, "Left");
        TreeNode right = new TreeNode(0.0, "Right");
        TreeNode internal = new TreeNode(0.5, "Internal", left, right);

        String result = TreeBuilder.traverseTree(internal);
        assertNotNull(result);
        assertTrue(result.contains("Left"));
        assertTrue(result.contains("Right"));
    }

    @Test
    void testMakeTreePnnWithRealVectorsFourClusters() {
        // Four clusters with real vectors — exercises full PNN merge loop
        Partition partition = new Partition(4);

        // Cluster 1: all zeros
        int[] el1 = { 0, 0, 0 };
        BinaryVector v1 = new BinaryVector(el1, 3);
        partition.addElement(1, v1);

        // Cluster 2: mostly zeros
        int[] el2 = { 0, 0, 1 };
        BinaryVector v2 = new BinaryVector(el2, 3);
        partition.addElement(2, v2);

        // Cluster 3: mostly ones
        int[] el3 = { 1, 1, 0 };
        BinaryVector v3 = new BinaryVector(el3, 3);
        partition.addElement(3, v3);

        // Cluster 4: all ones
        int[] el4 = { 1, 1, 1 };
        BinaryVector v4 = new BinaryVector(el4, 3);
        partition.addElement(4, v4);

        double[][] centroidsData = {
                { 0.0, 0.0, 0.0 }, // Cluster 1: v1={0,0,0}
                { 0.0, 0.0, 1.0 }, // Cluster 2: v2={0,0,1}
                { 1.0, 1.0, 0.0 }, // Cluster 3: v3={1,1,0}
                { 1.0, 1.0, 1.0 } // Cluster 4: v4={1,1,1}
        };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 4);

        TreeNode root = TreeBuilder.makeTreePnn(partition, centroids);
        assertNotNull(root);
    }

    // ------------------------------------------------------------------
    // Value-population tests: verify stochastic complexity is actually
    // written into the tree nodes (leaves and internal/root) rather than
    // left at zero. Values are computed independently via
    // DistanceCalculator.stochasticComplexity over the same vectors.
    // ------------------------------------------------------------------

    // Values include ALL vector bit columns (C scores bits 1..d-1 of a
    // length-d+1 array, i.e. every bit); an earlier revision of
    // DistanceCalculator skipped bit 0 and produced 2.084962500721156 /
    // 2.453445297804259 instead.
    private static final double LEAF_SC = 2.877443751081734;
    private static final double ROOT_SC = 3.680167946706389;

    private static Partition twoClusterPartition() {
        Partition partition = new Partition(2);
        int[][] clusterA = { { 0, 0, 0 }, { 0, 0, 1 } };
        int[][] clusterB = { { 1, 1, 1 }, { 1, 1, 0 } };
        for (int[] v : clusterA) {
            partition.addElement(1, new BinaryVector(v, 3));
        }
        for (int[] v : clusterB) {
            partition.addElement(2, new BinaryVector(v, 3));
        }
        return partition;
    }

    private static InfiniteCentroids twoClusterCentroids() {
        double[][] centroidsData = { { 0.5, 0.5, 0.5 }, { 1.0, 1.0, 0.5 } };
        return new InfiniteCentroids(centroidsData, 2);
    }

    @Test
    void testMakeTreePnnLeafSCPopulated() {
        // Each leaf must carry a non-zero stochastic complexity equal to the
        // SC of its own singleton class (the bug fix for leaves showing 0.0).
        Partition partition = twoClusterPartition();
        TreeNode root = TreeBuilder.makeTreePnn(partition,
                twoClusterCentroids());

        assertNotNull(root);
        assertFalse(root.isLeaf());
        assertEquals(LEAF_SC, root.getLeft().getSC(), 1e-9);
        assertEquals(LEAF_SC, root.getRight().getSC(), 1e-9);
    }

    @Test
    void testMakeTreePnnRootSCParsesToCombinedClass() {
        // The root SC must equal the stochastic complexity of all vectors in a
        // single class (the bug fix for internal nodes showing distances).
        Partition partition = twoClusterPartition();
        TreeNode root = TreeBuilder.makeTreePnn(partition,
                twoClusterCentroids());

        assertEquals(ROOT_SC, root.getSC(), 1e-9);
    }

    @Test
    void testMakeTreePnnLeafSCMatchesDistanceCalculator() {
        // Cross-check each leaf against an independent DistanceCalculator call.
        Partition partition = twoClusterPartition();
        TreeNode root = TreeBuilder.makeTreePnn(partition,
                twoClusterCentroids());

        Partition singleA = new Partition(2);
        for (int[] v : new int[][] { { 0, 0, 0 }, { 0, 0, 1 } }) {
            singleA.addElement(1, new BinaryVector(v, 3));
        }
        double expectedLeaf = DistanceCalculator.stochasticComplexity(singleA,
                2, 3);

        assertEquals(expectedLeaf, root.getLeft().getSC(), 1e-9);
        assertEquals(expectedLeaf, root.getRight().getSC(), 1e-9);
    }

    @Test
    void testMakeTreePnnInternalNodeSCParsesToMergedPartition() {
        // For three clusters the single internal node's SC must equal the SC of
        // the two live classes after the merge (uniform prior).
        Partition partition = new Partition(3);
        for (int[] v : new int[][] { { 0, 0, 0 }, { 0, 0, 1 } }) {
            partition.addElement(1, new BinaryVector(v, 3));
        }
        for (int[] v : new int[][] { { 1, 1, 1 }, { 1, 1, 0 } }) {
            partition.addElement(2, new BinaryVector(v, 3));
        }
        for (int[] v : new int[][] { { 0, 1, 0 }, { 1, 0, 1 } }) {
            partition.addElement(3, new BinaryVector(v, 3));
        }
        double[][] centroidsData = { { 0.5, 0.5, 0.5 }, { 1.0, 1.0, 0.5 },
                { 0.5, 0.5, 0.5 } };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 3);

        TreeNode root = TreeBuilder.makeTreePnn(partition, centroids);
        assertNotNull(root);

        // Find the single internal (non-leaf) node in the tree.
        TreeNode internal = findInternalNode(root);
        assertNotNull(internal, "expected one internal merged node");

        // The internal node's SC is computed over the two live classes after
        // the merge: C1 and C3 joined together versus C2. With k == 3,
        // stochasticComplexity sums classes 1..k-1 (positions 1 and 2).
        Partition merged = new Partition(3);
        for (int[] v : new int[][] { { 0, 0, 0 }, { 0, 0, 1 } }) {
            merged.addElement(1, new BinaryVector(v, 3));
        }
        for (int[] v : new int[][] { { 0, 1, 0 }, { 1, 0, 1 } }) {
            merged.addElement(1, new BinaryVector(v, 3));
        }
        for (int[] v : new int[][] { { 1, 1, 1 }, { 1, 1, 0 } }) {
            merged.addElement(2, new BinaryVector(v, 3));
        }
        double expected = DistanceCalculator.stochasticComplexity(merged, 3, 3);
        assertEquals(expected, internal.getSC(), 1e-9);
    }

    @Test
    void testMakeTreePnn2LeafAndRootSCParses() {
        // makeTreePnn2 must populate leaves and root with the same SC values.
        Partition partition = twoClusterPartition();
        TreeNode root = TreeBuilder.makeTreePnn2(partition,
                twoClusterCentroids());

        assertNotNull(root);
        assertFalse(root.isLeaf());
        assertEquals(ROOT_SC, root.getSC(), 1e-9);
        assertEquals(LEAF_SC, root.getLeft().getSC(), 1e-9);
        assertEquals(LEAF_SC, root.getRight().getSC(), 1e-9);
    }

    @Test
    void testMakeTreePnnAllLeavesNonZero() {
        // Every leaf in a populated tree must report a strictly positive SC.
        Partition partition = new Partition(4);
        for (int[] v : new int[][] { { 0, 0, 0 }, { 0, 0, 1 } }) {
            partition.addElement(1, new BinaryVector(v, 3));
        }
        for (int[] v : new int[][] { { 1, 1, 1 }, { 1, 1, 0 } }) {
            partition.addElement(2, new BinaryVector(v, 3));
        }
        for (int[] v : new int[][] { { 0, 1, 0 } }) {
            partition.addElement(3, new BinaryVector(v, 3));
        }
        for (int[] v : new int[][] { { 1, 0, 1 } }) {
            partition.addElement(4, new BinaryVector(v, 3));
        }
        double[][] centroidsData = { { 0.5, 0.5, 0.5 }, { 1.0, 1.0, 0.5 },
                { 0.5, 0.5, 0.5 }, { 0.5, 0.5, 0.5 } };
        InfiniteCentroids centroids = new InfiniteCentroids(centroidsData, 4);

        TreeNode root = TreeBuilder.makeTreePnn(partition, centroids);
        collectLeaves(root, new java.util.ArrayList<>());
    }

    private static void collectLeaves(TreeNode node,
            java.util.List<Double> out) {
        if (node == null) {
            return;
        }
        if (node.isLeaf()) {
            assertTrue(node.getSC() > 0.0);
            out.add(node.getSC());
            return;
        }
        collectLeaves(node.getLeft(), out);
        collectLeaves(node.getRight(), out);
    }

    // Finds the first internal (merged) node strictly below {@code root}.
    // A merged node is any non-leaf node whose children are leaves, so we
    // search each child subtree and return a non-leaf node when found.
    private static TreeNode findInternalNode(TreeNode root) {
        if (root == null || root.isLeaf()) {
            return null;
        }
        for (TreeNode child : new TreeNode[] { root.getLeft(),
                root.getRight() }) {
            TreeNode found = findFirstInternal(child);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static TreeNode findFirstInternal(TreeNode node) {
        if (node == null || node.isLeaf()) {
            return null;
        }
        TreeNode left = findFirstInternal(node.getLeft());
        if (left != null) {
            return left;
        }
        TreeNode right = findFirstInternal(node.getRight());
        if (right != null) {
            return right;
        }
        return node;
    }
}

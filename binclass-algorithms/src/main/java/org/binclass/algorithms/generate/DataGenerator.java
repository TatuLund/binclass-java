/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.generate;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Centroid;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;

/**
 * Generates synthetic binary vectors for testing and demonstration.
 * <p>
 * Mirrors functions from {@code gendat.c} in the original C codebase: produces
 * random binary vectors using various probability distributions including
 * Bernoulli, Markov chain, and uniform random generation. These generators are
 * useful for creating test datasets with known properties.
 * </p>
 * <p>
 * Key operations:
 * <ul>
 * <li>{@link #bernoulliGen(Partition, int)} — generates vectors using Bernoulli
 * distribution based on cluster centroids</li>
 * <li>{@link #markovGen(VectorSet, int)} — generates Markov chain sequences by
 * building a prefix-tree automaton of the existing vectors' dependencies</li>
 * <li>{@link #vectorGen(VectorSet, int)} — generates random binary vectors
 * using uniform distribution</li>
 * <li>{@link #randomGen(int)} — generates a single random binary vector of
 * specified length</li>
 * </ul>
 * Each generator also has a {@code uniqueVectors} overload that drops duplicate
 * vectors (equality by bit content) before returning, mirroring the C
 * {@code unique_vectors} filter.
 * </p>
 */
public final class DataGenerator {

    private static final String PARTITION_MUST_NOT_BE_NULL = "Partition must not be null";
    private static final String VECTOR_SET_MUST_NOT_BE_NULL = "VectorSet must not be null";

    /** Default random number generator for reproducible results */
    private static final Random DEFAULT_RANDOM = new Random(42); // Seed 42 for
                                                                 // reproducibility

    /**
     * Class-name label stamped on Bernoulli-generated vectors, mirroring the C
     * {@code bv_set_name(x,"BERN DATA")} call in {@code gendat.c}.
     */
    private static final String BERN_LABEL = "BERN DATA";
    /**
     * Class-name label stamped on Markov-generated vectors, mirroring the C
     * {@code bv_set_name(x,"MARC PROC")} call in {@code gendat.c}.
     */
    private static final String MARKOV_LABEL = "MARC PROC";
    /**
     * Class-name label stamped on random-generated vectors, mirroring the C
     * {@code bv_set_name(x,"RAND VECT")} call in {@code gendat.c}.
     */
    private static final String RAND_LABEL = "RAND VECT";

    private DataGenerator() {
        // Utility class — prevent instantiation
    }

    /**
     * Stamps a generated vector with the generator's class-name label and a
     * zero-padded sequential id, mirroring the {@code bv_set_name()} /
     * {@code bv_set_id()} calls the C generators make in {@code gendat.c}. The
     * id stays numeric so it aligns with the id column of input data files when
     * the generated set is written back out (§14.6).
     *
     * @param bv
     *            the freshly generated vector to label
     * @param label
     *            the generator-specific class-name label
     * @param index
     *            zero-based position of this vector within the generated set
     */
    private static void label(BinaryVector bv, String label, int index) {
        bv.setClassName(label);
        bv.setStrain(String.format("%05d", index + 1));
    }

    /**
     * Generates binary vectors using Bernoulli distribution based on cluster
     * centroids.
     * <p>
     * Equivalent to C function {@code bernouli_gen()} from {@code gendat.c}.
     * For each bit position, generates a random value (0 or 1) with probability
     * equal to the centroid's probability at that position. This creates
     * vectors that statistically match the cluster's expected distribution.
     * </p>
     * <p>
     * Algorithm:
     * <ol>
     * <li>For each of the specified amount of vectors</li>
     * <li>For each bit position in the vector</li>
     * <li>Generate random number and compare to centroid probability</li>
     * <li>If random &lt; probability, set bit to 1, otherwise 0</li>
     * </ol>
     * </p>
     *
     * @param partition
     *            the partition containing cluster centroids (uses first k
     *            clusters)
     * @param amount
     *            number of vectors to generate per cluster
     * @return a VectorSet containing all generated vectors
     */
    public static VectorSet bernoulliGen(Partition partition, int amount) {
        return bernoulliGen(partition, amount, false);
    }

    /**
     * Generates binary vectors using Bernoulli distribution based on cluster
     * centroids, optionally dropping duplicate vectors before returning.
     * <p>
     * Equivalent to {@link #bernoulliGen(Partition, int)} except that when
     * {@code uniqueVectors} is true, vectors with duplicate bit content
     * (equality by bit pattern, keeping the first occurrence) are removed from
     * the returned set, mirroring C's {@code unique_vectors} filter in
     * {@code gendat.c}. The filter post-processes the generated vectors — at
     * most {@code amount * k} are produced, so the result may hold fewer than
     * {@code amount} vectors per cluster when duplicates occur.
     * </p>
     *
     * @param partition
     *            the partition containing cluster centroids (uses first k
     *            clusters)
     * @param amount
     *            number of vectors to generate per cluster
     * @param uniqueVectors
     *            when true, drop duplicate vectors (equal bit content) before
     *            returning
     * @return a VectorSet containing the generated (optionally deduplicated)
     *         vectors
     */
    public static VectorSet bernoulliGen(Partition partition, int amount,
            boolean uniqueVectors) {
        Objects.requireNonNull(partition, PARTITION_MUST_NOT_BE_NULL);

        VectorSet result = new VectorSet();
        int k = partition.size(); // 1-based count of clusters

        // Get vector length from first cluster's first vector
        Centroid firstCentroid = getClusterCentroid(partition, 1);
        int l = firstCentroid.getLength();

        int generated = 0;
        for (int i = 0; i < amount; i++) {
            for (int c = 1; c <= k; c++) {
                Centroid centroid = getClusterCentroid(partition, c);
                int[] el = new int[l];

                // Generate vector using Bernoulli distribution
                for (int bit = 0; bit < l; bit++) {
                    double prob = centroid.getArray()[bit];
                    if (DEFAULT_RANDOM.nextDouble() < prob) {
                        el[bit] = 1;
                    } else {
                        el[bit] = 0;
                    }
                }

                BinaryVector bv = new BinaryVector(el, l);
                label(bv, BERN_LABEL, generated++);
                result.addElement(bv);
            }
        }

        return uniqueVectors ? dedupeByContent(result) : result;
    }

    /**
     * Generates binary vectors using Markov chain transitions from existing
     * data.
     * <p>
     * Equivalent to C function {@code markov_gen()} from {@code gendat.c}.
     * Builds an automaton (prefix tree) from the input vector set: each node
     * counts how many times training vectors followed the node's prefix with a
     * 1 versus a 0, and holds a child node for each next bit. The counts are
     * normalized into transition probabilities ({@code fix_automata} in C),
     * then each generated vector walks the automaton bit by bit, choosing the
     * next bit with probability {@code oneProb} at the current node. This
     * preserves the full prefix dependencies present in the original data —
     * unlike a plain order-1 chain, generated data classifies similarly to the
     * input.
     * </p>
     *
     * @param vectors
     *            the input VectorSet to learn the Markov automaton from
     * @param amount
     *            number of new vectors to generate
     * @return a VectorSet containing all generated vectors
     */
    public static VectorSet markovGen(VectorSet vectors, int amount) {
        return markovGen(vectors, amount, false);
    }

    /**
     * Generates Markov chain sequences from existing data, optionally dropping
     * duplicate vectors before returning.
     * <p>
     * Equivalent to {@link #markovGen(VectorSet, int)} except that when
     * {@code uniqueVectors} is true, vectors with duplicate bit content
     * (equality by bit pattern, keeping the first occurrence) are removed from
     * the returned set, mirroring C's {@code unique_vectors} filter in
     * {@code gendat.c}. The filter post-processes the generated vectors — at
     * most {@code amount} are produced, so the result may hold fewer vectors
     * when duplicates occur.
     * </p>
     *
     * @param vectors
     *            the input VectorSet to learn the Markov automaton from
     * @param amount
     *            number of new vectors to generate
     * @param uniqueVectors
     *            when true, drop duplicate vectors (equal bit content) before
     *            returning
     * @return a VectorSet containing the generated (optionally deduplicated)
     *         vectors
     */
    public static VectorSet markovGen(VectorSet vectors, int amount,
            boolean uniqueVectors) {
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);

        if (vectors.isEmpty()) {
            return new VectorSet();
        }

        // Get vector length from first vector
        BinaryVector first = vectors.iterator().next();
        int l = first.getLength();

        // Build the prefix-tree automaton from the input set and normalize
        // its counts into transition probabilities (C's markov_gen():
        // add_to_automata + fix_automata).
        AutomatonNode root = new AutomatonNode();
        for (BinaryVector bv : vectors) {
            addToAutomaton(root, bv.getEl());
        }
        fixAutomaton(root);

        VectorSet result = new VectorSet();

        for (int i = 0; i < amount; i++) {
            int[] el = new int[l];

            // Walk the automaton bit by bit: choose the next bit with the
            // node's learned one-probability, then follow the matching child
            // (C's markov_gen() generation loop).
            AutomatonNode node = root;
            for (int j = 0; j < l; j++) {
                int bit = DEFAULT_RANDOM.nextDouble() < node.oneProb ? 1 : 0;
                el[j] = bit;
                if (bit == 1 && node.one != null) {
                    node = node.one;
                } else if (node.zero != null) {
                    node = node.zero;
                } else {
                    // Mirrors C's internal_error(): the automaton has no
                    // node for the generated prefix.
                    throw new IllegalStateException(
                            "Markov automaton has no node for the generated prefix");
                }
            }

            BinaryVector bv = new BinaryVector(el, l);
            label(bv, MARKOV_LABEL, i);
            result.addElement(bv);
        }

        return uniqueVectors ? dedupeByContent(result) : result;
    }

    /**
     * One node of the Markov automaton, mirroring the C {@code Automata} struct
     * from {@code gendat.c}. {@code oneProb}/{@code zeroProb} double as the
     * training counters and, after {@link #fixAutomaton} normalizes them, as
     * the transition probabilities of the next bit given this node's prefix;
     * {@code one}/{@code zero} are the child nodes reached when the next bit is
     * 1 or 0.
     */
    private static final class AutomatonNode {
        double oneProb = 0.0;
        double zeroProb = 0.0;
        AutomatonNode one;
        AutomatonNode zero;
    }

    /**
     * Feeds one training vector into the automaton, mirroring C's
     * {@code add_to_automata()}: for every bit position, the current node's
     * counter for that bit is incremented and the walk descends into the
     * matching child, creating it on first use.
     *
     * @param root
     *            the automaton tree to extend
     * @param el
     *            the bits of one training vector
     */
    private static void addToAutomaton(AutomatonNode root, int[] el) {
        AutomatonNode node = root;
        for (int bit : el) {
            AutomatonNode next;
            if (bit == 1) {
                node.oneProb += 1.0;
                if (node.one == null) {
                    node.one = new AutomatonNode();
                }
                next = node.one;
            } else {
                node.zeroProb += 1.0;
                if (node.zero == null) {
                    node.zero = new AutomatonNode();
                }
                next = node.zero;
            }
            node = next;
        }
    }

    /**
     * Normalizes every node's counters into transition probabilities, mirroring
     * C's {@code fix_automata()}: oneProb and zeroProb are divided by their sum
     * (floored at 1.0 so unseen contexts stay at probability zero).
     *
     * @param node
     *            the current node; its children are fixed recursively
     */
    private static void fixAutomaton(AutomatonNode node) {
        if (node == null) {
            return;
        }
        double n = node.oneProb + node.zeroProb;
        if (n < 1.0) {
            n = 1.0;
        }
        node.oneProb /= n;
        node.zeroProb /= n;
        fixAutomaton(node.one);
        fixAutomaton(node.zero);
    }

    /**
     * Generates random binary vectors using uniform distribution.
     * <p>
     * Equivalent to C function {@code vector_gen()} from {@code gendat.c}.
     * Creates completely random binary vectors where each bit has 50%
     * probability of being 0 or 1, independent of other positions. Useful for
     * baseline testing.
     * </p>
     * <p>
     * Algorithm:
     * <ol>
     * <li>For each vector to generate</li>
     * <li>For each bit position</li>
     * <li>Generate random number and set bit to 1 if &lt; 0.5, otherwise 0</li>
     * </ol>
     * </p>
     *
     * @param vectors
     *            the input VectorSet (used only for vector length)
     * @param amount
     *            number of random vectors to generate
     * @return a VectorSet containing all generated random vectors
     */
    public static VectorSet vectorGen(VectorSet vectors, int amount) {
        return vectorGen(vectors, amount, false);
    }

    /**
     * Generates random binary vectors using uniform distribution, optionally
     * dropping duplicate vectors before returning.
     * <p>
     * Equivalent to {@link #vectorGen(VectorSet, int)} except that when
     * {@code uniqueVectors} is true, vectors with duplicate bit content
     * (equality by bit pattern, keeping the first occurrence) are removed from
     * the returned set, mirroring C's {@code unique_vectors} filter in
     * {@code gendat.c}. The filter post-processes the generated vectors — at
     * most {@code amount} are produced, so the result may hold fewer vectors
     * when duplicates occur.
     * </p>
     *
     * @param vectors
     *            the input VectorSet (used only for vector length)
     * @param amount
     *            number of random vectors to generate
     * @param uniqueVectors
     *            when true, drop duplicate vectors (equal bit content) before
     *            returning
     * @return a VectorSet containing the generated (optionally deduplicated)
     *         random vectors
     */
    public static VectorSet vectorGen(VectorSet vectors, int amount,
            boolean uniqueVectors) {
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);

        if (vectors.isEmpty()) {
            return new VectorSet();
        }

        // Get vector length from first vector
        BinaryVector first = vectors.iterator().next();
        int l = first.getLength();

        VectorSet result = new VectorSet();

        for (int i = 0; i < amount; i++) {
            int[] el = new int[l];

            // Generate random binary vector with uniform distribution
            for (int bit = 0; bit < l; bit++) {
                el[bit] = DEFAULT_RANDOM.nextDouble() < 0.5 ? 1 : 0;
            }

            BinaryVector bv = new BinaryVector(el, l);
            label(bv, RAND_LABEL, i);
            result.addElement(bv);
        }

        return uniqueVectors ? dedupeByContent(result) : result;
    }

    /**
     * Generates a single random binary vector of specified length.
     * <p>
     * Equivalent to C function {@code random_gen()} from {@code gendat.c}.
     * Creates a completely random binary vector where each bit has 50%
     * probability of being 0 or 1, independent of other positions. Useful for
     * quick testing.
     * </p>
     * <p>
     * Algorithm:
     * <ol>
     * <li>For each bit position from 0 to length-1</li>
     * <li>Generate random number and set bit to 1 if &lt; 0.5, otherwise 0</li>
     * </ol>
     * </p>
     *
     * @param amount
     *            the length of the vector (number of bits)
     * @return a single random BinaryVector with the specified length
     */
    public static BinaryVector randomGen(int amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException(
                    "Amount must be positive, got: " + amount);
        }

        int[] el = new int[amount];

        // Generate random binary vector with uniform distribution
        for (int i = 0; i < amount; i++) {
            el[i] = DEFAULT_RANDOM.nextDouble() < 0.5 ? 1 : 0;
        }

        BinaryVector bv = new BinaryVector(el, amount);
        label(bv, RAND_LABEL, 0);
        return bv;
    }

    /**
     * Drops duplicate vectors from {@code vectors}, keeping the first
     * occurrence of each distinct bit pattern (equality by bit content).
     * <p>
     * Java's {@link VectorSet} deduplicates by object identity only, so
     * generated vectors carrying identical bits would otherwise all be kept;
     * this helper implements the C {@code unique_vectors} semantics used by the
     * generators' {@code uniqueVectors} overloads.
     * </p>
     *
     * @param vectors
     *            the vectors to filter
     * @return a new VectorSet holding one vector per distinct bit pattern, in
     *         first-seen order
     */
    private static VectorSet dedupeByContent(VectorSet vectors) {
        VectorSet unique = new VectorSet();
        Set<String> seen = new HashSet<>();
        for (BinaryVector bv : vectors) {
            if (seen.add(Arrays.toString(bv.getEl()))) {
                unique.addElement(bv);
            }
        }
        return unique;
    }

    /**
     * Retrieves the centroid for a specific cluster in the partition.
     * <p>
     * Helper method that extracts centroid data from partition's vector
     * composition. Computes average bit values across all vectors in the
     * cluster to form the probability distribution.
     * </p>
     *
     * @param partition
     *            the partition containing clusters
     * @param clusterIndex
     *            1-based index of the target cluster
     * @return a Centroid representing the cluster's average bit probabilities
     */
    private static Centroid getClusterCentroid(Partition partition,
            int clusterIndex) {
        VectorSet clusterVectors = partition.getElements(clusterIndex);

        if (clusterVectors.isEmpty()) {
            throw new IllegalStateException(
                    "Cluster " + clusterIndex + " is empty");
        }

        // Get vector length from first vector in cluster
        BinaryVector first = clusterVectors.iterator().next();
        int l = first.getLength();

        // Compute average bit values across all vectors in cluster
        double[] avgBits = new double[l];
        int count = 0;

        for (BinaryVector bv : clusterVectors) {
            int[] el = bv.getEl();
            for (int i = 0; i < l && i < el.length; i++) {
                avgBits[i] += el[i];
            }
            count++;
        }

        // Normalize to get probabilities
        if (count > 0) {
            for (int i = 0; i < l; i++) {
                avgBits[i] /= count;
            }
        }

        return new Centroid(avgBits, l, 1.0); // Default weight of 1.0
    }
}

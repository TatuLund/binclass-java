/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.algorithms.classify;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import org.binclass.algorithms.core.AlgorithmConfig;
import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Centroid;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.data.DoubleVector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Mixture classifier implementing the EM (Expectation-Maximization) algorithm.
 * <p>
 * Mirrors functions from {@code mixture.c} in the original C codebase: performs
 * mixture classification using Bernoulli distributions weighted by class
 * priors. The EM algorithm iteratively refines centroid estimates and class
 * weights to maximize the likelihood of observing the data under a mixture
 * model.
 * </p>
 * <p>
 * Key operations, each traced to its C counterpart:
 * <ul>
 * <li>{@link #applyMixtureClassifier(VectorSet, InfiniteCentroids, int)} — runs
 * full EM algorithm; equivalent to C {@code mixture_classifier()} including its
 * initialization ({@code random_weights()} + {@code pick_centroids()}),
 * iteration order ({@code update_weights()} → {@code update_centroids()} →
 * {@code calculate_matrix()}) and convergence rule (stop when the
 * log<sub>2</sub> mixture likelihood changes by no more than
 * {@code _L_EPSILON = 0.1}).</li>
 * <li>{@link #pickCentroids(VectorSet, InfiniteCentroids)} — equivalent to C
 * {@code pick_centroids()}: seeds centroids from randomly chosen data vectors
 * using the {@code (1 + x) / 3} smoothing.</li>
 * <li>{@link #calculateMatrix(InfiniteCentroids, VectorSet, DoubleVector, int)}
 * — computes posterior probability matrix (E-step); equivalent to C
 * {@code calculate_matrix()}, evaluated in the log domain to avoid the
 * underflow the C code warns about for long vectors.</li>
 * <li>{@link #updateWeights(DoubleVector, double[][], int, int)} — updates
 * class weights from posterior probabilities; equivalent to C
 * {@code update_weights()}.</li>
 * <li>{@link #updateCentroids(InfiniteCentroids, double[][], VectorSet, int, int, int)}
 * — re-estimates centroids from weighted data (M-step); equivalent to C
 * {@code update_centroids()}.</li>
 * <li>{@link #mixtureLikelihood(VectorSet, InfiniteCentroids, DoubleVector, int)}
 * — equivalent to C {@code mixture_likelihood()}: the sum of log<sub>2</sub>
 * marginal probabilities {@code m_fM()} over all vectors.</li>
 * <li>{@link #computeAssignments(VectorSet, InfiniteCentroids)} — equivalent to
 * C {@code build_cluster()}: assigns every vector to the component with the
 * highest posterior probability of belonging.</li>
 * </ul>
 * </p>
 */
public final class MixtureClassifier {

    private static final String PROBABILITY_MATRIX_MUST_NOT_BE_NULL = "Probability matrix must not be null";
    private static final String WEIGHTS_VECTOR_MUST_NOT_BE_NULL = "Weights vector must not be null";
    private static final String INFINITE_CENTROIDS_MUST_NOT_BE_NULL = "InfiniteCentroids must not be null";
    private static final String VECTOR_SET_MUST_NOT_BE_NULL = "VectorSet must not be null";
    private static final String BINARY_VECTOR_MUST_NOT_BE_NULL = "BinaryVector must not be null";
    private static final String CENTROID_MUST_NOT_BE_NULL = "Centroid must not be null";

    private static final Logger logger = LoggerFactory
            .getLogger(MixtureClassifier.class);

    /** Safety cap on EM iterations; C loops until improvement stops */
    private static final int MAX_ITERATIONS = 1000;

    /**
     * Convergence threshold on the log<sub>2</sub> mixture likelihood change;
     * equivalent to C {@code _L_EPSILON} in {@code mixture.c}. EM stops when
     * the likelihood improves by no more than this amount.
     */
    private static final double MIXTURE_L_EPSILON = 0.1;

    private MixtureClassifier() {
        // Utility class — prevent instantiation
    }

    /**
     * Applies the mixture classifier using the EM algorithm.
     * <p>
     * Equivalent to C function {@code mixture_classifier()} from
     * {@code mixture.c} (the core loop behind
     * {@code apply_mixture_classifier_once()}). Runs the full EM algorithm:
     * seeds centroids from randomly picked data vectors
     * ({@code pick_centroids()}), initializes random class weights
     * ({@code random_weights()}), computes the initial posterior matrix
     * ({@code calculate_matrix()}), then iterates M-step
     * ({@code update_weights()} + {@code update_centroids()}) followed by a new
     * E-step until the log<sub>2</sub> mixture likelihood stops improving by
     * more than 0.1 (C {@code _L_EPSILON}), or the safety iteration cap is
     * reached. The supplied {@code centroids} are re-initialized in place from
     * the data, mirroring the C code which always calls
     * {@code pick_centroids()} before iterating.
     * </p>
     *
     * @param vectors
     *            the set of binary vectors to classify
     * @param centroids
     *            centroid array with at least {@code m} entries; re-initialized
     *            in-place by EM from randomly picked data vectors
     * @param m
     *            number of mixture components (clusters)
     * @return the final InfiniteCentroids with updated centroid values and
     *         weights
     */
    public static InfiniteCentroids applyMixtureClassifier(VectorSet vectors,
            InfiniteCentroids centroids, int m) {
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);
        Objects.requireNonNull(centroids, INFINITE_CENTROIDS_MUST_NOT_BE_NULL);

        int n = vectors.size();
        if (n == 0) {
            throw new IllegalArgumentException(
                    "Need at least one vector for mixture classification");
        }
        if (m < 1) {
            throw new IllegalArgumentException(
                    "Need at least one mixture component");
        }
        if (centroids.size() < m) {
            throw new IllegalArgumentException(
                    "Centroid array must hold at least " + m
                            + " entries but has " + centroids.size());
        }

        logger.info("Starting EM algorithm: {} vectors, {} components", n, m);

        // Step 0 (C mixture_classifier): random weights and centroids picked
        // from the data; the caller-provided centroid values are overwritten.
        pickCentroids(vectors, centroids);
        DoubleVector weights = initializeWeights(m);

        // C computes the initial posterior matrix before the loop.
        double[][] probMatrix = calculateMatrix(centroids, vectors, weights, m);

        // C: Lp = mixture_likelihood(B,W,X,m,n,d) — log2 marginal likelihood.
        double prevLogLikelihood = mixtureLikelihood(vectors, centroids,
                weights, m);

        boolean improved = true;
        int iterations = 0;
        // Mirrors the C loop that runs while improvement continues.
        // MAX_ITERATIONS is only a safety cap.
        while (improved && iterations < MAX_ITERATIONS) {
            iterations++;
            logger.debug("EM iteration {}", iterations);

            // M-step on the previous posterior matrix, then a fresh E-step —
            // the exact update order of C mixture_classifier().
            updateWeights(weights, probMatrix, m, n);
            updateCentroids(centroids, probMatrix, vectors, m, n);
            probMatrix = calculateMatrix(centroids, vectors, weights, m);

            double logLikelihood = mixtureLikelihood(vectors, centroids,
                    weights, m);
            logger.debug("Iteration {}: log-likelihood = {}", iterations,
                    logLikelihood);

            if (Double.isNaN(logLikelihood)
                    || Math.abs(logLikelihood
                            - prevLogLikelihood) <= MIXTURE_L_EPSILON) {
                // C: improvement = FALSE when |L - Lp| <= _L_EPSILON.
                improved = false;
            } else {
                prevLogLikelihood = logLikelihood;
            }
        }

        // Set weights on centroids for downstream use
        for (int i = 0; i < m; i++) {
            centroids.get(i).setWeight(weights.get(i));
        }

        logger.info(
                "EM algorithm complete after {} iterations, final log-likelihood = {}",
                iterations, prevLogLikelihood);
        return centroids;
    }

    /**
     * Seeds centroids from the data so EM starts from realistic Bernoulli
     * parameters.
     * <p>
     * Equivalent to C function {@code pick_centroids()} from
     * {@code centroid.c}: picks one randomly chosen data vector per centroid
     * and initialises it with the {@code (1.0 + x) / 3.0} smoothing, which maps
     * bit 0 to 1/3 and bit 1 to 2/3. The caller-provided centroid values are
     * overwritten in place.
     * </p>
     *
     * @param vectors
     *            the data vectors to sample from (must not be null)
     * @param centroids
     *            the centroid array to initialize in-place (must not be null);
     *            each entry receives one randomly picked data vector
     * @throws IllegalArgumentException
     *             when the set holds fewer vectors than the centroid array has
     *             entries — C would loop forever in that case
     */
    public static void pickCentroids(VectorSet vectors,
            InfiniteCentroids centroids) {
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);
        Objects.requireNonNull(centroids, INFINITE_CENTROIDS_MUST_NOT_BE_NULL);

        int m = centroids.size();
        int n = vectors.size();
        if (n < m) {
            throw new IllegalArgumentException(
                    "Need at least " + m
                            + " vectors to pick centroids from but got "
                            + n);
        }

        BinaryVector[] vectorArray = vectors.getElements()
                .toArray(new BinaryVector[0]);

        Set<Integer> picked = new HashSet<>();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        while (picked.size() < m) {
            picked.add(random.nextInt(n));
        }

        int j = 0;
        for (int index : picked) {
            Centroid centroid = centroids.get(j++);
            BinaryVector x = vectorArray[index];
            int d = Math.min(centroid.getLength(), x.getLength());
            for (int k = 0; k < d; k++) {
                centroid.set(k, (1.0 + x.get(k)) / 3.0);
            }
        }
    }

    /**
     * Calculates the posterior probability matrix (E-step of EM).
     * <p>
     * Equivalent to C function {@code calculate_matrix()} from
     * {@code mixture.c}: P(j | x) = w_j * P(x | j) / sum_l w_l * P(x | l). The
     * Bernoulli likelihoods are evaluated in the log domain and combined with
     * log-sum-exp, which is mathematically equivalent to the C product form
     * when it does not underflow and remains correct where the C product
     * underflows to zero for long vectors (the C source warns about exactly
     * this underflow risk for {@code m_fx()}).
     * </p>
     *
     * @param centroids
     *            the current centroid estimates (m components)
     * @param vectors
     *            the set of binary vectors (n observations)
     * @param weights
     *            current class prior probabilities (sum to 1.0)
     * @param m
     *            number of mixture components
     * @return an n×m matrix of posterior probabilities
     */
    public static double[][] calculateMatrix(InfiniteCentroids centroids,
            VectorSet vectors,
            DoubleVector weights, int m) {
        Objects.requireNonNull(centroids, INFINITE_CENTROIDS_MUST_NOT_BE_NULL);
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);
        Objects.requireNonNull(weights, WEIGHTS_VECTOR_MUST_NOT_BE_NULL);

        int n = vectors.size();
        double[][] probMatrix = new double[n][m];

        BinaryVector[] vectorArray = vectors.getElements()
                .toArray(new BinaryVector[0]);

        double[] logPosteriors = new double[m];

        for (int i = 0; i < n; i++) {
            BinaryVector bv = vectorArray[i];

            // log(w_j * P(x|j)) for every component, then normalize — the
            // log-domain equivalent of (w_j * L_j) / sum_l (w_l * L_l).
            double maxLog = Double.NEGATIVE_INFINITY;
            for (int j = 0; j < m; j++) {
                logPosteriors[j] = Math.log(weights.get(j))
                        + computeLogBernoulliLikelihood(bv,
                                centroids.get(j));
                maxLog = Math.max(maxLog, logPosteriors[j]);
            }

            double sumExp = 0.0;
            for (int j = 0; j < m; j++) {
                sumExp += Math.exp(logPosteriors[j] - maxLog);
            }
            double logMarginal = maxLog + Math.log(sumExp);

            for (int j = 0; j < m; j++) {
                probMatrix[i][j] = Math.exp(logPosteriors[j] - logMarginal);
            }
        }

        return probMatrix;
    }

    /**
     * Updates class weights from the posterior probability matrix.
     * <p>
     * Equivalent to C function {@code update_weights()} from {@code mixture.c}.
     * New weight for component j = (1/n) * sum_i P(j | x_i).
     * </p>
     *
     * @param weights
     *            the weight vector to update in-place
     * @param probMatrix
     *            the posterior probability matrix from E-step
     * @param m
     *            number of mixture components
     * @param n
     *            number of observations
     */
    public static void updateWeights(DoubleVector weights,
            double[][] probMatrix, int m, int n) {
        Objects.requireNonNull(weights, WEIGHTS_VECTOR_MUST_NOT_BE_NULL);
        Objects.requireNonNull(probMatrix,
                PROBABILITY_MATRIX_MUST_NOT_BE_NULL);

        for (int j = 0; j < m; j++) {
            double sum = 0.0;
            for (int i = 0; i < n; i++) {
                sum += probMatrix[i][j];
            }
            weights.set(j, sum / n);
        }

        // Normalize to ensure weights sum to 1.0
        double totalWeight = 0.0;
        for (int j = 0; j < m; j++) {
            totalWeight += weights.get(j);
        }
        if (totalWeight > 0) {
            for (int j = 0; j < m; j++) {
                weights.set(j, weights.get(j) / totalWeight);
            }
        }
    }

    /**
     * Updates centroid estimates from the posterior probability matrix
     * (M-step).
     * <p>
     * Equivalent to C function {@code update_centroids()} from
     * {@code mixture.c}. For each component j and bit position k:
     * new_centroid[j][k] = sum_i P(j|x_i) * x_i[k] / sum_i P(j|x_i).
     * </p>
     *
     * @param centroids
     *            the centroid array to update in-place
     * @param probMatrix
     *            the posterior probability matrix from E-step
     * @param vectors
     *            the set of binary vectors
     * @param m
     *            number of mixture components
     * @param n
     *            number of observations
     */
    public static void updateCentroids(InfiniteCentroids centroids,
            double[][] probMatrix,
            VectorSet vectors, int m, int n) {
        Objects.requireNonNull(centroids, INFINITE_CENTROIDS_MUST_NOT_BE_NULL);
        Objects.requireNonNull(probMatrix,
                PROBABILITY_MATRIX_MUST_NOT_BE_NULL);
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);

        BinaryVector[] vectorArray = vectors.getElements()
                .toArray(new BinaryVector[0]);

        for (int j = 0; j < m; j++) {
            Centroid centroid = centroids.get(j);
            int d = centroid.getLength();

            // Compute weighted sums for each bit position
            double[] numerator = new double[d];
            double denominator = 0.0;

            for (int i = 0; i < n; i++) {
                BinaryVector bv = vectorArray[i];
                double prob = probMatrix[i][j];
                denominator += prob;

                for (int k = 0; k < d && k < bv.getLength(); k++) {
                    numerator[k] += prob * bv.get(k);
                }
            }

            // Update centroid values: P(bit=1 | component j) = weighted average
            if (denominator > AlgorithmConfig.NUMERICAL_STABILITY_EPSILON) {
                for (int k = 0; k < d; k++) {
                    double val = numerator[k] / denominator;
                    // Clamp to [epsilon, 1-epsilon] for numerical stability
                    val = Math.clamp(val,
                            AlgorithmConfig.NUMERICAL_STABILITY_EPSILON,
                            1.0 - AlgorithmConfig.NUMERICAL_STABILITY_EPSILON);
                    centroid.set(k, val);
                }
            }
        }
    }

    /**
     * Computes the Bernoulli likelihood P(x | component j) for a single vector.
     * <p>
     * Equivalent to C function {@code m_fx()} from {@code mixture.c}. Uses the
     * product of individual bit probabilities under the Bernoulli model: P(x|j)
     * = prod_k (b_j[k]^x[k] * (1-b_j[k])^(1-x[k])).
     * </p>
     *
     * @param vector
     *            the binary vector
     * @param centroid
     *            the centroid representing component j's Bernoulli parameters
     * @param d
     *            the dimension (vector length)
     * @return the likelihood P(x | component j)
     */
    public static double computeBernoulliLikelihood(BinaryVector vector,
            Centroid centroid, int d) {
        Objects.requireNonNull(vector, BINARY_VECTOR_MUST_NOT_BE_NULL);
        Objects.requireNonNull(centroid, CENTROID_MUST_NOT_BE_NULL);

        double likelihood = 1.0;
        for (int k = 0; k < d && k < vector.getLength(); k++) {
            double prob = centroid.get(k);
            // Clamp to avoid log(0) in downstream computations
            prob = Math.clamp(prob, AlgorithmConfig.NUMERICAL_STABILITY_EPSILON,
                    1.0 - AlgorithmConfig.NUMERICAL_STABILITY_EPSILON);

            if (vector.get(k) == 1) {
                likelihood *= prob;
            } else {
                likelihood *= (1.0 - prob);
            }
        }
        return likelihood;
    }

    /**
     * Computes the marginal probability P(x) for a single vector under the
     * mixture model.
     * <p>
     * Equivalent to C function {@code m_fM()} from {@code mixture.c}. Sums
     * weighted Bernoulli likelihoods across all components: P(x) = sum_j w_j *
     * P(x|j).
     * </p>
     *
     * @param vector
     *            the binary vector
     * @param centroids
     *            the centroid array (m components)
     * @param weights
     *            class prior probabilities
     * @param m
     *            number of mixture components
     * @param d
     *            the dimension (vector length)
     * @return the marginal probability P(x)
     */
    public static double computeMarginalProbability(BinaryVector vector,
            InfiniteCentroids centroids,
            DoubleVector weights, int m, int d) {
        Objects.requireNonNull(vector, BINARY_VECTOR_MUST_NOT_BE_NULL);
        Objects.requireNonNull(centroids, INFINITE_CENTROIDS_MUST_NOT_BE_NULL);
        Objects.requireNonNull(weights, WEIGHTS_VECTOR_MUST_NOT_BE_NULL);

        double marginalProb = 0.0;
        for (int j = 0; j < m; j++) {
            double likelihood = computeBernoulliLikelihood(vector,
                    centroids.get(j), d);
            marginalProb += weights.get(j) * likelihood;
        }
        return marginalProb;
    }

    /**
     * Computes the log<sub>2</sub>-likelihood of the data under the current
     * mixture model.
     * <p>
     * Equivalent to C function {@code mixture_likelihood()} from
     * {@code mixture.c}: L = sum_i log_2(m_fM(x_i)), the sum of log<sub>2</sub>
     * marginal probabilities over all vectors. Used for the EM convergence
     * check against C {@code _L_EPSILON}. Evaluated in the log domain for the
     * same underflow reasons as {@link #calculateMatrix}.
     * </p>
     *
     * @param vectors
     *            the set of binary vectors (n observations)
     * @param centroids
     *            the current centroid estimates (m components)
     * @param weights
     *            class prior probabilities
     * @param m
     *            number of mixture components
     * @return the log<sub>2</sub>-likelihood value
     */
    public static double mixtureLikelihood(VectorSet vectors,
            InfiniteCentroids centroids, DoubleVector weights, int m) {
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);
        Objects.requireNonNull(centroids, INFINITE_CENTROIDS_MUST_NOT_BE_NULL);
        Objects.requireNonNull(weights, WEIGHTS_VECTOR_MUST_NOT_BE_NULL);

        BinaryVector[] vectorArray = vectors.getElements()
                .toArray(new BinaryVector[0]);

        double logLikelihood = 0.0;
        double[] logTerms = new double[m];
        double ln2 = Math.log(2.0);

        for (BinaryVector bv : vectorArray) {
            double maxLog = Double.NEGATIVE_INFINITY;
            for (int j = 0; j < m; j++) {
                logTerms[j] = Math.log(weights.get(j))
                        + computeLogBernoulliLikelihood(bv,
                                centroids.get(j));
                maxLog = Math.max(maxLog, logTerms[j]);
            }
            double sumExp = 0.0;
            for (int j = 0; j < m; j++) {
                sumExp += Math.exp(logTerms[j] - maxLog);
            }
            // log2(m_fM(x)) = (maxLog + log(sumExp)) / ln(2)
            logLikelihood += (maxLog + Math.log(sumExp)) / ln2;
        }
        return logLikelihood;
    }

    /**
     * Computes the log<sub>2</sub>-likelihood of the data under the mixture
     * model defined by already-fitted centroids.
     * <p>
     * Convenience wrapper around
     * {@link #mixtureLikelihood(VectorSet, InfiniteCentroids, DoubleVector, int)}
     * that rebuilds the class-prior vector from the weights stored on the
     * centroids (which {@link #applyMixtureClassifier} sets at the end of a
     * fit). Falls back to uniform weights when the stored weights are absent or
     * degenerate. Used to compare several EM fits, mirroring the C robustness
     * test which keeps the fit with the highest likelihood.
     * </p>
     *
     * @param vectors
     *            the set of binary vectors (must not be null)
     * @param centroids
     *            the fitted centroids carrying their final weights (must not be
     *            null)
     * @return the log<sub>2</sub>-likelihood value
     */
    public static double mixtureLogLikelihood(VectorSet vectors,
            InfiniteCentroids centroids) {
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);
        Objects.requireNonNull(centroids, INFINITE_CENTROIDS_MUST_NOT_BE_NULL);

        int m = centroids.size();
        DoubleVector weights = weightsFromCentroids(centroids);
        return mixtureLikelihood(vectors, centroids, weights, m);
    }

    /**
     * Assigns every vector to its most probable mixture component.
     * <p>
     * Equivalent to the final clustering phase of C {@code build_cluster()} /
     * {@code class_of_vector()} in {@code mixture.c}: each vector is placed
     * into the component with the highest posterior probability of belonging,
     * P(j | x), computed with the final class weights stored on the centroids.
     * Ties keep the lowest component index, matching the C
     * {@code if (max < P[j])} comparison.
     * </p>
     *
     * @param vectors
     *            the set of binary vectors that were fitted by EM (must not be
     *            null)
     * @param centroids
     *            the fitted centroids (must not be null); their stored weights
     *            serve as the class priors
     * @return a zero-based component index per input vector, in vector-set
     *         order
     */
    public static int[] computeAssignments(VectorSet vectors,
            InfiniteCentroids centroids) {
        Objects.requireNonNull(vectors, VECTOR_SET_MUST_NOT_BE_NULL);
        Objects.requireNonNull(centroids, INFINITE_CENTROIDS_MUST_NOT_BE_NULL);

        int m = centroids.size();
        int n = vectors.size();
        DoubleVector weights = weightsFromCentroids(centroids);
        double[][] probMatrix = calculateMatrix(centroids, vectors, weights, m);

        int[] assignments = new int[n];
        for (int i = 0; i < n; i++) {
            // Mirrors class_of_vector(): strict > keeps the lowest index on
            // ties.
            int best = 0;
            double bestProb = probMatrix[i][0];
            for (int j = 1; j < m; j++) {
                if (bestProb < probMatrix[i][j]) {
                    bestProb = probMatrix[i][j];
                    best = j;
                }
            }
            assignments[i] = best;
        }
        return assignments;
    }

    /**
     * Rebuilds the class-prior vector from the weights stored on the centroids.
     * Falls back to uniform weights when no usable weights are present (for
     * example centroids that never went through
     * {@link #applyMixtureClassifier}).
     */
    private static DoubleVector weightsFromCentroids(
            InfiniteCentroids centroids) {
        int m = centroids.size();
        DoubleVector weights = new DoubleVector(m);
        double total = 0.0;
        boolean usable = m > 0;
        for (int j = 0; j < m; j++) {
            double w = centroids.get(j).getWeight();
            if (!Double.isFinite(w) || w < 0.0) {
                usable = false;
                break;
            }
            total += w;
            weights.set(j, w);
        }
        if (!usable || total <= 0.0 || !Double.isFinite(total)) {
            for (int j = 0; j < m; j++) {
                weights.set(j, 1.0 / m);
            }
        }
        return weights;
    }

    /**
     * Computes log P(x | component) for a single vector under the Bernoulli
     * model: sum_k x[k]*log(b[k]) + (1-x[k])*log(1-b[k]).
     * <p>
     * Log-domain twin of {@link #computeBernoulliLikelihood}; centroid values
     * are clamped to {@code [eps, 1-eps]} so the logarithms stay finite.
     * </p>
     */
    private static double computeLogBernoulliLikelihood(BinaryVector vector,
            Centroid centroid) {
        Objects.requireNonNull(vector, BINARY_VECTOR_MUST_NOT_BE_NULL);
        Objects.requireNonNull(centroid, CENTROID_MUST_NOT_BE_NULL);

        double epsilon = AlgorithmConfig.NUMERICAL_STABILITY_EPSILON;
        int d = Math.min(vector.getLength(), centroid.getLength());
        double logLikelihood = 0.0;
        for (int k = 0; k < d; k++) {
            double prob = Math.clamp(centroid.get(k), epsilon,
                    1.0 - epsilon);
            logLikelihood += vector.get(k) == 1 ? Math.log(prob)
                    : Math.log(1.0 - prob);
        }
        return logLikelihood;
    }

    /**
     * Initializes class weights with random values that sum to 1.0.
     * <p>
     * Equivalent to C function {@code random_weights()} from {@code mixture.c}.
     * Generates uniform random weights in [0.05, 1.05] and normalizes them.
     * </p>
     *
     * @param m
     *            number of mixture components
     * @return a DoubleVector with initialized weights summing to 1.0
     */
    public static DoubleVector initializeWeights(int m) {
        if (m <= 0) {
            throw new IllegalArgumentException(
                    "Number of components must be positive");
        }

        DoubleVector weights = new DoubleVector(m);

        // Generate random weights in [0.05, 1.05] and normalize
        double sum = 0.0;
        for (int j = 0; j < m; j++) {
            double w = ThreadLocalRandom.current().nextDouble() + 0.05;
            weights.set(j, w);
            sum += w;
        }

        if (sum == 0) {
            throw new IllegalStateException(
                    "Sum of random weights must be positive");
        }

        // Normalize to sum to 1.0
        for (int j = 0; j < m; j++) {
            weights.set(j, weights.get(j) / sum);
        }

        return weights;
    }

}

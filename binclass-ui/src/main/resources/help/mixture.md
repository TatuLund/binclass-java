# Mixture Classifier

The Mixture view fits a **finite mixture of multivariate Bernoulli distributions** to the data using the **EM (Expectation-Maximization) algorithm**, rather than the hard assignments used by k-means. The result is a soft, probabilistic model: every vector gets a *probability of belonging* to each class, and the final class is simply the one with the highest probability.

## Model

The data is modeled as generated in two stages: a class `j` is drawn from a mixing distribution `λ_j`, then a vector is drawn from the Bernoulli distribution `p(x | θ_j)` of that class. The overall density is the mixture

`f_k(x) = Σ_j λ_j · p(x | θ_j)`.

## The EM algorithm

1. **Initialize** the mixing weights `λ` and parameters `θ` randomly.
2. **E-step:** compute each vector's posterior probability of belonging to each class.
3. **M-step:** recompute `λ_j` and `θ_j` from those probabilities.
4. Repeat until the parameters stop changing, which means the likelihood is maximized.

Unlike GLA, vectors are *not* hard-assigned during estimation; the likelihood is guaranteed not to decrease across iterations. This is the same model family used by SC, but estimated statistically.

## Main parameters

- Number of classes (`-k`): the number of mixture components.
- Sample mixtures (`-s`): how many random initializations to try (keeps the best).
- Epsilon (`-E`): numeric clamp for centroid/probability values.

## Output

The fitted centroids (the Bernoulli parameters `θ_j`) and the probability-of-belonging matrix; the hard classification is derived by arg-max.

## See also

BinClass manual section 2.3 (Mixture Classification) and the `mixture` command in section 4.1.4.
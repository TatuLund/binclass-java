# Cumulative Classification

Cumulative classification builds a taxonomy **incrementally**: vectors are presented one at a time and each is either assigned to an existing class or starts a new one. There is no iterative refinement like GLA — the result depends on the order in which vectors are fed in, which makes the method useful for studying how input ordering affects the classification.

## The method

Two classifiers are available:

- **Bayesian predictive identification:** each class is described by its Hypothetical Mean Organism (HMO) and a marginal posterior predictive distribution. A new vector is assigned to the class whose predictive posterior times the class prior `λ_j` is largest. If even the best class loses to the *rejection threshold* (a prior for "a new class"), a new class is created. The parameter delta controls how readily new classes appear: a large delta produces more classes.
- **SC method:** the vector joins the class that keeps stochastic complexity lowest; if forming a singleton class for it yields a smaller SC than joining any existing class, a new class is created.

Goodness of the resulting classification is measured by **predictive fit**, which correlates closely (≈0.94) with stochastic complexity.

## Main parameters

- Input order (`-O`, `-I`): ascending ID order, or preserve file order; by default vectors are randomized.
- Classifier (`-S`): use the SC method instead of Bayesian predictive.
- Delta (`-D`, `-d`): fixed or decreasing delta for the Bayesian method.
- Analysis (`-N`): run the classification for several orderings and summarize the statistics (samples with `-s`).

## Output

The resulting dynamic partition, plus (with analysis) the best and worst partitions by predictive fit and their orderings.

## See also

BinClass manual section 2.2 (Cumulative Classification) and 4.1.5.
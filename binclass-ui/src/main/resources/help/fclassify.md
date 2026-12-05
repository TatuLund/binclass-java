# Fast Classify

Fast Classify is a **split-GLA hybrid** for quickly scanning the number of classes `k`. It starts from a trivial one-class classification and splits classes one at a time, refining with GLA, which makes it very fast on datasets whose natural cluster count is small. It is a good pre-screen before running the more thorough automatic GLA search.

## How it works

- Begin with all vectors in one class (`k = 1`).
- Find the most incoherent (highest internal distortion) class and split it: seed a new class centroid from a distant vector while re-centering the old class.
- Optionally run Lloyd (GLA) iterations after each split.
- Continue until stochastic complexity (SC) stops improving within the stop window, or the class limit is reached.

A poor early split can cascade, so treat a single run as a fast heuristic rather than a guarantee of the global optimum.

## Main parameters

- `kstopwhen` (`-S`): maximum/class limit controlling when the split scan stops.
- Absolute match (`-A`): deterministic version (uses absolute matching instead of randomized selection).
- Jeffreys prior (`-J`): compute SC with the Jeffreys prior instead of the uniform prior.
- Epsilon (`-E`): numeric clamp for centroid values (0 < ε < 0.5, default 0.001).

## Output

The best partition by SC, the SC-vs-k curve, and (on demand) a dendrogram from the final partition.

## See also

BinClass manual section 2.1.3 (Split) and the `splitgla` command in section 4.1.3.
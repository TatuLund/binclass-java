# GLA Search

The GLA Search view finds the best classification of your binary vectors by minimizing **stochastic complexity (SC)** — the total number of bits needed to describe both the classification structure and the data within it (Occam's razor). It runs the Generalized Lloyd Algorithm (k-means variant) over a range of class counts and reports the SC minimum.

## How it works

- Each class is modeled as a multivariate Bernoulli distribution; the class **centroid** is the per-column mean of its vectors.
- **GLA (Lloyd iteration):** assign every vector to the nearest class, recompute centroids, repeat until the total distance no longer decreases. GLA converges to a *local* minimum, so many random restarts are tried.
- **Automatic search:** candidates are generated starting from one class, increasing `k` until SC stops improving, then refined with a *ping-pong* scan that probes smaller and larger `k` around the best value so far.
- The nearest-neighbor rule can be Hamming distance, L1, L2, or Shannon codelength; hybrid L1/L2 + codelength variants are usually the most robust.

## Main parameters

- `kstart` / `kstop` (`-b`, `-s`): range of class counts to scan.
- `kstopwhen` (`-S`): stop when SC does not improve within this many steps (automatic search).
- `epsilon` (`-E`): clamp for centroid values so logarithms stay valid; the default is fine for most data.
- Distance type (`-f`): nearest-neighbor rule (Hamming / L1 / L2 / Shannon codelength / hybrids).
- Initial centroids (`-c`): random, statistically randomized, or initialized with RPNN.
- Max iterations (`-n`): number of candidate classifications.

## See also

The full theory is in the BinClass manual, section 2.1.2 (Stochastic Complexity) and 2.1.3 (Algorithms). For escaping poor local minima, see the **Local Search** view.
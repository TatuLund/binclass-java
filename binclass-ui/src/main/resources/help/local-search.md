# Local Search

Local Search improves on plain GLA by escaping poor local minima. GLA alone can get stuck; Local Search repeatedly perturbs the current best classification with *search operators*, re-runs GLA, and keeps the result whenever it lowers stochastic complexity (SC).

## Search operators

- **SJ1 — Split-and-join (v1):** join the two closest clusters (by centroid L2 distance) and split the most incoherent cluster.
- **RWO — Replace-worst:** draw a new random centroid for the most incoherent cluster.
- **RSA — Replace-smallest:** replace the centroid of the smallest cluster.
- **RSW — Random-swap:** replace a randomly chosen cluster's centroid with a random data vector.
- **SJ2 — Split-and-join (v2):** join the smallest cluster with its nearest neighbor, then split the most incoherent cluster.
- **CMO — Class-move:** move a cluster by replacing its centroid with a random vector *from the same cluster*.

The **adaptive** mode (operator 8) learns which operators pay off: successful operators become more likely to be used, with a forgetting factor so the model adapts when an operator runs out of steam.

## Algorithm outline

1. Draw random initial centroids; run two GLA iterations.
2. Repeat up to `maxIter` times: apply an operator, run two GLA iterations, recompute SC; keep the result if SC improved.
3. Finish with GLA under the chosen distance/codelength rule.

## Main parameters

- Operator (`-r`): 1–6 pick a single operator, 7 cycles all, 8 uses the adaptive strategy.
- Iteration count (`-j`): number of LS iterations (typically 100–5000).
- Distance/codelength (`-f`) and epsilon (`-E`) behave as in GLA Search.

## See also

BinClass manual sections 2.1.3 (Local Search, Multi-Operator Local Search) and 4.1.1 (SC minimizer).
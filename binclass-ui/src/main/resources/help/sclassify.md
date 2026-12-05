# Semi-Cumulative Classification

The Semi-Cumulative view implements a **join-GLA** search: it starts from a small seed (typically two clusters) and grows the classification using join operations, selecting between candidates by stochastic complexity (SC). It sits between the purely bottom-up PNN joining and full GLA scanning, and is fast for data with a small number of natural clusters.

## How it works

- Start with a 2-cluster seed partition.
- Repeatedly merge/join clusters, refining with GLA iterations once the inter-cluster distance drops below a threshold.
- After each candidate structure, compute SC; continue joining while SC keeps decreasing, and keep the best partition found.
- The optimal number of classes is the `k` with the minimum SC along the way.

## Main parameters

- Join target (`-j`): the seed/starting size for the join phase.
- GLA threshold (`-T`): distance below which GLA refinement kicks in during joining.
- Delta / epsilon (`-E`): numeric clamp for centroid values used in logarithms (default 0.001).
- Jeffreys prior (`-J`): compute SC with the Jeffreys prior instead of the uniform prior.
- Absolute match (`-A`): use absolute (ID-based) matching where applicable.

## Output

The best partition by SC, its centroids, the SC-vs-k curve, and (on demand) a dendrogram rendered with the PNN algorithm from the final partition.

## See also

BinClass manual section 2.1.3 (Pairwise Nearest Neighbor, Mean Minimum Distance) and the `joining` command description in section 4.1.2.
# Dendrogram

The Dendrogram view renders a **hierarchical tree** from a classification. A partition has no hierarchy on its own, but the history of how classes could be merged defines one; the tree exposes the taxonomic relationships between classes. Trees are built with the **Pairwise Nearest Neighbor (PNN)** idea using one of several distance criteria.

## Distance criteria

- **Hellinger distance:** a measure between the posterior predictive distributions of two classes; uses smoothed parameters `(t_ij + 1) / (t_j + 2)`.
- **Mean minimum distance:** the average of the pairwise closest Hamming distances between the members of two classes; robust to oddly shaped clusters.
- **SC-minimizing tree:** at each step choose the merge that minimizes stochastic complexity.
- **Parsimonious tree:** choose the merge that minimizes the information lost, where a class's information content is the sum over columns of the majority count of 0/1 bits.

PNN starts from singleton classes (or the classes of the given partition) and repeatedly joins the closest pair according to the chosen criterion, producing a binary tree.

## Main parameters

- Input partition: the classification to render.
- Distance method (`-H`): 1 Hellinger, 2 mean minimum distance, 3 SC-minimizing, 4 parsimonious.
- Jeffreys prior (`-J`): use the Jeffreys prior in the SC-based criterion.

## Output

An ASCII rendering of the tree (and a Phylip-compatible tree definition for external graphics tools).

## See also

BinClass manual section 2.1.4 (Trees, Parsimonious trees) and the `tree` command in section 4.2.4.
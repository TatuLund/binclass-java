# Compare Partitions

The Compare view measures how **similar two classifications of the same data are**. This is used to compare results from different algorithms, different random seeds, or different parameter settings, and to build a consensus view of several classifications.

## Measures of similarity

- **Concordance matrix:** a contingency table counting how many vectors each class of the first partition shares with each class of the second.
- **Distance D¹:** derived from the concordance matrix; interpretable as the *mean number of differently classified vectors* between the two classifications (in both directions).
- **Affinity A¹:** a normalized similarity `t / (t − D¹)` that does not depend on the number of vectors.
- **Maximal intersection:** the largest classification obtainable by intersecting the two classifications class-by-class; its size gives a second distance measure `D² = t − |C*|` and affinity `A²`.

The intersection operation is commutative but **not associative**, so intersecting three or more classifications is order-dependent.

## Display

The concordance matrix can be shown with absolute counts or relative percentages, plus the computed distance and affinity between the two partitions.

## Main parameters

- First partition / second partition: the two classifications to compare (both must cover the same vectors).
- Matching mode (`-M`): match vectors by ID-string instead of by codelength.
- Value mode (`-V`): show absolute counts or relative percentages.

## See also

BinClass manual section 2.4 (Similarity of Classifications) and the `compare` command in section 4.2.2.
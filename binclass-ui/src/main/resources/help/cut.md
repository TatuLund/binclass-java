# Cut / Interval Analysis

The Cut view performs **set operations between two classifications** of the same data, producing a third classification that keeps only the vectors classified consistently by the given criteria. It is used to find the stable, agreed-upon core of two competing classifications, and to analyze how sensitive that agreement is.

## Intersection strategies

- **Relative / naive (`-r`):** include the vectors that appear in both partitions.
- **Minimal intersection (`-s`):** keep a class only when it has exactly one unambiguous counterpart in the other classification.
- **Maximal intersection (`-m`):** when several counterpart classes exist, keep all matches, giving the largest possible intersection.

Exactly one intersection strategy is active at a time — the strategies are mutually exclusive, so the form offers a single choice instead of individual flags. The "Standard interval analysis" option mirrors running the original `cut` command with no flag set.

The intersection is commutative but **not associative**, so results can depend on the order of the inputs.

## Analysis tools

- **Interval stability (`-A`):** iteratively intersect newly generated Local Search classifications with the running intersection until the number of elements stops decreasing (or 50 iterations). This finds the most *stable* part of the classifications.
- **Interval analysis (`-a`):** test whether the intersection operation itself is stable with respect to input ordering.

A delta parameter controls numerical details of the intersection computation.

## Main parameters

- Two partitions and a shared header file: the inputs to intersect.
- Intersection strategy (single choice): standard, relative, minimal, maximal intersection.
- `kstart` values for the stability and interval analyses.
- Delta (`-D`): numeric parameter for the computation.

## Output

The resulting intersection partition, which can be downloaded and reused by other views.

## See also

BinClass manual section 2.4.2 (Maximal Intersection and Consensus Classification) and the `intersection` command in section 4.3.5.
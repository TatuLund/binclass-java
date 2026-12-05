# Data Generator

The Data Generator creates synthetic data sets for experiments and demonstrations. Three generators are available, each useful for a different purpose.

## Generator types

- **Random (`-G1`):** completely random vectors. Demonstrates that a purely random source is *unclassifiable* — the optimal classification by stochastic complexity is the single class.
- **Bernoulli / centroid-weighted (`-G2`):** generate random vectors whose bit probabilities come from the centroids of a given classification, weighted by class sizes. Useful to simulate data resembling a known structure; note that clusters generated around centroids have uniform error, which real data usually does not.
- **Sample (`-G3`):** pick random vectors from an existing data set, optionally without replacement (`-u`). The generated set statistically resembles the original.

## Main parameters

- Count (`-v`): number of vectors to generate.
- Generator type (`-G`): 1 random, 2 Bernoulli from a partition, 3 sample from data.
- Unique sampling (`-u`): with `-G3`, do not place picked vectors back (only meaningful when the sample is smaller than the source).

## Inputs

- `-G1`: header file only.
- `-G2`: a partition (to derive distributions) plus header.
- `-G3`: a data file plus header.

## Output

The generated data set (`.generated`), and with `-G3 -u` also the vectors left unsampled (`.generated2`).

## See also

BinClass manual section 4.3.3 (Data generator).
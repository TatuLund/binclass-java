# Centroid Manager

The Centroid view manages the **class centroids** (class representatives) produced by a classification. A centroid summarizes a class: for each column it is the mean value of the vectors in that class, and the rounded form is the class's Hypothetical Mean Organism (HMO). Centroids are what classifiers compare new vectors against, and what other tools (function plots, joins) consume.

## What centroids are

- Given a class, the **centroid** `θ̂_j` is the per-column frequency of 1-bits among its vectors.
- Rounding `θ̂_j` at 1/2 gives the **HMO** (class representative) used by Hamming-distance classification.
- Centroids can be recomputed from any partition ("calculate centroids"), which is how a classification made elsewhere becomes usable as an input model (e.g. with the `-L` load-centroids option).

## Why it matters

- Loaded centroids seed a classification search (warm start) instead of random initialization.
- Saved centroids (`.centroids`) let you regenerate the SC-vs-k function later, even after the original run.
- Inspecting centroids helps you understand what each discovered class looks like.

## Main parameters

- Input partition: the classification whose centroids you want.
- Header file: describes the vector format so centroids are aligned to the right columns.

## Output

A centroid file (`.centroids`) holding one representative per class, suitable for reuse by the classifier and analysis tools.

## See also

BinClass manual sections 2.1.1 (centroid and HMO definitions) and 3.4 / 4.3.1 (centroid file and the `centroids` command).
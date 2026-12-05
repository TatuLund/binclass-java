# Identify

The Identify view classifies a **new set of vectors against an existing centroid model** — there is no search. You supply the vectors to classify plus a previously produced classification/centroid file, and each vector is assigned to the class whose representative it is closest to. This is the "classify new samples" workflow.

## How it works

- The centroid model defines one class representative per class (HMO or centroid, depending on settings).
- Each new vector is compared to every class by the chosen distance and assigned to the closest one.
- The available rules are Shannon codelength (default) or a fast Hamming-to-representative match.
- Optionally a *trashcan* rejects vectors that match no class well enough, so they are flagged instead of forced into a class.

## Main parameters

- Vectors to classify / centroid file: the data and the existing model to classify against.
- Distance type (`-f`): Shannon codelength or fast Hamming.
- Epsilon (`-E`): clamp for centroid values so logarithms stay valid.
- Jeffreys prior (`-J`) and class weights (`-w`): refine the codelength computation.
- Trashcan (`-t`): allow poorly-matching vectors to be rejected.
- Exact matches only (`-M`): require an exact match to a representative.

## Output

The assigned classes for the new vectors, shown as a partition, with a log of the identification.

## See also

BinClass manual section 2.1.1 (class representatives) and the `classify`/`identify` workflow in section 4.1.1.
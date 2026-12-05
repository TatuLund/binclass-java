# Function Plot

The Function view plots how **stochastic complexity (SC) depends on the number of classes `k`**, from a saved set of centroids. The SC-vs-k curve is the key diagnostic for choosing a good number of classes: the minimum of the curve marks the classification that best balances model simplicity against data fit.

## What is computed

- From the saved centroids and the original data set, the view recomputes the SC values for each `k`, with both the uniform prior and the Jeffreys prior, plus the Shannon complexity and the average codelength.
- It also fits two candidate shapes to the SC values by least squares (maximum-likelihood):

  - `a/k + b·k + c`
  - `a·log(k) + b·k + c`

  These functions mimic the characteristic shape of stochastic complexity as a function of `k`, and their fit quality indicates whether a clear optimum exists.

## Important caveat

To get correct functions you must use the **same options** (`-f` distance type, `-w` class weighting) and the **same input data set** that were in effect when the centroids were saved.

## Main parameters

- Centroids file: centroids saved earlier (e.g. with the classification module's log-centroids option).
- Data and header: the original input set.
- Epsilon (`-E`): clamp below one (default 0.001).
- Distance type (`-f`) and class weighting (`-w`): must match the original run.

## Output

The SC-vs-k curve and the fitted function parameters.

## See also

BinClass manual section 4.3.2 (Calculate SC function).
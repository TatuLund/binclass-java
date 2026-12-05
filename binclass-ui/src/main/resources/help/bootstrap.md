# Bootstrap Analysis

Classification algorithms like GLA and Local Search are stochastic: different random initializations produce different local minima. The Bootstrap view quantifies this uncertainty by **resampling** the data and running many trials, then analyzing how stable the stochastic complexity (SC) values and the classifications are.

## How it works

- **Resampling:** generate new samples from the data (Monte-Carlo / bootstrap resampling) and run the GLA classifier on each one.
- **Monte-Carlo iterations (`-I`):** the number of resampled runs to perform.
- For each trial the SC of the resulting classification is recorded; the view keeps the best partition.
- A **statistical analysis** is then computed over the collected SC values (e.g. means, spread and the correlation coefficient between SC and the distance between classifications), giving a sense of how reliably the data supports a given number of classes.

This is the classic bootstrap/jackknife idea applied to clustering: if resampling keeps producing the same structure, the classification is trustworthy; if it varies widely, the result is sensitive to the sample.

## Main parameters

- Number of samples (`-N`): how many partitions to generate for analysis.
- Number of classes (`-K`): the class count used across trials.
- Bootstrap iterations (`-I`): Monte-Carlo iterations.
- Save best (`-P`): keep the best partition produced.
- Codelength variants (`-w`, `-J`): class-weighted codelength or Jeffreys prior.

## Output

Bootstrap statistics over the SC values, plus the best partition if requested.

## See also

BinClass manual section 2.5 (Bootstrap) and the `bootstrap` command in section 4.2.3.
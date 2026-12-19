# Binclass UI — User Manual

Binclass UI is the browser front-end for the [Binclass](BinclassOriginal.md)
binary-vector classification toolkit. It runs every algorithm from the
`binclass-algorithms` module behind a small set of focused views: you upload a
dataset, run a classification method, inspect the result and download it in
the classic Binclass file formats.

Start the UI from the repository root or the `binclass-ui` module with:

```bash
mvn jetty:run      # serves http://localhost:8080
```

---

## 1. Navigating the application

![Navigation](images/manual/01-navigation.png)

| # | Element | What it does |
|---|---------|--------------|
| 1 | Drawer toggle | Collapses or expands the side menu on narrow screens. |
| 2 | Side navigation | Entry point to every view. The navbar title always shows the current view. |

The views fall into two natural groups:

- **Classification**: *GLA Search* (the flagship automatic method), *Local
  Search*, *Cumulative Class.*, *Semi-Cumulative*, *Fast Classify*.
- **Utilities**: *Identify*, *Mixture (EM)*, *Bootstrap*, *Centroids*,
  *Compare*, *Function Plot*, *Data Generator*, *Dendrogram*, *Cut / Interval*
  (see [§8](#8-remaining-views-at-a-glance)).

Every view carries a **`?` help button** next to its heading that opens a
context-specific explanation of the workflow and its parameters. Hovering any
control shows a tooltip with the corresponding CLI flag (e.g. `epsilon (-E)`).

---

## 2. Workflow: automatic classification with GLA Search

GLA (Greedy Forward-Looking Algorithm) searches for the partition of your
vectors that minimises the Shannon code length. The default *automatic* mode
finds both the best cluster assignments and the number of clusters `k` for
you — this is the recommended starting point for any dataset.

### Step 1 — Load your data

![GLA Search form](images/manual/02-gla-form.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Upload zone | Select **exactly two files**: one `.data` file and one `.header` / `.hdr` file describing the column layout (`vecoffs`, `veclen`, `idlen`). Selecting both at once is recommended. |
| 2 | Search mode | **Automatic** runs the two-phase SC minimizer (recommended). **Range search** instead scans every `k` in the slider-selected range and reveals the *k-range* slider. |
| 3 | Algorithm parameters | See the table below. The defaults are a good choice for a first run. |
| 4 | Run | Enabled once a valid `.data` + `.header` pair is loaded. **New search** clears the result so you can start over with different inputs. |

| Parameter | CLI flag | Meaning |
|-----------|----------|---------|
| `kstopwhen (-S)` | stop threshold | Stop when no SC improvement for this many consecutive steps. |
| `epsilon (-E)`, *decreasing-epsilon* | tolerance | Convergence threshold in (0, 0.5). |
| `distance type (-f)` | metric | Similarity measure between vectors (Hamming default; hybrids combine a metric with Shannon codelength). |
| `centroid type (-c)` | init strategy | How initial centroids are seeded (Classic default). |
| `empty cell fix (-eX)` | empty cluster | What to do when a cluster ends up empty (Worst match default). |
| `maxIter (-n)` | restarts | How many times GLA is trialed with different centroids (0 = unlimited). |
| `class weights (-w)` | weighting | Weight clusters by class frequency instead of uniformly. |

### Step 2 — Run the search

![Search in progress](images/manual/03-gla-running.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Progress bar | Fills proportionally to the fraction of the cluster-count range evaluated (or the growing estimate for automatic searches). |
| 2 | Status text | Shows live progress, e.g. `Search started…`, `Evaluated k=6 (SC = …)`, and finally `Search complete.` |

The search runs in the background; navigating to another view while it runs
asks whether to cancel it. Intermediate best partitions already appear on the
results tabs as they are found.

### Step 3 — Review the results

![Search completed](images/manual/04-gla-done.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Status / summary | The completed status plus a *Summary* tab with the exact parameter snapshot of the run. |
| 2 | Result tabs | **Search** (progress + downloads), **SC Graph**, **Partition**, **Report**, **Dendrogram**, **Summary**. |
| 3 | Downloads | Available as soon as a result exists — see Step 4. |

- **SC Graph** — code-length curve over `k`; the dashed marker shows the
  minimum (the recommended cluster count, here `k = 5`).

  ![SC Graph](images/manual/05-gla-scgraph.png)

  *1 — code-length curve; 2 — result tabs.*
- **Partition** — classification summary (stochastic complexity, clusters,
  vectors) followed by the per-class assignment matrix of the best partition
  found so far.

  ![Partition](images/manual/06-gla-partition.png)

  *1 — classification matrix; 2 — result tabs.*
- **Report** — expandable statistical report: total frequencies, per-class
  information and a class nearness (affinity) matrix — the same content the
  CLI writes to its report file.

  ![Report](images/manual/07-gla-report.png)

  *1 — statistical report sections; 2 — result tabs.*

![Dendrogram](images/manual/08-gla-dendrogram.png)

- **Dendrogram** — click *Generate dendrogram* to build a hierarchical
  clustering of the best partition on demand (large datasets may take a
  few seconds).

### Reading the affinity matrix in the report

The **CLASS NEARNESS MATRIX** section of the Report tab quantifies how close
the clusters are to each other:

![Affinity matrix](images/manual/12-affinity-matrix.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Class nearness matrix | One row/column per class (class number and name). Each cell holds the nearness distance between two classes — larger means more confusable. The diagonal is empty because a class is trivially nearest to itself. Flip the **Hellinger distance (-h)** switch to compute an alternative information-theoretic distance instead of the Hamming-based one. |

Clusters that are *not* separated will show high pairwise distances in this
matrix — a useful signal that the chosen `k` over-splits the data or that two
classes genuinely overlap.

### Step 4 — Download your results

Once the search has completed, the *Search* tab offers three downloads:

| Button | File | Purpose |
|--------|------|---------|
| **Download partition** | `<name>.partition` | The best vectors-to-clusters assignment; reusable with the CLI and other views. |
| **Download centroids** | `<name>.centroids` | Centroids of the best partition only. |
| **Download centroid log** | `<name>.centroids` | Best centroids for *every* searched `k`; this is what you feed to *Identify*, *Function Plot* or the CLI. |

The file base name derives from the first line of the uploaded header. All
three formats round-trip directly into the other Binclass views and command-line
tools.

---

## 3. Workflow: classifying new vectors with Identify

*Identify* assigns a fresh set of vectors to an **existing** centroid model —
no re-search is performed. Typical input is the centroid log downloaded from a
GLA search plus a new `.data` file collected later.

### Step 1 — Upload the three-file input

![Identify form](images/manual/09-identify-form.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Upload zone | Upload **exactly three files** at once: one `.header`/`.hdr`, one `.data` dataset and one `.centroids` centroid log. |
| 2 | `k` selector | Enabled only when the centroid log holds more than one centroid set — pick which cluster count to classify against. |
| 3 | Run | Classifies synchronously; results open automatically in the *Results* panel. *New search* flips back to the form. Tune `epsilon (-E)` or the distance type first if you want a stricter/looser assignment threshold. |

### Step 2 — Review and export

The run log reports what happened (`Classified N vector(s) into M cluster(s)…`)
and two result tabs become available:

![Identify report](images/manual/10-identify-report.png)

- **Report** — expandable statistical report of the classification (total
  frequencies, list of classes, class nearness matrix), as in a search result.

![Identify partition](images/manual/11-identify-partition.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Partition | Classification summary plus the per-class assignment matrix of the new vectors. |
| 2 | Download partition | Exports the new classification in `.partition` format, ready for reuse with the CLI or other views. |

---

## 4. Workflow: refining results with Local Search

*Local Search* runs the GLA hill-climbing operators over candidate partitions,
letting you steer which operator does the work and watch it succeed in real
time — useful when you want to tune a search or analyse which heuristic
improves your data most.

### Step 1 — Configure the search

![Local Search form](images/manual/13-localsearch-form.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Upload zone | One `.data` file and one `.header`/`.hdr`, as in GLA Search. |
| 2 | `heuristic (-r)` | The local-search operator to apply: **Split-Join 1**, *Replace-Worst*, *Replace-Smallest*, *Random-Swap v1/v2*, *Split-Join 2*. Selecting **7** cycles through all operators; **8** adapts the choice by each operator's success rate. |
| 3 | `heuristicCount (-j)` | Number of operator applications per trial (one is added internally). |
| 4 | Run | Starts the search; results land on the same Search / SC Graph / Partition / Dendrogram / Summary / Report tabs as GLA, with the same partition/centroids/log downloads. |

`kstopwhen (-S)`, `epsilon (-E)`, distance/centroid types and *jeffreys-prior*
(`-J`) behave exactly as in GLA Search (tooltips show the CLI flags).

### Step 2 — Follow the operator log

![Operator improvements](images/manual/14-localsearch-operators.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Operator improvements | A legend of the available operators plus a live per-`k` log: squares light up whenever an operator application actually improves the partition, and proportional statistic bars finalise once the search completes. Patterns here tell you at a glance which heuristic drives your data. |
| 2 | Status | Runs in the background exactly like GLA (`Search started…` → `Search complete.`). |

---

## 5. Workflow: comparing two partitions (Compare)

*Compare* answers "how similar are these two classifications?" — e.g. a search
result against its refinement — with a contingency matrix and an overall
nearness distance.

![Compare form](images/manual/15-compare-form.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Upload zone | **Three files at once**: one `…partition1`, one `…partition2` and the one shared `.header`/`.hdr` both partitions were built from. |
| 2 | `exact matches (-M)` | Off (default): vectors are reassigned to their nearest centroid before matching, which is robust when cluster *labels* differ between runs. On: each vector keeps its literal cluster index. |
| 3 | `print mode (-V)` | What the matrix shows: **nearness matrix** (1, default), total frequencies (2) or partition comparison (3). |
| 4 | Run | Synchronous — the Comparison panel opens with the finished result. |

![Comparison result](images/manual/16-compare-result.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Overall distance | The nearness distance between the two partitions: **0** means the vector-by-vector assignments agree completely; higher values mean more disagreement. |
| 2 | Contingency matrix | One row/column per cluster, each cell counting how many vectors cluster `i` placed you into cluster `j`. Identical partitions produce a matrix with counts only on the diagonal. |

---

## 6. Workflow: validating a result with Bootstrap

*Bootstrap Analysis* reruns the classifier on resampled data at a **fixed**
cluster count `k` and reports the stability of the stochastic complexity — the
standard way to check whether your chosen `k` is trustworthy.

![Bootstrap form](images/manual/17-bootstrap-form.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Upload zone | One `.data` file and one `.header`/`.hdr`, as in GLA Search. |
| 2 | `bootstrap-k (-K)` | The fixed number of clusters for every trial (required) — download your partition from a search to see which `k` is worth testing. |
| 3 | `bootstrap-size (-N)` | Number of bootstrap trials to run (default 50). |
| 4 | Run | Opens the Results panel; the determinate progress bar tracks completed trials. `bootstrap-i (-I)` adds a resampling correlation analysis (0 omits it). |

![Bootstrap results](images/manual/18-bootstrap-result.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Statistics table | The stability summary: trial count, mean/std-dev/min/max SC across trials, the trial-vs-SC correlation and resampling statistics — the same numbers the CLI bootstrap writes. |
| 2 | Trial SC histogram | Histogram of stochastic-complexity values over all trials; a wide spread signals an unstable `k`. Below it, the best partition found (with its *Download best partition* control when the analysis finishes). |

---

## 7. Workflow: inspecting an SC curve with Function Plot

*Function Plot* turns a `.centroids` log file into the code-length curves of a
search without rerunning anything — ideal for deciding which `k` to pick from a
centroid log produced by any Binclass search or the CLI.

### Step 1 — Upload the centroid log

![Function Plot form](images/manual/19-function-form.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Upload zone | **Three files at once**: one `.centroids` centroid log, its `.header`/`.hdr` and the `.data` it was searched against. The *Download centroid log* button of a GLA search produces exactly this input. |
| 2 | Distance type / `class weights (-w)` | Metric used for the information calculation; class weighting mirrors the classifier setting the log was produced with. |
| 3 | Run | Scores every record of the log and opens the Graphs panel. |

### Step 2 — Read the curves and export raw data

![Function Plot result](images/manual/20-function-result.png)

| # | Element | Notes |
|---|---------|-------|
| 1 | Measure graphs | SC (uniform) and SC (Jeffreys), Shannon entropy and codelength as functions of the number of classes. The dashed marker highlights the **minimum-SC `k`** (here `k = 66`). The *Raw data* accordion panel below lists every scored value as a table, and *Download CSV* exports it (`function.csv`) for further analysis. |

---

## 8. Remaining views at a glance

All remaining views follow the same pattern: **upload → configure → run →
review/download**, with a `?` help button and tooltips throughout.

| View | One-line description |
|------|----------------------|
| *Cumulative Class.* | Robust clustering for unbalanced data, built over multiple cumulative passes. |
| *Semi-Cumulative* | Lightweight variant of cumulative classification (`sclassify`). |
| *Fast Classify* | Quickly classifies a vector set against given centroids without any search. |
| *Mixture (EM)* | Fits an EM mixture model to the data and reports cluster probabilities. |
| *Centroids* | Computes per-vector cluster-centroid distances/probabilities and exports centroid files. |
| *Data Generator* | Generates synthetic random, Markov or Bernoulli vector sets; preview, label and download them as Binclass data files. |
| *Dendrogram* | Builds a hierarchical-clustering dendrogram from a `.partition` file. |
| *Cut / Interval* | Cuts a classification into clusters at a chosen similarity interval (selectable cut strategies). |

---

## 9. Practical tips

- **Upload pairs matter.** Every view validates strict file combinations
  (`.data` + `.header`, `.header` + `.data` + `.centroids`, …) and reports
  mismatches in the status line instead of failing silently.
- **Reset with *New search*.** Each view keeps its loaded data and results; use
  *New search* to clear them without leaving the page.
- **Reuse outputs.** `.partition` and `.centroids` files produced by the UI use
  the classic Binclass formats, so they round-trip directly into the CLI `binclass`
  tool and into other views' uploads — chain workflows freely.
- **Prefer defaults first.** Run with default parameters, inspect the *SC
  Graph* and *Report*, then adjust only the parameters (tooltips show the CLI
  flags) that the data actually calls for.
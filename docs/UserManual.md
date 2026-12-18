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
  (see [§4](#4-other-tools-at-a-glance)).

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
  clustering of the best partition on demand (large datasets may take a few
  seconds).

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

## 4. Other tools at a glance

All utility views follow the same pattern: **upload → configure → run →
review/download**, with a `?` help button and tooltips throughout.

| View | One-line description |
|------|----------------------|
| *Local Search* | Refines an existing partition by iteratively moving vectors between clusters. |
| *Cumulative Class.* | Robust clustering for unbalanced data, built over multiple cumulative passes. |
| *Semi-Cumulative* | Lightweight variant of cumulative classification (`sclassify`). |
| *Fast Classify* | Quickly classifies a vector set against given centroids without any search. |
| *Mixture (EM)* | Fits an EM mixture model to the data and reports cluster probabilities. |
| *Bootstrap* | Validates a classification with bootstrap resampling of the dataset. |
| *Centroids* | Computes per-vector cluster-centroid distances/probabilities and exports centroid files. |
| *Compare* | Compares two partitions and renders a comparison matrix (agreement/disagreement). |
| *Function Plot* | Plots the code-length (SC) function of a `.centroids` log file. |
| *Data Generator* | Generates synthetic random, Markov or Bernoulli vector sets; preview, label and download them as Binclass data files. |
| *Dendrogram* | Builds a hierarchical-clustering dendrogram from a `.partition` file. |
| *Cut / Interval* | Cuts a classification into clusters at a chosen similarity interval (selectable cut strategies). |

---

## 5. Practical tips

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
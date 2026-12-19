# Custom Components — Product Requirements Document (PRD)

**Status:** Draft for review
**Module area:** `binclass-components` → consumed by `binclass-ui`
**Tech stack:** Java 25, Vaadin 25.3.x, Lit (TypeScript client-side), JUnit 6, Playwright / BrowserlessTests, JSoup, no Lombok, no Spring/CDI

---

## 1. Purpose

The UI module needs custom visual components to render the results of binary-vector
clustering in a way that Vaadin's stock components cannot express directly — a
**partition family** for displaying clustering structure plus a
**result-visualization family** for the analysis output:

- A **vector** as a grid of black/white cells (one cell per bit).
- A **centroid** as a grid of grey-shaded cells (probability per bit).
- A **cluster** grouping one centroid with its assigned vectors, collapsible and lazily populated.
- A **partition** aggregating clusters plus a header summarising global metrics.
- A **tree** rendering the `TreeBuilder` dendrogram as an SVG diagram of lines and knobs (§6).
- A **graph** plotting Stochastic Complexity vs. number of clusters as a line chart with an highlighted optimal-k minimum point (§7).

These are implemented as web components in TypeScript (Lit) and exposed to Java via
Vaadin's server-side annotations (`@Tag`, `@JsModule`, `@ClientCallable`). Note: `@NpmPackage` is not used since the components are not published to npmjs.

> **Consolidation note:** this document absorbs the former `docs/TreeComponent.PRD.md`
> and `docs/GraphComponent.PRD.md` (deleted after the merge). Chapters 3–5 and 8–9
> cover the partition family, §6 covers the Tree component, §7 covers the Graph
> component. The shared binding / theming / testing / API conventions apply to all
> six components.

---

## 2. Component Inventory

| Web component | Java wrapper | Role | Slots |
|---------------|--------------|------|-------|
| `binclass-vector` | `Vector` | Render a binary vector as black/white cells; hover highlights mismatch vs. rounded centroid. | default (cells) |
| `binclass-centroid` | `Centroid` | Render a probability centroid as grey-shaded cells; tooltip shows cluster stats. | default (cells) |
| `binclass-cluster` | `Cluster` | Centroid + collapsible, lazily populated block of vectors. | `centroid`, `vectors` |
| `binclass-partition` | `Partition` | Header with global metrics + body of clusters (see §3–§5). | `header`, `body` |
| `binclass-tree` | `Tree` | Render a binary dendrogram as SVG: lines for branches, knobs for branching points, labels for leaves, tooltips on knobs (see §6). | none (self-contained) |
| `binclass-graph` | `Graph` | Plot SC vs. number of clusters as an SVG line chart with adaptive axes and a highlighted minimum point (see §7). | none (self-contained) |

> The cluster web component is named `binclass-cluster`; the tree and graph components are intentionally self-contained — unlike the partition family they do not slot in child wrappers, all nodes/points are described by a single flat data model laid out client-side.

---

## 3. Rendering Rules — partition family

### 3.1 `binclass-vector` (Vector)

- Each bit → one square: **1 = black**, **0 = white**.
- **Grid sizing:** side length `N` scales from `2×2` up to `12×12`. The number of cells is the vector length `L`; remaining cells when `L` is not a perfect square are rendered as empty/gap.
  - `N = clamp(ceil(sqrt(L)), 2, 12)`. Non-perfect-square remainders render as empty/gap cells.
- **Responsive sizing:** the outer UI defines how much space is available for a Vector (this may
  depend on browser window resizing). The Lit component uses a `ResizeObserver` to recompute cell
  size / grid layout when available space changes, keeping squares square and within bounds.
- **Theming:** the application uses Aura theming. Components are styled against Aura; they do not need
  to support Lumo.
- **Name / identifier:** shown once as a prefix of the vector, not per cell/square. Shown inline when the grid is larger than `8×8` (i.e. `N >= 9`). For smaller grids the name/identifier moves into a `vaadin-tooltip`.
- **Tooltip (small grids):** name, identifier, and distance to centroid.
- **Hover highlight:** `vaadin-tooltip` provides built-in hover detection; the component uses the
  tooltip controller helper class from `github.com/vaadin/web-components`. A cell turns **red** when
  its bit differs from the *rounded centroid* value at that position (`>= 0.5`). See the badge example:
  [badge.ts](https://github.com/TatuLund/badge/blob/v25/src/main/resources/META-INF/resources/frontend/src/badge/badge.ts).

### 3.2 `binclass-centroid` (Centroid)

- Each bit → one square shaded grey proportional to probability `el[i] ∈ [0,1]`
  (white at 0, black at 1, linear/graded grey in between).
- **Name:** the most common vector label within the cluster (most frequent `getStrain()`; see §5.1 item 9).
- **Tooltip (`vaadin-tooltip`):** cluster distortion, weight, number of vectors assigned.

### 3.3 `binclass-cluster` (Cluster)

- Structure: a `Centroid` block + a `Vectors` block, separated by a gap.
- **Caret button** toggles show/hide of the vectors; **vectors hidden by default**.
- Collapse/expand implemented with `vaadin-detail` (or equivalent).
- **Lazy population:** when opened, the cluster requests/parses its vector list. The Java side observes the open event and pushes the vector data to the web component.
- **Slots:** `centroid` and `vectors`.
- **Length invariant:** a centroid and its vectors always share the same bit length, so `Cluster` validates this on construction and in `setVectors(...)`. If any vector's bit count differs from the centroid probability length it throws `IllegalStateException` (see §3.4.1). A mismatch signals a broken translation layer rather than valid data.

### 3.4 `binclass-partition` (Partition)

- **Header** slot: global metrics — Stochastic Complexity, cluster count, vector count, and other key metrics (§6).
- **Body** slot: a collection of `Cluster` components.
- The Java `Partition` component consumes a presentation-specific model (built from the algorithms
  `Partition`) and propagates clusters/centroids with their data; each cluster in turn populates its
  vectors. Components depend only on their own presentation records, not on `binclass-algorithms`.
- **Length invariant:** because every vector belongs to a centroid of equal length, `Cluster`
  validates the invariant (see §3.4.1). The demo view keeps all partition vectors at length 16 so
  both clusters satisfy it; the move button below preserves that invariant when relocating a vector.

### 3.4.1 Length-mismatch sanity check (`Cluster`)

In the application a centroid and its assigned vectors always share the same bit length, so `Cluster`
enforces this as an invariant rather than silently tolerating drift:

- **`assertConsistentLengths(int centroidLength, List<VectorData> vectors)`** — private helper that
  throws `IllegalStateException` when any vector's `bits().length` differs from the centroid probability
  length.
- Called from two places:
  - The **constructor**, using `data.centroid().probabilities().length` vs. `data.vectors()`.
  - **`setVectors(List<VectorData>)`**, using the current `centroid.getProbabilities().length`, so vectors
    set after construction are validated against the already-wired centroid.
- The check is intentionally a *sanity* guard: it assumes equal length by design and surfaces a broken
  translation layer (e.g. wrong bit width) as a hard failure instead of rendering inconsistent grids.
- **Length invariant:** because every vector belongs to a centroid of equal length, `Cluster`
  validates the invariant (see §3.3). The demo view keeps all partition vectors at length 16 so
  both clusters satisfy it; the move button below preserves that invariant when relocating a vector.

---

## 4. Data Flow (Java ↔ TypeScript) — partition family

> The Tree and Graph components have their own, simpler data flows in §6 and §7.

```
Partition (Java) ──creates──▶ Cluster wrappers (one per cluster) ──on open──▶ loads Vectors
      │                              │
      │ model: Partition + InfiniteCentroids   each Vector bound to its rounded centroid
      ▼                              ▼
binclass-partition (TS)        binclass-cluster / binclass-vector (TS)
```

- **Algorithms model source of truth:** `org.binclass.algorithms.core.Partition`,
  `InfiniteCentroids`, `Centroid`, `BinaryVector`, `VectorSet`. These live in
  `binclass-algorithms` and are NOT depended upon by `binclass-components`.
- **Presentation-specific data model:** `binclass-components` defines its own immutable presentation
  records (e.g. `VectorData`, `CentroidData`, `ClusterData`, `PartitionModel`) that carry only what
  the UI needs — bits/probabilities, meta info for highlight/tooltip (name, identifier,
  distance-to-centroid), and cluster stats (distortion, weight, vector count).
- **Translation layer:** `binclass-ui` maps the algorithms model into these presentation records and
  feeds them to the components. Components consume only their own presentation model.
- **Push data to TS:** set properties via `setProperty(...)` — Vaadin handles both scalar values and
  arrays/objects automatically through Jackson serialization internally.
- **TS → Java signals:** open/close of cluster, selection of a vector/cluster — delivered as DOM
  events that the Java wrapper observes (`addEventListener` / property change). `@ClientCallable`
  may be used in some cases; `@BrowserCallable` is NOT used (that annotation is Hilla-only and we are
  not using Hilla).

---

## 5. Lazy Loading Design

- Triggered by the cluster "open" event observed on the Java side.
- **Lazy population:** when a cluster opens, the Java side observes the open event and pushes the
  vector data to the component. No virtual scrolling — vectors are simply populated on demand as they
  become visible / needed.
- **Scale expectation:** whole-partition vector counts can be large; lazy population avoids loading
  all clusters' vectors up front.

---

## 6. Tree component (`binclass-tree`)

> Absorbed from `docs/TreeComponent.PRD.md` (deleted after the merge). Renders the
> hierarchy produced by `org.binclass.algorithms.core.TreeNode` (built via
> `TreeBuilder.makeTreePnn(...)` / `makeTreePnn2(...)`). Vaadin's stock components cannot
> express a binary tree with positioned branches, so this is implemented as the web
> component `binclass-tree` in TypeScript (Lit), exposed to Java via `@Tag` +
> `@JsModule`, following exactly the same binding conventions as `Vector`/`Centroid`/
> `Cluster`/`Partition` (§8 decisions #2/#3) but drawing SVG lines and knob dots rather
> than cell grids.

### 6.1 Purpose & requirements

- Visualize the hierarchy produced by `TreeBuilder`.
- Built with Lit, similar fashion to the Partition components, but simpler.
- **Leaves** carry a label = the most common name of the vector in the cluster representing that leaf (most frequent `BinaryVector.getStrain()`).
- **Branches** drawn as lines — SVG is the first option for drawing them.
- **Branching points** rendered as visible dots / knobs.
- **Hover on a knob** shows a tooltip with the info at that point: most common name, size of the joint cluster, etc.

### 6.2 Input model (algorithms side)

The source of truth is `org.binclass.algorithms.core.TreeNode` (immutable):

```java
public final class TreeNode {
    double getSC();          // sum-of-costs / merge cost at this level
    String getName();        // label ("C1", "Merged", "Root", or leaf strain name)
    TreeNode getLeft();      // left child (null for leaves)
    TreeNode getRight();     // right child (null for leaves)
    boolean isLeaf();        // true when both children null
}
```

`TreeBuilder` produces a binary dendrogram:

- **Leaves** = the original partition clusters (`"C1" … "Cn"`), each seeded with its singleton stochastic complexity.
- **Internal nodes** = merges, labeled `"Merged"` / `"Root"`, carrying the SC of the post-merge composition.
- The root is a single node; `makeTreePnn` returns `null` for an empty partition and a lone leaf when there is only one cluster.

To render meaningful **leaf labels** and **joint sizes**, the translation layer aggregates at the cluster level only (no per-vector data is pushed to the client):

- its size (`Partition.getClusterSize(i)`) — number of vectors;
- the most common strain name among its members (most frequent `BinaryVector.getStrain()` over `partition.getElements(i)`).

Internal nodes additionally carry their `sc` and a derived **joint size** = sum of both children's sizes. The same most-common-strain rule is applied to the whole subtree so an internal node can show its joint-cluster name in its tooltip.

### 6.3 Presentation data model (to define in `binclass-components`)

A **flat, index-addressed** list of nodes is simplest for client-side layout and avoids deep recursive Java↔TS property trees. Each node references its children by index (`-1` = none).

```java
@NullMarked
public record TreeNodeData(
        /** Unique 0-based id within the tree (list index). */
        int id,
        /** Original identifier from `TreeNode.getName()` (`"C1"`, `"Merged"`,
         * `"Root"`); kept as a fallback when strains are empty. */
        String name,
        /** Sum-of-costs / merge cost at this node (kept for reference; not used
         * to position nodes — see §6.4.1). */
        double sc,
        /** Number of vectors in the subtree rooted here (joint cluster size). */
        int size,
        /** Most common strain name in that node's subtree — used as the leaf
         * inline label and as the internal-node tooltip name. "" when unknown. */
        @org.jspecify.annotations.Nullable String label,
        /** How many vectors share `label` within this subtree. 0 when empty. */
        int frequency,
        /** True when this node has no children. */
        boolean isLeaf,
        /** Id of left child, or -1. */
        int leftChild,
        /** Id of right child, or -1. */
        int rightChild) { }

@NullMarked
public record TreeModel(
        /** Flat list of nodes; index == id. */
        List<TreeNodeData> nodes) { }
```

Design decisions locked into the model:

- **Leaf-level data only:** the tree does not receive individual vectors, so each node carries just its `label` (most common strain name), its `size` and the `frequency` of that name within the subtree.
- **Tie-break:** when two or more strains are equally frequent in a subtree, the one that occurs **first** wins. First occurrence is deterministic given node order.
- **Leaf vs internal:** leaves carry the inline `label`; internal nodes do not render a label and rely on their knob tooltip, which still shows the subtree's most common name, size and frequency.
- **Global metrics / title:** rendered in a separate div/span component outside `Tree`, so `TreeModel` carries no title/metric field.

### 6.4 Rendering rules

#### 6.4.1 Layout (horizontal classic dendrogram)

The reference layout is a **horizontal** dendrogram — root on the left, leaves on the right, branches drawn as orthogonal right-angle polylines. Node positions are computed client-side from the flat list (no per-node coordinates pushed from Java):

- **Merge axis (x):** uniform normalization — each node's horizontal position is derived from its depth/position with a fixed scale **not tied to any metric**. The root sits at the smallest x and leaves spread evenly toward the right; no cost value drives spacing.
- **Leaf order:** a tidy-tree pass (reingold-tilford-style) assigns leaf columns by in-order traversal, packing labels without overlap; internal nodes are centered between their children on the x-axis.
- **Row axis (y):** leaves share one row; internal nodes sit vertically between their two children. Row assignment only needs to avoid label/edge overlap — it is not cost-scaled.

#### 6.4.2 SVG drawing

- Render a single `<svg>` element inside the Lit component's shadow DOM.
- **Branches:** draw each parent→child edge as an orthogonal right-angle polyline, matching the classic dendrogram look (root left, leaves right).
- **Knobs:** draw a `<circle>` at every branching point (internal node) position — the visible dot / knob where its two branches meet.
- **Labels:** render each leaf's label as `<text>` adjacent to that leaf. Internal nodes do **not** get an inline label; they are identified by their knob and fully described in the tooltip (§6.4.3).
- Sanitize all text with JSoup content mode before inserting into SVG `<text>`.

#### 6.4.3 Knobs and tooltips

- Each internal-node knob is a visible dot carrying hover context.
- **Tooltip content:** most common strain name at that merge, joint cluster size, and frequency of that name within the subtree, formatted as multi-line text.
- **Tooltip mechanism:** native SVG `<title>` child of each knob circle. The tree renders many nodes, each with its own tooltip, so Vaadin's `TooltipController` (single component-level tooltip) does not fit — the per-node `<title>` element gives the correct hover behaviour out of the box.

#### 6.4.4 Labels

- **Leaf-only labels:** only leaves render an inline label — the most common strain name in that leaf's cluster.
- **Fixed width + ellipsis:** each leaf label occupies a fixed-width column; longer names truncate with an ellipsis (CSS `text-overflow: ellipsis` on the SVG `<text>`). The full text is always available via the knob/leaf tooltip, so truncation never hides information.
- Empty / unknown name falls back to the node `name` (`"C1"` …) or index.

### 6.5 Container, theming & interaction

- **Scrolling container:** the tree is rendered inside a scrolling container so up to ~150 leaf labels never overflow the viewport — horizontal (and vertical, if needed) scrollbars appear when content exceeds the available space. The SVG itself still lays out fully; only its host scrolls (same pattern as the graph, §7.11).
- **Theming:** Aura only — components style against Aura CSS custom properties; no Lumo support required (§8).
- **Hover-only tooltips.** No click-to-collapse / expand of subtrees, and zoom/pan is minimal or none — the tree is a read-only visualization for up to ~150 leaves. Hovering a knob shows its SVG `<title>` tooltip (§6.4.3).

---

## 7. Graph component (`binclass-graph`)

> Absorbed from `docs/GraphComponent.PRD.md` (deleted after the merge). Renders a line
> chart plotting *Stochastic Complexity (SC)* as a function of the *number of clusters*,
> reusing the same Java ↔ Lit binding conventions (§8 decisions #2/#3) but rendering an
> SVG line chart with adaptive axes and a highlighted minimum point.

### 7.1 Purpose & requirements

The graph visualizes how **Stochastic Complexity** changes as the number of clusters `k` varies, so an analyst can read off the *global minimum* — the cluster count with the lowest stochastic complexity. It displays the result of a single search run (range, automatic, or local), exactly the curve produced by that search:

- `AutomaticSearch.run()` runs GLA for each cluster count `k`, records the best SC per `k`, and keeps the global best (`argmin_k SC(k)`).
- `DistanceCalculator.stochasticComplexity(partition, k, l)` (and its Jeffreys / uniform variants) is the source of each `SC(k)` value.

The reference sketch (`docs/graph.png`) shows the target look: x-axis *No. of classes*, y-axis *Stochastic complexity*. Unlike the sketch, the **minimum point must be explicitly marked** (a knob plus crosshairs to both axes).

Requirements:

- Line chart of SC vs. number of clusters; built with Lit + SVG, same conventions as the other components (`@Tag` + `@JsModule`).
- **Data model is simple** — a list of `(k, SC(k))` points indexed by cluster count.
- **Y-axis auto-detects the min/max range** client-side; no fixed bounds pushed from Java.
- **X-axis labeling is adaptive** — the range can be as small as `1–10` or as large as `1–200`, so tick spacing adapts automatically.
- **Minimum point indicated** with a knob and crosshairs to both axes.
- **Small datasets** (< ~200 numbers); no lazy-loading / virtual scrolling needed.

### 7.2 Input model (algorithms side)

The source of truth for each data point is a cluster count `k` and its best stochastic complexity:

```java
double sc = DistanceCalculator.stochasticComplexity(partition, k, l); // or Jeffreys/uniform variant
int    k  = ...;                                                      // number of clusters (>= 1)
```

`AutomaticSearch` / `RangeSearch` already compute the best `SC(k)` for every `k` in a search range and track the global minimum. The graph consumes only the resulting **series** — an ordered list of `(k, SC(k))` pairs; no per-vector data is pushed to the client.

- **Algorithms model source of truth:** `Partition`, `VectorSet`, `DistanceCalculator` — NOT depended upon by `binclass-components` (§8 decision #2).
- **Presentation-specific data model:** `binclass-components` defines its own immutable records (`GraphPoint`, `GraphModel`) carrying only what the UI needs.
- **Translation layer:** `binclass-ui` builds the series from whatever search produced it and feeds the points to the component.

Data flow (one push; optional reactive `ValueSignal<GraphModel>` binding recommended so later updates rebuild the chart automatically):

```
AutomaticSearch / RangeSearch (best SC per k) ──translation──▶ GraphModel (list of points)
                            │                                          │
                            │  setProperty / ValueSignal               ▼
binclass-graph (TS): computes adaptive axes → draws line + min-point knob + crosshairs
```

- **Push data to TS:** `setProperty(...)` — Vaadin auto-serializes scalars/arrays/objects through Jackson internally (§8 decision #3). A whole-series object pushed once is sufficient.
- **TS → Java signals:** none required — the graph is read-only data, not a control input; hover and the tracking crosshair live entirely client-side (§7.11).

### 7.3 Presentation data model (to define in `binclass-components`)

A flat list of points is simplest and maximally flexible — each point carries its own cluster count `x` and SC value `y`, so the x-axis range is derived from the data itself.

```java
@NullMarked
public record GraphPoint(int x, double y) {
    /** Cluster count `x` is always an integer; SC value `y` must be finite —
     * NaN / Infinity are rejected at construction. */
    public GraphPoint {
        if (!Double.isFinite(y)) {
            throw new IllegalArgumentException("GraphPoint SC value must be finite");
        }
    }
}

@NullMarked
public record GraphModel(List<GraphPoint> points) {
    public GraphModel {
        this.points = List.copyOf(points);
        if (this.points.isEmpty()) {
            throw new IllegalArgumentException("points must not be empty");
        }
    }

    /** Returns an unmodifiable copy of the point list. */
    public List<GraphPoint> points() {
        return List.copyOf(points);
    }
}
```

Design decisions locked into the model:

- **One finite coordinate per point.** Non-finite SC values are filtered out by the translation layer before the record is built, so rendering never special-cases `NaN`. The record enforces finiteness of `y`; `x` is always a whole integer.
- **Explicit `x` (integer).** The x-axis range `[minX, maxX]` is derived from the data and fully adaptive — no implicit "index + start" arithmetic. Contiguous ranges are built with `x = kstart + i`.
- **Order.** Points arrive in search order; the client sorts by `x` before drawing.
- **Missing values / gaps.** A cluster count may have no finite SC, so points need not form a contiguous integer range; the chart draws only present points and adaptive ticks skip missing counts.
- **Title / axis labels** ride as metadata on the pushed object (§7.10); they are not part of the point records.

> **Why pairs and not a plain list:** cluster counts are always integers while SC values are decimals, and a given `k` may have *no* finite SC (a failed run), so points can be non-contiguous. `GraphPoint(x, y)` captures that directly. Locked in (§13, decision G1).

### 7.4 Rendering rules — canvas & coordinates

- Render a single `<svg>` element inside the Lit component's shadow DOM, wrapped in a scrolling container (as with Tree) so large canvases never overflow the viewport.
- **Responsive sizing:** the graph takes the size of its container (typically 100%); the Lit component uses a `ResizeObserver` to recompute pixel dimensions / viewBox when space changes — same pattern as `binclass-vector`. Axes stay square-ish and within bounds.
- A fixed set of margins defines the plot area: left margin for y tick labels, right/top/bottom margins for x tick labels (and optional axis titles).

### 7.5 Y-axis auto-detection (min/max from data)

- Compute `yMin` / `yMax` from all point `y` values (points are already finite by construction).
- **Zero-range guard:** if `yMin == yMax` (single value or flat series), expand symmetrically around it so a usable axis band exists.
- **Headroom:** pad top and bottom by a fraction of the span (~5–10 %) so the minimum knob is not pinned to the edge. Round padded endpoints outward to "nice" numbers before generating ticks.
- Generate tick values with a **friendly-interval** algorithm targeting roughly 5–8 ticks (§7.7).
- **Fully automatic bounds:** axes are derived purely from the data — no Java-side min/max override (recomputing over < ~200 pairs is cheap).

### 7.6 Minimum-point highlight (knob + crosshairs)

- Find the point with the smallest `y` (`argmin`). Ties resolve to the leftmost / smallest-`k` point for determinism.
- **Knob:** a highlighted filled circle at that data point, larger and in an accent colour than any other marker (e.g. `hsl(215, 60%, 45%)` like tree knobs, or an Aura accent token).
- **Crosshairs:** dashed lines from the knob to both axes — vertical down to the x-axis at the optimal `k`, horizontal to the y-axis at the minimum SC.
- **Axis annotations:** small labels at the two axis intersections stating the optimal cluster count and the minimum SC value (formatted per §7.9).
- If the series is monotonic (minimum at an endpoint), still highlight that endpoint knob; crosshairs run to whichever axes are reachable.

### 7.7 Adaptive x-axis labeling

The same code must look right for `1–10`, `1–50`, `1–100`, and `1–200` clusters. The x-axis step is chosen from a fixed mapping keyed on `maxX`:

| Max cluster count (`maxX`) | Tick interval | Example labels |
|---------------------------|---------------|----------------|
| ≤ 10  | 2  | 2, 4, 6, 8, 10 |
| ≤ 50  | 5  | 5, 10, …, 50 |
| ≤ 100 | 10 | 10, 20, …, 100 |
| ≤ 200 | 20 | 20, 40, …, 200 |

Ticks snap to nice values: first tick = `floor(minX / step) * step`, then successive ticks up to `maxX`. When `minX > 1` the leading labels start at that snapped value rather than at 1.

The y-axis uses a friendly-interval algorithm over its padded range (§7.5), targeting ~5–8 ticks and rounding to nice values.

### 7.8 Line & points

- Sort points by `x`, then draw a single connected **polyline** through them in x order, so the curve reads left-to-right even if push order differs.
- Stroke: thin line in a theme-neutral colour (e.g. `hsl(0, 0%, 45%)` like tree edges).
- **No area fill and no per-point markers** — only the global-minimum point carries a marker (§7.6).

### 7.9 Number formatting

- **Y-axis SC labels:** rounded to **0 decimal places** — e.g. `23`, `25`.
- **Global-minimum value:** shown with **2 decimal places** wherever displayed (axis annotation and hover tooltip), so the precise optimum reads as e.g. `24.73` rather than a rounded tick.
- Cluster-count labels on x: rendered as integers (`k` is always an integer).
- English only, so no locale grouping/decimal separators are needed; keep formatting simple and consistent.

### 7.10 Titles & axis labels (optional)

- **Configurable axis labels via a small Java API:** y-axis title defaults to *"Stochastic complexity"* and x-axis title to *"No. of classes"*, matching the reference sketch and domain vocabulary, but settable so the graph can be reused for other purposes. English only — no localization layer.
- A component-level heading/title is optional; keep it out of `GraphModel`/`GraphPoint` and pass it as metadata on the pushed object if used.

### 7.11 Container, theming, interaction & accessibility

- **Scrolling container** around the SVG, mirroring Tree: up to ~200 points never overflow the viewport; only the host scrolls.
- **Theming:** Aura only; style against Aura CSS custom properties / theme tokens for colours, font family, and radii — no Lumo support required (§8).
- **Tracking crosshair:** while the cursor moves over the plot, a vertical guide follows it along the line to the nearest data point and shows that point's `(k, SC)` in a tooltip.
- The minimum-point knob is always visible (not hover-only); hovering it additionally shows its exact `(k, SC)` with 2 decimals (§7.9).
- **Read-only:** no interaction events are pushed back to Java — the graph is data, not a control input.
- **Accessibility:** coarse — expose the chart as an SVG `role="figure"` with an `aria-label` summarising it: axis titles, cluster range `[minX, maxX]`, and global minimum. Fine-grained per-point exposure is not required.

### 7.12 Edge cases

- **Empty model** → render empty axes / placeholder. The record already forbids an empty point list; the wrapper handles a null model by clearing the chart.
- **Single point** → plot the knob, derive x/y bands with symmetric padding around that value.
- **Flat series** (`yMin == yMax`) → symmetric y padding so ticks still exist (§7.5).
- **Non-contiguous / unordered x** → client sorts by `x`; adaptive ticks work on whatever `[minX, maxX]` results.

---

## 8. Decided Design Defaults

The following decisions are locked in as defaults (adjust later if needed):

| # | Topic | Decision |
|---|-------|----------|
| 1 | Web component tags | `binclass-vector`, `binclass-centroid`, `binclass-cluster`, `binclass-partition` (cluster tag = `binclass-cluster`). |
| 2 | Module layout | `binclass-components` defines its own presentation-specific data model and does **not** depend on `binclass-algorithms`. The algorithms model is mapped to presentation records in `binclass-ui`. |
| 3 | Java↔TS binding | Data pushed via `setProperty(...)` — Vaadin auto-serializes scalars and arrays/objects through Jackson internally. Client→server signals observed as DOM events (`addEventListener`/property change). `@ClientCallable` used where convenient; `@BrowserCallable` NOT used (Hilla-only, we don't use Hilla). |
| 4 | Grid sizing | `N = clamp(ceil(sqrt(L)), 2, 12)`; remainder cells as gaps. Outer UI defines space with a Lit `ResizeObserver`; vector name shown once as a prefix when grid > 8×8, else in tooltip. |
| 5 | Hover highlight | Vector's component-specific data model carries rounded-centroid meta (bits); TS rounds at `>= 0.5` and marks mismatched cells red on hover via `vaadin-tooltip`. |
| 6 | Tooltip metrics | Vector (small grid): name, identifier, Hamming distance to centroid. Centroid: class distortion, weight, vector count. |
| 7 | Lazy loading | Lazy population only — Java pushes vector data when a cluster opens / vectors become visible; no virtual scrolling. |
| 8 | Header metrics | Stochastic Complexity (partition), cluster count, vector count. Overall distortion included if cheaply available. |
| 9 | Label definition | Centroid name = most frequent `BinaryVector.getStrain()` in the cluster; fall back to cluster index when empty/unknown. |
| 10 | Interaction events | Hover (tooltip) + click-selection of cells, vectors, and clusters. Selection delivered as custom events to Java. |

## 9. Metrics Mapping (algorithms model → display)

| Display metric | Source in `binclass-algorithms` |
|----------------|----------------------------------|
| Cluster size | `Partition.getClusterSize(i)` |
| Total vector count | `Partition.getNumberOfVectors()` |
| Cluster SC (sum-of-costs) | `InfiniteCentroids.getSC(i)` |
| Partition SC | `DistanceCalculator.stochasticComplexity(partition, k, l)` |
| Class distortion | `DistanceCalculator.classDistortion(vectorSet, centroid)` (avg Hamming to centroid) |
| Overall distortion | `DistanceCalculator.overallDistortion(partition, centroids)` |
| Weight | `Centroid.getWeight()` (frequency ratio class_size / total) or raw count? |
| Vector→centroid distance | `DistanceCalculator.hammingDistance(vector, centroid)` |

> **Open:** which exact metrics belong in the Partition header and per-component tooltips (see Open Questions, item 10).

---

## 10. Testing Strategy (per Agents.md)

- **JUnit 6** — Java wrapper logic, property/event mapping helpers, any pure TS→Java data shaping done in Java.
- **Playwright e2e** — every component with client-side (Lit/TypeScript) code, since these require a browser to exercise the web-component behaviour (grid sizing via ResizeObserver, hover red cells, lazy load, collapse). BrowserlessTests have little value here because the components' logic lives in the TypeScript/Lit client side rather than on the Java server.
- **Tree (§6)** — JUnit 6 covers flat-list construction from `TreeNode`, child-index wiring, `sc`/`size` propagation and leaf-name assignment; Playwright (`TreeIT`) asserts presence of `<svg>`, edge-line and knob-circle counts matching node counts, leaf label text, per-knob hover tooltips, and responsive re-layout. Demo route `tree` with mock data: single-cluster tree (renders as a single line/vertex), two-cluster merge, multi-level ladder, long strain names, wide tree for the scrolling container; empty partition / `null` root throws.
- **Graph (§7)** — JUnit 6 covers the `GraphPoint`/`GraphModel` records (immutability, finiteness guard, empty-list rejection) and flat-list construction from a search result; Playwright (`GraphIT`) asserts adaptive y-axis tick count/labels for known ranges, x-tick interval mapping per §7.7 (e.g. `1–10` integers vs `1–200` round intervals), the minimum knob + crosshairs at the correct data point with a 2-decimal SC value, tracking-crosshair readout on hover, and resize re-layout. Demo route `graph` with mock data: narrow (`1–10`) vs wide (`1–200`) ranges, interior vs endpoint minima, flat / single-value series for the zero-range guard.
- HTML shown to users sanitized with JSoup content mode (including TS-side SVG text, §6.4.2).

### 10.1 Playwright approach (Vaadin docs)

Follow Vaadin's [Testing Applications with Playwright](https://vaadin.com/docs/latest/guide/testing/e2e-playwright) guidance, adapted for this non-Spring Boot setup:

- **Java-based** tests in `binclass-components/src/test/java`, named `*IT.java` so the `it` profile + maven-failsafe picks them up.
- **Server lifecycle:** reuse the existing jetty-ee11-maven-plugin config (`useTestScope=true`) and the `it` profile's `start-jetty`/`stop-jetty` executions bound to `pre-integration-test`/`post-integration-test`. No Spring Boot needed — start the dev build on a fixed port, then drive it from Playwright.
- **Playwright lifecycle:** one shared `static Playwright playwright = Playwright.create()` in `@BeforeAll`, launch Chromium per test, and `playwright.close()` in `@AfterAll`.
- **Locators/assertions:** use XPath/CSS locators (e.g. `//binclass-vector`) with implicit wait; assert on rendered cells, grid dimensions, hover-red state, lazy-populated vectors, and collapse toggling.
- **Reactive move (`PartitionIT`):** drives the real web component in a browser to prove that changing
  the bound model propagates reactively. It opens a partition cluster (index 1 — index 0 is the standalone
  demo cluster), clicks `#move-vector-btn`, reopens both clusters, and asserts the moved vector left its old
  cluster and arrived in the other one. Because `Partition` rebuilds fresh `Cluster` instances on every model
  change (which start closed), the test re-queries and re-opens each cluster before asserting.

### 10.2 Minimal demo application under test scope

A minimal Vaadin view that hosts the components for Playwright to drive. Placed in **test scope** so jetty's `useTestScope=true` serves it without a separate main entry point.

- **Location:** `binclass-components/src/test/java/...` (mirrors how `binclass-ui` copies test-scoped views into the runtime classpath for the client-side compiler).
- **Mock data:** sufficient to exercise every representation edge case — does **not** need to be mathematically correct, only visually representative. Cover: short vectors (2×2 … 8×8), long vectors (>64 bits → up to 12×12 with remainder gaps), missing values, small/large clusters, empty clusters, single-cluster partitions, and a partition spanning many clusters for the header metrics.
- **Edge cases to demonstrate:** grid sizing at each `N` boundary; name-as-prefix vs tooltip switch at `N = 9`; hover-red mismatch cells; centroid grey-shade gradient across probabilities near 0 / 0.5 / 1; lazy vector population on cluster open; collapse/expand caret state.
- **Reactive move demo:** the partition section binds a whole `PartitionModel` through a Vaadin
  `ValueSignal<PartitionModel>` and exposes a button (`#move-vector-btn`) that relocates one vector
  between two clusters. Clicking it calls `modelSignal.set(newModel)`, which pushes a fresh model
  reactively so the header and cluster list rebuild without any manual update. Vectors are kept at a
  uniform length (16) so both clusters satisfy `Cluster`'s length invariant before and after the move.

---

## 11. Vaadin APIs (researched for v25.3)

All wrappers extend `com.vaadin.flow.component.Component` and use the three core annotations.
`@NpmPackage` is omitted since components are written locally in `frontend/`.

| Concern | API | Used by |
|---------|-----|---------|
| Web component tag | `@Tag("binclass-vector")` (must match `customElements.define`) | all wrappers |
| Client-side module | `@JsModule("./vector.ts")` (`./` prefix → `frontend/`, not `node_modules/`) | all wrappers |
| Property set/get | `getElement().setProperty(name, value)` / `getProperty(name, default)` | data push (scalars + arrays via Jackson) |
| Event mapping | `@DomEvent("open")` with nested `ComponentEvent` + `@EventData("event.detail.x")` | cluster open/close, selection |
| Child content | `HasComponents` / `HasComponentsOfType<T>` mixin; add children to root element | Partition body (clusters) |
| Named slots | Vaadin `SlotUtils` (e.g. `SlotUtils.setSlot(child, "vectors")`) to set the slot attribute on children, then append to root; TS template declares `<slot name="...">`. Robust way to wire named slots from Java. | Cluster centroid/vectors, Partition header/body |
| Collapse/expand | `vaadin-detail` (`vaadin-details-flow`) — `setExpanded`, `open()`, `close()` | Cluster caret toggle |
| Tooltip | Lit `TooltipController` from `@vaadin/component-base/src/tooltip-controller.js`; `<slot name="tooltip">` + built-in hover detection | Vector, Centroid (see badge.ts example) |
| Responsive sizing | Lit `ResizeObserver` in the TS component recompute cell size / viewBox on available-space change | Vector grid, Tree, Graph |
| SVG-based components | dedicated self-contained Lit modules `./src/tree.ts`, `./src/graph.ts` (no slots; data + layout entirely client-side) | `Tree`, `Graph` |
| Theming base | extend `ThemableMixin(LitElement)` in TS; style against Aura CSS custom properties | all TS components |

### Locked-in API decisions (reviewed autonomously)

- **Data passing:** Java calls `getElement().setProperty(name, javaObject)` with a `List`/`Map`; Vaadin auto-serializes to JSON via Jackson. No manual string serialization.
- **Cluster collapse:** the `Cluster` wrapper extends `@Tag("vaadin-detail")` (`vaadin-details-flow`) and holds the centroid + vectors as light-DOM children inside it; collapse handled by Vaadin's detail (caret toggle, `setExpanded`/`open()`/`close()`).
- **Lazy load trigger:** primary mechanism is observing the open event via `@DomEvent("open")`; Java then pushes vector batches with `setProperty(...)` as they become visible. `@ClientCallable` remains a fallback for pull-based loading if needed.
- **Slots vs children:** named slots wired from Java with Vaadin's `SlotUtils` (e.g. `SlotUtils.setSlot(child, "vectors")`) which sets the slot attribute on child elements; append to root and TS template declares `<slot name="...">`. Cluster uses `centroid`/`vectors`; Partition uses `header`/`body`.
- **Reactive model binding:** `Partition.bindPartitionModel(ValueSignal<PartitionModel>)` binds the whole
  presentation object through Vaadin's local signal (`getElement().bindProperty(PROPERTY_MODEL, model, null)`)
  and registers a `Signal.effect(...)` that rebuilds the body clusters whenever the bound value changes. Later
  calls to `modelSignal.set(newModel)` refresh both header metrics and cluster list with no manual update; passing
  `null` unbinds and restores manual property updates (`setStochasticComplexity`, etc.).

---

## 12. Files to Create (tentative)

```
binclass-components/src/main/java/org/binclass/components/
    vector/      → Vector.java + presentation records      # partition family (§3–§5)
    centroid/    → Centroid.java
    cluster/     → Cluster.java
    partition/   → Partition.java (+ presentation records such as PartitionModel, ClusterData)
    tree/        → Tree.java, TreeModel.java, TreeNodeData.java        (§6)
    graph/       → Graph.java, GraphModel.java, GraphPoint.java        (§7)
binclass-components/src/main/resources/META-INF/resources/frontend/src/
    vector.ts / centroid / cluster / partition TS renderers
    tree.ts      → Lit web component (SVG dendrogram renderer)         (§6.4)
    graph.ts     → Lit web component (SVG line-chart renderer)         (§7)
binclass-components/src/test/java/org/binclass/components/
    tree/TreeTest.java, tree/TreeIT.java                 # JUnit 6 + Playwright e2e
    graph/GraphTest.java, graph/GraphIT.java
    <partition-family equivalents>
    demo/        → test-scope demo views: PartitionView, TreeView, GraphView (§10.2)
```

> Dedicated packages per component family (`tree`, `graph` separate from the partition
> family), since the rendering model (SVG layout / line chart vs. cell grids) and data
> shape differ, even though the Java ↔ TS binding conventions are identical.

---

## 13. Open Questions & Consolidated Decisions

### 13.1 CustomComponents questions

See the questions collected from the user for full detail. Summary of themes:

1. ✅ **Web component tag names** — confirmed `binclass-cluster`.
2. ✅ **Module layout** — components in `binclass-components` with their own presentation-specific data model; no dependency on `binclass-algorithms`. Translation layer lives in `binclass-ui`.
3. ✅ **Java↔TS binding** — `setProperty(...)` for scalars and arrays (Jackson internally); DOM events observed Java-side; `@ClientCallable` optional; `@BrowserCallable` NOT used (Hilla-only).
4. ✅ **Grid sizing** — `N = clamp(ceil(sqrt(L)), 2, 12)`, remainder cells as gaps; outer UI defines space with a Lit `ResizeObserver`.
5. ✅ **Hover/centroid coupling** — Vector's component-specific data model carries rounded-centroid meta for red-highlight on hover.
6. ✅ **Tooltip content & distance metric** — name/id/distance (vector); distortion/weight/count (centroid).
7. ✅ **Lazy loading** — lazy population only, no virtual scrolling.
8. ✅ **Header metrics** — SC, cluster count, vector count (+ overall distortion if cheap).
9. ✅ **Label definition** — most frequent `getStrain()` in the cluster.
10. ⏳ **Still open** — missing-value rendering, Aura styling details, selection/interaction events, accessibility of many tooltips.

The four API questions asked during review are resolved and locked in §11:
- 11. ✅ **Data passing** — `setProperty(name, List/Map)` auto-serialized via Jackson; no manual JSON strings.
- 12. ✅ **Cluster collapse** — wrapper extends `@Tag("vaadin-detail")`; centroid + vectors are light-DOM children inside it.
- 13. ✅ **Lazy load trigger** — observe open via `@DomEvent`, push batches with `setProperty(...)`; `@ClientCallable` as fallback.
- 14. ✅ **Slots vs children** — named slots wired from Java with Vaadin `SlotUtils` (e.g. `SlotUtils.setSlot(child, "vectors")`); append to root; TS template declares `<slot name="...">`.

### 13.2 Tree component — still-open follow-ups (formerly `TreeComponent.PRD.md` §9)

1. **Tie-break stability** — when two strains are equally frequent in a subtree, the first occurrence wins (§6.3); how to keep "first" stable across runs is still undecided.
2. **Accessibility** — keyboard / screen-reader exposure of SVG `<title>` tooltips for many nodes (focus behaviour) is still undecided.

### 13.3 Graph component — resolved decisions (formerly `GraphComponent.PRD.md` §9)

All twelve review questions were answered; each decision is locked into the section it affects:

| # | Topic | Locked-in decision | Section |
|---|-------|--------------------|---------|
| G1 | Data model granularity | Explicit `GraphPoint(x = k, y = SC)` pairs; `k` integer, `SC` decimal; gaps for missing values fine | §7.3 |
| G2 | Minimum semantics | Global minimum only (`argmin_k SC(k)`); no elbow/knee detection | §7.6 |
| G3 | Axis bounds | Fully automatic from data; no Java override (cheap over < ~200 pairs) | §7.5 |
| G4 | Series count | One series at a time — range, automatic, or local search, one run | §7.1 |
| G5 | Titles & localization | Configurable axis labels via a small Java API; English only (defaults "Stochastic complexity" / "No. of classes") | §7.10 |
| G6 | Hover behaviour | Tracking crosshair following the cursor to the nearest point | §7.11 |
| G7 | x-axis interval | Interval keyed on max k: 2 (≤10), 5 (≤50), 10 (≤100), 20 (≤200) | §7.7 |
| G8 | Interaction events | None required; graph is read-only data, not a control input | §7.11 |
| G9 | Area fill / markers | No area fill, no per-point markers; marker only at the global minimum | §7.8 |
| G10 | Accessibility | Coarse: `role="figure"` announcing title, axes, cluster range, and global minimum | §7.11 |
| G11 | Height / aspect ratio | Size follows the container (typically 100 %); Vaadin width/height inherited in Java | §7.4 |
| G12 | Number formatting | SC y-axis labels rounded to 0 decimals; global-minimum value shown with 2 decimals. English only — no locale grouping/decimal separators needed | §7.9 |

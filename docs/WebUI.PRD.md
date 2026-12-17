# BinClass Web UI — Product Requirements Document (Plan)

**Status:** Plan for review · implement one display at a time
**Module area:** `binclass-ui` (depends on `binclass-algorithms` + `binclass-components`)
**Tech stack:** Java 25, Vaadin 25.4.x, Lit (TypeScript client-side), JUnit 6, Playwright / BrowserlessTests, JSoup, JSpecify, no Lombok, no Spring/CDI

> Companion to `CustomComponents.PRD.md`, `TreeComponent.PRD.md` and `GraphComponent.PRD.md`.
> This document plans the **Vaadin Flow Web UI** that exposes every `binclass-cli` command as an
> interactive *display* (route). It is written so each display can be implemented, tested and merged
> independently. The CLI stays the reference implementation for behaviour; the web layer depends on
> `binclass-algorithms` **directly** (it does **not** depend on `binclass-cli`) and only adds a thin
> translation + presentation layer on top of `binclass-components`.

---

## 0a. Implementation status (read first)

This document is both a **plan** and, where noted, a record of what is already built. The UI is **mixed**: nine
displays are fully built — GLA Search (§3), Local Search (§4), Cumulative (§5), Semi-Cumulative (§6), Fast Classify
(§7), Mixture (§9), Compare (§12), Dendrogram (§15) and Cut (§16) — each with a `FormLayout` parameter form, a
`ViewModel` bound to signals, translators and (where the algorithm runs in the background) `EventBus` wiring, plus the
shared `ReportComponent`, `DownloadAnchor` and help-dialog mechanisms. **Five displays still ship as skeletons** — Identify
(§8), Bootstrap (§10), Centroid Manager (§11), Function Plot (§13) and Data Generator (§14) are `@Route` views that extend
`VerticalLayout` and render an `H1` title plus a single placeholder `Span` body (`id="<route>-body"`); their chapters
describe the **full** implementation each will grow into. Keep the two states straight:

| Concern | Current skeleton state | Planned (per-display chapters) |
|---------|------------------------|--------------------------------|
| View base class | `VerticalLayout` for every view; only `MainLayout` extends `AppLayout` | unchanged |
| Title | `H1(fullTitle)` inside each view **and** navbar title from the view's `@Menu.title()` (see §2) | unchanged |
| Body placeholder | one `Span("… display goes here.")` with a stable id | real params form + results area |
| Parameters | none yet | `FormLayout` → config record (§3 … §16) |
| Results | none yet | `Graph` / `Partition` / `Tree` / `Centroid` components via translators (§1.3) |
| Concurrency | single-threaded executor per UI/session (§1.7 concept only) | full MVVM + `EventBus` flow (§1.2, §1.6) |

The skeleton exists so routing, the SideNav, and title lookup can be verified end-to-end; each chapter below is
self-contained work to flesh out one display. Ids used in the skeletons (`#gla-body`, etc.) are stable anchors for
Playwright/BrowserlessTests.

### Routes & titles (implemented)

All 15 routes live in `binclass-ui/src/main/java/org/binclass/ui/`. The navbar title comes from each view's
`@Menu.title()`; the body `H1` uses a fuller display name where they differ (see Cumulative, Semi-Cumulative,
Mixture, Bootstrap, Centroids, Compare, Tree, Cut).

| Route | `@Menu.title()` (navbar) | Body `H1` | Order | Icon |
|-------|--------------------------|-----------|:-----:|------|
| `""` | Demo | Demo View | 0 | `vaadin:code` |
| `gla` | GLA Search | GLA Search | 1 | `vaadin:search` |
| `local-search` | Local Search | Local Search | 2 | `vaadin:crosshair` |
| `cumulative` | Cumulative Class. | Cumulative Classification | 3 | `vaadin:cluster` |
| `sclassify` | Semi-Cumulative | Semi-Cumulative Classification | 4 | `vaadin:scale` |
| `fclassify` | Fast Classify | Fast Classify | 5 | `vaadin:bolt` |
| `identify` | Identify | Identify | 6 | `vaadin:eye` |
| `mixture` | Mixture (EM) | Mixture Classifier | 7 | `vaadin:flask` |
| `bootstrap` | Bootstrap | Bootstrap Analysis | 8 | `vaadin:calc` |
| `centroids` | Centroids | Centroid Manager | 9 | `vaadin:grid` |
| `compare` | Compare | Compare Partitions | 10 | `vaadin:table` |
| `function` | Function Plot | Function Plot | 11 | `vaadin:chart-line` |
| `generate` | Data Generator | Data Generator | 12 | `vaadin:code` |
| `tree` | Dendrogram | Dendrogram | 13 | `vaadin:file-tree` |
| `cut` | Cut / Interval | Cut / Interval Analysis | 14 | `vaadin:scissors` |

> **Note:** the tree route's menu title is **"Dendrogram"** (not "Tree / Dendrogram"); keep that spelling when
> referencing it in code, tests, and the SideNav list below.

---

## 0. How to read this document

Each display chapter follows the same template so they can be implemented one at a time:

1. **Purpose & CLI origin** — which command(s) it replaces or embeds.
2. **Algorithm entry point(s)** — the concrete `binclass-algorithms` class/method that does the work.
3. **Parameters → Vaadin control mapping** — every flag becomes a typed field; flags become toggles,
   enums become `Select`/`RadioButtonGroup`, numeric ranges become `IntegerField`/`NumberField`.
4. **EventBus events** — records to add in `binclass-algorithms/events` for decoupling the long-running
   search from the UI (see §1).
5. **UI skeleton** — an indented sketch of the Vaadin component tree with ids, so a display can be
   assembled bottom-up and commented on without guessing layout.
6. **Translation layer notes** — how algorithm models map to `binclass-components` presentation records.
7. **Testing notes** — JUnit 6 unit + Playwright/BrowserlessTest scope for that display.

### The skeleton technique

A *UI skeleton* is a plain-text tree of the Vaadin components that make up a view, with stable ids and
the container type on each line. It is deliberately framework-agnostic (no imports, no logic) so it can
be commented, refactored or handed to an implementer as a checklist. Example:

```
MainLayout (AppLayout, @Layout)
├─ addToNavbar: DrawerToggle + H1("BinClass")
└─ addToDrawer: Scroller(SideNav)
     └─ SideNavItem("GLA Search", "gla")  → RouteGlaView
        ...

RouteGlaView extends VerticalLayout (route "gla")
├─ FormLayout paramsForm          id="params"
│   ├─ Upload        uploader     id="uploader-gla"
│   ├─ Select<SearchType> searchMode    id="search-mode"
│   ├─ ZoomingRangeSlider kRange  id="k-range"      "k-range (-b/-s)" (§3.2)
│   └─ Button run                 id="run-gla"
├─ TabSheet                       id="gla-tabs"     (Search | SC Graph | Partition)
└─ ... tab panels ...
```

Implement a display by turning each skeleton line into real code, top-down. Ids are the anchors for
Playwright tests (`#run-gla`, `#params`), so keep them stable across iterations.

---

## 1. Architecture & shared infrastructure

### 1.1 Module dependency graph

```
binclass-algorithms   (pure Java, no Vaadin)  ← source of truth
        ▲                exposes EventBus + events package
        │
binclass-components   (Vaadin @Tag/@JsModule web components; NO dep on algorithms)
        ▲               Vector, Centroid, Cluster, Partition, Tree, Graph
        │
binclass-ui         depends on BOTH above (NOT binclass-cli); WAR; jetty-ee11; browserless-test-junit6
                  ├─ routing: MainLayout + one View per display
                  ├─ translation layer: algorithms model → components presentation records
                  └─ background tasks via CompletableFuture on virtual threads
```

`binclass-ui/pom.xml` already declares both dependencies (`binclass-components`, `binclass-algorithms`)
and test scope `browserless-test-junit6`. No pom change is required except adding new views.

> **No dependency on `binclass-cli`:** the UI consumes algorithms from `binclass-algorithms` directly and
> reuses its own eventbus/events for progress. `binclass-cli` stays a separate leaf module; the web layer
> never calls CLI command classes.

### 1.2 Decoupling: EventBus events

Long-running GLA searches (automatic / range / bootstrap) run on the search-execution pool and must not
block the UI thread. The existing singleton `EventBus.get()` posts `AbstractEvent`s that registered
listeners receive asynchronously (`EventBusImpl` uses its own fixed virtual-thread executor for event
dispatch — a pool **separate** from the search-execution pool, used only to fan events out to listeners and
never mixed into algorithm background execution).

**Convention (per Agents.md):** EventBus events are immutable **records**. Define them in
`binclass-algorithms/events/`. The marker interface is `AbstractEvent`; concrete events extend it.

Records to add (one per long-running display, or a small shared set):

```java
// binclass-algorithms/events — all @NullMarked records implementing AbstractEvent
record SearchStarted(String display, String filebase, int expectedK) {}
// Pure SC curve point per k; no partition payload (see SearchBestPartition below).
record SearchProgress(String display, int k, double sc, boolean finished) {}
// A new best partition was found mid-search so the Partition tab can refresh live. Carries the full
// snapshot — kept separate from SearchProgress so "SC curve" and "best partition" stay decoupled.
record SearchBestPartition(String display, PartitionResult result) {}
record SearchCompleted(String display, PartitionResult result) {}   // final best partition/centroids + scs[]
record SearchError(String display, String message) {}

// A minimal immutable payload the UI binds to; keep it small (k, sc, centroids-per-k optional).
record PartitionResult(int kmin, double scmin, int clusterCount, double[] scs, int[] ks) {}
```

> **Decision:** both automatic and range searches emit an SC point per `k` (SC curve tab updated after each
> k) **and** push a full `Partition`/`InfiniteCentroids` snapshot whenever a new best partition is detected,
> so the user can browse the improved partition live without waiting for the search to finish. Progress events
> therefore carry scalars only; the best-partition snapshot rides on its own `SearchBestPartition` event (not
> mixed into `SearchProgress`); completion carries the final best result.
> > **Algorithm-module change required:** this UI promise is not yet satisfiable by the current algorithms API.
> > `AutomaticSearch.Result` already exposes per-`k` data (`double[] scs`, `Map<Integer, InfiniteCentroids> bestPerK`),
> > so automatic search can drive both the SC curve and live snapshots. But `RangeSearch.Result(partition, centroids)`
> > carries **no** `scs[]` and no per-`k` record — it returns a single partition/centroids for the searched window. To
> > support the SC-curve tab and live best-partition snapshots on range-only runs, `RangeSearch` must be extended in
> > `binclass-algorithms` to emit per-k SC points (and best-partition snapshots) as it iterates its `[kstart, kstop]`
> > window — either by firing events directly or by returning richer data. This is an algorithm-module change the UI
> > depends on; see "Event wiring in the algorithms module" below.

**Flow for a display (MVVM):**
1. View creates its `*ViewModel` — which implements `EventBusListener` and hosts all signals — in its constructor; the VM
   registers itself with `EventBus.get()` once (in its own constructor / `@PostConstruct`). The View stays thin: it only binds
   components to the VM's signals and forwards user actions as commands.
2. User clicks *Run* → view calls `viewModel.run()`, which launches `CompletableFuture.supplyAsync(search, THREAD_FACTORY)`
   on a virtual-thread pool and flips the `running` signal. Work starts from the command call — **not** by posting a
   `SearchStarted` event.
3. The search posts events; the VM's listener picks each one up and acts on its type: for an SC point it appends to the graph
   model, for a new best partition it calls the display's translator to build a `PartitionModel`, then updates the bound
   `ValueSignal`. Because the View is bound reactively, updating the signal rebuilds the component automatically — no manual
   `setProperty`/`setValue` from the View. On completion the final result sets the same signals so graph/partition/tree rebuild.
4. View unregisters on detach (`beforeClientResolution` or a `@Before`).

#### Event wiring in the algorithms module

The UI only *consumes* events; the **algorithms module must produce them**, and today it ships neither concrete
event records nor any firing code — only the `AbstractEvent` marker interface exists in
`binclass-algorithms/events/`, while `EventBus.get()` / `post(...)` already work. The following additions are required:

- **Concrete event records.** Add the immutable records from §1.2 (`SearchStarted`, `SearchProgress`,
  `SearchBestPartition`, `SearchCompleted`, `SearchError`) to `binclass-algorithms/events/` as `@NullMarked` records
  implementing `AbstractEvent`. Keep them small and value-typed; `PartitionResult` is the shared payload for best-partition
  snapshots and completion.
- **Fire from each long-running search.** Each entry point that runs on the search-execution pool must connect to the
  singleton `EventBus.get()` and post events at the right points:
  - `AutomaticSearch` — after every `k` in the forward scan and ping-pong phase, post `SearchProgress(k, sc)`; whenever a
    new best SC/partition is recorded, post `SearchBestPartition(partition, centroids)`; on success post `SearchCompleted`;
    on failure post `SearchError`. Its `Result` already carries `scs[]` and `bestPerK`, so the curve + snapshots are derivable.
  - `RangeSearch` — extend it (see the §1.2 note above) to fire `SearchProgress` per `k` and `SearchBestPartition` snapshots
    as it iterates its `[kstart, kstop]` window; today it returns only `(partition, centroids)` with no per-k data.
  - Join-GLA / Split-GLA (Semi-Cumulative, Fast Classify) and Bootstrap — same pattern from their own entry points.
- **Non-blocking dispatch.** `EventBus.post(...)` fans events out on the EventBus's own fixed virtual-thread executor, a pool
  separate from the search-execution pool, so algorithms can call it directly without blocking or needing to marshal back to the
  Vaadin server thread. The UI-side listener (`eventFired`, per the `EventBus.EventBusListener` interface) then updates signals.
- **Testing.** JUnit 6 in `binclass-algorithms`: assert each search posts the expected sequence of events on a captured
  `EventBus`; BrowserlessTests post fabricated records to verify the view reacts (already sketched per display).

### 1.3 Translation layer pattern (per display)

Mirrors the existing convention in `binclass-components`: algorithms model → presentation records, done in
`binclass-ui`, never inside components. For every display define a small *translator* (static factory methods
or a record builder) that maps:

| Algorithms model | → | Components presentation record |
|------------------|--|--------------------------------|
| `Partition` + `InfiniteCentroids` | → | `PartitionModel` (+ `ClusterData`, `VectorData`, `CentroidData`) |
| `AutomaticSearch.Result` (best SC per k) | → | `GraphModel(List<GraphPoint>)` |
| `TreeNode` (dendrogram) | → | `TreeModel(List<TreeNodeData>)` |

Each display's model builds its **own view-specific** `PartitionModel` from the algorithm `Partition` — there is
no shared partition translator; a classifier display and the cumulative display shape `ClusterData`/`VectorData`
differently to match what their tab shows. The existing `Partition` web component is agnostic enough to render both
a regular search result and a dynamic (cumulative) partition, so no new `DynamicPartitionModel`/component is needed
(see the Cumulative chapter).

Components consume only their own presentation records. This keeps `binclass-components` free of an
algorithms dependency (decision #2 in `CustomComponents.PRD`).

### 1.4 File input / data loading

Every display starts from a *filebase* (`.hdr` + `.dat`, or existing `.partition`/`.centroids`). Reuse
`DataLoader.loadVectors(filebase)` and the format readers/writers already in `binclass-algorithms/io`.
For the UI, provide an **upload area** (`vaadin-upload`) that buffers the uploaded files into an **in-memory**
byte buffer keyed by a generated filebase string (the Electron desktop shell has no multi-user memory pressure,
so we keep vectors in memory rather than writing temp files to disk), then calls `DataLoader`. Downloads reuse the
same in-memory buffer.

Because the UI and the Vaadin session are **one-to-one**, scoped data lives in that single session: store it in a
session attribute or attach it with `ComponentUtil.setData(...)` so it is tied to the component/UI lifecycle (and can
be read back with `ComponentUtil.getData`). A small `DataStore` helper maps filebase → loaded `VectorSet`; multiple
displays on the same UI share one load through it.

### 1.5 Shared parameter controls

Every display that takes an algorithm **config record** builds it directly from its form inputs — `GLAConfig`
for GLA-style searches, `CumulativeConfig` for cumulative classification, etc. The same "form → config record"
pattern is used on every such view; a small immutable *form-value* record per display holds the raw field values
and a static translator maps it to the algorithm's config record (DRY, per Agents.md).

GLA-style searches share ~20 flags. Build **reusable sub-components** (plain Vaadin views / `Component`
wrappers) to avoid repetition:

- `GlaParametersForm` — wraps the common numeric/enum/toggle fields and exposes a method returning a
  `GLAConfig`-shaped value or individual getters. Reused by GLA Search and Semi-Cumulative; Local Search, Fast
  Classify, Mixture and Bootstrap (§10) ship dedicated form-value records (`LocalSearchParametersForm`,
  `FastClassifyParametersForm`, `MixtureParametersForm`, `BootstrapParametersForm`) that reuse the shared
  presentation enums instead.
- `ZoomingRangeSlider` (`org.binclass.components.slider`) — a **drop-in replacement** for Vaadin's
  `IntegerRangeSlider` (same `CustomField<IntegerRangeSliderValue>` contract, so views swap type names only)
  with three icon-only tertiary buttons: *zoom out* (EXPAND, id `k-range-zoom-out`), *zoom in* (COMPRESS,
  id `k-range-zoom-in`) and *reset window* (HOME, id `k-range-reset`), each with a tooltip + aria-label. The
  window math lives in the pure helper `SearchRangeWindow`: `defaultUpper(datasetMax)` returns roughly one
  twentieth of the absolute maximum (floor 16, ceiling 2000 — a 4000-pattern dataset opens at k≤200), and
  zoom steps double/halve the span (minimum span 10). `bindMax(Signal<Integer>)` treats the signal as the
  absolute axis bound (the loaded dataset's distinct-vector count, mirroring `IntegerRangeSlider.bindMax`) and
  resets the visible window whenever it changes. Used as the "k-range (-b/-s)" control by GLA Search (§3) and
  Local Search (§4), each paired with view-model-side clamping of `kStart`/`kStop` into the default window on
  data load.
- Enum mapping helpers for `distanceType`, `centroidType`, `heuristic`, `searchType`.

### 1.6 View pattern: MVVM + background work

Prefer Vaadin's **Model-View-ViewModel** pattern for the displays (see
[How to structure complex Vaadin views with the MVVM pattern](https://vaadin.com/docs/latest/building-apps/views/mvvm).
Each display view owns a small, UI-free `*ViewModel` class:

| Role | In BinClass | Notes |
|------|-------------|-------|
| **Model** | `binclass-algorithms` classes (`AutomaticSearch`, `CumulativeClassifier`, …) + `binclass-components` presentation records. Knows nothing about the view. | |
| **ViewModel** | one `*ViewModel` per display (e.g. `GlaViewModel`) | Implements `EventBusListener` and hosts all state as `ValueSignal`s; exposes commands (`run()`, `setKStart(...)`), derives rules (`canRun()`). Picks up each EventBus event, populates a presentation model via the translator (e.g. builds `PartitionModel` from the algorithm `Partition`), then updates its bound signal so the View reacts automatically. No Vaadin components inside → unit-testable in plain JUnit 6. |
| **View** | the `@Route` `VerticalLayout` (e.g. `RouteGlaView`) | Creates the ViewModel, binds UI components to its signals via `bindValue(...)` / `bindEnabled(...)`, forwards user actions as commands. Reactive: it does not populate models or handle events itself — updating a signal in the VM rebuilds the bound component automatically. |

Why MVVM here: a display has state shared across parts (params form → graph → partition tab), rules over
combined state (e.g. *Run* enabled only when data is loaded and k-start ≤ k-stop), background work that
updates the UI without clicks, and behaviour worth unit-testing — all four MVVM triggers from the docs.

**Background work:** each display keeps a `Future<?>` in UI/session scope and submits its search to a **single-threaded
executor** (`Executors.newSingleThreadExecutor(Thread.ofVirtual().factory())`) that lives either in the Vaadin UI or in the
session. Because it is single-threaded, searches on one UI are naturally serialized — GLA Search and Local Search cannot
overlap; this is what takes care of concurrency management. The `run()` command disables its own button with
`button.setDisableOnClick(true)`, submits to the executor, and flips a `running` signal; on completion (or cancellation)
the button is re-enabled and the bound signals update. Work starts from calling the ViewModel's `run()` command — **not** by
first posting a `SearchStarted` event (that record remains available but is optional). Progress is pushed back through EventBus
`SearchProgress` events, which are dispatched on the EventBus's own separate dispatch pool and consumed on the Vaadin server
thread; completion flows through `.thenApply(...)` / `.thenAccept(...)` or a `SearchCompleted` event.

```java
// GlaViewModel — UI-free, unit-testable; hosts signals AND implements EventBusListener
class GlaViewModel implements EventBusListener {
    private final ValueSignal<LoadedData> data;          // loaded vectors + centroids
    private final ValueSignal<Boolean> running;
    private final ValueSignal<PartitionModel> partitionModel;  // bound to the Partition tab component
    private final ValueSignal<List<GraphPoint>> graphPoints;   // bound to the SC Graph component
    private CompletableFuture<GlaOutcome> future;        // cancelled in view.onDetach()

    Signal<Boolean> canRun() { return data.map(d -> d.vectorSet() != null && !running.peek()); }
    void run(Button runButton) {
        runButton.setDisableOnClick(true);               // re-enabled on completion/cancellation
        running.update(true);
        future = CompletableFuture.supplyAsync(() -> new AutomaticSearch(data.peek().vectorSet(), config()).run(),
                                               SINGLE_THREADED_EXECUTOR);
        future.thenAccept(out -> { data.update(d -> d.withOutcome(out)); running.update(false); });
    }

    // EventBusListener: react to each event by populating a presentation model, then update its signal.
    @Override public void eventFired(AbstractEvent event) {
        if (event instanceof SearchCompleted(var display, var completed)) {
            partitionModel.update(m -> buildPartitionModel(completed.partition(), completed.centroids()));
        } else if (event instanceof SearchProgress(var k, var sc, _ finished)) {
            graphPoints.update(list -> appendPoint(list, new GraphPoint(k, sc)));
        }
    }

    // translator: algorithm Partition/InfiniteCentroids → view-specific PartitionModel
    private PartitionModel buildPartitionModel(Partition p, InfiniteCentroids c) { ... }
}
```

The View binds once (`partitionView.bindSignal(viewModel.partitionModel())`, `graphSC.bindSignal(viewModel.graphPoints())`,
`runButton.bindEnabled(viewModel.canRun())`) and forwards user actions as commands — it does not populate models or handle
events itself. When the VM's listener updates a signal, the bound component rebuilds automatically (reactive). The view
cancels its `future` in `onDetach(...)` and re-enables its Run button, ensuring no stray background task outlives the UI.

### 1.7 Concurrency: one single-threaded executor per UI/session

The algorithms have **not** been tested to run in parallel (a GLA trial resampling its own `VectorSet` can race
with another search on the same instance), so the UI must guarantee that a given *user* runs at most one long-running
search at a time — e.g. GLA Search and Local Search must not overlap.

- **One single-threaded executor per UI/session.** Each display submits its `CompletableFuture` to a single-threaded
  executor (`Executors.newSingleThreadExecutor(Thread.ofVirtual().factory())`) that lives either in the Vaadin UI or in the
  session scope (one-to-one with the session). Being single-threaded, searches on one UI are serialized automatically — this
  is what takes care of concurrency management. The executor is shut down on detach.
- **Per-button disable.** Each `run()` disables its own button via `button.setDisableOnClick(true)` and re-enables it when its
  task completes or is cancelled, so the user sees exactly which search is running. Other displays' buttons stay enabled; their
  searches simply queue behind the running one on the shared single-threaded executor.
- **Cancel on detach.** Each view holds its `Future<?>` and cancels it in `onDetach(...)`, ensuring no stray background task
  outlives the UI.

This keeps the "one search at a time" rule even if two displays are opened, without needing a separate gate helper.

---

## 2. MainLayout (AppLayout + SideNav)

Root layout rendered around every view via the Vaadin `@Layout` annotation on a single `MainLayout`. It is the only
view that extends `AppLayout`; each display is a plain `VerticalLayout`, so titles live in the shared navbar rather than
in each view.

**Skeleton:**

```
MainLayout extends AppLayout   (@Layout, route "")  implements AfterNavigationObserver
├─ addToNavbar: DrawerToggle(), H1("BinClass")          id="app-title"
└─ addToDrawer: Scroller(SideNav)                        id="sidenav"
     └─ SideNav (id="sidenav")
        ├─ SideNavItem("GLA Search",      "gla")         → RouteGlaView
        ├─ SideNavItem("Local Search",    "local-search")→ RouteLocalSearchView
        ├─ SideNavItem("Cumulative Class.", "cumulative")→ RouteCumulativeView
        ├─ SideNavItem("Semi-Cumulative", "sclassify")   → RouteSemiCumulativeView
        ├─ SideNavItem("Fast Classify",   "fclassify")   → RouteFastClassifyView
        ├─ SideNavItem("Identify",        "identify")    → RouteIdentifyView
        ├─ SideNavItem("Mixture (EM)",    "mixture")     → RouteMixtureView
        ├─ SideNavItem("Bootstrap",       "bootstrap")   → RouteBootstrapView
        ├─ SideNavItem("Centroids",       "centroids")   → RouteCentroidView
        ├─ SideNavItem("Compare",         "compare")     → RouteCompareView
        ├─ SideNavItem("Function Plot",   "function")    → RouteFunctionView
        ├─ SideNavItem("Data Generator",  "generate")    → RouteGenerateView
        ├─ SideNavItem("Dendrogram",      "tree")        → RouteTreeView
        └─ SideNavItem("Cut / Interval",  "cut")         → RouteCutView
```

**How the title updates (implemented).** `MainLayout` implements `AfterNavigationObserver`; on every navigation it calls
`getCurrentPageTitle()`, which reads the active view's own `@Menu.title()` via reflection:

```java
@Override public void afterNavigation(AfterNavigationEvent event) {
    title.setText(getCurrentPageTitle());
}
private String getCurrentPageTitle() {
    Component content = getContent();                 // current view in the content area
    if (content == null) return title.getText();      // fallback to "BinClass"
    Menu menu = content.getClass().getAnnotation(Menu.class);
    return menu == null ? title.getText() : menu.title();
}
```

This is a **reflection lookup on the active view class**, not a route-path loop: each display contributes its own label by
carrying an `@Menu` annotation, so adding a display is one new `@Route`/`@Menu` class with no change to `MainLayout`. The
fallback (`"BinClass"`) covers any view without a `@Menu` annotation.

**How the SideNav is built (implemented).** `buildSideNav()` iterates `MenuConfiguration.getMenuEntries()`, which already
returns every `@Route`/`@Menu` pair ordered by `order`. Each entry becomes a `SideNavItem(entry.title(), entry.path(), prefix)`;
the icon prefix is resolved from `entry.icon()` via `VaadinIcon.valueOf(name.toUpperCase(Locale.ROOT)).create()` after stripping a
leading `vaadin:` prefix, and entries without an icon (or with an unresolvable name) are added with no prefix component. The
current-route highlight in the drawer follows routing automatically once each view is registered.

**Notes:**
- `SideNav` + `SideNavItem` are Vaadin 25.4 components; each maps to a `@Route` view. The string arg is the route value.
- `DrawerToggle` auto-appears on narrow viewports (responsive drawer).
- Report generation is **not** a top-level SideNav item — it is embedded as the `ReportComponent` in classifier displays' Report tabs (§17) because its output depends on whichever partition is currently displayed.

---

## 3. Display A — GLA Search (`ClassifyCommand`)

> **Status:** implemented — `RouteGlaView` renders a labelled parameter form with enum selects, tooltips,
> a *Run* button that hides the form and reveals a results tab sheet (Search / SC Graph / Partition /
> Report / Dendrogram / Summary), plus a run-summary tab echoing the resolved configuration. The translator and EventBus wiring
> described below are complete.

The flagship display. Mirrors `ClassifyCommand.execute()`: range search **and** automatic search,
controlled by the same switches. Produces a best partition + centroids and per-`k` SC values.

### 3.1 Algorithm entry points
- Automatic: `new AutomaticSearch(vectorSet, config).run()` → `Result(partition, centroids, scmin, kmin, lastk, double[] scs, Map<Integer,InfiniteCentroids> bestPerK)`. The `scs[]` array holds the per-`k` SC values (the automatic curve); `bestPerK` maps each `k` to its centroids.
- Range (fixed k): `new RangeSearch(vectorSet, config).run(kstart, kstop)` → `Result(partition, centroids, Map<Integer,InfiniteCentroids> bestPerK)`. Note: range search's `Result` carries **no** `scs[]` array — it returns a single partition/centroids for the searched `k`, so the SC graph tab is populated from automatic search (or by re-running at successive fixed `k`s if a curve is desired). `bestPerK` maps each evaluated `k` to its best centroids and feeds the centroid-log download (§3.4). Confirm whether range-only runs need a "new best" hook to emit live snapshots.
- Search type selection (`determineSearchType`): `-n` → NAUTO; `-L` → LCENT (load centroids); `-b/-s` present → NAUTO; else AUTO.

### 3.2 Parameters → Vaadin control mapping

| Flag | Type | Control | Notes / default |
|------|------|---------|-----------------|
| filebase | String | `TextField` + upload | required |
| search mode | enum | `Select<SearchType>` id=`search-mode` ("Automatic" / "Range search") | explicit strategy selector — the search type is **chosen, not inferred** from which flags happen to be set; toggles which range controls are visible |
| `-b` kstart + `-s` kstop | int pair | `ZoomingRangeSlider` labelled "k-range (-b/-s)" id=`k-range` | single compact two-thumb control replacing the separate kstart/kstop fields, visible **only in Range-search mode**. The track spans `[1, distinct-vector count]`; the *visible window* defaults to a heuristic fraction of it (§1.5 `SearchRangeWindow`: ≈maxK/20, floor 16, ceiling 2000) and is widened/narrowed/restored with the built-in zoom buttons. kStart defaults to 1; an unset kStop means auto (scan to the window edge) |
| `-S` kstopwhen | int | `IntegerField` | max clusters to search |
| `-W` kcStopWhen | int | `IntegerField` | steps without SC improvement, default 5 |
| `-E` epsilon | double | `NumberField` 0<ε<0.5 | bare → decreasing-epsilon mode (checkbox toggle) |
| `-r` heuristic | enum | `Select` (1 GLA,2 SR,3 SA…) | default 1 |
| `-eX` alternateMode | int 1–4 | `RadioButtonGroup` / `Select` | worst-match/empty-cell-fix combos |
| `-m` analyseMissing | bool | `Checkbox` | |
| `-c` centroidType | enum | `Select` (1 CLASSIC …) | |
| `-l` logCentroids | bool | `Checkbox` | |
| `-J` jeffreysPrior | bool | `Checkbox` | |
| `-w` classWeights | bool | `Checkbox` | |
| `-t` trashcan | bool | `Checkbox` | |
| `-B` requireBetter/firstD | bool+double | `Checkbox` + `NumberField` | |
| `-C` bestCodeLength | bool | `Checkbox` | |
| `-R` roundedCentroids | bool | `Checkbox` | |
| `-f` distanceType | enum | `Select` (1 HAM … 8 SA) | default 5 (L1/CL hybrid) |
| `-n` maxIter | int | `IntegerField` | → NAUTO when set |
| `-j` heuristicCount | int | `IntegerField` | +1 internally |
| `-F` safetyLimit / `-a` iterBase | int | `IntegerField` | safety default 500 |
| `-L` centroidFile | String | `TextField` | LCENT search type |
| `-P` partitionFile | String | `TextField` | output path (optional in UI) |

The form-value record maps onto the confirmed `GLAConfig` fields: `epsilon`, `pnnThreshold`, `heuristic`, `alternateMode`, `centroidType`, `maxIter`, `safetyLimit`, `iterBase`, `kstopwhen`, `kcStopWhen`, `weights`, `rounded`, `jeffreysPrior`, `trashcan`, `analyseMissing`, `logCentroids`, plus the first-distance init (`firstD`) and any remaining fields. Verify the full field list against `GLAConfig` when building the translator.

### 3.2.1 Presentation enums (friendly labels)

The three enum selects expose human-readable names instead of bare numeric codes, so users see e.g.
"L2 (Euclidean)" rather than `3`. Each presentation enum carries its flag `code()` and a display `label()`,
and maps back to the code via `fromCode(int)` (falling back to the default for unknown values):

| Enum | Codes shown in the select | Maps to `GLAConfig` field |
|------|---------------------------|---------------------------|
| `DistanceType` | 1 Hamming, 2 L1 (Manhattan), 3 L2 (Euclidean), 4 Shannon Codelength, 5 L1 + Codelength, 6 L2 + Codelength, 7 Codelength + SR, 8 Codelength + SA | `distanceType` | 
| `CentroidType` | 1 Classic, 2 Random Seed, 3 Semi-Random, 4 Random, 5 PNN | `centroidType` |
| `Heuristic` | 1 Split-Join 1, 2 Replace-Worst, 3 Replace-Smallest, 4 Random-Swap, 5 Split-Join 2, 6 Random-Swap 2, 7 Cycler (all operators), 8 Adaptive | `heuristic` |

The enum codes follow the C parser (`original/parser.c`). The view builds a `GlaParametersForm` from the
selected enums by calling `.code()`, so the config translation layer stays untouched.

### 3.2.2 Form UX (labels, tooltips, upload)

- **Labels:** every control carries a `setLabel(...)` matching its flag (`kstart (-b)`, `epsilon (-E)`, etc.).
- **Tooltips:** each field exposes a `setTooltipText(...)` explaining the flag and default behaviour.
- **Filebase:** the standalone *Filebase* `TextField` is removed; data is supplied purely through the
  single Vaadin `Upload` (`id="uploader-gla"`) which reads `.hdr`/`.dat` content into memory via a
  `MemoryBuffer` (no temp files). The upload fires on finish and feeds `UploadedDataLoader.load(header, lines)`.
- **Defaults:** the form seeds sensible values from `GlaParametersForm.defaults()` (`kstart=1`, `kstop=0`,
  `epsilon = GLAConfig.DEFAULT.epsilon()`, etc.) so controls are populated immediately on load.
- **Run enabling:** the *Run* button is enabled by default and bound to `viewModel.canRun()` (data loaded
  and not already running). The view calls `viewModel.setForm(buildForm())` before `run(...)` so the VM has
  a form to build its config from — this fixes the early-return bug where an unbound form left *Run* inert.
  - **Upload enables Run:** uploading a header/data pair (`/test.header` + `/test.data`) through the real
    `Upload` parses the vectors (100 in the test fixture) and sets the status text to "Loaded…"; only then does
    *Run* become usable, and clicking it flips `running()` to `true` synchronously.
  - **Run disabled before upload:** with no data loaded and the upload set not yet validated, *Run* stays
    disabled even though the form itself is valid — a user cannot start a search with nothing to classify.
  - **Search mode + zooming k-range (replaces the old `-b`/`-s` fields and their `kstop`/`kstopwhen`
    mutual exclusion):** the *search mode* select (`id="search-mode"`, entries "Automatic" / "Range search")
    chooses between the two-phase SC minimizer bounded by `kstopwhen`/`kcStopWhen` and a range scan; only
    Range-search mode shows the "k-range (-b/-s)" slider, so the two bound families can no longer clash and
    form validity no longer needs a combination check. (The slider control writes `kStart` before `kStop`, so
    the signal-driven repaint effect keeps an explicit echo guard plus a `lo ≤ hi` normalization to survive
    transient inversions.)
  - **Zoomable k-range window:** when data is loaded, the view model clamps `kStart`/`kStop` into the slider's
    heuristic default window (`SearchRangeWindow.defaultUpper`: ≈maxK/20 of the distinct-vector count, floor
    16, ceiling 2000 — e.g. a 4000-pattern dataset opens at k≤200) and `bindMax` resets the window whenever the
    bound maximum changes. The icon-only zoom buttons (`k-range-zoom-out` EXPAND / `k-range-zoom-in` COMPRESS /
    `k-range-reset` HOME) widen, narrow or restore that window; the selection stays clamped inside it.
  - **`epsilon` range with decreasing-epsilon mode:** an `epsilon` outside `(0, 0.5)` invalidates the form and
    disables *Run*. Toggling *decreasing epsilon* treats `epsilon` as a bare value, so the same out-of-range number
    becomes valid again; returning to normal mode with an in-range `epsilon` keeps it enabled.
- **Summary tab:** clicking *Run* also renders a *Summary* tab that echoes the resolved configuration
  (search type, every flag, effective maxIter) and offers a *New search* button to return to the form.

### 3.3 EventBus events
Per-`k` `SearchProgress("gla", k, sc, false)` updates the SC curve tab after each `k`; whenever a new best partition is
detected a `SearchBestPartition("gla", PartitionResult(...))` snapshot is pushed so the Partition tab refreshes live (not only
on completion). Work is started by calling the ViewModel's `run()` command (which submits to the single-threaded executor); the
optional `SearchStarted` event may be posted but is not required to trigger work. Progress events are consumed by the view's
listener and pushed to the graph model; best-partition snapshots build a `PartitionModel`; completion sets the bound result signal
so the graph/partition rebuild automatically.

### 3.4 UI skeleton

```
RouteGlaView extends VerticalLayout   (@Route("gla"))
├─ FormLayout paramsForm               id="gla-params"
│   ├─ vaadin-upload  uploader         id="uploader-gla"      (reads .hdr/.dat into memory)
│   ├─ Select<SearchType> searchMode   id="search-mode"        "Automatic" | "Range search"; toggles range controls
│   ├─ ZoomingRangeSlider kRange       id="k-range"            "k-range (-b/-s)"; Range-search mode only, colspan 10 (full width)
│   ├─ IntegerField     kStopWhen      id="kstop-when"        label + tooltip
│   ├─ IntegerField     kcStopWhen     id="kc-stop-when"      label + tooltip
│   ├─ NumberField      epsilon        id="epsilon"           label + tooltip
│   ├─ Checkbox         decreasingEps  id="decreasing-eps"    label + tooltip
│   ├─ Select<DistanceType> distanceType id="distance-type"   friendly labels, tooltip
│   ├─ Select<CentroidType> centroidType id="centroid-type"   friendly labels, tooltip
│   ├─ Select<Heuristic> heuristic      id="heuristic"        friendly labels, tooltip
│   ├─ IntegerField     maxIter         id="maxiter"          label + tooltip
│   └─ Button           run            id="run-gla"
├─ TabSheet                   glaTabs      id="gla-tabs"     (Search | SC Graph | Partition | Dendrogram | Summary)
│   ├─ "Search"  → Card searchCard          id="search-panel"
│   │   ├─ ProgressBar          progress      id="gla-progress"        (determinate in both search modes; §3.4)
│   │   └─ Div          statusText           id="gla-status"
│   ├─ "SC Graph" → graphSC (binclass-graph)  id="sc-graph"
│   ├─ "Partition" → partitionView (binclass-partition)  id="partition-view"
│   ├─ "Dendrogram" → Scroller dendrogramScroller  id="gla-dendrogram-scroller"
│   │   ├─ Button generateTree        id="generate-tree-gla"     (enabled when search complete)
│   │   └─ Tree dendrogram            id="dendrogram-gla"        (bound to treeModel signal)
│   └─ "Summary" → summaryContent             echoes resolved GLAConfig + New search button
```

**Flow (MVVM):** `#run-gla` click → view calls `viewModel.setForm(buildForm())` then `viewModel.run(runButton)`. The VM builds
`GLAConfig` from its form-value record (enum `.code()` values map to `GLAConfig`) and submits the search to the single-threaded
executor, disabling the button with `setDisableOnClick(true)`. Clicking *Run* also renders the *Summary* tab and hides the form,
revealing the results tab sheet. Per-`k` progress events are collected into the graph model (`scs[]` → `GraphPoint(k, sc)`), so
the SC graph tab updates after each k.
- **Progress bar (both modes determinate).** Range search reports the fraction of the selected `kstart..kstop`
  width. Automatic search — whose true endpoint is only discovered while running — uses the shared
  `AutomaticSearchProgressTracker` (`org.binclass.ui.classify`, reused by Local Search §4): the initial assumed endpoint is the
  engine's `kstopwhen` step margin (the number of consecutive non-improving k values that end the scan); every new best
  partition snapshot extends it to `bestK + kstopwhen`, capped at the dataset's distinct-vector count; per-`k`
  events move the bar monotonically (the engine's ping-pong phase revisits lower k without rewinding).
  Natural completion snaps the bar to 100%; a cancelled search freezes it at its last fraction. Whenever a new best partition is detected the view builds its own view-specific
`PartitionModel` from the algorithm `Partition` and calls `partitionView.setData(PartitionModel)`, which rebuilds automatically.
The SC Graph tab shows the automatic-search curve with its global minimum (reuse `Graph`); the Partition tab renders the best
partition via `Partition` (clusters → `ClusterData`, lazy vectors). On completion/cancellation the button is re-enabled and the
future is cancelled in `onDetach(...)`. The *New search* button on the summary tab restores the form, hides the tabs, and clears the Graph/Partition result models so a later run starts from empty state instead of appending to the previous curve.
- **Dendrogram tab.** A *Generate dendrogram* button (`id="generate-tree-gla"`) sits above the Tree component; it is disabled until the search completes (bound to the result signal / not running). Clicking it posts `TreeBuilder.makeTreePnn(partition, centroids, jeffreysPrior)` (or `makeTreePnn2` for Hellinger) to a background task; on completion the flattened `TreeModel` updates the bound signal and the Tree component (`id="dendrogram-gla"`) re-renders. Building is done lazily because it is slower than rendering the Partition component, so the partition shows immediately while the dendrogram is generated only when asked. jeffreysPrior comes from the search config; an optional Hellinger toggle mirrors §15.2.
- **Range mode still runs:** selecting *Range search* and dragging the k-range slider to any window (including one whose start
is above 1) must let *Run* start the range search — the slider selection never disables Run. The same `beforeLeave` guard that
postpones navigation while a search is in flight (see §3.2.2) also applies here, so the user can leave only after confirming.
- **Downloads (§18.5).** On the Search tab, expose three `DownloadAnchor` controls next to the progress indicator:
  partition → `.partition` via `PartitionWriter.toBytes(partition)`, best centroids → `.centroids` via
  `CentroidWriter.toBytes(centroids)`, and a **centroid log** → `.centroids.log` via
  `CentroidWriter.toBytesBestPerK(bestPerK)` containing one centroid record per searched `k` (the same
  `saveBestPerK` format `binclass function` consumes to reproduce the SC-vs-k curve). Build content in memory
  (no temp files); the controls appear once a result exists — the centroid log additionally requires the search
  to have captured a non-empty `bestPerK` (tracked by the view model's `centroidLogAvailable` signal so the
  controls refresh deterministically after the search future completes).

### 3.5 Translation layer
- `scs[]` + `ks[]` from `AutomaticSearch.Result` → `GraphModel(List<GraphPoint(k, sc))`; drop non-finite points.
- best `Partition`/`InfiniteCentroids` → view-specific `PartitionModel` (+ per-cluster `ClusterData`, rounded centroid for hover).
  The GLA display shapes clusters/vectors to match its partition tab; the cumulative display shapes them differently.

### 3.5.1 Dendrogram tab (on-demand)
- Reuses `TreeBuilder.makeTreePnn(partition, centroids, jeffreysPrior)` / `makeTreePnn2(...)` (Hellinger vs class-nearness) and the §15 translation that flattens a `TreeNode` into an indexed `TreeModel` (leaf names = most-common strain, joint sizes summed). The GLA display passes its best `Partition` + `InfiniteCentroids` straight from the search result — no save/reload.
- The *Generate dendrogram* button is enabled only when a search has completed (`canGenerateTree()`), so it is inert during and immediately after a run until the result signal is set; it can be re-clicked to rebuild if the config (e.g. Hellinger) changes.
- Generation runs on the single-threaded executor like the search; completion sets the `treeModel` signal bound to the Tree component, which re-renders automatically. A running indicator accompanies generation so the user knows the tree is being built.

### 3.6 Testing
- **Unit:** build `GLAConfig` from a form-value record; verify flag→config mapping (esp. search-type selection, alternate-mode int code, decreasing-epsilon detection). Also unit-test the translation layer: verify `PartitionModel` is populated correctly from the algorithm objects (`Partition`/`InfiniteCentroids`) — cluster names, per-cluster `ClusterData`, and lazy `VectorData`.
- **BrowserlessTests:** drive the params form and assert the emitted `GLAConfig` is correct; fabricate a `SearchCompleted` event and assert `#sc-graph` accumulates points and the partition tab receives a model. (Graph / Partition rendering itself already covered in `binclass-components`.)
- **Dendrogram tab:** assert the *Generate dendrogram* button is disabled before a search completes and enabled once `SearchCompleted` fires; fabricate a completed result and assert clicking it builds a `TreeModel` that populates `#dendrogram-gla`. (Tree web component SVG rendering already covered in `binclass-components`.)

---

### 3.7 Test coverage

The use cases below are exercised by tests that currently exist. Each maps to a concrete behaviour in §3; keep these green when refactoring.

**Flag → config translation — `GlaParametersFormTest` (`binclass-ui`).**
- `defaultsMatchGlaConfigDefaults`: form defaults seed from `GlaParametersForm.defaults()` (`kstart=1`, `kstop=0`, `epsilon = GLAConfig.DEFAULT.epsilon()`, `distanceType = DEFAULT`, `searchMode = SearchType.AUTO`).
- `searchTypeReflectsExplicitlySelectedMode`: the mode is **no longer inferred** from which flags happen to be set — kstart/kstop/maxIter values that would all have suggested a range search under the old inference rule still resolve to whatever the *search mode* select holds (`AUTO`).
- `rangeSearchWhenRangeModeSelected`: selecting *Range search* on the form → `determineSearchType()` returns `NAUTO`.
- `toConfigCarriesScalarValuesThrough`: every scalar field (`epsilon`, `heuristic`, `alternateMode`, `centroidType`, `distanceType`, `maxIter`, …) and the decreasing-epsilon flag round-trip through `toConfig()`.
- `toConfigSetsVectorCount`: `n` is stored as the vector count on the resolved config.
- `toConfigValidatesEpsilon`: an `epsilon` outside `(0, 0.5)` throws from `toConfig()` (bare mode).
- `decreasingEpsilonSkipsValidation`: with decreasing-epsilon on, a bare out-of-range `epsilon` passes validation unchanged.

**Signal state + search-type resolution + event updates — `GlaViewModelTest` (`binclass-ui`).**
- `initialSignalsHaveExpectedValues`: `running=false`, empty status text, `canRun=false`, non-null graph points / partition model signals.
- `setDataPopulatesDataSignalAndStatus`: uploading data sets the vector set and a `"Loaded …"` status text.
- `canRunTrueAfterDataLoaded` / `canRunFalseWhenUploadInvalid` / `canRunFalseWhileRunning`: `canRun()` requires loaded data **and** a validated upload **and** not running.
- `eventFiredProgressAppendsGraphPoint`: a `SearchProgress("gla", k, sc, false)` appends one `GraphPoint(k, sc)` to the SC model.
- `eventFiredProgressDropsNonFiniteSc`: non-finite (`NaN`) SC values are dropped from the graph.
- `eventFiredBestPartitionUpdatesModel`: a `SearchBestPartition` snapshot rebuilds the partition model (cluster count preserved).
- `eventFiredCompletedUpdatesGraphAndPartition`: a `SearchCompleted` snapshot sets the stochastic complexity on the partition model and finalises the graph.
- `setFormStoresAndReturnsForm`: `setForm`/`getForm` round-trip the form record.
- `runWithoutDataIsNoOp`: running with no data is a no-op (button stays inert).
- `rangeSearchResultBuildsPartitionModel` / `automaticSearchResultBuildsPartitionModel`: both engine entry points produce a non-null partition via the VM's static run helpers.
- `partitionModelStartsNonEmpty`: the model signal starts non-null/empty so the Partition component's initial effect does not NPE.
- `automaticSearchInstallsDeterminateProgressTracker` / `automaticSearchProgressIsMonotonicAndExtendsOnNewBest`: an automatic run installs the `AutomaticSearchProgressTracker` (§3.4); its fraction starts from the kstopwhen step-margin guess, grows the assumed endpoint to `bestK + kstopwhen` (capped at the distinct-vector count) on each new best, and never rewinds when ping-pong rescans lower k values.
- `cancelledSearchFreezesTheProgressBar` / `completedSearchSnapsProgressToFull`: natural completion snaps the bar to 100%; a cancelled search freezes it below full. Range search needs no tracker (`rangeSearchSetsDeterminateProgress`).

**Algorithm → presentation mapping — `GlaViewTranslatorTest` (`binclass-ui`).**
- `toPartitionModelBuildsOneClusterPerCluster`: one `ClusterData` per partition cluster; vector count and stochastic complexity carried through.
- `toPartitionModelUsesMostFrequentStrainAsName` / `toPartitionModelFallsBackToIndexWhenNoStrain`: cluster name is the most-frequent strain, falling back to the 1-based index when no strain is set.
- `toPartitionModelRoundsCentroidForHover`: per-cluster rounded centroid for hover (bit rounding of probabilities).
- `toPartitionModelHandlesMissingCentroids`: translation tolerates a null centroid array.
- `toGraphModelMapsIndexToXWhenKsAbsent` / `toGraphModelDropsNonFinitePoints` / `toGraphModelUsesKsWhenProvided`: the SC curve maps index→x when no explicit `ks[]` is given, drops non-finite points, and uses explicit `ks[]` x-values when provided.

**Real component driving — `RouteGlaViewBrowserlessTest` (`binclass-ui`).**
- `uploadEnablesRunAndClickStartsSearch`: uploading `/test.header` + `/test.data` parses 100 vectors, sets the status text to `"Loaded…"`, enables Run, and clicking it flips `running()` to `true` synchronously while hiding the form.
- `runDisabledBeforeUpload`: with no data loaded / upload unvalidated, Run stays disabled even though the form is valid.
- `modeSelectTogglesRangeControlsVisibility`: switching the *search mode* select to *Range search* shows the k-range slider (+ its zoom buttons) and hides the `-S`/`-W` fields; automatic does the opposite. (Replaces the old `kstop`/`kstopwhen` mutual-exclusion test.)
- `dataLoadAppliesHeuristicDefaultWindowAndZoomWidens`: loading data clamps kStart/kStop into the heuristic default window (§1.5 — ≈maxK/20 of the distinct-vector count, not the full axis), and clicking *zoom out* (`#k-range-zoom-out`) widens the visible window towards the dataset's full bound while `#k-range-reset` restores the default.
- `epsilonOutOfRangeDisablesRunButDecreasingReenables`: out-of-range epsilon disables Run; toggling decreasing-epsilon re-enables it; returning to normal mode with an in-range value keeps it enabled.
- `sliderSelectedRangeStillRunsSearch`: selecting *Range search* and moving the k-range slider still enables and starts the range search.
- `generateDendrogramButtonDisabledUntilCompleteEnabledOnCompletion`: the *Generate dendrogram* button is disabled before completion and enabled once a result exists; clicking it builds a tree model that populates the Tree component.
- `confirmDialogAppearsWhenNavigatingAwayWhileRunning` / `confirmResumesNavigationAndCancelsSearch` / `cancelKeepsSearchRunningAndStaysInView`: the `beforeLeave` guard opens a confirm dialog when navigating away mid-search; *confirm* cancels and proceeds, *cancel* keeps running and stays on the view.

**End-to-end rendering — `GlaViewIT` (`binclass-ui`, Playwright).**
- `glaViewRendersParamsFormAndTabs`: every control renders (range fields, strategy selects incl. `#empty-cell-fix`, Run button, tabs) plus the embedded Report tab (`#report-component-gla`) and each result tab's component once its header is selected.
- `glaViewRendersDefaultParameters`: the default form seeds range/epsilon values; uploading the bundled pair enables Run.
- `glaViewGraphAccumulatesPointsOnCompletion` (marked `@Ignore flaky`): progress events draw a polyline on the SC graph.
- `glaViewPartitionTabReceivesModelOnCompletion`: a fabricated `SearchCompleted` populates the partition tab.
- `glaViewDendrogramTabDisabledUntilCompletion`: the Dendrogram tab's *Generate dendrogram* button is disabled until completion and enabled once a result exists; clicking it builds a tree model that populates the Tree component.

### 3.8 Embedded Report tab (§17)

The GLA display embeds one `ReportComponent` instance (`id="report-component-gla"`) in its own *Report* tab — report output depends on whichever partition is currently displayed, so it recomputes centroids from the bound partition and regenerates on flag change. This is the only classifier display with a dedicated Report component wired today; §4 … §7 embed their own instances once built.

---

## 4. Display B — Local Search (`ClassifyCommand` `-r7`/`-r8`)

> **Status:** built — `RouteLocalSearchView` renders an upload-driven parameter form with a *Run* button that hides the form and
> reveals a results tab sheet (Search | SC Graph | Partition | Dendrogram | Summary | Report) including partition/centroids
> downloads; `LocalSearchViewModel`, `LocalSearchViewTranslator`, the styled `OperatorLog` component and the EventBus wiring
> described below are complete.

A focused view on heuristic local search (cycler `-r7`, adaptive `-r8`) which route through
`LocalSearch.localSearch()` instead of a single GLA variant. Shares the GLA parameter form; narrows scope to
heuristic-related flags and shows per-operator progress.

### 4.1 Algorithm entry point
- `GLAConfig` with `heuristic ∈ {1..8}` (all eight: SPLITJOIN1 … RANDOMSWAP2, plus Cycler/Adaptive) plus `lsCycler`/`lsAdaptive`. Reuse the GLA engine via `RangeSearch`/`AutomaticSearch` with those flags set. The select shows **all 8** codes — code 1 (SPLITJOIN1) is a valid single-operator local-search choice, not excluded.
- The two meta-heuristics are **booleans** on `GLAConfig`, not extra heuristic codes: `-r7` sets `heuristic=7, lsCycler=true` and `-r8` sets `heuristic=8, lsAdaptive=true`. Both keep a base operator (SPLITJOIN1) but call `LocalSearch.localSearch(partition, centroids, count, l, n, jeffreysPrior, random)` after each GLA step instead of a single-shot `GLAEngine.gla*` variant.
- **Activation gate:** local search only refines when the cluster count exceeds three (`k > 3`), matching the CLI's `-j` behaviour — for small fixed-k ranges it still runs but with few operator applications. The driver applies a rotating sequence of operators (`SPLITJOIN1, REPLACEWORST, REPLACESMALLEST, RANDOMSWAP, RANDOMSWAP2, SPLITJOIN2`), tracks per-operator successes with adaptive weights (ALFA/BETA cooling), keeps the best partition found, and performs a final refinement pass.
- `count` = operator applications (`heuristicCount - 1`); `-j` adds one internally. The driver logs each iteration's applied operator and resulting SC; on an improvement it publishes a per-operator success event (see §4.3) so the *Search* tab can surface which operator improved SC.
- **New event type — `OperatorSuccess`.** EventBus already exposes per-k `SearchProgress(k, sc)`; local search additionally posts an `OperatorSuccess("localsearch", k, heuristicCode, scDelta)` whenever a single operator application lowers SC. The view renders them through the styled `OperatorLog` component (`id="local-operator-log"`, see §4.3) placed below the running status text. The component owns no state beyond a bound model signal; it draws three sections from an `OperatorLogModel`: a fixed **legend** (one stacked row per operator with its friendly label and a colored square whose hover title carries a longer description), one **per-`k` row** holding a colored success square for every operator that lowered SC at that cluster count, and a set of proportional **statistic bars** — one horizontally stacked bar per operator, length proportional to how many times it improved SC. The `scDelta` field carries the reduction in SC (`sc - scn`, computed before `sc` is reassigned, so it is never zero for a real improvement). It does **not** feed the SC graph — that stays driven by per-k `SearchProgress`.
- The two meta-heuristics are **booleans** on `GLAConfig`, not extra heuristic codes: `-r7` sets `heuristic=7, lsCycler=true` and `-r8` sets `heuristic=8, lsAdaptive=true`. Both keep a base operator (SPLITJOIN1) but call `LocalSearch.localSearch(partition, centroids, count, l, n, jeffreysPrior, random)` after each GLA step instead of a single-shot `GLAEngine.gla*` variant.
- **Activation gate:** local search only refines when the cluster count exceeds three (`k > 3`), matching the CLI's `-j` behaviour — for small fixed-k ranges it still runs but with few operator applications. The driver applies a rotating sequence of operators (`SPLITJOIN1, REPLACEWORST, REPLACESMALLEST, RANDOMSWAP, RANDOMSWAP2, SPLITJOIN2`), tracks per-operator successes with adaptive weights (ALFA/BETA cooling), keeps the best partition found, and performs a final refinement pass.
- `count` = operator applications (`heuristicCount - 1`); `-j` adds one internally. The driver logs each iteration's applied operator and resulting SC, so the *Search* tab can surface per-operator progress.

### 4.2 Parameters → control
Reuse `GlaParametersForm`; add a `Select<Heuristic>` for heuristic (codes **1–8**, i.e. 2–6 plus "Cycler"/"Adaptive") and an `IntegerField` for `heuristicCount`. Local Search keeps the same explicit *search mode* select (`id="search-mode"`) and zoomable k-range `ZoomingRangeSlider` (`id="k-range"`, "k-range (-b/-s)") as GLA (§3.2/§3.4): *Range search* reveals the slider (its window defaults to the §1.5 heuristic and carries the same zoom buttons), automatic hides it; there is no `kstop`/`kstopwhen` mutual-exclusion branch because the two bound families never coexist. Its view model applies the identical default-window clamp (`SearchRangeWindow`) to `kStart`/`kStop` when data loads. The shared form carries the same edge cases as §3.2.2: uploading a header/data pair enables *Run* only after the vectors parse (status text loads), *Run* stays disabled before any data is loaded, and `epsilon` outside `(0, 0.5)` disables *Run* but re-enables via the decreasing-epsilon toggle and an in-range value. Because the strategy is chosen on the mode select, both fixed-k and automatic runs start from the same button.

> **Reuse the existing `Heuristic` presentation enum** (`binclass-ui/src/main/java/org/binclass/ui/classify/Heuristic.java`) rather than building a separate one — it already carries codes 1–8 with labels (Split-Join 1 … Random-Swap 2, Cycler, Adaptive), `.code()`, and `fromCode(int)`. The view builds the config by calling `.code()`, so §3's translation layer stays untouched. This means local search reuses the exact same enum select as GLA Search; it simply always resolves to a heuristic (never a search-type).

### 4.3 UI skeleton

```
RouteLocalSearchView extends VerticalLayout   (@Route("local-search"))
├─ FormLayout paramsForm            id="local-params"
│   ├─ (filebase + uploader)         id="filebase"
│   ├─ Select<Heuristic> heuristic   id="heuristic"          all 8 codes, cycler, adaptive
│   ├─ IntegerField heuristicCount   id="heuristic-count"    (-j; +1 internally)
│   ├─ NumberField  epsilon          id="epsilon"
│   ├─ Checkbox     jeffreysPrior    id="jeffreys-prior"
│   └─ Button       run              id="run-local"
├─ TabSheet             localTabs        id="local-tabs"      (Search | SC Graph | Partition | Dendrogram | Summary | Report)
│   ├─ "Search"  → Card searchCard          id="local-search-panel"
│   │   ├─ ProgressBar          progress         id="local-progress"     (determinate in both search modes; §3.4)
│   │   ├─ Div          statusText           id="local-status"    (running strategy/progress text)
│   │   └─ OperatorLog      operatorLog        id="local-operator-log"  (legend + per-k rows + stat bars, bound to viewModel.operatorLogModel())
│   ├─ "SC Graph" → graphSC                        id="sc-graph"
│   ├─ "Partition" → partitionView              id="partition-view"
│   │   └─ download controls (§18.5)             id="local-downloads"  (partition + centroids + centroid log)
│   ├─ "Dendrogram" → Scroller dendrogramScroller  id="local-dendrogram-scroller"
│   │   ├─ Button generateTree        id="generate-tree-local"     (enabled when search complete)
│   │   └─ Tree dendrogram            id="dendrogram-local"        (bound to treeModel signal)
│   ├─ "Summary" → summaryContent             echoes resolved GLAConfig + New search button
│   └─ "Report"  → ReportComponent            id="report-component-localsearch"
```

**Flow (MVVM):** mirrors §3.4 — `#run-local` click → view calls `viewModel.setForm(buildForm())` then `viewModel.run(runButton)`. The VM builds `GLAConfig` from the form record with the chosen heuristic code and `lsCycler`/`lsAdaptive` set, submits to the single-threaded executor, disables the button with `setDisableOnClick(true)`, and hides the form revealing the results tab sheet. Per-`k` `SearchProgress("localsearch", k, sc, false)` updates the SC curve; best-partition snapshots (`SearchBestPartition`) refresh the Partition tab live; completion sets the bound result signal so graph/partition rebuild automatically. The *Search* tab's status text echoes the chosen strategy (e.g. *"Cycling all strategies for Local Search"* / *"Adaptive …"*), while per-operator progress flows through the operator-log model signal bound to the `OperatorLog` component: each `OperatorSuccess` event updates that signal and the component re-renders its legend, per-`k` rows and statistic bars. On completion/cancellation the button is re-enabled and the future cancelled in `onDetach(...)`.
- **Per-operator improvement statistics.** While a search runs, every `OperatorSuccess` event also increments a per-operator counter (keyed by the operator name). When the search completes — on the `SearchCompleted` event that follows the best-partition snapshot — the view model publishes an updated `OperatorLogModel` through its bound signal: the component renders one proportional statistic bar per operator, ordered by count descending (`"<operator>: N improvement(s)"`). The stats bars are omitted entirely when no operator lowered SC. They sit below the legend and per-`k` rows and do not affect the SC graph or Partition tab.
- **Dendrogram tab.** A *Generate dendrogram* button (`id="generate-tree-local"`) sits above the Tree component; it is disabled until the search completes (bound to the result signal / not running). Clicking it posts `TreeBuilder.makeTreePnn(partition, centroids, jeffreysPrior)` (or `makeTreePnn2` for Hellinger) to a background task; on completion the flattened `TreeModel` updates the bound signal and the Tree component (`id="dendrogram-local"`) re-renders. Building is done lazily because it is slower than rendering the Partition component, so the partition shows immediately while the dendrogram is generated only when asked. jeffreysPrior comes from the search config; an optional Hellinger toggle mirrors §15.2.

**SC graph (fixed-k):** reuse §3.5 logic — for an automatic run populate the curve from `AutomaticSearch.Result.scs[]`; for a pure range search there is no `scs[]`, so either re-run at successive fixed `k`s to build a curve or show the single best point and disable the graph until data arrives (same approach GLA uses).

**Report tab:** embed one `ReportComponent` instance (`id="report-component-localsearch"`) bound to the currently displayed partition, mirroring §3.8 — it recomputes centroids from that partition and regenerates on flag change.

**Summary tab:** own Summary tab echoing the resolved `GLAConfig` (search type, every flag, effective maxIter, chosen heuristic + cycler/adaptive) with a *New search* button that restores the form and hides the tabs — same contract as §3.4.

**Downloads (§18.5):** beside the Partition tab, expose three download controls — partition → `.partition` via `PartitionWriter.writePartition(partition, name)`, centroids → `.centroids` via `CentroidWriter.save(centroids, name)`, and a centroid log → `.centroids.log` via `CentroidWriter.toBytesBestPerK(bestPerK)` holding one centroid record per searched `k` (the `saveBestPerK` format) so the log can be replayed by the Function Plot view (§13). Build content in memory (no temp files), disable while a search is running (bind to the same `running` signal), re-enable once a result exists.

### 4.5 Dendrogram tab (on-demand)
- Reuses `TreeBuilder.makeTreePnn(partition, centroids, jeffreysPrior)` / `makeTreePnn2(...)` and the §15 translation that flattens a `TreeNode` into an indexed `TreeModel` (leaf names = most-common strain, joint sizes summed). Local Search passes its best `Partition` + `InfiniteCentroids` straight from the search result — no save/reload.
- The *Generate dendrogram* button is enabled only when a search has completed (`canGenerateTree()`), so it is inert during and immediately after a run until the result signal is set; it can be re-clicked to rebuild if the config (e.g. Hellinger) changes.
- Generation runs on the single-threaded executor like the search; completion sets the `treeModel` signal bound to the Tree component, which re-renders automatically. A running indicator accompanies generation so the user knows the tree is being built.

### 4.6 Testing
- **Unit:** heuristic→config mapping; cycler/adaptive flags propagate (`lsCycler`/`lsAdaptive` set when code is 7/8, single operator otherwise). Also unit-test the translation layer exactly as §3.6: `PartitionModel` populated from the algorithm `Partition`/`InfiniteCentroids` (cluster names via most-frequent strain → index fallback, per-cluster `ClusterData`, rounded centroid for hover) and the SC curve graph model (`scs[]` → `GraphPoint(k, sc)`, dropping non-finite points).
- **BrowserlessTests:** drive the params form and assert the emitted `GLAConfig` carries all 8 heuristic codes plus `lsCycler`/`lsAdaptive`; verify *Run* disables while a search is in flight and re-enables on completion; fabricate an `OperatorSuccess` event and assert `#local-status` appends a line; fabricate a `SearchCompleted` event and assert `#sc-graph` accumulates points, the partition tab receives a model, downloads enable, and the Summary tab renders. (SC graph / partition rendering already covered in `binclass-components`.)
- **Playwright:** run a local search, assert status text mentions the chosen strategy (cycler/adaptive) plus per-operator success lines, the graph renders, and each download control produces its file; the Dendrogram tab's *Generate dendrogram* button is disabled until completion then enabled, and clicking it builds a tree that populates the Tree component.
- **Dendrogram tab:** assert the *Generate dendrogram* button is disabled before a search completes and enabled once `SearchCompleted` fires; fabricate a completed result and assert clicking it builds a `TreeModel` that populates `#dendrogram-local`. (Tree web component SVG rendering already covered in `binclass-components`.)

### 4.7 Test coverage (reference from §3 + engine)

The Local Search view should follow the **same test structure as §3.7** — BrowserlessTests driving the real Vaadin components are the primary pattern, with algorithm-level engine tests kept only as a reference for driver behaviour. The Mockito `mockStatic` approach used in `ClassifyCommandTest` (CLI dispatch) is *not* the right fit here; the view asserts config emission and Run behaviour through its own BrowserlessTests instead.

**Flag → config translation — `LocalSearchParametersFormTest` (`binclass-ui`).**
- heuristic→config mapping with cycler/adaptive propagation: code 7 sets `lsCycler=true`, code 8 sets `lsAdaptive=true`, codes 1–6 keep a single operator; all eight codes round-trip through `toConfig()`.
- Reuses the shared form's validation edge cases from §3.2.2 (upload enables Run, epsilon range with decreasing-epsilon) and drives the shared *search mode* select like GLA's `modeSelectTogglesRangeControlsVisibility`: *Range search* reveals the zoomable k-range slider and automatic hides it (there is **no** `kstop`/`kstopwhen` mutual-exclusion branch in local search — the two bound families never coexist).

**Signal state + event updates — `LocalSearchViewModelTest` (`binclass-ui`).**
- Mirrors `GlaViewModelTest`: `canRun()` after upload, progress → graph points (dropping non-finite), best-partition/completed snapshots → partition model, and the same determinate automatic-search tracker behaviour (`automaticSearchInstallsDeterminateProgressTracker`, monotonic extension on new bests, freeze-on-cancel / snap-on-completion).
- New: listens for the `OperatorSuccess` event and publishes an updated `OperatorLogModel` through its bound signal, which drives the `OperatorLog` component (`#local-operator-log`) — legend, per-`k` rows and proportional statistic bars; also tallies per-operator improvement counts and, on `SearchCompleted`, sets the stats bars ordered by count descending (`<operator>: N improvement(s)`); clears both the model and the counters when a new search starts; exposes `canDownload()` bound to the `running`/result signals for §4.3 downloads.

**Algorithm → presentation mapping — reuse `GlaViewTranslatorTest` patterns.**
- The translation layer is shared with GLA, so assert `PartitionModel` populated from `Partition`/`InfiniteCentroids` (cluster names via most-frequent strain → index fallback, per-cluster `ClusterData`, rounded centroid for hover) and the SC curve graph model (`scs[]` → `GraphPoint(k, sc)`, dropping non-finite points).

**Real component driving — `RouteLocalSearchViewBrowserlessTest` (`binclass-ui`).**
- Mirrors `RouteGlaViewBrowserlessTest`: uploading `/test.header` + `/test.data` parses vectors and enables Run; clicking *Run* flips `running()` to `true` synchronously while hiding the form; *Run* stays disabled before upload; the all-8-code heuristic select emits the right config (cycler/adaptive); a fabricated `OperatorSuccess` event updates the operator-log signal so `#local-operator-log` re-renders its per-`k` rows; a fabricated `SearchCompleted` event makes `#sc-graph` accumulate points, gives the partition tab a model, enables downloads, and renders the Summary tab; a *Generate dendrogram* button is disabled until completion then enabled, and clicking it builds a tree model that populates `#dendrogram-local`.

**End-to-end rendering — `LocalSearchViewIT` (`binclass-ui`, Playwright).**
- Mirrors `GlaViewIT`: every control renders (heuristic select showing all 8 codes, heuristic-count, epsilon, jeffreysPrior) plus each result tab incl. Report, Summary and Dendrogram; a real run shows the chosen strategy text in the status element, updates the operator-log signal so `#local-operator-log` renders legend + per-`k` rows + statistic bars, draws the SC graph, enables the Dendrogram tab's *Generate dendrogram* button after completion (clicking it builds the tree), and each download control produces its file.

**Engine reference (algorithm-level, not view tests).**
- `AutomaticSearchTest` (`binclass-algorithms`): `configWithHeuristic(...)` helper + `testHeuristic7RunsLocalSearch` / `testHeuristic8RunsLocalSearch` verify the driver runs after GLA for every k > 3 and that every input vector is covered — the behaviour §4's view drives.
- `LocalSearchTest` (`binclass-algorithms`): operators/helpers, `successIndex`, and the driver itself — the per-operator success tracking that `OperatorSuccess` events are derived from.

**UI module (to be added alongside §3's four files).** Add a dedicated `LocalSearchViewModel` (not a reuse of `GlaViewModel`) mirroring `GlaViewModelTest`'s signal/event patterns for local search: `canRun()` after upload, progress → graph points (dropping non-finite), best-partition/completed snapshots → partition model, indeterminate vs determinate progress bars. The VM listens for the new `OperatorSuccess` event and publishes an updated `OperatorLogModel` through its bound signal that drives the `OperatorLog` component (`#local-operator-log`); it also exposes `canDownload()` bound to the `running`/result signals for §4.3 downloads. Add a dedicated `RouteLocalSearchViewBrowserlessTest` mirroring `RouteGlaViewBrowserlessTest` (upload enables Run, Run disabled before upload, all-8-code strategy select emits the right config).

---

## 5. Display C — Cumulative Classification (`CumulativeCommand`)

> **Status:** built — `RouteCumulativeView` renders an upload-driven parameter form, a determinate progress bar and new-cluster
> log area, and a results tab sheet (Search | Partition | Report | Dendrogram | Summary) with partition download;
> `CumulativeViewModel` (EventBus wiring), `CumulativeViewTranslator` and the shared `ReportComponent` are complete.
> Resolved decisions: events posted at 10% intervals (ProgressBar advances in 10% steps); log appends one line per new cluster with bold
> SC when the SC-optimising variant is used; single `-I`/`-O` input; no SC Graph tab; DownloadAnchor for partition only; shared Partition +
> ReportComponent. The `#cumulative-log` Div renders one line per new-cluster event via `ListSignal<String>` + `Div.bindChildren`, with the
> SC portion wrapped in a bold span; the child factory reads the value with `.peek()` (not `.get()`) so Vaadin's usage tracker does not flag
> it, and tests verify each event appends exactly one DOM child to the container.

Processes vectors one at a time; each may create a new class or join an existing one, using Bayesian
predictive identification with SC as criterion. Output is a `DynamicPartition` (grows over time).

### 5.1 Algorithm entry point
- `CumulativeClassifier.doCumulativeClassification(VectorSet, CumulativeConfig)` → `DynamicPartition`. The first vector always seeds class 1; each subsequent vector either joins an existing class or extends the partition by one (so the final cluster count is between 1 and `n`).
- **No centroids object.** Unlike GLA/Local Search there is no `InfiniteCentroids` — a cumulative centroid for cluster `i` is derived from its frequency table (`dynPart.getFreqs(i)`) divided by the cluster size. The translator builds per-cluster centroid probabilities directly from these frequencies, so `PartitionModel` carries real (non-empty) centroids without a separate centroid pass.
- **Final SC.** The dynamic partition exposes no single "whole-partition SC" method (only per-vector `calculateStochasticComplexityX(new)`), so the header metric shown on the Partition tab is computed from the static view via `DistanceCalculator.stochasticComplexity(dynPart.convert(), k, l)` with `k = dynPart.size()` and `l = dynPart.getVectorLength()`. (Cumulative's own incremental SC helpers exist but are per-vector, not a final score.)
- **Null return.** The method can return `null` (the CLI checks for it), so the VM maps a non-null result to `SearchCompleted` and an exception/empty set to `SearchError`.
- **Delta 3-state** (mirrors `CumulativeCommand`): `-D value` → `fixedDelta=true, delta=value`; `-d value` with no `-D` → `fixedDelta=false, delta=value`; neither flag → `delta=1, fixedDelta=false`. When both are present the lowercase `-d` wins for a non-fixed delta. Note the Java classifier currently applies `config.delta()` directly and does **not** apply C's non-fixed decrement `delta_value(k) = real_delta_value - k`, so that behaviour is out of scope unless explicitly added.
- **`-I` vs `-O`.** The CLI parses both `cumulativeInputOrder (-I)` and `cumulativeInOrder (-O)`; only `inOrder` maps to a `CumulativeConfig` field. Treat `-I` as an alias that also forces in-order processing (documented below) rather than a separate signal.

### 5.2 Parameters → control (from `CumulativeConfig`)

| Flag | Type | Control | Default |
|------|------|---------|---------|
| delta `-D`/`-d` | int | `IntegerField` | 1 |
| fixedDelta | bool | derived from `-D` presence | — |
| cumulativeAnalysis `-N` | bool | `Checkbox` | false |
| cumulativeSamples `-s` | int | `IntegerField` | 0 (unbounded) |
| bayesianPredictive (`!-S`) | bool | `Checkbox` (default on, toggle off) | true |
| testFeatureSignificance `-F` | bool | `Checkbox` | false |
| cumSaveByPf (`!-c`) | bool | `Checkbox` (default on) | true |
| cumNoNewClasses `-n` | bool | `Checkbox` | false |
| cumulativeInOrder `-O` | bool | `Checkbox` | false |
| epsilon `-E` | double | `NumberField` | EPSILON (0.001) |

> **No decreasing-epsilon mode.** Unlike GLA/Local Search, `CumulativeConfig` has no `decreasingEpsilon` field, so the epsilon field here is a plain bare value validated in `(0, 0.5)` — there is no checkbox toggle and no out-of-range re-enable path.

The raw values are held by a dedicated immutable form record (mirroring `GlaParametersForm` / `LocalSearchParametersForm`):

```
record CumulativeParametersForm(
    String filebase,
    int delta, boolean fixedDelta,
    boolean cumulativeAnalysis, int cumulativeSamples,
    boolean bayesianPredictive, boolean testFeatureSignificance,
    boolean cumSaveByPf, boolean cumNoNewClasses, boolean inOrder,
    double epsilon) {
    CumulativeConfig toConfig(int vectorCount);   // n unused by the algorithm
    boolean isValid();                            // delta >= 0 && epsilon in (0,0.5)
}
```

`toConfig()` maps straight onto the `CumulativeConfig` positional constructor; `fixedDelta` is set only when `-D` was provided (so `-d` and "no flag" both yield `fixedDelta=false`). `isValid()` gates *Run* on `delta >= 0` and epsilon in `(0, 0.5)`.

### 5.2.1 Translation layer (`CumulativeViewTranslator`)
- `DynamicPartition` → view-specific `PartitionModel`: one `ClusterData` per cluster (k = `dynPart.size()`), centroid probabilities from `getFreqs(i) / getClusterSize(i)` (no `InfiniteCentroids` needed), most-frequent-strain name with 1-based index fallback, lazy `VectorData` from each cluster's `VectorSet`, and the final SC computed via `DistanceCalculator.stochasticComplexity(convert(), k, l)` as the header metric.
- No graph model is required — cumulative is inherently single-k and the SC Graph tab is intentionally omitted (see §5 answer 6). The translator is its own class — no shared partition translator (§1.3) because cumulative shapes centroids from frequencies rather than a centroid array.

### 5.3 EventBus events
Cumulative classification runs fast, so an event is posted at **10% progress intervals** rather than after every vector; the
ProgressBar updates in matching **10% steps** (determinate). The ViewModel posts `SearchCompleted("cumulative", PartitionResult)`
(and `SearchError`) on completion/failure. Work is started by the ViewModel's `run()` command (a `CompletableFuture` on the
single-threaded executor); the optional `SearchStarted` event may be posted but is not required. The existing agnostic `Partition`
web component renders the final dynamic partition directly — no new `DynamicPartitionModel`/component is needed.

> **Event model.** GLA and Local Search post their events from the *algorithms* module (`AutomaticSearch`, `RangeSearch`,
> `LocalSearch`) and the VM only listens; cumulative follows the same pattern so it stays consistent. Add lightweight event posting
> to `doCumulativeClassification`:
> - **Progress** — post a progress event at 10% intervals (after roughly every 10% of vectors processed) carrying the number of
>   vectors processed so far; the VM sets the ProgressBar determinately to that percentage, rounding to the nearest 10%. The bar is
>   not indeterminate and does not move per vector — it advances in discrete 10% steps.
> - **New cluster** — post an event each time a vector *extends* the partition (creates a new class). The VM appends one line to the
>   log for each such event; joins are not logged.

**Log content.** The C command emits a per-vector decision trace (`"i: strain classname (d=…, pf=…, sc=…)"`) when logging is on.
Cumulative logs only **new-cluster decisions** — one line per new class, carrying the cluster index and (optionally) the vector's
assigned distance/probability. The classification has two variants: one that does not optimise SC and one that uses SC as its decision
mechanism. When the **SC-optimising variant** is used, the log line prints the resulting stochastic complexity in **bold**; the
non-optimising variant logs without it. Log lines are sanitized with JSoup content mode (Agents.md) since they may carry
strain/class-name text from the data.

### 5.4 UI skeleton

```
RouteCumulativeView extends VerticalLayout   (@Route("cumulative"))
├─ FormLayout paramsForm            id="cumulative-params"
│   ├─ (filebase + uploader)         id="filebase"          (.hdr/.dat into memory)
│   ├─ IntegerField     delta        id="delta"             min=1
│   ├─ Checkbox         fixedDelta   id="fixed-delta"
│   ├─ Checkbox         cumulativeAnalysis id="cum-analysis"
│   ├─ IntegerField     cumSamples   id="cum-samples"
│   ├─ Checkbox         bayesian     id="bayesian-predictive"
│   ├─ Checkbox         featureSig   id="feature-significance"
│   ├─ Checkbox         saveByPf     id="save-by-pf"
│   ├─ Checkbox         noNewClasses id="no-new-classes"
│   ├─ Checkbox         inOrder      id="in-order"
│   ├─ NumberField      epsilon      id="epsilon"           (0, 0.5)
│   └─ Button           run          id="run-cumulative"
├─ TabSheet             cumTabs        id="cumulative-tabs"  (Partition | Report | Summary)
│   ├─ "Partition" → partitionView              id="partition-view"    (final DynamicPartition)
│   │   └─ download controls (§18.5)             id="cum-downloads"     (.partition via DynamicPartitionWriter)
│   ├─ "Report"  → ReportComponent            id="report-component-cumulative"
│   └─ "Summary" → summaryContent             echoes resolved CumulativeConfig + New search button
├─ ProgressIndicator progress         id="cumulative-progress"   (determinate, advances in 10% steps)
└─ Div          logText               id="cumulative-log"     (JSoup-sanitized; one line per new cluster, bold SC when optimising variant)
```

**Flow (MVVM):** mirrors §3.4 — `#run-cumulative` click → view calls `viewModel.setForm(buildForm())` then
`viewModel.run(runButton)`. The VM builds a `CumulativeConfig` from the form record, submits to the single-threaded
executor, disables the button with `setDisableOnClick(true)`, and hides the form revealing the results tab sheet. On
completion/cancellation the button is re-enabled and the future cancelled in `onDetach(...)`.
- **Progress.** Determinate bar that advances in **10% steps**: each progress event (posted at ~10% intervals, see §5.3) sets the
  ProgressBar to the corresponding percentage of input vectors processed. The bar is not indeterminate — it moves in discrete 10%
  increments as classification proceeds.
- **Final SC metric.** The dynamic partition exposes no whole-partition SC method, so the header metric shown on the Partition tab is
  computed from the static view via `DistanceCalculator.stochasticComplexity(dynPart.convert(), k, l)` with `k = dynPart.size()` and
  `l = dynPart.getVectorLength()`, using **uniform prior** by default. This applies to both classification variants; when the variant
  that uses SC as its decision mechanism is selected this final SC is the meaningful optimum, while the non-optimising variant's value
  is reported for reference. If a jeffreysPrior toggle is added later it can be threaded through; the config's `bayesianPredictive`
  field governs class selection, not SC scoring.
- **Log area.** The `#cumulative-log` Div appends one line each time cumulative classification creates a **new cluster** (a vector that
  extends the partition); joins are not logged. Each line carries the new cluster index and, when the SC-optimising variant is used,
  the resulting stochastic complexity printed in **bold**. Log lines are sanitized with JSoup content mode (Agents.md) since they may
  carry strain/class-name text from the data. If no new cluster beyond the first is created, the log stays empty.
- **Partition tab.** The agnostic `Partition` component renders the final dynamic partition directly via its own translator; no new
  `DynamicPartitionModel`/component is needed. A *Download* control (see §5.4.1) sits beside it, disabled while running and enabled on result.
- **Report tab.** Embed one `ReportComponent` (`id="report-component-cumulative"`) bound to the displayed partition via the shared
  `ReportTab.bind(reportComponent, viewModel.partitionModel())`, mirroring §3.8/§17 — it recomputes centroids from the dynamic
  partition's frequencies and regenerates on flag change.
- **Downloads method (recommendation).** Reuse the in-memory byte-producer pattern (§18.5 DownloadAnchor). Extend
  `DynamicPartitionWriter` with a `toBytes(DynamicPartition)` variant so the download control streams content without a temp file,
  matching GLA/Local Search; disable while running, enable on result.
- **Summary tab.** Own Summary tab echoing the resolved config (delta/fixedDelta, every flag, epsilon) with a *New search* button that
  restores the form and hides the tabs — same contract as §3.4.

#### 5.4.1 Downloads (§18.5)
Beside the Partition tab, expose one `DownloadAnchor` (see §18.5): dynamic partition → `.partition`. Build content in memory (no temp
files) via a `toBytes(DynamicPartition)` variant of `DynamicPartitionWriter`; disable while a search is running (bind to the same
`running` signal), enable once a result exists. Unlike GLA/Local Search there is no separate centroids download — cumulative centroids
are derived from frequencies on demand and are not valid as a standalone file.

### 5.6 Testing
- **Unit — `CumulativeParametersFormTest` (`binclass-ui`).**
  - defaults seed from `CumulativeConfig.defaults()` (bayesianPredictive=true, cumSaveByPf=true, inOrder=false, delta=8000, epsilon=EPSILON); no delta flag starts at `fixedDelta=true` (mirrors C `vars.c`: `real_delta_value=8000`, `fixed_delta=TRUE`).
  - delta 3-state mapping: `-D value` → `fixedDelta=true, delta=value`; `-d value` → `fixedDelta=false, delta=value`; neither → `delta=8000, fixedDelta=true`.
  - flag→config propagation: every boolean and the epsilon round-trip through `toConfig()`; vector count stored as `n` (unused by the algorithm).
  - `isValid()`: `delta >= 0` and epsilon in `(0, 0.5)` gate *Run*; out-of-range epsilon disables it.
- **Unit — `CumulativeViewTranslatorTest` (`binclass-ui`).** Verify `PartitionModel` is populated correctly from the algorithm `DynamicPartition` — cluster names (most-frequent strain → index fallback), per-cluster `ClusterData`, centroid probabilities derived from frequencies, lazy `VectorData`, and a non-null final SC header metric. Tolerate an empty partition.
- **BrowserlessTests — `RouteCumulativeViewBrowserlessTest` (`binclass-ui`).** Drive the params form and assert the emitted `CumulativeConfig` is correct; fabricate a progress event at 10% intervals and assert the ProgressBar advances in 10% steps, asserting both the signal value and the component's `getValue()`; fabricate new-cluster log events and assert one line is appended per cluster — capture the container's initial DOM child count, verify each event adds exactly one child incrementally (`initialChildren + n`), and confirm the SC-optimising variant renders its bold SC portion via recursive text (bold SC when the SC-optimising variant is selected); fabricate `SearchCompleted` and assert the Partition tab receives the dynamic partition model, downloads enable, and the Summary tab renders. Assert *Run* disables while running and re-enables on completion. (Partition rendering already covered in `binclass-components`.)
- **Playwright — `CumulativeViewIT` (`binclass-ui`).** Every control renders (delta field, fixedDelta checkbox, cumulativeAnalysis, cumSamples, bayesian, featureSig, saveByPf, noNewClasses, inOrder, epsilon) plus each result tab incl. Report and Summary; a real run shows the partition, advances the ProgressBar in 10% steps, appends new-cluster decisions to `#cumulative-log` (bold SC when the SC-optimising variant is used), and the download control produces its file.

### 5.7 Resolved open questions
All ten previously-open questions have been resolved ahead of implementation; the decisions above (event model, 10% progress/log
granularity, two SC variants, single `-I`/`-O` input, delta left out of the UI, no SC Graph tab, DownloadAnchor for partition only,
shared Partition + ReportComponent, determinate 10% progress, and `defaults()` seeding) make §5 self-contained.

---

## 6. Display D — Semi-Cumulative Classification (`SemiCumulativeCommand`, `sclassify`)

> **Status:** built — `RouteSemiCumulativeView` renders an upload-driven parameter form with a *Run* button that hides the form and
> reveals a results tab sheet (Search | SC Graph | Partition | Dendrogram | Summary | Report) including partition/centroids
> downloads; `SemiCumulativeViewModel`, `SemiCumulativeViewTranslator` and the EventBus wiring described below are complete.
> Joins the same MVVM pattern as §5/§7; join-GLA also emits new-cluster events, so the `ListSignal<String>` + `Div.bindChildren` log-area
> pattern (child factory reading with `.peek()`, bold SC when optimising) remains reusable if a per-k decision log is added.

Join-GLA search: grow from a 2-cluster seed using join operations with SC selection.

### 6.1 Algorithm entry point
- `JoinGLA.joinGLA(vectorSet, scmin[], scs[], glaConfig)` → `Partition`; returns optimal k + min SC via the arrays.

### 6.2 Parameters → control

| Flag | Type | Control | Default |
|------|------|---------|---------|
| `-A` useAbsMatch | bool | `Checkbox` | false |
| `-E` epsilon | double | `NumberField` | 0.001 (bare → decreasing) |
| `-J` jeffreysPrior | bool | `Checkbox` | false |
| `-j` joinTarget | int | `IntegerField` | 2 |
| `-T` glaThreshold | double | `NumberField` | 1.0 |

### 6.4 UI skeleton

```
RouteSemiCumulativeView extends VerticalLayout   (@Route("sclassify"))
├─ FormLayout paramsForm            id="sclassify-params"
│   ├─ (filebase + uploader)         id="filebase"          (.hdr/.dat into memory, mirrors §3/§4 upload)
│   ├─ Checkbox         useAbsMatch  id="use-abs-match"
│   ├─ NumberField      epsilon      id="epsilon"
│   ├─ Checkbox         jeffreysPrior id="jeffreys-prior"
│   ├─ IntegerField     joinTarget   id="join-target"
│   ├─ NumberField      glaThreshold id="gla-threshold"
│   └─ Button           run          id="run-sclassify"
├─ TabSheet             cumTabs        id="sclassify-tabs"    (Search | SC Graph | Partition | Dendrogram | Report | Summary)
│   ├─ "Search"  → Card searchCard          id="sclassify-search-panel"
│   │   ├─ ProgressIndicator progress         id="sclassify-progress"
│   │   └─ Div          statusText           id="sclassify-status"
│   ├─ "SC Graph" → graphSC                        id="sc-graph"       (scs[] vs k)
│   ├─ "Partition" → partitionView              id="partition-view"
│   │   └─ download controls (§18.5)             id="sclassify-downloads"  (partition + centroids via DownloadAnchor)
│   ├─ "Dendrogram" → Scroller dendrogramScroller  id="sclassify-dendrogram-scroller"
│   │   ├─ Button generateTree        id="generate-tree-sclassify"     (enabled when search complete)
│   │   └─ Tree dendrogram            id="dendrogram-sclassify"        (bound to treeModel signal)
│   ├─ "Report"  → ReportComponent            id="report-component-sclassify"
│   └─ "Summary" → summaryContent             echoes resolved GLAConfig + New search button
```

**Flow (MVVM):** mirrors §3.4/§4 — `#run-sclassify` click → view calls `viewModel.setForm(buildForm())` then
`viewModel.run(runButton)`. The VM builds a `GLAConfig` for join-GLA (`rounded=true`, `heuristicCount = joinTarget`) from the form record, submits to the single-threaded executor, disables the button with `setDisableOnClick(true)`, and hides the form revealing the results tab sheet. Per-`k` `SearchProgress("sclassify", k, sc)` updates the SC curve; best-partition snapshots refresh the Partition tab live; completion sets the bound result signal so graph/partition rebuild automatically. On completion/cancellation the button is re-enabled and the future cancelled in `onDetach(...)`.
- **Upload.** Data is supplied through a single Vaadin `Upload` (`id="filebase"`) that reads `.hdr`/`.dat` into memory via a `MemoryBuffer` (no temp files), mirroring §3.2.2/§4 — uploading a header/data pair parses the vectors and enables *Run* only after they load; *Run* stays disabled before upload.
- **Dendrogram tab.** A *Generate dendrogram* button (`id="generate-tree-sclassify"`) sits above the Tree component; it is disabled until the search completes (bound to the result signal / not running). Clicking it posts `TreeBuilder.makeTreePnn(partition, centroids, jeffreysPrior)` (or `makeTreePnn2` for Hellinger) to a background task; on completion the flattened `TreeModel` updates the bound signal and the Tree component (`id="dendrogram-sclassify"`) re-renders. Building is lazy — the partition shows immediately while the dendrogram is generated only when asked. jeffreysPrior comes from the search config.
- **Report tab.** Embed one `ReportComponent` (`id="report-component-sclassify"`) bound to the displayed partition via the shared `ReportTab.bind(reportComponent, viewModel.partitionModel())`, mirroring §3.8/§17 — it recomputes centroids from the partition and regenerates on flag change.
- **Downloads (§18.5).** Beside the Partition tab, expose two `DownloadAnchor` controls (partition → `.partition` via `PartitionWriter.toBytes(partition)`, centroids → `.centroids` via `CentroidWriter.toBytes(centroids)`); build content in memory, disable while running (bind to the same `running` signal), enable once a result exists.
- **Summary tab.** Own Summary tab echoing the resolved config with a *New search* button that restores the form and hides the tabs — same contract as §3.4.

### 6.6 Testing
- **Unit:** `GLAConfig` build for join-GLA (rounded=true, heuristicCount=joinTarget).
- **BrowserlessTests:** drive the params form and assert the emitted `GLAConfig` is correct; fabricate a progress event and assert the ProgressBar advances in steps, asserting both the signal value and the component's `getValue()` (mirroring §5); fabricate new-cluster/SearchCompleted events and assert the partition tab receives k = optimal; assert the *Generate dendrogram* button is disabled before completion and enabled once `SearchCompleted` fires. (SC graph / Partition rendering already covered in `binclass-components`.)

---

## 7. Display E — Fast Classify / Split-GLA (`FastClassifyCommand`, `fclassify`)

> **Status:** built — `RouteFastClassifyView` renders an upload-driven parameter form with a *Run* button that hides the form and
> reveals a results tab sheet (Search | SC Graph | Partition | Dendrogram | Summary | Report) including partition/centroids
> downloads; `FastClassifyViewModel`, `FastClassifyViewTranslator` and the EventBus wiring described below are complete.

Split-GLA hybrid for a fast k search seeded from the first two vectors.

### 7.1 Algorithm entry point
- `SplitGLA.splitGLA(vectorSet, scmin[], scs[], config)` → `Partition`.

### 7.2 Parameters → control

| Flag | Type | Control | Default |
|------|------|---------|---------|
| `-A` useAbsMatch | bool | `Checkbox` | false |
| `-S` kstopwhen | int | `IntegerField` | stop if no SC improvement in N steps (C default 10; NOT a cluster-count cap) |
| `-J` jeffreysPrior | bool | `Checkbox` | false |
| `-E` epsilon | double | `NumberField` 0<ε<0.5 | 0.001 |

### 7.4 UI skeleton (same shape as Display D)

```
RouteFastClassifyView extends VerticalLayout   (@Route("fclassify"))
├─ FormLayout paramsForm            id="fclassify-params"
│   ├─ (filebase + uploader)         id="filebase"          (.hdr/.dat into memory, mirrors §3/§4 upload)
│   ├─ Checkbox         useAbsMatch  id="use-abs-match"
│   ├─ IntegerField     kStopWhen    id="kstop-when"
│   ├─ Checkbox         jeffreysPrior id="jeffreys-prior"
│   ├─ NumberField      epsilon      id="epsilon"
│   └─ Button           run          id="run-fclassify"
├─ TabSheet             fclassTabs     id="fclassify-tabs"    (Search | SC Graph | Partition | Dendrogram | Report | Summary)
│   ├─ "Search"  → Card searchCard          id="fclassify-search-panel"
│   │   ├─ ProgressIndicator progress         id="fclassify-progress"
│   │   └─ Div          statusText           id="fclassify-status"
│   ├─ "SC Graph" → graphSC                        id="sc-graph"
│   ├─ "Partition" → partitionView              id="partition-view"
│   │   └─ download controls (§18.5)             id="fclassify-downloads"  (partition + centroids via DownloadAnchor)
│   ├─ "Dendrogram" → Scroller dendrogramScroller  id="fclassify-dendrogram-scroller"
│   │   ├─ Button generateTree        id="generate-tree-fclassify"     (enabled when search complete)
│   │   └─ Tree dendrogram            id="dendrogram-fclassify"        (bound to treeModel signal)
│   ├─ "Report"  → ReportComponent            id="report-component-fclassify"
│   └─ "Summary" → summaryContent             echoes resolved GLAConfig + New search button
```

**Flow (MVVM):** mirrors §3.4/§4 — `#run-fclassify` click → view calls `viewModel.setForm(buildForm())` then
`viewModel.run(runButton)`. The VM builds a `GLAConfig` for split-GLA from the form record (`useAbsMatch`, `kstopwhen`, `epsilon`), submits to the single-threaded executor, disables the button with `setDisableOnClick(true)`, and hides the form revealing the results tab sheet. Per-`k` `SearchProgress("fclassify", k, sc)` updates the SC curve; best-partition snapshots refresh the Partition tab live; completion sets the bound result signal so graph/partition rebuild automatically. On completion/cancellation the button is re-enabled and the future cancelled in `onDetach(...)`.
- **Upload.** Data is supplied through a single Vaadin `Upload` (`id="filebase"`) that reads `.hdr`/`.dat` into memory via a `MemoryBuffer` (no temp files), mirroring §3.2.2/§4 — uploading a header/data pair parses the vectors and enables *Run* only after they load; *Run* stays disabled before upload.
- **Dendrogram tab.** A *Generate dendrogram* button (`id="generate-tree-fclassify"`) sits above the Tree component; it is disabled until the search completes (bound to the result signal / not running). Clicking it posts `TreeBuilder.makeTreePnn(partition, centroids, jeffreysPrior)` (or `makeTreePnn2` for Hellinger) to a background task; on completion the flattened `TreeModel` updates the bound signal and the Tree component (`id="dendrogram-fclassify"`) re-renders. Building is lazy — the partition shows immediately while the dendrogram is generated only when asked. jeffreysPrior comes from the search config.
- **Report tab.** Embed one `ReportComponent` (`id="report-component-fclassify"`) bound to the displayed partition via the shared `ReportTab.bind(reportComponent, viewModel.partitionModel())`, mirroring §3.8/§17 — it recomputes centroids from the partition and regenerates on flag change.
- **Downloads (§18.5).** Beside the Partition tab, expose two `DownloadAnchor` controls (partition → `.partition` via `PartitionWriter.toBytes(partition)`, centroids → `.centroids` via `CentroidWriter.toBytes(centroids)`); build content in memory, disable while running (bind to the same `running` signal), enable once a result exists.
- **Summary tab.** Own Summary tab echoing the resolved config with a *New search* button that restores the form and hides the tabs — same contract as §3.4.

### 7.6 Testing
- **Unit:** `GLAConfig` build for split-GLA from a form-value record; useAbsMatch / kstopwhen / epsilon mapping.
- **BrowserlessTests:** drive the params form and assert the emitted config is correct; fabricate a `SearchCompleted` event and assert the partition tab receives a model; assert the *Generate dendrogram* button is disabled before completion and enabled once `SearchCompleted` fires. (Graph / Partition rendering already covered in `binclass-components`.)

---

## 8. Display F — Identify nearest centroid (`IdentifyCommand`)

> **Status:** implemented — `RouteIdentifyView` (`@Route("identify")`) renders the upload-driven params form (`#identify-params`),
> the `k` selector, epsilon and distance-type controls, *Run*/*New search* buttons, the Partition | Report | Dendrogram TabSheet
> and the JSoup-sanitized log `Div`. `MultiFileMemoryBuffer.validateIdentify()` gates *Run* on one header + one data + one
> `.centroids` file; `CentroidReader.loadAllFromContent` parses the buffered centroid log; a multi-set log enables the `k`
> selector listing the record cluster counts and *Run* disables with a reason when the chosen `k` matches no record.
> `IdentifyViewModel` classifies synchronously (Shannon/Hamming/MSE per the distance type), and only dendrogram generation uses
> its single-threaded executor. Covered by `IdentifyViewModelTest`, `RouteIdentifyViewBrowserlessTest` and `IdentifyViewIT`.
> Input is provided through an `Upload` of three files (header, data, centroids) rather than filebase `TextField`s, mirroring §12/§13.
> When the centroid log carries more than one centroid set, a `k` selector becomes enabled and the chosen `k` is validated against the
> sets present in the file (see §8.3). Compute is synchronous (fast), so the ViewModel needs no EventBus wiring — the view binds
> directly to a result signal, mirroring §12.6.

Classify a fresh set of vectors against an existing centroid model (no search). Useful as a "classify new
samples" panel embedded in other displays, but also standalone.

### 8.1 Algorithm entry point
- `Classifier.identifyVectors(vectorSet, partition, centroids, epsilon)` (Shannon codelength),
  `Classifier.identifyVectorsFast(vectorSet, partition, centroids)` (Hamming), or
  `NearestNeighbor.mseNearestNeighbor(vectorSet, partition, centroids)` (mean squared distance / MSE).
- The selected centroid record (from §8.3) becomes the `InfiniteCentroids` model; a fresh `new Partition(k)` is populated by the
  classifier call and its assigned classes drive the Partition/Report/Dendrogram tabs.

### 8.2 Parameters → control

| Flag | Type | Control | Default |
|------|------|---------|---------|
| `-E` epsilon | double | `NumberField` <0.5 | 0.001 |
| `-f` distanceType | enum | `Select` (Shannon, Hamming, Mean squared distance) | Shannon |
| `k` (derived) | int | `IntegerField`, **enabled only when the centroid log holds >1 set** | first set's k |

> **Dropped for now:** the CLI also parses `-J` jeffreysPrior, `-w` classWeights, `-t` trashcan and `-M` exactMatchesOnly, but none
> reaches the classification call (`Classifier.identifyVectors`/`identifyVectorsFast`/`NearestNeighbor.mseNearestNeighbor` do not
> accept them). These four checkboxes are dropped from the view until matching algorithm support lands; only epsilon and distanceType
> ship for now.

### 8.3 Upload & file matching
- **One `Upload`, three files.** A single Vaadin `Upload` (`id="identify-uploader"`) with `setMaxFiles(3)` and accepted extensions
  `.header`, `.hdr`, `.data`, `.dat`, `.centroids`. It uses the existing `MultiFileMemoryBuffer` (keeps each uploaded file by name in
  memory, no temp files) so all three are available together. After every file finishes the view re-validates; *Run* enables only when
  exactly **three** buffers are present — one header (`.hdr`/`.header`), one data file (`.data`/`.dat`), and one centroid log
  (`.centroids`). This mirrors §12.3/§13.3; add a dedicated `validateIdentify()` to `MultiFileMemoryBuffer` (it already owns the
  private `isHeader`/name helpers) returning an `UploadValidation` true only when one of each file type is buffered.
- **One shared header.** The uploaded header is parsed once with `FormatParser.parseHeader(headerText)`; its offsets (`vecoffs`,
  `length`, …) drive parsing of the buffered data lines into a `VectorSet` (reuse `DataLoader.parseDataLine`). No filebase string is
  needed — each file's text comes straight from its buffered upload.
- **Centroid log parsing.** The centroid log is parsed independently by `CentroidReader.loadAll` — for in-memory use parse the
  buffered `.centroids` text directly (add a `loadAll(String content)` overload, or write to a temp file) so no filebase path is
  needed, exactly as §13.3. Every record declares a positive cluster count `k` and a vector length `d`; each record must have
  `d` equal to the header's declared length or *Run* is disabled with a reason (e.g. *"centroid set declares length 50 but header
  declares 47"*).
- **`k` selection (multi-set files).** `CentroidReader.loadAll` returns one record per saved centroid set (the `saveBestPerK` format).
  `k` denotes the **cluster count** of a set (the record's declared number of centroids). When `loadAll` returns **more than one**
  record, an `IntegerField k` (`id="identify-k"`) is enabled and populated with the available cluster counts; when it returns a
  single record the field stays disabled and that record is used as-is. The chosen `k` is validated against the sets present: *Run*
  enables only when at least one record's cluster count equals the selected `k`, otherwise a reason such as *"the centroid file has
  sets for k = 2, 3, 4"* disables *Run*. The selected record's `InfiniteCentroids` is then the model passed to the classifier call.
- **Parse-error feedback.** As in §12, a file that fails to parse against the shared header surfaces an error **notification**
  (`Notification.show(...)`) naming which file failed and why, distinct from merely disabling *Run*.

### 8.4 UI skeleton

```
RouteIdentifyView extends VerticalLayout   (@Route("identify"))
├─ FormLayout paramsForm            id="identify-params"
│   ├─ Upload           uploader     id="identify-uploader"   (3 files: …header, …data, …centroids)
│   ├─ IntegerField     k            id="identify-k"          (enabled only when centroid log has >1 set)
│   ├─ NumberField      epsilon      id="epsilon"
│   ├─ Select           distanceType id="distance-type"        (Shannon, Hamming, Mean squared distance)
│   └─ Button           run          id="run-identify"
├─ TabSheet             identifyTabs id="identify-tabs"       (Partition | Report | Dendrogram)
│   ├─ "Partition"   → partitionView      id="partition-view"      (assigned classes)
│   │   └─ DownloadAnchor download        id="identify-download"   (partition → .partition, §18.5)
│   ├─ "Report"      → ReportComponent    id="report-component-identify"
│   └─ "Dendrogram"  → generateTree Button id="generate-tree-identify" (enabled after classify)
│                     + Tree dendrogram   id="dendrogram-identify"  (bound to treeModel signal)
└─ Div          logText               id="identify-log"      (JSoup-sanitized)
```

**Why `Upload` not `TextField`:** the view needs three related files (header, data, centroid log) rather than free-form filebase
strings; an `Upload` keeps them together in memory via `MultiFileMemoryBuffer`, validates the set before *Run* enables, and lets the
centroid log drive the optional `k` selector.

**TabSheet (Partition | Report | Dendrogram):** following the pattern in §4.3/§5.4, results render in a `TabSheet` rather than a flat
layout. The *Partition* tab hosts the agnostic `Partition` component plus a `DownloadAnchor` (§18.5) that streams the resulting
partition via `PartitionWriter.toBytes(partition)`; *Report* embeds one `ReportComponent`
(`id="report-component-identify"`) bound to the displayed partition; *Dendrogram* exposes a *Generate dendrogram* button
(`id="generate-tree-identify"`) above a `Tree` component bound to a `treeModel` signal, posting
`TreeBuilder.makeTreePnn(partition, centroids, jeffreysPrior)` on a background task when clicked (mirrors §4.5/§6.4).

### 8.5 ViewModel + flow (synchronous, no EventBus)
- **`IdentifyViewModel`.** A lightweight MVVM holder in `binclass-ui/.../tools/identify/` with **no `EventBusListener`** and **no
  background executor** — identifying vectors against a fixed centroid model is fast enough to run on the UI thread, mirroring
  `CompareViewModel` (§12.6). It exposes:
  - `Signal<Boolean> canRun()` — true when three files are uploaded, all parse against the shared header, lengths match, and (when the
    centroid log holds >1 set) the selected `k` matches one of the record cluster counts; false otherwise (with a reason for the
    tooltip);
  - `ValueSignal<Partition> result` — set synchronously by `run()` after classifying the parsed `VectorSet` against the selected
    `InfiniteCentroids` with the chosen distance metric;
  - `void run()` — reads the buffered files, builds the `VectorSet` from the shared header offsets, selects the centroid record
    matching `k` (or the sole record), dispatches to `Classifier.identifyVectors`/`identifyVectorsFast`/
    `NearestNeighbor.mseNearestNeighbor` per the distanceType, and updates the `result` signal so the view re-renders.
- **Flow.** `#run-identify` click → view calls `viewModel.run()`. The view binds the `Partition` component and the
  `ReportComponent` to the `result` signal via `Signal.effect`, so both update together when a result arrives. The *Generate
  dendrogram* button enables once `result` is non-null; clicking it posts `TreeBuilder.makeTreePnn(partition, centroids,
  false)` to the single-threaded executor and updates the `treeModel` signal that drives the `Tree` component. On *New search* (when
  added) the buffers are cleared and the form restored.
- **Dendrogram generation** runs on the executor (like §4.5); it is lazy — the partition and report show immediately while the
  dendrogram is generated only when asked. `jeffreysPrior` is hard-coded `false` for now (the flag is dropped per §8.2); thread it
  through if/when §8.2 regains it.

### 8.6 Testing
- **Unit — `IdentifyViewModelTest` (`binclass-ui`).** Form → result mapping: distanceType selects the
  `identifyVectors`/`identifyVectorsFast`/`mseNearestNeighbor` branch; epsilon validation; `k` selection picks the record whose
  cluster count matches the chosen `k` and rejects a `k` absent from the file. `canRun()` transitions from disabled (missing/extra
  files, length mismatch, unmatched `k`) to enabled (3 valid files, matching `k`).
- **BrowserlessTests — `RouteIdentifyViewBrowserlessTest` (`binclass-ui`).** Drive the upload of three files and assert *Run* enables
  only when one header, one data file and one centroid log are present; assert the `k` field is disabled for a single-set centroid
  log and enabled (with the available counts) for a multi-set log, and that a `k` not present in the file disables *Run* with a
  reason; fabricate a classified `Partition` and assert the Partition tab receives the assigned classes, the Report tab renders, and
  the *Generate dendrogram* button enables; clicking it builds a `TreeModel` that populates `#dendrogram-identify`. (Partition /
  Report / Tree rendering already covered in `binclass-components`.)
- **Playwright IT — `IdentifyViewIT` (`binclass-ui`).** Every control renders (upload, k field, epsilon, distance-type select with
  Shannon/Hamming/Mean squared distance); a real run shows the partition tab, the download anchor produces its file, and the
  dendrogram tab's *Generate dendrogram* button enables then builds a tree.

---

## 9. Display G — Mixture Classifier / EM (`MixtureCommand`)

> **Status:** built — `RouteMixtureView` renders an upload-driven parameter form with a *Run* button that hides the form and
> reveals a results tab sheet (Search | Partition with the fitted `Centroid` view | Report | Dendrogram | Summary — no SC Graph
> tab, per §9) including a centroids download; `MixtureViewModel`, `MixtureViewTranslator` and the EventBus wiring described
> below are complete.

Fit a Gaussian-mixture-like (Bernoulli) model via EM and return fitted centroids.

### 9.1 Algorithm entry point
- `MixtureClassifier.applyMixtureClassifier(vectorSet, centroids, numComponents)` → `InfiniteCentroids` (EM fit; mirrors C's `mixture_classifier()` including `pick_centroids` initialization and the `|L − L'| ≤ 0.1` log2-likelihood convergence criterion).

### 9.2 Parameters → control

| Flag | Type | Control | Default |
|------|------|---------|---------|
| `-E` epsilon | double | `NumberField` | 0.001 |
| `-k` mixtureClasses | int | `IntegerField` (raw value = component count, same as C) | 2 |
| `-s` sampleMixture | int | `IntegerField` (EM repetitions; best likelihood kept, as in C) | 2 |

### 9.4 UI skeleton

```
RouteMixtureView extends VerticalLayout   (@Route("mixture"))
├─ FormLayout paramsForm            id="mixture-params"
│   ├─ (filebase + uploader)         id="filebase"          (.hdr/.dat into memory, mirrors §3/§4 upload)
│   ├─ NumberField      epsilon      id="epsilon"
│   ├─ IntegerField     mixtureClasses id="mixture-classes"
│   ├─ IntegerField     sampleMixture  id="sample-mixture"
│   └─ Button           run          id="run-mixture"
├─ TabSheet             mixTabs        id="mixture-tabs"      (Search | Partition | Dendrogram | Report | Summary)
│   ├─ "Search"  → Card searchCard          id="mixture-search-panel"
│   │   ├─ ProgressIndicator progress         id="mixture-progress"
│   │   └─ Div          statusText           id="mixture-status"
│   ├─ "Partition" → partitionView              id="partition-view"
│   │   └─ download controls (§18.5)             id="mixture-downloads"  (centroids via DownloadAnchor)
│   ├─ "Dendrogram" → Scroller dendrogramScroller  id="mixture-dendrogram-scroller"
│   │   ├─ Button generateTree        id="generate-tree-mixture"     (enabled when search complete)
│   │   └─ Tree dendrogram            id="dendrogram-mixture"        (bound to treeModel signal)
│   ├─ "Report"  → ReportComponent            id="report-component-mixture"
│   └─ "Summary" → summaryContent             echoes resolved config + New search button
├─ ProgressIndicator progress         id="mixture-progress"   (determinate, inside Search card)
└─ Centroid centroidView              id="centroid-view"      (fitted centroids)
```

**Flow (MVVM):** mirrors §3.4/§4 — `#run-mixture` click → view calls `viewModel.setForm(buildForm())` then
`viewModel.run(runButton)`. The VM builds a config for the EM mixture classifier from the form record (`-k` = number of components, `-s` EM repetitions with best-likelihood selection, epsilon), submits to the single-threaded executor, disables the button with `setDisableOnClick(true)`, and hides the form revealing the results tab sheet. On completion/cancellation the button is re-enabled and the future cancelled in `onDetach(...)`.
- **Upload.** Data is supplied through a single Vaadin `Upload` (`id="filebase"`) that reads `.hdr`/`.dat` into memory via a `MemoryBuffer` (no temp files), mirroring §3.2.2/§4 — uploading a header/data pair parses the vectors and enables *Run* only after they load; *Run* stays disabled before upload.
- **Centroid view.** The fitted `InfiniteCentroids` are shown in the `Centroid` component (`id="centroid-view"`) once classification completes.
- **Dendrogram tab.** A *Generate dendrogram* button (`id="generate-tree-mixture"`) sits above the Tree component; it is disabled until classification completes (bound to the result signal / not running). Clicking it posts `TreeBuilder.makeTreePnn(partition, centroids, jeffreysPrior)` (or `makeTreePnn2` for Hellinger) to a background task; on completion the flattened `TreeModel` updates the bound signal and the Tree component (`id="dendrogram-mixture"`) re-renders. Building is lazy — the centroid view shows immediately while the dendrogram is generated only when asked. jeffreysPrior comes from the config.
- **Report tab.** Embed one `ReportComponent` (`id="report-component-mixture"`) bound to the fitted centroids/partition, mirroring §3.8/§17 — it recomputes and regenerates on flag change.
- **Downloads (§18.5).** Beside the Partition/Centroid area, expose a `DownloadAnchor` (see §18.5): fitted centroids → `.centroids` via `CentroidWriter.toBytes(centroids)`; if a partition is produced alongside the centroids, also expose partition → `.partition`. Build content in memory, disable while running (bind to the same `running` signal), enable once a result exists.
- **Summary tab.** Own Summary tab echoing the resolved config (`-k`/mixtureClasses, sampleMixture, epsilon) with a *New search* button that restores the form and hides the tabs — same contract as §3.4.

> **No SC Graph tab.** Unlike GLA/Local Search/Semi-Cumulative/Fast Classify, EM mixture fitting has no per-`k` SC curve,
> so the `SC Graph` tab is intentionally omitted here (see §9 answer on SC applicability).

### 9.6 Testing
- **Unit:** `-k`+1 mapping; sampleMixture default.
- **BrowserlessTests:** drive the params form and assert the emitted config is correct; fabricate fitted centroids and assert the centroid view receives them; assert the *Generate dendrogram* button is disabled before completion and enabled once a result exists. (Centroid rendering already covered in `binclass-components`.)

---

## 10. Display H — Bootstrap Analysis (`BootstrapCommand`)

> **Status:** skeleton view implemented — `VerticalLayout` with an `H1("Bootstrap Analysis")` title and a placeholder body
> (`id="bootstrap-body"`). All design decisions below are **resolved** (see §10.0); implementation has not started.
> The skeleton's old ids (`#filebase`, `#vecs-to-gen`, `#save-best-boots`, `#heuristic`) are replaced by the ids in §10.4;
> the help-dialog BrowserlessTest that uses this route only touches the header/help ids and is unaffected.

Run many GLA trials from resampled data and statistically analyse SC values; keep the best partition.

### 10.0 Resolved design decisions

Recorded ahead of implementation so this chapter is self-contained:

1. **Shared engine extraction.** The per-trial loop, statistical analysis and correlation helpers currently live as
   private statics in `binclass-cli`'s `BootstrapCommand`, but `binclass-ui` depends only on `binclass-algorithms`.
   Extract `BootstrapEngine` + `BootstrapConfig` + `BootstrapResult` into `binclass-algorithms` (§10.1); the CLI command
   delegates to the engine (DRY, Agents.md convention) and keeps its own filebase loading and `-P` file write.
2. **Upload, not filebase.** Input is a two-file Vaadin `Upload` (header + data) into `MultiFileMemoryBuffer`, parsed with
   `UploadedDataLoader.load(header, lines)` — the same pattern as §3.2.2/§9. The `TextField filebase` and the `-v`
   `vecsToGen` field are **dropped**: the engine sizes the log2-factorial table from `vectorSet.size() + k` (the CLI's
   `max(size(V), vecsToGen) + K` degenerates to that when `-v` is absent).
3. **Heuristic select → DistanceType, codes 1–6.** The `-r` heuristic is pinned to 1 (standard GLA) inside the engine, so
   no heuristic select is needed; instead the form exposes a `Select<DistanceType>` with **codes 1–6 only** (Hamming,
   L1 (Manhattan), L2 (Euclidean), Shannon Codelength, L1 + Codelength, L2 + Codelength) reusing the existing
   `org.binclass.ui.classify.DistanceType` labels (`fromCode`/`code()` unchanged), mapping to `GLAConfig.distanceType()`.
   Codes 7/8 are not shown.
4. **`-P` saveBestBoots dropped from the UI.** The best partition is always retained and shown; the checkbox has no UI
   counterpart (the CLI keeps `-P` for its `<filebase>.par` write).
5. **Flat layout, no TabSheet.** Results stack below the always-visible form (no hidden form / summary tab / dendrogram /
   report tab). Progress is a determinate `ProgressBar` (trials done ÷ total trials) replacing the skeleton's
   `ProgressIndicator`.
6. **SC graph = histogram.** Bootstrap fixes k, so the SC-vs-k curve does not apply; `#sc-graph` shows the **distribution
   of trial SC values** as a binned histogram rendered through the existing `Graph` component (§10.5).
7. **`-K` required.** The `bootstrap-k` field is required with `min=1`; the engine receives `k = K + 1`, mirroring the C
   parser's `+1` and `BootstrapCommand`'s `parseOptionInt("-K") + 1`.
8. **Stats = full CLI-equivalent summary.** `#bootstrap-stats` shows trial count, mean/std/min/max SC, trial-vs-SC
   correlation, and the `-I` resampling summary when `I > 0` (§10.3).

### 10.1 Algorithm entry point (shared engine)

New classes in `binclass-algorithms` (package `org.binclass.algorithms.bootstrap`):

- **`BootstrapConfig`** — immutable record holding `int k` (fixed cluster count, user's `-K` + 1), `int numTrials`
  (clamped to `max(1, N)`), `int resampleCount` (the `-I` value; 0 disables resampling) and the per-trial
  **`GLAConfig`** (built exactly as `BootstrapCommand` builds it today: `heuristic=1`, `centroidType` from `-c`,
  `distanceType` from the new select, `jeffreysPrior`, `classWeights`, `epsilon`, `alternateMode=1`,
  `alternateWorstMatch=true`, everything else default).
- **`BootstrapResult`** — immutable record: `List<Double> scValues`, `List<Partition> partitions`, `Partition
  bestPartition`, `@Nullable InfiniteCentroids bestCentroids` (copied alongside the best partition), `double minSC`,
  and a nested `BootstrapStats` record (`numTrials`, `meanSC`, `stdDev`, `minSC`, `maxSC`, `double correlation`,
  `int resampleCount`, `double meanResampleCorrelation`) — the same quantities `performStatisticalAnalysis` computes
  today (Pearson trial-number-vs-SC correlation; resampling loop only when `resampleCount > 0`).
- **`BootstrapEngine.run(VectorSet, BootstrapConfig)`** → `BootstrapResult`. Runs the `numTrials` trials described by
  `runBootstrapTrials` today: fresh `Partition(k)`, centroids seeded from the first `k` vectors, one `GLAEngine.gla`
  pass (heuristic pinned to 1), SC scored via `DistanceCalculator.stochasticComplexity` over the non-empty cluster count
  (`Double.MAX_VALUE` for degenerate single-cluster results), best partition **and its centroids** copied on every
  improvement. Sizes the log2-factorial table with `MathUtils.prepareLog2Factorials(vectorSet.size() + k)`.
- **`BootstrapCommand` (CLI) delegates** to the engine; its private trial/statistics helpers move into
  `BootstrapEngine` and its existing test (`BootstrapCommandTest`) is adjusted to assert delegation behaviour.

### 10.2 Parameters → control

| Flag | Type | Control | Default / validation |
|------|------|---------|----------------------|
| header + data | files | `Upload` (`id="bootstrap-uploader"`) — 2 files | validated with `MultiFileMemoryBuffer.validate()`; parsed via `UploadedDataLoader.load` |
| `-K` bootstrapK | int | `IntegerField` `id="bootstrap-k"` | **required**, `min=1`; engine gets `k = value + 1` |
| `-N` bootstrapSize | int | `IntegerField` `id="bootstrap-size"` | 50; trial count = `max(1, value)` |
| `-E` epsilon | double | `NumberField` `id="epsilon"` | 0.001; validated in (0, 0.5); plain value — **no** decreasing-epsilon mode (unlike §3/§4) |
| `-I` bootstrapI | int | `IntegerField` `id="bootstrap-i"` | 0; `min=0`; 0 omits the resampling summary |
| distance code (`-f`-style) | enum 1–6 | `Select<DistanceType>` `id="distance-type"` | Hamming (1); codes 1–6 only, GLA Search labels |
| `-c` centroidType | enum | `Select<CentroidType>` `id="centroid-type"` | Classic (1); only codes **1/2/3/5** shown (the CLI's `parseCentroidType` accepts exactly these; code 4 is excluded) |
| `-J` jeffreysPrior | bool | `Checkbox` `id="jeffreys-prior"` | false |
| `-w` classWeights | bool | `Checkbox` `id="class-weights"` | false |

Dropped: `-v` vecsToGen (derived, decision 2), `-P` saveBestBoots (decision 4), `-r` heuristic (pinned to GLA, decision 3),
`-q` (CLI-only). The raw field values are held by a dedicated immutable record mirroring `MixtureParametersForm`:

```
record BootstrapParametersForm(
    int bootstrapK, int bootstrapSize, double epsilon, int bootstrapI,
    DistanceType distanceType, CentroidType centroidType,
    boolean jeffreysPrior, boolean classWeights) {
    BootstrapConfig toConfig(int vectorCount);   // k = bootstrapK + 1; numTrials = max(1, bootstrapSize)
    boolean isValid();                            // bootstrapK >= 1 && epsilon in (0, 0.5) && bootstrapI >= 0
}
```

**Run gating (§18.6):** *Run* enables only when the upload validates (one header + one data), every field passes its own
validation and `BootstrapParametersForm.isValid()` holds; the disabled tooltip explains the first failing condition.
The existing `beforeLeave` guard (§3.4) applies while a run is in flight; the future is cancelled in `onDetach(...)`.

### 10.3 Stats text (`#bootstrap-stats`)

JSoup-sanitized (Agents.md, §18.3) full CLI-equivalent summary built from `BootstrapResult.stats()`:

- always: `_trials: N_`, `Mean SC: %.4f`, `Std Dev: %.4f`, `Min SC: %.4f`, `Max SC: %.4f`;
- when `numTrials > 1`: `Correlation (trial vs SC): %.4f`;
- when `resampleCount > 0`: `Number of resamplings: I` + `Mean correlation: %.4f`.

The engine computes the values; the view only formats and sanitizes them.

### 10.4 UI skeleton

```
RouteBootstrapView extends VerticalLayout   (@Route("bootstrap"))
├─ HelpSupport.headerRow("bootstrap", "Bootstrap Analysis")
├─ FormLayout paramsForm            id="bootstrap-params"
│   ├─ Upload           uploader       id="bootstrap-uploader"   (2 files: header + data)
│   ├─ IntegerField     bootstrapK     id="bootstrap-k"          (-K; required, min=1, label + tooltip)
│   ├─ IntegerField     bootstrapSize  id="bootstrap-size"       (-N; default 50)
│   ├─ NumberField      epsilon        id="epsilon"              (-E; (0, 0.5))
│   ├─ IntegerField     bootstrapI     id="bootstrap-i"          (-I; default 0)
│   ├─ Select<DistanceType> distanceType id="distance-type"      (codes 1-6)
│   ├─ Select<CentroidType> centroidType id="centroid-type"      (codes 1/2/3/5)
│   ├─ Checkbox         jeffreysPrior   id="jeffreys-prior"
│   ├─ Checkbox         classWeights    id="class-weights"
│   └─ Button           run             id="run-bootstrap"       (bound to viewModel.canRun())
├─ ProgressBar        progress         id="bootstrap-progress"   (determinate; trials done / total)
├─ Div                statsText        id="bootstrap-stats"      (full stats summary, §10.3)
├─ Graph              graphSC          id="sc-graph"             (SC distribution histogram, §10.5)
└─ Partition          partitionView    id="partition-view"       (best partition, live snapshots)
    └─ DownloadAnchor download         id="bootstrap-download"   (best partition → .partition, §18.5)
```

**Flow (MVVM, §1.6):** dedicated `BootstrapViewModel` implements `EventBus.EventBusListener` and owns all state as
`ValueSignal`s (data, uploadValid, running, canRun, progress, statsText, graphModel, partitionModel, resultAvailable,
canDownload) on a single-threaded virtual-thread executor, exactly like `MixtureViewModel`. `#run-bootstrap` click →
view calls `viewModel.setForm(buildForm())` then `viewModel.run()`; per-trial `BootstrapProgress` events advance the
ProgressBar (decision 5); `SearchBestPartition` snapshots refresh `#partition-view` live; completion sets the stats /
histogram / partition signals from the engine's `BootstrapResult` and flips `resultAvailable`/`canDownload` so
`#bootstrap-download` enables (content via `PartitionWriter.toBytes(bestPartition)`, disabled while running).
Failure posts `SearchError` → status text in `#bootstrap-stats`, *Run* re-enables.

### 10.5 EventBus events + SC histogram

The **engine produces** events (§1.2), the VM only listens (same pattern as `CumulativeClassifier`'s
`CumulativeProgress`):

- **New record `BootstrapProgress(String display, int trial, int totalTrials, double sc)`** in
  `binclass-algorithms/events`, posted after every trial. The VM sets the ProgressBar determinately to
  `trial / totalTrials` (10%+ granularity is unnecessary — one GLA pass per trial already outruns push granularity).
- Reuse `SearchBestPartition("bootstrap", PartitionResult(k, sc, k, null-ish scs, partition, bestCentroids))` for live
  partition snapshots; `SearchCompleted("bootstrap", …)` when all trials finish; `SearchError("bootstrap", message)` on
  failure.
- **Histogram translation** (replaces the old "SC distribution per k" note): a new
  `BootstrapViewTranslator.toHistogramModel(double[] scValues)` bins the collected SC values into **at most 10
  fixed-width bins** over `[min, max]` and emits `GraphPoint(binCentre, count)`; non-finite values are dropped; a
  degenerate range (all values equal) yields a single point. The result binds to the existing `Graph` component — no
  `binclass-components` change is needed because `binclass-graph` already reads `x-axis-title` / `y-axis-title`
  element attributes (the view sets them to `"SC"` / `"Trials"` via `getElement().setAttribute(...)`; the component's
  default line-chart titles remain untouched for every other display).
  The one addition the component does get is a **`show-minimum` toggle**: `binclass-graph` gains a
  `show-minimum` boolean property (default `true`, so every SC-vs-k display is unchanged) that suppresses the
  SC-curve affordances — the global-minimum knob, its crosshairs to both axes and the axis annotations, and the
  global-minimum fragment of the accessibility label — which carry no meaning for a histogram. The Java wrapper
  exposes `Graph.setShowMinimum(boolean)` / `isShowMinimum()` (pushing the element property); the bootstrap view
  calls `graphSC.setShowMinimum(false)` on its histogram graph.

### 10.6 Testing
- **Unit — `BootstrapParametersFormTest` (`binclass-ui`):** `toConfig()` maps `k = bootstrapK + 1`, trial count =
  `max(1, bootstrapSize)`, distance/centroid selects carry their codes, and `jeffreysPrior`/`classWeights` propagate;
  `isValid()` gates *Run* on `bootstrapK >= 1`, epsilon in (0, 0.5), `bootstrapI >= 0`.
- **Unit — `BootstrapEngineTest` (`binclass-algorithms`):** `BootstrapEngine.run` executes `numTrials` trials over k =
  K+1 clusters, copies the best partition **and its centroids**, computes the stats record (mean/std/min/max, trial-vs-SC
  correlation) identically to the C-equivalent analysis, and omits the resampling section when `resampleCount == 0`.
  The CLI `BootstrapCommandTest` is adjusted to assert the command delegates to the engine.
- **BrowserlessTests — `RouteBootstrapViewBrowserlessTest` (`binclass-ui`):** drive the upload and assert *Run* enables
  only when the two files parse and the form is valid; fabricate `BootstrapProgress` events and assert the ProgressBar
  signal and component value advance determinately (both, per the §5.6 pattern); fabricate a completed run and assert
  `#bootstrap-stats` shows the full summary, `#sc-graph` receives the histogram model, and `#partition-view` gets the
  best-partition model with `#bootstrap-download` enabled. (Graph / Partition rendering already covered in
  `binclass-components`.)

---

## 11. Display I — Centroid Manager (`CentroidCommand`)

> **Status:** built — `RouteCentroidView` (`@Route("centroids")`) renders the upload-driven params form (`#centroid-params` with a
> two-file `Upload`, the `-R` rounded checkbox and the *Run* button gated on `validatePartition()` + a clean partition parse), the
> JSoup-sanitized summary (`#centroid-summary`, carrying k, vector length and the rounded flag), the `DownloadAnchor`
> (`#centroids-download`, `CentroidWriter.toBytes`) and a stock Vaadin `Grid` (`#centroids-grid`) whose label column carries each
> class's dominant vector name as a cell tooltip followed by one `%.4f` probability column per bit.
> `CentroidViewModel` (synchronous, no EventBus) parses the partition at the shared header offsets, sizes
> `InfiniteCentroids(k, length)` from the first non-empty cluster, recomputes with `GLAEngine.recomputeCentroids(partition,
> centroids, rounded, partition.getNumberOfVectors())` and emits the row labels alongside the result. Covered by
> `CentroidViewModelTest` and `RouteCentroidViewBrowserlessTest`; no Playwright IT (confirmed).

Compute centroids from an existing `.partition` file (per-bit frequency average), optionally rounded. The CLI's
`CentroidCommand` derives both the partition (`<filebase>.partition`) and its header (`<filebase>.header`/`.hdr`) from a single
filebase; the UI mirrors this with a two-file `Upload`, exactly like §12/§15.

### 11.1 Algorithm entry point
- `GLAEngine.recomputeCentroids(partition, centroids, rounded, n)` + `InfiniteCentroids(k, length)`. Reads partition via
  `PartitionReader.readPartition(filebase)`, which internally calls `readHeader(filebase)` to obtain the vector offsets — a
  partition file alone is **not** self-describing; it needs a companion header file. The UI therefore uploads both files and
  parses them in memory with `PartitionReader.readPartition(content, vecOffs, idOffs, nameLen, length)`, mirroring §12/§15.
- `n` is the total number of vectors across all clusters (`partition.getNumberOfVectors()`) — the same denominator the CLI
  computes by summing `getClusterSize(i)` over all classes.
- `length` is the vector bit-length, taken from the first non-empty cluster (mirrors the CLI's `getVectorLength` helper and
  `RouteTreeViewViewModel.partitionVectorLength`).

### 11.2 Parameters → control
| Flag | Type | Control | Default |
|------|------|---------|---------|
| `-R` roundedCentroids | bool | `Checkbox` | false |

### 11.3 Upload & file matching
- **One `Upload`, two files.** A single Vaadin `Upload` (`id="centroids-uploader"`) with `setMaxFiles(2)` and accepted
  extensions `.partition`, `.header`, `.hdr`. It uses the existing `MultiFileMemoryBuffer` and the existing
  `validatePartition()` (already used by the tree display, §15) which returns a valid `UploadValidation` only when one
  `.partition` and one header are buffered; the reason is shown next to *Run* otherwise.
- **One shared header.** Mirrors §12/§15: the header is parsed once with `FormatParser.parseHeader(headerText)` and its offsets
  (`vecOffs`, `idOffs`, `nameLen`, `length`) drive parsing of the buffered partition lines via
  `PartitionReader.readPartition(content, vecOffs, idOffs, nameLen, length)`. No filebase string is needed — the partition's
  text comes straight from its buffered upload.
- **Files must match.** Before *Run* enables, the view requires one `.partition` and one header uploaded, and the partition must
  parse cleanly at those offsets with at least one class (`Class N` header) and at least one vector — the same checks §15 uses.
  A parse failure disables *Run* and surfaces an error **notification** (`Notification.show(...)`) naming which file failed and
  why (mirroring §12).

### 11.4 UI skeleton

```
RouteCentroidView extends VerticalLayout   (@Route("centroids"))
├─ HelpSupport.headerRow("centroids", "Centroid Manager")
├─ FormLayout paramsForm            id="centroid-params"
│   ├─ Upload           uploader       id="centroids-uploader"  (2 files: .partition + header)
│   ├─ Checkbox         rounded        id="rounded-centroids"   (-R; round centroids to 0/1)
│   └─ Button           run            id="run-centroids"       (bound to viewModel.canRun())
├─ Div          summaryText          id="centroid-summary"  (JSoup-sanitized; shows k, vector length, rounded flag)
├─ DownloadAnchor download           id="centroids-download" (centroids → .centroids via CentroidWriter.toBytes, §18.5)
└─ Grid centroidsGrid                 id="centroids-grid"    (probability table, Vaadin stock grid;
                                                              label column + k rows × length probability cells)
```

Notes: a simple probability table is enough here — use the stock `Grid` rather than the custom `Centroid`
web component (the web component exists for partition rendering; this display shows one centroid at a time).
If visual fidelity matters, reuse `Centroid` per row. The `DownloadAnchor` (§18.5) is disabled while no result exists and
enabled once centroids are computed; its content is built in memory via `CentroidWriter.toBytes(centroids)`.

**Grid layout (confirmed decisions):**
- **Leading class-label column.** The first column identifies each row's class (`"C" + i`, matching the `TreeBuilder` leaf
  naming used by `RouteTreeViewViewModel`). A per-row component renderer carries the class's **dominant vector name** —
  class-name → strain → one-based index fallback, the same chain as §12.5 / `AffinityMatrix.dominantName` — as a tooltip, so
  the label stays compact while hovering reveals which strain the centroid represents. The dominant name is computed from the
  partition that produced the centroids and kept alongside the `result` signal.
- **Probability cells to four decimals.** Each remaining column is one bit position; the cell text is the per-bit frequency
  average formatted `Locale.ROOT` `%.4f` (values lie in `[0,1]`, or exactly `0.0000`/`1.0000` when `-R` rounding is active).
- No Playwright IT is planned for this view (confirmed) — the DownloadAnchor's enabled-state and content producer are asserted
  in the BrowserlessTest instead; grid/matrix-style rendering of stock `Grid` needs no e2e coverage beyond that.

### 11.5 ViewModel + flow (synchronous, no EventBus)
- **`CentroidViewModel`.** A lightweight MVVM holder in `binclass-ui/.../tools/centroid/` with no `EventBusListener` and no
  background executor — `GLAEngine.recomputeCentroids` is fast enough to run on the UI thread, mirroring `CompareViewModel`
  (§12.6) and `RouteTreeViewViewModel` (§15). It exposes:
  - `ValueSignal<UploadValidation> uploadValid` — updated by the view after every upload; carries the `validatePartition()`
    outcome (valid flag + reason) that gates *Run*;
  - `Signal<Boolean> canRun()` — computed from `uploadValid` and a successful parse of the partition (≥1 class, ≥1 vector);
    bound to the *Run* button's enabled state;
  - `ValueSignal<InfiniteCentroids> result` — set synchronously by `run()` after recomputing centroids;
  - `ValueSignal<String> parseError` — set by `run()` when the parse fails; the view shows it as a `Notification`;
  - `ValueSignal<List<String>> rowLabels` — per-class labels (`"C" + i`) plus each class's dominant vector name (the
    class-name → strain → one-based index fallback chain reused from §12.5/`AffinityMatrix.dominantName`), kept alongside
    `result` so the grid's label column and tooltips update together;
  - `void run()` — reads the buffered files, builds the partition from the shared header offsets, computes
    `n = partition.getNumberOfVectors()`, allocates `new InfiniteCentroids(k, length)`, calls
    `GLAEngine.recomputeCentroids(partition, centroids, rounded, n)`, computes the dominant names, and updates the `result` /
    `rowLabels` signals;
  - `void reset()` — clears the buffers, unchecks `rounded`, and clears `result`, `rowLabels` and `parseError`.
- **Flow.** `#run-centroids` click → view calls `viewModel.run()`. The view binds the summary text, the grid's data provider
  (label column + `%.4f` probability cells) and the `DownloadAnchor`'s availability to the `result`/`rowLabels` signals via
  `Signal.effect`, so all update together when a result arrives. The summary text is JSoup-sanitized (Agents.md, §18.3) and
  carries `k` (class count), vector `length`, and the `rounded` flag state. The grid populates with one label column plus
  `k` rows × `length` columns of per-bit frequency averages formatted to four decimals in `[0,1]`.

### 11.6 Testing
- **Unit — `CentroidViewModelTest` (`binclass-ui`).** `canRun()` transitions from disabled (0/1/2 files, partition fails to
  parse) to enabled (one valid partition + header); `run()` produces `InfiniteCentroids` whose values match per-bit frequency
  averages; `rounded = true` rounds those averages to 0/1; `n` equals the total vector count across all clusters; `rowLabels`
  carries `"C" + i` plus the dominant name for each class.
- **BrowserlessTests — `RouteCentroidViewBrowserlessTest` (`binclass-ui`).** Drive the upload of two files and assert *Run*
  enables only when one `.partition` and one header are present; a partition that fails to parse with the shared header shows
  an error notification; fabricate a result and assert the grid populates with a label column plus `k × length` cells
  formatted `%.4f` in `[0,1]`, the summary text carries the expected values, and `#centroids-download` enables with the
  `CentroidWriter.toBytes` content producer. (Stock Vaadin `Grid`, not a custom component; no Playwright IT — confirmed.)

---

## 12. Display J — Compare Partitions (`CompareCommand`)

> **Status:** built. `RouteCompareView` is a `VerticalLayout` (`@Route("compare")`) with an upload-driven params form,
> a distance-text Div, and the extracted `ComparisonMatrix` component. Compute is synchronous (fast), so the model needs no
> EventBus wiring — the view binds directly to a result signal.

Build a contingency matrix between two partitions and compute the nearness distance. Unlike the classifier displays this
view takes **three** files at once — two partitions plus one shared header — rather than a single filebase, and it does not
run a background search.

### 12.1 Algorithm entry point
- `PartitionComparator.comparePartitions(p1, p2, printMode, exactMatches)` → `ComparisonResult(matrix, distance, printMode)` with `.renderMatrix()` / `.render()`. The matrix is indexed `matrix[p2 - 1][p1 - 1]` (P2 class × P1 class) and holds integer counts; `rows()` equals the larger cluster count of the two partitions (clamped at one), `columns()` likewise. In non-exact mode each vector is reassigned to the nearest centroid by Shannon codelength before matching (`match_partition()`); in exact mode (`-M`) each vector keeps its literal cluster index.

### 12.2 Parameters → control

| Flag | Type | Control | Default |
|------|------|---------|---------|
| `-M` exactMatchesOnly | bool | `Checkbox` | false |
| `-V` printMode | enum 1–3 | `Select` (1 nearness, 2 totalfreq, 3 partition) | 1 |

### 12.3 Upload & file matching
- **One `Upload`, three files.** A single Vaadin `Upload` (`id="compare-uploader"`) with `setMaxFiles(3)` and accepted extensions `.partition1`, `.partition2`, `.header`, `.hdr`. It uses the existing `MultiFileMemoryBuffer` (keeps each uploaded file by name in memory, no temp files) so all three are available together. After every file finishes the view re-validates; *Run* enables only when exactly **three** buffers are present — one ending in `partition1`, one ending in `partition2`, and one header (`.hdr`/`.header`).
- **One shared header for both partitions.** The CLI derives `<filebase>.partition1` / `.partition2` from a single `<filebase>.header`; the UI mirrors this by parsing the uploaded header **once** with `FormatParser.parseHeader(headerText)` and building *both* partitions from their own lines at those offsets via `PartitionReader.readPartition(content, vecOffs, idOffs, nameLen, length)`. No filebase string is needed — each partition's text comes straight from its buffered upload.
- **Files must match.** Before *Run* enables, the view requires:
  - exactly one `.partition1`, one `.partition2`, and one header uploaded (a dedicated `UploadValidation` reason is shown next to Run otherwise);
  - both partitions parse cleanly with at least one class (`Class N` header) and at least one vector;
  - both partitions report the same vector length — each parsed partition's `VectorSet.getVectorLength()` must equal the other (they share a header, so this only fails if one file is internally inconsistent). A mismatch disables *Run* with a reason such as *"partition1 has length 47 but partition2 has length 50"*.
- **Parse-error feedback.** Because both partitions must parse against the *same* header, a partition that fails to parse at those
  offsets (or reports a different vector length) surfaces an error **notification** (Vaadin `Notification.show(...)`) so the user
  gets immediate visual feedback that they selected the wrong files — distinct from merely disabling Run. The notification names
  which partition failed and why (e.g. *"partition2 does not parse with the shared header"*).
- **`validateCompare()`.** Add a three-file validation to `MultiFileMemoryBuffer` (it already owns the private `isHeader`/name helpers) returning an `UploadValidation(true, "")` only when one `partition1`, one `partition2`, and one header are buffered; reuse it for both the *Run* gate and the field-level reason. This keeps DRY with the existing two-file `validate()` used by the classifier displays.

### 12.4 UI skeleton

```
RouteCompareView extends VerticalLayout   (@Route("compare"))
├─ HelpSupport.headerRow("compare", "Compare Partitions")
├─ FormLayout paramsForm            id="compare-params"
│   ├─ Upload           uploader       id="compare-uploader"     (3 files: …partition1, …partition2, header)
│   ├─ Checkbox         exactMatches   id="exact-matches"        (-M; literal class index vs nearest-centroid)
│   ├─ Select           printMode      id="print-mode"           1/2/3
│   ├─ Button           run            id="run-compare"          (bound to viewModel.canRun())
│   └─ Button           newSearch      id="new-search"           (calls viewModel.reset())
├─ Div          distanceText         id="compare-distance"       (overall nearness distance only, four decimals)
└─ ComparisonMatrix matrixComponent  id="compare-matrix"         (contingency table, extracted component — see §12.5)
```

**Why `ComparisonMatrix` not a plain `Table`:** the contingency grid is dense and rectangular (`k2` rows × `k1` cols) with
row and column headers on both axes; an HTML `<table>` keeps cells aligned and reads as a real matrix. The component is
extracted into its own class (see §12.5) so it can be unit-tested in `binclass-components` and reused, rather than being
wired inline with `getBody().addRow()`. It renders plain HTML so it inherits nothing from the theme — style it in its own
CSS file imported via `@StyleSheet`.

### 12.5 ComparisonMatrix component (`org.binclass.ui.tools.comparison.ComparisonMatrix`)
- **Location & shape.** Lives in the `binclass-ui` module (not `binclass-components`) — the matrix is used only by this view, so
  it stays close to `RouteCompareView` in a dedicated comparison package `org.binclass.ui.tools.comparison`. It extends `Table`,
  sets id `"compare-matrix"` and the CSS hook `comparison-matrix`, and exposes:
  ```java
  public ComparisonMatrix();
  // Renders the contingency grid, clearing any previous content.
  public void render(ComparisonResult result,
          @Nullable Partition partition1, @Nullable Partition partition2);
  ```
- **Axis ordering (diagonal concentration).** Rows are P2 classes (`result.rows()`) and columns are P1 classes
  (`result.columns()`). Before rendering the grid is reordered so the largest counts cluster near the main diagonal: each row
  and column is permuted by a deterministic greedy pass that aligns a class's strongest cross-class partner with it, so dense
  cells sit close to the identity line instead of scattering. The ordering is deterministic so tests can assert exact cell
  positions.
- **Compact numeric headers + tooltips.** Each axis header shows only the class number (P1 classes `1..k1` across the top; P2
  classes down the left label column). The dominant vector name of each class — class-name → strain → one-based index fallback,
  reused from `AffinityMatrix.dominantName` — is carried as a tooltip (`title` attribute) on both the header cells and the row
  label cells, so headers stay compact while hovering reveals the class name. The corner cell stays empty.
- **Heat-map colouring.** Like the affinity matrix, every non-zero data cell gets an inline `background-color` interpolated
  across the same green/orange/red anchors (`#a0f0a0` → `#f0f0a0` → `#f0a0a0`) scaled to the observed **count** range (integer
  cells) rather than distance. Zero-count cells are left empty — no background colour and no text — so sparse cells read as blank
  space. The min/max used for scaling are scanned over non-zero off-diagonal cells only, so a zero cell never skews the scale;
  when the range collapses every value maps to the midpoint colour.
- **Diagonal.** Where row index equals column index (`p1 == p2`) the cell is marked `matrix-diagonal` and shown as a dashed outline
  (self-pair) so the identity line reads across the rectangular grid. Off-diagonal cells carry `matrix-cell`; labels carry
  `matrix-label`; headers carry `matrix-header-cell`/`matrix-corner` — the same hooks reused in a new `comparisonmatrix.css`
  imported via `@StyleSheet("/comparisonmatrix.css")` on the component.
- **No stringifying.** The component reads the structured `ComparisonResult(matrix, …)` directly (`result.matrix()`,
  `result.rows()`, `result.columns()`) rather than parsing `render()` — the distance text below is where the rendered string
  lives.

### 12.6 ViewModel + flow (synchronous, no EventBus)
- **`CompareViewModel`.** A lightweight MVVM holder in `binclass-ui/.../tools/compare/` with no `EventBusListener` and no
  background executor — `PartitionComparator.comparePartitions` is fast enough to run on the UI thread. It exposes:
  - `ValueSignal<UploadValidation> uploadValid` — updated by the view after every upload; carries the `validateCompare()`
    outcome (valid flag + human-readable reason) that gates *Run* and explains why it is disabled;
  - `Signal<Boolean> canRun()` — computed from `uploadValid`, `printMode ∈ {1,2,3}`, and a successful parse of both
    partitions (≥1 class, ≥1 vector, equal vector lengths); bound to the *Run* button's enabled state;
  - `ValueSignal<ComparisonResult> result` — set synchronously by `run()` after calling `PartitionComparator.comparePartitions`
    on the two parsed partitions with the form's `printMode` and `exactMatches`;
  - `ValueSignal<String> parseError` — set by `run()` when the shared-header parse fails; the view shows it as a
    `Notification` (mirroring §12.3's parse-error feedback);
  - `Partition partition1()` / `Partition partition2()` — the most recently parsed partitions, kept so the view can feed
    them to `ComparisonMatrix.render(...)` for the dominant-name tooltips;
  - `void run()` — reads the buffered files, builds both partitions from the shared header offsets, computes the result, and
    updates the `result` signal so the view re-renders;
  - `void reset()` — clears the buffers, restores `printMode = 1` / `exactMatches = false`, and clears `result` and
    `parseError`; wired as the *New search* action.
- **Flow.** `#run-compare` click → view calls `viewModel.run()`. The view binds `distanceText` text and the matrix component's
  `render(...)` to the `result` signal via `Signal.effect`, so both update together when a result arrives; `render(null, null,
  null)` clears both when there is no result. On *New search* (`#new-search`) the view calls `viewModel.reset()`, clearing the
  buffers and restoring the form.
- **Distance text (`#compare-distance`).** Shows only the overall nearness distance formatted to four decimals
  (`Overall distance = %.4f`). Cluster-to-cluster detail already lives in the contingency matrix below, so the full rendered
  report (`ComparisonResult.render()`) is not repeated here.

### 12.7 Testing
- **Unit — `CompareViewModelTest` (`binclass-ui`).** Form → result mapping: `printMode` and `exactMatches` propagate into the
  produced `ComparisonResult`; `canRun()` transitions from disabled (0/2 files, length mismatch) to enabled (3 valid files);
  matrix indexing (`matrix[p2-1][p1-1]`) and distance value match CLI output on a small partition pair.
- **Unit — `ComparisonMatrixTest` (`binclass-ui`).** `render(...)` builds the correct number of rows/columns, reorders axes so
  the largest counts cluster near the diagonal, leaves zero cells empty with no background colour, marks the diagonal, and carries
  each class's dominant name as a tooltip. (HTML `<table>` via `Table`, styled in its own CSS — a custom component, not stock
  `Grid`.)
- **BrowserlessTests — `RouteCompareViewBrowserlessTest` (`binclass-ui`).** Drive the upload of three files and assert *Run*
  enables only when one `partition1`, one `partition2`, and one header are present; a partition that fails to parse with the
  shared header shows an error notification; fabricate a `ComparisonResult` (or call
  `PartitionComparator.comparePartitions` on small partitions) and assert `#compare-distance` shows only the overall distance
  and `#compare-matrix` populates with the right rows/columns. Assert *New search* clears the form.
- **Playwright IT — `CompareViewIT` (`binclass-ui`).** Every control renders (exact-matches checkbox, print-mode select); a real
  run shows the distance text and the contingency matrix; uploading two files or mismatched lengths disables *Run* with the
  expected reason. (Matrix rendering covered by `ComparisonMatrixTest`; Playwright IT confirms end-to-end wiring.)

---

## 13. Display K — Function Plot / SC vs k (`FunctionCommand`)

> **Status:** built — `RouteFunctionView` (`@Route("function")`) renders an upload-driven params form (`#function-params` with a
> three-file `Upload`, the `-w` class-weights checkbox and a `-f` distance-type select seeded to code 5), a determinate progress
> bar and status text, **one `Graph` per measure** (SC uniform, SC Jeffreys, Shannon entropy, codelength — ids
> `graph-sc-uniform`/`graph-sc-jeffreys`/`graph-shannon`/`graph-codelength`) inside a responsive CSS Grid `Div`
> (`#function-graphs`, rules in `styles.css`: one per row on narrow screens, two per row on wide ones), a
> JSoup-sanitized table (`#function-table`) and a `DownloadAnchor` (`#function-download`) that streams the raw table as
> CSV via OpenCSV. `FunctionViewModel` runs `InfoFunctions.calculateFunctionValues` (a new structured-result overload — the
> view never parses the rendered String) on a single-threaded executor and reacts to the new `FunctionProgress` /
> `FunctionCompleted` / `FunctionError` EventBus events; `MultiFileMemoryBuffer.validateFunction()` gates *Run* on one
> `.centroids` + one header + one data file. Covered by `InfoFunctionsTest`, `FunctionViewModelTest` and
> `RouteFunctionViewBrowserlessTest`.

Render SC (and Shannon entropy) as a function of k from a `.centroids` file. Naturally reuses the `Graph`
component; this display is the consumer that feeds it.

### 13.1 Algorithm entry point
- `InfoFunctions.calculateFunctions(records, vectors, distanceType, classWeights)` → String table. Reads centroids via `CentroidReader.loadAll(ctrfile)` and vectors from a data file. The CLI derives all three inputs from a single `<filebase>` (`<filebase>.centroids`, `<filebase>.header`/`.hdr`, `<filebase>.data`/`.dat`).

### 13.2 Parameters → control

| Flag | Type | Control | Default |
|------|------|---------|---------|
| `-w` classWeights | bool | `Checkbox` | false |
| `-f` distanceType | enum | `Select` (default 5) | 5 |

### 13.3 Upload & file matching
- **One `Upload`, three files.** A single Vaadin `Upload` (`id="function-uploader"`) with `setMaxFiles(3)` and accepted extensions `.centroids`, `.header`, `.hdr`, `.data`, `.dat`. It uses the existing `MultiFileMemoryBuffer` so all three are available together in memory. After every file finishes the view re-validates; *Run* enables only when exactly **three** buffers are present — one centroid log (`.centroids`), one header (`.header`/`.hdr`), and one data file (`.data`/`.dat`).
- **One shared header.** Mirrors §12/§3: the uploaded header is parsed once with `FormatParser.parseHeader(headerText)`; its offsets (`vecoffs`, `length`, …) drive parsing of the buffered data lines into a `VectorSet` (reuse `DataLoader.parseDataLine`). The centroid log is parsed independently by `CentroidReader.loadAll` — for in-memory use parse the buffered `.centroids` text directly (an overload taking the content string, or write to a temp file) so no filebase path is needed.
- **Files must match.** Before *Run* enables, the view requires exactly one of each file type; both the data file and the centroid log must be internally consistent with the shared header — the data vectors parse at the header offsets and every centroid record declares a positive cluster count `k` and vector length `d` equal to the header's declared length. A mismatch disables *Run* (and shows an error notification, mirroring §12) so the user gets feedback that they selected the wrong files.

### 13.4 UI skeleton

```
RouteFunctionView extends VerticalLayout   (@Route("function"))
├─ FormLayout paramsForm            id="function-params"
│   ├─ Upload           uploader       id="function-uploader"     (3 files: …centroids, …header, …data)
│   ├─ Checkbox         classWeights   id="class-weights"
│   └─ Select           distanceType   id="distance-type"          default 5
├─ Graph graphSC                        id="sc-graph"        (SC vs k)
└─ Div          tableText              id="function-table"    (JSoup-sanitized raw output)
```

**Why `Upload` not `TextField`:** the view needs three related files (centroid log, header, data) rather than a single
filebase string; an `Upload` keeps them together in memory via `MultiFileMemoryBuffer` and validates the set before *Run*
enables. The params form is otherwise unchanged from the skeleton.

### 13.6 Testing
- **Unit:** `calculateFunctions` produces expected rows for a small centroid set (drive it directly with parsed records + vectors).
- **BrowserlessTests — `RouteFunctionViewBrowserlessTest` (`binclass-ui`).** Drive the upload of three files and assert *Run*
enables only when one `.centroids`, one header, and one data file are present; a file that fails to parse with the shared
header disables *Run* (and shows an error notification); fabricate function output and assert the graph accumulates points and
table text updates. (Graph rendering already covered in `binclass-components`.)

---

## 14. Display L — Data Generator (`GenerateCommand`)

> **Status:** built — `RouteGenerateView` (`@Route("generate")`) renders the upload-driven params form (`#generate-params` with a
> two-file `Upload` (`#generate-uploader`, exactly like §11/§15), the `#vecs-to-gen` vector-count `IntegerField` [1, 10000], the
> `#unique-vectors` checkbox and the `#data-gen-type` `RadioButtonGroup` (RAND/MARKOV/BERN)), the JSoup-sanitized summary
> (`#generate-summary`), the `DownloadAnchor` (`#generate-download`, streaming `VectorWriter.writeAligned` — rows aligned with the uploaded header, name | id | contiguous bit strip — as `generated.dat`)
> and the lazy preview `Grid` (`#generate-preview`, lazy `BackEndDataProvider`, name | id | vector columns, one `Vector`
> component per row). `GenerateViewModel` (synchronous, no EventBus — mirrors `CentroidViewModel`) dispatches to
> `DataGenerator.vectorGen`/`markovGen`/`bernoulliGen` (BERN wrapping the reference in a single-cluster `new Partition(1)`),
> passing the new `uniqueVectors` flag through to all three overloads so the CLI's `-u` option now changes the CLI output too.
> Covered by `GenerateViewModelTest` and `RouteGenerateViewBrowserlessTest`; no Playwright IT (confirmed).

Produce synthetic binary vectors (RAND / MARKOV / BERN) from the reference data. Output feeds other displays. The CLI's
`GenerateCommand` derives the header/data pair from a single `<filebase>`; the UI mirrors this with a two-file `Upload`,
exactly like §11/§15.

### 14.1 Algorithm entry point
- `DataGenerator.vectorGen(vectorSet, n)` (RAND), `.markovGen(vectorSet, n)` (MARKOV), `.bernoulliGen(partition, n)` (BERN).
  The CLI wraps the reference `VectorSet` in a single-cluster `new Partition(1)` for BERN — the UI does the same (§14.3).
  Mirroring `gendat.c`'s `bv_set_name`/`bv_set_id` calls, every generated vector is stamped with its generator's label
  (`RAND VECT` / `MARC PROC` / `BERN DATA`) and a zero-padded sequential id (`00001`, `00002`, …) so the rows carry real
  naming metadata for the grid columns and the download file.
- `VectorWriter.writeAligned(BinaryVector[], FormatParser.Header)` renders the full file text in memory: one row per vector
  with the class name left-justified up to the header's id offset, the id left-justified up to the binary offset and the
  bit strip as one contiguous digit sequence — the same layout `pic_write_bv()` produces and the shared readers parse, so
  the generated file works as input elsewhere with the same header. No temp files. **Already unit-tested** in
  `VectorWriterTest` (padding, truncation and empty-input cases); §14.6 does not repeat those assertions (DRY, Agents.md).
  (`VectorWriter.writeWithHeader` remains for the CLI `-o` path.)

### 14.2 Parameters → control

| Flag | Type | Control | Default / validation |
|------|------|---------|----------------------|
| `-v` vecsToGen | int | `IntegerField` | **required**, `min=1`, `max=10000` |
| `-u` uniqueVectors | bool | `Checkbox` | false — **algorithm support lands with this display** (see below) |
| `-G` dataGenType | enum 1–3 | `RadioButtonGroup` (RAND/MARKOV/BERN) | 1 |

- **`-u` uniqueVectors — algorithm gap to close.** The CLI currently parses `-u` but only logs it: none of the three
  `DataGenerator` methods accepts the flag, so `DataGeneratorTest` covers no uniqueness behaviour. Per the resolved decision,
  algorithm **and** CLI are fixed together: add a `uniqueVectors` parameter (overloads keeping the existing signatures) to
  `vectorGen`/`markovGen`/`bernoulliGen` that drops duplicate vectors before returning (equality by bit content), post-filter
  only up to the requested `n`, and pass the flag from `GenerateCommand` so `-u` finally changes output. The UI checkbox then
  maps straight onto that parameter; no ViewModel-side deduplication is needed (keeps CLI and UI DRY).
- The raw field values are held by a dedicated immutable record mirroring `BootstrapParametersForm`/`MixtureParametersForm`:

```
record GenerateParametersForm(int vecsToGen, boolean uniqueVectors, int dataGenType) {
    boolean isValid();   // vecsToGen in [1, 10000] && dataGenType in {1,2,3}
}
```

The CLI-only `-o` output flag is replaced by the download control (§14.3/§18.5) and has no UI counterpart.

### 14.3 Upload & file matching
- **One `Upload`, reference input(s).** A single Vaadin `Upload` (`id="generate-uploader"`) with `setMaxFiles(2)` and accepted extensions `.header`, `.hdr`, `.data`, `.dat`. It uses the existing `MultiFileMemoryBuffer` and the **existing** two-file `validate()` (one header + one data — the same gate §3/§9 use) so the reason is shown next to *Run* otherwise.
- **One shared header.** Mirrors §10.0 decision 2 / §12: the uploaded header and data lines are parsed with the existing
  `UploadedDataLoader.load(headerContent, dataLines)` (the shared in-memory loader — the UI counterpart of the CLI
  `DataLoader`; §14.3 does **not** call `DataLoader.parseDataLine` directly). The reference set feeds RAND/MARKOV directly;
  BERN wraps it in a single-cluster `Partition(1)` internally, exactly as the CLI does.
- **Files must match.** Before *Run* enables, the view requires exactly one header and one data file uploaded (≥1 parsed
  vector — an empty reference set makes `vectorGen`/`markovGen` return an empty `VectorSet`, so *Run* stays disabled rather
  than producing nothing). A parse failure disables *Run* and shows an error **notification** (mirroring §12/§13) naming
  which file failed and why.
- **Generated data for downloading.** On *Run* the view builds a `VectorSet` from the chosen generator (each vector already
  stamped with the generator's name label and sequential id), then renders the full file text in memory with
  `VectorWriter.writeAligned(vectors, header)` against the **uploaded reference header** — the same column offsets the input
  data uses, so the `.dat` can be uploaded again as input elsewhere — no temp files. A download control (see §18.5) streams
  that string as a `.dat` file; disable it while generating, enable once data exists.

### 14.4 UI skeleton

```
RouteGenerateView extends VerticalLayout   (@Route("generate"))
├─ HelpSupport.headerRow("generate", "Data Generator")
├─ FormLayout paramsForm            id="generate-params"
│   ├─ Upload           uploader       id="generate-uploader"     (2 files: header + data)
│   ├─ IntegerField     vecsToGen    id="vecs-to-gen"             (required, 1–10000)
│   ├─ Checkbox         uniqueVectors id="unique-vectors"          (-u; drop duplicate vectors)
│   ├─ RadioButtonGroup dataGenType  id="data-gen-type"            1/2/3
│   ├─ Button           run            id="run-generate"           (bound to viewModel.canRun())
│   └─ Button           newSearch      id="new-search"             (calls viewModel.reset())
├─ Div          summaryText          id="generate-summary"   (JSoup-sanitized; generator type, count, length)
├─ DownloadAnchor downloadData       id="generate-download"   (.dat via VectorWriter.writeAligned, §18.5)
└─ Grid vectorsGrid                   id="generate-preview"   (ALL generated vectors; lazy loading;
                                                              columns: name | id | vector via Vector component)
```

**Why `Upload` not `TextField`:** the generator needs a header/data reference pair in memory rather than a single filebase
string; an `Upload` keeps them together via `MultiFileMemoryBuffer` and validates the set before *Run* enables. The params
form is otherwise unchanged from the skeleton.

**Preview grid (confirmed decisions):**
- **All generated vectors, no cap.** The stock `Grid` uses a lazy data adapter — Vaadin fetches rows on demand, so large
  generations (up to 10000 vectors × 47+ bits) stay efficient without rendering every row eagerly.
- **Three columns: name | id | vector.** `name` and `id` carry the generator label and sequential id stamped onto every
  generated vector by `DataGenerator` (§14.1); the `vector` column renders bits **graphically** with a component renderer
  that creates one `org.binclass.components.partition.Vector` per row (`setBits(bv.getEl())`, name/identifier pushed for the
  tooltip, no rounded centroid / distance highlighting for synthetic data).
- The grid is enabled once a result exists and cleared on *New search*.

### 14.5 ViewModel + flow (synchronous, no EventBus)
- **`GenerateViewModel`.** A lightweight MVVM holder in `binclass-ui/.../tools/generate/` with no `EventBusListener` and no
  background executor — the generators are fast enough to run on the UI thread, mirroring `CentroidViewModel` (§11.5) and
  `CompareViewModel` (§12.6). It exposes:
  - `ValueSignal<UploadValidation> uploadValid` — updated by the view after every upload; carries the two-file `validate()`
    outcome (valid flag + reason) that gates *Run*;
  - `Signal<Boolean> canRun()` — computed from `uploadValid`, a parsed reference set with ≥1 vector, and
    `GenerateParametersForm.isValid()` (`vecsToGen` in `[1, 10000]`, `dataGenType ∈ {1,2,3}`); bound to *Run*;
  - `ValueSignal<VectorSet> result` and `ValueSignal<String> summary` — set synchronously by `run()`; the summary text is
    the JSoup-sanitized line *"Generator: <RAND|MARKOV|BERN> — Generated <n> vectors of length <l>"* (confirmed content);
  - `ValueSignal<String> parseError` — set by `run()` when the shared-header parse fails; the view shows it as a
    `Notification`;
  - `void run()` — reads the buffered files, builds the reference `VectorSet` via `UploadedDataLoader.load`, wraps it in a
    single-cluster `Partition(1)` for BERN, dispatches to `vectorGen`/`markovGen`/`bernoulliGen` with the `uniqueVectors`
    flag, converts the result to `int[][]` for the download producer, and updates `result`/`summary`;
  - `void reset()` — clears the buffers, restores defaults (`dataGenType = 1`, `uniqueVectors = false`), and clears
    `result`, `summary` and `parseError`.
- **Flow.** `#run-generate` click → view calls `viewModel.run()`. The view binds the summary text, the preview grid's lazy
  data adapter and the `#generate-download` `DownloadAnchor`'s content/availability to the `result`/`summary` signals via
  `Signal.effect`, so all update together when a result arrives. On *New search* (`#new-search`) the view calls
  `viewModel.reset()`.

### 14.6 Testing
- **Unit — `GenerateViewModelTest` (`binclass-ui`).** `canRun()` transitions from disabled (0/1/2 files, empty reference set,
  `vecsToGen` out of `[1, 10000]`, bad `dataGenType`) to enabled (valid pair + valid form); `run()` dispatches to the right
  generator per `dataGenType` (BEM wraps the reference set in `Partition(1)`); `uniqueVectors` is passed through and removes
  duplicates; the summary text carries generator type, count and length; `reset()` clears everything.
- **Unit — algorithm/CLI gap (`binclass-algorithms` + `binclass-cli`).** Extended `DataGeneratorTest` cases prove the new
  `uniqueVectors` parameter drops duplicate vectors for all three generators (and the existing no-arg signatures are
  unchanged); `GenerateCommandTest` asserts `-u` now reaches the generator call instead of being log-only.
- **BrowserlessTests — `RouteGenerateViewBrowserlessTest` (`binclass-ui`).** Drive the upload of a header/data pair and assert *Run*
  enables only when both are present; a file that fails to parse with the shared header disables *Run* (and shows an error
  notification); set `vecsToGen`/generator type and assert the preview grid populates with the expected rows (name/id/vector
  columns carrying the stamped `RAND VECT`/`00001` metadata), the summary text carries the expected values, and
  `#generate-download` enables. Assert *New search* clears the form. (Stock Vaadin `Grid`; no Playwright IT — confirmed.
  The aligned-row format itself is covered by `VectorWriterTest.writeAligned*` — not repeated, DRY.)

---

## 15. Display M — Tree / Dendrogram (`TreeCommand`)

> **Status:** built — `RouteTreeView` renders an upload-driven parameter form (`.partition` + shared header, `useHellinger`
> select, `jeffreysPrior` checkbox) with a *Run* button that builds the dendrogram **synchronously** through
> `RouteTreeViewViewModel`; the `Tree` component re-renders from the VM's tree-model signal. No EventBus wiring or background
> search is needed — centroids are recomputed in memory and `TreeBuilder.makeTreePnn`/`makeTreePnn2` run on the UI thread,
> as described below.

Build a hierarchical dendrogram from a partition (or by classifying raw vectors when none exists). Reuses the
existing `Tree` web component and `TreeModel`.

### 15.1 Algorithm entry point
- With partition: `TreeBuilder.makeTreePnn(partition, centroids, jeffreysPrior)` / `makeTreePnn2(...)` (Hellinger vs class-nearness). Reads partition via `ReportCommand.readPartition` fallback; else classify each vector into its own cluster.

### 15.2 Parameters → control

| Flag | Type | Control | Default |
|------|------|---------|---------|
| `-H` useHellinger | enum 1/2/4 | `Select` | 0 (class-nearness) |
| `-J` jeffreysPrior | bool | `Checkbox` | false |

### 15.3 Upload & file matching
- **One `Upload`, two files.** A single Vaadin `Upload` (`id="tree-uploader"`) with `setMaxFiles(2)` and accepted extensions `.partition`, `.header`, `.hdr`. It uses the existing `MultiFileMemoryBuffer` so both buffers are available together in memory. After every file finishes the view re-validates; *Run* enables only when exactly **two** buffers are present — one partition (`.partition`) and one header (`.header`/`.hdr`).
- **One shared header.** Mirrors §12/§4: the uploaded header is parsed once with `FormatParser.parseHeader(headerText)` and its offsets (`vecoffs`, `idOffs`, `nameLen`, `length`) drive parsing of the buffered partition lines via `PartitionReader.readPartition(content, vecOffs, idOffs, nameLen, length)`. No filebase string is needed — the partition's text comes straight from its buffered upload.
- **Files must match.** Before *Run* enables, the view requires exactly one `.partition` and one header uploaded; the partition parses cleanly at the shared offsets (≥1 class header and ≥1 vector). A mismatch disables *Run* (and shows an error notification, mirroring §12/§13) so the user gets feedback that they selected the wrong files.
- **Centroids recomputed in-memory.** On *Run*, centroids are sized to `partition.size()` × `vectorLength` (taken from a parsed element via `getElements(i).getVectorLength()`) and recomputed with `GLAEngine.recomputeCentroids(partition, centroids, false, n)` so the PNN distance operates on real data; then `TreeBuilder.makeTreePnn(partition, centroids, jeffreysPrior)` (or `makeTreePnn2(...)` for Hellinger) builds the dendrogram. The partition already carries its vectors, so no separate data file is needed — unlike §14 which takes a header/data pair.

### 15.4 UI skeleton

```
RouteTreeView extends VerticalLayout   (@Route("tree"))
├─ FormLayout paramsForm            id="tree-params"
│   ├─ Upload           uploader       id="tree-uploader"        (2 files: partition + header)
│   ├─ Select           useHellinger id="use-hellinger"      0/1/2/4
│   ├─ Checkbox         jeffreysPrior id="jeffreys-prior"
│   └─ Button           run          id="run-tree"
├─ Scroller treeScroller              id="tree-scroller"     (scroll container)
└─ Tree dendrogram                    id="dendrogram"        (Tree component)
```

**Why `Upload` not `TextField`:** the view needs a partition file and its shared header in memory rather than a single
filebase string; an `Upload` keeps them together via `MultiFileMemoryBuffer`, parses the partition at the header offsets, and
validates both before *Run* enables. The params form is otherwise unchanged from the skeleton.

### 15.6 Testing
- **Unit:** translation flattens `TreeNode` into indexed `TreeModel`; leaf names = most-common strain; joint sizes summed.
- **BrowserlessTests — `RouteTreeViewBrowserlessTest` (`binclass-ui`).** Drive the upload of a partition + header pair and assert *Run*
enables only when both are present; a file that fails to parse with the shared header disables *Run* (and shows an error
notification); fabricate a tree model and assert the dendrogram view updates when fabricated events arrive. (Tree web component
SVG rendering already covered in `binclass-components`.)

---

## 16. Display N — Cut / Interval Analysis (`CutCommand`)

> **Status:** built — `RouteCutView` renders an upload-driven parameter form (two `.partition` files + shared header, a
> `CutStrategy` select replacing the three mutually-exclusive strategy flags, stability/interval kstart fields, delta) with a
> *Run* button that intersects the two uploaded partitions **synchronously** through `CutViewModel`; a summary Div, the
> resulting `Partition` view and a `DownloadAnchor` for the intersection result re-render from the VM's result signal.

Trim/partition via interval intersection strategies (relative/minimal/maximal/stability). Reuses `Partition`.

### 16.1 Algorithm entry point
- Dispatch on the two uploaded partitions: `CutEngine.simpleIntersection(p1, p2)` (relative/stability), `minimalIntersection(p1, p2)` (minimal cut), `maximalIntersection(p1, p2)` (maximal cut), or `minimalInterval(...)` (standard). Unlike the CLI path — which *generates* two partitions internally from a `VectorSet` before intersecting — this view intersects the **two user-provided** partitions directly. The result is a new intersection partition.

### 16.2 Parameters → control

| Flag | Type | Control | Default |
|------|------|---------|---------|
| `-r` relativeInt | bool | `Checkbox` | — |
| `-s` minimalInt | bool | `Checkbox` | — |
| `-m` maximalInt | bool | `Checkbox` | — |
| `-A` analyseStab | bool | `Checkbox` (+ kstart) | — |
| `-a` analyseInt | bool | `Checkbox` (+ kstart) | — |
| `-D`/`-d` delta | double | `NumberField` | 0 |

### 16.3 Upload & file matching
- **One `Upload`, three files.** A single Vaadin `Upload` (`id="cut-uploader"`) with `setMaxFiles(3)` and accepted extensions `.partition1`, `.partition2`, `.header`, `.hdr`. It uses the existing `MultiFileMemoryBuffer` so all three buffers are available together in memory — mirroring §12. After every file finishes the view re-validates; *Run* enables only when exactly **three** buffers are present — one ending in `partition1`, one ending in `partition2`, and one header (`.hdr`/`.header`).
- **One shared header for both partitions.** Mirrors §12: the uploaded header is parsed once with `FormatParser.parseHeader(headerText)` and *both* partitions are built from their own lines at those offsets via `PartitionReader.readPartition(content, vecOffs, idOffs, nameLen, length)`. No filebase string is needed — each partition's text comes straight from its buffered upload.
- **Files must match.** Before *Run* enables, the view requires exactly one `.partition1`, one `.partition2`, and one header uploaded; both parse cleanly at the shared offsets (≥1 class header and ≥1 vector per partition). A mismatch disables *Run* (and shows an error notification, mirroring §12/§13) so the user gets feedback that they selected the wrong files.
- **Intersection result for downloading.** On *Run*, the view dispatches to `CutEngine.simpleIntersection` / `minimalIntersection` / `maximalIntersection` / `minimalInterval(...)` based on the flags, producing a new intersection partition. That partition is serialized in memory with `PartitionWriter.toBytes(result)` and streamed as a `.partition` file via a download control (see §18.5); disable it while running, enable once the result exists.

### 16.4 UI skeleton

```
RouteCutView extends VerticalLayout   (@Route("cut"))
├─ FormLayout paramsForm            id="cut-params"
│   ├─ Upload           uploader       id="cut-uploader"        (3 files: …partition1, …partition2, header)
│   ├─ Checkbox         relativeInt  id="relative-int"
│   ├─ Checkbox         minimalInt   id="minimal-int"
│   ├─ Checkbox         maximalInt   id="maximal-int"
│   ├─ Checkbox         analyseStab  id="analyse-stab"
│   ├─ IntegerField     kStart1      id="kstart-1"
│   ├─ Checkbox         analyseInt   id="analyse-int"
│   ├─ IntegerField     kStart2      id="kstart-2"
│   ├─ NumberField      delta        id="delta"
│   └─ Button           run          id="run-cut"
├─ Div          summaryText          id="cut-summary"       (JSoup-sanitized)
├─ DownloadAnchor downloadResult    id="cut-download"         (.partition via PartitionWriter.toBytes)
└─ Partition partitionView            id="partition-view"    (resulting partition)
```

**Why `Upload` not `TextField`:** the cut operation intersects **two** user partitions plus one shared header rather than a single filebase string; an `Upload` keeps them together via `MultiFileMemoryBuffer`, parses both at the header offsets, and validates all three before *Run* enables — exactly like §12. The params form is otherwise unchanged from the skeleton.

### 16.6 Testing
- **Unit:** each strategy branch returns a valid partition; intersection reduces cluster count as expected (drive `CutEngine.*` directly on two small partitions).
- **BrowserlessTests — `RouteCutViewBrowserlessTest` (`binclass-ui`).** Drive the upload of three files and assert *Run*
enables only when one `partition1`, one `partition2`, and one header are present; a partition that fails to parse with the
shared header disables *Run* (and shows an error notification); fabricate an intersection result and assert the partition tab
receives it and the download control becomes enabled. (Partition rendering already covered in `binclass-components`.)

---

## 17. Embedded — Report Generation (`ReportCommand`, no separate display)

> **Status:** built — `ReportComponent` (with `FrequencyTable`, `ClassInfoComponent` and the extracted `AffinityMatrix`)
> exists in `binclass-components`, and `ReportTab.bind(report, partitionSignal)` reconstructs an algorithm `Partition` from
> the bound view-model signal and feeds it to the component. A Report tab is embedded in GLA (`report-component-gla`),
> Local Search (`report-component-localsearch`), Cumulative (`report-component-cumulative`), Semi-Cumulative
> (`report-component-sclassify`), Fast Classify (`report-component-fclassify`) and Mixture
> (`report-component-mixture`); Cut does not currently embed one.

Per the request, *report* is not a top-level SideNav item. Its output (frequency tables, class-nearness
matrix, summary stats) belongs to whichever classifier produced the partition. Provide a **Report tab** on the
classifier displays that share a partition (GLA Search, Local Search, Cumulative, Semi-Cumulative, Fast Classify,
Mixture; Cut still pending).

### 17.1 Algorithm entry point
- `ReportOptions` is a record whose boolean fields map to the four flags in §17.2; it exposes `showTotalFrequencies()`, `showPerClassFrequencies()` and `showNearness()` (plus a `DEFAULT`). Pass one into `ReportGenerator.generateReport(partition, centroids, ReportOptions)` → String.
- Recompute centroids via `GLAEngine.recomputeCentroids`.

### 17.2 Parameters → control (per display's Report tab)

| Flag | Type | Control | Default |
|------|------|---------|---------|
| `-d` printDigits | bool | not exposed — the digit rows are always rendered; their visibility follows opening/closing the Details sections | true (fixed) |
| `-a` affinityMatrix | bool | not exposed — the matrix keeps its raw distances; visibility follows opening/closing the Details sections | false (fixed) |
| `-h` useHellinger | bool | Vaadin's `Switch` component (`com.vaadin.flow.component.checkbox.Switch`, `<vaadin-switch>`, `id="use-hellinger"`) inside the CLASS NEARNESS MATRIX details section; toggling it regenerates the report without closing the open Details panel | false |
| `-p` reportParams | int bitmask | not exposed — no params field; every section renders and is collapsed/expanded via its Details header | 0 (all) |

### 17.4 Report component (reused across classifier displays)

Per your request, report is implemented as a **component** that each classifier display embeds in its own
Report tab — not inline markup copied per view. The component owns the one exposed flag (`-h`) and renders
structured output; a display just adds one instance to its `TabSheet`.

```
ReportComponent (extends VerticalLayout)
id="report-component"
└─ VerticalLayout reportBody   id="report-body"
    ├─ H3         header        id="report-header"
    ├─ Details    TOTAL FREQUENCIES (persistent component; open state survives regeneration)
    │   └─ FrequencyTable (one column per bit, metric rows)
    ├─ Details    LIST OF CLASSES
    │   └─ VerticalLayout of ClassInfoComponent per cluster
    └─ Details    CLASS NEARNESS MATRIX
        ├─ Switch       useHellinger  id="use-hellinger" (Vaadin <vaadin-switch>)
        └─ AffinityMatrix  id="report-affinity"
```

Report text is rendered as sanitized content (`SoupParser`/JSoup content mode, per Agents.md) so the raw
report string cannot inject markup. When nearness or affinity output is requested, render it as a real HTML
`<table>` (styled in CSS, see §18.7) instead of only sanitized text — a square class-nearness or affinity
matrix reads far better as aligned cells than as a monospace string block. The component recomputes centroids
from the partition it is bound to and regenerates on flag change; each display binds it to its own currently
displayed partition.

#### 17.4.1 Report UX layout (reorganized)

The report was reorganized so dense tables stay compact instead of forcing extensive scrolling:

- **Frequency tables are transposed.** `FrequencyTable` renders one column per bit position and one row per
  metric (`Count`, `Percentage`, and optionally `Digit`). The old tall layout (one row per bit, few columns)
  became a short wide table — far better when the vector length is large. It is used both for the total
  frequencies section and inside each `ClassInfoComponent`. A leading empty corner cell keeps the bit-position
  headers aligned with their data columns; each metric row carries a style hook (`frequency-count-row`,
  `frequency-percentage-row`, and `frequency-digit-row` when shown) so CSS can border it like the affinity
  matrix and right-align the numeric cells.
- **Affinity matrix extracted into its own component.** `AffinityMatrix` replaces the inline `renderMatrix`
  logic in `ReportComponent`. Instead of per-cell `getStyle()` calls, every logical cell carries a CSS class
  hook (`matrix-header-cell`, `matrix-corner`, `matrix-label`, `matrix-cell`, `matrix-diagonal`) and all
  styling lives in `binclass-components/src/main/resources/META-INF/resources/affinitymatrix.css`, imported via
  `@StyleSheet("/affinitymatrix.css")` on `ReportComponent`. The table also sets `white-space: nowrap` on its
  cells so values never wrap — otherwise a wide matrix becomes too sparse. Diagonal cells render as `-`; the
  default Hamming distance is an integer, but Hellinger (`-h`) and affinity-transform (`-a`, `(k-d)/k`)
  distances are fractional.
- **Row labels name each cluster.** Each row's leading label uses the `X: NAME` form where `X` is the
  one-based cluster index and `NAME` is the most common vector name in that cluster. The name is taken from
  each vector's class-name first, falling back to its strain identifier, then to the bare index when a cluster
  carries no names — mirroring `GlaViewTranslator.mostFrequentName`. The label column stays sticky so it stays
  visible while scrolling wide matrices.
- **Distance heat-map coloring.** Every off-diagonal cell gets an inline `background-color` interpolated across
  three anchors scaled to the matrix's observed range: green (`#a0f0a0`) at the smallest distance, orange
  (`#f0f0a0`) at the midpoint, and red (`#f0a0a0`) at the largest. The min/max are computed by scanning every
  cell except the diagonal and any zero-distance cells (so a self-distance or an exact-zero similarity does not
  skew the scale), then each value maps to `t = (v - min) / (max - min)` with linear interpolation between the
  anchors. Diagonal cells are left uncolored so their `-` marker keeps its default background.
- **Adaptive number formatting.** Matrix values no longer always print `.00`. Integer values (the default
  Hamming distance) render without a decimal point; fractional values keep two decimals with trailing zeros
  stripped, so `1.50` reads as `1.5` and `2.00` reads as `2`. This removes wasted space in the common case.
- **Sections wrapped in `Details`.** Each report section (total frequencies, list of classes, class nearness
  matrix) is placed inside a Vaadin `Details` element so it collapses by default; the always-listed classes
  stay expanded. This keeps the report compact and reduces scrolling until a user expands a section.

---

## 18. Cross-cutting concerns

> **Status:** mostly wired — the built displays (§3 … §7, §9 … §12, §14 … §16) each expose a ViewModel with `ValueSignal`
> binding, `canRun()` validation reflected on the *Run* button, and `DownloadAnchor` result controls; §18.8's help dialog is
> implemented for all routes. Still missing: the per-user search gate (§1.7/§18.2) and everything specific to the skeleton
> display (Bootstrap §10) — add per those displays as their chapters are implemented.

### 18.1 Routing & `@Layout`
- `MainLayout extends AppLayout` annotated `@Layout`; every display view is a `@Route("…")` `VerticalLayout`.
- Mobile drawer handled by `AppLayout`/`DrawerToggle`; desktop shows the `SideNav`.
- **Vaadin 25 component swaps:** `Panel` was removed in Vaadin 25 — use `Card` for grouped-content containers (the direct replacement used in these skeletons). `Tabs`/`Tab` are replaced by the single `TabSheet` component, which owns its own tab strip and auto-switches content areas (`tabSheet.add("Label", component)`); it ships in `vaadin-core`, so no extra dependency is required.
- **Theme:** the UI uses the **Aura** theme (see the Aura skill / `Config.java`), not Lumo.
- **Electron / desktop shell:** the app is ultimately wrapped in an Electron frame as a desktop application, so there is **no login screen and no access control** — routing is flat (SideNav → view) and each session/UI owns its own state. This also means per-user concurrency (§1.7) maps naturally to one Electron window = one Vaadin UI = one `SearchGate`/thread pool.

### 18.2 Reactive model binding & single active search
Follow the existing pattern in `binclass-components`: bind whole presentation objects through a Vaadin local
`ValueSignal<T>` and rebuild on change (see `Graph.setData` / `PartitionModel` binding). Progress updates push
scalar events; final results set the bound signal so graph/partition/tree rebuild automatically. Each display's
`running` signal drives its own progress UI, but the **per-user search gate** (§1.7) is what disables *Run* across
all displays while any one search is in flight — this is the observable effect of "GLA and Local Search cannot run
at the same time".

### 18.3 Sanitization
Display raw report/function strings through JSoup content mode (`org.jsoup.Jsoup.parse(...).text()` or a
`ComponentRenderer`) to keep user-provided data safe (Agents.md rule).

### 18.4 Nullability & records
- `@NullMarked` on public view classes and translators; `@Nullable` for optional fields.
- Form values → immutable records; EventBus events are records; translation helpers static.

### 18.5 Result persistence — download button
Every display that produces a **persistable result** offers a *Download* control so the user can save it to disk;
there is no file-pick dialog in the Electron shell, so the browser's native "save" prompt is how the file leaves the
machine. The control generates its content **in memory** (no temp files on disk — consistent with §1.4) by reusing the
`binclass-algorithms/io` writers directly.

- **What each display exposes:**
  - Classification displays (§3, §4, §6, §7): partition → `.partition`; centroids → `.centroids`. Expose **two**
    downloads (a small dropdown or two buttons), since the user may want either.
  - Cumulative (§5): dynamic partition → `.partition` via `DynamicPartitionWriter`.
  - Bootstrap (§10): best trial partition → `.partition` via `PartitionWriter.toBytes(bestPartition)`; a single
    download control, enabled once a run completes.
  - Cut / Interval (§16): the resulting intersection partition → `.partition`.
  - Report tab (§17): sanitized report text → `.txt` (or `.csv` for frequency tables).
- **Shared component — `DownloadAnchor`.** Rather than wiring a raw `Anchor` + `DownloadHandler` in every view, reuse
  the reusable styled download link in `binclass-components`:
  `org.binclass.components.download.DownloadAnchor` (extends `Anchor`, annotated `@StyleSheet("/downloadanchor.css")`).
  It binds a `DownloadHandler` that streams bytes produced by a caller-supplied `ByteProducer`, fixes the
  `"text/plain; charset=UTF-8"` content type, and carries the `download-anchor` CSS hook so all styling lives in one file.
  Callers only supply a label, a byte supplier and a file name:

```java
// build content in-memory, never write a temp file; producer runs server-side at click time
DownloadAnchor partitionDownload = new DownloadAnchor("Download partition", () -> PartitionWriter.toBytes(partition));
partitionDownload.setDownloadFileName(filebase + ".partition");
```

  The `ByteProducer` functional interface exposes `byte[] produce()`, which runs on the server at click time and may read
  live view-model state. `setDownloadFileName(...)` sets both the response file name and the content type; centroids use
  `.centroids` and the report uses the sanitized string as its byte array. The component is already used by the GLA and
  local-search views (best partition + logged centroids), which is exactly the DRY extraction §18.5 was designed for.
- **Styling.** `DownloadAnchor` renders button-like via the Aura theme tokens in
  `binclass-components/src/main/resources/META-INF/resources/downloadanchor.css` (`display: inline-flex`, accent border,
  subtle shadow, hover elevation). The look follows how plain buttons render in this app; no per-view CSS is required. A
  `.download-anchor-label` hook keeps the label from wrapping on narrow links.
- **Placement.** Put the download control(s) next to the result area — e.g. beside the Partition tab in §3, under the cut
  partition in §16, inside each Report tab in §17. Disable it while a search is running (bind to the same `running` signal)
  and re-enable once a result exists.
- **Testing.** BrowserlessTests: assert the download control is present/disabled-before-result/enabled-after-result; JUnit 6:
  verify each writer produces the expected bytes/extension from the algorithm model. (The browser actually saving the file is
  covered by Playwright IT if needed.)

### 18.6 Parameter validation — Run enabled only when the form is valid
Every display validates its parameters **before** allowing the algorithm to run, so the user cannot start a search with
missing or conflicting inputs. Validation has two layers: per-field validity (which field is wrong and why) and an overall
`canRun()` rule (is it safe to launch). Both live in the ViewModel so they are unit-testable; the View only reflects them.

- **Per-field validity.** Each control uses Vaadin's built-in validation for its own constraints:
  - `asRequired("…")` on fields that must be present — most importantly the filebase/upload, and any flag with no sensible
    default. A required indicator appears next to the label.
  - `setMin(...)` / `setMax(...)` (and a custom validator via `withValidator(...)`) for numeric ranges — e.g. `epsilon` in
    `(0, 0.5)`, `kstart ≥ 1`. On violation the field turns red and shows an error message under it (`setErrorMessage`).
  - Custom validators for cross-field or enum rules that a single field cannot express on its own.
- **Overall rule — `canRun()`.** The ViewModel exposes `Signal<Boolean> canRun()` derived from all fields, e.g.:
  - *Required present:* vectors (or an existing `.partition`/`.centroids`) are loaded; the filebase/upload is set.
  - *Range order:* for range search `kstart ≤ kstop`; for a fixed-`k` run `kstart == kstop`. With the two-thumb
    `ZoomingRangeSlider` (§3.2) and the view models' `lo ≤ hi` normalization this order is structural — no
    field-level conflict message is needed for it.
  - *Conflicting params:* e.g. LCENT (`-L`) requires a centroid file and a matching search type; decreasing-epsilon mode
    (bare `-E`) is incompatible with an explicit epsilon value; bootstrap needs both a size and a k. Each display lists its
    own conflicts in §3 … §16.
  - *Running:* `canRun()` also returns false while any search on this UI is in flight (§1.7), so the button stays disabled
    until the current one finishes or is cancelled.
- **Reflecting validity in the View.** The Run button binds to `canRun()` (`runButton.bindEnabled(viewModel.canRun())`)
  and, whenever it changes, its tooltip text is updated with `button.setTooltipText(reason)` so the user learns *why* it is
  disabled — e.g. "Upload vectors first", "k-start must be ≤ k-stop", or "Provide a centroid file for LCENT". The same
  reason drives any visible hint next to the form. Because the button is reactive, enabling/disabling and the tooltip update
  happen together with no manual wiring.
- **Testing.**
  - **JUnit 6 — rules.** Unit-test `canRun()` (and each display's conflict checks) for the key cases: missing filebase,
    `kstart > kstop`, out-of-range epsilon, LCENT without a centroid file. These are plain assertions on the UI-free VM.
  - **BrowserlessTests — UI behaviour.** Drive the form and assert: *Run* is disabled before any input and enabled once the
    filebase/upload is provided; setting `kstart > kstop` disables it again and shows the expected tooltip text; an invalid
    field is marked (`isInvalid()`) with its error message. (Use the same fabricated-event technique as elsewhere to confirm
    validation still holds while a search runs.)

### 18.7 Design system

The skeletons define *structure*; this section defines *how each view looks*. It is a plan of decisions, not yet applied CSS — the concrete values live in `binclass-ui/src/main/resources/META-INF/resources/styles.css` (to be created) and are imported by `Config.java`. Current state: `Config.java` applies Aura via `@StyleSheet(Aura.STYLESHEET)` with **no** `@ColorScheme`, so the app renders in Aura's default light scheme only. Add a `styles.css` here and, if dark mode is wanted later, an `@ColorScheme("light dark")` on `Config`.

Decisions below are grouped by how they map to Aura tokens (see the `aura-theme` skill / Vaadin 25.4 docs). Values marked **for approval** can be changed before implementation; everything else is a firm convention so every view looks consistent.

#### Color scheme & accent (firm)
- **Scheme:** light only for now (`color-scheme: light` implied by default). If dark mode is added later, switch to `light dark` and set `--aura-content-color-scheme` on the App Layout content area so the nav stays dark while views follow the OS.
- **Accent:** keep Aura's default blue (`--aura-accent-color-light` / `--aura-accent-color-dark`, both `var(--aura-blue)`). BinClass is a scientific tool; the neutral accent keeps tables, graphs and partitions legible without a strong brand color. To rebrand, set only those two tokens — buttons, selection and focus ring all derive from it.
- **Contrast:** leave `--aura-contrast-level` at its default (`1`) so text/borders meet WCAG 2.1; raise to `2` only if a higher-contrast look is desired.

#### Surfaces & spacing (firm)
- **Cards:** the tabbed classifier views use `Card`; give them subtle elevation with `--aura-surface-level: 0.5` and rounded corners via `--aura-base-radius` (default `3`). Avoid heavy shadows — this is a data tool, not marketing.
- **Spacing scale:** use a single gap unit across every view so layouts feel uniform. Prefer `gap` on `VerticalLayout`/`FormLayout` in multiples of `8px` (`8 / 12 / 16`) rather than ad-hoc padding. Keep the params form and its results separated by at least `16px`.
- **Density:** keep the default base size (`--aura-base-size: 16`). BinClass forms are long (GLA has ~20 flags); comfortable spacing beats cramming them in.
- **Tables (§12, §17):** `Table` renders a plain HTML `<table>` and inherits nothing from Aura, so give it an explicit look via class hooks in CSS: `border-collapse: collapse`, 1px borders on `th/td` using `var(--vaadin-border-color)`, padding from `--vaadin-padding-xs/s`, and right-aligned numeric cells. Sticky the first header cell (`position: sticky; left: 0`) so wide contingency/affinity matrices stay readable while scrolling.
  - **Report tables:** the report's frequency tables and affinity matrix live in their own files rather than `styles.css`. The affinity matrix uses class hooks (`matrix-header-cell`, `matrix-corner`, `matrix-label`, `matrix-cell`, `matrix-diagonal`) defined in `binclass-components/src/main/resources/META-INF/resources/affinitymatrix.css` (imported via `@StyleSheet` on `ReportComponent`); the frequency table uses the `frequency-table` hook. Both set `white-space: nowrap` so cells never wrap and stay dense. The affinity matrix additionally colors each off-diagonal cell by distance — a green/orange/red heat map scaled to the observed min/max (excluding diagonal and zero-distance cells) — and labels each row `X: NAME` with the cluster's most common vector name.

#### Typography (firm)
- **Font family:** set a single modern sans-serif globally, e.g. `--vaadin-font-family: "Inter", system-ui, sans-serif` (or another from the skill's list). Do not vary fonts per view.
- **Hierarchy:** section titles inside a view use Vaadin `H2`; tab labels and field groups stay at default body size. Keep label text on form fields at the default — do not shrink them to fit more flags.

#### Per-view visual notes (where they differ from the shared defaults)
Most views inherit the conventions above unchanged. Only these need extra attention:
- **GLA Search (§3):** three-tab `TabSheet` (Search | SC Graph | Partition). The SC Graph tab should give the `Graph` a fixed aspect ratio and center its legend; the Partition tab should show a compact header (cluster count, k) above the component. This is the flagship — spend design effort here first.
- **Tree / Dendrogram (§15):** the `Tree` SVG can be wide; wrap it in the scroll container (`Scroller`) with a minimum height so the dendrogram is visible before scrolling. Consider a light surface behind it for contrast.
- **Semi-Cumulative / Fast Classify (§6, §7):** the SC curve is the hero — give `#sc-graph` generous width and ensure the global-minimum point reads clearly (reuse the Graph legend/annotation conventions from GLA).
- **Report tab (§17):** render sanitized report text in a monospace-friendly block with left alignment so frequency tables stay aligned; keep it on the shared surface.
- **Local Search (§4):** the `OperatorLog` component (`id="local-operator-log"`) renders its legend, per-`k` success rows and operator statistic bars from an external stylesheet `binclass-ui/src/main/resources/META-INF/resources/operatorlog.css`, imported via `@StyleSheet("/operatorlog.css")` on the component — same pattern as `affinitymatrix.css`. Keep the root scrollable (`max-height: 500px; overflow: auto`) so long runs stay compact, and leave dynamic values (swatch/background colors, bar widths) inline since they change per run.

#### Illustrations (for approval)
The skeletons are sufficient for routing and testing anchors, but one rendered mockup per flagship view would align everyone faster than prose. Recommended minimum:
- **GLA Search** — full tabbed layout with params form + SC graph + partition header.
- **Tree / Dendrogram** — scrollable canvas showing a small dendrogram on a surface.
These can be screenshots of the running Vaadin view once §3 and §15 are implemented, or clean wireframes now. Add more (Graph-heavy views) only if layout decisions prove ambiguous during implementation.

### 18.8 Per-view help dialog

**Purpose.** Every route view gets a help icon button in its top-right corner. Clicking it opens a modal
`Dialog` that shows concise documentation about the algorithms and functions used by that specific view,
rendered with the Vaadin **Markdown** component. This gives users in-context theory and usage help without
leaving the app (which matters in the Electron shell where no external browser/docs are available).

#### Component & dependency
- Rendering: `com.vaadin.flow.component.markdown.Markdown` (`com.vaadin:vaadin-markdown-flow`, npm
  `@vaadin/markdown`). It is already managed by `vaadin-bom` and covered by `vaadin` / `vaadin-core`, so **no
  extra dependency** is needed — verify it appears in the frontend bundle after first use (`mvn` will pull the
  npm package via Vaadin's frontend build).
- Markdown sanitization is built into the component, so snippet content does not need extra JSoup processing
  (though snippets are authored content, not user input, so this only matters if snippets ever embed HTML).

#### Shared implementation — one factory, all views (DRY, implemented)
Per the DRY rule, the header row + button + dialog + resource loading live in a single small helper,
`org.binclass.ui.help.HelpSupport` (final class, `@NullMarked`, all methods static per Agents.md).
Every view's constructor does exactly this one call:

```java
// replaces the view's old add(new H1(...)) as its first child:
add(HelpSupport.headerRow("gla", "GLA Search"));
// → full-width HorizontalLayout: H1 title left, help button far right.
```

`HelpSupport.headerRow(String route, String title)` builds the `HorizontalLayout` (title on the left,
`helpButton(route)` as its second — i.e. *end* — child) and places it with `HorizontalLayout`'s Java
placement API: `setJustifyContentMode(JustifyContentMode.BETWEEN)` pushes the button into the end slot with
no manual spacer. The row also carries the CSS class `binclass-view-header` (constant
`HelpSupport.HEADER_CLASS_NAME`) and `main/webapp/styles.css` contains a scoped
`.binclass-view-header h1 { white-space: nowrap; }` rule so view titles never wrap onto the icon.
`HelpSupport.helpButton(String route)`:
- Builds a borderless icon `Button` with `VaadinIcon.QUESTION_CIRCLE`, theme variant `tertiary`, stable id
  `help-button`, tooltip/`aria-label` "Help — documentation for this view". When the route's snippet
  resource is missing, the button is rendered **disabled** with tooltip "No documentation yet" so the UI
  never silently loses the affordance.
- On click it creates a fresh `Dialog` (never reused across open/close), configured as:
  - header title "Help", containing a `Markdown` component constructed from the snippet's text;
  - modality `ModalityMode.STRICT` (dims the background and traps focus), fixed width `min(800px, 92vw)`
    (via `setWidth(...)`);
  - **vertical scrolling** for long snippets: the Markdown component is wrapped in a `VerticalLayout`
    container (`id="help-dialog-content"`) with `max-height: 70vh; overflow: auto` so content taller than
    the dialog scrolls inside it;
  - `setCloseOnEsc(true)` and `setCloseOnOutsideClick(true)` (clicking outside auto-closes — both are the
    Dialog defaults but are set explicitly here for readability);
  - the default header close "X" **and** an explicit **Close** button (`id="help-dialog-close"`) in the
    dialog footer that calls `dialog.close()`.
- Loads the snippet from the classpath (§ below) when the button is built; the dialog itself is created
  lazily on click. Note the footer slot is not part of the Flow component tree — tests must walk the
  raw `Element` tree to find `#help-dialog-close` (see Testing).

#### Snippet content & storage
- Location: `binclass-ui/src/main/resources/help/` with **one `.md` file per route view**, named after the
  route: `gla.md`, `local-search.md`, `cumulative.md`, `sclassify.md`, `fclassify.md`, `identify.md`,
  `mixture.md`, `bootstrap.md`, `centroids.md`, `compare.md`, `function.md`, `generate.md`, `tree.md`,
  `cut.md`. Loaded via `HelpSupport.class.getResourceAsStream("/help/" + route + ".md")` (UTF-8).
- Sourcing: each snippet is distilled from `docs/Binclass - Software Package For Classifying Binary
  Vectors.md` (the concise mathematical theory + pseudocode) and the matching chapter here (§3 … §16).
  Structure of every snippet: `# <Display title>` → 2–4 sentences on what the display does → the relevant
  theory (SC classification / GLA search, EM mixture + simulated annealing, bootstrap resampling, centroid
  distance classification, UPGMA dendrogram, cut/interval intersection — whichever applies) → a short list of
  the view's main parameters mapped to their CLI flags → a pointer to the original paper section.
- Style: Markdown headings, lists, `inline code` and math-style notation only — no embedded HTML, no images
  (keeps snippets portable and reviewable). Concise (roughly one page); snippets longer than the dialog is
  fine because of the scrolling wrapper.

#### Placement in each view (implemented)
Every route view adds `HelpSupport.headerRow(route, title)` as its first child instead of a bare
`new H1(title)` — a full-width `HorizontalLayout` with the title on the left and the borderless
`VaadinIcon.QUESTION_CIRCLE` button placed in the end slot via
`setJustifyContentMode(JustifyContentMode.BETWEEN)`. The row carries the `binclass-view-header` CSS
class; `styles.css` uses it to keep the title on one line (`white-space: nowrap`). This keeps the "top
right corner" placement identical across all 14 views with no per-view CSS. All 14 views were migrated in one
pass (the five tab-based classifier views gained the header row they previously lacked entirely).

#### Scope (implemented)
All 14 algorithm/tool route views have the button; the Demo (`""`) view and `InfoView` do not. All 14
snippets are authored under `binclass-ui/src/main/resources/help/`.

#### Fallback (implemented)
If a route has no snippet resource, `helpButton(...)` returns a **disabled** button with tooltip "No
documentation yet". Rejected alternative: hiding the button entirely — a disabled button keeps the affordance
visible so the missing snippet is an obvious, fixable gap rather than an invisible one.

#### Testing (implemented)
- **JUnit 6 — `HelpSupportTest`:** parameterized over all 14 routes, asserting a non-empty
  `help/<route>.md` resource exists and starts with a `# ` heading; plus unknown routes resolve to `null`
  (the disabled-button path).
- **Browserless — `HelpDialogBrowserlessTest` (uses `RouteBootstrapView` as the representative view,
  DRY):** the header row renders the title and an *enabled* `#help-button`; clicking it opens the modal
  dialog titled "Help"; the footer `#help-dialog-close` closes it. Lookups walk the raw `Element` tree,
  because the dialog footer slot is invisible to `Component.getChildren()`.
- **Playwright (deferred):** click-outside auto-close and the scrolling behaviour of long snippets are
  client-side interactions better covered by a future e2e pass; the server-side defaults
  (`setCloseOnOutsideClick(true)`) make them low-risk.

### 18.8 Testing matrix (per Agents.md)

Algorithms are **non-deterministic**, so the test strategy targets *UI functions* rather than full end-to-end integration:

- **JUnit 6 — model logic.** Every translator + form→config mapping + search-type selection logic; e.g. verify that a
  `PartitionModel` is produced correctly from its algorithm counterparts (`Partition`/`InfiniteCentroids`, `scs[]` →
  `GraphPoint`). Also the per-display config-record builders and any deterministic rule (`canRun()`, gate helper). These are
  plain unit tests on UI-free classes.
- **BrowserlessTests — UI functions.** Each display's view with mock data (server-scoped demo views, like `binclass-components`
  demo views) asserts *UI behaviour*, not a full integration run: e.g. form input emits a correctly populated config record;
  *Run* stays disabled while a search is in flight and re-enables on completion/cancellation. Two useful techniques:
  - **Fabricate EventBus events:** post fabricated `SearchProgress`/`SearchCompleted` records to the singleton `EventBus.get()`
    and assert the view updates accordingly — e.g. the Partition tab's component receives a new model, the SC graph accumulates
    points, etc. This exercises the reactive binding without depending on non-deterministic algorithm output.
  - **Form → config:** drive the form controls directly and assert the emitted config record matches expectations.
- **Playwright *IT — custom web components only.** No longer needed to test the custom components themselves (those are already
  covered in `binclass-components`); reserve Playwright IT for anything that genuinely requires a browser beyond component behaviour,
  if at all.

Per-display testing notes (§3.6 … §16.6) follow this split: model/config assertions go to JUnit 6, UI-function checks (including
fabricated-event updates) go to BrowserlessTests, and Playwright IT is used sparingly for custom-component behaviour that the
`binclass-components` module does not already cover.

### 18.9 Implementation order (recommended)
1. `MainLayout` + GLA Search display (§3) — the `GlaViewModel` implements `EventBusListener`, establishing the EventBus flow, translation layer, and demo view for tests.
2. Report tab embedded in GLA (§17), then copy to other classifier displays.
3. Local Search (§4), Semi-Cumulative (§6), Fast Classify (§7) — reuse `GlaParametersForm`.
4. Cumulative (§5), Identify (§8), Mixture (§9), Bootstrap (§10).
5. Centroids (§11), Compare (§12), Function Plot (§13), Data Generator (§14), Tree (§15), Cut (§16).

Each chapter is self-contained: implement, add its JUnit + Playwright tests, merge, then move on.

---

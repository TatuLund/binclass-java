# BinClass Application Architecture

**Status:** Describes the current implementation (verified against the code, 2026-12)
**Tech stack:** Java 25, Vaadin 25 (Flow), multi-module Maven, JUnit 6, SLF4J/Logback, no Lombok, no Spring/CDI

> Structured after [vaadin-create23 ApplicationArchitecture.md](https://github.com/TatuLund/vaadin-create23/blob/master/docs/ApplicationArchitecture.md):
> module overview, layering, Mermaid diagrams, and the mechanisms that keep the layers decoupled.
> Component-level requirements live in `docs/CustomComponents.PRD.md`; the CLI migration plan in
> `docs/JavaMigrationPlan.md`.

---

## Modules

The project is a multi-module Maven build with a parent POM (`binclass-root`) and four modules:

| Module | Role | Depends on |
|--------|------|------------|
| `binclass-algorithms` | Pure algorithm library: core data structures (partitions, centroids, vectors), GLA/LocalSearch/split-join searches, tree building, reporting, data generation, file I/O — **plus the JVM-wide `EventBus` and the immutable event records** that report progress from long-running searches. No Vaadin, no web dependencies. | *(none internal)* |
| `binclass-cli` | Command-line application (`BinClass.main`): hand-rolled parser + `CommandRegistry` mapping subcommands to `*Command` classes; opens files and delegates to `binclass-algorithms`. | `binclass-algorithms` |
| `binclass-components` | Reusable, self-contained Vaadin/Lit **web components** (`binclass-tree`, `binclass-graph`, partition/cluster/vector family, report displays) with their own presentation models. Most packages are algorithm-agnostic; the `report` package consumes algorithms types directly. | `binclass-algorithms` (used by the `report` package; presentation-model convention keeps dependencies minimal — see `CustomComponents.PRD.md`) |
| `binclass-ui` | Vaadin Flow UI: routes (`Route*View`), **view models** (`*ViewModel`), parameter forms, translators, plus shared UI building blocks (`MainLayout`, `RunSearchBar`, `NewSearchSupport`). Maps algorithms/presentation data into component models and drives long-running searches asynchronously. | `binclass-components`, `binclass-algorithms` |

```mermaid
graph LR
    root[binclass-root<br/>parent POM: Java 25, Spotless,<br/>JUnit 6, dependency management]

    alg[binclass-algorithms<br/>pure library + EventBus + events]
    cli[binclass-cli<br/>command-line front-end]
    comp[binclass-components<br/>Vaadin/Lit web components]
    ui[binclass-ui<br/>Vaadin Flow views + view models]

    root -. manages .-> alg
    root -. manages .-> cli
    root -. manages .-> comp
    root -. manages .-> ui

    cli --> alg
    comp --> alg
    ui --> comp
    ui --> alg
```

Key properties of these boundaries:

- **`binclass-algorithms` is UI-agnostic**: no Vaadin or servlet dependencies, so both the CLI and the web UI consume it identically, and it is fully unit-testable.
- **`binclass-cli` and `binclass-ui` are two independent front-ends** over the same algorithm library — they do not depend on each other.
- **No Spring/CDI**: wiring is done explicitly (singleton accessors like `EventBus.get()`, direct constructor injection of view models).

---

## Layering (typical call flow)

Two layering chains cover both front-ends:

```
CLI:      BinClass.main → CliParser → *Command (binclass-cli) → algorithms classes
UI:       Route*View (Vaadin view) ←binds→ *ViewModel (MVVM) → algorithms + binclass-components
Cross-cutting:
• Shared UI building blocks (MainLayout, RunSearchBar) live in binclass-ui root package.
• A JVM-wide singleton EventBus (binclass-algorithms.eventbus) decouples long-running
  algorithm threads from the ViewModels that display their progress and results.
```

### Algorithms package layout (`org.binclass.algorithms`)

| Package | Content |
|---------|---------|
| `core` | `BinaryVector`, `VectorSet`, `Partition`, `Centroid`, `InfiniteCentroids`, `TreeNode` — the immutable/semantic core |
| `data` | vector/matrix utilities |
| `dist` | `DistanceCalculator` (all metrics incl. stochastic complexity) and the `Criteria` scoring breakdown |
| `gla` | `GLAEngine`, `RangeSearch`, `AutomaticSearch`, `LocalSearch` (+ `LocalSearchOperator`), `SplitGLA`, `JoinGLA`, `SearchType`, `GLAConfig` record |
| `centroid`, `compare`, `cut`, `tree`, `report`, `generate`, `bootstrap` | the remaining algorithm families, one package each |
| `io` | C-compatible file readers/writers (`CentroidReader/Writer`, `PartitionReader/Writer`, `FormatParser`) — stream/path based, used by CLI and UI file handling |
| `eventbus`, `events` | in-process observer infrastructure used to stream search progress (see below) |
| `util` | `MathUtils`, `LogUtils` and other static helpers |

---

## MVVM in the UI module

The web UI follows **Vaadin Signals-based MVVM** (not MVP): each feature is a
route-scoped *View* paired with a *ViewModel* that owns all state as Vaadin
`ValueSignal`s / signals, and communicates with the client exclusively through
data-bound components.

```mermaid
graph LR
    subgraph "binclass-ui"
        view["Route*View (Vaadin Route)<br/>builds form + signals,<br/>binds components"]
        vm["*ViewModel<br/>owns all state as<br/>ValueSignals/Signals;<br/>submits async tasks"]
        tr["*Translator / *ViewTranslator<br/>algorithms model →<br/>presentation records"]
        form["*ParametersForm<br/>signal-bound inputs"]
    end
    subgraph "binclass-components"
        gc["Graph / Tree / Partition ...<br/>(self-contained web components)"]
    end
    alg["binclass-algorithms<br/>searches &amp; algorithms"]

    view -->|"registers on attach,<br/>unregisters on detach"| vm
    form -->|reads params from| vm
    vm -->|"executor.submit(...)"| alg
    alg -->|events via EventBus| vm
    vm --> tr
    tr -->|"presentation models<br/>(GraphModel, TreeModel,<br/>PartitionModel)"| gc
    view -->|"signal bindings<br/>(bind(), setValueSignal)"| form
```

Concretely:

- **Features are organized as route packages** under `org.binclass.ui.classify.*`
  (gla, localsearch, cummulative-style classification tools, mixture, semi-cumulative) and
  `org.binclass.ui.tools.*` (identify, compare, cut, tree, bootstrap, centroid, generate, function).
  Each package contains a route/view class, a `*ViewModel`, and parameter forms.
- **The ViewModel is the single source of per-view state**: parsed configuration,
  running flag, status text, results, and progress are exposed as signals — the view only
  *binds* to them (`view.setValueSignal(...)` / component bindings) and never computes anything itself.
- **Translators keep components algorithm-agnostic**: e.g. `GlaViewTranslator.toPartitionModel(partition,
  centroids, scmin)` maps algorithms records into the presentation models defined by
  `binclass-components` (`PartitionModel`, `GraphModel`, `TreeModel`). Views push these through
  signal-bound properties so components rebuild reactively on every update.
- **Lifecycle**: a view registers/unregisters its view model on the shared EventBus in
  `onAttach`/`onDetach` (see `register()`/`unregister()` on e.g. `GlaViewModel`), so listeners never
  outlive their UI.

---

## Event-based decoupling between algorithms and UI

Long searches (range search, automatic scan, local search, split/join GLA, cumulative
classification, function rendering…) run for seconds to minutes on background threads. They
must not hold references to views and must not be called back through tight interfaces. The
project solves this with a **process-wide publish/subscribe bus plus immutable progress events**.

### Pieces (all in `binclass-algorithms`)

- **`EventBus` / `EventBusImpl`** (`org.binclass.algorithms.eventbus`): a JVM-wide singleton
  observer mechanism. Listeners register as `EventBusListener`s; `post(event)` fans the event out to
  every registered listener on a fixed pool of **virtual threads**. Crucially, listeners are kept in
  a `WeakHashMap`, so registering a Vaadin view model cannot leak the UI object graph — when the view
  is garbage-collected after detaching, its listener registration disappears with it.
- **Events** (`org.binclass.algorithms.events`): immutable records extending
  `AbstractEvent` — e.g. `SearchStarted`, `SearchProgress(display, k, sc, …)`,
  `SearchBestPartition(display, result)`, `SearchCompleted(display, result)`,
  `SearchError`, `OperatorSuccess`, `FunctionProgress/Completed/Error`, and the
  bootstrap/cumulative progress variants. Payloads that reference mutable algorithms objects are
  packaged as immutable snapshots (`PartitionResult`).

### Producer side (algorithms)

Search engines post progress events directly — they have **no knowledge of any UI class**:

```java
// RangeSearch / AutomaticSearch / SplitGLA / JoinGLA / LocalSearch (all post:)
EventBus.get().post(new SearchProgress(display, k, scs[k], false));
EventBus.get().post(new SearchBestPartition(display, buildResult()));  // best-so-far snapshot
EventBus.get().post(new SearchCompleted(display, buildResult()));      // final result + error state
```

Every event carries a **`display` key** — an opaque string identifying which running search it
belongs to. Because the bus is JVM-wide and multiple views can run searches concurrently, the
key is the demultiplexing mechanism: each view model defines its own constant (e.g. `GlaViewModel.DISPLAY`)
and ignores events carrying any other key.

### Consumer side (view models)

Each async-capable view model executes the search on a **single-threaded virtual-thread
executor** and listens for its own progress stream:

```java
// pattern used uniformly in GlaViewModel, LocalSearchViewModel, FastClassifyViewModel,
// BootstrapViewModel, FunctionViewModel, IdentifyViewModel, MixtureViewModel, ...
private final ExecutorService executor =
        Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());

public void register()   { EventBus.get().registerEventBusListener(this); }  // view onAttach
public void unregister() { EventBus.get().unregisterEventBusListener(this); }// view onDetach

@Override
public void eventFired(AbstractEvent event) {
    if (event instanceof SearchProgress(String display, int k, double sc, _)
            && DISPLAY.equals(display)) {
        appendPoint(k, sc);            // update graph signal
        statusText.set(...);           // update status signal
        updateProgress(k);             // update progress-bar signals
    }
    ...
}
```

The view model translates each event into **signal updates** (`appendPoint`, `statusText.set`,
`partitionModel.update`, …). Signals propagate through the framework's binding machinery to the
bound components, so the UI refreshes progressively — the running search never touches a view or a
component directly.

```mermaid
sequenceDiagram
    autonumber
    participant V as Route*View
    participant VM as *ViewModel (signals)
    participant EB as EventBus (singleton, virtual-thread fan-out)
    participant ALG as Search engine<br/>(RangeSearch/AutomaticSearch/…)
    participant EX as ExecutorService<br/>(virtual thread, 1 per VM)

    V->>VM: onAttach → vm.register()
    VM->>EB: registerEventBusListener(vm)
    V->>VM: run()
    VM->>EX: task = executor.submit(() -> ALG.run(...))
    activate EX
    loop each cluster count k
        ALG->>EB: post(SearchProgress / SearchBestPartition, display key)
        EB-->>VM: eventFired(event) (async delivery thread)
        Note over VM: filter: event.display == DISPLAY<br/>→ update signals (progress, best-k,<br/>partition model for Graph/Tree/Partition)
    end
    ALG->>EB: post(SearchCompleted, display key)
    EB-->>VM: final snapshot → resultAvailable = true
    deactivate EX
    V->>VM: onDetach → vm.unregister() + cancel in-flight task
```

### Cancellation & lifecycle rules

- The in-flight task is held as a `java.util.concurrent.Future<?>` from
  `executor.submit(...)` (deliberately *not* `CompletableFuture`, whose `cancel(true)` does not
  interrupt the worker). `cancel()` sets a `volatile finished` flag first, then calls
  `task.cancel(true)`.
- Cancellation is cooperative: algorithms poll `Thread.currentThread().isInterrupted()` in their
  trial/iteration loops (GLA/SplitGLA/JoinGLA/AutomaticSearch, plus the bootstrap, tree-builder and
  function loops), so interrupting the worker terminates them promptly.
- `finished` guards also suppress late events for a cancelled search — even if an event was already
  queued on the bus when cancellation happened, the listener ignores it; combined with the
  `WeakHashMap` bus this makes detached views both unreachable and inert.

### Why this design (and its constraints)

| Decision | Rationale |
|----------|-----------|
| Bus lives in `binclass-algorithms`, not `binclass-ui` | Keeps CLI and UI as symmetric consumers; algorithms stay compile-time dependent on nothing UI-side. The bus is the *only* notification channel out of the algorithm layer. |
| `WeakHashMap` listener store | Vaadin UIs are short-lived; strong references would leak every visited view forever. Weak keys let registration lifetime follow UI lifetime, with explicit register/unregister still used for determinism. |
| Virtual threads everywhere (bus fan-out + per-VM search executor) | Java 25 makes cheap per-search virtual threads natural; searches are blocking/CPU-looping work isolated from the Vaadin request threads. One single-threaded executor per view model also serializes a view's own searches and prevents double-submission races. |
| `display` key on every event + instance filtering | The bus is global; a filter constant in the view model prevents cross-view interference and lets several views run searches concurrently (e.g. classify while running function rendering). |
| Immutable snapshot events (`PartitionResult`) | Results reference mutable `Partition`/`InfiniteCentroids`; copying into immutable records avoids data races between the producing and consuming threads. |

---

## Conventions enforced across modules

Mirroring the project rules in `Agents.md` (which play the role ArchUnit-style conventions
would):

- Application flow is strictly **View → ViewModel → Algorithms**; components never reach into the
  algorithm core for their rendering data beyond the presentation models.
- `binclass-algorithms` has **no Vaadin/web dependencies** — verified by its POM.
- Scientific algorithms stay in `binclass-algorithms`; general-purpose UI building blocks in
  `binclass-components`; route wiring exclusively in `binclass-ui`.
- Public classes are null-marked (`@NullMarked`/`@Nullable`, JSpecify); DTOs, events and results are records.
- Both front-ends share one algorithm library, so CLI and Web UI behave identically for the same inputs
  (binary file formats are interchangeably C-compatible — see `docs/JavaMigrationPlan.md`).

---

## Related documents

- `docs/JavaMigrationPlan.md` — module split rationale, C→Java mapping, CLI parity status.
- `docs/CustomComponents.PRD.md` — requirements for the reusable web components
  (partition, tree, graph) referenced above.
- `docs/WebUI.PRD.md` — plan for exposing every CLI command as a UI route/tool.
- Reference example: [TatuLund/vaadin-create23 ApplicationArchitecture.md](https://github.com/TatuLund/vaadin-create23/blob/master/docs/ApplicationArchitecture.md).
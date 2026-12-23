# Feature 077: Parallel and prioritised web-adapter refreshes (NFR-PERF-02, phase 5)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/077-web-refresh-parallel` (feature 077)

---

## Problem Statement

[ADR 0075](../../adr/0075-cache-refresh.md) (feature 048, phase 1) introduced the background refresh of the description cache and named its own bound: the refresh reloads serially, so **a slow store delays the rounds of every other entry**, and "a later phase may parallelise or prioritise". [ADR 0084](../../adr/0084-cache-refresh-phase2.md) (phase 2) added retry with backoff and the refresh-ahead for the derived dataset statistics, [ADR 0087](../../adr/0087-front-page-refresh.md) (phase 3) extended the refresh-ahead to the front-page blocks and the portal discovery, and [ADR 0097](../../adr/0097-cache-refresh-parallel.md) (feature 069, phase 4) took the step ADR 0075 named for the bootstrap's description cache: a round collects its due entries, prioritises them by deadline and reloads them on a bounded pool of daemon workers. ADR 0097 named the remaining serial refreshes — the web-adapter caches — as a later phase. This phase takes that step for the three web-adapter refreshes.

Two things are wrong with a serial round. First, a block whose query answers slowly — up to the data-source timeout, ten seconds per query by default — holds up every due block behind it, and a round grows linearly with the number of due blocks, so one slow source refreshes everything late. Second, the block cache iterates in no meaningful order, so when a round has more due blocks than it can reload at once, nothing decides **which** blocks are refreshed first; the blocks whose expiry comes first should be.

The phase must not disturb what operations already relies on: the tick, the refresh-ahead window, the stale-if-error bound, the drop, the phase-1 retry semantics (no retry within the stale window, no backoff) and the failure metering of features 056/059 stay exactly as they are, the data-source timeout stays the bound on a slow reload, no new tenant configuration is introduced, no shared wiring file changes, and a deployment that enables no cache refresh behaves exactly as before.

## Goals

- The due reloads of a web-adapter refresh round execute with **bounded parallelism** instead of serially on the scheduler thread, so one slow source no longer delays the other due reloads of the round.
- The due reloads are **prioritised by deadline** — the expiry (`storedAt + ttlSeconds`) of the cached content — so the content whose expiry comes first is reloaded first when the due reloads outnumber the workers.
- The **tick, refresh-ahead, stale-if-error, drop, phase-1 retry semantics and failure-metering behaviour of features 056/059 is unchanged**, and the **data-source timeout stays the bound** on a slow reload: no new timeout is introduced.
- The parallelism is a **module-local documented default** (`ParallelRefreshRunner.DEFAULT_PARALLELISM = 4`) in the web adapter's new `refresh` package, not a new tenant setting: no change to `TenantConfiguration`, `TenantProperties`, the `CacheRefresh` group records or `application.yml`.
- **Every bootstrap-facing constructor signature is unchanged** and `EndpointRouteRegistrar`, the bootstrap and the other adapters are untouched: the existing constructors delegate with the default, so no call site changes.
- A deployment that enables **no cache refresh behaves exactly as before**: no scheduler, no worker pool, no reload, entries live until the end of the boot.
- Tests with a **manual clock and latches** — no real waiting — and all pre-existing REST tests stay green unchanged.

## Non-Goals

- **Backoff with jitter for the web-adapter caches** (front-page blocks, portal discovery, dataset statistics): a named later phase of ADR 0084/0087/0097. These caches keep phase-1 retry semantics — a failed entry is not retried inside its stale window — so their due reloads are always fresh entries prioritised by expiry; the stale-bound prioritisation of ADR 0097 arrives with the backoff phase.
- **The bootstrap's description-cache refresh** (feature 069, already parallel) **and the event-stream refresh**: out of scope.
- **Splitting the three queries of one dataset-statistics recomputation** onto the pool: they share one cache entry and one deadline, and splitting them would change the all-or-nothing failure semantics of the recomputation.
- **Merging the per-cache schedulers and pools**, **distributed invalidation** across several SPieGeL instances and **LDES-based refresh** (ADR 0023): later phases, named in ADR 0075/0084/0087/0097.
- **A new tenant or deployment setting** for the parallelism, and any change to the shared configuration records, `application.yml`, `EndpointRouteRegistrar`, the navigation files or the bootstrap (shared files, updated centrally after integration).
- Changes to the serving semantics of the caches: a request is still served from memory on a hit, fresh, stale within the bound, or recomputed after a drop; a failed block still shows a note while the other blocks render, a failing catalogue query still falls back to the configured tenants with a note.
- Fire-and-forget submission of the reloads (a round that returns before its reloads are done): rejected in ADR 0097 and here for the same reasons.

## User Stories

### Story 1: One slow source no longer delays the other due reloads

**As a** visitor of a domain whose store answers slowly for one block
**I want** the other due blocks to be refreshed while mine is still loading
**So that** one slow source does not make every block stale

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `cache-refresh.enabled: true` and several due blocks, when a refresh round runs, then up to the configured parallelism of due blocks reload **at the same time** on worker threads, not one after another on the scheduler thread
- [ ] **AC-1.2** When one reload is slow, then the other due reloads of the same round still run, and the round waits for its slowest reload — bounded by the data-source timeout — not for the sum of them
- [ ] **AC-1.3** The number of reloads in flight never exceeds the parallelism bound, and the default bound is the documented module-local default `ParallelRefreshRunner.DEFAULT_PARALLELISM` (4), which the wiring constructors use

### Story 2: The content whose expiry comes first is refreshed first

**As an** operator of a deployment with several front-page blocks
**I want** the blocks that would go stale first to be refreshed first
**So that** the most urgent content stays fresh when a round cannot reload everything at once

**Acceptance criteria:**

- [ ] **AC-2.1** Given several due blocks with different expiries, when a round runs, then they are reloaded in ascending order of their deadline — the expiry (`storedAt + ttlSeconds`) — independent of the cache's iteration order
- [ ] **AC-2.2** Deadline ties are broken by a deterministic key (the block name), so the order is reproducible
- [ ] **AC-2.3** The portal discovery and the dataset statistics, which hold a single cached value each, submit at most one due reload per round, so the bound and the order apply trivially and their behaviour is unchanged

### Story 3: The failure of one reload does not block the others

**As an** operator of a domain whose store hiccups for one block
**I want** the other reloads of the round to complete anyway
**So that** one failing reload costs no other block its freshness

**Acceptance criteria:**

- [ ] **AC-3.1** Given two due blocks of which one fails slowly, when a round runs, then the other block's reload completes while the failing one is still in flight, the failure is logged and metered once on `spiegel.cache.refresh.failures` with the tenant tag, and the failed block is still served stale inside its stale-if-error bound
- [ ] **AC-3.2** When a reload lets an `Error` escape, then it is logged, the round returns normally, the entry is left untouched (not marked failed, not metered) and the next rounds still run — where a serial round let the `Error` escape past `refreshDueSafely()` and suppress the scheduler's next ticks
- [ ] **AC-3.3** When a handler is closed, then the scheduler and the worker pool stop, and a round that runs afterwards degrades to serial reloads on the calling thread instead of failing

### Story 4: Everything else stays exactly the same

**As an** operator of an existing deployment
**I want** the refresh behaviour I already run to be unchanged
**So that** upgrading to phase 5 is safe and needs no reconfiguration

**Acceptance criteria:**

- [ ] **AC-4.1** The tick (default 1 s, daemon thread), the refresh-ahead window, the stale-if-error bound, the drop, the phase-1 retry semantics and the failure metering behave exactly as in features 056/059 — pinned by the pre-existing `FrontPageBlocksRefreshTest`, `PortalDiscoveryRefreshTest` and `DatasetStatisticsRefreshTest`, which stay green unchanged
- [ ] **AC-4.2** When no tenant enables `cache-refresh`, then no scheduler and no worker pool starts, nothing is reloaded and entries live until the end of the boot, exactly as before feature 048; the worker pool is created lazily on the first round that has due reloads
- [ ] **AC-4.3** No new tenant configuration exists: the parallelism is the module-local documented default `ParallelRefreshRunner.DEFAULT_PARALLELISM` (4) of the web adapter, and `TenantConfiguration`, `TenantProperties`, the `CacheRefresh` group records, `application.yml`, `EndpointRouteRegistrar` and the bootstrap are untouched; every pre-existing constructor signature is unchanged
- [ ] **AC-4.4** The dataset statistics keep logging only (no meter registry) and the three queries of one recomputation stay serial with all-or-nothing failure semantics

## Technical Design

- **`ParallelRefreshRunner`** (new, web adapter, `refresh` package) encapsulates the mechanism once, because the web adapter cannot reference the bootstrap's `CacheRefresher` (module direction): the public constant **`DEFAULT_PARALLELISM = 4`** (module-local, documented in ADR 0105, the same value as the bootstrap's constant), a nested record **`DueReload(key, deadlineMillis, reload)`**, and **`runAll(due)`**, which sorts the due reloads by ascending deadline (ties broken by the key, so the order is deterministic), wraps each reload in a task and submits them to the worker pool with `invokeAll`, which returns when all of them are done. It then inspects the futures: a `RuntimeException` of a reload is already handled inside the cache's own reload method exactly as before; anything else (an `Error`) is logged so it neither passes unnoticed nor suppresses the next ticks. An interrupt restores the interrupt flag; a `RejectedExecutionException` (the runner was closed) degrades to serial reloads on the calling thread.
- **The worker pool** is a lazily created fixed pool of `parallelism` daemon threads named `spiegel-<cache>-refresh-worker-N`, created on the first round that has due reloads — so a deployment that enables no cache refresh, or has no due reload yet, starts no worker thread — and shared by all rounds of the same handler; `close()` shuts it down together with the scheduler. A fixed pool creates its threads on demand, so a single-value cache never runs more than one worker thread. The constructor validates `parallelism >= 1`.
- **`PageEndpointHandler`** keeps every existing constructor and gains one overload with an extra `parallelism` argument; the existing constructors delegate with `ParallelRefreshRunner.DEFAULT_PARALLELISM`, so the wiring in `EndpointRouteRegistrar` is unchanged. `refreshDue()` keeps every policy decision on the calling thread with the round's single `now`: it drops the stale blocks inline, skips the failed and not-yet-due blocks, and collects the due blocks as `DueReload(block.name(), storedAt + ttlSeconds * 1000, () -> reloadBlock(block, now, refresh))`. `reloadBlock` is unchanged: success re-puts the entry, a failure marks the first failure of the stale episode, logs and meters `spiegel.cache.refresh.failures`. `close()` also closes the runner.
- **`PortalEndpointHandler`** and **`DatasetStatistics`** get the same treatment: the existing constructors delegate with the default, a new overload takes `parallelism`, and `refreshDue()` submits their single due reload — `DueReload("discovery", …)` respectively `DueReload("statistics", …)`, deadline the expiry — to the runner. The reload bodies are extracted verbatim into `reloadDiscovery(now, refresh)` respectively `reloadStatistics(now, refresh)`; the statistics keep logging only and their success path keeps its exact field updates.
- **Interpretation of "keep the data-source timeout as the bound"**: no new timeout is introduced anywhere; each reload is still bounded by the tenant's data-source timeout, and because a round waits for its reloads, that timeout also bounds how long a slow store can delay a round — now `ceil(due / parallelism) × timeout` instead of `due × timeout`.
- **Thread-safety** is unchanged in kind: the block cache is a `ConcurrentHashMap` of immutable entries, the single-value caches publish through `volatile` fields, the meters are thread-safe, and rounds never overlap because a round returns only when its reloads are done. What moves is only the thread a reload runs on — from the scheduler thread to a worker thread — with the same single-writer-per-round discipline as before.

## Test Strategy

- **`ParallelRefreshRunnerTest`** (new, `refresh` package, latches with timeouts, rounds on daemon threads — no real waiting): `reloadsDueTasksInParallelOnABoundedPool` proves that two reloads are in flight at the same time, that a third waits for a free worker and that the round itself is still running (AC-1.1, AC-1.2, AC-1.3); `reloadsTheTasksWhoseDeadlineComesFirstWithDeterministicTies` pins the deadline order and the key tie-break over four tasks submitted in neither order (AC-2.1, AC-2.2); `startsNoWorkerThreadBeforeTheFirstDueRound` pins the lazy pool with a unique thread-name prefix (AC-4.2); `aRoundAfterCloseDegradesToSerialReloadsInsteadOfFailing` pins the shutdown behaviour (AC-3.3); `anErrorEscapingATaskIsLoggedAndDoesNotSuppressTheOthersOrTheNextRounds` pins the `Error` containment (AC-3.2); `theDefaultParallelismIsFour` and `parallelismMustBeAtLeastOne` pin the module-local default and the constructor validation (AC-1.3, AC-4.3).
- **`FrontPageBlocksParallelRefreshTest`** (new, manual `MutableClock`, latches): `dueBlocksReloadInParallelOnABoundedPool` proves the overlap, the bound (parallelism 2 over three due blocks) and that the reloads ran on the worker pool (AC-1.1, AC-1.2, AC-1.3); `theDefaultParallelismIsFourConcurrentBlockReloads` pins the default through the wiring constructor with six due blocks (AC-1.3, AC-4.3); `reloadsTheBlocksWhoseExpiryComesFirst` pins the deadline order over two blocks whose tenant-list order and name order both differ from their expiry order — one block is dropped at its stale bound and recomputed later by a request, so its expiry moves behind the other block's (AC-2.1); `breaksDeadlineTiesByBlockName` pins the deterministic tie-break (AC-2.2); `aSlowFailingBlockDoesNotBlockTheOtherBlocks` proves the overlap, the per-reload failure isolation, the stale serving and the single metering (AC-3.1); `anErrorEscapingOneBlockIsLoggedAndDoesNotAffectTheOthersOrTheNextRounds` pins the `Error` containment at the handler (AC-3.2); `aRoundAfterCloseDegradesToSerialReloadsInsteadOfFailing` pins the shutdown behaviour (AC-3.3); `disabledConfigChangesNothing` pins the inert refresh (AC-4.2); `parallelismMustBeAtLeastOne` pins the constructor validation (AC-4.3).
- **`PortalDiscoveryParallelRefreshTest`** and **`DatasetStatisticsParallelRefreshTest`** (new, manual clock): `theRefreshRoundRunsOnTheBoundedWorkerPool` pins that the round runs its single reload on the worker pool while the serving path still computes on the calling thread (AC-2.3); `aRoundAfterCloseDegradesToSerialReloadsInsteadOfFailing` pins the shutdown behaviour (AC-3.3); `anErrorEscapingTheReloadIsLoggedAndNeverSuppressesTheNextRounds` pins the `Error` containment and the recovery on the next round (AC-3.2).
- **Pre-existing tests stay green unchanged**: `FrontPageBlocksRefreshTest` (5 tests: refresh-ahead, stale-if-error with drop and recovery, disabled config, no data source, fake scheduler), `PortalDiscoveryRefreshTest` (5) and `DatasetStatisticsRefreshTest` (4) pin AC-4.1, AC-4.2 and AC-4.4, and every other pre-existing REST test pins the unchanged serving semantics.
- **Mutation evidence** (verified during the feature, not part of the build): with the worker pool made serial (`newSingleThreadExecutor`), 4 of the 22 new tests fail (`reloadsDueTasksInParallelOnABoundedPool`, `dueBlocksReloadInParallelOnABoundedPool`, `theDefaultParallelismIsFourConcurrentBlockReloads`, `aSlowFailingBlockDoesNotBlockTheOtherBlocks`); with the prioritisation sort removed, 3 fail (`reloadsTheTasksWhoseDeadlineComesFirstWithDeterministicTies`, `reloadsTheBlocksWhoseExpiryComesFirst`, `breaksDeadlineTiesByBlockName`).
- **Deviations from the task statement:** none — no part of the feature was already implemented. Two interpretations are recorded above and in ADR 0105: the portal discovery and the dataset statistics hold a single cached value each, so their rounds submit at most one due reload and the bound and the order apply trivially (the mechanism is applied uniformly, and their rounds gain the `Error` containment and the close-degradation); and the data-source timeout remains the bound because the round still waits for its reloads, rather than because a new timeout was added.

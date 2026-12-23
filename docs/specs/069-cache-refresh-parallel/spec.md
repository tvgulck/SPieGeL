# Feature 069: Parallel and prioritised cache refresh (NFR-PERF-02, phase 4)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/069-cache-refresh-parallel` (feature 069)

---

## Problem Statement

[ADR 0075](../../adr/0075-cache-refresh.md) (feature 048, phase 1) introduced the background refresh of the description cache and named its own bound: the refresh runs on one daemon thread and reloads serially, so **a slow store delays the rounds of every other entry** (bounded by the data-source timeout), and "a later phase may parallelise or prioritise". [ADR 0084](../../adr/0084-cache-refresh-phase2.md) (phase 2) added retry with backoff and jitter, [ADR 0087](../../adr/0087-front-page-refresh.md) (phase 3) extended the refresh-ahead to the front-page blocks and the portal discovery. This phase takes the step ADR 0075 deferred for the bootstrap's description refresher.

Two things are wrong with a serial round. First, a store that answers slowly — up to the data-source timeout, ten seconds per query by default — holds up every due entry behind it, and a round grows linearly with the number of due entries, so one slow tenant store refreshes everything late. Second, the cache snapshot iterates in no meaningful order, so when a round has more due entries than it can reload at once, nothing decides **which** descriptions are refreshed first; the entries whose expiry comes first should be.

The phase must not disturb what operations already relies on: the tick, the refresh-ahead window, the backoff with jitter, the stale-if-error bound and the failure metering of features 048/056/059 stay exactly as they are, the data-source timeout stays the bound on a slow reload, no new tenant configuration is introduced, and a deployment that enables no cache refresh behaves exactly as before.

## Goals

- The due entries of a refresh round reload with **bounded parallelism** instead of serially on the scheduler thread, so one slow store no longer delays every other entry.
- The due entries are **prioritised by deadline** — the expiry of a fresh entry, the stale-if-error bound of a failed one — so the entries whose expiry comes first are reloaded first when the due entries outnumber the workers.
- The **tick, jitter, backoff, refresh-ahead, stale-if-error and failure-metering behaviour of features 048/056/059 is unchanged**, and the **data-source timeout stays the bound** on a slow reload: no new timeout is introduced.
- The parallelism is a **module-local documented default** (`CacheRefresher.DEFAULT_PARALLELISM = 4`), not a new tenant setting: no change to `TenantConfiguration`, `TenantProperties`, the `CacheRefresh` group records or `application.yml`.
- A deployment that enables **no cache refresh behaves exactly as before**: no scheduler, no worker pool, no reload, entries live until the end of the boot.
- Tests with a **manual clock and latches** — no real waiting — and all pre-existing bootstrap tests stay green unchanged.

## Non-Goals

- **The web-adapter caches** (front-page blocks, portal discovery, dataset statistics of ADR 0084/0087): they keep their own serial refresh rounds on their own schedulers; parallelising them is a later phase.
- **Backoff for the web-adapter caches**, the **event-streams cache**, **merging the per-cache schedulers**, **distributed invalidation** across several SPieGeL instances and **LDES-based refresh** (ADR 0023): later phases, named in ADR 0075/0084/0087.
- **A new tenant or deployment setting** for the parallelism, and any change to the shared configuration records or `application.yml` (shared files, updated centrally after integration).
- Changes to the cache key, the entity tags, the `Cache-Control` of responses or the 301/410 answers (ADR 0020, ADR 0038), and to the serving semantics of the cache: a request is still served from memory on a hit, fresh, due or stale.
- Fire-and-forget submission of the reloads (a round that returns before its reloads are done): rejected in ADR 0097 because it would make the round's policy decisions non-deterministic and require in-flight deduplication between rounds.

## User Stories

### Story 1: One slow store no longer delays every other entry

**As a** visitor of a domain whose store answers slowly
**I want** the other cached descriptions to be refreshed while mine is still loading
**So that** one slow store does not make every description stale

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `cache-refresh.enabled: true` and several due entries, when a refresh round runs, then up to the configured parallelism of due entries reload **at the same time** on worker threads, not one after another on the scheduler thread
- [ ] **AC-1.2** When one reload is slow, then the other due entries of the same round still reload, and the round waits for its slowest reload — bounded by the data-source timeout — not for the sum of them
- [ ] **AC-1.3** The number of reloads in flight never exceeds the parallelism bound, and the default bound is the documented module-local default `CacheRefresher.DEFAULT_PARALLELISM` (4)

### Story 2: The entries whose expiry comes first are refreshed first

**As an** operator of a deployment with many cached descriptions
**I want** the descriptions that would go stale first to be refreshed first
**So that** the most urgent entries stay fresh when a round cannot reload everything at once

**Acceptance criteria:**

- [ ] **AC-2.1** Given several due entries with different expiries, when a round runs, then they are reloaded in ascending order of their deadline — the expiry (`storedAt + ttlSeconds`) of a fresh entry — with ties broken by the cache key, independent of the cache's iteration order
- [ ] **AC-2.2** When the due entries outnumber the workers, then the entries with the earliest deadlines are the ones that start reloading first
- [ ] **AC-2.3** When an entry has failed before, then it is prioritised by its stale-if-error bound (`failedAt + maxStaleSeconds`), not by its storage time

### Story 3: The failure of one entry does not block the others

**As an** operator of a domain whose store hiccups for one resource
**I want** the other entries of the round to be refreshed anyway
**So that** one failing reload costs no other entry its freshness

**Acceptance criteria:**

- [ ] **AC-3.1** Given two due entries of which one fails slowly, when a round runs, then the other entry's reload completes while the failing one is still in flight, the failure is logged and metered once on `spiegel.cache.refresh.failures` with the tenant tag, and the failed entry is still served stale inside its stale-if-error bound
- [ ] **AC-3.2** When one entry's reload finds the data invalidated (a move, a removal, a resource that is no longer there), then that entry is evicted at once, nothing is metered for it, and the other entries of the round are reloaded unaffected
- [ ] **AC-3.3** When a reloader lets an `Error` escape, then it is logged and the next ticks still run

### Story 4: Everything else stays exactly the same

**As an** operator of an existing deployment
**I want** the refresh behaviour I already run to be unchanged
**So that** upgrading to phase 4 is safe and needs no reconfiguration

**Acceptance criteria:**

- [ ] **AC-4.1** The tick (default 1 s, daemon thread), the refresh-ahead window, the exponential backoff with equal jitter, the stale-if-error bound and the failure metering behave exactly as in features 048/056/059 — pinned by the pre-existing `CacheRefresherTest`, which stays green unchanged
- [ ] **AC-4.2** When no tenant enables `cache-refresh`, then no scheduler and no worker pool starts, nothing is reloaded and entries live until the end of the boot, exactly as before feature 048
- [ ] **AC-4.3** No new tenant configuration exists: the parallelism is the module-local documented default `CacheRefresher.DEFAULT_PARALLELISM` (4) of the bootstrap, and `TenantConfiguration`, `TenantProperties`, the `CacheRefresh` group records and `application.yml` are untouched
- [ ] **AC-4.4** When the refresher is closed, then the scheduler and the worker pool stop, and a round that runs afterwards degrades to serial reloads on the calling thread instead of failing

## Technical Design

- **`CacheRefresher`** (bootstrap, `cache` package) gains the public constant **`DEFAULT_PARALLELISM = 4`** (module-local, documented in ADR 0097) and a new constructor argument `parallelism` (validated to be at least 1); the existing constructors delegate with the default, so every existing call site — including the bootstrap wiring and the pre-existing tests — keeps working unchanged.
- **`refreshDue()`** keeps its contract and its policy on the calling thread: it walks the cache snapshot with the round's single `now`, evicts the entries whose stale bound has passed inline, skips the backing-off and not-yet-due entries and the entries without a reloader or without an enabled tenant, and collects the due reloads as `DueReload` records (key, entry, tenant settings, deadline). It then delegates to `reloadAll`.
- **`reloadAll(due, now)`** sorts the due entries by ascending deadline (ties broken by the cache key, so the order is deterministic), wraps each reload in a task and submits them to the worker pool with `invokeAll`, which returns when all of them are done. It then inspects the futures: a `RuntimeException` of a reloader is already handled inside `reload(...)` exactly as before; anything else (an `Error`) is logged so it neither passes unnoticed nor suppresses the next ticks. An interrupt restores the interrupt flag; a `RejectedExecutionException` (the refresher was closed) degrades to serial reloads on the calling thread.
- **The worker pool** is a lazily created fixed pool of `parallelism` daemon threads named `spiegel-cache-refresh-worker-N`, created on the first round that has due reloads and shared by all rounds; `close()` shuts it down together with the scheduler. A deployment that enables no cache refresh therefore starts no worker thread.
- **`reload(...)`** is unchanged: success re-puts the entry, invalidation evicts it at once, any other failure marks the first failure, schedules the backoff with jitter, logs and meters `spiegel.cache.refresh.failures`. All of it uses the round's `now`, so the backoff and stale-bound arithmetic is bit-for-bit what phase 2 produced.
- **`InMemoryDescriptionCache`** is unchanged: its snapshot `entries()` and the entry state (storage time, first failure, consecutive failures, next attempt, reloader) already expose what the prioritisation needs.
- **`ApplicationConfig`** is unchanged apart from the javadoc of the `cacheRefresher` bean, which now documents the phase-4 behaviour and the module-local default; the bean still builds the refresher with the defaults. No new bean, no new property, no `application.yml` change.
- **Interpretation of "keep the data-source timeout as the bound"**: no new timeout is introduced anywhere; each reload is still bounded by the tenant's data-source timeout, and because a round waits for its reloads, that timeout also bounds how long a slow store can delay a round — now `ceil(due / parallelism) × timeout` instead of `due × timeout`.

## Test Strategy

- **`CacheRefresherParallelTest`** (new, bootstrap, manual `MutableClock`, latches with timeouts, rounds on daemon threads — no real waiting): `reloadsDueEntriesInParallelOnABoundedPool` proves that two reloads are in flight at the same time, that a third waits for a free worker and that the round itself is still running (AC-1.1, AC-1.2, AC-1.3); `theDefaultParallelismIsFourConcurrentReloads` pins the module-local default with six due entries (AC-1.3, AC-4.3); `reloadsTheEntriesWhoseExpiryComesFirst` pins the deadline order over four entries whose storage order differs from their expiry order (AC-2.1); `reloadsTheMostUrgentEntriesFirstWhenTheWorkersAreBusy` proves that the busy workers take the two earliest expiries (AC-2.2); `aFailedEntryIsPrioritisedByItsStaleBound` pins the stale-bound prioritisation of a failed entry (AC-2.3); `aSlowFailingEntryDoesNotBlockTheOtherReloads` proves the overlap, the per-entry failure isolation, the stale serving and the single metering (AC-3.1); `anInvalidatedEntryIsEvictedWithoutAffectingTheOthers` pins the eviction isolation without metering (AC-3.2); `aRoundAfterCloseDegradesToSerialReloadsInsteadOfFailing` pins the shutdown behaviour (AC-4.4); `parallelismMustBeAtLeastOne` pins the constructor validation.
- **Pre-existing tests stay green unchanged**: `CacheRefresherTest` (11 tests: refresh-ahead, backoff with jitter, stale-if-error drop at the bound, invalidation evictions, disabled tenant, enabled tenants only, entries without a reloader, fake scheduler), `InMemoryDescriptionCacheTest` (5) and `ApplicationConfigCacheRefreshTest` (4) pin AC-4.1, AC-4.2 and the mapping of the shared settings.
- **Mutation evidence** (verified during the feature, not part of the build): with the round made serial again, 4 of the 9 new tests fail (`reloadsDueEntriesInParallelOnABoundedPool`, `theDefaultParallelismIsFourConcurrentReloads`, `reloadsTheMostUrgentEntriesFirstWhenTheWorkersAreBusy`, `aSlowFailingEntryDoesNotBlockTheOtherReloads`); with the prioritisation sort removed, 3 fail (`reloadsTheEntriesWhoseExpiryComesFirst`, `reloadsTheMostUrgentEntriesFirstWhenTheWorkersAreBusy`, `aFailedEntryIsPrioritisedByItsStaleBound`).
- **Deviations from the task statement:** none — no part of the feature was already implemented. One interpretation is recorded above and in ADR 0097: the data-source timeout remains the bound because the round still waits for its reloads, rather than because a new timeout was added.

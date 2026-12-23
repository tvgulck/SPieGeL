# Feature 059: Background cache refresh phase 3 — the front-page blocks and the portal discovery (NFR-PERF-02, phase 3)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/059-front-page-refresh` (feature 059)

---

## Problem Statement

NFR-PERF-02 states that **a domain's front page and the portal are served from the cache with p95 ≤ 100 ms, and their blocks are refreshed in the background, never while a visitor waits**. [ADR 0075](../../adr/0075-cache-refresh.md) (feature 048, phase 1) introduced time-based expiry with a background refresh for the description cache, and [ADR 0084](../../adr/0084-cache-refresh-phase2.md) (feature 056, phase 2) added retry with backoff for description reloads and refresh-ahead for the derived dataset statistics. Both explicitly deferred the remaining per-boot caches.

Two of those deferred caches serve exactly the surfaces NFR-PERF-02 names, and still cache per boot with no refresh:

- the **front-page content blocks** (feature 015, [ADR 0042](../../adr/0042-front-page-blocks-are-configured-queries-run-public-and-cached-per-boot.md)) — each block's configured query runs once per boot on the first request and is cached until the end of the boot; ADR 0042 named background refresh as the explicit follow-up;
- the **portal discovery** (feature 026, [ADR 0053](../../adr/0053-the-portal-discovers-domains-from-the-catalogue-with-a-configurable-source.md)) — the umbrella's catalogue query runs once per boot and is cached; ADR 0053 deferred background refresh as a later operational concern.

Phase 3 gives both caches the **same refresh-ahead, stale-if-error and drop semantics** as the description cache and the dataset statistics, **reusing the existing per-tenant `cache-refresh` config** — no new config group. With this phase, every cache that serves the front page and the portal (the dataset statistics of phase 2, the front-page blocks and the portal discovery of this phase) is refreshed in the background ahead of expiry, which completes the refresh half of NFR-PERF-02. The **p95 ≤ 100 ms target itself is measured in a running deployment, not proven by tests**; the tests prove the refresh semantics.

## Goals

- **Refresh-ahead for the front-page blocks and the portal discovery**, reusing the existing per-tenant **`cache-refresh`** group (`enabled`, `ttl-seconds`, `refresh-ahead-seconds`, `max-stale-seconds`, `max-backoff-seconds`): **no new tenant config group and no new record components**. When the tenant enables `cache-refresh`, a background round re-runs a cached block's query, respectively the catalogue query, when the cached content comes within `refresh-ahead-seconds` of its `ttl-seconds` expiry, so a request hits fresh content.
- **Stale-if-error and drop**: a failed re-run keeps serving the previous block outcome, respectively the previous discovery, for up to `max-stale-seconds` after the first failure (the bound does not move), and is then dropped, so the next request re-runs it synchronously like any cache miss. A **successful refresh starts a new freshness interval and clears the failure**.
- **Logged and metered**: every failed refresh is logged and increments the counter **`spiegel.cache.refresh.failures`** tagged by tenant — the same meter the bootstrap's description refresher increments.
- **Phase-1 retry semantics** (no retry within the stale window, no backoff), the same choice phase 2 made for the dataset statistics; `max-backoff-seconds` stays part of the shared group but is not used by these caches yet.
- **Disabled changes nothing**: a tenant that configures no `cache-refresh`, or has no data source, keeps the exact pre-059 behavior (computed on the first request, cached for the boot, no scheduler starts).
- **Wiring** in `EndpointRouteRegistrar` next to the dataset-statistics refresh: each handler starts its own daemon scheduler only when the tenant enables `cache-refresh` and has a data source.
- Tests with a **manual clock and direct invocation** of the refresh round — no real waiting.
- **Documentation** of how this completes NFR-PERF-02 and that the p95 target is measured, not proven by tests.

## Non-Goals

- **The event-streams cache** (feature 038): not a surface NFR-PERF-02 names; a later phase.
- **Backoff with jitter for these two caches** (and for the statistics refresh of phase 2): reusing the description backoff across modules would couple the web adapter to the bootstrap; a later phase, as named in ADR 0084.
- **Distributed invalidation** across several SPieGeL instances and **LDES-based refresh** (ADR 0023): later phases.
- **A new tenant config group or new record components**: the existing `cache-refresh` group is reused unchanged.
- **Changes to the serving behavior**: a failed block still shows a note while the other blocks render, a failing catalogue query still falls back to the configured tenants with a note, empty blocks are still not shown; no changes to cache keys, entity tags or `Cache-Control`.
- **Proving the p95 ≤ 100 ms target in tests**: the target is measured on a running deployment (the `spiegel.requests` timer), not proven by unit tests.

## User Stories

### Story 1: A visitor never waits for the store when a front-page block is about to expire

**As a** visitor of a domain
**I want** the front-page blocks to be re-run in the background before their cached results expire
**So that** my request is served from the cache with fresh entries

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `cache-refresh.enabled: true` and a data source, when a cached block comes within `refresh-ahead-seconds` of its `ttl-seconds` expiry, then a background round re-runs the block's query at the public access level, bounded by its limit, and a request in that window is served from the cache without running the query
- [ ] **AC-1.2** When the re-run succeeds, then the fresh outcome replaces the cached one and starts a new freshness interval
- [ ] **AC-1.3** Blocks that are not cached yet are not refreshed: the first request computes them, as before

### Story 2: A visitor never waits for the store when the portal discovery is about to expire

**As a** visitor of the portal
**I want** the catalogue discovery to be re-run in the background before the cached domains expire
**So that** my request is served from the cache with fresh domains

**Acceptance criteria:**

- [ ] **AC-2.1** Given a tenant with `cache-refresh.enabled: true` and a data source, when the cached discovery comes within `refresh-ahead-seconds` of its `ttl-seconds` expiry, then a background round re-runs the `portal-query` at the public access level, bounded, and a request in that window is served from the cache without running the query
- [ ] **AC-2.2** When the re-run succeeds, then the fresh domains replace the cached ones, the failure note is cleared and a new freshness interval starts

### Story 3: A failing store degrades to bounded stale serving, not to waiting requests

**As an** operator of a domain whose store hiccups
**I want** requests to keep being served the stale blocks and discovery while the refresh fails
**So that** a store outage does not turn into slow or failed page requests

**Acceptance criteria:**

- [ ] **AC-3.1** Given an enabled tenant, when a background re-run fails, then the previous block outcome, respectively the previous discovery, is still served for up to `max-stale-seconds` after the first failure, and the failure is logged and metered on `spiegel.cache.refresh.failures` with the tenant tag
- [ ] **AC-3.2** Within the stale window the refresh is **not retried** (phase-1 retry semantics, as the dataset statistics of feature 056)
- [ ] **AC-3.3** When `max-stale-seconds` have passed since the first failure, then the block, respectively the discovery, is dropped and the next request re-runs it synchronously like any cache miss — reporting the block as failed, respectively falling back to the configured domains with the note, when the store is still down

### Story 4: A recovering store is noticed and the cache recovers

**As a** visitor of a domain
**I want** the front page and the portal to serve fresh content again after a store hiccup
**So that** a short outage leaves no lasting staleness

**Acceptance criteria:**

- [ ] **AC-4.1** When the store recovers, then the next background re-run of a dropped or failed block, respectively discovery, succeeds and stores fresh content, so a request hits it without having waited for the store
- [ ] **AC-4.2** A successful refresh clears the failure state: the next failure of a later episode starts a new stale window bounded by `max-stale-seconds`

### Story 5: A tenant that configures nothing changes nothing

**As an** operator of a deployment without cache refresh
**I want** the front page and the portal to behave exactly as before
**So that** upgrading to phase 3 is safe for every existing deployment

**Acceptance criteria:**

- [ ] **AC-5.1** When a tenant does not enable `cache-refresh`, then the blocks and the discovery are computed on the first request and live until the end of the boot, and no scheduler starts
- [ ] **AC-5.2** When a tenant has no data source, then every block is reported as failed and the discovery is empty with the failure note, exactly as before, and no scheduler starts

## Technical Design

- **`PageEndpointHandler`** (web adapter): the block cache values become **`BlockEntry(outcome, storedAtMillis, failedAtMillis)`** — the outcome plus the refresh state, next to the storage time as in the description cache. The handler gains an injectable **`Clock`** and a nullable **`MeterRegistry`**, a public **`refreshDue()`** round (inert when the refresh is disabled or no block is cached), **`start()`**/`start(ScheduledExecutorService)`/**`close()`** (one daemon thread, one-second tick). The block query is split into **`queryBlock`** (throws when the query is rejected, the store fails or the result is no SELECT) and **`runBlock`** (catches everything into the failed outcome, as before), so the refresher can tell a failed re-run from a fresh outcome while the serving path keeps its exact behavior. `blocksOf()` becomes package-private so tests can drive the serving path directly.
- **`PortalEndpointHandler`** (web adapter): the discovery cache gains **`storedAtMillis`** and **`failedAtMillis`** next to the cached domains and the failure flag, with the same injectable clock, registry, `refreshDue()`, `start()`/`close()` machinery. The catalogue query is split into **`queryCatalogue`** (throwing) and **`discoverDomains`** (catching, sets the failure note, as before). `discoveredDomains()` and `discoveryFailed()` become package-private for tests.
- **The refresh policy** in both handlers mirrors `DatasetStatistics` (feature 056): on each round, an entry whose first failure lies more than `max-stale-seconds` in the past is **dropped** (checked first); a failed entry within the window is **not retried**; a fresh entry within `refresh-ahead-seconds` of its expiry is **re-run**; a successful re-run re-stores the content with a new storage time and clears the failure; a failed re-run marks the first failure (the bound does not move), logs a warning and increments **`spiegel.cache.refresh.failures`** tagged by tenant.
- **`MetricsRecorder`** gains the constant **`CACHE_REFRESH_FAILURES = "spiegel.cache.refresh.failures"`** — the same meter name the bootstrap's `CacheRefresher` increments, so both modules count into one counter in a deployment; the web adapter cannot reference the bootstrap's constant (module direction), so it defines the same name.
- **`EndpointRouteRegistrar`** gains an **`ObjectProvider<MeterRegistry>`** constructor parameter and passes the registry (absent in a plain test) with `Clock.systemUTC()` to both handlers in `registerPage` and `registerPortal`, where **`handler.start()`** starts the background refresh — a no-op unless the tenant enables `cache-refresh` and has a data source.

## Test Strategy

- **`FrontPageBlocksRefreshTest`** (web adapter, manual clock, direct invocation, simple meter registry): refresh ahead of expiry with a new freshness interval after success; stale serving on failure with the failure metered, no retry within the window, drop after `max-stale-seconds` and synchronous re-run on the next request; recovery of a dropped block by the next background refresh once the store recovers; disabled config changes nothing and starts no scheduler; no data source changes nothing; `start` schedules on a fake scheduler and `close` stops it.
- **`PortalDiscoveryRefreshTest`** (web adapter, same pattern): the same five scenarios for the catalogue discovery, observing the cached domains and the failure note through the package-private serving path.
- **No real waiting anywhere**: every test drives the clock by hand and invokes `refreshDue()` directly or through a fake scheduler.
- **All existing cache tests stay green**: `DatasetStatisticsRefreshTest`, the bootstrap's `CacheRefresherTest`/`InMemoryDescriptionCacheTest`, and every front-page and portal integration test (which configure no `cache-refresh`, so the refresh is inert there).
- The **p95 ≤ 100 ms target of NFR-PERF-02 is not asserted in tests**: it is measured on a running deployment through the `spiegel.requests` timer; the tests prove that a request is served from memory on a hit — fresh, stale within the bound, or recomputed after a drop.

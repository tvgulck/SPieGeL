# Feature 056: Background cache refresh phase 2 — backoff with jitter, and refresh-ahead for the derived dataset statistics (NFR-PERF-02, phase 2)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/056-cache-refresh-phase2` (feature 056)

---

## Problem Statement

[ADR 0075](../../adr/0075-cache-refresh.md) (feature 048, phase 1) introduced time-based expiry with a background refresh for the description cache, and explicitly deferred two things to later phases: **retry with backoff within the stale-if-error window** (phase 1 never retried a failed entry until it was dropped) and **background refresh of the other per-boot caches**. Phase 2 takes the two smallest of those steps.

First, a failed reload is now **retried within the stale window with an exponential backoff and jitter**, instead of waiting for the drop: a store that recovers quickly is noticed by a background retry, while a store that stays down is hit rarely. The stale-if-error bound of phase 1 still wins — an entry is never served stale longer than `max-stale-seconds` after the first failure, even when the backoff delay would fall after that bound.

Second, the same refresh-ahead mechanism is applied to **one other per-boot cache**: the **derived dataset statistics** (feature 016, [ADR 0043](../../adr/0043-derived-dataset-statistics-are-void-partitions-cached-per-boot.md)) — the VoID class/property partitions and triple count shared by the front page and `/.well-known/void`. It is the smaller of the two candidates named in ADR 0075 (the other being the front-page content blocks of feature 015, [ADR 0042](../../adr/0042-front-page-blocks-are-configured-queries-run-public-and-cached-per-boot.md)): one class with a single cached value and one compute path, against a per-block map embedded in the front-page handler. The choice is documented in [ADR 0084](../../adr/0084-cache-refresh-phase2.md).

## Goals

- A new setting **`cache-refresh.max-backoff-seconds`**, appended as ONE component at the END of the `CacheRefresh`/`CacheRefreshProperties` group records (after `max-stale-seconds`); default **60 s**, validated positive at the mapping in the bootstrap. All canonical-constructor call sites repo-wide gain one trailing argument.
- **Backoff with jitter** for failing description reloads: after each failure the next attempt is delayed exponentially (1 s, 2 s, 4 s, …), capped at `max-backoff-seconds`, with **equal jitter** — the actual delay is drawn uniformly from the second half of the capped delay, so it lies in `[cap/2, cap]` and simultaneous failures do not retry in lockstep. **A successful reload resets the backoff.**
- **The stale-if-error bound still wins**: the drop check runs before the backoff check on every round, so when the backoff delay would fall after `max-stale-seconds`, no further attempt happens and the entry is dropped at the bound. A reload that finds the data itself invalidated still drops the entry at once; failures are still logged and metered on `spiegel.cache.refresh.failures`.
- **Refresh-ahead for the derived dataset statistics**: when the tenant enables `cache-refresh`, a background round recomputes the cached statistics when they come within `refresh-ahead-seconds` of their `ttl-seconds` expiry; a failed recomputation **keeps serving the previous statistics** (stale-if-error) and is not retried within the stale window; after `max-stale-seconds` the statistics are dropped and the description is served without them, as before this feature. The statistics refresh keeps phase-1 retry semantics (no backoff in this phase).
- **One `DatasetStatistics` per tenant**, shared by the front page and the well-known description, with its own daemon scheduler started by the route registrar only when the tenant enables `cache-refresh` and has a data source.
- **Disabled changes nothing**: a tenant that configures no `cache-refresh` keeps the exact phase-1 behavior for descriptions and the exact pre-056 behavior for statistics.
- Tests with a **manual clock and direct refresher invocation** — no real waiting.

## Non-Goals

- **The other per-boot caches** (front-page blocks, portal discovery, event streams): later phases, named in ADR 0075 and ADR 0084.
- **Backoff for the statistics refresh**: the statistics are advisory and cheap to drop; reusing the description backoff across modules would couple the web adapter to the bootstrap. A later phase.
- **Distributed invalidation** across several SPieGeL instances and **LDES-based refresh** (ADR 0023): later phases.
- Changes to the cache key, the entity tags, the `Cache-Control` of responses or the 301/410 answers (ADR 0020, ADR 0038).

## User Stories

### Story 1: A recovering store is noticed by a background retry

**As a** visitor of a domain
**I want** a description whose background reload failed to be retried while the stale entry may still be served
**So that** I get a fresh description again after a short store hiccup, without any request waiting for the store

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `cache-refresh.enabled: true`, when a background reload fails, then the next attempt is delayed exponentially (1 s, 2 s, 4 s, …) up to `max-backoff-seconds`, with jitter inside `[cap/2, cap]`
- [ ] **AC-1.2** When a retry succeeds, then the entry is fresh again and the backoff is reset — the next failure of a later episode starts again at the 1 s base delay
- [ ] **AC-1.3** When the backoff delay would fall after `max-stale-seconds` since the first failure, then no further attempt happens and the entry is dropped at the bound

### Story 2: A failing store degrades to bounded stale serving, not to hammering

**As an** operator of a domain
**I want** a down store to be hit at most once per backoff interval per entry
**So that** an outage does not turn into a retry storm

**Acceptance criteria:**

- [ ] **AC-2.1** Given an enabled tenant, when background reloads keep failing, then the stale entry is still served for up to `max-stale-seconds` after the first failure and every failure is logged and metered on `spiegel.cache.refresh.failures` with the tenant tag
- [ ] **AC-2.2** When `max-stale-seconds` have passed since the first failure, then the entry is dropped and the next request re-fetches from the store like any cache miss
- [ ] **AC-2.3** When a reload finds the data itself invalidated (a move, a removal, a resource that is no longer there), then the entry is dropped at once, as in phase 1

### Story 3: The dataset statistics are refreshed ahead of expiry

**As a** visitor of a domain
**I want** the front page and `/.well-known/void` to serve fresh VoID statistics without waiting for the store
**So that** the derived structure of the data stays current across a long boot

**Acceptance criteria:**

- [ ] **AC-3.1** Given a tenant with `cache-refresh.enabled: true` and a data source, when the cached statistics come within `refresh-ahead-seconds` of their `ttl-seconds` expiry, then a background round recomputes them and a request hits the fresh statistics
- [ ] **AC-3.2** When a background recomputation fails, then the previous statistics are still served (stale-if-error) and the refresh is not retried within the stale window
- [ ] **AC-3.3** When `max-stale-seconds` have passed since the failed recomputation, then the statistics are dropped and the description is served without them, as before feature 056; the next request recomputes them synchronously

### Story 4: A tenant that configures nothing changes nothing

**As an** operator of a domain
**I want** a tenant without `cache-refresh` to behave exactly as before
**So that** upgrading to phase 2 is safe for every existing deployment

**Acceptance criteria:**

- [ ] **AC-4.1** When no tenant enables `cache-refresh`, then the description refresher retries nothing and description entries live until the end of the boot, exactly as in phase 1
- [ ] **AC-4.2** When a tenant does not enable `cache-refresh`, then the dataset statistics are computed on the first request and live until the end of the boot, and no scheduler starts
- [ ] **AC-4.3** When a tenant enables `cache-refresh` with only `enabled: true`, then the shared defaults apply (300 s time-to-live, 30 s refresh-ahead, 60 s stale-if-error, 60 s maximum backoff)

## Technical Design

- **`TenantConfiguration.CacheRefresh`** gains `long maxBackoffSeconds` at the END (default `DEFAULT_MAX_BACKOFF_SECONDS = 60`, validated positive); **`TenantProperties.CacheRefreshProperties`** gains the `Long maxBackoffSeconds` twin; **`ApplicationConfig.cacheRefreshOf`** maps it with the default for an omitted setting. The commented `application.yml` example ships the new key.
- **`InMemoryDescriptionCache.Entry`** carries the refresh state next to the storage time and reloader: the first failure of the stale episode (the bound does not move), the consecutive-failure count and the next attempt time. `markRefreshFailed(key, atMillis, nextAttemptAtMillis)` records a failure; a fresh `put` clears all of it.
- **`CacheRefresher`** holds the policy: on each round, a failed entry is dropped when the stale bound has passed (checked first), skipped while the backoff delay has not elapsed, and reloaded otherwise. `backoffMillis(consecutiveFailures, maxBackoffSeconds, jitter)` computes the delay — exponential from 1 s, capped, equal jitter — as a package-private static method so tests can pin the jitter source (a `DoubleSupplier` constructor argument).
- **`DatasetStatistics`** gains an injectable `Clock`, the storage time and first-failure time of the cached statistics, a public `refreshDue()` round (inert when the refresh is disabled or nothing is cached), `start()`/`start(ScheduledExecutorService)` and `close()`. **`EndpointRouteRegistrar`** creates one `DatasetStatistics` per tenant, shares it between the front page and the well-known description, and starts its background refresh.

## Test Strategy

- **`CacheRefresherTest`** (bootstrap, manual clock, direct invocation, jitter pinned to the lower bound): backoff intervals grow and reset on a successful reload; retries happen within the stale window and the entry is dropped exactly at the bound even when the pending backoff attempt would fall after it; `jitterStaysWithinBounds` pins the static computation (lower bound, cap, 200 random draws per failure count, cap respected); the phase-1 tests (refresh ahead of expiry, invalidation drops, disabled tenant, enabled tenants only, fake scheduler) stay green.
- **`InMemoryDescriptionCacheTest`**: the entry carries the consecutive-failure count and next attempt time; the first failure sets the bound, later failures grow the count; a fresh put clears all of it.
- **`DatasetStatisticsRefreshTest`** (web adapter, manual clock, direct invocation): refresh ahead of expiry with a new freshness interval after success; stale serving on failure, no retry within the window, drop after `max-stale-seconds`, synchronous recompute on the next request; disabled config changes nothing and starts no scheduler; `start` schedules on a fake scheduler.
- **`ApplicationConfigCacheRefreshTest` / `CacheRefreshBindingTest`**: the new key binds, maps, defaults and fails the boot when invalid (non-positive).
- No real waiting anywhere: every test drives the clock by hand.

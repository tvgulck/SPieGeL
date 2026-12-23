# Feature 048: Background cache refresh ahead of expiry (NFR-PERF-02, phase 1)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/048-cache-refresh` (feature 048)

---

## Problem Statement

NFR-PERF-02 wants cached content to be **refreshed in the background, never while a visitor waits**. The description cache (ADR 0020) serves a request from memory on a hit and runs the use case only on a miss — but its entries live until the end of the boot: nothing ever expires, so nothing is ever refreshed, and the first request after a store change (or after a restart) is the one that waits for the store. ADR 0042 already named background refresh as the explicit follow-up of the per-boot caching of the front-page blocks, and ADR 0053 deferred it for the portal discovery.

Phase 1 introduces **time-based expiry with a background refresh** for the description cache: a request should not have to wait for the store when a cached description is about to expire. A scheduled refresher reloads the entries of every tenant that opts in **before** their time-to-live ends, so requests hit a fresh cache entry; when a reload fails, the stale entry may still be served for a bounded time (stale-if-error, RFC 5861) and is dropped after, with the failure logged and metered. A tenant that configures nothing keeps today's behavior exactly.

## Goals

- An optional per-tenant setting **`cache-refresh`** (`enabled`, `ttl-seconds`, `refresh-ahead-seconds`, `max-stale-seconds`), appended as ONE group record at the END of `TenantConfiguration`/`TenantProperties`; **disabled by default**, which preserves today's behavior exactly.
- A **background refresher** on a scheduled executor that reloads every due entry of an enabled tenant through the **reloader the request that filled the entry registered with the cache**, ahead of the entry's expiry, so a request hits a fresh cache entry and never waits for the store because of the refresh.
- **Stale-if-error**: when a reload fails, the stale entry may be served for up to `max-stale-seconds` after the failure and is dropped after; the failure is **logged and metered** (counter `spiegel.cache.refresh.failures`, tagged by tenant).
- A reload that finds the **data itself invalidated** the entry (a move, a removal, a resource that is no longer there) drops the entry immediately, so the next request answers `301`/`410`/`404` correctly.
- Wiring in the bootstrap **next to the existing cache bean**, active only when at least one tenant enables `cache-refresh`.
- Tests with a **manual clock and direct refresher invocation or a fake scheduler** — no real waiting.

## Non-Goals

- **Front-page blocks, portal discovery, dataset statistics, event streams** (the other per-boot caches of NFR-PERF-02): phase 1 refreshes the **description cache** only; their background refresh is a later phase.
- **Distributed invalidation** across several SPieGeL instances and **LDES-based refresh** (the event stream of ADR 0023 driving cache invalidation): later phases, named in ADR 0075.
- **Retry with backoff** within the stale-if-error window: phase 1 does not retry a failed entry until it is dropped; the next request after the drop re-fetches and re-caches.
- Changes to the cache key, the entity tags, the `Cache-Control` of responses or the 301/410 answers (ADR 0020, ADR 0038).
- A shared or distributed cache implementation: the refresher works with the in-memory cache of one boot.

## User Stories

### Story 1: A request never waits for the store when a description is about to expire

**As a** visitor of a domain
**I want** the description I ask for to be served from a fresh cache entry
**So that** my request does not wait for the store

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `cache-refresh.enabled: true`, when a cached description comes within `refresh-ahead-seconds` of its `ttl-seconds` expiry, then the background refresher reloads it through its registered reloader before the expiry, and a request in that window is served from the cache without running the use case
- [ ] **AC-1.2** When the reload succeeds, then the fresh description replaces the entry and starts a new freshness interval

### Story 2: A failing store degrades to bounded stale serving, not to waiting requests

**As an** operator of a domain whose store hiccups
**I want** requests to keep being served from the cache while the refresh fails
**So that** a store outage does not turn into slow or failed requests

**Acceptance criteria:**

- [ ] **AC-2.1** Given an enabled tenant, when a background reload fails, then the stale entry is still served for up to `max-stale-seconds` after the failure and the failure is logged and metered on `spiegel.cache.refresh.failures` with the tenant tag
- [ ] **AC-2.2** When `max-stale-seconds` have passed since the failed reload, then the entry is dropped and the next request re-fetches from the store like any cache miss
- [ ] **AC-2.3** When the reload finds a move, a removal or a resource that is no longer there, then the entry is dropped immediately (no stale serving of invalidated data) and nothing is metered as a store failure

### Story 3: A tenant that configures nothing changes nothing

**As an** operator of a deployment without cache refresh
**I want** the cache to behave exactly as before
**So that** my domain is unaffected by the feature

**Acceptance criteria:**

- [ ] **AC-3.1** When no tenant enables `cache-refresh`, then the refresher starts no scheduler and reloads nothing, and entries live until the end of the boot exactly as before feature 048
- [ ] **AC-3.2** When a tenant enables `cache-refresh` with only `enabled: true`, then the shared defaults apply (300 s time-to-live, 30 s refresh-ahead, 60 s stale-if-error)
- [ ] **AC-3.3** When a setting is invalid (a non-positive time-to-live, a refresh-ahead that is not smaller than the time-to-live, a negative stale bound), then the boot fails at the mapping in the bootstrap

## Technical Design

- **`TenantConfiguration.CacheRefresh(enabled, ttlSeconds, refreshAheadSeconds, maxStaleSeconds)`** — one group record **appended as ONE component at the END** (after `eventPublishing` of feature 044), with `CacheRefresh.DEFAULT` (disabled; 300/30/60) and a compact constructor that validates the settings; `TenantProperties.CacheRefreshProperties(Boolean enabled, Long ttlSeconds, Long refreshAheadSeconds, Long maxStaleSeconds)` likewise at the end of `TenantProperties`. All canonical-constructor call sites repo-wide gained one trailing argument (45 sites swept: 33 `TenantConfiguration` sites in the web-adapter tests, 5 `TenantProperties` sites in the bootstrap tests, 7 convenience-constructor delegations and the bootstrap mapping). The task named `enabled`, `refreshAheadSeconds` and `maxStaleSeconds`; phase 1 adds **`ttlSeconds`** because an expiry needs a lifetime, and every knob in SPieGeL is tenant-configurable with a documented default (choice documented in ADR 0075).
- **`DescriptionCache.put(CacheKey, Graph, Supplier<Graph> reloader)`** — a new **default method** on the port (application module): caches with background refresh register the reloader; caches without one ignore it, so existing implementations (the test stubs) keep working unchanged. The reloader fetches the description again with the same resource, profile and user context as the request that filled the entry — the cache key alone cannot reconstruct them (list parameters, path variables, caller roles), which is why the reloader travels with the put.
- **`DocumentEndpointHandler` / `CollectionEndpointHandler`**: `cachedGraph` passes the reloader `() -> useCase.getResourceDescription(userContext, spResource, profile)` with every put.
- **`InMemoryDescriptionCache`** (bootstrap, `cache` package): entries now carry the graph, the reloader, the storage time (from an injectable `Clock`) and the first failed refresh of the current stale episode; package-private `entries()`, `markRefreshFailed(key, at)` (first failure wins) and `evict(key)` serve the refresher. **Serving semantics are unchanged**: the cache still serves every present entry — fresh, due or stale — so a request never waits because of the refresh; all refresh policy lives in the refresher.
- **`CacheRefresher`** (bootstrap, `cache` package, next to the cache): on each tick (default 1 s, daemon thread) it reloads every entry of an enabled tenant that is within `refreshAheadSeconds` of its expiry or past it; a success re-puts the entry (new interval), a `MovedException`/`RemovedException`/`ResourceNotFoundException` evicts it at once, any other failure marks the first failure, logs a warning and increments `spiegel.cache.refresh.failures` (Micrometer, tagged by tenant). An entry with a failed refresh is served stale until `failedAt + maxStaleSeconds` and then evicted; it is not retried within the window (phase 1). `start()` is a no-op unless a tenant enables the refresh and the cache is in-memory; `close()` stops the scheduler; a failing round never suppresses the next ticks.
- **`ApplicationConfig`**: `cacheRefreshOf(tenant)` maps the properties (defaults for omitted settings; invalid settings fail the boot at the mapping, like an invalid layout rule); the `cacheRefresher` bean is wired next to the `descriptionCache` bean and starts only when at least one tenant enables `cache-refresh` — without one it is inert and nothing changes. A commented `application.yml` example ships the tenant setting.

## Test Strategy

- `CacheRefresherTest` (bootstrap, manual `MutableClock`, direct `refreshDue()` invocation and a fake `ScheduledExecutorService`): a due entry is reloaded ahead of its expiry and the success starts a new interval; a failed reload keeps serving stale within `maxStaleSeconds`, meters the failure once and drops the entry after; a move/removal/not-found drops the entry at once without metering; a disabled tenant changes nothing (no reload, no expiry, entries live on); only enabled tenants are refreshed; entries without a reloader are left alone; `start` schedules the tick on the given scheduler and `close` stops it, and schedules nothing when no tenant is enabled.
- `InMemoryDescriptionCacheTest` (bootstrap): storage timestamps, reloader registration, first-failure-wins, fresh put clears the failure, eviction, copy semantics, boot id.
- `CacheRefreshBindingTest` (bootstrap): the YAML keys bind; absent when not configured.
- `ApplicationConfigCacheRefreshTest` (bootstrap): the mapping applies the defaults, maps the configured values and fails the boot on invalid settings.
- `CacheRefreshRegistrationIntegrationTest` (web adapter, MockMvc): the document handler registers exactly one reloader per stored description, for the description's own cache key, and the reloader re-runs the use case; a second request is served from the cache without re-registering. Every other integration test exercises the port's default put (reloader ignored), which is the disabled path.

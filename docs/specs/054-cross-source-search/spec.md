# Feature 054: Cross-source search (FR-SRCH-02)

**Status:** Draft (per repository convention; implemented in feature 054 — ADR 0082 Accepted)
**Created:** 2026-12-23
**Branch:** `feature/054-cross-source-search` (feature 054)

---

## Problem Statement

FR-SRCH-02: full-text search **across all data sources**. Feature 035 (ADR 0062) delivered keyword search over one data source — the search endpoint's own, else the tenant's default — behind the `SearchPort`, and kept FR-SRCH-02 open for a later phase. A domain that publishes several sources (a catalogue, a thesaurus, a codelist) wants one search box whose results come from all of them, merged into a single list. The sources are independent systems: one that fails or times out must not break the domain's search.

## Goals

- A `search` endpoint whose tenant configures `search-settings.sources` (a list of data-source names) queries **every named source in one request** and answers one merged result list — HTML as today, and a minimal `hydra:Collection` for RDF Accept headers.
- The merge is **bounded** by `search-settings.max-merged-results` (default: the tenant's `max-results`, so the ceiling preserves the single-source behaviour) and **deduplicates by resource IRI** — the first occurrence in source order wins.
- Each source is queried with **its own bounded time-out** (the data source's configured `timeout`) and its own result ceiling.
- A source that **fails or times out is skipped**, metered (counter `spiegel.search.source_failures`, tagged by tenant and source) and logged, rather than failing the whole request; the search fails only when every source failed.
- **With no `sources` configured, the behaviour is exactly feature 035's** — same port, same bounds, same caching, same unavailable semantics.
- The fan-out lives in an **application service** (`CrossSourceSearchService`), not in the web handler; the port stays hexagonal.

## Non-Goals

- Searching non-SPARQL stores in this feature: a named source that is not a configured SPARQL data source is skipped at boot with a warning; a non-SPARQL store joins later by implementing `SearchPort`.
- Language-priority label choice across sources, searching titles and descriptions next to labels: unchanged non-goals of feature 035.
- A bounded per-keyword cache: the boot cache of feature 035 now holds merged outcomes per keyword, as before (ADR 0062 consequence).
- Ranking or scoring across sources: results are appended in source order, not interleaved by relevance.

## User Stories

### Story 1: Search a domain's sources together

**As a** visitor of a domain that publishes several data sources
**I want** one search request to return matching resources from all of them
**So that** I find what I look for without searching each source separately

**Acceptance criteria:**

- [ ] **AC-1.1** When a tenant configures `search-settings.sources: [a, b]` and `GET /search?q=…` with `Accept: text/html` Then the results page lists the hits of both sources, in source order, each linking to its subject URI
- [ ] **AC-1.2** When both sources return the same resource IRI Then the merged list contains it once, with the first source's label
- [ ] **AC-1.3** When the merged hits exceed `max-merged-results` Then the list stops at that bound
- [ ] **AC-1.4** When `GET /search?q=…` with an RDF Accept header Then the answer is one `hydra:Collection` of the merged, deduplicated hits

### Story 2: One failing source does not break the search

**As a** operator of a domain with several data sources
**I want** a source that fails or times out to be skipped and metered
**So that** the search keeps answering and I can see which source degraded

**Acceptance criteria:**

- [ ] **AC-2.1** When one configured source fails or times out Then the response still answers with the other sources' hits (no 502/504, no "could not be completed" note)
- [ ] **AC-2.2** When a source is skipped Then the skip is logged and counted on `spiegel.search.source_failures` with the tenant and source tags
- [ ] **AC-2.3** When every configured source fails Then the search answers like feature 035's failed search (the note; an empty collection for RDF)
- [ ] **AC-2.4** When a named source is not a configured SPARQL data source Then it is skipped at boot with a warning; if no source resolves, the page says search is unavailable

### Story 3: No configuration, no change

**As a** tenant that searched one source since feature 035
**I want** my search to behave exactly as before when I configure no `sources`
**So that** upgrading changes nothing for my visitors

**Acceptance criteria:**

- [ ] **AC-3.1** When `search-settings.sources` is absent or empty Then the endpoint searches only its own data source, bounded and cached exactly as in feature 035
- [ ] **AC-3.2** When `sources` is configured but `max-merged-results` is not Then the merged bound defaults to the tenant's `max-results`

## Technical Design

- New `CrossSourceSearchService` (application module, `application.service`): holds `Source(name, port, timeout, maxResults)` entries and a `FailureListener`; `search(userContext, keyword)` queries the sources in order — each with its own timeout, asked for at most the hits still missing capped by its own ceiling — merges them deduplicated by IRI (first wins) up to `maxResults`, and returns a `Result(hits, sourceCount, failedSources)`; a failing source is skipped and reported to the listener. `Result.allFailed()` marks the every-source-failed case.
- `TenantConfiguration.SearchSettings` and `TenantProperties.SearchSettingsProperties` gain `sources` (List of data-source names) and `maxMergedResults` **appended at the end**; all canonical constructor call sites swept. The bootstrap maps an omitted `max-merged-results` to the tenant's `max-results`.
- Bootstrap `ApplicationConfig.crossSourceSearchServices`: one service per `search` endpoint with named sources, keyed `tenantName:endpointPath`; each source a `SparqlSearchPort` on that source's URL, credentials and timeout; the listener logs a warning and increments `spiegel.search.source_failures` (tenant, source) when a `MeterRegistry` is present.
- `SearchEndpointHandler` takes an optional `CrossSourceSearchService` (appended constructor parameter): when wired, `runSearch` asks it and marks the outcome failed only when `allFailed()`; `unavailable()` in cross-source mode ignores the endpoint's own binding and requires at least one resolvable source plus the policy-checked template. `EndpointRouteRegistrar` looks the service up under the same key as the search port.
- `application.yml` documents `sources` and `max-merged-results` under `search-settings`.

## Test Strategy

- `CrossSourceSearchServiceTest` (application module, stub `SearchPort`s): two sources merged in order and deduplicated by IRI; the bound respected and each source asked only for what is still missing; per-source timeout and ceiling passed through; a failing and a timed-out source skipped and reported to the listener; all-failed marked; empty source list never fails; invalid bound rejected.
- `CrossSourceSearchIntegrationTest` (REST adapter, stub sources): merged and deduplicated HTML results and one merged `hydra:Collection`; a failing source skipped with the response intact and the listener called; the merged bound respected across sources; every source failed shows the note; a tenant without `sources` keeps the single-source behaviour unchanged.

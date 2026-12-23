# 0082. Cross-source search merges several configured data sources in one request

- **Status:** Accepted (implemented in feature 054, branch `feature/054-cross-source-search`)
- **Date:** 2026-12-23

## Context

FR-SRCH-02 asks for full-text search **across all data sources**. ADR 0062 (feature 035) delivered keyword search for one data source — the search endpoint's own, else the tenant's default — behind the `SearchPort`, and explicitly kept the seam open so that FR-SRCH-02 could fan out later without touching the web layer. A domain often publishes several sources (a catalogue, a thesaurus, a codelist); a visitor searching the domain expects one result list, not one search per source. At the same time the sources are independent systems with independent health: one slow or misconfigured source must not take the domain's search down with it.

## Decision

- The fan-out lives in a new **application service** `CrossSourceSearchService` (application module, `application.service`), **not in the web handler**: it holds the named sources — each a `SearchPort` with its own time-out and result ceiling — and `search(keyword)` queries them in configuration order and merges the hits. The web handler stays a caller of one search abstraction; no full-text mechanism or source topology leaks into the web layer, and a non-SPARQL store implements `SearchPort` and joins the merge unchanged.
- The merge is **bounded and deterministic**: hits are appended in source order, **deduplicated by resource IRI** (the first occurrence wins, so an earlier source keeps its label), and stop at the configured maximum. Each source is asked for at most the hits still missing, capped by its own ceiling (the tenant's search `max-results`).
- Each source is queried with **its own bounded time-out** (the data source's configured `timeout`). A source that **fails or times out is skipped** — reported to a `FailureListener` that the wiring implements as a **warning log plus the micrometer counter `spiegel.search.source_failures`** (tagged by tenant and source) — rather than failing the whole request. The search counts as failed only when **every** source failed, and then answers exactly like feature 035's failed search (the "Search could not be completed" note; an empty collection for RDF). The alternative — failing the whole request on any source error (a 502/504 problem) — was rejected: partial results are still useful to the visitor, and the skipped source stays visible to operators through the meter and the log instead of through a broken page.
- Configuration: `SearchSettings`/`SearchSettingsProperties` gain two components **appended at the end** — `sources` (the names of the data sources one request searches) and `maxMergedResults` (the bound on the merged hits, 1–10000). **With no `sources` configured the behaviour is exactly feature 035's**; `maxMergedResults` defaults to the tenant's `max-results`, so the merged ceiling preserves the single-source ceiling.
- The bootstrap wires one `CrossSourceSearchService` per `search` endpoint whose tenant names sources, keyed `tenantName:endpointPath` like the search ports: each named source gets a `SparqlSearchPort` on **that source's** URL and credentials (FR-AC-03) with that source's own time-out. A named source that is not a configured SPARQL data source is **skipped at boot with a warning**; if no source resolves, the endpoint answers that search is unavailable, like a missing data source in feature 035.
- The search still runs at the **public access level** with the tenant's **policy-checked query template** (ADR 0011) and the **per-keyword boot cache** (NFR-OPS-03) of feature 035; the cache now holds the merged outcome per keyword.

## Consequences

- A visitor finds resources across all of a domain's sources in one result list; the results still link to the published subject URIs, so the search reuses the published URI space.
- One degraded source degrades only its own contribution: the response stays up, and operators see the skipped source in `spiegel.search.source_failures` and the log. A deployment that expects many distinct keywords per boot should watch its heap as before (ADR 0062): the per-keyword cache now stores merged lists.
- The first source's label wins for a shared IRI; language-priority label choice across sources remains a non-goal, as in phase 1 of feature 035.
- The port seam of ADR 0062 pays off: the merge needed no change to `SearchPort`, `SparqlSearchPort` or the web handler's search logic beyond asking the service when one is wired, and the elastic or another non-SPARQL store can join the merge by implementing the port.

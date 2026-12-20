# 0042. Front-page content blocks are configured queries, run at the public access level on the endpoint's data source, bounded, and cached for the boot

- **Status:** Accepted (implemented in feature 015, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

FR-HTML-09 defines the front page's discovered content blocks (DCAT catalogues, SKOS concept schemes, classes): each block is a query declared in configuration, with shared defaults a tenant can reorder, disable, override or extend. Blocks must run at the *public* access level, bounded, with a timeout, and cached like resource descriptions (NFR-OPS-03), and one failing block must not break the page. Feature 013 gave the `page` endpoint; feature 008 introduced the per-data-source `DataSourceBinding` with the `QueryPort`, timeout and result ceiling.

## Decision

- Blocks are **tenant configuration** (`blocks: [{name, query, limit}]`, default limit 100, at most 1000). With no configured blocks, the shared defaults apply: catalogues, concept schemes, classes — each a `SELECT ?s ?label` with an optional `rdfs:label`.
- The `page` endpoint's handler receives the endpoint's **`DataSourceBinding`** (its own `data-source` or the tenant's default). Each block query is **policy-checked like any caller's query** (ADR 0011), then run once per boot at the public access level (`anonymous`), with the binding's time-out and `min(limit, maxResults)` as the ceiling; the result is cached in memory for the boot.
- On the page, each entry links to its subject (the first result variable) and is labelled by `?label` following the tenant's language priority, else the URI. **Empty blocks are not shown; a failed block shows a note while the other blocks render.**
- RDF answers of the page remain the dataset description.

## Consequences

- The front page is generated from the data without hand-maintained lists, and stays fast: block results are computed at most once per boot per block.
- A store outage degrades the page gracefully (failure notes), never a 500.
- Paging/search inside long blocks and background refresh (full NFR-PERF-02) are explicit follow-ups.

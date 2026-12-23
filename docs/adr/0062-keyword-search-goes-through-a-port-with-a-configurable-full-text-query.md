# 0062. Keyword search goes through a port with a configurable full-text query

- **Status:** Accepted (implemented in feature 035, branch `feature/035-search`)
- **Date:** 2026-12-23

## Context

FR-SRCH-01 requires that users can find a domain's resources by keyword in their labels, with results linking to the subject pages, and that "the data source's own full-text index is used, behind a port". SPieGeL already runs configured queries at the public access level, bounded and cached per boot (the front-page blocks of FR-HTML-09, the portal discovery of FR-HTML-08, the hierarchies of FR-HTML-05), but those go through the caller's `QueryPort`, which knows nothing about full-text search. A store's full-text index is store-specific — Virtuoso's `bif:contains`, another store's own predicate or a non-SPARQL index — and the caller's keyword is untrusted input that must never reach a query unescaped. FR-SRCH-02 (search across all data sources) is kept open for a later phase, so the seam must let another store kind implement search without SPARQL.

## Decision

- Keyword search goes **through a new outbound port** `SearchPort` (application module, `port/out`): `search(keyword, timeout, maxResults)` returns `SearchHit`s (URI + label). The web adapter never builds a full-text query itself; the store's own full-text index is used **behind the port**, and nothing is fetched from the web.
- The SPARQL implementation **`SparqlSearchPort`** (out-adapter) runs a **tenant-configurable query template** with a `{query}` placeholder — new nested config record `SearchSettings` (`query-template`, `max-results`), appended as ONE component at the end of `TenantConfiguration`/`TenantProperties` like the group records of features 024–033. The shipped default uses the **Virtuoso full-text predicate `bif:contains` on `rdfs:label`**; another store configures its own template, and a non-SPARQL store implements the port with its own mechanism.
- The `{query}` placeholder **must sit inside a double-quoted string literal** of the template: the adapter escapes the keyword as a SPARQL string literal (backslash and double quote escaped, line breaks replaced by a space), so a keyword cannot inject query syntax, and the raw template still parses as SPARQL.
- The template is **policy-checked once per boot** in the web adapter (`QueryPolicy.check`, ADR 0011), like the front-page blocks check their configured queries; a rejected template makes search unavailable. The search runs at the **public access level**, **bounded** by the tenant's `max-results` (default 50) and the data source's own ceiling, and **cached per boot per keyword** (NFR-OPS-03), failures included, like the blocks.
- The **`search` endpoint kind** (both `Kind` enums and the validator whitelist) is configured with a path (for example `/search`). `GET /search?q=…` answers an **HTML results page** (own `search.html`: the form plus the results linking to the subject URIs, labelled, the URI as fallback) and, for an RDF Accept header, a **minimal `hydra:Collection`** of the same results — HTML is the priority. An empty `q` shows just the form.
- **Without a data source** the HTML page answers with a clear **"Search is unavailable for this domain"** note (the page exists, so it is not a 404) and an RDF request gets the **404 problem**; the alternative — a 404 for every format — was rejected because a configured endpoint that answers "no such path" misleads both visitors and operators.
- The bootstrap wires one `SparqlSearchPort` per configured `search` endpoint into a `Map<String, SearchPort>` keyed by `tenantName:endpointPath` (the query-catalog precedent), on the endpoint's data source (the endpoint's own when named, else the tenant's default) with the tenant's template and the data source's credentials (FR-AC-03).

## Consequences

- A visitor finds resources by keyword without knowing their URIs; the results link to the subject pages, so the search reuses the published URI space instead of inventing one.
- The full-text mechanism stays replaceable per store: the web adapter and the application core know only `SearchPort`, so FR-SRCH-02 (across data sources) and non-SPARQL stores (for example the elastic adapter) can implement the port later without touching the web layer.
- The keyword is untrusted input, but it reaches the store only as an escaped string literal inside a policy-checked template; a misconfigured template (a `SERVICE` clause, a disallowed form) fails the policy check and takes search down cleanly instead of reaching the store.
- The per-keyword boot cache is keyed by caller input, like the hierarchy cache per resource: a deployment that expects many distinct keywords per boot should watch its heap (a bounded cache is a candidate for a later phase).
- One label per hit is returned (the first row of a subject); language-priority label choice (FR-HTML-10) and searching titles and descriptions next to labels are deliberate non-goals of phase 1 — a tenant broadens the template when its store supports it.

# Feature 035: Keyword search (FR-SRCH-01)

**Status:** Draft (per repository convention; implemented in feature 035 — ADR 0062 Accepted; the product owner confirmed on 2026-12-25 that keyword search stays on the data source's own full-text index and that no external search backend is added)
**Created:** 2026-12-23
**Branch:** `feature/035-search` (feature 035)

---

## Problem Statement

FR-SRCH-01 requires that "users can find a domain's resources by keyword in their labels, titles and descriptions, with results linking to the subject pages. The data source's own full-text index is used, behind a port." Until now SPieGeL published descriptions, lists and pages, but offered no way to find a resource without knowing its URI: a visitor had to browse the front page, the sitemap or the SPARQL endpoint. A keyword search over the domain's own data source — using the store's full-text index rather than fetching anything from the web — is the smallest useful finding aid.

## Goals

- A new **`search` endpoint kind** (both `Kind` enums and the validator whitelist), configured with a path (for example `/search`). `GET /search?q=…` answers:
  - an **HTML results page** (own `search.html` template): the search form plus the matching resources, each linking to its subject URI and labelled (a hit without a label shows its URI);
  - for an **RDF Accept header**, a minimal **`hydra:Collection`** of the same results (`hydra:member` per hit, `rdfs:label` when the hit has one, `hydra:totalItems`); HTML is the priority, the RDF answer is kept minimal.
- The search runs **through a new outbound port** `SearchPort` (application module, `port/out`) with a SPARQL implementation `SparqlSearchPort` in the out-adapter: `search(keyword, timeout, maxResults)` returns the matching resources (URI + label) as `SearchHit`s. **The data source's own full-text index is used behind the port**; nothing is ever fetched from the web.
- The search query is a **tenant-configurable template** with a `{query}` placeholder (new nested config record `SearchSettings` / `SearchSettingsProperties`, appended as ONE component at the end of `TenantConfiguration`/`TenantProperties`): `query-template` and `max-results`. The shipped default uses the **Virtuoso full-text predicate `bif:contains` on `rdfs:label`**; another store configures its own template.
- **Bounded** (default 50 results, at most the data source's own ceiling), run at the **public access level**, **cached per boot per keyword** (NFR-OPS-03), like the front-page blocks (FR-HTML-09).
- The configured template is **policy-checked once per boot** like any configured query (ADR 0011); the adapter escapes the caller's keyword into the `{query}` placeholder (which must sit inside a double-quoted string literal), so a keyword cannot alter the query's structure.
- **Empty `q`** shows just the form (HTML) or an empty collection (RDF).
- **Without a data source** the HTML page answers with a clear **"Search is unavailable for this domain"** note (the page itself exists, so it is not a 404); an RDF request gets the **404 problem**, there being no collection to serve. (Chosen and documented; the alternative was a 404 for every format.)

## Non-Goals

- Full-text search across all data sources (FR-SRCH-02): a later phase at design time — **since implemented as feature 054 (ADR 0082)**.
- Searching titles and descriptions next to labels: the default template matches `rdfs:label` only; a tenant configures a broader template when its store supports it.
- Language-priority label choice (FR-HTML-10) on the results: the port returns one label per hit (the first row of a subject); the HTML page falls back to the URI when a hit has no label.
- Paged results, suggestions, highlighting or counts (FR-SRCH-02 concerns): one bounded result list per keyword.
- Verifying the search template against a live store at build time (compare feature 034's opt-in example verification).

## User Stories

### Story 1: Find a resource by keyword

**As a** visitor of a domain
**I want** to search the domain's resources by keyword
**So that** I find the subject page I am looking for without knowing its URI

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with a `search` endpoint at `/search` and a data source, when `GET /search?q=catalogue` with `Accept: text/html`, then the page shows the search form and the matching resources, each linking to its subject URI and labelled
- [ ] **AC-1.2** Given a hit without a label, then the link text is the subject URI itself
- [ ] **AC-1.3** Given `GET /search` without `q`, then the page shows just the search form
- [ ] **AC-1.4** Given `GET /search?q=catalogue` with `Accept: text/turtle`, then the answer is a `hydra:Collection` whose `hydra:member`s are the matching subject URIs

### Story 2: Keep the search bounded, public and cached

**As a** operator of a domain
**I want** the search bounded, run at the public access level and cached per boot per keyword
**So that** a keyword cannot overload the store and repeated searches are cheap (NFR-OPS-02, NFR-OPS-03)

**Acceptance criteria:**

- [ ] **AC-2.1** Given a tenant that configures `max-results`, then one search returns at most that many hits, and never more than the data source's own ceiling
- [ ] **AC-2.2** Given two requests with the same keyword in one boot, then the store is queried once (the second answer comes from the cache)
- [ ] **AC-2.3** Given a keyword that fails against the store, then the HTML page shows a note while the form still renders

### Story 3: Fail clearly without a data source

**As a** visitor of a domain without a data source
**I want** a clear answer when I open the search page
**So that** I am not left guessing whether the domain has nothing or search is broken

**Acceptance criteria:**

- [ ] **AC-3.1** Given a tenant whose `search` endpoint has no data source, when `GET /search?q=…` as HTML, then the page says clearly that search is unavailable
- [ ] **AC-3.2** Given the same request with an RDF Accept header, then the answer is the 404 problem
- [ ] **AC-3.3** Given a host that matches no tenant, when `GET /search?q=…`, then the answer is the 404 of the fallback

## Technical Design

- `SearchPort` (application, `port/out`): `List<SearchHit> search(UserContext, String keyword, Duration timeout, int maxResults)`; `SearchHit(String uri, String label)` beside it, framework-free like `QueryResult`.
- `SparqlSearchPort` (out-adapter `spiegel-adapter-out-sparqlendpoint`, `repository`): built per search endpoint with the data source's URL, the tenant's query template, the per-level credential keys and the platform's secret store (FR-AC-03), like `SparqlQueryPort`. It replaces `{query}` with the keyword escaped as a SPARQL string literal (backslash and double quote escaped, line breaks replaced by a space), runs the SELECT with the data source's time-out through the same HTTP builder, and maps the rows: the first result variable is the subject IRI, `?label` its optional label (the front-page block convention, FR-HTML-09); rows are grouped by subject in result order, the first label wins, and the iteration stops at `maxResults` hits.
- `TenantConfiguration.SearchSettings(String queryTemplate, int maxResults)` — appended as ONE component after `portalEntries` (insertion position documented in the javadoc, like features 024–033); `DEFAULT` is the Virtuoso `bif:contains` template on `rdfs:label` and 50 results; bounds 1–10000. `TenantProperties.SearchSettingsProperties(String queryTemplate, Integer maxResults)` appended at the end likewise; `ApplicationConfig.searchSettingsOf` maps it, and a invalid bound fails the boot at the mapping.
- `ApplicationConfig.searchPorts` bean: a `Map<String, SearchPort>` keyed by `tenantName:endpointPath` (the query-catalog precedent), holding a `SparqlSearchPort` per configured `search` endpoint whose resolved data source (the endpoint's own when named, else the tenant's default) is a configured SPARQL data source.
- `EndpointRouteRegistrar` registers the `search` kind: the handler gets the endpoint's `DataSourceBinding` (time-out, result ceiling) and the `SearchPort` from the map; without either, the page answers "search unavailable".
- `SearchEndpointHandler` (web adapter, `endpoint`): negotiates like the page and portal handlers (HTML default, RDF for an RDF Accept header, 406 when nothing matches). HTML renders `search.html` with the form, the keyword, the results and the unavailable/failed notes; RDF builds a minimal `hydra:Collection` at the search URI (with `?q=…` when searching). The template is policy-checked once per boot (`QueryPolicy.check` on the raw template — it still parses because `{query}` sits inside a string literal); a rejected template makes search unavailable. Outcomes are cached per boot per keyword in a `ConcurrentHashMap`, failures included, like the front-page blocks.
- `search.html` (Thymeleaf, own template): the search form (`GET`, input `q`), the results list linking to the subject URIs, the "No results", "Search could not be completed" and "Search is unavailable for this domain" notes; CSP `default-src 'self'` (no inline script).

## Test Strategy

- `SearchIntegrationTest` (web adapter, stub `SearchPort` and stub `QueryPort` binding): results link to their subjects with labels and the URI fallback; the form carries the searched keyword; empty `q` shows just the form; RDF answers a `hydra:Collection` with the members; the same keyword queries the port once per boot (cache); a failing keyword shows the note; a tenant without a data source shows the unavailable page; an unknown tenant host gets 404.
- Existing integration tests keep passing unchanged: the new `TenantConfiguration`/`TenantProperties` component is appended at the end and every canonical-constructor call site passes one more `null` (the compact constructors apply the defaults), and the registrar takes the search-port map through an `ObjectProvider`, so a context without the bean gets an empty map.

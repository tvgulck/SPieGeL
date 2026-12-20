# Feature 023: Inverse relations on document pages (FR-HTML-05)

**Status:** Draft
**Created:** 2026-12-20
**Branch:** `feature/023-inverse-relations` (feature 023)

---

## Problem Statement

FR-HTML-05: users can explore beyond one resource — which resources refer to it, with a bounded count per relation and the referring resources as a paged list. Feature 004 already serves the paged lists of [ADR 0015](../../adr/0015-paged-lists-as-resources.md) on document URIs: `?_property=…` lists the values of a large property, `?_inverse=…` the resources that refer to the subject through one predicate, and bare `?_inverse` the overview of incoming predicates with a count each. What was missing: `_inverse=…` was answered for *any* predicate (ADR 0015, decision 4), so a caller could request costly lists the tenant never meant to publish, and the HTML document page (feature 005) showed no incoming relations at all — a reader could not see what refers to a resource, let alone follow the referrers.

This feature closes both gaps, keeping one rule for HTML and RDF: the tenant declares which predicates are **inverse-able** (`inverse-properties`, default empty), `_inverse=<predicate>` answers a paged Hydra list only for those predicates — any other predicate gets the `404` problem, like a property that is not large — and the HTML document page shows, per declared predicate, a bounded count of the referring resources and the link to its paged list.

## Goals

- `_inverse=<predicate>` (a prefixed name such as `skos:broader`) on a document URI answers a paged Hydra list of the resources that refer **to** the described resource through that predicate — the same paging parameters (`_page`), the same `hydra:Collection`/`hydra:PartialCollectionView` shape and the same `LIMIT N+1` queries as the `_property` lists of feature 004 (ADR 0015, decisions 1–3 and 6–8). The list URI is the document URI plus `?_inverse=…`.
- Only predicates the tenant declares in **`inverse-properties`** (prefixed names, default empty, validated like `large-properties`) are answered as an inverse list; any other predicate gets the `404` problem before any query. This narrows ADR 0015 decision 4 — see [ADR 0050](../../adr/0050-inverse-relations-are-paged-lists-like-large-properties.md). Bare `?_inverse` (the overview of incoming predicates with a count each) stays generic.
- The HTML document page shows an **inverse-relations block**: for each declared inverse-able predicate, the bounded count of the referring resources — the exact count, or "more than 1000" above the ceiling of ADR 0015 decision 8, or 0 when nothing refers through it — and a link to the paged list `?_inverse=<predicate>`.
- The counts come from the **cached overview graph of the bare `?_inverse` list**, fetched through the same use case with the profile `list` and cached under the same key as a bare `?_inverse` request, so the block and the overview page share one cache entry and one query per resource per data version. A resource without incoming relations yields an empty graph, which the repository reports as not found; the page treats that as count zero, not as a `404`.
- RDF responses are unchanged: incoming relations stay out of the description itself (ADR 0006, ADR 0032) and are reachable only through the lists.

## Non-Goals

- **Incoming relations inside the description** (RDF or the JSON-LD embed): only a profile's own queries can add them (ADR 0032); the default queries do not.
- **Counts on RDF list pages beyond the overview**: `hydra:totalItems` appears only where the overview query emits it (ADR 0015, decision 8).
- **A per-predicate count query**: one overview query serves all declared predicates.
- **Search within lists, hierarchy components, collection tables**: other rows of FR-HTML-05, other features.
- **Changing the SPARQL-side list queries**: the inverse page, has-more and overview templates of feature 004 (`ListQueries`) are reused unchanged.

## User Stories

### Story 1: Page through the resources that refer to a resource

**As a** consumer or component
**I want** the resources that refer to a subject through one predicate as a paged list at the subject's `doc` URI
**So that** I can go through all referrers without SPARQL

**Acceptance criteria:**

- [ ] **AC-1.1** Given a document endpoint `/doc/{concept}/{id}`, the tenant declaring `imjv:stof` in `inverse-properties` and a page size of 2, and three resources referring through `imjv:stof` When a client requests `GET /doc/organisatie/42?_inverse=imjv:stof` with `Accept: text/turtle` Then the response is `200` with a `hydra:Collection` at `…/doc/organisatie/42?_inverse=imjv:stof`, the first two referrers as `hydra:member` with their labels, and a `hydra:PartialCollectionView` with `hydra:first` and `hydra:next` to `…&_page=2`
- [ ] **AC-1.2** When a client requests page 2 Then the page holds the remaining referrer, `hydra:previous` and `hydra:first`, and no `hydra:next`
- [ ] **AC-1.3** The use case is called with the profile `list` and the variables `inverse` (the predicate expanded to its full IRI with the tenant's prefixes), `collection` (the list URI), `page` and `pageSize`

### Story 2: See the inverse relations on the HTML page

**As a** reader of a document page
**I want** per inverse-able predicate a bounded count and a link to the paged list
**So that** I can see what refers to the resource and explore the referrers

**Acceptance criteria:**

- [ ] **AC-2.1** When a client requests `GET /doc/organisatie/42` with `Accept: text/html` and the tenant declares `imjv:stof` and `skos:broader` inverse-able Then the page shows a link to `…/doc/organisatie/42?_inverse=imjv:stof` with the exact count of referrers, and a link to `…?_inverse=skos:broader` with "more than 1000" when that count ran into the ceiling
- [ ] **AC-2.2** When the resource has no incoming relations Then the page still renders and every declared predicate counts 0
- [ ] **AC-2.3** The counts are served from the cache: a second identical GET runs no further list query

### Story 3: Unknown inverse predicates are not lists

**As a** tenant
**I want** `_inverse` answered only for the predicates I declare
**So that** callers cannot request costly lists I never meant to publish

**Acceptance criteria:**

- [ ] **AC-3.1** When a client requests `GET /doc/organisatie/42?_inverse=co:element` (a prefixed name not in `inverse-properties`) Then the response is the `404` problem, without any query
- [ ] **AC-3.2** An `_inverse` value that is not a prefixed name stays a `400` invalid-request problem (feature 004)

## Technical Design

- `TenantProperties` (bootstrap) and `TenantConfiguration` (web adapter) gain `inverseProperties` (`inverse-properties` in YAML), mapped like `large-properties` in `ApplicationConfig`; the compact constructors default it to an empty list and `ConfigurationValidator` refuses entries that are not prefixed names. All canonical-constructor call sites were updated.
- `DocumentEndpointHandler` answers `_inverse=<predicate>` only when the predicate is in `tenant.inverseProperties()`; otherwise it throws `ResourceNotFoundException` before any query, like a property that is not large. Bare `_inverse` is not gated.
- For an HTML document page (not a list page) of a tenant with declared inverse properties, the handler fetches the raw overview graph through `GetResourceUseCase` with the profile `list` and an `SpResource` whose variables carry `collection` = `<doc>?_inverse`, `page` and `pageSize` (no `inverse` variable, so the SPARQL side chooses the overview query), cached under the same key as a bare `?_inverse` request (`list:_inverse:_page=1`); a `ResourceNotFoundException` means no incoming relations and counts zero.
- New `InverseRelations` (web adapter) turns the overview graph into the view entries — per declared predicate its prefixed name, the list URI and the bounded count (`hydra:totalItems`, else "more than 1000" on the `spiegel:hasMore` marker, else 0) — which `description.html` renders as an "Incoming relations" block. `HtmlView` always carries the (possibly empty) `inverseRelations` key.
- The application layer and the SPARQL-side queries are unchanged: the inverse page and has-more templates fetch the referring subjects with `LIMIT N+1` like the property lists (feature 004), wired through `GetResourceService`/`ResourceRepository` with the profile `list`.

## Test Strategy

- `InverseRelationsIntegrationTest` (modelled on `PagedListIntegrationTest`): the inverse list answers with the referring resources as a Hydra collection, paging works (`_page=2` has `previous` and no `next`), the HTML page shows the inverse links with the exact count, the "more than 1000" ceiling text and zero counts for a resource without incoming relations, the overview is cached (one list query for two identical GETs), an unknown `_inverse` predicate is the `404` problem without a query, and an inverse list of an unknown resource is `404`.
- `PagedListIntegrationTest` declares `imjv:stof` inverse-able in its tenant; `ConfigurationValidatorTest` covers the `inverse-properties` validation and default.

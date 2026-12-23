# Feature 042: A generic query-based collection endpoint (FR-EP-06)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/042-query-collection` (feature 042)

---

## Problem Statement

FR-EP-06: a collection endpoint offers a list of resources that does not belong to one subject, unlike the paged lists of FR-RA-07, which list the values of one property of one resource. [Open question 45](../../analysis/06-open-questions.md#architecture-and-operations) left three things open: whether a configured query selects the members, whether a client can filter and sort, and whether the collection reuses the pages and Hydra links of [ADR 0015](../../adr/0015-paged-lists-as-resources.md). The `collection` kind of [ADR 0031](../../adr/0031-configure-endpoints-by-kind.md) was reserved for this; feature 022 (FR-HTML-05) already uses that kind for a **subject-bound** collection — the `skos:member` members of one subject's collection, configured with a resource template. A domain that wants to publish a list that is not bound to one subject — all concepts of a scheme, all emissions of a year — had no way to do so by configuration alone.

## Goals

- A `collection` endpoint can be configured with its own SPARQL **`query`**. When the query is set, the collection listing runs that query instead of the member query, and the path then has **no resource template**: the endpoint lists the query's results, not one subject's members.
- The listing is **paged like the existing paged lists** (ADR 0015): `?_page=N` picks the page, the answer is the page graph rendered as a `hydra:Collection` at the list URI (the request URI plus the canonical `_page` parameter) with its `hydra:PartialCollectionView` linking first, previous and next, and the store's has-more marker consumed into `hydra:next`.
- The configured query is served as the endpoint's profile **`list`** in the query catalog (ADR 0032), so it may use the paging variables of ADR 0015 (`?collection`, `?page`, `?pageSize` and the derived `?listLimit`, `?listOffset`, `?pageSizeLimit`, `?hasMoreLimit`, `?hasMoreOffset`); `?resource` is bound to the request URI. The configured query wins over a profile `list` of the same endpoint.
- A query collection is cached and revalidated like any description (ADR 0020): the cache key and the entity tag differ per page, a matching `If-None-Match` answers `304` without a query, and the alternate and `Content-Location` URLs carry the page parameter.
- **Subject-bound collections keep working unchanged**: a `collection` endpoint without a `query` still serves the subject's description plus its members through the negotiated profile (feature 022).
- The validator refuses a `query` on every other endpoint kind, and no longer requires a resource URI template from a collection endpoint that carries a query.

## Non-Goals

- **Client-side filtering and sorting** (open question 45): the configured query alone decides what the collection contains; `_property` and `_inverse` do not apply to a query collection, and there is no `_search` or sort parameter.
- Changing the subject-bound collection of feature 022, the paged lists of ADR 0015, or the profile negotiation of ADR 0032.
- A new endpoint kind: the query collection stays the existing `collection` kind, distinguished by the presence of `query`.

## User Stories

### Story 1: List the results of a configured query, paged

**As a** visitor of the domain
**I want** a collection endpoint that lists the results of the tenant's configured query, page by page
**So that** I can browse a list that does not belong to one subject, such as all concepts of a scheme

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with a `collection` endpoint configured with a `query` and without a resource template, when `GET /collection/all`, then the answer is a `hydra:Collection` at the request URI whose `hydra:member`s are the query's results, with a `hydra:view` linking `hydra:first` and, when the store signalled more rows, `hydra:next` at `?_page=2`
- [ ] **AC-1.2** When `GET /collection/all?_page=2`, then the answer lists the second page's members, with `hydra:previous` linking back to the first page and `hydra:next` only when more rows exist
- [ ] **AC-1.3** When `_page` is not a positive integer, then the answer is the `400` problem (ADR 0015, decision 3)
- [ ] **AC-1.4** The listing runs as the profile `list` with the paging variables of ADR 0015 (`collection`, `page`, `pageSize`) on the endpoint's own configuration key

### Story 2: Revalidate and negotiate a query collection like any description

**As a** Linked Data client
**I want** the same caching, entity tags and format negotiation as the other endpoints
**So that** I can revalidate and pick a format without special cases

**Acceptance criteria:**

- [ ] **AC-2.1** Each page is cached under its own key; a repeating request for the same page does not re-run the query, and a matching `If-None-Match` answers `304` without a query (ADR 0020)
- [ ] **AC-2.2** The `Link` alternate URLs and the `Content-Location` of a page carry the canonical `_page` parameter, so every format of a page points at the same page (AC-3.9)
- [ ] **AC-2.3** As HTML the page renders the collection's label — the query may emit one — and its members as links (FR-HTML-05)

### Story 3: Keep subject-bound collections unchanged

**As a** publisher of the domain
**I want** my existing subject-bound collections to keep working exactly as before
**So that** the new capability breaks no existing configuration

**Acceptance criteria:**

- [ ] **AC-3.1** A `collection` endpoint without a `query` still serves the subject's description plus its `skos:member` members as a `hydra:Collection` at the request URI, through the negotiated profile, not the `list` profile
- [ ] **AC-3.2** The validator still requires a resource URI template from a subject-bound collection, and refuses a `query` on a `document`, `redirect` or any other non-`collection` endpoint

## Technical Design

- **`EndpointProperties`** (bootstrap) and **`EndpointConfiguration`** (web adapter) gain one component **`query`**, appended at the END of both records per the insertion-position rule; every canonical-constructor call site in the repo gained one trailing argument. `ApplicationConfig.toEndpointConfiguration` maps it through, and `ApplicationConfig.queryCatalog` registers the configured query of a `collection` endpoint as the queries of the endpoint's profile `list` (`ListQueries.LIST_PROFILE`), winning over a profile `list` of the same endpoint; an endpoint without a query contributes nothing, so the catalog falls back to the shipped list templates.
- **`ConfigurationValidator`** refuses a non-blank `query` on any kind but `collection` ("only a collection endpoint takes a query (FR-EP-06)"), and skips the resource-template requirement for a collection endpoint whose query is set (its template variables are still checked when a template is present).
- **`CollectionEndpointHandler`** branches to `doServeQueryCollection` when the endpoint's query is set. The branch parses the request with **`ListRequest.ofPage`** (new factory: a page-only list request; `ListRequest` gains no record component, so the in-flight `_search` component of the search feature stays the only append), builds the list URI as the request URI plus the canonical query string (`ListRequest.uri` now returns the document URI itself when the query string is empty, as on the first page), and stands in a `SpResource` split from the request URI itself (namespace, pad, local id) with the variables `collection`, `page`, `pageSize` and `describes`. There is no subject resource, so no resource template, no `foaf:primaryTopic`; a move or removal the query records about the request URI is answered like on a subject-bound collection (301/410).
- The page is fetched through the existing `cachedGraph` with the profile `list` and a cache key whose profile part is `list:_page=N`, so every page has its own cache entry and entity tag; the graph is rendered by the existing **`HydraListPage.render`** as a `hydra:Collection` at the list URI with its `hydra:PartialCollectionView`, and served in every format including HTML, with the alternate and `Content-Location` URLs extended with the page's canonical query string.
- The SPARQL side needs no change: `SparqlEndpointRepository.bindingsOf` already derives the paging window (`?listLimit`, `?listOffset`, `?pageSizeLimit`, `?hasMoreLimit`, `?hasMoreOffset`) from the `page` and `pageSize` variables and binds `?resource` to the resource IRI — here the request URI.

## Test Strategy

- `QueryCollectionIntegrationTest` (web adapter, nested `TestApp` with `@Import` like the other endpoint tests): a stub `GetResourceUseCase` answers the query collection only for the profile `list` with the paging variables, page 1 with two members and a has-more marker, page 2 with one member. Tests: the first page is a `hydra:Collection` at the request URI with `hydra:first`/`hydra:next` and the marker consumed; the second page has `hydra:previous` and no `hydra:next`; the alternate links carry `?_page=2`; the HTML page renders the label and the members as links; each page is cached under its own key and revalidates with its ETag (`304` without a query); an invalid `_page` gives the `400` problem; and the subject-bound collection next to it keeps working unchanged through the negotiated profile.
- `QueryCollectionCatalogTest` (bootstrap): the configured query is served as the `list` profile of the endpoint; a collection without a query keeps the shipped list templates.
- `ConfigurationValidatorTest`: a query collection without a resource template passes; a `query` on a `document` endpoint is refused.

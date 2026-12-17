# Feature 004: Paged lists of large properties and incoming relations

**Status:** Draft
**Created:** 2026-12-17
**Branch:** `004-paged-lists`

---

## Problem Statement

A description cannot hold everything. A resource with a property that has many values — the members of a collection, the datasets of a catalogue, the children of a concept — either grows past any ceiling or is cut off, and the resources that refer to a subject (incoming relations) are not part of the description at all ([ADR 0006](../../adr/0006-resources-and-event-streams.md), [ADR 0032](../../adr/0032-configured-queries-define-a-description.md)). Yet the interactive components need exactly that follow-up data: the collection table pages through the members of a collection, the incoming-relations block pages through the referrers per predicate, the hierarchy loads the children of one node at a time. Building those queries in the browser, as the predecessor's components do, puts them outside the tenant configuration: they cannot be cached per access level, are not authorised, and expose the store's dialect to the client ([open question 24](../../analysis/06-open-questions.md#front-end)). Which vocabulary describes the pages ([open question 35](../../analysis/06-open-questions.md#architecture-and-operations)) is answered by [ADR 0015](../../adr/0015-paged-lists-as-resources.md): Hydra.

This feature serves follow-up data as **paged lists with their own URI**, on the subject's `doc` URI with reserved query parameters (`_property`, `_inverse`, `_page`), as Linked Data in JSON-LD and Turtle like any other resource, so that HTML exploration and RDF follow one rule (FR-RA-07). The decisions behind this feature are recorded in ADR 0015; this spec states what the service must do, and refers to the ADRs for how.

## Goals

- Follow-up data are paged Hydra lists served as Linked Data: a list is a `hydra:Collection` whose members are `hydra:member`; a page is a `hydra:PartialCollectionView` with `hydra:first`, `hydra:previous` and `hydra:next`. The last page has no `hydra:next`, so a component knows there is more without a total.
- `_property=…` lists the values of a property declared large in the tenant configuration; `_inverse=…` lists the resources that refer to the subject through one predicate, and `_inverse` alone gives the overview of incoming predicates with a bounded count each.
- The description itself holds the first *N* values of a large property and a `hydra:view` link to the list (FR-RA-07).
- Each member comes with its label, chosen by the tenant's language priority (FR-HTML-10), so that a table, a pager or a tree can show it without another request.
- Pages have a fixed size — 100 by default, configurable per tenant and per property, with a maximum — and a stable order by IRI. Each page is queried with `LIMIT N+1`, so the *hasMore* marker needs no `COUNT`.
- `hydra:totalItems` is given only when the count is exact and under the ceiling.
- Lists follow the same flow as descriptions: tenant, access level, cache under the data version with the access level in the key, and bounded queries.
- The JSON-LD of a list uses a fixed Hydra context published by SPieGeL at `/context/hydra.jsonld`; Turtle carries the same triples.

## Non-Goals

- **Collection endpoints** that list resources not belonging to one subject (FR-EP-06, [open question 45](../../analysis/06-open-questions.md#architecture-and-operations)): a later feature. The `collection` kind of [ADR 0031](../../adr/0031-configure-endpoints-by-kind.md) stays reserved.
- **Event streams and TREE** ([ADR 0006](../../adr/0006-resources-and-event-streams.md)): lists fragment by page, not by a value such as time.
- **HTML rendering of the lists** (FR-HTML-05 uses the same pages): feature 005.
- **The cache itself, entity tags and `304`** (NFR-OPS-03, [ADR 0020](../../adr/0020-cache-key-and-entity-tag.md)), **a ceiling on descriptions, backpressure and rate limiting** (NFR-OPS-09, NFR-OPS-02, NFR-OPS-08): feature 002. This feature already stores its pages in that cache, keyed with the access level, and runs its queries within the same timeout and bounded pool once those exist.
- **A cursor instead of `_page`**: only if offsets on deep pages prove too slow (the consequences of [ADR 0015](../../adr/0015-paged-lists-as-resources.md)); the URIs clients follow, `hydra:next`, do not change.
- **Profiles on lists** (FR-CN-03) and **access levels beyond public** (FR-AC-*): phase 2. In phase 1 every caller is public, but the cache key still carries the access level, so the mechanism is already correct.
- **A per-tenant Hydra context**: the context of a list is fixed and published by SPieGeL (decision 10 of ADR 0015), not per tenant as the description context of feature 003.
- **Bulk channels** — SPARQL, dumps, event streams (FR-RA-07): a description is not a bulk channel.
- **A `_size` parameter per request**: the page size is configuration only.

## Users and Context

**Primary users:** the interactive components of the web application — the collection table, the incoming-relations block, the hierarchy — which request a list URI as JSON-LD with SPieGeL's fixed context and follow `hydra:next`; and harvesters and other RDF clients, which request the same list as Turtle.

**Secondary users:** the Linked Data team, who declare large properties and page sizes in the tenant configuration; and operators who trace a failed list request.

**Usage context:** a consumer reads a description, sees the first *N* values of a large property and the `hydra:view` link, and requests the list to page through all values; a component requests `?_inverse=…` to show what refers to the subject. Requests for pages may come in a burst while one list is explored.

**Terms:** a *domain* is a body of published data, served by SPieGeL as a *tenant*, as in [feature 001](../001-dereference-resource-as-rdf/spec.md); a *list* is the paged set of values of one property of a subject, or of the resources that refer to it; a *page* is one fixed-size slice of a list. See the [glossary](../../analysis/01-context/glossary.md).

**User mental model:** a list is a resource with its own URI, like any other; its pages are linked with `first`, `previous` and `next`, and "is there more?" is answered by the presence of `hydra:next`, not by a total.

## User Stories

### Story 1: Request the paged list of a large property

**As a** consumer or component
**I want** the values of a large property as a paged list at the subject's `doc` URI
**So that** I can go through all values without the description holding them

**Acceptance criteria:**

- [ ] **AC-1.1** Given a document endpoint `/doc/collectie/{id}`, the tenant declaring `co:element` as a large property, and the subject holding values of it When a client requests `GET /doc/collectie/dossier?_property=co:element` with `Accept: text/turtle` Then the response is `200` in Turtle, and its graph holds `<https://data.example.org/doc/collectie/dossier?_property=co:element> a hydra:Collection` with a `hydra:member` for each value of the first page
- [ ] **AC-1.2** Given the same request When it is answered Then the members are ordered by IRI, ascending, and each member appears with one label, chosen by the tenant's language priority (FR-HTML-10)
- [ ] **AC-1.3** Given the list has more than one page When the first page is requested Then the collection has `hydra:view` to the requested page, described as a `hydra:PartialCollectionView` with `hydra:first` and `hydra:next`, and no `hydra:previous`; all page URIs are absolute, formed from the tenant's base (FR-EP-04)
- [ ] **AC-1.4** Given a middle page, such as `?_property=co:element&_page=2` When it is requested Then the page has `hydra:first`, `hydra:previous` (page 1) and `hydra:next` (page 3)
- [ ] **AC-1.5** Given the last page When it is requested Then it has no `hydra:next`
- [ ] **AC-1.6** Given the exact count of members is known and at most the ceiling, for example 1,000 When the list is returned in RDF Then it has `hydra:totalItems` with that count; given the count is above the ceiling, or not exact Then `hydra:totalItems` is absent
- [ ] **AC-1.7** Given a property that is not declared large When `?_property=…` is requested for it Then the response is `404` with problem type `not-found`, and no query is sent
- [ ] **AC-1.8** Given `_property` with a prefix the tenant does not configure, or a value that is not a prefixed name When the list is requested Then the response is `400` with problem type `invalid-request`
- [ ] **AC-1.9** Given the list URI with a format suffix or `_format`, such as `/doc/collectie/dossier.ttl?_property=co:element` or `?_property=co:element&_format=ttl` When it is requested Then the response is in that format with the same list (FR-CN-02)
- [ ] **AC-1.10** Given an `id` URI with a list parameter, such as `GET /id/collectie/dossier?_property=co:element` When the redirect endpoint answers Then the response is `303` with `Location` `/doc/collectie/dossier?_property=co:element`, the query string carried over as in FR-1 of [feature 001](../001-dereference-resource-as-rdf/spec.md)
- [ ] **AC-1.11** Given the subject exists but holds no values of the large property When its list is requested Then the response is `200` with a `hydra:Collection` with no members and no `hydra:next`; given the subject has no triples at all Then the response is `404` with problem type `not-found` (as AC-2.6 of feature 001)

### Story 2: Request incoming relations

**As a** consumer or component
**I want** the resources that refer to the subject, per predicate, as a paged list, and an overview of the incoming predicates with a count each
**So that** I can see what links to the subject without SPARQL

**Acceptance criteria:**

- [ ] **AC-2.1** Given `GET /doc/stof/benzeen?_inverse=imjv:stof` When it is requested Then the response is `200` with a `hydra:Collection` whose members are the resources that refer to `<…/id/stof/benzeen>` through `imjv:stof`, paged as in Story 1
- [ ] **AC-2.2** Given any predicate, whether or not it occurs in the data When `?_inverse=<predicate>` is requested Then the list is answered, possibly with no members, because incoming relations are generic
- [ ] **AC-2.3** Given `GET /doc/stof/benzeen?_inverse` without a value When it is requested Then the response is `200` with an overview: one entry per incoming predicate, each linking to its list (`?_inverse=<predicate>`) and carrying a bounded count
- [ ] **AC-2.4** Given a count at most the ceiling, for example 1,000 When the overview is returned Then that count is exact, is cached per data version (NFR-OPS-03), and appears as `hydra:totalItems`; given a count above the ceiling Then it is reported as "more than 1,000" and `hydra:totalItems` is absent
- [ ] **AC-2.5** Given `_property` and `_inverse` in one request When it is requested Then the response is `400` with problem type `invalid-request`
- [ ] **AC-2.6** Given the incoming relations When the description of the subject is returned Then it holds them only when the endpoint's own queries fetch them ([ADR 0032](../../adr/0032-configured-queries-define-a-description.md)); the lists of this story remain the way to page through a large number of them, as [ADR 0006](../../adr/0006-resources-and-event-streams.md) requires

### Story 3: Page through a list

**As a** component with a pager
**I want** fixed-size pages in a stable order, and to know from the page itself whether there is a next one
**So that** I never need a total to page

**Acceptance criteria:**

- [ ] **AC-3.1** Given no page-size configuration When a list is requested Then the page size is 100
- [ ] **AC-3.2** Given a page size configured per tenant or per property When a list is requested Then that size applies; given a configuration above the maximum When the service starts Then it refuses the configuration and names the violation
- [ ] **AC-3.3** Given page *n* of size *N* When the page is fetched Then the query runs with `LIMIT N+1` and an offset of `(n-1)*N`; the *N*+1-th row is not returned but serves as the *hasMore* marker: its presence alone produces `hydra:next`, and no `COUNT` runs to decide it
- [ ] **AC-3.4** Given one data version When the same `_page=N` is requested twice Then the members are the same: members are ordered by IRI, ascending, before the offset is applied
- [ ] **AC-3.5** Given `_page=1` When it is requested Then the response is the first page, the same as without `_page`
- [ ] **AC-3.6** Given `_page=0`, a negative number or a non-numeric value When it is requested Then the response is `400` with problem type `invalid-request`
- [ ] **AC-3.7** Given a `_page` beyond the last page When it is requested Then the response is `404` with problem type `not-found`
- [ ] **AC-3.8** Given a list of 250 members and a page size of 100 When page 3 is requested Then it has 50 members and no `hydra:next`, and page 2 has `hydra:next` to page 3

### Story 4: Find the list from the description

**As a** consumer
**I want** the description to hold the first *N* values of a large property and a link to the full list
**So that** I can see some values at once and follow the link for the rest (FR-RA-07)

**Acceptance criteria:**

- [ ] **AC-4.1** Given a subject with a large property When its description is returned in any RDF format Then it holds the first *N* values of that property, ordered by IRI, where *N* is declared with the large property (a shared default, overridable per tenant and per property)
- [ ] **AC-4.2** Given the same description Then it holds `hydra:view` from the `doc` URI to the absolute list URI, such as `https://data.example.org/doc/collectie/dossier?_property=co:element`, formed from the tenant's base (FR-EP-04)
- [ ] **AC-4.3** Given a property that is not large When the description is returned Then it holds all its values as before, and no `hydra:view` for it
- [ ] **AC-4.4** Given the description and the list of the same subject When both are returned Then the description's first *N* values are the first page of the list

### Story 5: Read a list as JSON-LD with the fixed Hydra context

**As a** web developer or component
**I want** the JSON-LD of a list to use SPieGeL's fixed Hydra context at a stable URI on the tenant's own host
**So that** I can read plain keys such as `member`, `next` and `label` without a per-tenant context

**Acceptance criteria:**

- [ ] **AC-5.1** Given a list When it is requested with `Accept: application/ld+json`, as a `.jsonld` URL, or with `_format=jsonld` Then the response is `200` with `Content-Type: application/ld+json`, and its `@context` is the absolute `https://data.example.org/context/hydra.jsonld`, formed from the tenant's base
- [ ] **AC-5.2** Given any tenant When `GET /context/hydra.jsonld` is requested Then the response is `200` with `Content-Type: application/ld+json` and the fixed context file that SPieGeL ships, served through an endpoint of the kind `static` ([ADR 0031](../../adr/0031-configure-endpoints-by-kind.md)), with long-lived caching such as `Cache-Control: public, max-age=31536000, immutable`; the file is identical on every host and is never fetched from another host at run time (NFR-SEC-06)
- [ ] **AC-5.3** Given the JSON-LD of a list When it is read Then `member`, `first`, `previous`, `next`, `view` and `totalItems` are the short keys the fixed context defines, and each member's label is under `label`
- [ ] **AC-5.4** Given a configuration whose own `static` endpoint could also match `/context/hydra.jsonld` When the service starts Then it refuses the configuration and names the conflict, because `/context/` is reserved (AC-3.7 of [feature 003](../003-framed-json-ld-and-plain-json/spec.md))
- [ ] **AC-5.5** Given a list When it is requested with `Accept: application/json` only Then the response is `200` with `Content-Type: application/json` and the same document as the JSON-LD representation, with `Link: <…/context/hydra.jsonld>; rel="http://www.w3.org/ns/json-ld#context"` (feature 003, FR-CN-11)
- [ ] **AC-5.6** Given the same list requested as Turtle and as JSON-LD When both bodies are parsed into RDF graphs Then the graphs hold the same triples

### Story 6: Configure large properties and page sizes

**As a** member of the Linked Data team
**I want** to declare which properties are large, with their page size, in the tenant configuration
**So that** no release of SPieGeL is needed when a domain grows a new large property

**Acceptance criteria:**

- [ ] **AC-6.1** Given the shared defaults When the service starts Then the properties the components need are large by default, such as `skos:hasTopConcept`, `skos:narrower`, `dcat:dataset` and `dcat:catalog` (decision 4 of [ADR 0015](../../adr/0015-paged-lists-as-resources.md))
- [ ] **AC-6.2** Given a tenant When its YAML declares a large property with a page size — under `spiegel.defaults` for all tenants, or under the tenant, with a specific endpoint able to override it — When the service starts Then the declaration is bound and validated ([ADR 0028](../../adr/0028-tenant-configuration-in-yaml.md), decision 7.4)
- [ ] **AC-6.3** Given a declared page size above the maximum, a preview size *N* above the page size, or a property that is not a valid prefixed name When the service starts Then it refuses the configuration and names each violation
- [ ] **AC-6.4** Given a large property When its pages are queried Then SPieGeL's default query template runs with `LIMIT N+1`, with `?resource` and `?property` bound as terms; a tenant can replace the default or add its own query in the configuration, as with any default query ([ADR 0028](../../adr/0028-tenant-configuration-in-yaml.md), decision 7.3; query templates are trusted configuration, not checked against the query policy, [ADR 0011](../../adr/0011-query-policy.md))
- [ ] **AC-6.5** Given `_property` names a property with a prefix the tenant configures When the list is requested Then the prefixed name resolves to the full IRI through the tenant's prefixes (FR-SPARQL-03)

## Functional Requirements

### FR-1: List URIs and the reserved parameters

**Must:**
- answer `_property=<prefixed name>` on a document endpoint as the paged list of the values of that property of the subject (FR-RA-07, [ADR 0015](../../adr/0015-paged-lists-as-resources.md), decision 3);
- answer `_inverse=<prefixed name>` as the paged list of the resources that refer to the subject through that predicate, for any predicate (decision 4);
- answer `_inverse` without a value as the overview of incoming predicates with a bounded count each;
- answer `_page=<n>` as page *n* of the list named by `_property` or `_inverse`, with page 1 the default;
- reserve no path segment for lists: the parameters live on the subject's `doc` URI, so they cannot collide with URI templates, including hierarchical ones such as ELI;
- carry the list parameters over a `303` from an `id` URI, like any query string (FR-1 of [feature 001](../001-dereference-resource-as-rdf/spec.md));
- resolve prefixed names in `_property` and `_inverse` with the prefixes the tenant configures (FR-SPARQL-03), and bind the resulting IRI as a term in the queries, never as text (NFR-SEC-04);
- form every list and page URI in a response (`hydra:first`, `hydra:previous`, `hydra:next`, `hydra:view`, `Link`, `Content-Location`) as an absolute URI from the tenant's base (FR-EP-04).

**Must not:**
- answer `_property` for a property that is not declared large: `404`, without a query;
- combine `_property` and `_inverse` in one request: `400`;
- accept `_page` with a value that is not a positive whole number: `400`.

### FR-2: The Hydra shape of a list and its pages

**Must:**
- describe a list as a `hydra:Collection` at the list URI, with `hydra:member` for the members of the requested page;
- describe the requested page as a `hydra:PartialCollectionView`, linked from the collection with `hydra:view`, carrying `hydra:first` always, `hydra:previous` on every page but the first, and `hydra:next` whenever there are more members (decision 2); the page names the collection it is a view of, so that a page says in RDF which list it belongs to (FR-RA-07);
- put `hydra:totalItems` only when the count is exact and at most the ceiling (decision 8);
- order members by IRI, ascending, and keep the order stable within one data version.

**Must not:**
- emit `hydra:next` on the last page, or a `hydra:totalItems` that is not exact or is above the ceiling;
- order members by anything that changes within one data version.

### FR-3: Paging mechanics

**Must:**
- use a fixed page size per list: 100 by default, configurable per tenant and per property, with a maximum that the configuration is checked against at start-up (decision 7);
- query each page with `LIMIT N+1` and an offset, within the same timeout, bounded pool and result ceiling as any query (NFR-OPS-02, NFR-OPS-09);
- treat the *N*+1-th row as a *hasMore* marker only: it is not a member, and its presence alone produces `hydra:next`; no `COUNT` runs to decide it;
- answer `_page=1` as the first page, and a `_page` beyond the last page with `404`.

**Must not:**
- let a request choose the page size: a `_size` parameter does not exist;
- change the page size between pages of one list.

### FR-4: The description's link to its lists

**Must:**
- hold in the description the first *N* values of every large property of the subject, ordered by IRI, where *N* is declared with the large property, plus a `hydra:view` from the `doc` URI to the absolute list URI (FR-RA-07, decision 5);
- fetch those first *N* values with the same default query template as the first page, so that the description's values and the first page agree (AC-4.4).

**Must not:**
- page a property that is not declared large, or add a `hydra:view` for one;
- let the default queries fetch more than the first *N* values of a large property (the description ceiling of NFR-OPS-09 still applies).

### FR-5: Labels of the members

**Must:**
- give each member of a page one label, chosen by the tenant's language priority list (FR-HTML-10), for example `nl`, then `en`, then a label without a language tag, then any other language;
- fetch the labels with a default query template that takes `?resource` and `?lang` bindings, run in batches with a cap on their number (NFR-OPS-09).

**Must not:**
- fetch labels from the web while a request is handled (NFR-SEC-06, FR-HTML-11);
- drop a member that has no label: it remains a member, with no label triple.

### FR-6: Incoming relations and their bounded counts

**Must:**
- answer `_inverse=<predicate>` for any predicate, because incoming relations are generic (decision 4);
- answer `_inverse` alone as an overview: one entry per incoming predicate, each linking to its list (`?_inverse=<predicate>`) and carrying a count;
- run a count only up to the ceiling, for example 1,000; above it, report "more than 1,000" and omit `hydra:totalItems` (decision 8);
- cache the counts per data version (NFR-OPS-03).

**Must not:**
- add incoming relations to the description itself ([ADR 0006](../../adr/0006-resources-and-event-streams.md), [ADR 0032](../../adr/0032-configured-queries-define-a-description.md)); the lists are the way to reach them.

### FR-7: Large properties in the configuration

**Must:**
- declare large properties in the shared defaults under `spiegel.defaults` and per tenant in the YAML, with a page size and the preview size *N*, and let a specific endpoint override them ([ADR 0028](../../adr/0028-tenant-configuration-in-yaml.md), decision 7.4);
- ship the properties the components need in the shared defaults: `skos:hasTopConcept`, `skos:narrower`, `dcat:dataset` and `dcat:catalog` (decision 4 of ADR 0015);
- ship default query templates for one page of a large property and for the labels, taking bindings such as `?resource`, `?property` and `?lang`; a tenant replaces a default or adds its own, as with any query ([ADR 0028](../../adr/0028-tenant-configuration-in-yaml.md), decision 7.3);
- validate at start-up: page size at most the maximum, preview size at most the page size, property a valid prefixed name; one violation refuses the configuration and is named.

**Must not:**
- require a code change or a release of SPieGeL for a new large property.

### FR-8: Formats and the fixed Hydra context

**Must:**
- offer a list in the same RDF formats as a description, with the same negotiation — suffix, then `_format`, then `Accept` (FR-CN-01, FR-CN-02, FR-CN-08) — including `Vary: Accept`, `Content-Location` and `rel="alternate"` links (FR-CN-04, FR-CN-06, FR-CN-07), and `HEAD` answered like `GET` (FR-CN-09);
- compact the JSON-LD of a list with a fixed Hydra context that SPieGeL publishes at `/context/hydra.jsonld` on every tenant host, through an endpoint of the kind `static`, with long-lived immutable caching (decision 10 of ADR 0015, [ADR 0031](../../adr/0031-configure-endpoints-by-kind.md));
- serve that context from a file SPieGeL ships, identical for every tenant, and never fetch it from another host at run time (NFR-SEC-06);
- refer to the context by its absolute URI from the tenant's base in `@context` and in the `Link` header of a plain-JSON response (feature 003, FR-CN-11);
- keep `/context/` reserved: refuse a configuration whose endpoint could match `/context/hydra.jsonld`.

**Must not:**
- use the tenant's description context of [feature 003](../003-framed-json-ld-and-plain-json/spec.md) for a list: the context of a list is fixed;
- serve a list as `text/html` in this feature: feature 005.

### FR-9: The same flow as a description: tenant, access level, cache

**Must:**
- run a list request through the same steps as dereferencing ([request flow, follow-up requests](../../analysis/05-architecture/request-flow.md#follow-up-requests-from-the-browser)): find the tenant and the endpoint, authorise, then look up the cache;
- authorise before the cache, and include the access level in the cache key (NFR-SEC-03): the key is the description key of [ADR 0020](../../adr/0020-cache-key-and-entity-tag.md) — tenant, endpoint, resource URI, access level — with the list's parameters (`_property` or `_inverse`, and `_page`) in place of the profile;
- store a page in the cache under the tenant's current data version, configuration version and SPieGeL version, so that it stays valid until one of them changes (NFR-OPS-03, [ADR 0018](../../adr/0018-personal-data-in-requests-and-caches.md));
- run the list's queries on the endpoint's data source, with the credentials of the caller's access level, within the bounded pool and the timeout (FR-AC-03, NFR-OPS-02), binding the resource IRI, the property and the language as terms (NFR-SEC-04);
- answer a list of a resource the caller may not see with the same `404` as one that does not exist (NFR-SEC-07, FR-URI-06).

**Must not:**
- build any list query in the browser or serve it through `/sparql` (decision 1 of ADR 0015; open question 24 is answered);
- cache a page of a non-public level under the public level, or let shared caches keep it: `Cache-Control: private` (NFR-PRIV-03, [ADR 0018](../../adr/0018-personal-data-in-requests-and-caches.md)).

## Non-Functional Requirements

### Performance

- A page is served like a description: from the cache with p95 ≤ 50 ms, and without the cache with median ≤ 150 ms and p95 ≤ 500 ms (NFR-PERF-01). `LIMIT N+1` keeps the answer to "is there a next page?" free of a `COUNT`; deep pages cost more, because the store sorts before it skips, which the cache per data version softens (the consequences of [ADR 0015](../../adr/0015-paged-lists-as-resources.md)).

### Security

- Values from a request (`_property`, `_inverse`, `_page`) enter queries only as bound terms, never as text (NFR-SEC-04).
- SPieGeL contacts only the data sources and the context file in its configuration, never a URL taken from a request (NFR-SEC-06).
- No existence disclosure: a list of a hidden resource answers `404`, indistinguishable from a missing one (NFR-SEC-07).
- Logs hold no parameter values other than `_format`, `_profile`, `_page`, `_property` and `_inverse` (NFR-PRIV-02).
- Every response, including list responses, carries `Access-Control-Allow-Origin: *` and exposes `Link`, `Location` and `Content-Location` to scripts (NFR-OPEN-01).

### Caching

- Pages and counts are cached under the data version with the access level in the key (NFR-SEC-03, NFR-OPS-03, [ADR 0018](../../adr/0018-personal-data-in-requests-and-caches.md), [ADR 0020](../../adr/0020-cache-key-and-entity-tag.md)); a page at a non-public level is `private`.
- The fixed Hydra context carries long-lived immutable cache headers, because a published version never changes.

## Error Scenarios

| Scenario | Expected Behavior |
|----------|-------------------|
| `_property` for a property that is not declared large | `404`, `not-found`, no query |
| Subject has no triples at all | `404`, `not-found` |
| List of a resource the caller may not see | `404`, `not-found`, indistinguishable from a missing resource (NFR-SEC-07) |
| `_property` or `_inverse` with an unknown prefix, or not a prefixed name | `400`, `invalid-request` |
| `_property` and `_inverse` in one request | `400`, `invalid-request` |
| `_page=0`, negative, or non-numeric | `400`, `invalid-request` |
| `_page` beyond the last page | `404`, `not-found` |
| No acceptable format, unknown `_format` or suffix | `406`, `not-acceptable` |
| Suffix and `_format` disagree, or an `Accept` header that cannot be parsed | `400`, `invalid-request` |
| Method other than `GET` or `HEAD` | `405`, `method-not-allowed`, `Allow: GET, HEAD` |
| Data source returns an error, refuses a query, or sends an unparseable result | `502`, `source-error`, `Cache-Control: no-store`, no store message or query text |
| Data source does not answer within the time-out | `504`, `source-timeout`, `Cache-Control: no-store` |
| Configuration invalid at start-up (page size above the maximum, invalid property name, endpoint that could match `/context/hydra.jsonld`) | Service refuses to start and names each violation |
| Any error of this feature | `application/problem+json` with a stable `type` under `https://w3id.org/spiegel/problem/`, whatever format was asked for (FR-CN-10, [ADR 0016](../../adr/0016-problem-details-for-errors.md)) |

## Open Questions

- If offsets on deep pages of very large lists prove too slow, a cursor that continues after the last member can replace `_page` internally; the URIs clients follow (`hydra:next`) do not change (the consequences of [ADR 0015](../../adr/0015-paged-lists-as-resources.md)).
- The shared default for *N*, the number of preview values a description holds of a large property (FR-RA-07), is set with the large-property defaults; what that default should be is still to be measured against the description ceiling (NFR-OPS-09).
- Whether a `_size` parameter per request is ever allowed; for now the page size is configuration only.

## Out of Scope (Future Considerations)

- Feature 002: the cache with entity tags and `304`, the description ceiling, bounded pools with `503`, and rate limiting with `429`. This feature stores its pages in that cache and runs within those bounds once they exist.
- Feature 003's per-tenant context for descriptions; this feature only reuses its mechanism for serving and linking a context, with its own fixed file at `/context/hydra.jsonld`.
- Feature 005: HTML pages, which render these same lists (FR-HTML-05).
- Collection endpoints that do not belong to one subject (FR-EP-06, open question 45).
- Event streams and TREE fragmentation ([ADR 0006](../../adr/0006-resources-and-event-streams.md)).
- Profiles on lists (FR-CN-03) and access levels beyond public (FR-AC-*): phase 2; the cache key already carries the access level.
- A cursor instead of `_page` for very deep pages.
- Bulk channels: SPARQL, dumps, event streams (FR-RA-07).

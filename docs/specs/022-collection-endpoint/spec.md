# Feature 022: A collection endpoint for SKOS collections with their members (FR-HTML-05)

**Status:** Draft
**Created:** 2026-12-20
**Branch:** `feature/022-collection-endpoint` (feature 022)

---

## Problem Statement

FR-HTML-05 (the collections part): users can explore beyond one resource — *the members of a collection*. Until now a SKOS collection was reachable only as an ordinary document: its description holds the `skos:member` triples, but no endpoint kind presented the collection *as a collection* — a `hydra:Collection` with its members in RDF, and a page with the members as links in HTML. The paged lists of feature 004 (ADR 0015) page large properties on the document URIs; they do not give a collection its own kind of endpoint. `EndpointProperties.Kind` has reserved `COLLECTION` since ADR 0031 (decision 2); this feature builds it.

## Goals

- A new endpoint kind **`collection`** in both `Kind` enums (`EndpointProperties` in the bootstrap, `EndpointConfiguration` in the web adapter) and in the validator's whitelist, **configured like a `document` endpoint**: a path template (e.g. `/collection/{concept}/{id}`) and a resource template (e.g. `{base}/id/{concept}/{id}`), with the same validation rules (resource template required, its variables declared by the path, `describes`, profiles).
- **`CollectionEndpointHandler`** resolves the collection's resource URI from the path variables and fetches its description graph through the `GetResourceUseCase` — the same pattern as `DocumentEndpointHandler`, including the `MovedException` (301 to the new collection URL) and `RemovedException` (410 tombstone for a public caller, 404 otherwise) handling.
- **In RDF** the answer is the description graph plus the collection's members: every `skos:member` triple is re-rooted as a `hydra:member` of a `hydra:Collection` **at the request URI** (`HydraListPage.addCollection`), without paging; the description keeps its `skos:member` triples. The request URI is linked to the collection with `foaf:primaryTopic` and `foaf:page` (FR-URI-07), like a document. Because the graph holds a `hydra:Collection`, the JSON-LD variants use the fixed Hydra context (ADR 0015, decision 10).
- **As HTML** the answer is a page (own `collection.html` template) with the collection's label as the title and its members as links, each shown by its label; the labels follow the tenant's language priority (FR-HTML-10) and the page language is negotiated like any HTML page (FR-HTML-12, feature 012). The page carries the machine-readable extras of feature 017 (`about`, canonical link, alternate links, embedded JSON-LD).
- **Content negotiation, profile negotiation, ETag and cache like the document endpoint** (ADR 0020): format suffix, `_format` then `Accept`; `_profile`/`Accept-Profile`; one cached graph per profile and access level serves every format; a matching `If-None-Match` answers 304 before anything is queried; `Vary`, `Content-Location`, `Link` alternates and CORS as on a document.
- The `TenantFilter` takes a format suffix off a `collection` endpoint's URLs too, so `/collection/…/42.ttl` works like `/doc/…/42.ttl`.
- The kind is registered in `EndpointRouteRegistrar`. It is **not** added to the default endpoint set (ADR 0031, decision 13); a commented example is added to `application.yml`.

## Non-Goals

- **Paging of the members.** The collection endpoint answers the description as the use case returns it, without paging. A member list that outgrows a description is paged through the document endpoint's paged lists (ADR 0015, `?_property=skos:member` on the doc URI, with `skos:member` declared large); searching within members belongs to search (FR-SRCH-01).
- The other parts of FR-HTML-05: incoming relations (`?_inverse=…`, feature 004), the hierarchy of a thesaurus and the structure of a catalogue.
- Adding collection endpoints to the default endpoint set, or links to them on the front page.
- Member labels that are not in the description graph: the labels shown are the ones the description queries fetched (FR-RA-06), as on a document page.

## User Stories

### Story 1: Read a collection with its members as RDF

**As a** machine client
**I want** a collection's URI to answer with its description plus its members as a `hydra:Collection`
**So that** I can enumerate the members without SPARQL

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with a `collection` endpoint `/collection/{concept}/{id}` → `{base}/id/{concept}/{id}` When `GET /collection/skos/42` with `Accept: text/turtle` Then the answer is the description graph of `https://…/id/skos/42` (its `skos:member` triples included) plus `<https://…/collection/skos/42> a hydra:Collection` with one `hydra:member` per `skos:member` object, and `foaf:primaryTopic`/`foaf:page` between the request URI and the collection
- [ ] **AC-1.2** When the collection is unknown Then the answer is the 404 problem, without a query result
- [ ] **AC-1.3** When the collection has a recorded move Then the answer is 301 with the new resource URI mapped back through the endpoint's templates as `Location`; when it has a recorded removal Then 410 with the tombstone for a public caller and 404 for any other caller
- [ ] **AC-1.4** When JSON-LD is asked Then the `@context` is the fixed Hydra context at the tenant's base plus `/context/hydra.jsonld` and the collection at the request URI is the first object of the `@graph`

### Story 2: Read a collection page as HTML

**As a** visitor
**I want** a page with the collection's label and its members as links
**So that** I can explore the collection in my browser

**Acceptance criteria:**

- [ ] **AC-2.1** When `GET /collection/skos/42` with `Accept: text/html` (or no `Accept`) Then the page shows the collection's label as its title and every member as a link to its IRI, shown by its label
- [ ] **AC-2.2** The labels follow the tenant's language priority (FR-HTML-10); the page language comes from `?lang=`, then `Accept-Language`, then the tenant's default, and the response carries `Content-Language` (and `Vary: Accept-Language` when the header decided it)
- [ ] **AC-2.3** The page carries its data machine-readably (FR-HTML-04): `about` on the body, a canonical link, alternate links per format and the embedded JSON-LD

### Story 3: Choose a format and revalidate

**As a** client
**I want** the same format URLs, entity tags and caching as a document
**So that** I can bookmark formats and revalidate cheaply

**Acceptance criteria:**

- [ ] **AC-3.1** When `GET /collection/skos/42.ttl` Then the same graph is served as Turtle, without `Vary: Accept` (AC-3.8)
- [ ] **AC-3.2** Every 200 carries the weak `ETag` and `Cache-Control: public, max-age=0, must-revalidate`; a matching `If-None-Match` answers 304 without querying the use case, and the second identical GET is served from the description cache

## Technical Design

- `EndpointConfiguration.Kind.COLLECTION` and `EndpointProperties.Kind.COLLECTION` (already reserved); the bootstrap maps kinds by name, so no mapper change is needed. `ConfigurationValidator` whitelists the kind and applies the document endpoint's rules (resource template, template variables, `describes`, profiles) to it.
- New `ResourceUriTemplates` (web adapter, package-private): the URI template arithmetic shared by the document and collection handlers — `fillResourceUri(tenant, endpoint, pathVariables)` and `documentUrlOf(tenant, endpoint, newUri)` — extracted verbatim from `DocumentEndpointHandler`, which now delegates to it.
- New `CollectionEndpointHandler` (web adapter): `serve(pathVariables, request)`, modelled on `DocumentEndpointHandler.doDescribe` without the list-request branch. The `SpResource` it passes to the use case has resource type `collection`, the path variables plus `describes` as variables, and configid `tenantId:path`.
- `HydraListPage.addCollection(model, collectionUri, members)`: adds `<collectionUri> a hydra:Collection` and the members as `hydra:member` in IRI order; the member-ordering comparator is factored out and shared with `render`.
- `HtmlView.labelOf(model, resource, priority)` is now package-private, so the collection page chooses labels exactly like a document page.
- New template `collection.html`: title (the collection's label), a link to the collection's resource URI, the members as links with their labels, the licence footer, and the feature-017 head (`canonical`, `alternates`, JSON-LD script).
- `TenantFilter.suffixOf`/`matchesKind` also strip a format suffix for `collection` endpoints.
- `EndpointRouteRegistrar.registerCollection`: one handler per endpoint, GET and HEAD, with the tenant condition, the `DescriptionCache` and an `EntityTags` — like `registerDocument`.
- `application.yml`: a commented `collection` example next to the other endpoint kinds.

## Test Strategy

- `CollectionEndpointIntegrationTest` (9 tests): the RDF answer with the `hydra:Collection` at the request URI, the kept `skos:member` triples, the foaf links and the `SpResource` passed to the use case; the `.ttl` suffix without `Vary`; the framed JSON-LD with the Hydra context; the HTML page with title, member links, `Content-Language` and canonical link; language negotiation from `Accept-Language`; the 404 problem; the 301 of a moved collection; the 410 tombstone of a removed one; cache and ETag revalidation (304 without a query).
- `ConfigurationValidatorTest`: a `collection` endpoint without a resource template is refused, a valid one passes, and a resource template with an undeclared variable is refused (replaces the test that refused `COLLECTION` as reserved).
- The full build stays green: the document handler's extracted template arithmetic is covered by the existing document, paged-list and moved/removed tests.

# Feature 047: HEAD with the exact Content-Length on the remaining endpoints (FR-CN-09)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/047-head-rest-endpoints` (feature 047)

---

## Problem Statement

FR-CN-09 and AC-3.10 require a `HEAD` request to return the same status and headers as `GET` on the same URL — **including `Content-Length`** — with an empty body ([RFC 9110 §9.3.2](https://www.rfc-editor.org/rfc/rfc9110#section-9.3.2)). Feature 039 (ADR 0066) introduced the `HeadContentLength` helper and applied it to the document endpoint, the dataset description, the front page and the SPARQL endpoint; the remaining endpoints — collection, search, events, portal, sitemap, robots and static resources — were an explicit non-goal and still answer `HEAD` with `response.body(null)`: the same status and headers, but no `Content-Length`, because the length of the `GET` body was never measured.

## Goals

- Every `GET` answer of the remaining endpoints carries an **exact `Content-Length`**; a `HEAD` on the same URL carries **the same `Content-Length`** and an **empty body** (RFC 9110 §9.3.2, FR-CN-09, AC-3.10). This covers:
  - the **collection endpoint**, both subject-bound (feature 022) and with its own query (FR-EP-06, feature 042), as an RDF graph (Turtle, JSON-LD also framed, N-Triples, RDF/XML, RDF/JSON) and as an HTML page;
  - the **search endpoint** (feature 035), as an HTML results page and as an RDF `hydra:Collection`;
  - the **events endpoint** (feature 038), as an HTML page and as an RDF graph;
  - the **portal endpoint**, as an HTML page and as an RDF `dcat:Catalog`;
  - the **sitemap** (`/sitemap.xml`, XML) and **robots.txt** (plain text) of every tenant;
  - the **static endpoints**, as the file's bytes.
- The length is that of the body the `GET` actually delivers, in every body form; the measured body and the delivered body are produced by the same serialisation code, so they cannot drift apart.

## Non-Goals

- The endpoints feature 039 already covers (document, dataset description, front page, SPARQL): unchanged.
- Error responses (4xx/5xx problem details, among them the `410` tombstone of the collection handler) and redirects: no `Content-Length` is added there, as in 039.
- The plain `application/json` variant that no offered format matches: the helper's documented fallback leaves it to the message converters, as in 039.
- Compression or streaming optimisations: the body is buffered once per request; every answer is bounded (query policy, `max-results`, `max-events`) or already held in memory, so the buffer stays small.

## User Stories

### Story 1: Check any published URL without downloading the body

**As a** link checker or monitoring tool
**I want** a `HEAD` response with the `Content-Length` the `GET` would deliver, on every endpoint
**So that** I can verify a resource and detect changes without transferring the body

**Acceptance criteria:**

- [ ] **AC-1.1** Given a collection URL (subject-bound or query collection), when a client sends `HEAD` instead of `GET`, then the status and headers are the same as for `GET` — among them the same `Content-Length` — and the body is empty, as an RDF graph, as framed JSON-LD and as an HTML page (FR-CN-09, AC-3.10)
- [ ] **AC-1.2** The same holds for the search endpoint, as an HTML results page and as an RDF `hydra:Collection`
- [ ] **AC-1.3** The same holds for the events stream, as an HTML page and as an RDF graph
- [ ] **AC-1.4** The same holds for the portal page, the sitemap, robots.txt and the static endpoints
- [ ] **AC-1.5** The `Content-Length` of a `GET` equals the length of its body, so a `HEAD` and its `GET` always agree

## Technical Design

- No new helper: the **`HeadContentLength`** of feature 039 is reused unchanged, with its `respond(response, request, body)` overloads for `byte[]`, `String` (UTF-8) and a Jena `Model` with the response's content type. It sets `Content-Length` to the body's length on the response — for `GET` and `HEAD` alike — and returns the body for a `GET`, `null` for a `HEAD` (detected with `HttpMethod.HEAD.matches`).
- **`CollectionEndpointHandler`**: the three answer points now answer through the helper — the RDF branch of the subject-bound collection and of the query collection (the framed JSON-LD variants keep their serialisation, passed as `byte[]`; the other formats go through the model overload with the variant's media type, like the document handler) and the shared HTML branch (`String` overload).
- **`SearchEndpointHandler`, `EventsEndpointHandler`, `PortalEndpointHandler`**: the HTML branch answers through the `String` overload, the RDF branch through the model overload with the variant's media type.
- **`SitemapHandler`** (the XML document as a `String`), **`RobotsTxtHandler`** (the plain-text body as a `String`) and **`StaticEndpointHandler`** (the file's `byte[]`) answer through the matching overload.
- No handler needed an exception: none of these handlers streams its body — each already builds the whole answer in memory (a rendered template, a built model, a read file) — so the length is always known up front and the helper's single buffered copy adds nothing the handler did not already hold.

## Test Strategy

- `HEAD` assertions added to the existing feature tests, in the style of `HeadContentLengthIntegrationTest` (feature 039): `QueryCollectionIntegrationTest` (the query collection as Turtle, framed JSON-LD and HTML, plus the subject-bound collection as Turtle), `EventsEndpointIntegrationTest` (the events stream as Turtle and HTML) and `SearchIntegrationTest` (the search as HTML and Turtle, with the `q` parameter). Each asserts that the `GET` carries a `Content-Length` equal to its body length, that the `HEAD` on the same URL carries the same `Content-Length`, and that the `HEAD` body is empty.
- The `HeadContentLengthIntegrationTest` of feature 039 stays green, unchanged.

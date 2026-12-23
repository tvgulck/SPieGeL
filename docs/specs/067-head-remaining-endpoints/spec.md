# Feature 067: HEAD with the exact Content-Length on the remaining endpoints (FR-CN-09)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/067-head-remaining-endpoints` (feature 067)

---

## Problem Statement

FR-CN-09 and AC-3.10 require a `HEAD` request to return the same status and headers as `GET` on the same URL — **including `Content-Length`** — with an empty body ([RFC 9110 §9.3.2](https://www.rfc-editor.org/rfc/rfc9110#section-9.3.2)). Link checkers and monitoring tools rely on that length to verify a resource without downloading it. Feature 039 (ADR 0066) introduced the `HeadContentLength` helper for the document endpoint, the dataset description, the front page and the SPARQL endpoint; this feature covers the remaining endpoints — collection, search, events, portal, sitemap and robots.

On the mainline the handler changes of this scope had already landed with feature 047 (ADR 0074): all six handlers answer `HEAD` through `HeadContentLength`. What was still missing was the verification the feature requires — a test per endpoint asserting that `HEAD` returns the `GET`'s `Content-Length` and status. Feature 047 pinned the collection, search and events endpoints; the portal, sitemap and robots endpoints had no `HEAD` assertions.

## Goals

- Every `GET` answer of the collection, search, events, portal, sitemap and robots endpoints carries an **exact `Content-Length`**; a `HEAD` on the same URL carries **the same status and `Content-Length`** and an **empty body** (RFC 9110 §9.3.2, FR-CN-09, AC-3.10), pinned by a test for each endpoint:
  - the **collection endpoint**, subject-bound and query collection, as RDF (Turtle, framed JSON-LD) and HTML — verified by the feature 047 tests;
  - the **search endpoint**, as an HTML results page and as an RDF `hydra:Collection` — verified by the feature 047 tests;
  - the **events endpoint**, as an HTML page and as an RDF graph — verified by the feature 047 tests;
  - the **portal endpoint**, as an HTML page and as an RDF `dcat:Catalog` — verified by this feature;
  - the **sitemap** (`/sitemap.xml`, XML) and **robots.txt** (plain text) — verified by this feature.
- The length is that of the body the `GET` actually delivers; the measured body and the delivered body are produced by the same serialisation code, so they cannot drift apart.

## Non-Goals

- Handler changes: the application of `HeadContentLength` to these endpoints landed with feature 047 (ADR 0074) and is confirmed complete; this feature changes no handler.
- The endpoints feature 039 covers (document, dataset description, front page, SPARQL): unchanged.
- Static resources: untouched by this feature (their conversion landed with feature 047; any further work on them is a separate later feature).
- Error responses (4xx/5xx problem details, among them the `410` tombstone of the collection handler) and redirects: no `Content-Length` is added there, as in 039 and 047.
- The plain `application/json` variant that no offered format matches: the helper's documented fallback leaves it to the message converters, as in 039 and 047.
- New configuration or bootstrap wiring: none is needed.

## User Stories

### Story 1: Check any published URL without downloading the body

**As a** link checker or monitoring tool
**I want** a `HEAD` response with the `Content-Length` the `GET` would deliver, on every endpoint
**So that** I can verify a resource and detect changes without transferring the body

**Acceptance criteria:**

- [ ] **AC-1.1** Given a collection URL (subject-bound or query collection), when a client sends `HEAD` instead of `GET`, then the status and headers are the same as for `GET` — among them the same `Content-Length` — and the body is empty, as an RDF graph, as framed JSON-LD and as an HTML page (FR-CN-09, AC-3.10); pinned by `QueryCollectionIntegrationTest` (feature 047)
- [ ] **AC-1.2** The same holds for the search endpoint, as an HTML results page and as an RDF `hydra:Collection`; pinned by `SearchIntegrationTest` (feature 047)
- [ ] **AC-1.3** The same holds for the events stream, as an HTML page and as an RDF graph; pinned by `EventsEndpointIntegrationTest` (feature 047)
- [ ] **AC-1.4** The same holds for the portal page, as an HTML page and as an RDF `dcat:Catalog`; pinned by `PortalIntegrationTest` (this feature)
- [ ] **AC-1.5** The same holds for the sitemap (`/sitemap.xml`, XML) and robots.txt (plain text); pinned by `SitemapAndRobotsIntegrationTest` (this feature)
- [ ] **AC-1.6** The `Content-Length` of a `GET` equals the length of its body, so a `HEAD` and its `GET` always agree

## Technical Design

- No new helper and no handler change: the **`HeadContentLength`** of feature 039, applied to these endpoints by feature 047 (ADR 0074), is reused unchanged. Its `respond(response, request, body)` overloads for `byte[]`, `String` (UTF-8) and a Jena `Model` with the response's content type set `Content-Length` to the body's length on the response — for `GET` and `HEAD` alike — and return the body for a `GET`, `null` for a `HEAD` (detected with `HttpMethod.HEAD.matches`).
- The answer points, verified as already converted: **`CollectionEndpointHandler`** at its three answer points (the RDF branches of the subject-bound and the query collection — the framed JSON-LD variants as `byte[]`, the other formats through the model overload — and the shared HTML branch through the `String` overload); **`SearchEndpointHandler`, `EventsEndpointHandler`, `PortalEndpointHandler`** through the `String` overload for HTML and the model overload for their RDF graph; **`SitemapHandler`** and **`RobotsTxtHandler`** through the `String` overload.
- This feature's own changes are **tests only**: `HEAD` assertions for the portal, the sitemap and robots.txt, added to the existing feature tests in the style of the feature 047 assertions (see Test Strategy).
- No new configuration: nothing module-local had to be added and no bootstrap wiring is required. (Feature-branch constraint: any new configuration must be module-local with documented defaults, because the shared configuration records and the bootstrap wiring are edited centrally.)

## Test Strategy

- New `HEAD` assertions, in the style of `HeadContentLengthIntegrationTest` (feature 039) and the feature 047 assertions:
  - `PortalIntegrationTest.headPortalCarriesTheGetContentLengthAndAnEmptyBody`: the portal as an HTML page (`Accept: text/html`) and as an RDF `dcat:Catalog` (`Accept: text/turtle`);
  - `SitemapAndRobotsIntegrationTest.headSitemapCarriesTheGetContentLengthAndAnEmptyBody` and `headRobotsTxtCarriesTheGetContentLengthAndAnEmptyBody`: `/sitemap.xml` and `/robots.txt`.

  Each asserts that the `GET` carries a `Content-Length` equal to its body length, that the `HEAD` on the same URL answers the same status with the same `Content-Length`, and that the `HEAD` body is empty.
- The feature 047 tests for the collection (`QueryCollectionIntegrationTest`), search (`SearchIntegrationTest`) and events (`EventsEndpointIntegrationTest`) endpoints stay green, unchanged, and pin those endpoints of this feature's scope.
- The whole module suite stays green: 346 tests, 0 failures (3 of them new).

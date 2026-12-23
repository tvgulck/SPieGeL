# Feature 039: HEAD responses with the exact Content-Length (FR-CN-09)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/039-head-content-length` (feature 039)

---

## Problem Statement

FR-CN-09 and AC-3.10 require a `HEAD` request to return the same status and headers as `GET` on the same URL — **including `Content-Length`** — with an empty body ([RFC 9110 §9.3.2](https://www.rfc-editor.org/rfc/rfc9110#section-9.3.2)). Link checkers and monitoring tools rely on that length to verify a resource without downloading it. The handlers answered `HEAD` with `response.body(null)`: the same status and headers, but no `Content-Length`, because the `GET` body was streamed through the message converters and the servlet container answered with a chunked body and no length at all — there was no length to copy.

## Goals

- Every `GET` answer of the document endpoint (descriptions and paged lists), the dataset description, the front page and the SPARQL endpoint carries an **exact `Content-Length`**; a `HEAD` on the same URL carries **the same `Content-Length`** and an **empty body** (RFC 9110 §9.3.2, FR-CN-09, AC-3.10).
- The length is that of the body the `GET` actually delivers, in every body form: a serialised RDF graph (Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON), the framed JSON-LD variants, a rendered HTML page, SPARQL SELECT/ASK results (SPARQL JSON, CSV, …), a CONSTRUCT/DESCRIBE graph and the SPARQL service description.
- The measured body and the delivered body cannot drift apart: they are produced by the same serialisation code.

## Non-Goals

- The other endpoints (collection, search, events, portal, sitemap, robots, static resources): they keep their current `HEAD` handling; the helper can be applied to them in a follow-up.
- Error responses (4xx/5xx problem details) and redirects: no `Content-Length` is added there.
- Compression or streaming optimisations: the body is buffered in memory once per request; every description is bounded by the query policy, so the buffer stays small.

## User Stories

### Story 1: Check a link without downloading the body

**As a** link checker or monitoring tool
**I want** a `HEAD` response with the `Content-Length` the `GET` would deliver
**So that** I can verify a resource and detect changes without transferring the body

**Acceptance criteria:**

- [ ] **AC-1.1** Given a document URL, when a client sends `HEAD` instead of `GET`, then the status and headers are the same as for `GET` — among them the same `Content-Length` — and the body is empty, for every offered format (Turtle, JSON-LD, HTML, …) (FR-CN-09, AC-3.10)
- [ ] **AC-1.2** The same holds for the dataset description (`/.well-known/void`) and the front page (`/`), as RDF and as HTML
- [ ] **AC-1.3** The same holds for the SPARQL endpoint: SELECT/ASK results, CONSTRUCT/DESCRIBE graphs (RDF and HTML) and the service description
- [ ] **AC-1.4** The `Content-Length` of a `GET` equals the length of its body, so a `HEAD` and its `GET` always agree

## Technical Design

- New **`HeadContentLength`** helper (web adapter, `endpoint` package) with `respond(response, request, body)` overloads for `byte[]`, `String` (encoded as UTF-8) and a Jena `Model` with the response's content type. It sets `Content-Length` to the body's length on the response — for `GET` and `HEAD` alike — and returns the body for a `GET`, `null` for a `HEAD` (detected with `HttpMethod.HEAD.matches`, the mechanism AC-3.10 introduced).
- New **`RdfFormat.langOf(MediaType)`**: the Jena language a model is serialised in for a response content type — the first offered format compatible with the media type, Turtle when there is none. `JenaModelHttpMessageConverter` delegates to it, so the body the helper measures is byte for byte the body the converter writes for a `GET`. A content type no offered format matches (the plain `application/json` variant on an endpoint that serves the model itself) keeps the old behaviour: a `GET` keeps its model body, a `HEAD` an empty one, without `Content-Length`.
- Applied in `DocumentEndpointHandler` (description and list, RDF and HTML branches), `DatasetDescriptionHandler`, `PageEndpointHandler` and `SparqlEndpointHandler` (SELECT/ASK results, CONSTRUCT/DESCRIBE in RDF and HTML, the service description, the editor page). The framed JSON-LD variants (ADR 0017) keep their serialisation, now passed as `byte[]`.
- Trade-off: the body is buffered once per request instead of streamed; the query policy bounds every description, so the buffer stays small.

## Test Strategy

- `HeadContentLengthIntegrationTest` (nested `TestApp` with `@Import`, like the other endpoint tests): a stub `GetResourceUseCase` and `QueryPort` serve a small graph and SELECT/CONSTRUCT results. For a document (Turtle, HTML, JSON-LD), the dataset description (Turtle, HTML) and the SPARQL endpoint (SELECT as SPARQL JSON and CSV, CONSTRUCT as Turtle, the service description as Turtle and HTML) the test asserts that the `GET` carries a `Content-Length` equal to its body length, that the `HEAD` on the same URL carries the same `Content-Length`, and that the `HEAD` body is empty.

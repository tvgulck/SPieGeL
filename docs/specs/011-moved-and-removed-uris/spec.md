# Feature 011: Moved and removed URIs — 301 and 410 from data, not from configuration (FR-URI-08/10/11)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 011)

---

## Problem Statement

A moved resource must answer `301 Moved Permanently` to its new URI, and a deliberately removed one `410 Gone` with a short tombstone (FR-URI-08/10). Where such a fact is recorded is data in the store, managed by the data owner without a deployment (FR-URI-11): a move is a `dct:isReplacedBy` (or `owl:sameAs`) triple on the old URI, a removal a `https://w3id.org/spiegel/ns/removed` triple. A move of a whole URI pattern stays configuration — a `redirect` endpoint with status `301`. This feature makes the document endpoint recognise the recorded facts.

## Goals

- When the fetched description holds `<resource> dct:isReplacedBy <new>` (or `owl:sameAs <new>`), the document endpoint answers **301** with `Location` set to the **document URL of the new resource** — the new URI matched against the endpoint's resource template and filled into the endpoint's path template (FR-URI-08; the new id URI then leads through the `303` redirect to its doc, FR-URI-02). When the new URI does not match the template, `Location` is the new URI itself.
- When the description holds `<resource> <https://w3id.org/spiegel/ns/removed> "timestamp"`, the endpoint answers **410** with a short tombstone (the removal triple) in the negotiated format — RDF formats as RDF, a browser gets an HTML page saying what happened, without the old data (FR-URI-10, ADR 0016: a tombstone is not a problem document).
- **A non-public caller gets the same 404 as a resource that does not exist** for a removed URI (FR-URI-06/10), so its existence is not disclosed. Moves are answered to every level alike — a move reveals only the new URI.
- An empty description without a recorded move or removal stays **404** (FR-URI-06). The lifecycle check runs in the core on the already-fetched description, so ordinary requests need no extra query (FR-URI-11).
- `301` and `410` carry the standard `Cache-Control` and `Content-Profile` headers and are not cached in the description cache.

## Non-Goals

- **Withdrawn-but-valid resources** (FR-URI-09): a resource with a status (`owl:deprecated`, `adms:status`, an end date) keeps its `200` description; the HTML page shows the status — the description already holds it, the status block on the page is a later refinement.
- **Publishing moves/removals as events** (FR-ES-01): event streams are a separate feature.
- **A move of a whole URI pattern or host**: configuration, a `redirect` endpoint with status `301` (FR-URI-11).

## User Stories

### Story 1: Follow a moved URI

**As a** client
**I want** the old URI of a moved resource to answer `301` to the new one
**So that** my links keep working

**Acceptance criteria:**

- [ ] **AC-1.1** Given `<old> dct:isReplacedBy <new>` in the store When `GET /doc/…/old` Then `301` with `Location` the document URL of `<new>` (template-mapped)
- [ ] **AC-1.2** Given the same, on the `id` redirect endpoint's target Then the client reaches the new doc through the `303` redirect

### Story 2: See a tombstone for a removed URI

**As a** client
**I want** a removed URI to answer `410` with a tombstone, not the old data
**So that** I know the URI is gone for good and is never reused

**Acceptance criteria:**

- [ ] **AC-2.1** Given `<old> spiegel:removed "2026-12-18"` When `GET /doc/…/old` with `Accept: text/turtle` Then `410` Turtle holding the removal triple
- [ ] **AC-2.2** Given the same request with no `Accept` Then `410` HTML saying the resource was removed
- [ ] **AC-2.3** Given a non-public caller When the same URI is requested Then `404`, indistinguishable from a resource that does not exist

## Technical Design

- `MovedException` / `RemovedException` in the model; `GetResourceService` scans the fetched description for the move/removal predicates before capping at the ceiling and throws them (FR-URI-11: no extra query, the default queries already fetch the resource's own triples).
- `DocumentEndpointHandler` catches them: 301 with the template-mapped document URL of the new URI; 410 with the tombstone model (RDF) or the HTML error page, only for public callers — otherwise `ResourceNotFoundException`.

## Test Strategy

- `GetResourceServiceTest`: move → `MovedException`, removal → `RemovedException`, empty → `ResourceNotFoundException`.
- `MovedAndRemovedIntegrationTest`: 301 with the mapped `Location`, 410 Turtle/HTML tombstone, 404 for a non-public caller (JWT with a mapped role), ordinary resources still 200.

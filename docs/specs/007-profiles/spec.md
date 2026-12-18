# Feature 007: Negotiate the profile of a description per request (FR-CN-03)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 007)

---

## Problem Statement

The queries that define a description are configured per profile of a document endpoint (ADR 0032), but until now the web side always served the `default` profile: a client had no way to ask for the summary or the full view of a resource (FR-CN-03, [W3C Content Negotiation by Profile](https://www.w3.org/TR/dx-prof-conneg/)). This feature adds the negotiation (request flow step 7): the client names a profile, the endpoint answers with it when it offers it, and the response says which profile was used.

## Goals

- The profile is chosen per request: the **`_profile` query parameter overrides the `Accept-Profile` header**; the header's entries — profile names or URIs, with optional quality values — are weighed against the profiles the endpoint offers, best quality first; a URI matches by its last path or fragment segment. When nothing is asked for, or the request names no offered profile, **the endpoint's default profile applies** (ADR 0032, decision 4).
- The default profile is resolved from the configuration: `default` when the endpoint has no profiles; the single profile when it has one; the configured `default-profile` when it has several (the validator refuses the configuration otherwise, AC-5.11).
- Every `200` and `304` description names the chosen profile in a **`Content-Profile` header**; a response whose profile was decided by the header carries **`Vary: Accept-Profile`** (FR-CN-06). A `_profile` URL needs no `Vary`, the parameter is part of the URL.
- The negotiated profile takes part in the **cache key and the entity tag** (ADR 0020), so two profiles of one resource are cached separately and revalidate separately. The media type stays out of the key as before.
- The negotiated profile is passed to the use case as the `Profile`, so the SPARQL side selects the configured queries of that profile (ADR 0032). List requests (feature 004) keep their own `list` profile.
- HTML pages (feature 005) are negotiated the same way: the profile chooses the queries, the rendering is unchanged.

## Non-Goals

- **A profile per media type** (request flow step 7 mentions "the default profile for this media type, for example a lighter HTML profile"): a later refinement; in this feature one profile applies to every format of the request.
- **Profile discovery documents** (a `prof:ProfileDescriptor` listing the endpoint's profiles): later; the offered profiles are configuration and can be published then.
- **Access-level-dependent profiles** (FR-AC-*): phase 2 feature; the cache key already carries the access level.
- **Language negotiation** (`?lang=`, `Accept-Language`, FR-HTML-12, step 7a): a separate feature; it affects rendering only.

## Users and Context

**Primary users:** the interactive components, which ask for the light profile of a page; harvesters and machine clients, which ask for the complete profile; developers exploring an endpoint, who read `Content-Profile` to see what they got.

**Secondary users:** the Linked Data team, which configures the profiles and their queries per endpoint.

## User Stories

### Story 1: Ask for a profile

**As a** client
**I want** to choose the profile of a description with `_profile` or `Accept-Profile`
**So that** I get the view I need, light or complete

**Acceptance criteria:**

- [ ] **AC-1.1** Given a document endpoint offering the profiles `summary` and `full` When a client requests `GET /doc/x?_profile=full` with `Accept: text/turtle` Then the response is `200` Turtle produced by the queries of `full`, with `Content-Profile: full`
- [ ] **AC-1.2** Given the same endpoint When a client sends `Accept-Profile: full` Then the response is the `full` profile, with `Content-Profile: full` and `Vary: Accept-Profile`
- [ ] **AC-1.3** Given the same endpoint When a client sends `Accept-Profile: https://example.org/profiles/full` Then the URI matches by its last segment and the response is `full`
- [ ] **AC-1.4** Given the same endpoint When a client sends `Accept-Profile: summary;q=0.5, full;q=0.9` Then the best-quality offered profile wins: `full`
- [ ] **AC-1.5** Given the same endpoint When a client asks for a profile the endpoint does not offer, by parameter or header Then the default profile applies and `Content-Profile` names it
- [ ] **AC-1.6** Given no profile asked for When a client requests the document Then the endpoint's default profile applies

### Story 2: Cache and revalidate per profile

**As a** client
**I want** each profile of a resource cached and revalidated separately
**So that** switching profiles never serves the other profile's data

**Acceptance criteria:**

- [ ] **AC-2.1** Given one resource with two profiles When both are requested Then the entity tags differ
- [ ] **AC-2.2** Given a cached profile When the client revalidates with its `If-None-Match` Then the response is `304` with the same `Content-Profile`

## Technical Design

- `EndpointConfiguration` carries the endpoint's `profiles` and its resolved `defaultProfile`; the bootstrap resolves the default per ADR 0032 decision 4 and the validator enforces `default-profile` when several profiles are configured (AC-5.11).
- `ProfileNegotiator` (web adapter) implements step 7: `_profile` parameter, then `Accept-Profile` with quality values and URI-to-token matching, then the default; its `Selection` records whether the header decided, for `Vary`.
- `DocumentEndpointHandler` negotiates the profile before building the cache key, passes it as the `Profile` to the use case, puts it in the cache key (and thereby in the ETag via `EntityTags`), and sets `Content-Profile` on every `200`/`304`, RDF and HTML alike.
- The SPARQL side needed no change: `ConfigDrivenQueryCatalog` already selects queries by endpoint and profile name (ADR 0032).

## Test Strategy

- `ProfileNegotiationIntegrationTest`: default profile, `_profile` overriding the header, header negotiation, URI matching, q-values, unknown-profile fallback, per-profile ETags, HTML, and `Vary` behaviour. The stubbed use case marks each profile's graph so the test can see which queries "ran".

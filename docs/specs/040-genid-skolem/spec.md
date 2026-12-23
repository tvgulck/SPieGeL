# Feature 040: Skolem genid IRIs for blank nodes (FR-URI-04)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/040-genid-skolem` (feature 040)

---

## Problem Statement

FR-URI-04: blank nodes in published RDF/HTML are skolemized to stable IRIs of the form `{base}/.well-known/genid/{id}`, and those IRIs are dereferenceable. Feature 009 made a `genid` document endpoint possible and explicitly left *skolemising the descriptions SPieGeL serves* as a non-goal — the published data was supposed to hold the genid IRIs already. But a store that keeps its blank nodes blank (the common case) publishes descriptions full of `_:b0`-style labels that change with every query, are not dereferenceable, and differ between two identical requests. This feature closes that gap on the serving side: SPieGeL itself replaces every blank node of a published description with a stable Skolem IRI, and the existing `genid` document endpoint makes those IRIs dereferenceable — both purely by configuration.

## Goals

- **Skolemization on output** (a): when a description is published — the RDF serialisations and the HTML page rendered from the same model, on the `document` and `collection` endpoints — every blank node is replaced by a Skolem IRI of the form `{base}/.well-known/genid/{id}`.
- **Stable ids**: the id is the **first 16 hex chars of the SHA-256 of the blank node's triples within the result** — never of its label — so two identical queries, which the store answers with fresh blank node labels every time, yield the same Skolem IRIs.
- **Dereferenceable by configuration** (b): the tenant's **`genid` document endpoint** (feature 009) does double duty. Its presence switches skolemization on, and it serves the IRIs through the ordinary document endpoint machinery: the `id` path variable fills the resource template `{base}/.well-known/genid/{id}`, so the endpoint's queries bind the full Skolem IRI as `?resource` (and the id as `?id`). A store that holds the Skolem IRIs — published by the loading chain — answers **200**; an unknown id gets the **404** problem. **No new endpoint kind** is needed.
- **Opt-out by removal**: a tenant without a `genid` document endpoint publishes blank nodes exactly as they are; no new config record is introduced.

## Non-Goals

- **Skolemizing the `/sparql` endpoint's answers**: it answers the client's own CONSTRUCT/DESCRIBE queries verbatim — a query interface, not a published description. The front page, dataset description, events and search endpoints keep their own graphs as they are; extending skolemization to them is a later decision.
- **Finding raw blank nodes in the store by hash**: a SPARQL query cannot compute a SHA-256, so dereferencing a serialization-time Skolem IRI against a store that only holds raw blank nodes is not feasible by configured query. Dereferencing works against stores that hold the Skolem IRIs (the loading chain of feature 009, or any ETL that applies the same rule); the endpoint and its 200/404 behaviour are fully config-driven either way.
- **Changing the loading chain**: how the data gets its genid IRIs is the ETL's concern, not SPieGeL's.
- New tenant settings: none — the feature is driven by the existing endpoint configuration.

## User Stories

### Story 1: Get stable, dereferenceable IRIs for blank nodes

**As a** Linked Data consumer
**I want** every blank node in a published description to appear as a stable `{base}/.well-known/genid/{id}` IRI
**So that** I can refer to it, link to it and dereference it, and two harvests of the same query agree

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with a `genid` document endpoint, when `GET /doc/…` answers a description containing a blank node, then the RDF response holds `{base}/.well-known/genid/{id}` instead, with `id` matching `[0-9a-f]{16}`, and no blank node remains
- [ ] **AC-1.2** When the same query is run twice (the store inventing fresh blank node labels each time), then both responses carry the same Skolem IRIs
- [ ] **AC-1.3** When the HTML page of the same description is rendered, then it carries the Skolem IRI too
- [ ] **AC-1.4** Given a tenant without a `genid` endpoint, when a description contains a blank node, then it is published as a blank node, unchanged

### Story 2: Dereference a Skolem IRI

**As a** Linked Data consumer
**I want** `GET /.well-known/genid/{id}` to answer like any other URI
**So that** every IRI I harvested is dereferenceable

**Acceptance criteria:**

- [ ] **AC-2.1** Given a `genid` document endpoint and a store that holds the Skolem IRI, when `GET /.well-known/genid/{id}`, then the description of that IRI is served in the negotiated format (**200**)
- [ ] **AC-2.2** When the id is unknown to the store, then the answer is the **404** problem, like any other unknown resource

## Technical Design

- **`Skolemizer`** (web adapter, `mapper` package, next to `RdfGraphToJenaMapper`): `skolemize(Model)` returns a new model with every blank node replaced by `genidPrefix + id`; the given model is never modified. Without a prefix, or without blank nodes, the model itself is returned.
- **The id** is the first 16 hex chars of the SHA-256 over the blank node's **canonical triples within the result**: every statement of the model in which the node takes part, as subject (`S <pred> <object>`) or as object (`O <subject> <pred>`), with IRIs as `<iri>`, literals as `"lexical"`, `"lexical"@lang` or `"lexical"^^<datatype>` (an `xsd:string` datatype is left out, RDF 1.1 identifying it with the plain literal), every *other* blank node rendered by its own recursively computed id (`genid:<id>`), and a cycle in the blank node graph cut with a `_:` placeholder. The lines are sorted and joined with `\n` before hashing, so the model's iteration order never reaches the id. Each top-level id is computed from a fresh recursion stack, so it is a pure function of the graph structure — label-independent and order-independent. `SkolemizerTest` pins one exact id (`909533b6ce619d21` for a fixed two-triple structure), so a change of the canonical form is a deliberate decision.
- **The prefix** comes from the tenant's `genid` document endpoint (`Skolemizer.genidPrefixOf`): the endpoint's resource template — or its path template, rooted at the tenant's base, when it configures none — with `{base}` filled in, up to and including the last `/` before the id variable, e.g. `https://data.example.org/.well-known/genid/`. Because the prefix is derived from the very endpoint that serves the IRIs, every Skolem IRI SPieGeL publishes is dereferenceable by configuration.
- **Wiring**: `DocumentEndpointHandler` and `CollectionEndpointHandler` each hold a `Skolemizer.of(tenant)` and apply it immediately after `RdfGraphToJenaMapper.toJenaModel(graph)`, before the `foaf:primaryTopic`/`foaf:page` and Hydra additions, so the hash covers the fetched description and both the RDF serialisations and the HTML page (rendered from the same model) carry the Skolem IRIs.
- **Dereferencing** needs no new code: the `genid` endpoint is an ordinary `document` endpoint (feature 009); `ResourceUriTemplates.fillResourceUri` fills the `id` path variable into the resource template, `toSpResource` carries it as a variable, and `SparqlEndpointRepository.bindingsOf` binds the full Skolem IRI as `?resource` and the id as `?id`. An id the store does not hold yields an empty graph, which the use case turns into the 404 problem.
- **`application.yml`** ships the `genid` endpoint with a comment documenting both roles and the id format.

## Test Strategy

- `SkolemizerTest` (unit): blank nodes become genid IRIs of the right form and none remain; the pinned exact id; two structures with different blank node labels yield the same IRI; a different structure yields a different id; nested blank nodes are hashed by their own id and stay stable; a cycle is cut and stays stable; no prefix or no blank nodes returns the model untouched; the prefix is derived from the resource template, falls back to the path template, and is `null` without a `genid` endpoint.
- `GenidSkolemIntegrationTest` (HTTP, modelled on `HashUriAndUriPolicyIntegrationTest`): a stub store answers the document query with a **fresh blank node label on every call** (and a no-op description cache, so every request really re-runs the query). Two identical `GET /doc/x` requests yield the same single Skolem IRI, equal to the pinned id, with no blank node left in the parsed Turtle; the HTML page carries the IRI; `GET /.well-known/genid/{knownId}` answers 200 and `GET /.well-known/genid/0000000000000000` answers 404.

# Feature 009: The URI policy as configuration — ns pages with hash URIs, Skolem IRIs, ELI paths (FR-URI-03/04/05, FR-URI-12 phase 2)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 009)

---

## Problem Statement

The generic `id`/`doc` scheme of feature 001 is a default, not a rule (FR-URI-01): a domain also publishes its vocabulary terms at `ns` URIs (FR-URI-03), blank nodes as Skolem IRIs under `/.well-known/genid/` (FR-URI-04), and legislative resources under ELI-conformant `/eli/…` paths (FR-URI-05). Until now the `describes` setting of a document endpoint (ADR 0031, decision 4) was validated but never used, so a document could not describe its hash URIs together with itself (FR-URI-12, phase 2; open question 47). This feature makes the URI policy pure configuration on the existing endpoint kinds and implements the document-and-fragments mode.

## Goals

- **`describes: document-and-fragments`** on a document endpoint makes the document describe the resource *and* every resource whose URI is a fragment of it (FR-URI-12, phase 2). The mode travels with the resource as the variable `describes`, and the SPARQL side adds the fragment query, which finds fragments **by the start of their URI** (`STRSTARTS(STR(?fragment), CONCAT(STR(?resource), "#"))`) — open question 47 is thereby answered: no `rdfs:isDefinedBy` is required in the data. The fragment query runs last, so the resource's own triples survive the ceiling first (NFR-OPS-09). The default remains `resource`.
- **Skolem IRIs are dereferenceable like any other resource** (FR-URI-04): a `genid` document endpoint (`/.well-known/genid/{id}`) is an ordinary document endpoint whose resource is the genid IRI; blank nodes are published as those IRIs by the loading chain, so lookup needs no special code.
- **ELI paths** (FR-URI-05): a redirect endpoint `/eli/{*path}` → `/doc/eli{path}` alongside the generic scheme, again ordinary configuration.
- The `ns` page links straight to each term's anchor in HTML (FR-URI-03): values whose IRI is on the same host already render as links with their fragment (feature 005, FR-HTML-10).

## Non-Goals

- **Skolemising blank nodes in the descriptions SPieGeL serves** (turning `_:b` into genid IRIs on output): the published data holds the genid IRIs; rewriting output is not done.
- **Moved/removed URIs** (`301`/`410`, FR-URI-08/10/11, open question 49): a later feature.
- **The domain front page** (kind `page` at `/`, ADR 0031 decision 13): a later feature.

## User Stories

### Story 1: Look up a vocabulary term

**As a** consumer
**I want** an `ns` page that describes the vocabulary and all its terms
**So that** every term is dereferenceable and shown on the page

**Acceptance criteria:**

- [ ] **AC-1.1** Given a document endpoint with `describes: document-and-fragments` When `GET /ns/co` Then the description holds the triples of `{base}/ns/co` and of every `{base}/ns/co#…` fragment
- [ ] **AC-1.2** Given the same endpoint When the page is rendered as HTML Then each term appears with a link to its anchor (`…#term`)

### Story 2: Dereference a Skolem IRI and an ELI path

**As a** consumer
**I want** `/.well-known/genid/{id}` and `/eli/…` to answer like any other URI
**So that** every published node is dereferenceable

**Acceptance criteria:**

- [ ] **AC-2.1** Given a `genid` document endpoint When `GET /.well-known/genid/abc123` Then the description of that genid IRI is served in the negotiated format
- [ ] **AC-2.2** Given an `eli` redirect endpoint When `GET /eli/be/2024/01/01/123` Then `303` to `/doc/eli/be/2024/01/01/123`

## Technical Design

- `EndpointConfiguration` carries `describes` (default `resource`); the bootstrap maps it from the YAML.
- `DocumentEndpointHandler` puts `describes` into the `SpResource` variables; `ConfigDrivenQueryCatalog` returns `DefaultQueries.DEFAULT_QUERIES_WITH_FRAGMENTS` when the mode is `document-and-fragments`, otherwise the plain defaults. Configured per-endpoint profiles still win (ADR 0032).
- `ns`, `genid` and `eli` endpoints are ordinary `document`/`redirect` endpoints in the YAML — the shipped `application.yml` shows them.

## Test Strategy

- `ConfigDrivenQueryCatalogTest.documentAndFragmentsAddsTheFragmentQuery`: the fragment query is added exactly in that mode.
- `HashUriAndUriPolicyIntegrationTest`: the `ns` document carries the mode to the use case, the genid endpoint dereferences, and the ELI redirect answers `303` with the right `Location`.

# 0036. The URI policy is configuration on the existing endpoint kinds; documents with hash URIs are found by the start of their URI

- **Status:** Accepted (implemented in feature 009, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

FR-URI-01 says the URI structure of a domain is configuration, not code: besides the default `id`/`doc` scheme, domains publish `ns` pages for their vocabularies (FR-URI-03), Skolem IRIs under `/.well-known/genid/` for published blank nodes (FR-URI-04), and ELI-conformant `/eli/…` paths for legislation (FR-URI-05). ADR 0031 already made `describes` (`resource` or `document-and-fragments`) part of a document endpoint's configuration (decision 4), and FR-URI-12 (phase 2) asks a document to describe its hash URIs together with itself. Open question 47 asked how the queries find the fragments.

## Decision

- **ns, Skolem and ELI are ordinary endpoints in the YAML** — a `document` endpoint for `/ns/{concept}` and `/.well-known/genid/{id}`, a `redirect` endpoint for `/eli/{*path}` — no new endpoint kind and no special-casing in code. The shipped `application.yml` shows all three.
- **`describes: document-and-fragments` is implemented end to end**: the web adapter passes the mode to the SPARQL side as the resource variable `describes`, and the query catalog adds the fragment query, which finds fragments **by the start of their URI** (`STRSTARTS(STR(?fragment), CONCAT(STR(?resource), "#"))`) — answering open question 47: the data needs no `rdfs:isDefinedBy`. The fragment query runs last, so the resource's own triples are kept first at the description ceiling (NFR-OPS-09). The default stays `resource`.
- **Skolem IRIs need no lookup code**: the loading chain publishes blank nodes as genid IRIs, so dereferencing one is a normal document request.

## Consequences

- A domain's whole URI policy — generic scheme, ns, genid, ELI — is one YAML block, validated at start-up like the rest (AC-5.x).
- Hash-URI documents hold their terms' triples without extra data requirements; a store scan per fragment query is accepted, bounded by the query time-out, and configurable away per endpoint with its own profile queries (ADR 0032).
- Moved and removed URIs (`301`/`410`) and the domain front page remain later features.

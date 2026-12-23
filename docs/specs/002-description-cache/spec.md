# Feature 002: Description cache with weak ETag/304, rate limiting and a description size ceiling

**Status:** Draft
**Created:** 2026-12-23 (written retrospectively during a documentation audit; the feature was implemented on 2026-12-17)
**Branch:** `001-dereference-resource-as-rdf` (implemented directly on the main feature branch)

---

## Problem Statement

Feature 001 answers one resource as RDF, but every answer then runs the configured queries against the store and serialises the result again. NFR-OPS-03 asks for a cache and for entity tags, NFR-OPS-08 for rate limiting and NFR-OPS-09 for bounded descriptions, so that one large resource or one busy client cannot take down a domain. This feature puts those three mechanisms in place, on the ports and adapters of the hexagonal design.

## Goals

- A **description cache** behind the `DescriptionCache` port: the assembled RDF graph is cached under its cache key (tenant, endpoint, resource, profile, access level), and **not** its serialisation — the media type is applied after the cache ([ADR 0020](../../adr/0020-cache-key-and-entity-tag.md), decision 1). The shipped implementation is `InMemoryDescriptionCache` in the bootstrap, a `ConcurrentHashMap` bound to one boot id: entries never outlive the JVM and never cross a restart.
- **Weak entity tags and `304 Not Modified`**: `EntityTags` computes a weak tag (`W/"…"`) as a short hash of everything a representation depends on — the SPieGeL version, the tenant's configuration version, the per-boot data version, the cache key and the variant (media type) ([ADR 0020](../../adr/0020-cache-key-and-entity-tag.md), decisions 4 and 5). A matching `If-None-Match` is answered `304` **without a query and without serialisation**.
- **Rate limiting** behind the `RateLimitPort`: every request is counted per client address (as passed on by the proxy), tenant and endpoint kind ([ADR 0022](../../adr/0022-edge-concerns.md), decisions 5 and 7). A client over its limit gets **429** with problem type `https://w3id.org/spiegel/problem/rate-limited` ([ADR 0016](../../adr/0016-problem-details-for-errors.md)), `Retry-After` with the window length and `Cache-Control: no-store`.
- A **description size ceiling** (`DescriptionCeiling`, NFR-OPS-09, [ADR 0032](../../adr/0032-configured-queries-define-a-description.md) decision 2): a description larger than the tenant's maximum is cut off at the ceiling and **marked as incomplete**, never silently — with the triple `<resource> <https://w3id.org/spiegel/ns/incomplete> "true"` and the metric `spiegel.descriptions.incomplete` per tenant and endpoint.

## Non-Goals

- A cache of **serialised bytes**: every response is still serialised from the cached graph (ADR 0020, decision 6).
- A **shared or distributed cache**: the shipped cache is in-memory per node; rate limits are divided over the configured number of nodes rather than counted centrally.
- **Background refresh** of cached descriptions: that is feature 048 (ADR 0075) and feature 056 (ADR 0084), which build on this cache without changing its serving semantics.
- The **header** that NFR-OPS-09 also asks for to mark an incomplete description: the RDF mark and the metric are implemented, the header is an open point.

## User Stories

### Story 1: A repeated request does not run the queries again

**As a** visitor asking for the same resource in another format
**I want** the description to come from the cache
**So that** the store is queried once per description, not once per request

**Acceptance criteria:**

- [ ] **AC-1.1** Given a description cached under (tenant, endpoint, resource, profile, access level), when the same resource is asked in another media type with the same profile, then the cached graph is served and the repository is not called again
- [ ] **AC-1.2** When the profile or access level differs, then the request is a cache miss and runs the use case

### Story 2: A revalidating client gets 304 without work

**As a** crawler or proxy holding an entity tag
**I want** a `304 Not Modified` when nothing changed
**So that** revalidation costs no query and no serialisation

**Acceptance criteria:**

- [ ] **AC-2.1** Given a response with `ETag: W/"…"`, when a request carries that tag in `If-None-Match` and the versions and variant are unchanged, then the answer is `304` without a store query
- [ ] **AC-2.2** When the data version, configuration version, SPieGeL version or variant changed, then the tag differs and the full response is served

### Story 3: One busy client cannot exhaust the domain

**As an** operator of a domain
**I want** rate limits per client, tenant and kind
**So that** a single client or a `/sparql` storm stays bounded (NFR-OPS-08)

**Acceptance criteria:**

- [ ] **AC-3.1** Given the shipped defaults (600 requests per minute per kind, 60 for `sparql`, window of 60 seconds), when a client exceeds its limit, then the answer is `429` with the rate-limited problem type, `Retry-After` and `no-store`
- [ ] **AC-3.2** When a tenant or kind has its own configured limit, then that limit wins over the shared default, and every node counts up to the limit divided by `spiegel.nodes`

### Story 4: A too-large description is never cut off silently

**As a** consumer of a very large resource
**I want** to see that the description is incomplete
**So that** I do not mistake a truncated answer for the whole resource (NFR-OPS-09)

**Acceptance criteria:**

- [ ] **AC-4.1** Given a tenant with `max-description-triples` (default 10,000), when the assembled description exceeds that maximum, then it is cut off at the ceiling and carries `<resource> <https://w3id.org/spiegel/ns/incomplete> "true"`
- [ ] **AC-4.2** When a description reaches the ceiling, then `spiegel.descriptions.incomplete` is counted with the tenant and endpoint tags
- [ ] **AC-4.3** When a description stays within the ceiling, then it is returned untouched

## Technical Design

- **Ports** (application): `DescriptionCache` and `RateLimitPort` in `spiegel-application/port/out`; `DescriptionCeiling` and the cache use in `GetResourceService`.
- **Adapters** (web and bootstrap): `EntityTags` and the `304` handling in `DocumentEndpointHandler`; `RateLimitFilter`, `RateLimiter` and `RateLimitProperties` in `adapter/in/rest/request`; `InMemoryDescriptionCache` in `spiegel-bootstrap/cache`; wiring in `ApplicationConfig` and `EndpointRouteRegistrar`.
- **Configuration** under `spiegel.defaults`: `max-description-triples` (10,000) with per-tenant overrides, `limits-window-seconds` (60), `limits` (`default: 600`, `sparql: 60`) with per-tenant overrides, and `spiegel.nodes` to divide the limits over the nodes.
- **Verification**: `DescriptionCacheAndETagIntegrationTest`, `RateLimitFilterTest`, `GetResourceServiceTest` and the endpoint integration tests of features 001 and 003.

## Relations

- [ADR 0020](../../adr/0020-cache-key-and-entity-tag.md): cache key and entity tags.
- [ADR 0022](../../adr/0022-edge-concerns.md): which edge concerns move into SPieGeL, including rate limiting.
- [ADR 0032](../../adr/0032-configured-queries-define-a-description.md): the description ceiling.
- [ADR 0075](../../adr/0075-cache-refresh.md) and [ADR 0084](../../adr/0084-cache-refresh-phase2.md): background refresh and backoff, later phases on this cache.

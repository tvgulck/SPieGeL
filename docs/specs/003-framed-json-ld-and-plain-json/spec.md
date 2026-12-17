# Feature 003: Framed JSON-LD with a frozen context, and plain JSON

**Status:** Draft
**Created:** 2026-12-17
**Branch:** `003-framed-json-ld-and-plain-json`

---

## Problem Statement

Feature 001 serves every description as JSON-LD, but written without a frame and without a context: a flat `@graph` of nodes keyed by full IRIs, every value in an array, blank nodes referred to by generated identifiers. A web developer must find the subject among the nodes, resolve blank nodes by hand and join the labels of linked resources. A request for `application/json` is refused with `406` (AC-3.11 of [feature 001](../001-dereference-resource-as-rdf/spec.md)), so a plain JSON consumer gets nothing at all.

This feature makes the JSON of a description usable directly: framed by one generic frame into an array with the resource first, compacted with a context that is frozen per tenant and served by SPieGeL itself at a versioned URI under `/context/`, and offered as `application/json` as well, with the context in a `Link` header. The decisions behind it are [ADR 0017](../../adr/0017-framed-json-ld-with-a-frozen-context.md) (amended 2026-12-17), [ADR 0024](../../adr/0024-json-ld-from-sparql-construct.md) and, for the endpoint that serves the contexts, [ADR 0031](../../adr/0031-configure-endpoints-by-kind.md). This spec states what the service must do, and refers to the ADRs for how.

## Goals

- Every JSON-LD description is framed: one `@context` and a `@graph` array, with the resource as the first object — blank nodes nested in place, linked resources as objects with what the description holds about them — and every other subject after it, ordered by IRI. The document is an array even when the resource is its only object, so that the shape never depends on the data (FR-CN-11).
- Each tenant has one context, generated and then frozen: proposed by a tool in the CI of the configuration repository, reviewed by the Linked Data team, and stored in the configuration as a file. A published context only grows; a change to a published term needs a new version with its own URI, and the earlier versions remain served.
- SPieGeL serves the contexts itself, from the tenant's own host, at versioned URIs under `/context/` through an endpoint of the kind `static`, with long-lived caching. A description refers to its context by that URI. No context is fetched from another host at run time (NFR-SEC-06).
- A request for `application/json` returns the same framed document, with the context in a `Link` header with `rel="http://www.w3.org/ns/json-ld#context"`, as JSON-LD 1.1 allows (FR-CN-11).
- The framed document is lossless: a predicate without a term in the context stays a prefixed name or a full IRI, so an RDF client always gets the same triples as in any other format.

## Non-Goals

- **The `profile` parameter on `/sparql` results** ([ADR 0024](../../adr/0024-json-ld-from-sparql-construct.md)): a later feature. In this feature the `profile` parameter on a description is still ignored, as in feature 001 (AC-3.16); whether descriptions on `/doc` also honour `expanded` and `flattened` is not decided by ADR 0024.
- **Paged lists with the Hydra terms added to the context** (FR-RA-07, [ADR 0015](../../adr/0015-paged-lists-as-resources.md)): feature 004 reuses the same mechanism and the same context.
- **Profiles negotiated per request** (FR-CN-03): phase 2. In this feature the context is per tenant, not per profile.
- **HTML pages and HTML error pages** (FR-HTML-*, FR-CN-10 for browsers): feature 005.
- **Caching of descriptions, entity tags and `304`**: feature 002. Contexts, however, are static files and get their long-lived cache headers from this feature.
- **Refining the context generator's heuristics** (for example deriving "at most one value" from data where a domain has no SHACL shapes): the generator ships with this feature as a tool in `spiegel-tools` ([ADR 0026](../../adr/0026-system-boundary.md)), but its proposals are reviewed by people; improving the guesses is ongoing work, not a goal of this feature.
- **Changing or removing a published term**: forbidden by decision 3 of [ADR 0017](../../adr/0017-framed-json-ld-with-a-frozen-context.md). Not a goal, ever.

## Users and Context

**Primary users:** web developers who consume the JSON or JSON-LD of a description from a browser or a script, and expect short keys and stable shapes; and RDF clients that parse the JSON-LD back into triples and expect no loss.

**Secondary users:** the Linked Data team, who review the proposed context in CI and publish new versions; and operators who trace a request for a context file.

**Usage context:** a browser fetches a `doc` URI with `Accept: application/json` or `application/ld+json`, or follows a `.jsonld` URL; a script reads `data["@graph"][0]` and expects the same shape for every resource of the domain, whatever the data holds.

**Terms:** a *domain* is a body of published data, served by SPieGeL as a *tenant*, as in [feature 001](../001-dereference-resource-as-rdf/spec.md). A *context* is the JSON-LD 1.1 context that maps terms to IRIs, types and containers; a *frame* decides the shape of the document. See the [glossary](../../analysis/01-context/glossary.md).

**User mental model:** the description is "the data about the thing" as one JSON tree, with the names the domain published; those names keep their meaning and shape, so client code does not break silently when the data changes.

## User Stories

### Story 1: Read a description as framed JSON-LD

**As a** web developer
**I want** the JSON-LD of a description to be an array with the resource as its first object, with nested values and short keys
**So that** I can read the data without resolving IRIs, blank nodes or labels by hand

**Acceptance criteria:**

- [ ] **AC-1.1** Given a description exists When it is requested with `Accept: application/ld+json`, or as `.jsonld`, or with `_format=jsonld` Then the response is `200` with `Content-Type: application/ld+json`, and its body has one `@context` set to the tenant's current context URI, such as `https://data.example.org/context/v3.jsonld`, and a `@graph` array
- [ ] **AC-1.2** Given a description whose only subject is the resource When it is framed Then `@graph` is still an array with one object, the resource; the shape does not depend on the data
- [ ] **AC-1.3** Given the resource has blank nodes as values of its properties, nested as the queries fetched them (FR-RA-04) When it is framed Then those blank nodes are nested in place inside the resource's object, not listed as separate objects of `@graph`
- [ ] **AC-1.4** Given the description holds the label and type of a linked resource When it is framed Then the linked resource appears as a nested object with its `id` and only what the description holds about it: label and type
- [ ] **AC-1.5** Given a description with subjects other than the resource, such as those of incoming relations ([ADR 0032](../../adr/0032-configured-queries-define-a-description.md)) When it is framed Then every subject that is not already nested in the resource follows as an object of its own in `@graph`, ordered by IRI; where such an object refers to the resource, it holds only its `id`, so that the resource is not repeated
- [ ] **AC-1.6** Given a node that appears in more than one place in the description When it is framed Then `@embed` is `@always`: the node has the same shape wherever it appears
- [ ] **AC-1.7** Given the same description served as Turtle and as framed JSON-LD When both bodies are parsed into RDF graphs Then the graphs hold the same triples: the framing adds no triple and drops none
- [ ] **AC-1.8** Given the description holds a predicate for which the context has no term When it is framed Then the predicate appears as a prefixed name or a full IRI, and parsing the document yields the same triple as the other formats (decision 5 of [ADR 0017](../../adr/0017-framed-json-ld-with-a-frozen-context.md))

### Story 2: Read the same document as plain JSON

**As a** web developer
**I want** `application/json` to return the same framed document, with the context in a `Link` header
**So that** I can use a plain JSON fetch, without a JSON-LD processor, and still know the keys' meaning

**Acceptance criteria:**

- [ ] **AC-2.1** Given a description exists When it is requested with `Accept: application/json` only Then the response is `200` with `Content-Type: application/json` and the same body as the `application/ld+json` representation (this extends AC-3.11 of [feature 001](../001-dereference-resource-as-rdf/spec.md), which answered `406` in that feature)
- [ ] **AC-2.2** Given such a `200` response When its headers are read Then it has `Link: <context URI>; rel="http://www.w3.org/ns/json-ld#context"`, next to the `rel="alternate"` links of FR-CN-04
- [ ] **AC-2.3** Given a description exists When it is requested as `/doc/organisatie/42.json`, or with `_format=json` Then the response is the plain-JSON representation, whatever `Accept` says (FR-CN-02)
- [ ] **AC-2.4** Given `Accept: application/ld+json, application/json` with equal quality When the description is returned Then it is in JSON-LD: SPieGeL's order of preference is Turtle, JSON-LD, plain JSON, N-Triples, RDF/XML, RDF/JSON (this extends AC-3.6 of feature 001, which listed the five RDF formats)
- [ ] **AC-2.5** Given a plain-JSON response negotiated by `Accept` When its headers are read Then it has `Vary: Accept` and `Content-Location` set to the format-specific URL, such as `/doc/organisatie/42.json`, and a `Link` with `rel="alternate"` and the matching `type` for each of the six formats (FR-CN-04, FR-CN-06, FR-CN-07); a format-specific URL sends neither `Vary: Accept` nor `Content-Location` (AC-3.8 of feature 001)
- [ ] **AC-2.6** Given any URL of this feature When a client sends `HEAD` instead of `GET` Then the status and headers are the same as for `GET`, and the body is empty (FR-CN-09)

### Story 3: Fetch the tenant's context at its versioned URI

**As a** consumer or a validator
**I want** the context at a stable, versioned URI on the tenant's own host, with long-lived caching
**So that** I can cache it, link to it and check a document against exactly the version it was compacted with

**Acceptance criteria:**

- [ ] **AC-3.1** Given a tenant whose current context is version `v3` When a client requests `GET /context/v3.jsonld` Then the response is `200` with `Content-Type: application/ld+json` and the body is the context file of the configuration, served from a `static` endpoint ([ADR 0031](../../adr/0031-configure-endpoints-by-kind.md))
- [ ] **AC-3.2** Given a context version that was published earlier, such as `v1` or `v2` When it is requested Then it is still served, unchanged; publishing a new version never withdraws an earlier one
- [ ] **AC-3.3** Given any `200` response for a context When its headers are read Then it has long-lived caching, such as `Cache-Control: public, max-age=31536000, immutable`, because a version never changes once published
- [ ] **AC-3.4** Given a tenant matched by path prefix or behind a proxy, with base `https://data.example.org` When its context is requested When a description refers to it Then the URI in `@context` and in the `Link` header is the absolute public URI `https://data.example.org/context/v3.jsonld`, formed from the base, never the internal host or prefix (FR-EP-04)
- [ ] **AC-3.5** Given a request for a context version that was never published, such as `/context/v99.jsonld` Then the response is `404` with problem type `not-found`
- [ ] **AC-3.6** Given a `static` endpoint When its path is matched Then no format suffix is stripped from the path, so that `/context/v3.jsonld` keeps its name (decision 9 of [ADR 0031](../../adr/0031-configure-endpoints-by-kind.md))
- [ ] **AC-3.7** Given any tenant When `/context/` is requested or configured Then that path is reserved on every host, like `/sparql`: the service refuses a configuration in which another endpoint of the tenant can match a path under `/context/`

### Story 4: Trust the keys

**As a** client developer
**I want** a published key to keep its meaning and its shape, and an unknown predicate to survive as a prefixed name or a full IRI
**So that** my code does not break silently when the data or the context grows

**Acceptance criteria:**

- [ ] **AC-4.1** Given a published context When a new version of it is published Then every term of the earlier version keeps its IRI, its type and its container; only new terms are added
- [ ] **AC-4.2** Given a term whose meaning or shape would change When the team wants that change Then it is published as a new context version with its own URI, such as `/context/v4.jsonld`, and the earlier versions remain served; it is never changed in place
- [ ] **AC-4.3** Given the context When a description is compacted with it Then `id` and `type` are used as aliases of `@id` and `@type`; an IRI value appears as an object with `"@id"` (`"@type": "@id"` in the context); a typed literal keeps its datatype; language-tagged text appears as a language map (`"@container": "@language"`); and several values always appear as an array (`"@container": "@set"`), unless the context says there is at most one value
- [ ] **AC-4.4** Given the context When a predicate collides on its local name with another predicate Then the predicate in the namespace that comes first in the tenant's prefix order keeps the short name, and the other gets a prefixed name
- [ ] **AC-4.5** Given a description with a predicate unknown to the context When it is framed and parsed back Then the triple is the same as in the other formats, with the predicate as a prefixed name or a full IRI (same as AC-1.8)

### Story 5: Publish a context through configuration

**As a** member of the Linked Data team
**I want** the context to be a reviewed file in the configuration, proposed by a generator in CI
**So that** publishing a new version is a configuration change in the configuration repository, not a release of SPieGeL

**Acceptance criteria:**

- [ ] **AC-5.1** Given the configuration repository of a tenant When CI runs Then the context generator, shipped with SPieGeL as a tool in `spiegel-tools` ([ADR 0026](../../adr/0026-system-boundary.md)), proposes a context for the domain: from its SHACL shapes first, and otherwise from the derived structure of its data; the proposal is reviewed by the Linked Data team before it is committed ([ADR 0013](../../adr/0013-tenant-configuration-delivery.md))
- [ ] **AC-5.2** Given a committed context file When the configuration artefact is built and mounted read-only Then SPieGeL serves it under `/context/` from the location that the tenant's `static` endpoint names, such as `contexts/` in the sketch of [ADR 0031](../../adr/0031-configure-endpoints-by-kind.md)
- [ ] **AC-5.3** Given a configuration that names a context file that is missing, or a file that is not a valid JSON-LD context When the service starts Then it refuses the configuration and names the violation, like any other invalid configuration (AC-5.4 of [feature 001](../001-dereference-resource-as-rdf/spec.md))
- [ ] **AC-5.4** Given a tenant without a configured context When its descriptions are requested as JSON-LD Then they are still framed as AC-1.1 to AC-1.7 require, compacted with a context that holds no domain terms, so that predicates appear as full IRIs until the tenant publishes a context; adding terms later only grows the context, which published clients survive (AC-4.1)
- [ ] **AC-5.5** Given a request for a description When its JSON-LD is written Then the context is never fetched from another host at run time: the `@context` is always the tenant's own versioned URI (NFR-SEC-06)

## Functional Requirements

### FR-1: The framed shape of a JSON-LD description

**Must:**
- write every JSON-LD description as one object with `@context` and a `@graph` array, compacted with the tenant's current context and referred to by its URI (FR-CN-11, [ADR 0017](../../adr/0017-framed-json-ld-with-a-frozen-context.md), amended 2026-12-17);
- put the resource of the request first in `@graph`, as a tree: blank nodes nested in place (FR-RA-04), linked resources as objects with their `id` and only what the description holds about them, such as label and type;
- put every other subject of the description that is not nested in the resource after it, as an object of its own, ordered by IRI; where such an object refers to the resource, it holds only its `id`;
- use `@embed: @always`, so that a node has the same shape wherever it appears;
- keep `@graph` an array even when the resource is its only object;
- hold the same triples as every other format of the same description (AC-1.7): framing restructures, it never adds or drops.

**Must not:**
- use one root object instead of the array, or drop subjects that the queries returned, such as those of incoming relations ([ADR 0032](../../adr/0032-configured-queries-define-a-description.md));
- let the shape depend on the data: a second value may turn a string into an array in the data's view, but the context, not the data, decides that (FR-2).

### FR-2: Compaction with the tenant's frozen context

**Must:**
- compact the framed document with the tenant's current context, so that keys are the short names the context defines (FR-CN-11);
- use the context's terms as published: `id` and `type` as aliases of `@id` and `@type`, `"@type": "@id"` for IRI values, the datatype for typed literals, `"@container": "@language"` for language-tagged text, and `"@container": "@set"` for several values unless the context says there is at most one;
- keep what the context does not know lossless: a predicate without a term becomes a prefixed name or a full IRI, so that an RDF client always gets the same triples (decision 5 of ADR 0017);
- resolve a collision on a local name by the tenant's prefix order: the namespace that comes first keeps the short name, the other gets a prefixed name.

**Must not:**
- change a published term's IRI, type or container in place; a change needs a new context version with its own URI, and the earlier versions remain served (decision 3 of ADR 0017);
- derive the context at run time, per response or per data version: keys and shapes must not depend on the data.

### FR-3: Plain JSON as a sixth representation

**Must:**
- offer `application/json` for every description, alongside the five RDF formats of feature 001 (FR-CN-01), returning the same framed document as `application/ld+json`;
- send `Link: <context URI>; rel="http://www.w3.org/ns/json-ld#context"` with every plain-JSON response, as JSON-LD 1.1 allows (decision 6 of ADR 0017);
- recognise the format by `Accept`, by a `.json` suffix and by `_format=json`, with the same precedence as the other formats: suffix, then `_format`, then `Accept` (FR-CN-02, FR-CN-08);
- extend SPieGeL's order of preference to Turtle, JSON-LD, plain JSON, N-Triples, RDF/XML, RDF/JSON (AC-2.4);
- include the plain-JSON representation in the `rel="alternate"` links, and apply FR-CN-06, FR-CN-07 and FR-CN-09 to it as to the other formats.

**Must not:**
- answer `406` for `Accept: application/json` alone any more; the `406` of AC-3.11 of feature 001 applies only while this feature is not deployed;
- serve `application/json` for anything but a description: errors stay `application/problem+json` (FR-CN-10).

### FR-4: Serving the contexts as static endpoints

**Must:**
- serve each context of a tenant from an endpoint of the kind `static` ([ADR 0031](../../adr/0031-configure-endpoints-by-kind.md)), with a path such as `/context/{*file}` and the location of the context files in the configuration, such as `contexts/`;
- serve every published version at its own URI, such as `/context/v3.jsonld`, and never withdraw an earlier version;
- send `Content-Type: application/ld+json` for a `.jsonld` context and long-lived caching, such as `Cache-Control: public, max-age=31536000, immutable`, because a version never changes once published;
- form the context URI in `@context` and in the `Link` header as an absolute URI from the tenant's base (FR-EP-04);
- match the path of a `static` endpoint as sent, without stripping a format suffix, so that `/context/v3.jsonld` keeps its name (decision 9 of ADR 0031);
- reserve `/context/` on every host, like `/sparql`, and refuse a configuration in which another endpoint of a tenant can match a path under it.

**Must not:**
- fetch a context from another host at run time; the `@context` of a description is always the tenant's own versioned URI (NFR-SEC-06);
- serve a context with a format suffix stripped, or with `Vary: Accept`.

### FR-5: The context as configuration

**Must:**
- hold the contexts of a tenant as files in the configuration artefact, next to the YAML file, and serve them from the location the `static` endpoint names ([ADR 0013](../../adr/0013-tenant-configuration-delivery.md), amended 2026-11-01);
- run the context generator, shipped as a tool in `spiegel-tools` ([ADR 0026](../../adr/0026-system-boundary.md)), in the CI of the configuration repository, proposing a context from the domain's SHACL shapes first, otherwise from the derived structure of its data (decision 2 of ADR 0017);
- refuse a configuration at start-up that names a context file which is missing or not a valid JSON-LD context, and name the violation (AC-5.3).

**Must not:**
- generate, change or complete a context while a request is handled; the context of a response is always a published, frozen version.

### Relation to `/sparql`

[ADR 0024](../../adr/0024-json-ld-from-sparql-construct.md) decides how `CONSTRUCT` and `DESCRIBE` results on `/sparql` are written as JSON-LD: compacted with the tenant's current context by default, or expanded or flattened when the client asks with the JSON-LD `profile` parameter of `application/ld+json`; `framed` is not supported there. That endpoint is a later feature. This feature must make the tenant's current context available to the adapter that writes those results — compaction happens in the SPARQL adapter, and the core neither holds nor writes the result ([ADR 0010](../../adr/0010-jena-graph-types-in-the-core.md), decision 4 of ADR 0024) — but serves no `profile` parameter itself: descriptions on `/doc` stay framed and ignore the parameter, as in feature 001 (AC-3.16).

## Non-Functional Requirements

### Performance

- Framing and compaction add at most what NFR-PERF-01 allows on top of the description itself; the cost per response is to be confirmed by the spike of [ADR 0017](../../adr/0017-framed-json-ld-with-a-frozen-context.md), which checks how framing and compaction are done with Jena 6 and its Titanium JSON-LD 1.1 processor and what they cost against NFR-PERF-01.
- No cache of serialised bytes is assumed: the description cache of feature 002 holds the description, not its serialisation ([ADR 0020](../../adr/0020-cache-key-and-entity-tag.md), decision 6), until that spike or measurements show that serialisation from the cache is too slow.

### Security

- No context is fetched from another host at run time; SPieGeL contacts only the data sources and files in its configuration (NFR-SEC-06).
- A context file holds only terms, never credentials; credentials stay in the platform's secret store ([ADR 0013](../../adr/0013-tenant-configuration-delivery.md)).

### Caching

- Context responses carry long-lived cache headers (AC-3.3), because a published version never changes; earlier versions remain served for clients that still refer to them.
- The description cache of feature 002 is keyed on the description, not on the format, so a framed JSON-LD response and a Turtle response of one description share one cache entry ([ADR 0020](../../adr/0020-cache-key-and-entity-tag.md)).

## Error Scenarios

| Scenario | Expected Behavior |
|----------|-------------------|
| `Accept` offers neither an RDF format nor `application/json`; unknown `_format` or suffix | `406`, `not-acceptable` (FR-CN-05) |
| Suffix and `_format` disagree, or an `Accept` header that cannot be parsed | `400`, `invalid-request` |
| Context version never published, such as `/context/v99.jsonld` | `404`, `not-found` |
| Another endpoint of the tenant can match a path under `/context/` | Service refuses to start and names the endpoints |
| Configuration names a context file that is missing or not a valid JSON-LD context | Service refuses to start and names the violation |
| Method other than `GET` or `HEAD` on a description or a context | `405`, `method-not-allowed`, `Allow: GET, HEAD` |
| A data source fails, refuses a query or times out while a description is built | `502` `source-error` or `504` `source-timeout`, `Cache-Control: no-store`, no store message or query text (unchanged from feature 001) |
| Any error of this feature | `application/problem+json` with a stable `type` under `https://w3id.org/spiegel/problem/`, whatever format was asked for (FR-CN-10, [ADR 0016](../../adr/0016-problem-details-for-errors.md)) |

## Open Questions

- The spike of [ADR 0017](../../adr/0017-framed-json-ld-with-a-frozen-context.md) is still to run: how framing and compaction are done with Jena 6 and Titanium — whether Jena's writer passes a frame through or SPieGeL calls Titanium directly, and whether one frame can produce the `@graph` array of the amended decision 1 or the resource and the other subjects are framed separately — and what they cost per response against NFR-PERF-01. Until it runs, the performance figures of this feature are unconfirmed.
- Whether descriptions on `/doc` also honour the `expanded` and `flattened` profile parameters, which [ADR 0024](../../adr/0024-json-ld-from-sparql-construct.md) leaves undecided for `/doc`.

## Out of Scope (Future Considerations)

- The `profile` parameter on `/sparql` results, with compaction in the SPARQL adapter ([ADR 0024](../../adr/0024-json-ld-from-sparql-construct.md)): a later feature, which reuses this feature's context.
- Paged lists of large properties, with the Hydra terms added to the context (FR-RA-07, [ADR 0015](../../adr/0015-paged-lists-as-resources.md)): feature 004.
- HTML pages and HTML error pages, with HTML as the default format: feature 005.
- Negotiating profiles per request (FR-CN-03) and a context per profile: phase 2.
- Refining the context generator's derivation from data where a domain has no SHACL shapes: ongoing work on the tool, not on the service.

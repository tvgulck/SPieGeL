# Feature 038: A real /events endpoint (FR-ES-01 phase 2, read side)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/038-events-endpoint` (feature 038)

---

## Problem Statement

FR-ES-01 phase 1 (feature 029, ADR 0056) made event streams **discoverable**: the dataset description lists them as `dcat:DataService`s and every resource links to the stream that publishes it with `Link: <stream>; rel="collection"` (ADR 0023). But SPieGeL did not **serve** a stream itself. A domain that records its moves, removals and new versions as data in the store (FR-URI-11: `dct:isReplacedBy`, a `spiegel:removed` tombstone, version objects) had no SPieGeL endpoint that reads that data. Phase 2 adds a real, read-only events endpoint: the domain's event stream as data, read from the store with a tenant-configured query.

## Goals

- A new endpoint kind **`events`**, configured with a path (example `/events`). The endpoint is **optional**: it is not part of the default endpoint set (ADR 0031, decision 13).
- `GET /events` answers an **HTML page** listing the events, each with its **date**, its **type** and a **link to the affected resource**. An empty stream shows an empty-state message; a failed query shows a note while the page still renders.
- For **RDF Accept headers**, the same events as an **RDF graph**: a `hydra:Collection` at the endpoint's URI whose members are the events, each a `spiegel:Event` with its type (`spiegel:eventType`), its optional date (`dct:date`) and a link to the affected resource (`spiegel:about`). HTML has priority; the RDF graph is kept minimal.
- The tenant configures the stream with one new setting **`event-stream`**: a **`query`** (a SELECT whose first variable is the affected resource, with optional `?date` and `?type`) and **`max-events`** (default 50). The shipped default query selects the resources with a `dct:isReplacedBy` or `spiegel:removed` marker, ordered by date descending.
- The query runs at the **public access level**, **policy-checked** like any query (ADR 0011), **bounded** by `max-events` and the data source's maximum, and **cached per boot** (NFR-OPS-03); a restart refreshes the stream. This is documented as the phase-2 caching trade-off.
- The dataset description already lists event streams via feature 029 — **no change needed there**.

## Non-Goals

- **Writing events**: SPieGeL never writes to the store. The events are data, maintained by the data owner and the loading chain (FR-URI-11, ADR 0023).
- A full **LDES/TREE profile** (version objects with their own IRIs, `tree:member`, stream paging): phase 2 keeps the graph minimal; an LDES profile can replace the minimal vocabulary later without changing the endpoint.
- **Push or streaming** delivery (WebSub, SSE): clients poll the endpoint.
- Changes to the dataset description or the `rel="collection"` links (feature 029).

## User Stories

### Story 1: See what changed in the domain

**As a** visitor of the domain
**I want** an HTML page that lists the recent events — moves, removals, new versions —
**So that** I see what changed without running a SPARQL query

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with an `events` endpoint and two events in the store, when `GET /events` as HTML, then the page lists both events, each with its date, its type and a link to the affected resource
- [ ] **AC-1.2** When the stream is empty, then the page shows an empty-state message
- [ ] **AC-1.3** When the event query fails, then the page shows a note and still renders

### Story 2: Read the events as RDF

**As a** Linked Data client
**I want** the events as an RDF graph at the same URI
**So that** I can harvest the domain's changes without scraping HTML

**Acceptance criteria:**

- [ ] **AC-2.1** When `GET /events` with `Accept: text/turtle`, then the response is a `hydra:Collection` at the endpoint's URI whose members are the events
- [ ] **AC-2.2** Each event carries its type, its optional date and a link to the affected resource; SPieGeL adds no triples about the affected resources themselves (ADR 0023, decision 3)

### Story 3: Configure the stream

**As a** publisher of the domain
**I want** to configure the event query and its bound
**So that** the stream shows exactly the events my domain records

**Acceptance criteria:**

- [ ] **AC-3.1** The tenant sets `event-stream.query` and `event-stream.max-events`; when omitted, the shipped default query (resources with a `dct:isReplacedBy` or `spiegel:removed` marker, most recent first) and 50 events apply
- [ ] **AC-3.2** The query runs at the public access level, policy-checked, bounded by `max-events` and cached per boot
- [ ] **AC-3.3** An invalid `max-events` (outside 1–10000) fails the boot at the mapping in the bootstrap

## Technical Design

- **Kind `EVENTS`** added to both `EndpointConfiguration.Kind` (web adapter) and `EndpointProperties.Kind` (bootstrap), and to the kind whitelist of `ConfigurationValidator`. `EndpointRouteRegistrar.registerEvents` registers the handler for GET and HEAD with the tenant condition, like the `page` endpoint; the endpoint's data source is the endpoint's `dataSource` or the tenant's default.
- **`TenantConfiguration.EventStream(query, maxEvents)`** — one group record **appended as ONE component at the END** of `TenantConfiguration` (after `distributions` of feature 036), per the insertion-position rule of features 027–036; `TenantProperties.EventStreamProperties(query, maxEvents)` likewise at the end of `TenantProperties`. `EventStream.DEFAULT` (the shipped default query, 50 events) applies when the tenant configures none; the compact constructor refuses a `maxEvents` outside 1–10000. All canonical-constructor call sites in the repo gained one trailing argument.
- **`ApplicationConfig.eventStreamOf(tenant)`** maps the properties to the web adapter's type, applying the defaults; an invalid `max-events` fails the boot there, like an invalid layout rule (feature 028).
- **`EventsEndpointHandler`** (web adapter): negotiates like the portal and front page (HTML default, RDF for RDF Accept headers, 406 when nothing matches). `readEvents()` runs the configured query once per boot at the public access level (`UserContext.of("anonymous", …)`), policy-checked with `QueryPolicy.check`, bounded by `Math.min(maxEvents, binding.maxResults())`, and cached in a volatile field; without a data source or on failure the stream reads as empty with a failure note. The HTML branch renders the new `events` template; the RDF branch builds the `hydra:Collection` graph with blank event nodes.
- A **commented `application.yml` example** ships the tenant setting and the endpoint.

## Test Strategy

- `EventsEndpointIntegrationTest` (modelled on `FrontPageBlocksIntegrationTest`): a stub `QueryPort` returns two events (a move and a removal, each with date and type). The HTML page lists them with their links, dates and types; the Turtle response contains them as a `hydra:Collection`; a second tenant whose configured query returns no rows shows the empty-state message; the bound sent to the store equals `max-events` (50); two requests cause at most one read of the store (cached per boot).

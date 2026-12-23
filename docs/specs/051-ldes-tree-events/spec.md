# Feature 051: An LDES/TREE profile for the events stream (FR-ES-01 further)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/051-ldes-tree-events` (feature 051)

---

## Problem Statement

FR-ES-01 phase 2 (feature 038, ADR 0065) serves the domain's event stream — the moves, removals and new versions the data owner records in the store (FR-URI-11) — as a minimal `hydra:Collection` whose members are blank `spiegel:Event` nodes. That minimal vocabulary was a deliberate placeholder: the feature's own non-goals named **a full LDES/TREE profile** as the later step that can replace it "without changing the endpoint". Linked Data Event Streams ([LDES](https://w3id.org/ldes), `https://w3id.org/ldes#`) are the standard way to publish an event stream in Flanders and Europe, with [TREE](https://w3id.org/tree/specification) (`https://w3id.org/tree#`) as its hypermedia layer; standard LDES harvesters recognize a stream by its `ldes:EventStream` type, follow its `tree:view` node and order its members by `ldes:timestampPath`. SPieGeL's stream is invisible to all of that tooling today.

One discovery shaped this feature: feature 038 shipped **no pagination** — the stream page is a single bounded page, cached per boot, with no `hydra:view` and no next/previous links. A TREE profile without hypermedia controls is not a TREE profile, so the paging links had to be added first; they are added over the boot's cached events, reusing the `_page` parameter of the query collections (feature 042) and the tenant's existing page size, so **no new tenant configuration** is needed.

## Goals

- **Additive only**: the RDF answer of an `events` endpoint keeps its entire feature-038 shape (`hydra:Collection`, `hydra:member`, the blank `spiegel:Event` members with `spiegel:eventType`, `dct:date` and `spiegel:about`) and gains the LDES/TREE profile next to it. Existing consumers keep working; all feature-038 tests stay green.
- The stream resource gets an additional **`rdf:type ldes:EventStream`**.
- Each event member gets a **`tree:member`** relation from the stream, on the same member nodes as the existing `hydra:member` triples.
- The stream carries a **`tree:view`** relation to a **`tree:Node`** description whose `tree:next`/`tree:previous` **reuse the Hydra page links** (the same page URIs as the `hydra:view` of the now-paged stream), plus **`ldes:timestampPath`** and **`ldes:versionOfPath`** pointing at the predicates under which the configured query's variables land on each member (`dct:date` for `?date`, `spiegel:about` for the first, member variable).
- The **RDF stream is paged** over the boot's cached events with **`_page=N`** (parsed by `ListRequest.ofPage`, as on a query collection) and the tenant's **existing `pageSize`**; the query still runs once per boot, bounded by `max-events`. With the shipped defaults (page size 100, max-events 50) the stream still fits on one page.
- The **HTML page is unchanged**: it lists the boot's events whole and ignores `_page`.
- **No new tenant configuration**: `TenantConfiguration`/`TenantProperties` keep their current components.

## Non-Goals

- **Replacing** the Hydra shape or the `spiegel:` event vocabulary: the profile is additive; a later phase may still replace the placeholder vocabulary.
- **Full LDES server semantics**: no ingestion, retention policy, `ldes:shape`/`tree:shape`, or fragmented enumerations beyond simple paging. ADR 0023's decision that SPieGeL does not compete with the LDES server stands.
- **Version objects with their own IRIs**: the event members stay blank nodes (ADR 0023, decision 3); SPieGeL adds no triples about the affected resources themselves.
- **Paging the HTML page** or changing the dataset description of feature 029.
- **Push or streaming** delivery (WebSub, SSE): clients poll and follow the page links.

## User Stories

### Story 1: Harvest the stream with standard LDES tooling

**As a** Linked Data Event Stream client
**I want** the events endpoint to present itself as an `ldes:EventStream` with `tree:member` members and a `tree:view` node
**So that** standard LDES harvesters can follow the domain's changes without SPieGeL-specific knowledge

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with an `events` endpoint, when `GET /events` with `Accept: text/turtle` or `application/ld+json`, then the stream resource carries `rdf:type ldes:EventStream` next to `hydra:Collection`
- [ ] **AC-1.2** Each event member is linked from the stream with `tree:member` on the same node as its `hydra:member` triple
- [ ] **AC-1.3** The stream carries `tree:view` to a `tree:Node` whose `tree:next` points at the next page URI — the same URI as the Hydra view's `hydra:next`

### Story 2: Order and deduplicate members

**As a** Linked Data Event Stream client
**I want** the stream to declare `ldes:timestampPath` and `ldes:versionOfPath`
**So that** I can order members by their timestamp and map them to the affected resource

**Acceptance criteria:**

- [ ] **AC-2.1** When the configured query binds `?date` values, then the stream carries `ldes:timestampPath dct:date` — the predicate under which `?date` lands on each member
- [ ] **AC-2.2** When the stream has members, then it carries `ldes:versionOfPath spiegel:about` — the predicate under which the query's first (member) variable lands on each member, pointing at the affected resource
- [ ] **AC-2.3** When the stream is empty, then it declares neither path (there are no members carrying them)

### Story 3: Page through a longer stream

**As a** Linked Data client
**I want** to page through the stream with `_page=N` and follow next/previous links
**So that** I can harvest more events than one page holds

**Acceptance criteria:**

- [ ] **AC-3.1** `GET /events?_page=2` answers the second page of the boot's cached events as a collection at `/events?_page=2`, with `hydra:first`/`hydra:previous` and `tree:previous` pointing back at the bare stream URI and no next link on the last page
- [ ] **AC-3.2** An invalid `_page` (not a positive integer) answers the 400 problem, as on a query collection
- [ ] **AC-3.3** A page beyond the last event answers an empty page

### Story 4: Existing consumers keep working unchanged

**As an** existing consumer of the events endpoint
**I want** the Hydra shape, the HTML page and the configuration to keep working exactly as before
**So that** my integration does not break

**Acceptance criteria:**

- [ ] **AC-4.1** The RDF answer still contains the `hydra:Collection` with its `hydra:member` triples and the blank `spiegel:Event` members with their type, date and `spiegel:about` link
- [ ] **AC-4.2** The HTML page is unchanged: it lists the boot's events whole, with or without `_page`
- [ ] **AC-4.3** All feature-038 tests stay green, and a tenant with the shipped defaults (page size 100, max-events 50) still gets its whole stream on one page
- [ ] **AC-4.4** No new tenant configuration is introduced

## Technical Design

- **`LdesTreePage`** (new helper in the web adapter's `endpoint` package, modelled on `HydraListPage`): holds the namespaces `LDES_NS = "https://w3id.org/ldes#"` and `TREE_NS = "https://w3id.org/tree#"` and one static `render(model, collectionUri, members, list, documentUri, hasNext, hasMembers, timestamped)` that adds, at the page's collection URI: `rdf:type ldes:EventStream`; `tree:member` per member; a `hydra:view` blank node typed `hydra:PartialCollectionView` with `hydra:first` and, when they exist, `hydra:previous`/`hydra:next` (rendered like `HydraListPage`); a `tree:view` blank node typed `tree:Node` whose `tree:previous`/`tree:next` reuse the very same page URIs; and the two LDES paths — `ldes:timestampPath dct:date` when `timestamped`, `ldes:versionOfPath spiegel:about` when `hasMembers`. The view nodes are blank nodes, like the `hydra:view` of `HydraListPage`.
- **`EventsEndpointHandler`**: the RDF branch parses `ListRequest.ofPage(request)` (an invalid `_page` fails with the 400 problem, as on a query collection) and calls `eventsGraph(eventsUri, list)`. `eventsGraph` slices the boot's cached event list with the tenant's `pageSize` (a page beyond the last event answers an empty page), roots the collection at `list.uri(eventsUri)` — the bare stream URI on page 1, `?_page=N` after — registers the `ldes` and `tree` namespace prefixes, and calls `LdesTreePage.render` with `hasNext` (more cached events beyond the page), `hasMembers` (the stream is non-empty) and `timestamped` (any cached event carries a date). The query still runs once per boot with the same bound; paging is an in-memory slice of that cache. The HTML branch is untouched.
- **No configuration change**: the page size is the tenant's existing `pageSize` (ADR 0015); `TenantConfiguration` and `TenantProperties` are not touched.
- A commented `application.yml` example needs no new keys; the feature is documented in ADR 0078.

## Test Strategy

- `EventsEndpointIntegrationTest` gains a third tenant **`paged`** (page size 1, its own stub store with two events), so its stream spans two pages and the next/previous links exist; the existing `example` and `empty` tenants are untouched.
- New tests: the Turtle page carries the LDES type, the `tree:member` triples on the same nodes as `hydra:member`, the `tree:view` node with its `tree:next` (and the Hydra view with `hydra:first`/`hydra:next`), `ldes:timestampPath dct:date` and `ldes:versionOfPath spiegel:about`; the same profile in JSON-LD (parsed back into a model); the second page carries the second event, `tree:previous`/`hydra:previous` to the bare stream URI and no next; the HTML page lists the whole stream with and without `_page`; the empty stream declares the type but no members and no paths; an invalid `_page` answers 400.
- The six feature-038 tests run unchanged and stay green (486 tests in the full build, up from 480).

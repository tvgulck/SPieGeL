# Feature 083: TREE/LDES stream metadata — `tree:shape` and the collection description (FR-ES-01 further)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/083-ldes-tree-shape` (feature 083)

---

## Problem Statement

FR-ES-01 phase 2 (feature 038, ADR 0065) gave the domain's event stream a read side, and feature 051 (ADR 0078) added an additive LDES/TREE profile to its RDF answer: the stream is an `ldes:EventStream`, its members are linked with `tree:member`, a `tree:view` node reuses the Hydra page links, and `ldes:timestampPath`/`ldes:versionOfPath` point at the predicates under which the configured query's variables land on each member. ADR 0078 named the later phases that need no change to the endpoint or its configuration — replacing the placeholder `spiegel:` event vocabulary, or **adding `tree:shape`** — and the spec of feature 051 listed `ldes:shape`/`tree:shape` among its non-goals.

Two things about the profile are implied but never stated. The stream **is** a TREE collection (`ldes:EventStream` is a subclass of `tree:Collection`), but only the LDES type is written, so a client that looks for `tree:Collection` directly does not find it. And the **structure of a member** — a blank `spiegel:Event` with exactly one `spiegel:eventType` literal, at most one `dct:date` literal and exactly one `spiegel:about` link — is fixed by the writer but described nowhere: a harvester can follow the stream yet has no machine-readable statement of what a member looks like. [TREE](https://w3id.org/tree/specification) defines `tree:shape` (domain `tree:Collection`, range `sh:NodeShape`) as the SHACL shape each member must conform to; [LDES](https://w3id.org/ldes) defines `ldes:shape` for the same purpose on an event stream. This feature states both, additively. Replacing the placeholder vocabulary remains a separate decision for the product owner and is explicitly out of scope.

## Goals

- **Additive only**: the RDF answer keeps its entire feature-038/051 shape (`hydra:Collection`, `hydra:member`, the blank `spiegel:Event` members, `ldes:EventStream`, `tree:member`, the `tree:view` node, the Hydra view and the LDES paths) and gains the collection metadata next to it. Every pre-existing triple and every pre-existing test expectation that is not directly about the added metadata stays intact.
- The stream resource carries **`rdf:type tree:Collection`** on every page, next to `hydra:Collection` and `ldes:EventStream` — unconditionally, so an empty stream is still a collection.
- When the stream **has members** (the same condition as `ldes:versionOfPath`), the collection carries **`tree:shape` and `ldes:shape`** to one and the same inline **blank `sh:NodeShape`** that describes what every member carries: `sh:targetClass spiegel:Event` and three `sh:property` constraints — `spiegel:eventType` (exactly one literal), `dct:date` (at most one literal, optional) and `spiegel:about` (exactly one IRI link). The counts are `xsd:integer` literals, as SHACL requires.
- The metadata appears in **all five negotiated RDF formats** (Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON), and **every page** of a paged stream carries it, because every page is a collection.
- **Paging links remain correct**: the `tree:view`/`hydra:view` next and previous links are unchanged.
- The **HTML page is byte-identical**, the endpoint, its configuration and the `_page` parameter are unchanged, and **no new tenant configuration** is introduced.

## Non-Goals

- **Replacing the placeholder `spiegel:` event vocabulary** (ADR 0078's other later phase): a separate design decision for the product owner. The shape describes the vocabulary as it is today.
- **A named, dereferenceable shape IRI**: the shape is a blank node described inline in the page graph, like the view nodes of ADR 0078; no new endpoint is added.
- **Full LDES server semantics**: no ingestion, retention policy, or fragmented enumerations beyond the simple paging of feature 051. ADR 0023's decision that SPieGeL does not compete with the LDES server stands.
- **Version objects with their own IRIs**: the event members stay blank nodes (ADR 0023, decision 3); SPieGeL adds no triples about the affected resources themselves.
- **Moving `tree:member` to the `tree:Node`**: members stay on the collection, as ADR 0078 decided.
- **Changing the HTML page**, the dataset description of feature 029, or any template.

## User Stories

### Story 1: Recognise the stream as a TREE collection

**As a** Linked Data Event Stream client
**I want** the events endpoint to state explicitly that the stream is a `tree:Collection`
**So that** I can find it with TREE tooling that does not reason over the `ldes:EventStream` subclass relation

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with an `events` endpoint, when `GET /events` with any negotiated RDF Accept header, then the stream resource carries `rdf:type tree:Collection` next to `hydra:Collection` and `ldes:EventStream`
- [ ] **AC-1.2** An empty stream carries the `tree:Collection` type too, like it carries the `ldes:EventStream` type
- [ ] **AC-1.3** Every page of a paged stream carries the type at its own collection URI (`/events?_page=2` included)

### Story 2: Validate and interpret members against an explicit shape

**As a** Linked Data Event Stream client
**I want** the stream to link to a SHACL shape that describes its members
**So that** I can validate and interpret the members without SPieGeL-specific knowledge

**Acceptance criteria:**

- [ ] **AC-2.1** When the stream has members, then the collection carries exactly one `tree:shape` and one `ldes:shape` triple, both pointing at the same node
- [ ] **AC-2.2** That node is an `sh:NodeShape` with `sh:targetClass spiegel:Event` and three `sh:property` constraints: `spiegel:eventType` with `sh:minCount 1`, `sh:maxCount 1` and `sh:nodeKind sh:Literal`; `dct:date` with no `sh:minCount` (optional), `sh:maxCount 1` and `sh:nodeKind sh:Literal`; `spiegel:about` with `sh:minCount 1`, `sh:maxCount 1` and `sh:nodeKind sh:IRI` — the counts as `xsd:integer` literals
- [ ] **AC-2.3** When the stream is empty, then it declares neither `tree:shape` nor `ldes:shape` — there are no members to conform to the shape
- [ ] **AC-2.4** The shape appears in all five negotiated RDF formats and on every page of a paged stream

### Story 3: Existing consumers keep working unchanged

**As an** existing consumer of the events endpoint
**I want** the Hydra shape, the LDES/TREE profile, the paging links, the HTML page and the configuration to keep working exactly as before
**So that** my integration does not break

**Acceptance criteria:**

- [ ] **AC-3.1** The RDF answer still contains every pre-existing triple: the `hydra:Collection` with its `hydra:member` triples, the blank `spiegel:Event` members with their type, date and `spiegel:about` link, the `ldes:EventStream` type, the `tree:member` triples, the `tree:view` node and the Hydra view with their page links, and the LDES paths
- [ ] **AC-3.2** The paging links remain correct: page 2 of a paged stream has `tree:previous`/`hydra:previous` to the bare stream URI and no next link
- [ ] **AC-3.3** The HTML page is byte-identical to the answer before this feature, with and without `_page`
- [ ] **AC-3.4** All pre-existing tests in the owned modules stay green, and no new tenant configuration is introduced

## Technical Design

- **`LdesTreePage`** (the writer of the feature-051 profile, in the web adapter's `endpoint` package) gains a namespace constant **`SH_NS = "http://www.w3.org/ns/shacl#"`** and two additions to its static `render(...)` — the signature is unchanged:
  1. `model.add(collection, RDF.type, model.createResource(TREE_NS + "Collection"))`, unconditionally, next to the `ldes:EventStream` type.
  2. Inside the existing `if (hasMembers)` block (the block that emits `ldes:versionOfPath`), a call to the new private `renderShape(model, collection)`, which links the collection to a fresh blank shape node with `tree:shape` and `ldes:shape` and describes it inline: `rdf:type sh:NodeShape`, `sh:targetClass spiegel:Event`, and three property constraints built by the new private `addPropertyShape(model, shape, path, minCount, nodeKind)` — `sh:path`, `sh:minCount` (omitted when `0`, so the property is optional), `sh:maxCount 1` and `sh:nodeKind`. A private `integerLiteral(model, value)` writes the counts as `xsd:integer` literals (`model.createTypedLiteral(lexicalForm, XSD.integer.getURI())`), the datatype SHACL requires; Jena's `createTypedLiteral(int)` would emit `xsd:int` instead.
- **`EventsEndpointHandler.eventsGraph`** registers the `sh` namespace prefix on the page model (`model.setNsPrefix("sh", LdesTreePage.SH_NS)`); its RDF branch is otherwise unchanged, and the HTML branch is not touched. No other class changes: the event model and publication classes of `spiegel-application` (`EventPublisher`, `NoOpEventPublisher`, the event-publication part of `GetResourceService`) are not involved in the read-side stream and stay untouched.
- **No configuration change**: `TenantConfiguration`/`TenantProperties` keep their current components; the endpoint, its path and the `_page` paging of feature 051 are unchanged.
- Example of the added triples (Turtle, page 1 of a stream with members):

  ```turtle
  <https://data.example.org/events>
      a                   hydra:Collection , ldes:EventStream , tree:Collection ;
      tree:shape          _:b0 ;
      ldes:shape          _:b0 .

  _:b0    a               sh:NodeShape ;
          sh:targetClass  spiegel:Event ;
          sh:property     [ sh:path      spiegel:eventType ;
                            sh:minCount  1 ; sh:maxCount 1 ;
                            sh:nodeKind  sh:Literal ] ;
          sh:property     [ sh:path      dct:date ;
                            sh:maxCount  1 ;
                            sh:nodeKind  sh:Literal ] ;
          sh:property     [ sh:path      spiegel:about ;
                            sh:minCount  1 ; sh:maxCount 1 ;
                            sh:nodeKind  sh:IRI ] .
  ```

## Test Strategy

- Four new tests in `EventsEndpointIntegrationTest` (the direct test of the handler and its writer); all pre-existing tests run unchanged:
  - `turtleStreamCarriesTheTreeCollectionTypeAndMemberShape` — the `tree:Collection` type next to the existing types, `tree:shape`/`ldes:shape` on the same node, the `sh:NodeShape` with `sh:targetClass spiegel:Event` and the three property constraints with their counts and node kinds, and the pre-existing member and path triples still in place.
  - `theCollectionMetadataAppearsInEveryNegotiatedRdfFormat` — the type, the shape link and the shape's target class parsed back from all five formats (Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON).
  - `theSecondPageCarriesTheShapeAndKeepsItsPagingLinks` — page 2 carries the type and the shape, with `tree:previous` to the bare stream URI and no next link.
  - `anEmptyStreamDeclaresTheCollectionTypeButNoShape` — the empty stream carries the `tree:Collection` type but no `tree:shape`/`ldes:shape`.
- **HTML byte-identity** is verified by capturing the HTML answers of the example, empty and paged tenants (with and without `_page`, and with a negotiated `nl` language) before and after the change and diffing them byte for byte; the pre-existing HTML tests stay green unchanged.
- Module test run: `mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl spiegel-application,spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest -am` — BUILD SUCCESS; `spiegel-model` 3 tests, `spiegel-application` 28 tests, REST adapter 428 tests (424 pre-existing + 4 new), 0 failures.

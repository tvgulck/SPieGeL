# 0111. The event stream declares its TREE collection metadata and member shape, additively

- **Status:** Accepted (implemented in feature 083, branch `feature/083-ldes-tree-shape`)
- **Date:** 2026-12-23

## Context

ADR 0078 (feature 051) gave the RDF event stream (FR-ES-01) an additive LDES/TREE profile next to its entire feature-038 shape: the stream is an `ldes:EventStream`, its members are linked with `tree:member`, a `tree:view` node reuses the Hydra page links, and the LDES paths point at the predicates under which the configured query's variables land on each member. The ADR named two later phases that need no change to the endpoint or its configuration: replacing the placeholder `spiegel:` event vocabulary, and **adding `tree:shape`**. The spec of feature 051 listed `ldes:shape`/`tree:shape` among its non-goals for the same reason.

Two things about the profile were implied but never stated. First, the stream **is** a TREE collection — `ldes:EventStream` is a subclass of `tree:Collection` — but only the LDES type was written, so a client that looks for `tree:Collection` directly does not find it. Second, the **structure of a member** was fixed by the writer (a blank `spiegel:Event` with exactly one `spiegel:eventType` literal, at most one `dct:date` literal and exactly one `spiegel:about` link) but described nowhere: a harvester could follow the stream yet had no machine-readable statement of what a member looks like. [TREE](https://w3id.org/tree/specification) defines `tree:shape` — domain `tree:Collection`, range `sh:NodeShape` — as the SHACL shape each member of a collection must conform to, and [LDES](https://w3id.org/ldes) defines `ldes:shape` for the same purpose on an event stream. This feature states both, additively; replacing the placeholder vocabulary remains a separate decision for the product owner.

## Decision

- The RDF answer of an `events` endpoint gains the following triples, rendered by `LdesTreePage` (the writer of the feature-051 profile) at the page's collection URI, **next to every existing triple**:
  1. **`rdf:type tree:Collection`**, on every page and unconditionally — like the `ldes:EventStream` type, an empty stream is still a collection. Namespaces: `tree` = `https://w3id.org/tree#`, `sh` = `http://www.w3.org/ns/shacl#` (the `sh` prefix is registered on the page model).
  2. **When the stream has members** — the same condition as `ldes:versionOfPath` of ADR 0078 — **`tree:shape` and `ldes:shape`** from the collection to **one and the same blank `sh:NodeShape`**, described inline in the page graph: `sh:targetClass spiegel:Event`, and three `sh:property` constraints — `spiegel:eventType` (`sh:minCount 1`, `sh:maxCount 1`, `sh:nodeKind sh:Literal`), `dct:date` (optional: no `sh:minCount`, `sh:maxCount 1`, `sh:nodeKind sh:Literal`) and `spiegel:about` (`sh:minCount 1`, `sh:maxCount 1`, `sh:nodeKind sh:IRI`). The counts are `xsd:integer` literals, the datatype SHACL requires for `sh:minCount`/`sh:maxCount`.
- **Both shape properties point at the same node**: TREE defines `tree:shape` on `tree:Collection`, LDES defines `ldes:shape` on `ldes:EventStream`; the stream is both, so both are stated. Every page of a paged stream carries the shape, because every page is a collection.
- **The shape is a blank node**, like the view nodes of ADR 0078: it is described inline in the page graph, so the stream describes itself without a new endpoint. A named shape IRI would need a dereferenceable home, which this feature deliberately does not add.
- **The shape is emitted only when the stream has members**, mirroring the condition rule of ADR 0078 for the LDES paths; an empty stream declares the types but no shape — there are no members to conform to it.
- **Nothing else changes**: the placeholder `spiegel:` event vocabulary is not replaced (ADR 0078's other later phase, a separate decision for the product owner); the event members stay blank nodes (ADR 0023, decision 3); `tree:member` stays on the collection, as ADR 0078 decided; the endpoint, its configuration, the `_page` paging and the HTML page are untouched. No new tenant configuration.

## Consequences

- Standard LDES/TREE tooling can now recognise the stream as a `tree:Collection` directly and validate or interpret its members against an explicit SHACL shape; existing consumers see only additional triples, and the HTML answer is byte-identical.
- The shape makes the current placeholder vocabulary explicit and machine-readable. When the product owner later replaces that vocabulary (ADR 0078), the shape must be updated in the same change — it describes the vocabulary as it is, which is precisely its purpose.
- An empty stream declares no shape: a harvester that reads an empty stream learns the collection types but not the member structure until the stream has members. This is deliberate and consistent with the paths rule of ADR 0078.
- The per-boot cache trade-off of ADR 0065 and the paging of ADR 0078 stand unchanged; this is still not a full LDES server — no ingestion, retention policy or fragmented enumerations beyond simple paging (ADR 0023).

## Product-owner decision (2026-12-23)

The placeholder `spiegel:` event vocabulary is retained. Replacing it with standard LDES/TREE event terms remains a separate design decision; this feature added only additive TREE/LDES metadata.

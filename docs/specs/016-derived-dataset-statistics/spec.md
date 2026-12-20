# Feature 016: Derived dataset statistics — VoID partitions and triple count (FR-HTML-15, FR-META-01)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 016)

---

## Problem Statement

FR-META-01 wants the dataset description at `/.well-known/void` to cover the structure of the data as VoID class and property partitions, and FR-HTML-15 wants the derived structure (which kinds of resources, with which properties and counts) available as RDF so clients and LLM applications can use it as a schema. Deriving it is costly on a large store, so it must be computed once and cached (NFR-OPS-03), and only from data at the caller's access level — here the public level. Until now the description held only the fixed facts from configuration (feature 006).

## Goals

- The dataset description (at `/.well-known/void`, and the RDF answer of the front page `/`, feature 013) additionally carries:
  - **`void:triples`** — the total triple count (`SELECT (COUNT(*) AS ?count) WHERE { ?s ?p ?o }`);
  - **`void:classPartition`** — per class a blank node `[ a void:ClassPartition ; void:class ?class ; void:entities ?count ]`, from `SELECT ?class (COUNT(DISTINCT ?s) AS ?count) WHERE { ?s a ?class } GROUP BY ?class ORDER BY DESC(?count)`, at most 100 partitions;
  - **`void:propertyPartition`** — per property `[ a void:PropertyPartition ; void:property ?property ; void:triples ?count ]`, analogous, at most 100.
- The statistics are queried **once per boot** from the tenant's default data source at the **public access level** (`anonymous`), each query policy-checked (ADR 0011), with the binding's time-out and result ceiling (NFR-OPS-03), and cached in memory; one `DatasetStatistics` instance per tenant is shared by the well-known handler and the front page.
- When the data source is absent or fails, the description is served **without** the derived statistics (HTTP 200, fixed facts only).

## Non-Goals

- Declared structure (SHACL shapes, `qb:DataStructureDefinition`) in the description: the other half of FR-HTML-15, a later feature.
- Per-named-graph statistics: partitions are computed over the default graph view the public endpoint sees.
- Showing the partitions on the HTML front page: FR-HTML-15's HTML rendering is a later feature; this phase publishes them as RDF.
- Background refresh while serving the previous version (full NFR-PERF-02): cached per boot.

## User Stories

### Story 1: Read the structure of a domain as RDF

**As a** data consumer (or an application with a language model)
**I want** the dataset description to state how many triples the domain holds, and per class and per property how many
**So that** I can use it as a schema without exploring the whole store

**Acceptance criteria:**

- [ ] **AC-1.1** Given a working data source When `GET /.well-known/void` with `Accept: text/turtle` Then the description contains `void:triples`, `void:classPartition` (with `void:class` and `void:entities`) and `void:propertyPartition` (with `void:property` and `void:triples`)
- [ ] **AC-1.2** Given the same tenant When `GET /` with an RDF `Accept` Then the same statistics are present
- [ ] **AC-1.3** Given a failing data source When `GET /.well-known/void` Then `200` with the fixed facts, no partitions
- [ ] **AC-1.4** Given a large store When the description is requested repeatedly Then the statistics are queried once per boot (cached)

## Technical Design

- New `DatasetStatistics` (web adapter, `endpoint` package): holds the tenant and its default `DataSourceBinding`; `addTo(model, datasetUri)` computes the stats lazily once (volatile field) and adds the VoID triples; `DatasetStatistics.none()` derives nothing.
- `EndpointRouteRegistrar` creates one `DatasetStatistics` per tenant (`statisticsOf`) and passes it to both `registerDatasetDescription` and `registerPage`.
- `DatasetDescriptionHandler.describe` and the RDF branch of `PageEndpointHandler.serve` call `statistics.addTo(model, datasetUri)` after building the fixed-facts model; the ETag is computed over the enriched model.

## Test Strategy

- `DatasetStatisticsIntegrationTest`: Turtle description contains `void:triples`/class/property partitions with the stub store's values; a second tenant with a failing store gets `200` with `void:Dataset` but no partitions; existing `MetaOpsIntegrationTest` keeps passing (its stub answers ASK — partitions are simply absent or derived from its answers).

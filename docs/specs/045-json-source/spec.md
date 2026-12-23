# Feature 045: A JSON file as a Linked Data source (FR-DS-02, phase 1)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/045-json-source` (feature 045)

---

## Problem Statement

FR-DS-02: next to SPARQL endpoints and the CSV file of feature 043, SPieGeL can publish a **read-only JSON file** as Linked Data through a declarative pointer-to-predicate mapping. Not every domain runs a triple store, and not every small read-only extract is a flat table: a domain that keeps its extract as a JSON document — records nested under a key, values nested inside a record — should be able to publish Linked Data by configuration alone, without a store or a conversion step in between.

## Goals

- A new data source **kind `json`** under `spiegel.data-sources`, with:
  - `url`: the location of the JSON file — a **file path** or a **`classpath:` location**;
  - `json-mapping`: one group with a **`rows-pointer`** (a JSONPointer to the array holding the records, e.g. `/items`), a **`subject-template`** (e.g. `https://example.org/id/{/id}`, `{pointer}` placeholders holding the record's value at that JSONPointer) and a list of **pointer-to-predicate mappings**, each with a `pointer`, a `predicate` and an optional `datatype` **or** `language` (never both).
- A new **`ResourceRepository` implementation** in the adapter-out area (new module `spiegel-adapter-out-json`, mirroring `spiegel-adapter-out-csv`) that reads the JSON and answers resource queries by converting the matching records to triples.
- **Wiring** in `ApplicationConfig`, `ConfigurationValidator` and `DataSourceHealthIndicator`, plus a commented `application.yml` example — exactly where feature 043 wired the CSV kind.
- An **unknown id yields not found**: the repository answers `Optional.empty()`, which the existing web layer turns into the usual 404.
- The file is **read into memory once at boot** — the same deliberate phase-1 choice as the CSV source, documented here and in ADR 0072; a missing or unreadable file, an invalid pointer or a rows pointer that does not point to an array fails the boot.

## Non-Goals

- **IRI-valued pointers**: a value node always becomes a **literal** (plain, typed or language-tagged), never an IRI resource. A later phase can add an `iri` option to a pointer mapping.
- **Container values**: a pointer that holds an object or an array yields no triple; flattening or nesting structures into triples is a later phase.
- **Large files / streaming**: the whole file is held in memory; no paging, indexing on disk or incremental reload. Changing the file requires a restart.
- **JSON behind the other ports**: the SPARQL query port bindings, the search ports and the dataset's SPARQL access point remain SPARQL-only; a `json` source is ignored by them.
- **Per-endpoint data-source routing**: like feature 001 and feature 043, the repository is built from the tenant's **default data source**; routing each endpoint to its own repository is a later phase.
- Writing, JSON validation beyond parsing, and spreading one logical resource over several files.

## User Stories

### Story 1: Publish a JSON extract as Linked Data

**As a** domain owner with a small read-only JSON extract
**I want** to declare it as a data source with a pointer-to-predicate mapping
**So that** SPieGeL publishes its records as dereferenceable Linked Data without a triple store

**Acceptance criteria:**

- [ ] **AC-1.1** A data source with `kind: json` is accepted by the configuration validator; any other unknown kind is still refused
- [ ] **AC-1.2** A `json` data source requires a `json-mapping` with a non-blank `rows-pointer`, a non-blank `subject-template` and at least one pointer mapping; each pointer mapping requires a `pointer` and a `predicate`; `datatype` and `language` are mutually exclusive — violations fail the boot with a named violation
- [ ] **AC-1.3** The `rows-pointer` selects the array holding the records; a pointer that is invalid JSONPointer syntax, that does not exist, or that does not point to an array fails the boot
- [ ] **AC-1.4** The `subject-template`'s `{pointer}` placeholders are replaced by the record's value at that JSONPointer; a placeholder with invalid pointer syntax or holding an object or array fails the boot
- [ ] **AC-1.5** Every present, non-empty value node of a mapped pointer becomes a literal triple with the configured predicate — plain, typed with `datatype`, or language-tagged with `language`; a missing, `null`, empty-text or container value produces no triple
- [ ] **AC-1.6** Several records that render the same subject IRI merge their triples into one description
- [ ] **AC-1.7** When `GET /doc/…` (or `/id/…`) requests a resource whose IRI a record renders Then the description contains the mapped triples; when no record renders the requested IRI Then the answer is the existing 404 problem
- [ ] **AC-1.8** The health indicator reports a `json` source `UP` when its file is readable and its rows pointer resolves, and `DOWN` otherwise, named in the details like every other source

## Technical Design

- **`DataSourceProperties`** (bootstrap config) gains one component **`jsonMapping`** appended at the **END** of the record (after `mapping`, per the insertion-position rule), of the new nested type **`JsonMapping(String rowsPointer, String subjectTemplate, List<PointerMapping> mappings)`**; **`PointerMapping(String pointer, String predicate, String datatype, String language)`** is nested beside it. The existing csv **`mapping`** component is left unchanged: a separate `jsonMapping` component (YAML key `json-mapping`) is the smallest change that lets both kinds coexist — a per-kind polymorphic `mapping` would need a custom Spring Boot deserializer (ADR 0072). All canonical `new DataSourceProperties(…)` call sites are swept with the appended argument.
- **New module `spiegel-adapter-out-json`** (registered in `spiegel-adapter-out/pom.xml`, depended on by `spiegel-bootstrap`), mirroring the CSV module:
  - **`JsonTable`** — loads the file with **Jackson 3** (`tools.jackson.databind`, already on the classpath through the Spring Boot BOM) into memory and selects the records array with the rows pointer. `classpath:` URLs resolve against the class loader, `file:` URLs and plain paths against the file system, any other scheme is refused. A missing or unreadable file, an invalid pointer or a pointer that does not point to an array throws `SourceException`, so it fails the boot.
  - **`JsonPointerMapping`** — the adapter's own configuration record (ADR 0028, decision 4): the adapter never depends on the bootstrap's configuration records.
  - **`JsonResourceRepository implements ResourceRepository`** — at construction, validates every pointer's syntax, renders every record's subject IRI from the template and indexes the records by it; `findByResource` builds the resource IRI exactly like the SPARQL endpoint adapter (`namespace + pad + "/" + localid`), looks the records up, and converts each present, non-empty mapped value node to a literal triple (language tag wins over datatype; a plain value becomes an `xsd:string` literal; a JSON number contributes its lexical form). No matching records, or no triples, answers `Optional.empty()`.
- **`ApplicationConfig`** — the `resourceRepository` bean picks `JsonResourceRepository` when the tenant's default data source has kind `json`, mapping the YAML `json-mapping` to the adapter's `JsonPointerMapping`; the csv and SPARQL branches are unchanged. `application.yml` carries a commented `json-store` example next to the `csv-store` one.
- **`ConfigurationValidator`** — accepts kinds `sparql`, `csv` and `json`; `validateJsonMapping` checks the rules of AC-1.2.
- **`DataSourceHealthIndicator`** — for kind `json`, probes the source by loading its table with the configured rows pointer (the same read the repository does at boot).
- **Dependency** — no JSON parser was declared in any pom, but Spring Boot 4 already brings **Jackson 3** (`tools.jackson.core:jackson-databind`) in through its BOM, the same Jackson the web adapter uses; the module declares it without a version, so the enforcer's dependency-convergence rule holds.

## Test Strategy

- `JsonResourceRepositoryTest` (new module) against a classpath `countries.json` of **4 records** under `/items`: a known id yields the mapped triples — plain `/code`, `rdfs:label` with language `nl`, `/population` typed `xsd:integer` from a JSON number, and the **nested** value at `/capital/name` — with the **empty** `note` producing no triple; a record with an **absent** `note` key yields no note triple; a record with all values present yields five triples; an unknown id yields `Optional.empty()`; a `@TempDir` file path loads and merges two records that render the same subject; a rows pointer that does not exist, that does not hold an array, or that is invalid JSONPointer syntax, an invalid mapping pointer, and a missing file all fail fast with `SourceException`.
- `ConfigurationValidatorTest`: a valid json mapping is accepted; a missing `json-mapping`, a missing rows pointer, a missing subject template, an empty pointer-mapping list, a pointer without predicate, and both datatype and language are refused.
- `DataSourceHealthIndicatorTest`: a readable json file with a resolving rows pointer is `UP`, a missing file and a non-resolving rows pointer are `DOWN`.

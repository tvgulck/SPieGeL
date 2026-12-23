# Feature 043: A CSV file as a Linked Data source (FR-DS-02, phase 1)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/043-csv-source` (feature 043)

---

## Problem Statement

FR-DS-02: next to SPARQL endpoints, SPieGeL can publish a **read-only CSV file** as Linked Data through a declarative column-to-predicate mapping. Until now the only supported data source kind was `sparql` (feature 001) and the configuration validator refused anything else. Not every domain runs a triple store: a small, read-only extract is often kept as a CSV file, and such a domain should be able to publish Linked Data by configuration alone, without a store in between.

## Goals

- A new data source **kind `csv`** under `spiegel.data-sources`, with:
  - `url`: the location of the CSV file — a **file path** or a **`classpath:` location**;
  - `mapping`: one group with a **`subject-template`** (e.g. `https://example.org/id/{col1}`, `{column}` placeholders holding the row's cell values) and a list of **column-to-predicate mappings**, each with a `column`, a `predicate` and an optional `datatype` **or** `language` (never both).
- A new **`ResourceRepository` implementation** in the adapter-out area (new module `spiegel-adapter-out-csv`) that reads the CSV and answers resource queries by converting the matching rows to triples.
- **Wiring** in `ApplicationConfig` plus a commented `application.yml` example.
- An **unknown id yields not found**: the repository answers `Optional.empty()`, which the existing web layer turns into the usual 404.
- The file is **read into memory once at boot** — a deliberate phase-1 choice for small read-only extracts, documented here and in ADR 0070; a missing or unreadable file fails the boot.

## Non-Goals

- **IRI-valued columns**: a cell value always becomes a **literal** (plain, typed or language-tagged), never an IRI resource. A later phase can add an `iri` option to a column mapping.
- **Large files / streaming**: the whole file is held in memory; no paging, indexing on disk or incremental reload. Changing the file requires a restart.
- **CSV behind the other ports**: the SPARQL query port bindings, the search ports and the dataset's SPARQL access point remain SPARQL-only; a `csv` source is ignored by them.
- **Per-endpoint data-source routing**: like feature 001, the repository is built from the tenant's **default data source**; routing each endpoint to its own repository is a later phase.
- Writing, CSV validation beyond parsing, and spreading one logical resource over several files.

## User Stories

### Story 1: Publish a CSV extract as Linked Data

**As a** domain owner with a small read-only CSV extract
**I want** to declare it as a data source with a column-to-predicate mapping
**So that** SPieGeL publishes its rows as dereferenceable Linked Data without a triple store

**Acceptance criteria:**

- [ ] **AC-1.1** A data source with `kind: csv` is accepted by the configuration validator; any other unknown kind is still refused
- [ ] **AC-1.2** A `csv` data source requires a `mapping` with a non-blank `subject-template` and at least one column mapping; each column mapping requires a `column` and a `predicate`; `datatype` and `language` are mutually exclusive — violations fail the boot with a named violation
- [ ] **AC-1.3** The `subject-template`'s `{column}` placeholders are replaced by the row's cell values; a placeholder that names a column the file does not have fails the boot
- [ ] **AC-1.4** Every non-empty cell of a mapped column becomes a literal triple with the configured predicate — plain, typed with `datatype`, or language-tagged with `language`; an empty cell produces no triple
- [ ] **AC-1.5** Several rows that render the same subject IRI merge their triples into one description
- [ ] **AC-1.6** When `GET /doc/…` (or `/id/…`) requests a resource whose IRI a row renders Then the description contains the mapped triples; when no row renders the requested IRI Then the answer is the existing 404 problem
- [ ] **AC-1.7** The health indicator reports a `csv` source `UP` when its file is readable and `DOWN` otherwise, named in the details like every other source

## Technical Design

- **`DataSourceProperties`** (bootstrap config) gains one component **`mapping`** appended at the **END** of the record (insertion-position rule), of the new nested type **`CsvMapping(String subjectTemplate, List<ColumnMapping> columns)`**; **`ColumnMapping(String column, String predicate, String datatype, String language)`** is nested beside it. All canonical `new DataSourceProperties(…)` call sites are swept with the appended argument.
- **New module `spiegel-adapter-out-csv`** (registered in `spiegel-adapter-out/pom.xml`, depended on by `spiegel-bootstrap`):
  - **`CsvTable`** — loads the file with **commons-csv** into memory: the header names plus one value map per row. `classpath:` URLs resolve against the class loader, `file:` URLs and plain paths against the file system, any other scheme is refused. A missing or unreadable file throws `SourceException`, so it fails the boot.
  - **`CsvColumnMapping`** — the adapter's own configuration record (ADR 0028, decision 4): the adapter never depends on the bootstrap's configuration records.
  - **`CsvResourceRepository implements ResourceRepository`** — at construction, renders every row's subject IRI from the template and indexes the rows by it; `findByResource` builds the resource IRI exactly like the SPARQL endpoint adapter (`namespace + pad + "/" + localid`), looks the rows up, and converts each non-empty mapped cell to a literal triple (language tag wins over datatype; a plain value becomes an `xsd:string` literal). No matching rows, or no triples, answers `Optional.empty()`.
- **`ApplicationConfig`** — the `resourceRepository` bean picks `CsvResourceRepository` when the tenant's default data source has kind `csv`, mapping the YAML `mapping` to the adapter's `CsvColumnMapping`; otherwise the SPARQL repository is built as before. `application.yml` carries a commented `csv-store` example.
- **`ConfigurationValidator`** — accepts kinds `sparql` and `csv`; `validateCsvMapping` checks the rules of AC-1.2.
- **`DataSourceHealthIndicator`** — for kind `csv`, probes the source by loading its table (the same read the repository does at boot).
- **Dependency** — no CSV parser was declared in any pom; Apache Jena 6.2 already brings `commons-csv:1.14.1` in transitively (via `jena-base`), so the module declares **commons-csv 1.14.1** explicitly, with `commons-io` excluded (the parent pom excludes it from `jena-arq` the same way) and pinned to the project's **commons-io 2.22.0**, keeping the enforcer's dependency-convergence rule green.

## Test Strategy

- `CsvResourceRepositoryTest` (new module) against a classpath `countries.csv` of **4 rows**: a known id yields the mapped triples — plain `code`, `rdfs:label` with language `nl`, `population` typed `xsd:integer` — with the empty `note` cell producing no triple; a row with all cells filled yields four triples; an unknown id yields `Optional.empty()`; a `@TempDir` file path loads and merges two rows that render the same subject; a template with an unknown column and a missing file both fail fast with `SourceException`.
- `ConfigurationValidatorTest`: a valid csv mapping is accepted; a missing mapping, an empty column list, a column without predicate, and both datatype and language are refused.
- `DataSourceHealthIndicatorTest`: a readable csv file is `UP`, a missing one is `DOWN`.

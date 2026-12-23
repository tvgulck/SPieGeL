# Feature 057: An XML file as a Linked Data source (FR-DS-02, phase 1)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/057-xml-source` (feature 057)

---

## Problem Statement

FR-DS-02: next to SPARQL endpoints and the file sources of features 043 (CSV) and 045 (JSON), SPieGeL can publish a **read-only XML file** as Linked Data through a declarative XPath-to-predicate mapping — the remaining file type of the FR-DS-02 family. Not every domain runs a triple store, and not every small read-only extract is a flat table or a JSON document: a domain that keeps its extract as an XML document — records nested under a root element, values nested inside a record or carried in attributes — should be able to publish Linked Data by configuration alone, without a store or a conversion step in between. XML arrives with its own hazard, though: a parser that resolves DTDs and external entities can be tricked into reading local files or internal resources (XXE), so the parser must be hardened from the start.

## Goals

- A new data source **kind `xml`** under `spiegel.data-sources`, with:
  - `url`: the location of the XML file — a **file path** or a **`classpath:` location**;
  - `xml-mapping`: one group with a **`rows-xpath`** (an XPath selecting the record elements, e.g. `/countries/country`), a **`subject-template`** (e.g. `https://example.org/id/{code}`, `{xpath}` placeholders holding the record's value at that XPath, evaluated relative to the record element) and a list of **XPath-to-predicate mappings**, each with an `xpath`, a `predicate` and an optional `datatype` **or** `language` (never both).
- A new **`ResourceRepository` implementation** in the adapter-out area (new module `spiegel-adapter-out-xml`, mirroring `spiegel-adapter-out-json`) that reads the XML and answers resource queries by converting the matching records to triples.
- **Only JDK-builtin XML APIs** (`javax.xml.parsers.DocumentBuilder` + `javax.xml.xpath`), **hardened with secure processing**: DTDs disallowed, external general and parameter entities disabled, external DTD loading disabled, XInclude off — no new parser dependency, and no XXE.
- **Wiring** in `ApplicationConfig`, `ConfigurationValidator` and `DataSourceHealthIndicator`, plus a commented `application.yml` example — exactly where feature 045 wired the JSON kind.
- An **unknown id yields not found**: the repository answers `Optional.empty()`, which the existing web layer turns into the usual 404.
- The file is **read into memory once at boot** — the same deliberate phase-1 choice as the CSV and JSON sources, documented here and in ADR 0085; a missing or unreadable file, an invalid XPath or a rows XPath that selects no record elements fails the boot.
- **`reload-seconds` keeps working for xml too**, like the csv and json sources (feature 050): the file-reading code makes it cheap, so the XML repository supports the same opt-in reload-on-modification.

## Non-Goals

- **IRI-valued XPath mappings**: a value always becomes a **literal** (plain, typed or language-tagged), never an IRI resource. An `iri` option like feature 050 added for the csv/json mappings is a later phase.
- **`xml:lang` taken from the document**: the language tag of a literal comes from the mapping's `language` option, not from an `xml:lang` attribute on the value element; reading the document's own language tags is a later phase.
- **Large files / streaming**: the whole file is held in memory; no paging, indexing on disk or incremental reload beyond the `reload-seconds` re-read. A later phase can swap in a streaming or indexed reader without changing the port.
- **XML behind the other ports**: the SPARQL query port bindings, the search ports and the dataset's SPARQL access point remain SPARQL-only; an `xml` source is ignored by them.
- **Per-endpoint data-source routing**: like features 001, 043 and 045, the repository is built from the tenant's **default data source**; routing each endpoint to its own repository is a later phase.
- Writing, XML validation beyond well-formedness parsing (no XSD validation), namespace-aware XPath mappings, and spreading one logical resource over several files.

## User Stories

### Story 1: Publish an XML extract as Linked Data

**As a** domain owner with a small read-only XML extract
**I want** to declare it as a data source with an XPath-to-predicate mapping
**So that** SPieGeL publishes its records as dereferenceable Linked Data without a triple store

**Acceptance criteria:**

- [ ] **AC-1.1** A data source with `kind: xml` is accepted by the configuration validator; any other unknown kind is still refused, and the supported-kinds message names `xml`
- [ ] **AC-1.2** An `xml` data source requires an `xml-mapping` with a non-blank `rows-xpath`, a non-blank `subject-template` and at least one XPath mapping; each XPath mapping requires an `xpath` and a `predicate`; `datatype` and `language` are mutually exclusive — violations fail the boot with a named violation
- [ ] **AC-1.3** The `rows-xpath` selects the record elements; an XPath that is invalid syntax, or that is valid but selects no record element, fails the boot
- [ ] **AC-1.4** The `subject-template`'s `{xpath}` placeholders are replaced by the record's value at that XPath (evaluated relative to the record element); a placeholder with invalid XPath syntax fails the boot
- [ ] **AC-1.5** Every present, non-empty value of a mapped XPath becomes a literal triple with the configured predicate — plain, typed with `datatype`, or language-tagged with `language`; an XPath that matches nothing, or matches an empty value, produces no triple; a nested path (`capital/name`) and an attribute (`@code`) both work
- [ ] **AC-1.6** Several records that render the same subject IRI merge their triples into one description
- [ ] **AC-1.7** When `GET /doc/…` (or `/id/…`) requests a resource whose IRI a record renders Then the description contains the mapped triples; when no record renders the requested IRI Then the answer is the existing 404 problem
- [ ] **AC-1.8** The health indicator reports an `xml` source `UP` when its file is readable and its rows XPath selects record elements, and `DOWN` otherwise, named in the details like every other source
- [ ] **AC-1.9** The XML file is parsed with secure processing: a file carrying a `DOCTYPE` (and therefore any external entity) is refused and fails the boot

### Story 2: Edit the XML file without a restart

**As an** operator of a domain whose XML extract changes occasionally
**I want** to set `reload-seconds` on the xml source
**So that** edits appear without a restart, like the csv and json sources

**Acceptance criteria:**

- [ ] **AC-2.1** With `reload-seconds` set, a query re-reads and re-indexes the file when its modification time changed (at most one stat per `reload-seconds`; `0` stats on every query); with `reload-seconds` absent the file is read once at boot, exactly as before
- [ ] **AC-2.2** A `reload-seconds` on a `classpath:` location or a negative value fails the boot

## Technical Design

- **`DataSourceProperties`** (bootstrap config) gains one component **`xmlMapping`** appended at the **END** of the record (after `trinoMapping`, so 11 components), of the new nested type **`XmlMapping(String rowsXpath, String subjectTemplate, List<XPathMapping> mappings)`**; **`XPathMapping(String xpath, String predicate, String datatype, String language)`** is nested beside it — literal-only, phase 1. The component is named `rowsXpath` (not `rowsXPath`) so Spring Boot's relaxed binding maps the YAML key `rows-xpath` cleanly. All canonical `new DataSourceProperties(…)` call sites are swept with the appended argument.
- **New module `spiegel-adapter-out-xml`** (registered in `spiegel-adapter-out/pom.xml`, depended on by `spiegel-bootstrap`), mirroring the JSON module:
  - **`XmlTable`** — loads the file with the **JDK-builtin `DocumentBuilder`** into memory and selects the record elements with the rows XPath (`XPathConstants.NODESET`). `classpath:` URLs resolve against the class loader, `file:` URLs and plain paths against the file system, any other scheme is refused. The parser is hardened: `FEATURE_SECURE_PROCESSING` on, `disallow-doctype-decl` on, external general/parameter entities off, external DTD loading off, XInclude off, entity expansion off. A missing or unreadable file, an unparseable document, a `DOCTYPE`, an invalid rows XPath or a rows XPath that selects no record element throws `SourceException`, so it fails the boot. A valid XPath that selects nothing fails fast too: like a JSON rows pointer that does not point to an array, a typo must stop the boot instead of silently serving not-found for every id.
  - **`XmlXPathMapping`** — the adapter's own configuration record (ADR 0028, decision 4): the adapter never depends on the bootstrap's configuration records.
  - **`XmlResourceRepository implements ResourceRepository`** — at construction, compiles every mapping XPath and every subject-template placeholder (a syntax error fails the boot), validates the predicate and datatype IRIs, renders every record's subject IRI from the template and indexes the records by it; `findByResource` builds the resource IRI exactly like the SPARQL endpoint adapter (`namespace + pad + "/" + localid`), looks the records up, and converts each present, non-empty mapped value to a literal triple (language tag wins over datatype). A value is the XPath **string-value** of the first matching node, evaluated relative to the record element: the text of a leaf element, the value of an attribute, the text of a nested path; an XPath that matches nothing yields the empty string and no triple. No matching records, or no triples, answers `Optional.empty()`. The opt-in **`reloadSeconds`** re-reads and re-indexes the file when its modification time changed — the same mechanism as the JSON source (feature 050); a `classpath:` location with reload configured, or a negative value, fails fast.
- **`ApplicationConfig`** — the `resourceRepository` bean picks `XmlResourceRepository` when the tenant's default data source has kind `xml`, mapping the YAML `xml-mapping` to the adapter's `XmlXPathMapping`; the csv, json, postgresql, trino and SPARQL branches are unchanged. `application.yml` carries a commented `xml-store` example next to the `trino-store` one.
- **`ConfigurationValidator`** — accepts kinds `sparql`, `csv`, `json`, `postgresql`, `trino` and `xml` (the supported-kinds message names all six); `validateXmlMapping` checks the rules of AC-1.2.
- **`DataSourceHealthIndicator`** — for kind `xml`, probes the source by loading its table with the configured rows XPath (the same read the repository does at boot).
- **Dependency** — **none**: the module uses only JDK-builtin XML APIs (`javax.xml.parsers`, `javax.xml.xpath`, `org.w3c.dom`), so the enforcer's dependency-convergence rule is untouched and no parser supply-chain question arises.

## Test Strategy

- `XmlResourceRepositoryTest` (new module) against a classpath `countries.xml` of **4 records** under `/countries/country`: a known id yields the mapped triples — plain `code`, `rdfs:label` with language `nl`, `population` typed `xsd:integer`, and the **nested** value at `capital/name` — with the **empty** `note` producing no triple; a record with an **absent** `note` element yields no note triple; a record with all values present yields five triples; an unknown id yields `Optional.empty()`; a `@TempDir` file path loads and merges two records that render the same subject; an **attribute** XPath (`@code`, also in the subject template) yields triples; a rows XPath that selects nothing, that is invalid XPath syntax, an invalid mapping XPath, an invalid subject-template placeholder, a missing subject template, a missing file, a file with a `DOCTYPE` (XXE attempt), an invalid predicate IRI, a negative `reload-seconds` and reload on a `classpath:` location all fail fast with `SourceException`; reload picks up a modified file on the next query, and disabled reload keeps serving the original content.
- `ConfigurationValidatorTest`: a valid xml mapping is accepted; a missing `xml-mapping`, a missing rows XPath, a missing subject template, an empty XPath-mapping list, an XPath without predicate, and both datatype and language are refused; an unsupported kind still names `xml` among the supported kinds.
- `DataSourceHealthIndicatorTest`: a readable xml file with a selecting rows XPath is `UP`, a missing file and a non-selecting rows XPath are `DOWN`.
- `ApplicationConfigXmlTest`: the `resourceRepository` bean builds an `XmlResourceRepository` from the YAML mapping when the tenant's default data source has kind `xml`, and it answers a resource query against a `@TempDir` file.

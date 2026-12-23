# Feature 080: XML source phase 2 — IRI-valued mappings, xml:lang and large files (FR-DS-02, phase 2)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/080-xml-source-phase2` (feature 080)

---

## Problem Statement

FR-DS-02 phase 2 for the XML source of feature 057 (ADR 0085). Phase 1 deliberately kept the
mapping **literal-only** and read the **whole file into memory once at boot**, naming IRI-valued
XPath mappings, `xml:lang` from the document and streaming reads as explicit later phases. Two
limits of that choice now bite, exactly as they did for the CSV and JSON sources before features
050 and 065/066 solved them: an XPath that holds a **reference to another resource** is published
as dead literal text instead of a Linked Data link; a document that carries its own **`xml:lang`**
attributes has its language tags ignored, so every literal needs a per-mapping `language` option;
and a **large XML dump** cannot be published at all without holding the whole document — and the
subject index built over it — in memory.

## Goals

- An **`iri` option** on every XPath mapping (mirroring feature 050 for the csv/json mappings): when
  `true`, a non-blank value becomes a triple whose **object is an IRI resource** — the value treated
  as an absolute IRI as-is; a blank value yields no triple; `datatype` and `language` are ignored.
- **The document's `xml:lang` as the language fallback**: when a mapping declares no `language`,
  the nearest `xml:lang` of the value node or its ancestors tags the literal; the mapping's
  `language` wins over the document, a mapping `datatype` wins over the document's `xml:lang`, an
  empty `xml:lang=""` undeclares the language, and no `xml:lang` anywhere keeps the plain literal
  of phase 1.
- **Threshold-based streaming for large files** (mirroring the CSV source of feature 065, ADR
  0093): a module-local documented default of **50_000 record elements** (`XmlTable.
  DEFAULT_MAX_IN_MEMORY_ROWS`); a file above the threshold is never held in memory — the boot pass
  still streams and validates it once, and every query streams the file, converting only the
  records that render the requested subject IRI through the same triple conversion as the indexed
  path.
- **Wiring appendix-only**: the new options travel through the bootstrap's `XmlMapping` and
  `XPathMapping` records, appended at the END with **keeping overloads** so existing call sites
  compile unchanged; a validator rule for a negative threshold; a commented `application.yml`
  example.
- **Every existing configuration behaves exactly as before**, and the whole pre-existing suite
  stays green unchanged.

## Non-Goals

- **Namespace-aware mappings and XSD validation**: both remain explicit later phases, as ADR 0085
  named them; the streaming reader matches element names as written, mirroring the
  non-namespace-aware phase-1 parser.
- **Streaming for every XPath**: streaming requires a **simple absolute rows XPath** of element
  names (e.g. `/countries/country`) and mapping XPaths that **stay inside the record element**; a
  complex rows XPath keeps the phase-1 in-memory read at any size, and a streamed source refuses a
  mapping XPath that reaches outside the record at boot. Extending the streamable subset is a later
  phase.
- **An on-disk subject index** (byte offsets per rendered subject, as ADR 0094 built for JSON): a
  streamed query re-parses the whole file — O(file size) per query is the accepted trade-off.
- **A per-source threshold on the shared `DataSourceProperties` record**: the threshold lives on
  the XML mapping (`xml-mapping.max-in-memory-rows`); the shared record itself is frozen by the
  shared-file discipline.
- Writing, per-endpoint data-source routing changes, and any change to the other data source kinds.

## User Stories

### Story 1: Link to another resource from an XML extract

**As a** domain owner whose XML extract holds references to other resources
**I want** to declare an XPath mapping with `iri: true`
**So that** SPieGeL publishes a real Linked Data link instead of dead literal text

**Acceptance criteria:**

- [ ] **AC-1.1** A mapping with `iri: true` turns a non-blank value into a triple whose object is
  an IRI resource — the value as-is, no resolution, no validation beyond blank-skipping
- [ ] **AC-1.2** A blank value, or an XPath that matches nothing, yields no triple on an `iri`
  mapping
- [ ] **AC-1.3** `datatype` and `language` are ignored on an `iri` mapping; without `iri` (or with
  `iri: false`) the phase-1 literal behaviour is unchanged

### Story 2: Publish the document's own language tags

**As a** domain owner whose XML document carries `xml:lang` attributes
**I want** the literals to take the document's language when the mapping declares none
**So that** I do not need a per-mapping `language` option for every value

**Acceptance criteria:**

- [ ] **AC-2.1** When a mapping declares no `language` and no `datatype`, the nearest `xml:lang` of
  the value node or its ancestors tags the literal; for an attribute value, the element carrying
  the attribute is the starting point
- [ ] **AC-2.2** The mapping's `language` option wins over the document's `xml:lang`
- [ ] **AC-2.3** A mapping `datatype` wins over the document's `xml:lang` (a typed literal cannot
  carry a language tag)
- [ ] **AC-2.4** An explicitly empty `xml:lang=""` undeclares the language; no `xml:lang` anywhere
  keeps the plain phase-1 literal

### Story 3: Publish a large XML dump without holding it in memory

**As an** operator of a domain with an XML dump of hundreds of thousands of records
**I want** SPieGeL to stream files above a record threshold instead of loading them into memory
**So that** large dumps no longer have to fit in memory

**Acceptance criteria:**

- [ ] **AC-3.1** A file with at most the threshold of record elements (default 50_000) keeps the
  phase-1 behaviour exactly: loaded into memory once and indexed by rendered subject IRI
- [ ] **AC-3.2** A file with more records is never retained: the boot pass streams and validates it
  once (a missing, unreadable, unparseable or `DOCTYPE`-carrying file still fails fast), and every
  query streams the file, answering exactly what an in-memory index would — same literals, same
  IRI-valued mappings, same `xml:lang` tags, same merging of records that render one subject, same
  not-found for an unknown id
- [ ] **AC-3.3** The threshold is configurable per source as `xml-mapping.max-in-memory-rows`;
  `0` always streams; a negative value fails the boot (validator and mapping)
- [ ] **AC-3.4** Streaming requires a simple absolute rows XPath; a mapping XPath or
  subject-template placeholder that reaches outside the record element fails the boot in streaming
  mode instead of silently matching nothing; a non-simple rows XPath keeps the in-memory read
- [ ] **AC-3.5** The `xml:lang` in scope on an ancestor of a record applies in streaming mode
  exactly as in the in-memory read
- [ ] **AC-3.6** Reload keeps its meaning, scoped to the in-memory index: a streamed source
  re-reads the file on every query; a reload re-evaluates the threshold and flips a growing file
  from indexed to streaming

## Technical Design

- **`XmlXPathMapping`** (adapter) and **`DataSourceProperties.XPathMapping`** (bootstrap) gain
  **`boolean iri`** appended at the END, each with a **keeping overload** of the previous arity;
  **`DataSourceProperties.XmlMapping`** gains **`Integer maxInMemoryRows`** appended at the END,
  with a keeping overload. `ApplicationConfig.xmlRepository` maps both through to a new
  **`XmlResourceRepository(URI, String, String, List<XmlXPathMapping>, Integer, int)`** overload;
  the existing constructors delegate with the documented default, so every existing call site
  compiles and behaves unchanged.
- **`XmlTable`** keeps `load(URI, String)` and gains `load(URI, String, int maxInMemoryRows)`: for
  a **simple absolute rows XPath** (slash-separated element names only) a **StAX pass** counts the
  record elements and validates the whole file, retaining nothing; above the threshold the table is
  **not materialised** (`rows()` throws `IllegalStateException`, the converged ADR 0103 contract);
  at or below it the file is parsed into memory exactly as phase 1 did. A non-simple rows XPath
  keeps the in-memory read at any size. New **`XmlTable.streamRows(URI, String, Consumer<Element>)`**
  streams the records in document order, each as a small in-memory element built from the streaming
  events, carrying an ancestor's in-scope `xml:lang` onto the record element. The streaming reader
  is hardened like the DOM parser: DTDs unsupported, external entities off, a `DOCTYPE` refused
  outright — no XXE, no new dependency (JDK-builtin `javax.xml.stream` only).
- **`XmlResourceRepository`** converts each present, non-empty mapped value through one shared
  `addTriples` in both read modes: an `iri` mapping yields an IRI object (blank skipped); a literal
  takes the mapping's `language`, else its `datatype`, else the document's `xml:lang` (nearest
  ancestor-or-self of the first matched node; empty undeclares; attribute values start from their
  owner element), else a plain literal. A **`null` index marks streaming mode**; `findByResource`
  then streams the file through `XmlTable.streamRows`, converting only the records that render the
  requested subject IRI. Streaming mode **fails fast at boot** on a mapping XPath or placeholder
  that can reach outside the record (absolute path, parent step, leaving axis) — a conservative
  check applied only in streaming mode. A public **`isStreaming()`** exposes the mode. Reload
  (ADR 0077) serves the in-memory index only and re-evaluates the threshold on reload.
- **`ConfigurationValidator.validateXmlMapping`** refuses a negative `max-in-memory-rows`; the
  `iri` flag needs no rule. **`application.yml`** carries a commented example of `iri: true` and
  `max-in-memory-rows` next to the existing xml example. The **health probe** needs no change:
  `XmlTable.load` is threshold-aware itself.

## Test Strategy

- **`XmlResourceRepositoryPhase2Test`** (new, adapter module): an `iri` mapping yields an IRI
  object (and not a literal); a blank value on an `iri` mapping yields no triple; `datatype` and
  `language` are ignored on an `iri` mapping; the document's `xml:lang` tags a literal when the
  mapping declares no language; the nearest `xml:lang` wins; the mapping's `language` wins over the
  document; the mapping's `datatype` wins over the document; an empty `xml:lang` undeclares; an
  attribute value reads the `xml:lang` of its element; a generated file above an explicit threshold
  is streamed (`isStreaming()`) and answers; a streamed source answers **exactly** what an
  in-memory index would (same triple set, both modes, including merged records, IRI objects and
  `xml:lang`); the in-scope `xml:lang` of an ancestor applies in streaming mode; a streamed source
  fails the query loudly when the file becomes unparseable; a negative threshold, an absolute
  mapping XPath and a parent step in the subject template fail fast in streaming mode (while the
  same absolute mapping keeps working on a small file); a non-simple rows XPath keeps the
  in-memory read at any size; a reload flips a growing file to streaming.
- **`XmlTableTest`** (new, adapter module): a small classpath file is materialised with the default
  threshold; a generated file of 50_001 records is not materialised with the default (pinning
  `DEFAULT_MAX_IN_MEMORY_ROWS` = 50_000) and `rows()` refuses; at/above an explicit threshold;
  `0` always streams; a negative threshold fails fast; a non-simple rows XPath keeps the in-memory
  read; a rows XPath that selects nothing, an unparseable file and a `DOCTYPE` fail the streaming
  pass; `streamRows` hands every record in document order with nested content and attributes,
  refuses a non-simple rows XPath and a `DOCTYPE`, and carries the in-scope `xml:lang` onto each
  record (a record's own wins).
- **`ConfigurationValidatorTest`**: a negative `max-in-memory-rows` is refused; a mapping with an
  `iri` mapping and a threshold is accepted.
- **`ApplicationConfigXmlTest`**: an `iri` mapping is wired through (the query yields an IRI
  object); `max-in-memory-rows` is wired through (a threshold of `0` yields a streaming repository
  that still answers).
- **All pre-existing tests in the owned modules stay green unchanged** — among them the 18 phase-1
  `XmlResourceRepositoryTest` tests, which pin the unchanged small-file behaviour.

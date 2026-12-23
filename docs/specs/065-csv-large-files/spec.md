# Feature 065: A streaming reader for large CSV files (FR-DS-02, phase 3)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/065-csv-large-files` (feature 065)

---

## Problem Statement

FR-DS-02 phase 3: the CSV source of feature 043 (ADR 0070) deliberately reads the **whole file into
memory once, at boot** — a phase-1 trade-off that its own ADR flagged as wrong for large dumps,
with a streaming or indexed reader named as the later phase that would not change the port. That
limit now bites in practice: a domain that wants to publish an extract of hundreds of thousands of
rows must fit the whole file — and the subject index built over it — in memory at boot, and the
health probe of the bootstrap re-reads it the same way. Feature 050 (ADR 0077) added reload over
the same in-memory index, so the new reading strategy must keep the reload semantics meaningful
and every existing configuration byte-for-byte identical.

## Goals

- A **threshold-based hybrid reader** in `spiegel-adapter-out-csv`: a file with at most
  **`DEFAULT_MAX_IN_MEMORY_ROWS` = 50_000** data rows keeps the phase-1 in-memory index exactly; a
  larger file is **never retained** and is **streamed per query**, so a large CSV no longer has to
  fit in memory at boot or per query.
- **Identical answers in both modes**: a streamed source converts the matching rows through the
  same triple conversion as the indexed path — same literals, same IRI-valued columns, same
  merging of rows that render one subject, same 404 for an unknown id.
- **Fail-fast and loud error handling preserved**: a missing, unreadable or unparseable file still
  fails the boot as a `SourceException` in both modes (the boot pass parses the whole file once),
  and in streaming mode a file that disappears or becomes unparseable after boot fails the query
  loudly.
- **The port, the declarative mapping and every wiring signature unchanged**; the threshold is
  **module-local with a documented default**, so no bootstrap or configuration record changes.
- **All pre-existing module tests stay green**, unchanged.

## Non-Goals

- **A per-source threshold in YAML**: the bootstrap wiring and `DataSourceProperties` are frozen
  shared files; the threshold is a module-local constant plus a constructor overload this phase,
  and a per-source setting is a central-integration later phase.
- **An on-disk or byte-offset subject index** for query latency on very large files: a streamed
  query re-parses the whole file (O(file size) per query); an indexed-on-disk reader is a later
  phase.
- **The same reader for the JSON, XML or PostgreSQL sources**: they keep their phase-1 reading;
  the mirror modules can adopt the same pattern in later phases.
- **Flipping back from streaming to indexed when a file shrinks**: the mode is re-evaluated at
  boot and on each reload; once streaming, a source stays streaming until reboot.
- **Reload for `classpath:` locations** (still refused, as in feature 050), per-endpoint
  data-source routing, IRI-valued subject templates, and writing.

## User Stories

### Story 1: Publish a large CSV extract without fitting it in memory

**As a** domain owner with a large read-only CSV extract
**I want** SPieGeL to publish it through the same declarative mapping without holding the whole
file in memory
**So that** large dumps no longer fail or exhaust the heap at boot

**Acceptance criteria:**

- [ ] **AC-1.1** A csv source whose file has at most `DEFAULT_MAX_IN_MEMORY_ROWS` (50_000) data
  rows is loaded into memory and indexed at boot exactly as in phase 1 — behaviour unchanged
- [ ] **AC-1.2** A file with more data rows is parsed once at boot but not retained; every query
  streams the file and holds only the rows that render the requested subject IRI
- [ ] **AC-1.3** A streamed source answers exactly what an in-memory index would for the same
  content: same triples (plain, typed, language-tagged, IRI-valued), same merging of rows that
  render one subject wherever they sit in the file, same `Optional.empty()` for an unknown id
- [ ] **AC-1.4** The threshold is module-local with the documented default 50_000; the port, the
  mapping records and every constructor the bootstrap uses are unchanged

### Story 2: Keep failing fast at boot and loudly on query

**As an** operator of a csv data source
**I want** a missing, unreadable or unparseable file to fail the boot, and a file that breaks
after boot to fail the query
**So that** a broken extract is never served silently

**Acceptance criteria:**

- [ ] **AC-2.1** A missing or unreadable file fails the boot with a `SourceException` in both
  modes
- [ ] **AC-2.2** An unparseable file fails the boot even when the malformation sits beyond the
  threshold — the boot pass parses the whole file once
- [ ] **AC-2.3** A subject template that names an unknown column fails the boot in both modes
- [ ] **AC-2.4** In streaming mode, a file deleted or made unparseable after boot fails the query
  with a `SourceException`
- [ ] **AC-2.5** A parse failure raised while iterating records surfaces as a `SourceException`
  (commons-csv wraps it in an `UncheckedIOException`, which previously leaked past the documented
  contract)

### Story 3: Keep the reload semantics of feature 050 meaningful

**As an** operator who edits the extract on disk
**I want** the reload behaviour to stay predictable in both reading modes
**So that** edits appear without a restart and the mode never serves stale content silently

**Acceptance criteria:**

- [ ] **AC-3.1** An indexed source keeps the feature-050 reload semantics exactly: stat throttled
  by `reload-seconds`, re-index on a changed modification time, `null` preserves read-once-at-boot,
  `classpath:` and negative values fail fast
- [ ] **AC-3.2** A streamed source reads the current file on every query, so edits are visible
  immediately and `reload-seconds` does not throttle it
- [ ] **AC-3.3** A reload that finds the file grown beyond the threshold flips the source from
  indexed to streaming; the next query already answers from the streamed file

## Technical Design

- **`CsvReader`** (new, `...adapter.out.csv`) — **`stream(URI, CsvRowListener)`** parses the file
  record by record with commons-csv (same format as before) and notifies the listener: `onHeader`
  once, then `onRow` per data row with the same row map as before (absent cell → `null`). Nothing
  is retained beyond the current record. The scheme resolution stays in **`CsvTable.open` /
  `filePath`**. A null url, an unsupported scheme, a missing file and any parse failure — including
  an `UncheckedIOException` from record iteration, unwrapped — throw `SourceException` with the
  existing messages.
- **`CsvRowListener`** (new) — a `@FunctionalInterface` with a default no-op `onHeader` and a
  single abstract `onRow`, so row-only consumers can be lambdas.
- **`CsvTable`** — gains **`DEFAULT_MAX_IN_MEMORY_ROWS = 50_000`** and an overload **`load(URI, int
  maxInMemoryRows)`**; `load(URI)` delegates with the default. Implemented on top of
  `CsvReader.stream` with a private collecting listener that retains at most the threshold of rows
  and, on the first row beyond it, discards them and marks the table **not materialised** while the
  parse continues (fail-fast preserved). New accessor **`materialised()`**; `header()`, `rows()`,
  `open`, `filePath` keep their signatures. A negative threshold fails fast.
- **`CsvResourceRepository`** — the existing 3- and 4-argument constructors delegate to a new
  module-local overload with **`int maxInMemoryRows`** (default
  `CsvTable.DEFAULT_MAX_IN_MEMORY_ROWS`), so `ApplicationConfig` is untouched. Boot: load with the
  threshold, **`validateSubjectTemplate`** against the header in both modes, then index the rows
  when materialised or mark streaming mode (a `null` volatile index) when not. **`findByResource`**
  looks the index up as before, or — when streaming — calls **`streamFind`**, which streams the
  file and converts only the rows rendering the requested IRI. Both paths share **`addTriples`**,
  so the mapping behaviour is identical by construction. **`currentIndex()`** short-circuits in
  streaming mode (the reload machinery serves the index only); a reload re-loads with the threshold
  and can flip an indexed source to streaming. Package-private **`isStreaming()`** exposes the mode
  for tests and diagnostics.
- **Health probe** — `DataSourceHealthIndicator` keeps calling `CsvTable.load(url)`; because `load`
  is threshold-aware, the probe parses a large file without retaining it. No bootstrap file changes.
- **No new dependencies**; commons-csv 1.14.1 as declared in feature 043.

## Test Strategy

- **`CsvTableTest`** (new, 10 tests): a small classpath file materialises exactly as before
  (header, rows, empty cell as empty string); rows retained up to the threshold; rows discarded
  beyond it with the header kept; a zero threshold always streams; a **large generated file**
  beyond the default threshold is not materialised; a negative threshold, a missing file and an
  unparseable file (unclosed quote) fail fast; `stream` delivers the header then every row in file
  order (short row → `null`); an unsupported scheme is refused.
- **`CsvLargeFileTest`** (new, 12 tests): a **large generated CSV** beyond the default threshold is
  streamed (`isStreaming()`) and still answers correctly for the first row, the last row, two
  distant rows merging into one subject, and an unknown id; a small file keeps the in-memory index;
  **streamed and indexed answers are identical** for the same file (known, merged and unknown ids,
  compared triple by triple, including an `iri` column); the threshold boundary is exact (2 rows vs
  3 rows at threshold 2); a streamed source reads the current file on every query and is not
  throttled by `reload-seconds`; a reload flips an indexed source to streaming when the file grows;
  an unparseable file beyond the threshold still fails the boot; an unknown template column and a
  negative threshold fail fast when streaming; a deleted or newly unparseable file fails the query
  when streaming.
- **`CsvResourceRepositoryTest`** (13 pre-existing tests) unchanged and green; module total **35
  tests**, and the `-am` reactor run (model 3, application 28, csv 35) **66 tests**, all green.
- Command: `mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl
  spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-csv -am` (BUILD SUCCESS).

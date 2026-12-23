# Feature 050: IRI-valued columns and reload without restart for the file sources (FR-DS-02, phase 2)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/050-file-iri-reload` (feature 050)

---

## Problem Statement

FR-DS-02 phase 2: the CSV source of feature 043 and the JSON source of feature 045 deliberately
kept phase 1 small — every mapped value became a **literal**, and the file was **read once at
boot**. Two limits of that choice now bite in practice:

1. **IRI-valued values.** A column or pointer frequently holds not a label but a **reference to
   another resource** — a `seeAlso` link, a skos:broader concept, a schema:includedInDataCatalog
   pointer. Published as a literal, the reference is dead text; published as an IRI resource, it
   becomes a real Linked Data link.
2. **Reload without restart.** Phase 1 serves the file exactly as it was at boot; fixing a typo in
   the extract requires a restart of the service. For small read-only extracts that operations
   edits in place, an opt-in reload on change removes that friction without giving up the
   read-once default.

## Goals

- An optional **`iri` flag** (boolean, default `false`) on every column-to-predicate mapping
  (shared by the `csv` and `postgresql` kinds) and every pointer-to-predicate mapping (`json`
  kind), **appended at the END** of the records, per the insertion-position rule. When `true`, a
  non-blank value becomes a triple whose **object is an IRI resource** — the value treated as an
  absolute IRI as-is — instead of a literal; blank values are skipped; a **clearly invalid IRI in
  the mapping configuration itself** (a predicate or datatype that is not a valid absolute IRI)
  **fails fast at boot**.
- An optional **`reload-seconds`** component (`Integer`, `null` = disabled) on
  `DataSourceProperties`, **appended at the END**. When set for a `csv` or `json` source, the
  repository **re-reads the file when its modification time changed** (a cheap stat per check), so
  edits appear without a restart; `null` preserves the read-once-at-boot behaviour of phase 1
  exactly.
- The flag and the reload setting are **mapped through `ApplicationConfig`** to the adapter-side
  mapping types (`CsvColumnMapping`, `JsonPointerMapping`, `PostgresqlColumnMapping`) and
  repositories, per ADR 0028 decision 4.
- **All existing csv/json/postgresql tests stay green**; new tests cover the IRI triple, the
  unchanged literal behaviour, the reload, and the disabled reload.

## Non-Goals

- **Relative IRI resolution**: an IRI-valued cell is treated as an absolute IRI **as-is**; no
  base-URI resolution, no validation of the data values beyond blank-skipping. Only the IRIs in
  the **mapping configuration** (predicate, datatype) are validated, at boot.
- **Reload for `classpath:` locations**: a classpath resource has no modification time to stat;
  configuring reload on one fails fast at boot. Reload for `sparql` and `postgresql` sources is
  meaningless (no file) and ignored.
- **Background/push reload**: no watcher thread, no file-system events; the modification check
  happens **on query**, at most once every `reload-seconds` seconds.
- **Transactional reload**: a reload that fails (file deleted or unparseable at that moment)
  propagates as a `SourceException` for that query and is retried on the next check; the last good
  index is not served stale silently.
- **IRI-valued subject templates, datatype/language on an `iri` mapping**: `datatype` and
  `language` are ignored when `iri` is `true` (an IRI object has neither); the subject template
  keeps rendering strings.
- Per-endpoint data-source routing, streaming large files, writing — all still later phases.

## User Stories

### Story 1: Publish an IRI-valued column as a link

**As a** domain owner whose CSV extract holds a `seeAlso` column of absolute IRIs
**I want** to mark that column mapping with `iri: true`
**So that** the published description links to the other resource instead of quoting its IRI as a
literal

**Acceptance criteria:**

- [ ] **AC-1.1** A column mapping (csv, postgresql) and a pointer mapping (json) accept an optional
  `iri` flag, default `false`; the flag is appended at the END of the shared `ColumnMapping` and
  `PointerMapping` records and of the adapter-side mapping records
- [ ] **AC-1.2** When `iri` is `true`, a non-blank value becomes a triple whose object is an IRI
  resource with the exact value as its IRI — not a literal with that lexical form
- [ ] **AC-1.3** A blank (empty or whitespace-only) value of an `iri` mapping yields no triple
- [ ] **AC-1.4** A mapping with `iri` absent or `false` keeps the phase-1 behaviour: a non-empty
  value becomes a literal, plain, typed or language-tagged
- [ ] **AC-1.5** A predicate or datatype in the mapping configuration that is not a valid absolute
  IRI (unparseable, or relative without a scheme) fails the boot with a `SourceException` naming
  the offending value

### Story 2: Edit the extract without restarting the service

**As an** operator who fixes a typo in the CSV or JSON extract on disk
**I want** the next queries to serve the edited content when `reload-seconds` is set
**So that** a correction does not require a restart

**Acceptance criteria:**

- [ ] **AC-2.1** `DataSourceProperties` accepts an optional `reload-seconds` (`Integer`), appended
  at the END; `null` (absent) disables reload
- [ ] **AC-2.2** When set for a `csv` or `json` source with a file-based `url`, a query stats the
  file — at most once every `reload-seconds` seconds, `0` meaning every query — and re-reads and
  re-indexes the file when its modification time changed; the next query after the check serves
  the new content
- [ ] **AC-2.3** When `reload-seconds` is absent, the file is read once at boot exactly as in phase
  1: an edit on disk never changes the served content
- [ ] **AC-2.4** Within the check interval, the boot content keeps being served even when the file
  changed (the stat is throttled, not per query by default)
- [ ] **AC-2.5** Reload configured on a `classpath:` location, or with a negative value, fails fast
  at boot with a `SourceException`

## Technical Design

- **`DataSourceProperties`** (bootstrap config) gains **`Integer reloadSeconds`** appended at the
  **END** (after `postgresqlMapping`); **`ColumnMapping`** gains **`boolean iri`** appended at the
  END (after `language`), and so does **`PointerMapping`**. All canonical constructor call sites
  are swept repo-wide, tests included: mapping call sites append `false`, `DataSourceProperties`
  call sites append `null`.
- **Adapter-side records** — **`CsvColumnMapping`**, **`JsonPointerMapping`** and
  **`PostgresqlColumnMapping`** each gain the same trailing **`boolean iri`** component (ADR 0028,
  decision 4: the adapter never depends on the bootstrap's records). **`ApplicationConfig`** maps
  `column.iri()` / `pointer.iri()` through and passes `dataSource.reloadSeconds()` to the csv and
  json repositories.
- **`CsvResourceRepository` / `JsonResourceRepository`** — the triple building gains an `iri`
  branch: `graph.add(subject, predicate, rdf.createIRI(value))` for a non-blank value, skipped
  when blank; the literal branch is byte-for-byte the phase-1 behaviour. The constructor
  validates every mapping's **predicate** and **datatype** as absolute IRIs (`new URI(value)` must
  parse and be absolute) and fails fast with a `SourceException` otherwise — a typo in the trusted
  configuration stops the boot instead of failing per request. The existing constructors are kept
  as delegates with `reloadSeconds = null`; new overloads take the `Integer reloadSeconds`.
- **Reload** — the repository keeps the boot index in a `volatile` field plus the file's
  `FileTime` and the time of the last check. On each `findByResource`, when reload is enabled and
  the check interval has elapsed, it stats the file (`Files.getLastModifiedTime` on the path that
  `CsvTable.filePath` / `JsonTable.filePath` resolves — the same resolution `open` reads through);
  a changed modification time triggers a re-load and re-index through the existing `CsvTable.load`
  / `JsonTable.load`, so parsing, pointer validation and template checking are identical to boot. A
  failed reload propagates as a `SourceException` and is retried on the next check. `null`
  disables the stat entirely — read-once-at-boot exactly.
- **`CsvTable` / `JsonTable`** — the scheme resolution of `open` is factored into a public static
  **`filePath(URI)`** (plain path or `file:` URL → `Path`; `classpath:` → `null`; any other scheme
  refused), so the reload check stats exactly the file the reader reads.
- **`PostgresqlResourceRepository`** — maps the `iri` flag the same way (the shared `ColumnMapping`
  serves both kinds); no reload (a table is not a file).
- **No new dependencies**; no validator changes — the bootstrap's `ConfigurationValidator` reads
  the records but constructs none, so only test call sites needed sweeping.

## Test Strategy

- `CsvResourceRepositoryTest` (+7): an `iri` column yields a resource triple with the **exact
  IRI** (and not a literal with that lexical form) while a literal column in the same mapping
  still yields a literal and a blank `iri` cell yields no triple; an unparseable predicate IRI and
  a relative predicate IRI each fail fast; reload with `reload-seconds = 0` picks up a modified
  file (mtime set explicitly) on the next query; disabled reload keeps serving the original
  content after an edit; a check interval of 3600 s keeps serving the boot content within the
  interval; reload on a `classpath:` location fails fast.
- `JsonResourceRepositoryTest` (+5): the same IRI-pointer, invalid-IRI, reload, disabled-reload
  and classpath-reload cases against a `@TempDir` JSON file.
- All existing csv/json/postgresql/bootstrap tests unchanged in behaviour and green; the full
  build runs the whole suite (492 tests).

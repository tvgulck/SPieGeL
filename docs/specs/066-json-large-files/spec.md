# Feature 066: A streaming reader for large JSON files (FR-DS-02, phase 3)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/066-json-large-files` (feature 066)

---

## Problem Statement

FR-DS-02 phase 3: the JSON source of feature 045 (ADR 0072) deliberately reads the **whole file
into memory once, at boot** — a phase-1 trade-off that its own ADR flagged as wrong for large
dumps, with "a later phase can swap in a streaming or indexed reader without changing the port" as
the stated escape. That limit now bites in practice: a domain that wants to publish a dump of
hundreds of thousands of records must fit the whole file — and the subject index built over it —
in memory at boot, and the bootstrap health probe re-reads it the same way. Feature 050 (ADR 0077)
added reload over the same in-memory index, so the new reading strategy must keep the reload
semantics meaningful and every existing configuration byte-for-byte identical. The sibling feature
065 (ADR 0093) gave the CSV source a threshold-based streaming reader; this feature gives the JSON
source its own, using what Jackson 3 offers that the CSV tooling does not: the **exact byte
offset** of every record.

## Goals

- A **threshold-based hybrid reader** in `spiegel-adapter-out-json`: a file-based source **at or
  below** the module-local **`streamThresholdBytes`** (documented default **10 MiB**) keeps the
  phase-1 in-memory index exactly; a **larger** file is never retained whole — the boot pass
  streams the records once and keeps only a **byte-offset index**, and each query seeks to the
  matching records and parses only those, so a large JSON file no longer has to fit in memory at
  boot or per query.
- **Identical answers in both modes**: a streamed source converts the matching records through the
  same triple-building code as the indexed path — same literals (plain, typed, language-tagged),
  same IRI-valued pointers, same merging of records that render one subject, same 404 for an
  unknown id.
- **Fail-fast and loud error handling preserved**: a missing, unreadable or unparseable file, an
  invalid or non-resolving rows pointer, and content trailing the root value still fail the boot as
  a `SourceException` in both modes (the boot pass parses the whole document once), and in
  streaming mode a file that changed under the index fails the query loudly.
- **The port, the declarative mapping and every wiring signature unchanged**; the threshold is
  **module-local with a documented default**, so no bootstrap or configuration record changes.
- **All pre-existing module tests stay green**, unchanged.

## Non-Goals

- **A per-source threshold in YAML**: the bootstrap wiring and `DataSourceProperties` are frozen
  shared files; the threshold is module-local (system property `spiegel.json.stream-threshold-bytes`,
  environment variable `SPIEGEL_JSON_STREAM_THRESHOLD_BYTES`, documented default, constructor
  overload) this phase, and a per-source YAML setting with an `application.yml` example is a
  central-integration later phase.
- **Streaming for `classpath:` locations**: a classpath resource has no seekable file and no size
  that can be determined without reading it, so it always keeps the in-memory read; spooling to a
  temporary file or re-streaming per query is a later phase. Large dumps belong on a file path.
- **An on-disk subject index**: the byte-offset index lives in memory (subject IRIs plus one offset
  per record); an on-disk index for dumps with millions of distinct subjects is a later phase.
- **Re-evaluating the threshold on reload**: the strategy is chosen at boot and kept for the life of
  the repository (unlike ADR 0093's flip for CSV); the mode changes only at reboot.
- **Re-streaming the whole file per query** (ADR 0093's CSV mechanics): JSON records sit at exact
  byte offsets the streaming parser exposes, so a query costs one seek and parse per matching
  record instead of O(file size).
- Reload for `classpath:` locations (still refused, as in feature 050), per-endpoint data-source
  routing, IRI-valued subject templates, container flattening, and writing.

## User Stories

### Story 1: Publish a large JSON extract without fitting it in memory

**As a** domain owner with a large read-only JSON extract
**I want** SPieGeL to publish it through the same declarative mapping without holding the whole
file in memory
**So that** large dumps no longer fail or exhaust the heap at boot

**Acceptance criteria:**

- [ ] **AC-1.1** A json source whose file is at or below `streamThresholdBytes` (default 10 MiB)
  is loaded into memory and indexed at boot exactly as in phase 1 — behaviour unchanged
- [ ] **AC-1.2** A file-based source larger than the threshold is parsed once at boot but never
  retained whole: the boot pass streams the records and keeps only the subject-IRI-to-byte-offset
  index; every query seeks to the matching records and holds only those
- [ ] **AC-1.3** A streamed source answers exactly what an in-memory index would for the same
  content: same triples (plain, typed, language-tagged, IRI-valued), same merging of records that
  render one subject wherever they sit in the file, same `Optional.empty()` for an unknown id
- [ ] **AC-1.4** The threshold is module-local with the documented default 10 MiB, resolvable from
  the system property `spiegel.json.stream-threshold-bytes`, then the environment variable
  `SPIEGEL_JSON_STREAM_THRESHOLD_BYTES`, then the default; the port, the mapping records and every
  constructor the bootstrap uses are unchanged
- [ ] **AC-1.5** The health probe of the bootstrap benefits without bootstrap changes:
  `JsonTable.load(url, rowsPointer)` is itself threshold-aware, so probing a large file parses it
  without retaining it

### Story 2: Keep failing fast at boot and loudly on query

**As an** operator of a json data source
**I want** a missing, unreadable or unparseable file to fail the boot, and a file that breaks
after boot to fail the query
**So that** a broken extract is never served silently

**Acceptance criteria:**

- [ ] **AC-2.1** A missing or unreadable file, an unsupported scheme, and a missing url fail the
  boot with a `SourceException` in both modes
- [ ] **AC-2.2** An unparseable or truncated file fails the boot even when the malformation sits
  after the rows array — the boot pass parses the whole document once, like the in-memory reader
- [ ] **AC-2.3** Content trailing the root value fails the boot in both modes (Jackson 3 refuses
  trailing tokens by default)
- [ ] **AC-2.4** An invalid rows-pointer syntax, a pointer that does not exist, that ends in a
  scalar, or that does not hold an array, and an empty document, fail the boot with a
  `SourceException` in both modes
- [ ] **AC-2.5** A missing subject template, an invalid mapping or placeholder pointer, a container
  value in a template placeholder, an invalid predicate or datatype IRI, a negative
  `reload-seconds`, and reload on a `classpath:` location fail the boot in both modes
- [ ] **AC-2.6** In streaming mode, a file edited after boot so that the indexed offsets no longer
  hold the records of the requested subject fails the query with a `SourceException` (the fetched
  record no longer renders the requested subject) instead of serving wrong triples silently
- [ ] **AC-2.7** A threshold that is negative or not a number of bytes fails fast as a
  `SourceException`

### Story 3: Keep the reload semantics of feature 050 meaningful

**As an** operator who edits the extract on disk
**I want** the reload behaviour to stay predictable in both reading modes
**So that** edits appear without a restart and the mode never serves stale content silently

**Acceptance criteria:**

- [ ] **AC-3.1** With `reload-seconds` set, a query stats the file at most once per interval and
  re-reads and re-indexes it when its modification time changed, in both modes; the next query
  after the check serves the new content, including records added by the edit
- [ ] **AC-3.2** Without `reload-seconds`, the in-memory strategy keeps serving the boot content
  exactly as in phase 1/2 — an edit on disk never changes the served content
- [ ] **AC-3.3** Without `reload-seconds`, the streaming strategy reads the file at query time; an
  edit that moves records invalidates the offsets and fails the query loudly (AC-2.6) until
  restart, rather than serving stale or wrong content silently
- [ ] **AC-3.4** The reading strategy is chosen at boot from the file size at that moment and kept
  for the life of the repository; a reload re-reads with the same strategy

## Technical Design

- **`JsonReaderSettings`** (new, module-local, package `…adapter.out.json`): a record with one
  component **`long streamThresholdBytes`** (negative refused), the constant
  **`DEFAULT_STREAM_THRESHOLD_BYTES` = 10 MiB**, and **`resolve()`** — system property
  `spiegel.json.stream-threshold-bytes`, then environment variable
  `SPIEGEL_JSON_STREAM_THRESHOLD_BYTES`, then the default; a non-numeric value fails fast. The
  adapter never depends on the bootstrap's configuration records (ADR 0028, decision 4), and the
  bootstrap records stay untouched (shared-file discipline).
- **`JsonTable`** (evolved): keeps **`load(URI, String)`**, **`filePath(URI)`** and the package-private
  **`open(URI)`** with their signatures; gains **`useStreaming(URI, JsonReaderSettings)`** (the
  strategy decision: file-based and larger than the threshold, never `classpath:`),
  **`load(URI, String, JsonReaderSettings)`** (threshold-aware), **`loadInMemory(URI, String)`**
  (the explicit phase-1 read, so the repository's decision and read cannot disagree about a file
  that grows in between), **`streamRows(URI, String, RowConsumer)`** (the streaming pass) and
  **`readRow(Path, long)`** (seek and parse one record). A streamed table reports **`isStreaming()`**
  and holds **`rowOffsets()`**; **`rows()` throws `IllegalStateException`** on a streamed table.
- **The streaming pass** uses the Jackson 3 streaming API (`JsonParser` over the opened stream):
  the rows pointer is validated with `JsonPointer.compile` and evaluated segment by segment
  (RFC 6901 unescaping, array indices per RFC 6901, blank pointer = root); each record is read with
  **`JsonParser.readValueAsTree()`** (Jackson 3's `ObjectMapper.readTree(JsonParser)` refuses
  trailing tokens, so it cannot read one element among many) and handed to the consumer with its
  byte offset from **`currentTokenLocation().getByteOffset()`**. After the rows array, the rest of
  the root value is walked (syntax errors anywhere fail the boot) and content trailing the root
  value is refused — the same validation the in-memory reader performs by parsing the whole
  document.
- **`JsonResourceRepository`** (evolved): keeps both existing constructors (they resolve the
  settings themselves) and gains the module-local overload **`(URI, String, String,
  List<JsonPointerMapping>, Integer reloadSeconds, JsonReaderSettings)`**. Internally a private
  **`RecordStore`** abstraction fetches the records of a subject: the in-memory store holds
  `subject → records` as before; the streaming store holds `subject → byte offsets` built in one
  streaming pass at boot (rendering each record's subject IRI from the template) and answers a
  query by seeking to the offsets and parsing only those records, verifying that each fetched
  record still renders the requested subject (the loud-failure integrity check, AC-2.6). The triple
  building itself is unchanged and shared by both stores. **`isStreaming()`** exposes the chosen
  strategy for diagnostics.
- **Reload** (feature 050) is unchanged in machinery: the throttled stat and the re-read on
  modification now re-build the `RecordStore` through the strategy chosen at boot; the in-memory
  semantics (serve boot content when reload is absent) are untouched.
- **No new dependencies** (Jackson 3 was already declared by the module) and **no shared file
  touched**: `DataSourceProperties`, `ApplicationConfig`, `DataSourceHealthIndicator`,
  `application.yml`, the ADR index and the mkdocs nav all stay unchanged.

## Test Strategy

- **`JsonReaderSettingsTest`** (new): the documented default (10 MiB), resolution order (system
  property honoured, non-numeric and negative values refused, fallback to the default when nothing
  is set), the negative-threshold refusal, and `orResolve`.
- **`JsonTableTest`** (new): a small classpath file read in memory; a file above the threshold
  streamed (`isStreaming()`, `rowOffsets()`, `rows()` refusing); the threshold boundary (a file
  exactly as large as the threshold stays in memory); `classpath:` never streaming;
  `useStreaming` decisions including missing file, missing url and unsupported scheme; **streamed
  records equal to the in-memory records** with strictly increasing offsets and a **seek
  round-trip** (`readRow` returns the same record); nested, array-index and escaped (`~1`) rows
  pointers; a blank pointer taking the root array; error handling — malformed document (also after
  the rows array), trailing content, truncated document, missing file, invalid pointer, missing
  pointer, non-array pointer, scalar-ending pointer, empty file, missing url, bogus seek offset.
- **`JsonResourceRepositoryStreamingTest`** (new): a **large generated file beyond the default
  10 MiB threshold** streamed end-to-end through the **unchanged wiring signatures** (known id
  yields the mapped triples, unknown id 404, last record reachable, health-probe `JsonTable.load`
  streaming too); a small file keeping the in-memory strategy; **cross-strategy equivalence**
  (streaming vs forced in-memory answer the same graphs for several ids); merging of records that
  render one subject; an IRI-valued pointer; reload picking up a modified file (including a newly
  added record); an edit without reload failing loudly; and the fail-fast cases of AC-2 in
  streaming mode.
- **`JsonResourceRepositoryTest`** (pre-existing): **unchanged and green** — small files keep the
  phase-1/2 behaviour byte-for-byte through the unchanged constructors.
- Module test run: `mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl
  spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-json -am` — 60 tests, all green.

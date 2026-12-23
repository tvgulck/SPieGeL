# Feature 079: An on-disk subject index for large JSON dumps (FR-DS-02, phase 3)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/079-json-on-disk-index` (feature 079)

---

## Problem Statement

FR-DS-02 phase 3, follow-up. Feature 066 (ADR 0094) gave the JSON source a threshold-based hybrid
reader: a file above the byte threshold is streamed once at boot and queried through a
subject-IRI → byte-offset index, so the file never has to fit in memory. ADR 0094 stated the
remaining bound openly: *the index itself lives in memory* — subject IRIs plus one offset per
record — so memory still grows with the number of records, and "an on-disk subject index for dumps
with millions of distinct subjects is a later phase, not a silent gap". Feature 075 (ADR 0103)
converged the mirror readers and kept that in-memory index as the JSON query mechanism; its spec
listed an on-disk subject index and an explicit spool-cleanup lifecycle among the non-goals. That
later phase is now: a domain that publishes a dump with millions of distinct subjects must not see
the heap grow with every subject, only with the file's streaming pass and one query's matches. This
feature moves the streaming strategy's subject index to disk, defines its lifecycle explicitly
(boot, reload, close, restart), and keeps every wiring signature, every small-source behaviour and
every answer identical.

## Goals

- **The streaming strategy's subject index lives on disk**: above the threshold the repository
  builds a module-local on-disk index instead of a heap map, so the memory of a streamed source no
  longer grows with the number of distinct subjects — neither when the index is built nor when it
  is queried.
- **Identical answers and identical small-source behaviour**: a streamed source answers exactly
  what the in-memory index would (same triples, same merging of records that render one subject,
  same `Optional.empty()` for an unknown id, same file order), and a source at or below the
  threshold keeps the phase-1 in-memory read literally unchanged and never touches the index
  directory.
- **A module-local index location with a documented default**: system property
  `spiegel.json.index-dir`, then environment variable `SPIEGEL_JSON_INDEX_DIR`, then a
  `spiegel-json-index` directory inside the system temporary directory; no bootstrap or
  configuration record changes.
- **An explicit lifecycle**: the index is built at boot, reused across queries and no-change reload
  checks, invalidated and rebuilt on a modified reload, deleted on close; a leftover of an unclean
  stop is adopted at the next boot when still current and deleted and rebuilt when stale or
  corrupt; `close()` is wired into the bootstrap's existing shutdown handling without a bootstrap
  change.
- **Fail-fast and loud error handling preserved**: an unwritable index directory fails the boot of
  a streaming source as a `SourceException`; a corrupt index fails loudly rather than silently
  empty; an edit that moves records without reload still fails the query loudly.
- **Every wiring signature unchanged and all pre-existing module tests green**, unchanged.

## Non-Goals

- **A general database**: the index answers exact subject lookups only — no range queries, no
  transactions, no query language, no new dependencies.
- **Moving the health probe's transient offset list**: `JsonTable.load` keeps its in-memory list of
  record offsets, which grows with records (not distinct subjects) and is freed when the load
  returns.
- **The CSV module** (re-streams per query and holds no index) and the other adapters.
- **A per-source YAML setting for the index directory**: the bootstrap wiring and
  `DataSourceProperties` are frozen shared files; central integration may expose one later.
- **Content checksums beyond header-level validation**: truncation, garbage and stale versions are
  detected through the header; a bit flip inside a valid header surfaces as a loud integrity
  failure or a miss, and the remedy is deleting the index file.
- **Changing the threshold semantics, the reload flip rule or the `classpath:` spooling mechanism**
  of ADR 0094/0103.
- Navigation entries (ADR index, mkdocs nav): central integration, per the shared-file discipline.

## User Stories

### Story 1: Publish a dump with millions of distinct subjects without heap growth

**As a** domain owner with a large read-only JSON dump
**I want** SPieGeL to keep the subject index on disk
**So that** memory stays bounded no matter how many distinct subjects the dump holds

**Acceptance criteria:**

- [ ] **AC-1.1** A source above `streamThresholdBytes` keeps its subject-IRI → byte-offset index in
  an on-disk index file; building it holds only a fixed bucket table in memory, and a query holds
  one chain entry at a time plus the matching records
- [ ] **AC-1.2** A generated large file beyond the default 10 MiB threshold answers identically
  through the disk index and through a forced in-memory index, for known, unknown, first and last
  ids — through the unchanged wiring signatures
- [ ] **AC-1.3** A source at or below the threshold keeps the in-memory strategy, creates no index
  file and does not even create the index directory
- [ ] **AC-1.4** Records that render one subject still merge, in file order, and an IRI-valued
  pointer still yields a resource triple, through the disk index
- [ ] **AC-1.5** The index location resolves from `spiegel.json.index-dir`, then
  `SPIEGEL_JSON_INDEX_DIR`, then the documented default; the port, the mapping records and every
  constructor the bootstrap uses are unchanged

### Story 2: A predictable index lifecycle across boot, reload, close and restart

**As an** operator of a json data source
**I want** the on-disk index to have an explicit, observable lifecycle
**So that** restarts are fast, reloads stay correct and no stale index is ever served

**Acceptance criteria:**

- [ ] **AC-2.1** The index is built at boot when the streaming strategy is chosen (including the
  in-memory → streaming reload flip), and reused across queries and across reload checks that see
  no modification — no rebuild, no rewrite of the index file
- [ ] **AC-2.2** A reload that sees a modified source invalidates the index: a new index file is
  built, the previous one is deleted after the swap, and the next query serves the new content; a
  failed reload leaves the previous store serving and is retried at the next check
- [ ] **AC-2.3** `close()` deletes the index file (when no other repository of the same JVM still
  holds it) and the `classpath:` spool; `JsonResourceRepository` is `AutoCloseable`, which the
  bootstrap's routing repository already closes at shutdown; a closed repository refuses queries
- [ ] **AC-2.4** After a graceful stop no index remains and the next boot rebuilds it; after an
  unclean stop a leftover index is adopted when its header still matches the source file (the boot
  then does not parse the file again) and answers identically
- [ ] **AC-2.5** A stale leftover (the source changed since the index was built) is deleted and
  rebuilt at the next boot; a corrupt or truncated leftover is deleted and rebuilt; a half-built
  index never validates as current
- [ ] **AC-2.6** Repositories of the same source and configuration in one JVM share one index file
  safely: closing one holder never deletes the file another still reads

### Story 3: Keep failing fast at boot and loudly on query

**As an** operator of a json data source
**I want** a broken index or source to fail loudly, never silently
**So that** a wrong answer is never served

**Acceptance criteria:**

- [ ] **AC-3.1** An index directory that cannot be created or written fails the boot of a streaming
  source as a `SourceException`; an in-memory source is unaffected
- [ ] **AC-3.2** A corrupt index discovered at boot is deleted and rebuilt, not adopted; corruption
  discovered at query time fails the query as a `SourceException`
- [ ] **AC-3.3** An edit that moves records without reload still fails the query loudly (the
  fetched record no longer renders the requested subject), exactly as in ADR 0094
- [ ] **AC-3.4** All pre-existing fail-fast cases of spec 066 (missing file, invalid pointer,
  malformed document, missing template, invalid mapping) behave identically through the disk index

## Technical Design

- **`OnDiskSubjectIndex`** (new, module-local, package `…adapter.out.json.repository`, package
  private): one file per index. **Header**: magic, version, source key (absolute normalised path of
  the file actually seeked — the source file or the `classpath:` spool), configuration key (rows
  pointer + subject template), source size, source modification time, entry count, total file
  length, and 4096 bucket heads. **Entries**: next-in-chain offset, full subject IRI (UTF-8),
  record byte offset. `open(sourceFile, sourceKey, configKey)` scans the index directory for the
  same name prefix (first 16 bytes of the SHA-256 of source key + configuration key, plus a unique
  nonce, plus `.index`): a candidate whose header matches the current source and whose total length
  equals its file length is **adopted** (`reused()`); stale, corrupt or duplicate leftovers that no
  live index holds are deleted; otherwise a fresh file is created with a placeholder header (zero
  magic) and filled through `put(subject, offset)` and `finish()`. `offsetsFor(subject)` walks one
  hash chain with positional `FileChannel` reads, compares full subjects, and answers the matches
  in file order. `close()` closes the channel and deletes the file when the last holder let go; a
  static registry refcounts the holders per file. The directory resolves from
  `spiegel.json.index-dir`, then `SPIEGEL_JSON_INDEX_DIR`, then
  `${java.io.tmpdir}/spiegel-json-index`.
- **`JsonResourceRepository`** (evolved): keeps every constructor and `isStreaming()`; implements
  `AutoCloseable`. `buildStreamingStore()` renders each streamed record's subject and puts it into
  the on-disk index (adopting a current leftover instead of re-streaming); the streaming
  `RecordStore` seeks the matching offsets through the index and keeps the ADR 0094 integrity
  check. `RecordStore` gains a `close()` (no-op for the in-memory store). The reload check becomes
  `reloadIfModified()` under a fair read-write lock: queries hold the read lock across their store
  fetch, a reload takes the write lock for check-and-swap, so a swap never closes an index a query
  is reading and one rebuild happens instead of duplicate ones. `close()` deletes the index (via
  the store) and the `classpath:` spool; a closed repository refuses queries. Package-private
  `indexPath()` and `sourcePath()` accessors support diagnostics and tests.
- **Lifecycle**: built at boot (streaming only) → reused across queries and no-change reload checks
  → invalidated and rebuilt on a modified reload (old file deleted after the swap) → deleted on
  close; after an unclean stop, adopted when current, deleted and rebuilt when stale or corrupt;
  every file registered delete-on-exit.
- **Unchanged**: `JsonTable` (including the health-probe `load`), `JsonReaderSettings`, the
  in-memory strategy, the threshold and reload-flip semantics, the `classpath:` spooling, the port
  and the mapping records. No new dependencies; no shared file touched.

## Test Strategy

- **`OnDiskSubjectIndexTest`** (new, 10 tests): the build/lookup round trip with offsets answered in
  file order and an unknown subject empty; close idempotent, deleting the file, and a closed index
  refusing lookups; two live indexes sharing one file safely (adoption plus refcounted delete); a
  still-current leftover adopted (`reused()`, same path, same answers); a stale leftover deleted
  and rebuilt; a garbage leftover deleted and rebuilt; a truncated leftover deleted and rebuilt; a
  half-built index (zero magic) never adopted; the directory resolution (property, then default);
  an index directory that is a file failing fast as a `SourceException`.
- **`JsonResourceRepositoryOnDiskIndexTest`** (new, 10 tests): a generated large file beyond the
  default 10 MiB threshold answering identically through the disk index and a forced in-memory
  index (known, unknown, first, last ids) through the unchanged wiring signatures, with exactly one
  index file and none for the in-memory strategy; a small file keeping the in-memory strategy and
  creating no index directory; queries reusing the index without rebuilding (same path, same file
  modification time) under a reload check; a reload invalidating and rebuilding the index (new
  path, old file deleted, new content served); close deleting the index and refusing queries; a
  leftover adopted after a simulated restart (same file, identical answers); a stale leftover
  deleted and rebuilt after a restart; a corrupt leftover deleted and rebuilt after a restart;
  two repositories of one source sharing the index safely; close deleting the `classpath:` spool
  and its index.
- **Pre-existing tests**: all 74 stay green unchanged — the streaming and classpath tests now
  exercise the disk index end to end (parity, merging, IRI pointers, reload, loud edit failure,
  fail-fast cases).
- Module test run: `mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl
  spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-json -am` — 94 tests in the JSON module
  (74 pre-existing + 20 new), all green, BUILD SUCCESS.

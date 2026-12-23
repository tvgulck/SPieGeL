# Feature 075: Converged file readers and streaming for large classpath: resources (FR-DS-02, phase 3)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/075-file-reader-convergence` (feature 075)

---

## Problem Statement

FR-DS-02 phase 3, follow-up. Feature 065 (ADR 0093) gave the CSV source a threshold-based hybrid
reader — a row-count threshold, re-streaming per query — and feature 066 (ADR 0094) gave the JSON
mirror its own — a byte threshold with a byte-offset index. The two mirror modules drifted apart on
three points, and ADR 0094 explicitly named the remedies as later phases: **(a)** the reload
semantics diverged (CSV re-evaluates the threshold on reload and can flip to streaming; JSON kept
the strategy fixed at boot), the table error contracts diverged (`CsvTable.rows()` returned an empty
list on a non-materialised table where `JsonTable.rows()` throws), and **(b)** large `classpath:`
resources were left out of the JSON threshold altogether — a classpath resource is not seekable, so
JSON kept every classpath location in memory however large, while CSV already streamed them. This
feature converges the two modules on one reading semantics where that is genuinely shared, streams
large classpath resources above the threshold in both modules, and documents the remaining
differences instead of forcing uniformity. Every wiring signature the bootstrap uses (frozen since
feature 071, ADR 0099) and every small-file behaviour stays unchanged.

## Goals

- **One converged reading semantics, mirrored in both modules**: the same threshold boundary (at or
  below the threshold → in-memory index; above → bounded-memory streaming), the same reload rule (a
  reload re-evaluates the threshold while the source is in memory and flips it to streaming when the
  file grew beyond it; a streaming source stays streaming until reboot), and the same error contract
  (fail-fast `SourceException` at boot, loud on query, and a refusing `rows()` on a non-materialised
  table in both modules).
- **Large `classpath:` locations stream above the threshold in both modules**: CSV re-streams per
  query (already true since feature 065, now pinned by tests); JSON spools the resource to a
  temporary file once and applies its byte-offset streaming strategy to the spool exactly as to a
  file — the later phase ADR 0094 named.
- **Small-file behaviour byte-for-byte identical**: a file or classpath resource at or below the
  threshold keeps the phase-1 in-memory read literally unchanged, in both modules.
- **Every wiring signature unchanged** — the constructors, `CsvTable.load`, `JsonTable.load`,
  `JsonReaderSettings` and both `isStreaming()` accessors the bootstrap uses since feature 071 —
  and the feature-071 YAML settings (`csv-max-in-memory-rows`, `json-stream-threshold-bytes`) keep
  working.
- **Deliberate remaining differences documented** in ADR 0103 (threshold units, query mechanism,
  classpath mechanism, settings resolution, accessor polarity) instead of forced uniformity.
- **All pre-existing module tests green**, except the few that encode the behaviour this feature
  intentionally changes (recorded as deviations).

## Non-Goals

- **A shared code module** for the two adapters: this feature owns no new module and no parent pom,
  so the converged mechanism is mirrored semantics, not shared code; extracting a shared reader
  module is a central-integration option.
- **Unifying the threshold units** (rows vs bytes): the feature-071 YAML wiring froze
  `csv-max-in-memory-rows` and `json-stream-threshold-bytes`.
- **Unifying the query mechanism** (re-stream per query vs byte-offset seeks) or **the classpath
  mechanism** (re-stream vs spool): deliberate per-format trade-offs, documented in ADR 0103.
- **Reload for `classpath:` locations** (still refused, ADR 0077), **flipping back** from streaming
  to in-memory when a file shrinks (sticky until reboot), an **on-disk subject index**, and the
  XML/PostgreSQL/Trino readers (out of scope).
- **An explicit spool-cleanup lifecycle** (e.g. `Closeable` repositories): spools are registered
  delete-on-exit; an explicit cleanup API is a later phase.
- Navigation entries (ADR index, mkdocs nav): central integration, per the shared-file discipline.

## User Stories

### Story 1: Publish a large classpath: JSON extract without fitting it in memory

**As a** domain owner with a large read-only JSON extract on the classpath
**I want** SPieGeL to publish it through the same declarative mapping without holding the whole
resource in memory
**So that** large classpath dumps no longer exhaust the heap at boot or per query

**Acceptance criteria:**

- [ ] **AC-1.1** A `classpath:` JSON resource above the stream threshold is spooled to a temporary
  file once at boot and streamed from the spool; `isStreaming()` reports the streaming mode
- [ ] **AC-1.2** A `classpath:` resource at or below the threshold keeps the phase-1 in-memory read
  byte-for-byte identical and leaves no spool behind
- [ ] **AC-1.3** A streamed classpath source answers exactly what the in-memory index would for the
  same content: same triples (plain, typed, language-tagged, IRI-valued, nested pointers), same
  merging of records that render one subject, same `Optional.empty()` for an unknown id
- [ ] **AC-1.4** The bootstrap health probe (`JsonTable.load`) parses a large classpath resource
  without retaining it, through a transient spool deleted after the load
- [ ] **AC-1.5** A missing or unparseable classpath resource above the threshold still fails the
  boot as a `SourceException`, and reload on a `classpath:` location still fails fast
- [ ] **AC-1.6** A large `classpath:` CSV resource above the row threshold streams per query and
  answers identically to the indexed mode (behaviour already present since feature 065, now pinned
  by tests)

### Story 2: One converged reading semantics across the mirror modules

**As an** operator of CSV and JSON file sources
**I want** both modules to follow the same threshold, reload and error rules
**So that** the behaviour of a file source is predictable whatever its format

**Acceptance criteria:**

- [ ] **AC-2.1** Both modules apply the same boundary: at or below the threshold → in-memory index;
  above → streaming
- [ ] **AC-2.2** In both modules a reload re-evaluates the threshold while the source is in memory:
  a file grown beyond the threshold flips the source to streaming at the next modification check,
  and the next query already answers from the streamed source
- [ ] **AC-2.3** In both modules a streaming source stays streaming until reboot, even when the file
  shrinks below the threshold again
- [ ] **AC-2.4** Both tables refuse `rows()` on a non-materialised/streaming table with
  `IllegalStateException` (the CSV table formerly returned an empty list); both repositories guard
  the read deliberately, so no production behaviour changes
- [ ] **AC-2.5** Equivalence is pinned by mirror tests in both modules (reload flip, stickiness,
  classpath streaming, streamed-vs-indexed answer equality, boot error cases), cross-referenced in
  the test documentation

### Story 3: Keep every wiring signature and the feature-071 settings working

**As a** central integrator wiring the bootstrap
**I want** the constructors and settings classes the bootstrap uses to be unchanged
**So that** no bootstrap file needs to change for this feature

**Acceptance criteria:**

- [ ] **AC-3.1** `CsvResourceRepository(URI, String, List, Integer, int)`,
  `JsonResourceRepository(URI, String, String, List, Integer, JsonReaderSettings)`,
  `CsvTable.load(URI, int)`, `JsonTable.load(URI, String, JsonReaderSettings)`,
  `JsonReaderSettings` and both `isStreaming()` accessors keep their exact signatures
- [ ] **AC-3.2** The feature-071 YAML settings `csv-max-in-memory-rows` and
  `json-stream-threshold-bytes` keep working through the unchanged constructors
- [ ] **AC-3.3** Small-file behaviour is byte-for-byte identical in both modules, and all
  pre-existing tests stay green except the recorded updates (the ADR 0094 classpath limitation and
  the CSV empty-rows contract)

## Technical Design

- **`JsonTable.Source`** (new public record, `...adapter.out.json`) — `(boolean streaming, Path
  path, boolean spooled)`: the effective read source of a location; `path` is the file to read and
  seek in when streaming (`null` when in memory), `spooled` marks a temporary spool of a
  `classpath:` resource.
- **`JsonTable.resolveSource(URI, JsonReaderSettings)`** (new public static) — resolves the decision
  and the file together, uniformly by size. File-based: `size > threshold` → `Source(true, path,
  false)`, else `Source(false, null, false)` (unchanged). `classpath:` : a private **`spool`**
  buffers the resource while it may still be at or below the threshold (at most the threshold of raw
  bytes in memory — the same bound the in-memory read works with); a resource beyond it is copied
  whole to a temporary file (delete-on-exit) and answered as `Source(true, spool, true)`; a resource
  within the threshold answers `Source(false, null, false)` with no spool left behind. A null url,
  an unsupported scheme and a missing or unreadable file or resource fail as a `SourceException`.
- **`JsonTable.useStreaming`** — delegates to `resolveSource` and deletes its decision spool;
  **`JsonTable.load(URI, String, JsonReaderSettings)`** — keeps its signature: not streaming →
  `loadInMemory(url)` (the old path, unchanged); streaming → `streamRows` over the url or the spool,
  collecting offsets, with a spooled spool deleted in a `finally` (transient offsets; the health
  probe validates and counts only).
- **`JsonResourceRepository`** — every constructor unchanged. Fields `streaming` and `sourcePath`
  become volatile; new finals `settings` and `streamUrl` (the url, or the spool uri). The boot
  stream reads `streamUrl` so the offsets always match the file the queries seek in. **Reload
  flip** (converged with ADR 0093): in `currentStore`, when the modification check fires and the
  source is in memory, `useStreaming(url, settings)` re-evaluates the threshold; beyond it the
  source flips to streaming (`streaming = true`, `sourcePath = file`) before the store is rebuilt.
  A streaming source skips the check (sticky) and rebuilds its offset index on modification.
- **`CsvTable.rows()`** — throws `IllegalStateException` on a non-materialised table (converged
  error contract); `materialised()` remains the guard. No other CSV main-code change: the row-count
  threshold already streams large classpath resources per query, and the reload flip of ADR 0093
  already matches the converged rule.
- **Mirror tests for equivalence** — the two modules are separate Maven modules with no shared test
  dependency, so equivalence is pinned by cross-referenced mirror tests asserting the same converged
  rules in both suites.
- **No new dependencies, no shared file touched**; spools are temporary files registered
  delete-on-exit.

## Test Strategy

- **`CsvClasspathStreamingTest`** (new, 5 tests): a classpath resource above the row threshold
  streams per query and answers correctly (first and last row, unknown id); at the threshold the
  in-memory index is kept; streamed and indexed classpath answers are identical triple by triple; an
  unparseable classpath resource above the threshold fails the boot; a missing classpath resource
  fails fast when streaming.
- **`JsonClasspathStreamingTest`** (new, 6 tests): a classpath resource above the byte threshold is
  spooled and streamed and answers correctly; at or below the threshold the in-memory index is kept;
  streamed and in-memory classpath answers are identical; an unparseable classpath resource above
  the threshold fails the boot; a missing classpath resource fails fast; reload on a classpath
  location still fails fast when streaming.
- **Reload convergence mirrors**: `CsvLargeFileTest.aFlippedSourceStaysStreamingWhenTheFileShrinksAgain`
  (new) and `JsonResourceRepositoryStreamingTest.aReloadCanFlipAnInMemorySourceToStreaming` plus
  `aFlippedSourceStaysStreamingWhenTheFileShrinksAgain` (new) pin the converged flip and its
  stickiness in both modules, cross-referencing each other and the existing CSV flip test.
- **`JsonTableTest`**: the ADR 0094 classpath limitation tests are replaced by
  `aClasspathLocationAboveTheThresholdStreams` and
  `aClasspathLocationAtOrBelowTheThresholdIsReadInMemory`; `useStreamingDecidesByTheSize` asserts
  the classpath decision both ways; five new `resolveSource` tests cover the spool (content equals
  the resource bytes), the no-spool small case, the unchanged file-based decision, and the fail-fast
  cases.
- **`CsvTableTest`**: three tests updated for the converged `rows()` contract (throws instead of an
  empty list); all other tests unchanged.
- **Recorded deviations** (pre-existing tests updated because the feature intentionally changes the
  encoded behaviour): `JsonTableTest.aClasspathLocationNeverStreams` (removed — replaced by two
  tests), the classpath assertion of `useStreamingDecidesByTheFileSize` (now `...ByTheSize`), and
  the three `CsvTableTest` rows() assertions.
- Module totals: **CSV 41 tests** (10 + 13 + 13 + 5), **JSON 74 tests** (27 + 8 + 15 + 18 + 6); the
  `-am` reactor run (model 3, application 28, csv 41, json 74) totals **146 tests**, all green.
- Command: `mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl
  spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-csv,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-json
  -am` (BUILD SUCCESS).

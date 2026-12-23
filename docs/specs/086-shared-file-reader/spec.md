# Feature 086: A shared file-reader module for the CSV and JSON sources (FR-DS-02, phase 3)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/086-shared-file-reader` (feature 086)

---

## Problem Statement

FR-DS-02 phase 3, follow-up. Feature 075 (ADR 0103) converged the CSV and JSON mirror readers on
one reading *semantics* — the same threshold boundary, the same reload rule, the same error
contract, streaming for large `classpath:` resources — but, owning no new module, could only
*mirror* that semantics as code in two separate Maven modules. ADR 0103 named the remedy explicitly:
"extracting a shared reader module is a central-integration option, not a silent gap" (decision 7).
The mirrored code has since drifted into verifiable duplication: `open`/`filePath` verbatim in
`CsvTable` and `JsonTable`; the reload machinery (negative-`reloadSeconds` refusal, `classpath:`
refusal, stat, throttle) verbatim in both repositories; `checkIri` and the `{placeholder}` pattern
with its rendering skeleton verbatim in both repositories; `deleteQuietly` three times inside the
JSON module alone; and the system-property-then-environment settings chain twice in the JSON module
(`JsonReaderSettings.resolve`, `OnDiskSubjectIndex.indexDirectory`). This feature extracts the
genuinely shared mechanism into one new shared module — the later phase ADR 0103 named — and lets
both adapters reuse it, while preserving their deliberate remaining differences (threshold units
rows vs bytes, query mechanism re-stream vs offset seeks, settings resolution) as documented
adapter-specific policies rather than duplicated mechanism code. Every wiring signature the
bootstrap uses (frozen since feature 071, ADR 0099), every error message and every error order stays
byte-for-byte identical, and the feature-071 YAML settings and the feature-079 on-disk JSON index
keep working.

## Goals

- **One shared module for the common mechanism**: a new top-level `spiegel-filereader` module
  (package `be.vlaanderen.omgeving.spiegel.filereader`) carrying the source-location and classpath
  handling, the classpath spool, the temporary-file hygiene, the reload policy, the shared error
  contract, the subject-template rendering and the settings-resolution chain — each a verbatim
  extraction of code that was duplicated.
- **Both adapters reuse it**: `CsvTable`, `JsonTable`, `CsvResourceRepository`,
  `JsonResourceRepository`, `JsonReaderSettings` and `OnDiskSubjectIndex` delegate to the shared
  classes; no duplicated mechanism remains in the adapter modules.
- **Deliberate differences preserved as documented policies**: threshold units and decision
  mechanism, query mechanism, classpath query mechanism, reload-in-streaming behaviour, settings
  resolution policy and accessor polarity stay in the adapters (ADR 0103, differences 1–6).
- **Every wiring signature unchanged** — the constructors, `CsvTable.load`, `JsonTable.load`,
  `JsonReaderSettings`, both `isStreaming()` accessors and every other public declaration the
  bootstrap uses — and the feature-071 YAML settings (`csv-max-in-memory-rows`,
  `json-stream-threshold-bytes`) and the feature-079 on-disk JSON index keep working.
- **Every error message and every error order byte-for-byte identical**, including the order in
  which coexisting faults are reported.
- **All pre-existing module tests green and unmodified**, plus shared-module unit tests and
  equivalence tests proving the extraction did not change answers.

## Non-Goals

- **Unifying the deliberate differences** (threshold units, query mechanism, classpath mechanism,
  settings resolution policy, accessor polarity): documented adapter policies, not forced
  uniformity (ADR 0103).
- **Editing the bootstrap or any other forbidden file**: the bootstrap receives the new module
  transitively through its existing dependencies on both adapters; the exact wiring central
  integration must add is reported in ADR 0114 and the feature report.
- **Moving format parsing, mapping types, triple conversion or the on-disk index format** into the
  shared module: never duplicated, and format-specific by nature.
- **Changing any error message, error order or behaviour**: the extraction is behaviour-preserving
  by construction; no pre-existing test is modified.
- **Navigation entries** (ADR index, mkdocs nav) and the architecture module list: central
  integration, per the shared-file discipline.
- **Applying the shared module to the XML/PostgreSQL/Trino readers**: out of scope; the module is
  available to them as a later phase.

## User Stories

### Story 1: One home for the common reading mechanism

**As a** maintainer of the file source adapters
**I want** the reading mechanism both mirrors share to exist once, in one module
**So that** a fix to the reload throttle, the scheme resolution or the classpath spool lands in one
place instead of two, and the next mirror adapter reuses it

**Acceptance criteria:**

- [ ] **AC-1.1** A new top-level module `spiegel-filereader` exists, registered in the root pom
  (the only root-pom change), depending only on `spiegel-model`
- [ ] **AC-1.2** The module carries seven shared classes — `SourceLocations`, `ClasspathSpool`,
  `TempFiles`, `SourceReload`, `SourceValidation`, `SubjectTemplates`, `SettingsResolution` — each
  a verbatim extraction of previously duplicated mechanism, with the adapter's name parameterised
  into the messages
- [ ] **AC-1.3** Both adapter poms depend on the module, and the adapter classes delegate to it:
  `CsvTable`/`JsonTable` (`open`, `filePath`, spool, temp files), both repositories (reload policy,
  IRI validation, template rendering), `JsonReaderSettings` and `OnDiskSubjectIndex` (settings
  chain, temp files)
- [ ] **AC-1.4** No duplicated mechanism remains: the adapter modules contain no second copy of the
  scheme resolution, reload policy, `checkIri`, placeholder pattern, `deleteQuietly` or settings
  chain

### Story 2: No bootstrap change, no behaviour change

**As a** central integrator wiring the bootstrap
**I want** every signature and behaviour the bootstrap depends on to be unchanged
**So that** no bootstrap file needs to change for this feature

**Acceptance criteria:**

- [ ] **AC-2.1** Every public and protected declaration in the touched adapter files is
  byte-identical before and after (verified mechanically): `CsvResourceRepository(URI, String,
  List, Integer, int)` and its overloads, `JsonResourceRepository(URI, String, String, List,
  Integer, JsonReaderSettings)` and its overloads, `CsvTable.load(URI, int)`,
  `CsvTable.DEFAULT_MAX_IN_MEMORY_ROWS`, `JsonTable.load(URI, String, JsonReaderSettings)`,
  `JsonReaderSettings` and its `resolve()`, both `isStreaming()` accessors, `CsvColumnMapping`,
  `JsonPointerMapping`
- [ ] **AC-2.2** The bootstrap receives `spiegel-filereader` transitively through its existing
  dependencies on `spiegel-adapter-out-csv` and `spiegel-adapter-out-json`; the exact wiring
  central integration must add (navigation entries, architecture module list, full-reactor
  verification) is reported
- [ ] **AC-2.3** The feature-071 YAML settings keep working through the unchanged constructors, and
  the feature-079 on-disk JSON index keeps working through the unchanged `JsonResourceRepository`
- [ ] **AC-2.4** Every error message is byte-for-byte identical, and coexisting faults surface in
  the same order: the negative-`reloadSeconds` check runs early (before the load) and the reload
  path resolution late (after the load), exactly where the duplicated code performed them

### Story 3: Proof that the extraction changed no answer

**As an** operator of CSV and JSON file sources
**I want** evidence that the refactored readers answer exactly what they answered before
**So that** I can roll out the shared module without re-validating every source

**Acceptance criteria:**

- [ ] **AC-3.1** All pre-existing tests stay green and unmodified: CSV 41, JSON 94
- [ ] **AC-3.2** The shared module has its own unit tests (39) pinning the extracted mechanism,
  including the exact legacy error messages and the threshold boundary of the spool
- [ ] **AC-3.3** New equivalence tests in both adapter modules prove the delegation and the answers:
  location resolution identical to the table API (including messages), spool bytes identical to the
  resolved source and the resource, rendering identical including regex-special characters and the
  container-value refusal, settings resolution identical, streamed-vs-indexed answers identical,
  and answers preserved across the in-memory → streaming reload flip
- [ ] **AC-3.4** Deviations from the pre-existing suites: none

## Technical Design

- **Module**: `spiegel-filereader` (top-level, root pom parent, registered in the root pom
  `<modules>`; the only root-pom change), package `be.vlaanderen.omgeving.spiegel.filereader`,
  dependency `spiegel-model` only (for `SourceException`). The package sits outside the adapter
  slices and outside the model/application packages, so the bootstrap's `ArchitectureTest` rules
  hold by construction. Both adapter poms gain the dependency; the bootstrap receives the module
  transitively.
- **`SourceLocations`** (static) — `filePath(URI, String sourceKind)`: plain path / `file:` →
  `Path`, `classpath:` → `null`, other schemes → `IOException("unsupported scheme for a <kind> data
  source: <scheme>")`; `open(URI, String sourceKind, ClassLoader)`: file-based →
  `Files.newInputStream`, `classpath:` → `classLoader.getResourceAsStream` (missing →
  `IOException("classpath resource not found: <resource>")`). `CsvTable.open`/`filePath` and
  `JsonTable.open`/`filePath` keep their signatures and delegate, each against its own class's class
  loader.
- **`ClasspathSpool`** (static) — `spoolAboveThreshold(URI, sourceKind, classLoader,
  thresholdBytes, tempPrefix, tempSuffix)`: buffers the resource while it may still be at or below
  the threshold (at most the threshold of raw bytes in memory); beyond it, copies the whole resource
  to a delete-on-exit temporary file and returns it; at or below, returns `null` and leaves no spool
  behind. `JsonTable.resolveSource` delegates with `"JSON"`, its own class loader,
  `"spiegel-json-spool-"` and `".json"`; the private `JsonTable.spool` moves here verbatim. CSV
  deliberately does not spool (ADR 0103, difference 3).
- **`TempFiles`** (static) — `deleteQuietly(Path)`, `deleteOnExit(Path)`; replaces the three
  `deleteQuietly` definitions in the JSON module (`JsonTable`, `JsonResourceRepository`,
  `OnDiskSubjectIndex`) and the `toFile().deleteOnExit()` call sites.
- **`SourceReload`** (stateful, volatile fields) — `checkReloadSeconds(Integer, sourceKind)`
  (negative → `SourceException("The <kind> data source has a negative reload-seconds.")`);
  constructor `(URI, Integer, sourceKind)`: resolves the reload path (`classpath:` → "Reload is not
  supported for a classpath: <kind> data source; use a file path."; `IOException` → "The <kind> data
  source has an unsupported url scheme."), takes the initial stat ("The <kind> data source could not
  be inspected.") and starts the first check interval; `isEnabled()`, `isDue(nowNanos)`
  (`now - lastCheckNanos >= reloadSeconds * 1_000_000_000L`), `markChecked(nowNanos)`, `stat()`,
  `lastModified()`, `isUnmodified(FileTime)`, `updateLastModified(FileTime)`. Both repositories
  replace the duplicated `reloadSeconds`/`reloadPath`/`lastModified`/`lastCheckNanos` fields with
  this one collaborator. **Construction order preserves the error order**: `checkReloadSeconds`
  early (before the load), `new SourceReload(...)` late (after the load / `buildStore()`), exactly
  where the duplicated code checked and resolved. `CsvResourceRepository.currentIndex()` and
  `JsonResourceRepository.reloadIfModified()` are rewritten on these primitives with identical
  control flow — including the JSON repository's double-checked locking under its fair write lock.
- **`SourceValidation`** (static) — `checkIri(value, what)`, verbatim from both repositories; the
  `checkMappingIris` loops stay in the adapters (they iterate adapter-specific mapping records).
- **`SubjectTemplates`** (static) — `placeholders(template)` (names in order of appearance) and
  `render(template, valueAt)` (the quoted `appendReplacement` skeleton; the value function must not
  return `null`). The repositories keep their package-private `render` delegates with the CSV
  absent-cell-renders-empty and JSON container-value-refusal policies as lambdas; the validation
  loops use `placeholders(...)`.
- **`SettingsResolution`** (static) — `resolve(propertyName, envName)`: first non-blank of the
  system property, then the environment variable, else `null` (the caller applies its default).
  Used by `JsonReaderSettings.resolve()` and `OnDiskSubjectIndex.indexDirectory()`; property names,
  defaults and parsing stay adapter policy. CSV deliberately keeps its module-local constant.
- **What stays in the adapters** (documented policies, ADR 0103 differences 1–6): the threshold
  units and decision mechanism (CSV row count in `CsvTable`'s collecting listener; JSON byte size in
  `JsonTable.resolveSource`), the query mechanism (`CsvReader` re-stream vs `OnDiskSubjectIndex` +
  `JsonTable.readRow` seeks), the classpath query mechanism, reload-in-streaming behaviour, the
  settings resolution policy, the accessor polarity, the format parsing, the mapping types, the
  triple conversion, the template validation rules and the on-disk index format.
- **No new external dependencies**; the enforcer's dependency-convergence rule holds (the new module
  depends only on `spiegel-model`).

## Test Strategy

- **Shared module unit tests (39, all new)**: `SourceLocationsTest` (8 — scheme resolution, message
  parameterisation, classpath reading against the given class loader, missing resource),
  `ClasspathSpoolTest` (8 — spool whole above the threshold, inclusive boundary, zero threshold,
  missing resource/url, file-based refusal, unsupported scheme, adapter name in messages),
  `TempFilesTest` (3), `SourceReloadTest` (9 — disabled policy, negative refusal with both adapter
  names, `classpath:` refusal, unsupported scheme, initial stat, zero interval, throttle window,
  modification seen and recorded, uninspectable file), `SourceValidationTest` (4 — absent, valid,
  invalid, relative IRI with exact messages), `SubjectTemplatesTest` (4 — placeholder order, render,
  regex-special characters literal, no-placeholder template), `SettingsResolutionTest` (3 —
  property wins, blank falls through, absent → `null`).
- **CSV equivalence tests (5, new `CsvSharedModuleEquivalenceTest`)**: shared location resolution
  identical to `CsvTable.filePath` including messages; shared render identical to the repository
  render (regex-special characters, absent cell); `$` in a cell value renders literally through the
  public query path on both read paths; answers preserved across the reload flip (graph equality);
  streamed and indexed answers identical (all column types, merged subjects, unknown id).
- **JSON equivalence tests (7, new `JsonSharedModuleEquivalenceTest`)**: shared location resolution
  identical to `JsonTable.filePath` including messages; shared spool bytes identical to
  `resolveSource`'s spool and to the resource bytes, and no spool at or below the threshold; shared
  render identical to the repository render plus the container-value refusal message; `$` through
  the public query path on both strategies; answers preserved across the reload flip; streamed and
  in-memory answers identical (nested pointers, IRI-valued, typed, language-tagged, merged records);
  shared settings resolution identical to `JsonReaderSettings.resolve()`.
- **All pre-existing suites green and unmodified**: CSV 41, JSON 94 (including the feature-071
  wiring-dependent behaviour and the feature-079 on-disk index tests). Module totals after the
  feature: **shared 39, CSV 46, JSON 101**; the `-am` reactor run (model 3, application 28, shared
  39, csv 46, json 101) totals **217 tests**, all green.
- **Recorded deviations**: none — no pre-existing test was updated, because the feature
  intentionally changes no encoded behaviour.
- Command: `mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl
  spiegel-filereader,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-csv,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-json
  -am` (BUILD SUCCESS; `-am` pulls in only the parent poms, model and application, as the enforcer's
  reactor-module-convergence rule requires — never the full reactor).

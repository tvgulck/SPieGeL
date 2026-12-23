# 0114. The mirror file readers share one reader module for their common mechanism, and keep their deliberate differences as adapter policies

- **Status:** Accepted (implemented in feature 086, branch `feature/086-shared-file-reader`)
- **Date:** 2026-12-23

## Context

ADR 0103 (feature 075) converged the CSV and JSON mirror readers on one reading *semantics* — the
same threshold boundary, the same reload rule, the same error contract, streaming for large
`classpath:` resources — but explicitly mirrored it as code in two separate Maven modules and named
the remedy as a later phase: *"extracting a shared reader module is a central-integration option,
not a silent gap"* (decision 7). Feature 086 is that extraction. The duplication it removes is
mechanical and verifiable: `open`/`filePath` existed verbatim in `CsvTable` and `JsonTable`; the
reload machinery (negative-`reloadSeconds` refusal, `classpath:` refusal, stat, throttle) existed
verbatim in both repositories; `checkIri` and the `{placeholder}` pattern with its rendering
skeleton existed verbatim in both repositories; `deleteQuietly` existed three times inside the JSON
module alone (`JsonTable`, `JsonResourceRepository`, `OnDiskSubjectIndex`); and the
system-property-then-environment settings chain existed twice in the JSON module
(`JsonReaderSettings.resolve`, `OnDiskSubjectIndex.indexDirectory`).

The forces at play: the hexagonal rule that outbound adapters implement the application's ports and
define their own configuration types (ADR 0028, decision 4) — the shared module may carry
*mechanism* only, never a port implementation or a configuration record; the bootstrap wiring
frozen since feature 071 (ADR 0099) — every signature the bootstrap uses must stay byte-for-byte
identical, and the feature-071 YAML settings (`csv-max-in-memory-rows`,
`json-stream-threshold-bytes`) and the feature-079 on-disk JSON index (ADR 0107) must keep working;
the shared-file discipline of this feature branch — it owns the two adapter modules, one new module
and the root pom *only to register that module*, so the module must be top-level and the bootstrap
must need no edit; the fail-fast error contract — not only the messages but also the *order* in
which coexisting faults are reported must stay identical; the architecture rules guarded by the
bootstrap's `ArchitectureTest` (model and application stay framework- and adapter-free, adapter
slices stay independent); and the wish that every existing configuration behaves byte-for-byte
identical, proven by the pre-existing suites staying green *unmodified*.

## Decision

- **A new top-level module `spiegel-filereader`** (package `be.vlaanderen.omgeving.spiegel.filereader`),
  registered in the root pom — the only change to that pom — with its parent the root pom and its
  only dependency `spiegel-model` (for `SourceException`). Both adapter poms gain the dependency;
  the bootstrap already depends on both adapters, so it receives the module **transitively** and no
  bootstrap file changes. The package sits outside the adapter slices and outside the
  model/application packages, so the `ArchitectureTest` rules are untouched by construction.
- **Seven shared classes, each a verbatim extraction of duplicated mechanism** with the adapter's
  name parameterised into the messages, so every error message stays byte-for-byte identical:
  - **`SourceLocations`** — `filePath(URI, sourceKind)` and `open(URI, sourceKind, classLoader)`:
    the scheme resolution and `classpath:` handling both tables duplicated. `CsvTable.open`,
    `CsvTable.filePath`, `JsonTable.open` and `JsonTable.filePath` keep their signatures and
    delegate, each against its own class's class loader as before.
  - **`ClasspathSpool`** — `spoolAboveThreshold(...)`: the spool mechanism `JsonTable.spool`
    introduced for feature 075, format-agnostic (buffer at most the threshold of raw bytes; beyond
    it, copy whole to a delete-on-exit temporary file). `JsonTable.resolveSource` delegates; the
    CSV adapter deliberately keeps re-streaming and never spools (ADR 0103, difference 3).
  - **`TempFiles`** — `deleteQuietly(Path)` and `deleteOnExit(Path)`: the temporary-file hygiene
    duplicated three times in the JSON module.
  - **`SourceReload`** — the reload policy both repositories duplicated, as one stateful
    collaborator: `checkReloadSeconds` (negative refusal), the constructor (reload-path resolution
    with the `classpath:` refusal, initial stat, first check interval), `isEnabled`, `isDue`,
    `markChecked`, `stat`, `lastModified`, `isUnmodified`, `updateLastModified`. Both repositories
    replace four duplicated fields with this one collaborator; what a reload *does* when the check
    fires stays adapter policy.
  - **`SourceValidation`** — `checkIri(value, what)`, verbatim from both repositories.
  - **`SubjectTemplates`** — `placeholders(template)` and `render(template, valueAt)`: the
    `{placeholder}` pattern and the quoted rendering skeleton. The per-format value policies stay
    in the adapters as lambdas: CSV renders an absent cell as the empty string, JSON resolves the
    placeholder as a JSONPointer and refuses a container value.
  - **`SettingsResolution`** — `resolve(propertyName, envName)`: the system-property-then-environment
    chain, used by `JsonReaderSettings.resolve` and `OnDiskSubjectIndex.indexDirectory`. Whether an
    adapter resolves settings externally at all stays its policy: CSV deliberately keeps its
    module-local constant plus constructor overload (ADR 0103, difference 5).
- **The error order is preserved by construction order.** `SourceReload.checkReloadSeconds` is
  called *early* in each repository constructor — where both adapters refused a negative value
  before the load — and `new SourceReload(...)` is constructed *late* — where both resolved the
  reload path and took the initial stat after the load. Coexisting faults therefore surface in
  exactly the order they did before the extraction.
- **The deliberate differences stay adapter policies, documented instead of forced** (ADR 0103,
  differences 1–6): the threshold units and decision mechanism (CSV counts data rows during the
  parse in `CsvTable`; JSON compares byte size in `JsonTable.resolveSource`), the query mechanism
  (CSV re-streams per query through `CsvReader`; JSON seeks through `OnDiskSubjectIndex` and
  `JsonTable.readRow`), the classpath query mechanism (re-stream vs spool-and-seek), reload in
  streaming mode, the settings resolution policy, and the table accessor polarity
  (`materialised()` vs `isStreaming()`). The format parsing, the mapping types, the triple
  conversion, the template validation rules and the on-disk index format were never duplicated and
  stay put. `JsonTable.sizeOf`/`pathOf` keep their local "could not be read" wrapping, and
  `OnDiskSubjectIndex.sizeOf`/`modifiedOf` keep theirs ("could not be inspected"): unifying those
  messages would parameterise the error contract into meaninglessness.
- **Every public signature is unchanged.** All public and protected declarations in the six touched
  adapter files are byte-identical before and after (verified mechanically), no pre-existing test
  was modified, and the root pom change is the module registration only.

## Consequences

- **The converged semantics of ADR 0103 now exist once as code instead of twice as mirrors.** A fix
  to the reload throttle, the scheme resolution or the classpath spool lands in one place, and the
  XML mirror (feature 057) can reuse `SourceLocations` and `SourceReload` when it gains a
  threshold-based reader — without inheriting any CSV or JSON policy.
- **Both adapters depend on `spiegel-filereader`; the bootstrap needs no edit.** Central integration
  still must: add the navigation entries (ADR index `docs/adr/README.md`, `mkdocs.yml` nav — both
  forbidden to this feature), update the module list in
  `docs/analysis/05-architecture/module-structure.md`, and run the full reactor including the
  bootstrap suite and its `ArchitectureTest` to verify the transitive wiring. Declaring
  `spiegel-filereader` explicitly in the bootstrap pom is optional (the project otherwise relies on
  transitive internal dependencies nowhere; explicit declaration is the safer house style).
- **`ClasspathSpool`, `TempFiles` and `SettingsResolution` are used by the JSON adapter only
  today.** That is deliberate: the module carries mechanism, the adapters carry policy, and CSV's
  documented policies (re-streaming classpath reads, module-local threshold constant) do not use
  them. The classes earn their place by removing real duplication inside the JSON module and by
  being the natural home for the next mirror adapter.
- **Test totals after the extraction: shared module 39 (all new), CSV 46 (41 pre-existing + 5 new
  equivalence tests), JSON 101 (94 pre-existing + 7 new equivalence tests)** — every pre-existing
  test green and unmodified. Command: `mvn -s /tmp/maven-settings-central.xml test
  -Dmaven.legacyLocalRepo=true -pl spiegel-filereader,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-csv,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-json
  -am` (BUILD SUCCESS; `-am` pulls in only the parent poms, model and application, as the enforcer's
  reactor-module-convergence rule requires). **Deviations: none** — no pre-existing test was
  updated, because the extraction intentionally changes no encoded behaviour.
- **What was not extracted, and why:** the threshold decision mechanisms (the units differ
  deliberately, ADR 0103 difference 1), the query mechanisms (difference 2), the parsing itself, the
  mapping and triple-conversion code (never duplicated), and the on-disk index format (feature
  079's own policy). Extracting any of these would have forced a uniformity ADR 0103 explicitly
  refused.

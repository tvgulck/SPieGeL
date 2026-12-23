# Feature 097: Explicit casts for temporal and uuid Trino id columns — `date`, `time`, `uuid` supported, `timestamp` and timezone variants unsupported with evidence (ADR 0125)

**Status:** Draft (per repository convention; see the implementation note at the end)
**Created:** 2026-12-23
**Branch:** `feature/097-trino-temporal-uuid-casts` (implementation); central integration on `integration/097`

---

## Problem Statement

[ADR 0104](../../adr/0104-trino-id-casts.md) (feature 076) delivered explicit, mapping-declared
casts for the **numeric** id columns of the Trino source and postponed the other types: "`date`,
`uuid` and other types are a later phase". A domain whose lakehouse table keys its rows by a
`date`, `time` or `uuid` id therefore still cannot publish it through the Trino source: the
subject-template's placeholder values are bound with `setString`, and Trino — unlike PostgreSQL —
does not implicitly compare such a column to a varchar parameter (`Cannot apply operator: date =
varchar(10)` on a real Trino 484). This feature delivers the postponed phase for the temporal and
uuid id columns, through the same mapping declaration as feature 076, module-locally, without
touching the bootstrap or any other module — and records, with evidence from a real Trino 484 and
the real trino-jdbc 484 driver, why `timestamp` and the timezone variants are **not** included.

## Goals

- A `date`, `time` or `uuid` id column declares its SQL type in the mapping, and the lookup answers
  through an explicit cast: the generated SQL compares the column to `CAST(? AS <type>)` and the
  placeholder value is validated in Java before querying.
- The binding is the one proven safe against a real Trino 484: the validated value is bound with
  `setString` and the explicit cast in the SQL performs the conversion (ADR 0125, decision 2 — the
  typed JDBC setters are unsafe or unsupported for these types).
- The mapping stays declarative and module-local: the same `TrinoIdColumnCast` record and
  `TrinoMapping.idColumnCasts` list as feature 076; every bootstrap-facing signature stays
  unchanged; existing `varchar` mappings and the numeric casts behave exactly as before —
  byte-identical SQL, probe and binding.
- Fail fast at boot: an invalid cast configuration fails the construction with a `SourceException`,
  and the boot-time probe mirrors the cast comparisons, so an incomparable column/cast pair fails
  the boot too (verified on a real Trino 484).
- A placeholder value outside the type's canonical shape is not found (the existing 404) without
  querying, like an IRI outside the template.
- Every supported and unsupported type is pinned by tests that actually ran against a real Trino
  484, with the exact commands, image, counts and evidence recorded below.

## Non-Goals

- **No new bootstrap wiring**: the generic `id-column-casts` binding and mapping introduced by
  feature 076 already pass the declared type string to the adapter. This feature adds no configuration
  records or production mappings; central integration only updates documentation, navigation and
  verification evidence.
- **No `timestamp` cast**: Trino's cast accepts only the space-separated form of a timestamp, a
  space is illegal in the resource IRI the lookup matches against, and the ISO `T` form Trino
  rejects — no IRI representation reaches the cast intact (ADR 0125, decision 5; the evidence
  matrix below). Supporting it needs an explicit IRI-form-to-literal-form mapping, a platform-level
  decision for a later phase.
- **No timezone variants** (`time with time zone`, `timestamp with time zone`): driver bindings
  broken or absent, type names incompatible with the whitespace-stripping normalisation, multiple
  aliasing textual forms (ADR 0125, decision 5).
- **No precision-qualified temporal types** (`time(3)`, `timestamp(6)`): the parameters rule admits
  parameters only on `decimal`/`numeric`.
- **No casts on mapped (non-id) columns**, no change to IRI-valued columns (feature 050), joins,
  pooling or metrics.
- **No canonical-form enforcement beyond the filter**: forms the database's cast folds or rounds
  alias (uuid case, `HH:mm` versus `HH:mm:00`, fractions beyond the column precision) — the same
  aliasing ADR 0104 accepts for numerics; templates should use canonical ids.
- **No changes** to root/module POMs, `mkdocs.yml`, `docs/adr/README.md`, existing ADRs/specs or
  open questions (repository convention: navigation and analysis updates land centrally).

## User Stories

### Story 1: Publish a Trino table with a date, time or uuid id key

**As a** domain owner whose lakehouse table keys its rows by a `date`, `time` or `uuid` id
**I want** to declare the id column's SQL type in the Trino mapping
**So that** SPieGeL answers and renders its rows through an explicit cast, without an export step
or a triple store

**Acceptance criteria:**

- [ ] **AC-1.1** A mapping may declare one cast per id column with the existing
  `TrinoIdColumnCast(column, type)` in `TrinoMapping.idColumnCasts`; the supported types are the
  numeric types of feature 076 plus `date`, `time` and `uuid`
- [ ] **AC-1.2** For an id column with a declared cast the lookup SQL is `SELECT <columns> FROM
  <table> WHERE <id column> = CAST(? AS <type>)` (uncast id columns keep their bare `?`), and the
  validated placeholder value is bound with `setString` under the cast
- [ ] **AC-1.3** A request whose IRI matches the template with a canonical id answers the mapped
  triples with the requested IRI as subject; an absent id answers `Optional.empty()`, which the web
  layer turns into the existing 404
- [ ] **AC-1.4** A placeholder value outside the declared type's canonical shape (e.g. `abc`,
  `2024-02-30`, `1-1-1-1-1`, `24:00:00`) answers `Optional.empty()` without querying
- [ ] **AC-1.5** A mapping without casts generates exactly the phase-1 SQL, probe and binding, and
  the numeric casts of feature 076 are unchanged — pinned by the pre-existing tests
- [ ] **AC-1.6** A cast for a column that is not an id column, a duplicate cast, an invalid column
  name, a missing type, a type outside the validated shape, an unsupported type (including
  `timestamp`, `time with time zone`, `timestampwithtimezone`) or parameters on a type that takes
  none (including `time(3)`) fails the construction with a `SourceException` naming the violation
- [ ] **AC-1.7** The boot-time probe mirrors the cast comparisons with `NULL` parameters, so an
  incomparable column/cast pair (verified on a real Trino 484: a `date` or `uuid` cast on a
  `varchar` column) fails the boot; without casts the probe is the phase-1 probe

## Technical Design

- **`TrinoResourceRepository`** — the supported-type list (`CAST_TYPES`) gains `date`, `time`,
  `uuid`; `parse(value, baseType)` gains one branch per new type. Each branch validates the
  canonical shape and answers the value itself (or `null` when invalid), so the existing `bind`
  dispatch sends it with `setString` and the explicit cast in the SQL performs the conversion —
  `bind`, the SQL generation (`lookupParameter`, `probeSql`) and the no-cast path are untouched.
- **Canonical shapes (first-line filter; the database's cast remains the final arbiter):**
  - `date` — pattern `\d{4}-\d{2}-\d{2}` plus `LocalDate.parse` (real calendar date, four-digit
    year). Deliberately stricter than Trino's own cast (which also accepts `1996-1-2`,
    `+1996-01-02`, `10000-01-01`): every filter-accepted form is Trino-accepted — verified form by
    form against a real Trino 484, extremes `0000-01-01`/`9999-12-31` included.
  - `time` — pattern `\d{2}:\d{2}(:\d{2}(\.\d{1,9})?)?` plus `LocalTime.parse`; the forms Trino's
    cast also accepts.
  - `uuid` — pattern `[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}`.
    `java.util.UUID.fromString` is deliberately not used: it accepts `1-1-1-1-1` and 35-character
    forms that Trino's cast rejects (`Invalid UUID string length: 9`).
- **Binding evidence (real Trino 484 + trino-jdbc 484, development experiments of 2026-12-23):**
  `setObject(UUID)`/`setObject(LocalTime)`/`setObject(OffsetDateTime)` → `Unsupported object type`;
  `setObject(OffsetTime)` → driver mangles the offset (`'12:34:56+01' is not a valid TIME
  literal`); `setTime` drops fractional seconds (lookup of `12:34:56.123` → 0 rows where the string
  binding → 1 row); `setDate`/`setTimestamp` convert through the JVM default timezone and query the
  wrong value across calendar anomalies (`America/Sao_Paulo` DST midnight gap `2018-11-04 00:00:00`
  and `Pacific/Apia` skipped day `2011-12-30`: typed setter → 0 rows, string binding under the cast
  → 1 row; the string binding answered correctly in all five timezones tested).
- **Support matrix** (the declaration fails the boot for every unsupported type):

  | Declared type | Status | Id form in the IRI | Binding | Evidence (real Trino 484) |
  |---|---|---|---|---|
  | `tinyint`…`numeric` | supported (feature 076) | as before | typed setters | pre-existing tests, green |
  | `date` | **supported (097)** | `yyyy-MM-dd` | `setString` + `CAST(? AS date)` | `aDateIdColumnWithADeclaredCastAgainstARealTrino` |
  | `time` | **supported (097)** | `HH:mm[:ss[.f…]]` | `setString` + `CAST(? AS time)` | `aTimeIdColumnWithADeclaredCastAgainstARealTrino` |
  | `uuid` | **supported (097)** | 8-4-4-4-12 hex, any case | `setString` + `CAST(? AS uuid)` | `aUuidIdColumnWithADeclaredCastAgainstARealTrino` |
  | `timestamp` | unsupported | — | — | cast accepts only the space form; space illegal in an IRI (`rdf.createIRI` throws `IllegalArgumentException`); `T` form rejected (`Value cannot be cast to timestamp: 2024-01-15T12:34:56`); REST layer passes the raw percent-encoded path |
  | `time with time zone` | unsupported | — | — | `setObject(OffsetTime)` mangles the offset; type name has spaces and the normalisation strips them → `Unknown type: timewithtimezone` |
  | `timestamp with time zone` | unsupported | — | — | `setObject(OffsetDateTime)` unsupported; `Unknown type: timestampwithtimezone` after normalisation; offset and zone-id forms alias |
  | `time(p)` / `timestamp(p)` | unsupported | — | — | parameters rule (only `decimal`/`numeric`); Trino itself accepts p = 0–12 (`time(13)` → `Unknown type`) |

## Test Strategy

- **`TrinoResourceRepositoryTest` (H2 in-memory) gains seven tests**: a `date` id with a declared
  cast yields the mapped triples and pins `… WHERE id = CAST(? AS date)` plus the mirrored probe;
  date values outside the canonical shape (`abc`, `2024-02-30`, `2024-1-15`, `15-01-2024`,
  `+10000-01-01`, empty) are not found; a `uuid` id yields the triples, pins the SQL, aliases the
  upper-case form and answers absent ids not found; uuid values outside the strict shape
  (`not-a-uuid`, `1-1-1-1-1`, 35 characters, no hyphens, empty) are not found; a `time` id yields
  the triples and pins the SQL and probe; time values outside the shape (`24:00:00`, `12:34:60`,
  `abc`, empty, and the valid-but-unmatched `12:34`) are not found; and the unsupported
  declarations (`timestamp`, `time with time zone`, `timestampwithtimezone`, `time(3)`) fail fast
  with a `SourceException` naming the violation. H2 stores a plain `TIME` at second precision, so
  the fractional-second exactness is pinned against the real Trino in the container test.
- **`TrinoContainerTest` (opt-in, `-Dspiegel.test.trino.testcontainers=true`) gains four tests
  against a real Trino 484**: a `date` id on the real `date` column `tpch.tiny.orders.orderdate`
  (lookup answers and renders, two orders sharing `1996-01-02` merge, absent/malformed/non-canonical
  ids are not found, and the same lookup **without** the cast fails with `SourceException` —
  `Cannot apply operator: date = varchar`); a `uuid` id on a memory-catalog table (canonical
  lower-case lookup renders, the upper-case IRI aliases the same row, the uuid column renders as
  its canonical lower-case text, absent and malformed ids are not found); a `time` id on a
  memory-catalog table (the fractional second `12:34:56.123` matches exactly — the case `setTime`
  would lose — `.000` and the bare seconds match no row, `00:00` aliases midnight, malformed values
  are not found); and an incomparable cast (`date`/`uuid` on a `varchar` column) fails the boot
  probe. The memory catalog ships with the same `trinodb/trino` image; the tpch connector is
  read-only.
- **Executed runs (2026-12-23, on `feature/097-trino-temporal-uuid-casts`, Docker 29.10.1):** the commands below — the default
  run skips the opt-in container tests, the opt-in run executes them against the pinned image
  `trinodb/trino:484` (digest `sha256:0d22d9d4333a49dbb3194118d9a14e6726ed90f7eb76afdfe883df90a8b6ece1`):

  ```
  # default build — container tests skipped (this host has no Artifactory access, hence the
  # offline cache settings; JAVA_HOME points at Java 21, the project target — the fmt plugin's
  # google-java-format 1.33.0 is incompatible with newer javac internals)
  JAVA_HOME=/opt/homebrew/opt/openjdk@21 mvn -o -s /private/tmp/spiegel-m2-settings.xml \
      -pl spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-trino -am test
  # → Trino module: Tests run: 76, Failures: 0, Errors: 0, Skipped: 6 — BUILD SUCCESS

  # opt-in container tests against the pinned Trino 484 image
  JAVA_HOME=/opt/homebrew/opt/openjdk@21 mvn -o -s /private/tmp/spiegel-m2-settings.xml \
      -pl spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-trino -am test \
      -Dspiegel.test.trino.testcontainers=true
  # → Trino module: Tests run: 76, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS
  #   TrinoContainerTest: Tests run: 6, Failures: 0, Errors: 0, Skipped: 0 (11.24 s)
  ```

  The 76 comprise all **65 pre-existing module tests** (green, unchanged) plus the **11 new tests**
  (7 unit + 4 container). Per class in the opt-in run: `TrinoResourceRepositoryTest` 31,
  `TrinoContainerTest` 6, `TrinoConnectionPoolTest` 10, `TrinoConnectionPoolTestOnBorrowTest` 11,
  `TrinoConnectionPoolEvictionTest` 10, `TrinoConnectionPoolMetricsTest` 5,
  `TrinoResourceRepositoryPoolTest` 3. The reactor dependencies (model, application) also built and
  tested green. On a host with repository access the plain `mvn -pl … -am test` (without `-o -s`)
  is the same build.
- **Development experiments** (scratch programs against a locally run `trinodb/trino:484` with the
  real trino-jdbc 484 driver, 2026-12-23): cast acceptance per type form by form (date/time/uuid/
  timestamp/timezone variants, extremes included), binding safety per setter in five JVM timezones,
  probe behaviour for incomparable casts, `getString` textual forms per type, and the IRI legality
  of each id form (`rdf.createIRI` rejects a space, accepts colons and the percent-encoded form).
  The findings are recorded in ADR 0125 and the matrix above; no support is asserted that these
  experiments did not demonstrate.

## Implementation note (feature 097, 2026-12-23)

The source implementation and documentation were produced on
`feature/097-trino-temporal-uuid-casts`; central integration used `integration/097` and landed on
`001-dereference-resource-as-rdf` through `ede44c6` (code and tests), `acc6a3e` (documentation) and
`db322c4` (central documentation and navigation). The source branch is a historical reference, not
the integration path.

Central verification on `integration/097` passed the Java 21 reactor with **1,215 tests, 0 failures,
0 errors and 16 skipped**, plus a strict MkDocs build. The independent opt-in Trino-module run
passed **76 tests with 0 failures, errors or skips**, including **6/6 real Trino 484 container
tests**. These central results complement the feature-branch runs above; no support is claimed for
`timestamp` or timezone variants.

The spec's own status stays **Draft** per repository convention; implementation status is tracked in
ADR 0125 (`Accepted`).

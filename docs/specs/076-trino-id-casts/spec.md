# Feature 076: Explicit casts for numeric Trino id columns (ADR 0104)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/076-trino-id-casts` (feature 076)

---

## Problem Statement

ADR 0076 (feature 049) publishes a Trino table as Linked Data with one limitation recorded in its
consequences: the subject-template's placeholder values are bound with `setString` (a varchar
parameter), and Trino — unlike PostgreSQL — does not implicitly compare a numeric column to a
varchar parameter. A numeric id column therefore needs an explicit cast, which phase 1 did not
generate; phase 1 id columns had to be string-comparable (`varchar`). A domain whose lakehouse
table keys its rows by a numeric id cannot publish it through the Trino source. This feature
delivers the cast ADR 0076 postponed, through the mapping, module-locally, without touching the
bootstrap or any other module.

## Goals

- A numeric id column declares its SQL type in the mapping, and the lookup answers through an
  explicit cast: the generated SQL compares the column to `CAST(? AS <type>)` and the placeholder
  value is bound with the matching JDBC setter instead of `setString`.
- The mapping stays declarative and module-local: the adapter's own `TrinoMapping` record gains the
  casts appended at the END (insertion-position rule) with the new module-local `TrinoIdColumnCast`
  record; every bootstrap-facing signature stays unchanged, and existing `varchar` mappings behave
  exactly as before — byte-identical SQL, probe and binding.
- Fail fast at boot: an invalid cast configuration fails the construction with a `SourceException`,
  and the boot-time probe mirrors the cast comparisons, so a type the database rejects fails the
  boot too.
- A placeholder value that cannot have the declared type is not found (the existing 404) without
  querying, like an IRI outside the template.

## Non-Goals

- **No bootstrap wiring**: `DataSourceProperties`, `ApplicationConfig`, `ConfigurationValidator`
  and `application.yml` are centrally owned and untouched; mapping a YAML `id-column-casts` group
  onto the adapter's records is central integration (see the consequences of ADR 0104).
- **No casts beyond the numeric types**: `tinyint`, `smallint`, `integer`, `bigint`, `real`,
  `double`, `decimal(p,s)`, `numeric(p,s)` only; `date`, `uuid` and other types are a later phase.
- **No casts on mapped (non-id) columns**: the cast belongs to the id columns of the lookup (the
  subject-template placeholders); the column-to-predicate mapping (`TrinoColumnMapping`) is
  untouched.
- **No change to IRI-valued columns** (feature 050), joins, pooling or metrics: those features and
  the later phases of ADR 0076 stand as they are.
- **No canonical-form enforcement**: forms that denote the same number alias (`…/id/01` answers the
  row of `1`, with the requested IRI as subject); templates should use canonical ids.

## User Stories

### Story 1: Publish a Trino table with a numeric id key

**As a** domain owner whose lakehouse table keys its rows by a numeric id
**I want** to declare the id column's SQL type in the Trino mapping
**So that** SPieGeL answers and renders its rows through an explicit cast, without an export step or
a triple store

**Acceptance criteria:**

- [ ] **AC-1.1** A mapping may declare one cast per id column — `TrinoIdColumnCast(column, type)` in
  `TrinoMapping.idColumnCasts`, appended at the END of the record; the three-argument
  `TrinoMapping` constructor keeps working and declares no casts
- [ ] **AC-1.2** For an id column with a declared cast the lookup SQL is `SELECT <columns> FROM
  <table> WHERE <id column> = CAST(? AS <type>)` (one comparison per placeholder, combined with
  `AND`; uncast id columns keep their bare `?`), and the placeholder value is bound with the
  matching JDBC setter instead of `setString`
- [ ] **AC-1.3** A request whose IRI matches the template with a numeric id answers the mapped
  triples — plain, typed or language-tagged — with the requested IRI as subject; an absent id
  answers `Optional.empty()`, which the web layer turns into the existing 404
- [ ] **AC-1.4** A placeholder value that cannot have the declared type (e.g. `abc` or `1.5` for a
  `bigint` id) answers `Optional.empty()` without querying
- [ ] **AC-1.5** A mapping without casts generates exactly the phase-1 SQL, probe and binding
- [ ] **AC-1.6** A cast for a column that is not an id column of the subject-template, a duplicate
  cast, an invalid column name, a missing type, a type outside the validated shape, an unsupported
  type, or parameters on a type that takes none fails the construction with a `SourceException`
- [ ] **AC-1.7** When at least one cast is declared, the boot-time probe mirrors the cast
  comparisons with `NULL` parameters, so a type the database does not know, or a column the cast
  cannot be compared with, fails the boot; without casts the probe is the phase-1 probe

## Technical Design

- **`TrinoIdColumnCast(String column, String type)`** — a new module-local record in
  `…adapter.out.trino.repository` (ADR 0028, decision 4): the id column (a subject-template
  placeholder) and its SQL type name.
- **`TrinoMapping`** — gains `List<TrinoIdColumnCast> idColumnCasts` appended at the END of the
  record; the compact constructor defaults `null` to `List.of()`; the three-argument constructor is
  kept as an overload delegating with no casts, so the bootstrap wiring of feature 049 compiles and
  behaves unchanged.
- **`TrinoResourceRepository`**:
  - validates the casts at construction (`validateCasts`, `validatedType`): membership of the id
    columns, no duplicates, identifier shape, the type shape (`SQL_TYPE` pattern: a single word
    with an optional parenthesised list of numeric parameters), the supported-type list
    (`CAST_TYPES`), and parameters only on `decimal`/`numeric`; the type is inlined into the SQL
    only normalised (lowercase, whitespace stripped), built from validated parts;
  - generates the lookup SQL with `CAST(? AS <type>)` per cast id column (`lookupParameter`), the
    bare `?` otherwise;
  - generates the boot-time probe with `CAST(NULL AS <type>)` comparisons when casts are declared,
    and the exact phase-1 probe otherwise (`probeSql`);
  - parses each placeholder value to the declared type's Java type before querying (`parse`),
    answering `Optional.empty()` when the value cannot have that type, and binds with the matching
    JDBC setter (`bind`);
  - exposes `selectSql()` and `probeSql()` package-privately, so the module's tests pin the
    generated SQL.
- **Supported types and bindings**: `tinyint` → `setByte`, `smallint` → `setShort`, `integer` →
  `setInt`, `bigint` → `setLong`, `real` → `setFloat`, `double` → `setDouble`, `decimal`/`numeric`
  → `setBigDecimal`; a non-finite `real`/`double` value (NaN, Infinity) has no row to match.
- **Verification against a real Trino 484** (executed during development on 2026-12-23 against a
  locally run server reading `tpch.tiny.nation`, with the real repository class): the bare `= ?`
  with `setString` fails (`Cannot apply operator: bigint = varchar(1)`); `CAST(? AS bigint)` with
  `setLong` answers the lookup and renders the triples; absent and malformed ids answer not found;
  the mirrored probe fails the boot for `decimal(100,2)` and for a `bigint` cast on a `varchar`
  column; `varchar` mappings generate byte-identical SQL and behave as before; `…/id/01` and
  `…/id/+1` alias the row of `1`. Docker was unavailable, so the opt-in Testcontainers scenario was
  not executed in this environment.

## Test Strategy

- `TrinoResourceRepositoryTest` (H2 in-memory) gains seven tests: a numeric id with a declared
  `bigint` cast yields the mapped triples (typed `xsd:integer` id, language-tagged label) with
  absent ids not found; values that cannot have the declared type (`abc`, `1.5`, empty) are not
  found; the generated SQL pins `… WHERE id = CAST(? AS bigint)` and the probe pins `… WHERE id =
  CAST(NULL AS bigint) AND 1 = 0`; a mapping without casts pins the exact phase-1 SQL and probe; a
  two-placeholder template casts only its own id column; a `DECIMAL(10, 2)` declaration looks up a
  `decimal` id and pins the normalised `decimal(10,2)` in the SQL; and seven invalid cast
  configurations fail fast with a `SourceException` naming the violation.
- `TrinoContainerTest` (opt-in, `-Dspiegel.test.trino.testcontainers=true`, skipped without Docker)
  gains `aNumericIdColumnWithADeclaredCastAgainstARealTrino` over `tpch.tiny.nation` (the `bigint`
  `nationkey` column): the lookup answers and renders, and absent and malformed ids are not found.
  Not executed in this environment (Docker unavailable); the equivalent scenario was executed
  against a locally run Trino 484 and passed.
- All pre-existing module tests stay green: the module run reports **54 tests, 0 failures, 0
  errors, 2 skipped** (the two opt-in container tests), `BUILD SUCCESS`.
- The bootstrap compiles unchanged against the extended record (a compile-only check with the
  formatter skipped; no bootstrap test was run, per the shared-file discipline).

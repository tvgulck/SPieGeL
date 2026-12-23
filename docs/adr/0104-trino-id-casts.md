# 0104. A numeric Trino id column declares an explicit cast in the mapping

- **Status:** Accepted (implemented in feature 076, branch `feature/076-trino-id-casts`)
- **Date:** 2026-12-23

## Context

[ADR 0076](0076-trino-source.md) publishes a Trino table as Linked Data with one limitation
recorded in its consequences: the subject-template's placeholder values are bound with `setString`
(a varchar parameter), and Trino — unlike PostgreSQL — does not implicitly compare a numeric column
to a varchar parameter, so a numeric id column needs an explicit cast that phase 1 did not
generate. Phase 1 id columns were therefore string-comparable columns (`varchar`). The limitation
is real, and was verified against a real Trino 484 during the development of this feature: a lookup
`WHERE nationkey = ?` with the value bound by `setString` fails with `Cannot apply operator: bigint
= varchar(1)`. A domain whose lakehouse table keys its rows by a numeric id (`bigint` keys,
`decimal` codes) could not publish it through the Trino source at all.

The forces at play: the mapping stays declarative and module-local (ADR 0028, decision 4 — the
adapter declares its own configuration records, and the bootstrap maps to them); new configuration
is appended at the END of the records (the insertion-position rule); every public signature the
bootstrap uses stays unchanged (it wires the three-argument `TrinoMapping` constructor of feature
049 and the six-argument repository constructor of feature 071, ADR 0099); existing `varchar`
mappings behave exactly as before, down to the generated SQL; a misconfiguration fails the boot,
not the first request; and the scope stays at the cast — IRI-valued columns (feature 050), joins
and the other later phases of ADR 0076 are not reopened.

## Decision

1. **The mapping declares the cast, appended at the END.** The adapter's own `TrinoMapping` record
   gains a fourth component `idColumnCasts`, a list of the new module-local record
   `TrinoIdColumnCast(String column, String type)`: `column` is one of the `{column}` placeholders
   of the subject-template — an id column of the lookup, not an arbitrary mapped column, so
   `TrinoColumnMapping` is untouched — and `type` is the SQL type name of the column, e.g. `bigint`
   or `decimal(10,2)`. The three-argument `TrinoMapping` constructor is kept as an overload that
   declares no casts, so the bootstrap wiring of feature 049 compiles and behaves unchanged.
2. **One declaration, two effects.** For an id column with a declared cast the lookup SQL compares
   the column to `CAST(? AS <type>)` instead of a bare `?`, and the placeholder value is bound with
   the matching JDBC setter (`setLong` for `bigint`, `setInt` for `integer`, `setBigDecimal` for
   `decimal`, …) instead of `setString` — a numeric id is no longer bound as varchar. Both effects
   were verified against a real Trino 484: the explicit cast answers the lookup where the bare
   varchar comparison fails. Without a declared cast the generated SQL and the binding are
   byte-identical to phase 1. The supported types are the numeric ones — `tinyint`, `smallint`,
   `integer`, `bigint`, `real`, `double`, `decimal(p,s)`, `numeric(p,s)`; other types (`date`,
   `uuid`, …) are a later phase.
3. **Fail fast at boot.** The constructor refuses a cast for a column that is not an id column of
   the subject-template, a duplicate cast, an invalid column name, a missing type, a type outside
   the validated shape (a single word with an optional parenthesised list of numeric parameters),
   an unsupported type, and parameters on a type that takes none. The type is inlined into the SQL
   only in normalised form (lowercase, whitespace stripped), built from validated parts — trusted
   configuration, no injection, like the table and column names of ADR 0076. When at least one cast
   is declared, the boot-time probe mirrors each cast comparison with a `NULL` parameter
   (`WHERE <column> = CAST(NULL AS <type>) … AND 1 = 0`), so a type the database does not know, or a
   column the cast cannot be compared with, fails the boot; without casts the probe is exactly the
   phase-1 probe. Both probe failures were verified against a real Trino 484 (`decimal(100,2)`, and
   a `bigint` cast on a `varchar` column).
4. **A value that cannot have the declared type is not found.** A placeholder value that does not
   parse as the declared type matches no row, so the repository answers `Optional.empty()` without
   querying — the same 404 as an IRI outside the template, not a query failure. The Java parse is a
   first-line filter; the database's own cast remains the final arbiter, and a value the parse
   accepts but the database rejects (say, an overflow beyond the column's type) still surfaces as a
   `SourceException`, like any other query failure.

## Consequences

- A domain publishes a Trino table with a **numeric id key** by configuration alone: declare the
  cast in the mapping and the lookup answers and renders like any `varchar` id — no export step, no
  triple store.
- **Existing `varchar` mappings are untouched**: the same generated SQL, the same probe, the same
  `setString` binding, pinned by a test that asserts the exact phase-1 SQL.
- **Central integration subsequently added the bootstrap mapping.** The original module-local
  decision did not include YAML wiring. Commit `c7cadd2` added `DataSourceProperties.TrinoMapping.idColumnCasts`,
  its mapping in `ApplicationConfig.trinoRepository`, validation and `ApplicationConfigTrinoCastTest`.
  The generic type string is passed to the adapter, which validates the supported types at boot;
  ADR 0125 extends the same path to `date`, `time` and `uuid`.
- **Numeric comparison aliases forms that denote the same number**: `…/id/01` and `…/id/+1` answer
  the row of `1`, with the requested IRI as the subject of the description (verified against a real
  Trino 484). Templates should use the canonical form of the id; a canonical-form check is a later
  phase if aliasing ever proves a problem.
- The opt-in `TrinoContainerTest` gains a numeric-id scenario for Docker-enabled builds. Docker was
  unavailable in the development environment, so the same scenario was executed against a locally
  run Trino 484 with the real repository class and passed (2026-12-23); the default build still
  never starts a container.
- IRI-valued columns (feature 050), joins, pooling, metrics and the other later phases of ADR 0076
  are unchanged: this decision touches only the id lookup of the Trino source.

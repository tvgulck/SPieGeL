# 0125. A temporal or uuid Trino id column declares an explicit cast in the mapping, bound as a string under that cast

- **Status:** Accepted (implemented in feature 097; central integration on `integration/097` into `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-23

## Context

[ADR 0104](0104-trino-id-casts.md) (feature 076) delivered explicit, mapping-declared casts for the
**numeric** id columns of the Trino source and explicitly postponed the other types: "other types
(`date`, `uuid`, …) are a later phase". This ADR is that phase for the temporal and uuid id
columns. The forces are the ones ADR 0104 already weighed — the mapping stays declarative and
module-local (ADR 0028, decision 4), new configuration is appended at the END of the records (the
insertion-position rule), every public signature the bootstrap uses stays unchanged, existing
`varchar` mappings and the numeric casts behave exactly as before down to the generated SQL, a
misconfiguration fails the boot and not the first request, and the scope stays at the id lookup of
the Trino source — plus two forces that only the real database and the real driver could settle:

- **The binding must be proven, not assumed.** ADR 0104 bound numeric values with the matching
  JDBC setter (`setLong`, …). For temporal and uuid values the obvious analogues — `setDate`,
  `setTime`, `setTimestamp`, `setObject` — were verified against a real Trino 484 with the real
  trino-jdbc 484 driver during the development of this feature, and they are **unsafe or
  unsupported** (decision 2 records the evidence).
- **The id value travels inside a resource IRI.** The placeholder value is extracted from the
  requested IRI and the subject of the answer is that same IRI, so the id's textual form must be
  legal in an IRI and must survive the web layer, which hands the adapter the raw, percent-encoded
  request path. This constraint decides which types can be supported at all (decision 6).

## Decision

1. **The mapping declares the cast, exactly as in ADR 0104.** The supported cast types of
   `TrinoResourceRepository` gain `date`, `time` and `uuid` next to the numeric types of feature
   076; the declaration is the same `TrinoIdColumnCast(column, type)` record in
   `TrinoMapping.idColumnCasts`, appended at the END. One declaration, two effects: the lookup SQL
   compares the column to `CAST(? AS <type>)` instead of a bare `?`, and the placeholder value is
   validated in Java before querying. A bare `= ?` with `setString` fails on a real Trino 484 for
   these types too (`Cannot apply operator: date = varchar(10)`, `uuid = varchar(36)`,
   `time(3) = varchar(8)`), so the cast is necessary, not cosmetic.
2. **The validated value is bound with `setString` under the explicit cast — the typed JDBC
   setters were verified against a real Trino 484 to be unsafe or unsupported for these types:**
   - `setObject(java.util.UUID)` and `setObject(java.time.LocalTime)` are rejected by the driver
     (`Unsupported object type`); `setObject(OffsetTime)` mangles the offset (`'12:34:56+01' is not
     a valid TIME literal`); `setObject(OffsetDateTime)`/`setObject(ZonedDateTime)` are rejected.
   - `setTime` drops fractional seconds (`Time.valueOf` truncates nanos): a lookup of
     `12:34:56.123` bound through `setTime` matched no row where the string binding under the cast
     matched the row exactly.
   - `setDate` and `setTimestamp` convert through the JVM's default timezone and query the **wrong
     value** across calendar anomalies: with `user.timezone=America/Sao_Paulo` a lookup of
     `2018-11-04 00:00:00` (a daylight-saving midnight gap) bound through `setTimestamp` matched no
     row where the string binding matched; with `user.timezone=Pacific/Apia` a lookup of
     `2011-12-30` (the skipped dateline day) bound through `setDate` matched no row where the
     string binding matched. The string binding under the cast answered correctly in all five
     timezones tested (Europe/Brussels, America/Sao_Paulo, Pacific/Apia, America/New_York,
     Pacific/Kiritimati), because the database parses the canonical text itself and no
     timezone conversion happens anywhere.
   The numeric casts of feature 076 keep their typed setters; this decision changes nothing about
   them.
3. **Each supported type validates its canonical shape in Java before querying** (the first-line
   filter of ADR 0104, decision 4; the database's own cast remains the final arbiter):
   - `date`: the zero-padded ISO form `yyyy-MM-dd` with a four-digit year, checked with
     `LocalDate.parse`. Trino's own cast accepts more forms (unpadded fields, surrounding
     whitespace, signed or wider years); the filter deliberately accepts only the canonical form,
     so every value it accepts is also accepted by the database's cast — verified form by form
     against a real Trino 484, extremes included (`0000-01-01`, `9999-12-31`).
   - `time`: `HH:mm` with optional seconds and up to nine fractional digits, checked with
     `LocalTime.parse` — the forms Trino's cast also accepts.
   - `uuid`: the hyphenated 8-4-4-4-12 hexadecimal form, upper or lower case, checked with a
     strict pattern. `java.util.UUID.fromString` is deliberately **not** used: it accepts shortened
     forms such as `1-1-1-1-1` and 35-character forms that Trino's cast rejects
     (`Invalid UUID string length: 9`), which would surface as a query failure instead of a
     not-found.
   A value outside the canonical shape answers `Optional.empty()` without querying — the same 404
   as an IRI outside the template, not a query failure.
4. **Fail fast at boot, as in ADR 0104.** The constructor refuses a cast for a column that is not
   an id column, a duplicate, an invalid name, a missing type, a type outside the validated
   single-word shape, an unsupported type, and parameters on a type that takes none (only
   `decimal`/`numeric` take parameters). The boot-time probe mirrors each cast comparison with a
   `NULL` parameter; verified against a real Trino 484, a `date` or `uuid` cast on a `varchar`
   column fails the probe (`Cannot apply operator: varchar = date` / `varchar = uuid`), so an
   incomparable declaration stops the boot.
5. **The supported set is exactly the numeric types of feature 076 plus `date`, `time` and
   `uuid`.** Everything else stays unsupported, with the evidence recorded rather than worked
   around:
   - **`timestamp` is not supported yet.** Trino's cast accepts only the space-separated form
     (`2024-01-15 12:34:56`) and rejects the ISO `T` form (`Value cannot be cast to timestamp:
     2024-01-15T12:34:56`). A space is illegal in a resource IRI — the repository renders the
     subject with `rdf.createIRI(uri)`, which throws `IllegalArgumentException` on a space — and
     the REST layer hands the adapter the raw, percent-encoded request path, so an encoded space
     arrives as `%20`, which no cast accepts. No IRI representation of a timestamp id reaches
     Trino's cast intact; supporting it needs an explicit IRI-form-to-literal-form mapping, a
     platform-level decision for a later phase, not a workaround inside this adapter.
   - **`time with time zone` and `timestamp with time zone` are not supported.** The driver
     bindings are broken or absent (decision 2), the type names carry spaces while the
     normalisation that inlines a declared type strips all whitespace — `CAST(NULL AS
     timestampwithtimezone)` fails on a real Trino 484 with `Unknown type: timestampwithtimezone` —
     and the accepted textual forms (offset form, zone-id form) alias one instant.
   - **Precision-qualified temporal types (`time(3)`, `timestamp(6)`) are not supported.** The
     parameters rule of ADR 0104 admits parameters only on `decimal`/`numeric`. (Trino itself
     accepts precisions 0–12; `time(13)` fails with `Unknown type: time(13)`.)
6. **Aliasing follows the database's cast semantics, as ADR 0104 accepted for numerics.** The
   upper-case and lower-case forms of a uuid id answer the same row (Trino's cast folds case); the
   `HH:mm` form of a time id aliases `HH:mm:00`; fractions beyond the column's precision round
   (Trino casts `23:59:59.999999999` to `time(3)` as `00:00:00.000`). Templates should use the
   canonical form of the id.

## Consequences

- A domain publishes a Trino table keyed by a **`date`, `time` or `uuid` id** by configuration
  alone: declare the cast in the mapping and the lookup answers and renders like any `varchar` id
  — no export step, no triple store.
- **Existing mappings are untouched**: the same generated SQL, probe and binding for `varchar` ids
  and for the numeric casts of feature 076, pinned by the pre-existing tests, which all stay green.
- **The existing generic bootstrap wiring carries the new types.** `DataSourceProperties.TrinoMapping.idColumnCasts`
  and `ApplicationConfig.trinoRepository` already map the `id-column-casts` group without restricting
  type names to the numeric types of feature 076 (central integration commit `c7cadd2`). A YAML
  deployment can therefore declare `date`, `time` and `uuid`; the adapter validates the supported
  type at boot. No additional production wiring was needed for this feature. Navigation for this ADR
  and spec 097 is added by central integration.
- **Verification was executed against a real Trino 484**, not only designed: the opt-in
  `TrinoContainerTest` ran with `-Dspiegel.test.trino.testcontainers=true` against the pinned
  image `trinodb/trino:484` (digest `sha256:0d22d9d4333a…`) on 2026-12-23 — 6 of 6 container tests
  green, including the four new temporal/uuid scenarios (a `date` id on `tpch.tiny.orders`
  `orderdate`, `uuid` and `time` ids on memory-catalog tables, and the incomparable-cast boot
  probe) — and the full module run reports **76 tests, 0 failures, 0 errors** (65 pre-existing
  tests included). The binding evidence of decision 2 was established with the real trino-jdbc 484
  driver against a locally run Trino 484 in five JVM timezones; spec 097 records the exact
  commands, counts and the full support matrix.
- IRI-valued columns (feature 050), joins, pooling, metrics and the other later phases of ADR 0076
  are unchanged: this decision touches only the id lookup of the Trino source.

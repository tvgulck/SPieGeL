# 0077. IRI-valued columns and reload without restart for the file sources

- **Status:** Accepted (implemented in feature 050, branch `feature/050-file-iri-reload`)
- **Date:** 2026-12-23

## Context

FR-DS-02 phase 2. The CSV source (feature 043, ADR 0070) and the JSON source (feature 045, ADR
0072) deliberately kept phase 1 literal-only and read-once-at-boot; the PostgreSQL source
(feature 046, ADR 0073) shares the CSV `ColumnMapping` record. Two limits of that choice now
bite: a column or pointer that holds a **reference to another resource** is published as dead
literal text instead of a Linked Data link, and fixing a typo in the extract on disk requires a
**restart**. The forces at play: the hexagonal rule that outbound adapters define their own
configuration types (ADR 0028, decision 4); the insertion-position rule that new components are
appended at the END of the records; the fail-fast-at-boot philosophy of the file sources; and the
wish to keep the phase-1 default behaviour byte-for-byte identical for every existing
configuration.

## Decision

- An optional **`iri` flag** (boolean, default `false`) is **appended at the END** of the shared
  **`ColumnMapping`** record (used by the `csv` and `postgresql` kinds), of **`PointerMapping`**
  (json), and of the adapter-side **`CsvColumnMapping`**, **`JsonPointerMapping`** and
  **`PostgresqlColumnMapping`** records; `ApplicationConfig` maps it through (ADR 0028, decision
  4). When `true`, a **non-blank** value becomes a triple whose **object is an IRI resource** —
  the value treated as an **absolute IRI as-is**, no resolution, no data-value validation beyond
  blank-skipping; a blank value yields no triple. `datatype` and `language` are ignored on an
  `iri` mapping (an IRI object has neither). When absent or `false`, the phase-1 literal behaviour
  is unchanged.
- **Fail fast at boot on a clearly invalid IRI in the mapping configuration itself**: the csv,
  json and postgresql repositories validate every mapping's **predicate** and **datatype** at
  construction — `new URI(value)` must parse and be **absolute** (have a scheme) — and throw a
  `SourceException` naming the offending value otherwise. These are the only IRIs the
  configuration carries; the data values are deliberately not validated (they are data, not
  configuration, and are treated as-is).
- An optional **`reloadSeconds`** (`Integer`, `null` = disabled) is **appended at the END** of
  **`DataSourceProperties`**; all 8-argument call sites are swept to 9. When set for a `csv` or
  `json` source with a **file-based** `url`, a query **stats the file** — at most once every
  `reloadSeconds` seconds, `0` meaning every query — and **re-reads and re-indexes** it through
  the existing `CsvTable.load` / `JsonTable.load` when its **modification time changed**, so edits
  appear without a restart. **`null` preserves read-once-at-boot exactly**: no stat, no reload,
  the phase-1 behaviour. The check is **throttled on query**, not a background thread or a
  file-system watcher: `reloadSeconds` is the minimum interval between modification checks, which
  is what gives the setting its meaning beyond an on/off switch.
- **Reload requires a file to stat**: a `classpath:` location has no modification time, so
  configuring reload on one **fails fast at boot** (`SourceException`), as does a negative
  `reloadSeconds`. For `sparql` and `postgresql` sources the setting is meaningless (no file) and
  ignored. A reload that fails — the file deleted or unparseable at that moment — propagates as a
  `SourceException` for that query and is **retried on the next check**; the last good index is
  not served stale silently.
- The scheme resolution of `CsvTable.open` / `JsonTable.open` is factored into a public static
  **`filePath(URI)`** (plain path or `file:` URL → `Path`; `classpath:` → `null`; any other scheme
  refused), so the reload check **stats exactly the file the reader reads**. The index, the
  modification time and the last-check time live in `volatile` fields; the existing constructors
  are kept as delegates with `reloadSeconds = null`, so no existing call site changes behaviour.
- **No new dependencies and no validator changes**: `ConfigurationValidator` reads the records but
  constructs none, so only test call sites needed sweeping. All canonical constructor call sites
  of the five mapping records and of `DataSourceProperties` are swept repo-wide, tests included
  (`false` / `null` appended at the END, per the insertion-position rule).

## Consequences

- A domain publishes **real links** from its CSV, JSON or PostgreSQL extract by configuration
  alone (`iri: true` on the mapping), and operations edits the extract in place with
  `reload-seconds` set — no restart, no export step, no triple store.
- **Every existing configuration behaves exactly as before**: the defaults (`iri` absent,
  `reload-seconds` absent) reproduce phase 1 byte-for-byte, and the whole pre-existing suite stays
  green unchanged.
- **The boot now rejects more misconfiguration**: a predicate or datatype that is not a valid
  absolute IRI stops the boot in the csv, json and postgresql repositories. Trusted configuration
  was already fail-fast (unknown columns, bad pointers); this extends the same philosophy to the
  IRIs in the mapping.
- **Reload is eventually consistent by design**: within the check interval the boot content keeps
  being served, and a failed reload fails the query loudly instead of serving stale data silently.
  A watcher thread, push reload, relative-IRI resolution and reload for `classpath:` locations
  are explicitly later phases, not silent gaps.
- The modification check is a cheap `stat` per interval on the query path; for the small
  read-only extracts these sources target, that is negligible next to parsing the file on an
  actual change.

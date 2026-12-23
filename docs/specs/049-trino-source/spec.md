# Feature 049: A Trino table as a Linked Data source (FR-DS-02, phase 1)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/049-trino-source` (feature 049)

---

## Problem Statement

FR-DS-02: next to SPARQL endpoints, CSV files (feature 043), JSON files (feature 045) and
PostgreSQL tables (feature 046), SPieGeL can publish a **read-only Trino table** as Linked Data
through a declarative column-to-predicate mapping. Many domains keep their source of truth in a
lakehouse that is queried through Trino (the distributed SQL engine over object storage and
connectors); forcing such a domain to export a CSV file or load a triple store just to publish
Linked Data adds a moving part SPieGeL does not need. Phase 1 deliberately stays small, mirroring
feature 046: **single-table, read-only, plain JDBC, no ORM, no connection pooling beyond the
`DriverManager` default**.

## Goals

- A new data source **kind `trino`** under `spiegel.data-sources`, with:
  - `url`: a **JDBC URL**, e.g. `jdbc:trino://trino.example.org:8080/mycatalog`;
  - `credential-key`: the existing credential mechanism (ADR 0028, decision 6) — the resolved
    `username:password` secret supplies the JDBC user and password;
  - `trino-mapping`: one group, **appended at the END** of `DataSourceProperties` (after
    `postgresqlMapping`) per the insertion-position rule, with a **`table`** name (usually fully
    qualified `catalog.schema.table`), a **`subject-template`** (e.g.
    `https://example.org/id/{code}`, `{column}` placeholders holding the row's column values) and a
    list of **column-to-predicate mappings** reusing the shared `ColumnMapping` record, each with a
    `column`, a `predicate` and an optional `datatype` **or** `language` (never both).
- A new **`ResourceRepository` implementation** in a new module `spiegel-adapter-out-trino`
  (mirroring `spiegel-adapter-out-postgresql`), using **plain JDBC** (`java.sql`) with
  `SELECT ... WHERE <id column> = ?` — one `= ?` per subject-template placeholder, combined with
  `AND`. No ORM.
- **Wiring** in `ApplicationConfig`, `ConfigurationValidator` and `DataSourceHealthIndicator`,
  plus a commented `application.yml` example. Booting without a `trino` data source stays
  unchanged.
- An **unknown id yields not found**: the repository answers `Optional.empty()`, which the existing
  web layer turns into the usual 404.
- **Fail fast**: an unreachable database, an unknown table or an unknown column fails the **boot**
  (a probe query at construction), not the first request.

## Non-Goals

- **Single table only**: one mapping reads one table; joins, views across tables and spreading one
  logical resource over several tables are later phases.
- **Read-only**: no writes, no DDL beyond the boot-time probe query; the database stays the source
  of truth and SPieGeL never modifies it.
- **No connection pooling**: every query opens and closes its own `DriverManager` connection; a
  pooled `DataSource` is a later phase.
- **IRI-valued columns**: a column value always becomes a **literal** (plain, typed or
  language-tagged), never an IRI resource — same literal-only mapping as the CSV and PostgreSQL
  sources.
- **Numeric id columns without casts**: the placeholder values are bound with `setString` (a
  varchar parameter). Trino — unlike PostgreSQL — does not implicitly compare a numeric column to
  a varchar parameter, so a numeric id column would need an explicit cast that phase 1 does not
  generate; phase 1 id columns are string-comparable columns (e.g. `varchar`).
- **Trino behind the other ports**: the SPARQL query port bindings, the search ports and the
  dataset's SPARQL access point remain SPARQL-only; a `trino` source is ignored by them.
- **Per-endpoint data-source routing**: like features 001, 043 and 046, the repository is built
  from the tenant's **default data source**.
- **Per-access-level JDBC credentials**: phase 1 uses the data source's single `credential-key`;
  `level-credential-keys` apply to the SPARQL sources only.
- **Trino authentication mechanisms beyond user/password**: JWT, OAuth2, Kerberos and certificate
  authentication are not covered; the `username:password` secret maps to the JDBC `user` and
  `password` properties only. The driver's optional OpenTelemetry tracing is not enabled.

## User Stories

### Story 1: Publish a Trino table as Linked Data

**As a** domain owner whose read-only data lives in a lakehouse queried through Trino
**I want** to declare it as a data source with a column-to-predicate mapping
**So that** SPieGeL publishes its rows as dereferenceable Linked Data without a triple store or an
export step

**Acceptance criteria:**

- [ ] **AC-1.1** A data source with `kind: trino` is accepted by the configuration validator;
  any other unknown kind is still refused, and the supported-kinds message names `trino`
- [ ] **AC-1.2** A `trino` data source requires a `trino-mapping` with a non-blank `table`, a
  non-blank `subject-template` and at least one column mapping; each column mapping requires a
  `column` and a `predicate`; `datatype` and `language` are mutually exclusive — violations fail
  the boot with a named violation
- [ ] **AC-1.3** The `subject-template`'s `{column}` placeholders are replaced by the row's column
  values and double as the id columns of the lookup: a request whose resource IRI matches the
  template runs `SELECT <columns> FROM <table> WHERE <id column> = ?` (one per placeholder, with
  `AND`); an IRI that does not match the template is not found without querying
- [ ] **AC-1.4** Every non-null, non-empty value of a mapped column becomes a literal triple with
  the configured predicate — plain, typed with `datatype`, or language-tagged with `language`; a
  NULL or empty value produces no triple
- [ ] **AC-1.5** Several rows that match the same id merge their triples into one description
- [ ] **AC-1.6** When `GET /doc/…` (or `/id/…`) requests a resource whose IRI the template matches
  and a row answers Then the description contains the mapped triples; when no row answers Then the
  answer is the existing 404 problem
- [ ] **AC-1.7** An unreachable database, an unknown table or an unknown column fails the boot with
  a `SourceException` (probe query at construction)
- [ ] **AC-1.8** The health indicator reports a `trino` source `UP` when a JDBC connection answers
  `SELECT 1` and `DOWN` otherwise, named in the details like every other source
- [ ] **AC-1.9** The JDBC user and password come from the `credential-key` secret
  (`username:password`); without a key the connection opens with no credentials

## Technical Design

- **`DataSourceProperties`** (bootstrap config) gains one component **`trinoMapping`** appended at
  the **END** of the record (after `postgresqlMapping`, insertion-position rule), of the new nested
  type **`TrinoMapping(String table, String subjectTemplate, List<ColumnMapping> columns)`**; the
  existing nested **`ColumnMapping(String column, String predicate, String datatype, String
  language)`** is shared with the CSV and PostgreSQL mappings. All canonical
  `new DataSourceProperties(…)` call sites are swept with the appended argument.
- **New module `spiegel-adapter-out-trino`** (registered in `spiegel-adapter-out/pom.xml`,
  depended on by `spiegel-bootstrap`):
  - **`TrinoMapping`** and **`TrinoColumnMapping`** — the adapter's own configuration records (ADR
    0028, decision 4): the adapter never depends on the bootstrap's configuration records.
  - **`TrinoConnections`** — opens plain JDBC connections; resolves the `credential-key` through
    the platform's `SecretStore` port into the JDBC `user`/`password` properties (split at the
    first colon, so the password may contain colons).
  - **`TrinoResourceRepository implements ResourceRepository`** — at construction, parses the
    subject-template into literal parts and placeholder columns (failing fast on a missing
    template, a template without placeholders, adjacent placeholders and invalid identifiers),
    builds the `SELECT … WHERE <id column> = ? [AND …]` query, and runs a probe query
    (`SELECT <columns> FROM <table> WHERE 1 = 0`) so an unreachable database or an unknown table or
    column fails the boot as a `SourceException`. `findByResource` builds the resource IRI exactly
    like the SPARQL endpoint adapter (`namespace + pad + "/" + localid`), matches it against the
    template to extract the placeholder values (no match → `Optional.empty()` without querying),
    runs the prepared query and converts each non-null, non-empty mapped value to a literal triple
    (language tag wins over datatype). Values are read with `ResultSet.getString`, so a typed
    literal relies on the database's textual representation. Table and column names are inlined
    unquoted after validation against an identifier pattern (trusted configuration, no injection);
    a Trino table name is usually fully qualified (`catalog.schema.table`), which the validation
    accepts part by part.
- **`ApplicationConfig`** — the `resourceRepository` bean picks `TrinoResourceRepository` when the
  tenant's default data source has kind `trino`, mapping the YAML `trino-mapping` to the adapter's
  own types and passing the `credential-key` and `SecretStore`; otherwise the CSV, JSON,
  PostgreSQL or SPARQL repository is built as before. `application.yml` carries a commented
  `trino-store` example.
- **`ConfigurationValidator`** — accepts kinds `sparql`, `csv`, `json`, `postgresql` and `trino`;
  `validateTrinoMapping` checks the rules of AC-1.2, and the supported-kinds violation message
  names `trino`.
- **`DataSourceHealthIndicator`** — for kind `trino`, probes the source by opening a JDBC
  connection (with the resolved credentials) and running `SELECT 1`.
- **Dependencies** — the module pins **io.trino:trino-jdbc:484** explicitly. The driver is fully
  self-contained (shaded): every dependency of its own pom is `provided` or `test` scope, so it
  brings **no transitive compile dependencies** and the enforcer's dependency-convergence rule
  holds without exclusions. Its classes target Java 11 bytecode, so Java 21 reads them fine. The
  driver's optional OpenTelemetry tracing (`io.opentelemetry`, `provided` scope in the driver's
  pom) is not enabled in phase 1. Tests pin **com.h2database:h2:2.3.232** (test scope, no
  transitive dependencies) and **org.testcontainers:testcontainers-trino /
  testcontainers-junit-jupiter:2.0.5** (test scope, opt-in test only).

### Trino dialect differences: verified and unverified

The lookup SQL is standard SQL, so the unit tests run against **plain H2 in-memory** (H2 has no
Trino compatibility mode). The opt-in `TrinoContainerTest` was executed once during development
(2026-12-23) against a real **Trino 484** (`trinodb/trino:484`) and **passed**, which verifies:
the lazy connection behaviour (the boot-time probe query `SELECT … WHERE 1 = 0` and the lookup
answer, not `connect()`, surface failures), the `varchar` id-column lookup, the textual
representation `ResultSet.getString` returns for `bigint` and `varchar` (typed literals over them),
the fully qualified `catalog.schema.table` table name, the `username:password` credential-key
mechanism and the not-found path. The following Trino dialect differences remain **unverified** by
the default build:

- **Parameter typing**: placeholder values are bound with `setString` (varchar). Trino does not
  implicitly compare a numeric column to a varchar parameter (PostgreSQL coerces unknown literals),
  so **numeric id columns need an explicit cast that phase 1 does not generate** — phase 1 id
  columns are string-comparable columns. This is a known limitation, not a verified behaviour.
- **Textual representation** of other Trino types (`decimal`, `timestamp with time zone`, `array`,
  …): `ResultSet.getString` returns Trino's own textual form and a typed literal relies on it;
  only `bigint` and `varchar` are verified against a real Trino.
- **Identifier folding**: Trino folds unquoted identifiers to lowercase; H2 in regular mode folds
  to uppercase. Both are consistent within each database, but quoted/mixed-case identifiers are
  outside the identifier pattern and unsupported.
- **Connector-specific behaviour** of the probe query (`WHERE 1 = 0`) and of `SELECT 1` on
  connectors other than the tpch connector the opt-in test uses.

## Test Strategy

- `TrinoResourceRepositoryTest` (new module) against **H2 in-memory** (`jdbc:h2:mem:…`): a known id
  yields the mapped triples — plain `code`, `rdfs:label` with language `nl`, `population` typed
  `xsd:integer` — with the NULL `note` producing no triple; a row with all values filled yields
  four triples; an unknown id and an IRI outside the template yield `Optional.empty()`; rows with
  the same id merge; a template with several placeholders wheres on every id column; a qualified
  (`schema.table`) table name is accepted; an unknown table, an unknown mapped column, an unknown
  template column, a template without placeholder, adjacent placeholders, an invalid table name and
  a missing table/template/mapping all fail fast with `SourceException`; credentials are resolved
  from the secret store (right password works, wrong password fails fast) and the
  `username:password` split is unit-tested.
- `TrinoContainerTest` (new module) — **opt-in** integration test against a **real Trino**
  (`trinodb/trino:484`) via Testcontainers, reading the `tpch.tiny.nation` table that ships with
  the image: skipped by default (runs only with `-Dspiegel.test.trino.testcontainers=true`) and
  skipped when Docker is unavailable (`@Testcontainers(disabledWithoutDocker = true)`); the default
  build never starts a container. It verifies the mapped triples, the typed literals over
  `bigint`/`varchar` columns, the fully qualified `catalog.schema.table` name and the not-found
  path against a real Trino; it was executed once during development (2026-12-23) and passed. The
  id column is the `varchar` `name` column, because the repository binds placeholder values with
  `setString` and Trino does not implicitly compare a numeric column to a varchar parameter.
- `ConfigurationValidatorTest`: a valid trino mapping is accepted; a missing mapping, table,
  subject-template or column list, a column without predicate, and both datatype and language are
  refused.
- `DataSourceHealthIndicatorTest`: a trino source is `UP` against H2 in-memory and `DOWN` against
  an unreachable Trino JDBC URL (the driver connects lazily, so the probe query is what fails).
- `ApplicationConfigTrinoTest`: the `resourceRepository` bean builds the Trino repository from the
  YAML mapping when the tenant's default data source has kind `trino`, and it answers a resource
  query against H2.

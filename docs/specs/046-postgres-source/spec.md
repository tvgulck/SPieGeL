# Feature 046: A PostgreSQL table as a Linked Data source (FR-DS-02, phase 1)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/046-postgres-source` (feature 046)

---

## Problem Statement

FR-DS-02: next to SPARQL endpoints and CSV files (feature 043), SPieGeL can publish a **read-only
relational table** as Linked Data through a declarative column-to-predicate mapping. Many domains
keep their source of truth in a PostgreSQL database; forcing such a domain to export a CSV file or
load a triple store just to publish Linked Data adds a moving part SPieGeL does not need. Phase 1
deliberately stays small: **single-table, read-only, plain JDBC, no ORM, no connection pooling
beyond the `DriverManager` default**.

## Goals

- A new data source **kind `postgresql`** under `spiegel.data-sources`, with:
  - `url`: a **JDBC URL**, e.g. `jdbc:postgresql://db.example.org:5432/mydb`;
  - `credential-key`: the existing credential mechanism (ADR 0028, decision 6) — the resolved
    `username:password` secret supplies the JDBC user and password;
  - `postgresql-mapping`: one group, **appended at the END** of `DataSourceProperties` per the
    insertion-position rule, with a **`table`** name (optionally schema-qualified), a
    **`subject-template`** (e.g. `https://example.org/id/{code}`, `{column}` placeholders holding
    the row's column values) and a list of **column-to-predicate mappings**, each with a `column`,
    a `predicate` and an optional `datatype` **or** `language` (never both).
- A new **`ResourceRepository` implementation** in a new module `spiegel-adapter-out-postgresql`
  (mirroring `spiegel-adapter-out-csv`), using **plain JDBC** (`java.sql`) with
  `SELECT ... WHERE <id column> = ?` — one `= ?` per subject-template placeholder, combined with
  `AND`. No ORM.
- **Wiring** in `ApplicationConfig`, `ConfigurationValidator` and `DataSourceHealthIndicator`,
  plus a commented `application.yml` example. Booting without a `postgresql` data source stays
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
  language-tagged), never an IRI resource — same literal-only mapping as the CSV source.
- **PostgreSQL behind the other ports**: the SPARQL query port bindings, the search ports and the
  dataset's SPARQL access point remain SPARQL-only; a `postgresql` source is ignored by them.
- **Per-endpoint data-source routing**: like features 001 and 043, the repository is built from the
  tenant's **default data source**.
- **Per-access-level JDBC credentials**: phase 1 uses the data source's single `credential-key`;
  `level-credential-keys` apply to the SPARQL sources only.

## User Stories

### Story 1: Publish a PostgreSQL table as Linked Data

**As a** domain owner whose read-only data lives in a PostgreSQL table
**I want** to declare it as a data source with a column-to-predicate mapping
**So that** SPieGeL publishes its rows as dereferenceable Linked Data without a triple store or an
export step

**Acceptance criteria:**

- [ ] **AC-1.1** A data source with `kind: postgresql` is accepted by the configuration validator;
  any other unknown kind is still refused
- [ ] **AC-1.2** A `postgresql` data source requires a `postgresql-mapping` with a non-blank
  `table`, a non-blank `subject-template` and at least one column mapping; each column mapping
  requires a `column` and a `predicate`; `datatype` and `language` are mutually exclusive —
  violations fail the boot with a named violation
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
- [ ] **AC-1.8** The health indicator reports a `postgresql` source `UP` when a JDBC connection
  answers `SELECT 1` and `DOWN` otherwise, named in the details like every other source
- [ ] **AC-1.9** The JDBC user and password come from the `credential-key` secret
  (`username:password`); without a key the connection opens with no credentials

## Technical Design

- **`DataSourceProperties`** (bootstrap config) gains one component **`postgresqlMapping`**
  appended at the **END** of the record (insertion-position rule), of the new nested type
  **`PostgresqlMapping(String table, String subjectTemplate, List<ColumnMapping> columns)`**; the
  existing nested **`ColumnMapping(String column, String predicate, String datatype, String
  language)`** is shared with the CSV mapping. All canonical `new DataSourceProperties(…)` call
  sites are swept with the appended argument.
- **New module `spiegel-adapter-out-postgresql`** (registered in `spiegel-adapter-out/pom.xml`,
  depended on by `spiegel-bootstrap`):
  - **`PostgresqlMapping`** and **`PostgresqlColumnMapping`** — the adapter's own configuration
    records (ADR 0028, decision 4): the adapter never depends on the bootstrap's configuration
    records.
  - **`PostgresqlConnections`** — opens plain JDBC connections; resolves the `credential-key`
    through the platform's `SecretStore` port into the JDBC `user`/`password` properties (split at
    the first colon, so the password may contain colons).
  - **`PostgresqlResourceRepository implements ResourceRepository`** — at construction, parses the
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
    they fold per the database's own rules, so lowercase names are portable between PostgreSQL and
    H2.
- **`ApplicationConfig`** — the `resourceRepository` bean picks `PostgresqlResourceRepository` when
  the tenant's default data source has kind `postgresql`, mapping the YAML `postgresql-mapping` to
  the adapter's own types and passing the `credential-key` and `SecretStore`; otherwise the CSV or
  SPARQL repository is built as before. `application.yml` carries a commented `postgres-store`
  example.
- **`ConfigurationValidator`** — accepts kinds `sparql`, `csv` and `postgresql`;
  `validatePostgresqlMapping` checks the rules of AC-1.2.
- **`DataSourceHealthIndicator`** — for kind `postgresql`, probes the source by opening a JDBC
  connection (with the resolved credentials) and running `SELECT 1`.
- **Dependencies** — the module pins **org.postgresql:postgresql:42.7.15** explicitly, with
  **checker-qual excluded** (annotations only, never read at runtime; the same pattern feature 043
  used for commons-io) so the enforcer's dependency-convergence rule cannot conflict with any
  other checker-qual in the tree; the driver's `waffle-jna` dependency is optional and never
  pulled. Tests pin **com.h2database:h2:2.3.232** (test scope, no transitive dependencies) and
  **org.testcontainers:testcontainers-postgresql / testcontainers-junit-jupiter:2.0.5** (test
  scope, opt-in test only).

## Test Strategy

- `PostgresqlResourceRepositoryTest` (new module) against **H2 in-memory in PostgreSQL
  compatibility mode** (`jdbc:h2:mem:…;MODE=PostgreSQL`): a known id yields the mapped triples —
  plain `code`, `rdfs:label` with language `nl`, `population` typed `xsd:integer` — with the NULL
  `note` producing no triple; a row with all values filled yields four triples; an unknown id and
  an IRI outside the template yield `Optional.empty()`; rows with the same id merge; a template
  with several placeholders wheres on every id column; an unknown table, an unknown mapped column,
  an unknown template column, a template without placeholder, adjacent placeholders, an invalid
  table name and a missing table/template/mapping all fail fast with `SourceException`; credentials
  are resolved from the secret store (right password works, wrong password fails fast) and the
  `username:password` split is unit-tested.
- `PostgresqlContainerTest` (new module) — **opt-in** integration test against a **real PostgreSQL
  16** via Testcontainers: skipped by default (runs only with
  `-Dspiegel.test.postgresql.testcontainers=true`) and skipped when Docker is unavailable
  (`@Testcontainers(disabledWithoutDocker = true)`); the default build never starts a container.
- `ConfigurationValidatorTest`: a valid postgresql mapping is accepted; a missing mapping, table,
  subject-template or column list, a column without predicate, and both datatype and language are
  refused.
- `DataSourceHealthIndicatorTest`: a postgresql source is `UP` against H2 in PostgreSQL mode and
  `DOWN` against an unreachable JDBC URL.
- `ApplicationConfigPostgresqlTest`: the `resourceRepository` bean builds the PostgreSQL repository
  from the YAML mapping when the tenant's default data source has kind `postgresql`, and it
  answers a resource query against H2.

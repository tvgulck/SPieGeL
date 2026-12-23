# 0073. A PostgreSQL table is published as Linked Data through a declarative column-to-predicate mapping

- **Status:** Accepted (implemented in feature 046, branch `feature/046-postgres-source`)
- **Date:** 2026-12-23

## Context

FR-DS-02 asked for a read-only CSV file as a data source next to the SPARQL endpoints (feature 043,
ADR 0070). The same force applies to relational data: many domains keep their read-only source of
truth in a PostgreSQL table, and publishing it should not require an export step or a triple store.
The forces at play: the hexagonal rule that outbound adapters implement the application's ports and
define their own configuration types (ADR 0028, decision 4); the insertion-position rule that new
configuration groups are appended at the END of the records; the project's dependency-convergence
rule; the existing credential-key mechanism for secrets (ADR 0028, decision 6); and the wish to
keep phase 1 small, single-table and read-only.

## Decision

- A new **data source kind `postgresql`**, declared once under `spiegel.data-sources` like every
  source: `url` is a **JDBC URL** (e.g. `jdbc:postgresql://db.example.org:5432/mydb`), the existing
  **`credential-key`** resolves to a `username:password` secret that supplies the JDBC user and
  password, and one new **`postgresql-mapping`** group is **appended at the END** of
  `DataSourceProperties` (after `mapping`), per the insertion-position rule. The mapping holds a
  **`table`** name (optionally schema-qualified), a **`subject-template`** — e.g.
  `https://example.org/id/{code}`, with `{column}` placeholders replaced by the row's column values
  — and a list of **column-to-predicate mappings** (the existing `ColumnMapping` record, shared
  with the CSV source), each with a `column`, a `predicate` and an optional `datatype` **or**
  `language`, never both. The validator refuses a postgresql source without a mapping, table,
  subject template or column mappings, or with a column lacking a column or predicate.
- A new **outbound adapter module `spiegel-adapter-out-postgresql`** implements `ResourceRepository`
  over **plain JDBC** (`java.sql`), mirroring `spiegel-adapter-out-csv`: no ORM, and **no
  connection pooling beyond the `DriverManager` default** — every query opens and closes its own
  connection. The subject-template's placeholders double as the **id columns of the lookup**: a
  request whose resource IRI matches the template is answered with `SELECT <columns> FROM <table>
  WHERE <id column> = ?` (one `= ?` per placeholder, combined with `AND`), the placeholder values
  extracted by matching the IRI against the template's literal parts. An IRI that does not match
  the template answers `Optional.empty()` without querying; a query without rows answers
  `Optional.empty()`, which the web layer turns into the existing 404. Every **non-null,
  non-empty** mapped value becomes a **literal** triple (plain, typed, or language-tagged); rows
  that match the same id **merge** into one description. Values are read as strings
  (`ResultSet.getString`), so a typed literal relies on the database's textual representation.
- **Fail fast at boot**: the constructor parses and validates the mapping (missing table or
  template, a template without placeholders, adjacent placeholders, invalid identifiers) and runs a
  **probe query** (`SELECT <columns> FROM <table> WHERE 1 = 0`), so an unreachable database or an
  unknown table or column stops the boot as a `SourceException` instead of failing per request.
  Table and column names are inlined unquoted after validation against an identifier pattern —
  trusted configuration, no injection — and fold per the database's own rules, so lowercase names
  are portable between PostgreSQL and H2.
- The adapter declares its own **`PostgresqlMapping`** and **`PostgresqlColumnMapping`** records and
  the bootstrap maps the YAML properties to them (ADR 0028, decision 4), so the adapter never
  depends on the bootstrap's configuration records. **`PostgresqlConnections`** resolves the
  credential key through the `SecretStore` port into the JDBC `user`/`password` properties (split
  at the first colon, so the password may contain colons); without a key the connection opens with
  no credentials.
- **Wiring**: `ApplicationConfig` builds the PostgreSQL repository when the tenant's **default data
  source** has kind `postgresql` (the same single-repository wiring as features 001 and 043;
  per-endpoint routing followed in feature 073 (ADR 0101)), and `application.yml` carries a commented example. The
  **health indicator** probes a postgresql source by opening a JDBC connection and running
  `SELECT 1`. The SPARQL-only features — the query port bindings, the search ports, the dataset's
  SPARQL access point — ignore postgresql sources. Booting without a postgresql data source is
  unchanged.
- **Dependencies**: the module pins **org.postgresql:postgresql:42.7.15** explicitly, with
  **checker-qual excluded** (annotations only, never read at runtime — the same pattern feature 043
  used for commons-io) so the enforcer's dependency-convergence rule cannot conflict with any other
  checker-qual version in the tree; the driver's `waffle-jna` dependency is optional and never
  pulled. Tests pin **com.h2database:h2:2.3.232** (no transitive dependencies) and, for the opt-in
  integration test only, **org.testcontainers:testcontainers-postgresql** and
  **testcontainers-junit-jupiter:2.0.5**.

## Consequences

- A domain publishes Linked Data from its PostgreSQL table by **configuration alone**, with no
  triple store and no export step in between; the table stays the source of truth and SPieGeL stays
  read-only over it.
- **Every request opens a new JDBC connection**: right for phase 1's modest read load, wrong for
  high traffic; a pooled `DataSource` is a later phase that touches only `PostgresqlConnections`.
- **The mapping is validated against the live database at boot**: a misconfigured table or column
  fails fast, but the boot now needs the database to be reachable, like the CSV source needs its
  file readable (ADR 0070).
- Literal-only objects, the single-table mapping and the single default-data-source wiring keep
  phase 1 small; IRI-valued columns, joins, per-endpoint data-source routing, per-access-level JDBC
  credentials and connection pooling are explicitly later phases, not silent gaps.
- The mapping/SQL unit tests run against **H2 in PostgreSQL compatibility mode**; an **opt-in**
  Testcontainers test against a real PostgreSQL 16 runs only with
  `-Dspiegel.test.postgresql.testcontainers=true` and is skipped when Docker is unavailable, so the
  default build never starts a container.

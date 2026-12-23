# 0076. A Trino table is published as Linked Data through a declarative column-to-predicate mapping

- **Status:** Accepted (implemented in feature 049, branch `feature/049-trino-source`)
- **Date:** 2026-12-23

## Context

FR-DS-02 asked for read-only file and relational sources next to the SPARQL endpoints (features 043,
045, 046; ADR 0070, 0072, 0073). The same force applies to lakehouse data: many domains keep their
read-only source of truth in object storage or a connector that is queried through **Trino**, and
publishing it should not require an export step or a triple store. The forces at play: the
hexagonal rule that outbound adapters implement the application's ports and define their own
configuration types (ADR 0028, decision 4); the insertion-position rule that new configuration
groups are appended at the END of the records; the project's dependency-convergence rule; the
existing credential-key mechanism for secrets (ADR 0028, decision 6); the wish to keep phase 1
small, single-table and read-only; and the sibling relationship with feature 046, whose PostgreSQL
adapter this decision mirrors.

## Decision

- A new **data source kind `trino`**, declared once under `spiegel.data-sources` like every
  source: `url` is a **JDBC URL** (e.g. `jdbc:trino://trino.example.org:8080/mycatalog`), the
  existing **`credential-key`** resolves to a `username:password` secret that supplies the JDBC
  user and password, and one new **`trino-mapping`** group is **appended at the END** of
  `DataSourceProperties` (after `postgresqlMapping`), per the insertion-position rule. The mapping
  holds a **`table`** name (usually fully qualified `catalog.schema.table`), a **`subject-template`**
  — e.g. `https://example.org/id/{code}`, with `{column}` placeholders replaced by the row's column
  values — and a list of **column-to-predicate mappings** (the existing `ColumnMapping` record,
  shared with the CSV and PostgreSQL sources), each with a `column`, a `predicate` and an optional
  `datatype` **or** `language`, never both. The validator refuses a trino source without a mapping,
  table, subject template or column mappings, or with a column lacking a column or predicate, and
  its supported-kinds message names `trino`.
- A new **outbound adapter module `spiegel-adapter-out-trino`** implements `ResourceRepository`
  over **plain JDBC** (`java.sql`), mirroring `spiegel-adapter-out-postgresql`: no ORM, and **no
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
  trusted configuration, no injection — and fold per the database's own rules; a Trino table name
  is usually fully qualified (`catalog.schema.table`), which the validation accepts part by part.
  Because the Trino driver **connects lazily** ( `connect()` does no network I/O), the probe runs
  an actual query, not just a connect.
- The adapter declares its own **`TrinoMapping`** and **`TrinoColumnMapping`** records and the
  bootstrap maps the YAML properties to them (ADR 0028, decision 4), so the adapter never depends
  on the bootstrap's configuration records. **`TrinoConnections`** resolves the credential key
  through the `SecretStore` port into the JDBC `user`/`password` properties (split at the first
  colon, so the password may contain colons); without a key the connection opens with no
  credentials.
- **Wiring**: `ApplicationConfig` builds the Trino repository when the tenant's **default data
  source** has kind `trino` (the same single-repository wiring as features 001, 043 and 046;
  per-endpoint routing followed in feature 073 (ADR 0101)), and `application.yml` carries a commented example. The
  **health indicator** probes a trino source by opening a JDBC connection and running `SELECT 1`.
  The SPARQL-only features — the query port bindings, the search ports, the dataset's SPARQL access
  point — ignore trino sources. Booting without a trino data source is unchanged.
- **Dependencies**: the module pins **io.trino:trino-jdbc:484** explicitly. The driver is fully
  self-contained (shaded) — every dependency of its own pom is `provided` or `test` scope — so it
  brings **no transitive compile dependencies** and the enforcer's dependency-convergence rule
  holds **without exclusions**; its classes target Java 11 bytecode, so Java 21 reads them fine.
  The driver's optional OpenTelemetry tracing is not enabled in phase 1. Tests pin
  **com.h2database:h2:2.3.232** (no transitive dependencies) and, for the opt-in integration test
  only, **org.testcontainers:testcontainers-trino** and **testcontainers-junit-jupiter:2.0.5**.
- **Phase 1 scope and unverified dialect differences**: single-table, read-only, literal-only. The
  lookup SQL is standard SQL, so the unit tests run against **plain H2 in-memory** (H2 has no Trino
  compatibility mode). The opt-in container test was executed once during development against a
  real Trino 484 and passed, verifying the probe query, the `varchar` id lookup, the `bigint` /
  `varchar` textual forms behind typed literals, fully qualified `catalog.schema.table` names and
  the credential-key mechanism. What remains **unverified**: the textual representation
  `ResultSet.getString` returns for other Trino types such as `decimal` and `timestamp with time
  zone`; identifier case folding (Trino folds unquoted names to lowercase, H2 to uppercase —
  consistent within each database, quoted/mixed-case names unsupported); connector-specific
  behaviour of the probe query beyond the tpch connector; and **parameter typing** — placeholder
  values are bound with `setString` (varchar), and Trino, unlike PostgreSQL, does not implicitly
  compare a numeric column to a varchar parameter, so numeric id columns would need an explicit
  cast that phase 1 does not generate.

## Consequences

- A domain publishes Linked Data from its Trino table by **configuration alone**, with no triple
  store and no export step in between; the table stays the source of truth and SPieGeL stays
  read-only over it.
- **Every request opens a new JDBC connection**: right for phase 1's modest read load, wrong for
  high traffic; a pooled `DataSource` is a later phase that touches only `TrinoConnections`.
- **The mapping is validated against the live database at boot**: a misconfigured table or column
  fails fast, but the boot now needs the database to be reachable, like the CSV source needs its
  file readable (ADR 0070) and the PostgreSQL source its database (ADR 0073).
- **Id columns are string-comparable in phase 1** (bound as varchar parameters): a numeric id
  column needs an explicit cast, which is a later phase, not a silent gap.
- Literal-only objects, the single-table mapping and the single default-data-source wiring keep
  phase 1 small; IRI-valued columns, joins, per-endpoint data-source routing, per-access-level JDBC
  credentials, connection pooling and Trino's other authentication mechanisms (JWT, OAuth2,
  Kerberos) are explicitly later phases, not silent gaps.
- The mapping/SQL unit tests run against **H2 in-memory**; an **opt-in** Testcontainers test
  against a real Trino (`trinodb/trino:484`, reading the shipped `tpch.tiny.nation` table) runs only
  with `-Dspiegel.test.trino.testcontainers=true` and is skipped when Docker is unavailable, so the
  default build never starts a container. It was executed once during development (2026-12-23) and
  passed.

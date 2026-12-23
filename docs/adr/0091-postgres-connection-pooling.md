# 0091. PostgreSQL connections come from a small JDK-only pool with module-local defaults

- **Status:** Accepted (implemented in feature 063, branch `feature/063-postgres-pooling`)
- **Date:** 2026-12-23

## Context

ADR 0073 (feature 046) publishes a PostgreSQL table as Linked Data over plain JDBC and explicitly
postponed pooling: "no connection pooling beyond the `DriverManager` default — every query opens
and closes its own connection", with the recorded consequence that "every request opens a new JDBC
connection: right for phase 1's modest read load, wrong for high traffic; a pooled `DataSource` is
a later phase that touches only `PostgresqlConnections`". This ADR is that later phase. The forces
at play: the hexagonal rule that outbound adapters implement the application's ports and define
their own configuration types (ADR 0028, decision 4); the shared-file discipline of the feature
branches, under which `DataSourceProperties` and `ApplicationConfig` are centrally owned, so any
new configuration must be module-local with documented defaults; the project's
dependency-convergence rule (the enforcer) and the wish to keep the module's dependency surface as
small as phase 1 left it; and the operational force that a PostgreSQL server has a finite
connection budget (its `max_connections`, 100 by default) which a per-request connection pattern
spends and re-negotiates on every query — TCP, TLS, authentication and a backend process per
connection.

## Decision

- **A small JDK-only pool, no new dependency.** A new module-local class
  **`PostgresqlConnectionPool`** (in the adapter's `repository` package, next to
  `PostgresqlConnections`): a bounded `ArrayBlockingQueue` of idle physical connections, an atomic
  counter of the physical connections open (idle plus borrowed, never above `maxSize`), and
  **logical connections that are JDK dynamic proxies** over the physical ones — every method
  delegates, except `close()` (which returns the connection to the pool, idempotently) and
  `isClosed()`. HikariCP and similar pools were considered and **rejected**: the needs are modest
  (a bounded size, a borrow time-out, validation on borrow), a JDK-only pool is a couple of
  hundred lines with no convergence surface, and an added dependency would have to be verified
  against the central Maven settings and the enforcer's dependency-convergence rule for no
  functional gain. The module's `pom.xml` is therefore unchanged.
- **Physical connections are created exactly as in phase 1**, through
  `PostgresqlConnections.connect(jdbcUrl, credentialKey, secretStore)`, so the credential-key
  resolution (ADR 0028, decision 6) is unchanged; the secret is resolved per physical connection
  created, not cached in the pool.
- **Module-local configuration with documented defaults**: a new record **`PostgresqlPoolOptions`
  `(int maxSize, Duration borrowTimeout, Duration validationTimeout)`** — max size **10**, borrow
  time-out **30 s**, validation time-out **5 s**. Invalid values (a `maxSize` below 1, a
  non-positive time-out) are rejected with an `IllegalArgumentException`. The defaults are
  deliberately modest: phase 1's read-load assumption, far below PostgreSQL's `max_connections`
  default of 100, so SPieGeL never starves the other clients of the database.
- **Borrow semantics**: `borrow()` hands out an idle connection only after a validation check
  (`Connection.isValid(validationTimeout)`) — a connection the database has meanwhile closed is
  discarded and replaced, never handed out. When nothing is idle and the pool is below `maxSize`,
  a fresh physical connection is opened; when the pool is exhausted, the borrow **waits up to
  `borrowTimeout`** for a returned connection and then fails with a `SQLException` naming the
  time-out and the pool size (which the repository turns into the usual `SourceException`).
  Borrowing after `close()` fails.
- **The repository borrows, never opens**: `PostgresqlResourceRepository` keeps its feature-046
  constructor `(jdbcUrl, mapping, credentialKey, secretStore)` — the signature `ApplicationConfig`
  uses — now delegating to a new five-argument constructor that also accepts
  `PostgresqlPoolOptions`. Both the boot-time probe query and every `findByResource` borrow from
  the pool and return the connection, so sequential queries reuse one physical connection. The
  repository implements **`AutoCloseable`**: `close()` closes the pool (Spring calls it at shutdown
  through destroy-method inference; idle physical connections are physically closed, borrowed ones
  when they are returned). A mapping or probe failure still fails the boot as a `SourceException`,
  and the pool is closed on that path too, so a failed boot leaks no connections. The pool is
  created only after the mapping itself validates, so a mapping error opens no connection at all.
- **The health indicator deliberately stays unpooled**: `DataSourceHealthIndicator` keeps probing
  with `PostgresqlConnections.connect(...)` — a health probe must prove that a *fresh* connection
  can be opened, not that a pooled one works — and its signature is unchanged.
- **Limitation, recorded per the shared-file discipline**: the pool options are module-local, so
  they **cannot yet be set from `application.yml`**. That needs a central change to
  `DataSourceProperties` (a `postgresql-pool` group appended at the END, per the
  insertion-position rule) and to `ApplicationConfig` (mapping it to the five-argument
  constructor), which this feature may not touch. Until that central integration lands, every
  `postgresql` source pools with the documented defaults above.

## Consequences

- Sequential queries no longer pay a connection establishment per request, and under concurrent
  load at most `maxSize` physical connections exist: excess borrowers wait a bounded time instead
  of opening unbounded connections against the database's connection budget.
- A connection the database has closed (a restart, an idle time-out, a network drop) is detected on
  borrow and replaced, so it surfaces as one discarded connection, not as every request failing.
- No new dependency: the enforcer's dependency-convergence rule and the central Maven settings are
  unaffected, and the pool is JDK concurrency the project owns and tests — against H2 in
  PostgreSQL compatibility mode, with the opt-in Testcontainers test of feature 046 unchanged.
- The bootstrap compiles and is wired unchanged: same constructor, same `connect` signature, same
  health probe; the only behavioural differences are pooled connections and the pool closing at
  shutdown.
- Pool settings are not yet operator-configurable (the limitation above); central integration must
  add the `postgresql-pool` configuration group, the `ApplicationConfig` mapping, the
  `application.yml` example and the documentation navigation entries.
- **Later phases (not this one)**: pooling for the Trino source (ADR 0076 records the same
  postponement); per-source pool tuning from YAML; Micrometer metrics on pool usage (borrows, wait
  time, exhaustion), following the pattern of ADR 0075; eviction of connections idle too long or
  past a maximum lifetime.

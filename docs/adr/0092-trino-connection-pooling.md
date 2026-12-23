# 0092. Trino connections are pooled in a small JDK-only pool with module-local documented defaults

- **Status:** Accepted (implemented in feature 064, branch `feature/064-trino-pooling`)
- **Date:** 2026-12-23

## Context

ADR 0076 (feature 049, phase 1 of the Trino source) publishes a read-only Trino table over plain
JDBC with **no connection pooling beyond the `DriverManager` default**: every query opens and
closes its own connection. That decision was explicit about the deferral — "a pooled `DataSource`
is a later phase that touches only `TrinoConnections`", and "connection pooling … explicitly later
phases, not silent gaps". Phase 1's modest read load made the deferral acceptable; under higher
traffic, opening a fresh JDBC connection per request is wrong: a Trino connection is expensive (it
holds coordinator and worker resources, and the driver connects lazily, so the cost surfaces on
the first query, not on `connect()`).

Feature 064 takes the postponed phase. The forces at play: the hexagonal rule that outbound
adapters implement the application's ports and define their own configuration types (ADR 0028,
decision 4); the project's dependency-convergence rule; the shared-file discipline of this feature
— `DataSourceProperties`, `ApplicationConfig` and the other bootstrap records are shared with four
other features and must not be edited here, so any new configuration must be module-local with
documented defaults; the bootstrap-facing signatures (`TrinoResourceRepository`'s four-argument
constructor, `TrinoConnections.connect`) must stay unchanged; and the wish to keep the
implementation small and reviewable.

## Decision

- A new **`TrinoConnectionPool`** in `spiegel-adapter-out-trino` (package
  `…adapter.out.trino.repository`) pools the JDBC connections of one Trino data source. It is
  **JDK-only**: a `ReentrantLock`/`Condition` guard the idle deque and the physical-connection
  count, and borrows hand out **logical connections** — JDK dynamic proxies over the physical
  `Connection` whose `close()` **returns the connection to the pool** instead of closing it, so the
  repository's try-with-resources shape is unchanged. Using a logical connection after its
  `close()` throws an `SQLException`; closing it twice returns it only once.
- **No new dependency.** HikariCP was considered and rejected: the pool needs two settings and
  borrow/return semantics, the project's dependency-convergence rule makes every new dependency a
  reviewable cost, and the read-only load does not justify a full pool library. Because nothing was
  added, there is no dependency resolution to verify with the central Maven settings; the module's
  pom is unchanged and the enforcer's convergence rule holds as before.
- **Bounded, failing fast instead of queuing forever.** The pool never holds more than
  `maximumPoolSize` physical connections (idle plus borrowed). When none is idle and none can be
  created, a borrow waits up to `borrowTimeout` and then fails with an `SQLException` — which the
  repository turns into the existing `SourceException` (the web layer's 502 source-error) — and the
  failed borrow **leaks no slot**. Physical connections are created **lazily** on the first borrow;
  the boot-time probe query of feature 049 therefore still opens the first connection and fails
  fast on an unreachable database or wrong credentials.
- **Credentials are resolved once, at pool construction**, through the existing `SecretStore` port
  (ADR 0028, decision 6), reusing `TrinoConnections`' resolution; every physical connection opens
  with those credentials. Rotating the secret requires a restart — the same operational moment at
  which phase 1 re-resolved it per connection is deliberately given up for pool stability.
- **No leaks, no zombie connections.** A physically closed connection is discarded on borrow or on
  return and replaced by a fresh one; it is never handed out again. `close()` on the pool closes
  every idle physical connection, refuses new borrows (waiters wake and fail), and physically
  closes a still-borrowed connection when it is returned. A failing boot-time probe closes the
  half-built pool before the `SourceException` propagates. There is **no validation query on
  borrow** (`isClosed` only): a connection that fails mid-query has already surfaced its error to
  the caller; a `testOnBorrow` refinement is a named later phase.
- **`TrinoPoolConfig`** — the adapter's own configuration record (ADR 0028, decision 4), module-local
  with **documented defaults**: `maximumPoolSize` **4**, `borrowTimeout` **30 seconds**; invalid
  settings (a size below 1, a null or non-positive timeout) are refused with an
  `IllegalArgumentException`. **Limitation, recorded deliberately:** the bootstrap's
  `DataSourceProperties` has no pool group and may not be edited under this feature's shared-file
  discipline, so a repository wired by the bootstrap always runs with the defaults; only a direct
  user of the adapter can tune them. Exposing the settings in YAML is a central integration step: a
  `trino-pool` group appended at the END of `DataSourceProperties` (insertion-position rule) and
  mapped in `ApplicationConfig`.
- **`TrinoResourceRepository` keeps its four-argument constructor unchanged** (the bootstrap wires
  it) and delegates to a new five-argument constructor accepting a `TrinoPoolConfig`; it
  implements **`AutoCloseable`**, so Spring's bean destruction closes the pool with the repository.
  **`TrinoConnections.connect(...)` is unchanged** and stays the one-shot, unpooled probe the
  health indicator uses for its `SELECT 1` — pooling a single probe connection would add nothing.

## Consequences

- Requests reuse pooled connections instead of paying a fresh Trino connection per query, and
  concurrency towards the database is bounded by `maximumPoolSize`; under exhaustion a request
  fails within `borrowTimeout` with the existing source-error instead of queuing without bound.
- **The pool settings are not yet configurable from YAML** (see the limitation above): bootstrapped
  deployments run with the documented defaults (4 connections, 30 s borrow timeout) until central
  integration appends the `trino-pool` group and maps it.
- The credential secret is resolved once per pool, so **secret rotation requires a restart** of the
  deployment — documented, and consistent with the boot-time probe already requiring the database
  at boot.
- **No new dependencies**: the module's pom is untouched and dependency convergence is unaffected.
- The bootstrap-facing signatures are unchanged, so `ApplicationConfig`,
  `DataSourceHealthIndicator` and their tests compile and behave as before; the pre-existing
  `TrinoResourceRepositoryTest` is green unchanged.
- **Later phases (not feature 064):** a YAML-exposed `trino-pool` group (central integration); a
  validation query on borrow (`testOnBorrow`); pool metrics on a Micrometer gauge; applying the
  same pooling to the PostgreSQL adapter of feature 046, which still opens a connection per query.

## Amendment (2026-12-23, ADR 0110)

Feature 082 implemented the optional validation on borrow (`testOnBorrow`) named above as a later phase, off by default, with a 5-second validation time-out. See [ADR 0110](0110-trino-test-on-borrow.md).

# 0098. Connections idle too long or past their maximum lifetime are evicted from both JDK-only pools

- **Status:** Accepted (implemented in feature 070, branch `feature/070-pool-eviction`)
- **Date:** 2026-12-23

## Context

ADR 0091 (feature 063) pools the PostgreSQL connections in a small JDK-only `PostgresqlConnectionPool`
and ADR 0092 (feature 064) does the same for Trino in `TrinoConnectionPool`; both ADRs explicitly
named "eviction of connections idle too long or past a maximum lifetime" as a later phase. This ADR
is that phase, applied to both pools at once because they share the problem and the shape of the
solution. Without eviction a pooled physical connection lives until the database or a network device
drops it: a connection that is returned and never borrowed again holds a PostgreSQL backend — or
Trino coordinator and worker resources — indefinitely, and a connection the server has meanwhile
closed surfaces only through the validation on borrow (PostgreSQL) or as a mid-query failure
(Trino). The forces at play: the shared-file discipline of the feature branches, under which
`DataSourceProperties` and `ApplicationConfig` are centrally owned, so the new settings must be
module-local with documented defaults; the bootstrap-facing signatures (the repositories'
constructors, `PostgresqlConnections.connect`, `TrinoConnections.connect`) must stay unchanged; the
project's dependency-convergence rule and the pools' deliberately minimal, JDK-only character, which
argue against a background sweeper thread with its own lifecycle to leak; and the wish to keep the
implementation small, reviewable and testable without sleeping.

## Decision

- **Lazy eviction on borrow and on return, no background thread.** Both pools evict at the two
  moments they already touch every connection: when a connection is **returned**, one that has lived
  past its maximum lifetime is physically closed instead of being pooled again; when a connection is
  **borrowed**, an idle one that has been idle too long or has lived past its maximum lifetime is
  physically closed, discarded, and never handed out — the borrow continues with a fresh connection.
  A background sweeper was considered and **rejected**: it would add a thread whose start/stop
  lifecycle must itself be leak-proof, for a benefit (reclaiming a connection nobody will borrow
  again before shutdown) the pools can live without — `close()` already physically closes every idle
  connection, expired or not. The idle-time check applies on borrow, not on return: at the moment of
  return a connection's idle time is zero by definition.
- **Two new module-local settings per pool, with documented defaults.** `PostgresqlPoolOptions`
  gains `idleTimeout` and `maxLifetime`; `TrinoPoolConfig` gains the same two. Defaults in both
  modules: idle time-out **10 minutes**, maximum lifetime **30 minutes** — mirroring HikariCP's
  well-known defaults, with the maximum lifetime deliberately below the connection time limits a
  database, coordinator or network device typically imposes, so the pool recycles a connection
  before the infrastructure drops it. Null, zero or negative values are rejected with an
  `IllegalArgumentException`, consistent with the existing time-out validation. The previous
  constructor arity of both records is kept as a convenience overload delegating with the documented
  eviction defaults, so existing callers compile unchanged and gain eviction.
- **Each physical connection travels with its timestamps.** The idle queues now hold a small holder
  (physical connection, `createdAtNanos`, `idleSinceNanos`) instead of a bare `Connection`; the
  holder is stamped at creation and at every return, and every time reading goes through an
  injectable ticker (`LongSupplier` standing in for `System.nanoTime()`, package-private
  constructor) so tests advance time by hand instead of sleeping. Expiry is `now - since >=
  timeout`, evaluated against the monotonic ticker.
- **Eviction never weakens the existing guarantees.** Validation on borrow (PostgreSQL's `isValid`,
  Trino's `isClosed` check) still runs after the expiry check and still discards a broken
  connection; the expiry check runs first because it is cheap and needs no network round-trip.
  `close()` drains the idle queue including expired connections, refuses new borrows, and physically
  closes a still-borrowed connection when it is returned — even when that connection has also
  expired — so close races and exhaustion stay leak-proof. The bounded wait on an exhausted pool is
  unchanged.
- **Every bootstrap-facing signature is unchanged.** Neither repository needed a single edited line:
  the constructors the bootstrap wires still build their pools with the module-local defaults, and
  `PostgresqlConnections.connect` / `TrinoConnections.connect` are untouched. As with ADRs 0091 and
  0092, the new settings cannot yet be set from `application.yml`; exposing them (pool groups
  appended at the END of `DataSourceProperties`, per the insertion-position rule, and mapped in
  `ApplicationConfig`) remains a central integration step. Pool metrics on Micrometer are explicitly
  not part of this feature; they need bootstrap wiring and are a later phase.

## Consequences

- A connection idle too long or past its maximum lifetime no longer lingers: it is physically closed
  on return or on borrow, and a borrow never hands out an expired connection, so stale connections
  surface as one discarded connection replaced by a fresh one, not as request failures. For Trino
  this also frees the coordinator and worker resources a connection holds.
- No new dependency and no new thread: the enforcer's dependency-convergence rule, the modules' poms
  and the pools' leak-proof close are unaffected; the eviction tests inject a manually advanced
  ticker, so the suite gains no sleeps.
- The accepted trade-off of lazy eviction: a connection that idles until shutdown and is never
  borrowed again is only physically closed by `close()`, not at the moment its idle time-out passes.
  If operations ever needs eager reclamation, a sweeper is a named later phase, not a silent gap.
- The bootstrap compiles and is wired unchanged; bootstrapped deployments evict with the documented
  defaults (10-minute idle time-out, 30-minute maximum lifetime) until central integration exposes
  the settings in YAML.
- **Later phases (not this one)**: YAML-exposed pool settings (central integration); Micrometer
  metrics on pool usage and evictions, following the pattern of ADR 0075; a validation query on
  borrow for Trino (`testOnBorrow`, named in ADR 0092); an optional background sweeper for eager
  idle reclamation.

## Amendment (2026-12-23, ADR 0110)

Feature 082 implemented the optional validation on borrow (`testOnBorrow`) named above as a later phase, off by default, with a 5-second validation time-out. See [ADR 0110](0110-trino-test-on-borrow.md).

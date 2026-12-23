# 0110. The Trino pool gains an optional validation query on borrow (testOnBorrow), off by default

- **Status:** Accepted (implemented in feature 082, branch `feature/082-trino-test-on-borrow`)
- **Date:** 2026-12-23

## Context

ADR 0092 (feature 064) pooled the Trino connections but explicitly left usability on borrow at
`isClosed` only: "a connection that fails mid-query has already surfaced its error to the caller; a
`testOnBorrow` refinement is a named later phase". ADR 0098 (feature 070) added lazy eviction and
again named "a validation query on borrow for Trino (`testOnBorrow`)" as a later phase; ADR 0099
(feature 071) exposed the pool settings in YAML but deliberately gave Trino no
`validation-timeout`, because "the Trino pool has no validation query on borrow". This ADR is that
named phase.

The problem: a pooled physical connection lives until the pool recycles it or the infrastructure
drops it. ADR 0098's eviction defaults (10-minute idle time-out, 30-minute maximum lifetime)
recycle a connection *before* typical time limits, but a coordinator restart, a deploy or a network
device (load balancer, firewall) can drop a connection at any moment. A dropped connection that
still reports `isClosed() == false` is handed out and fails mid-query — the request surfaces the
existing source error although the pool could have detected the drop cheaply. PostgreSQL's pool
(ADR 0091) has validated on borrow from the start through `Connection.isValid(int)`.

The forces at play: the shared-file discipline of the feature branches — `DataSourceProperties`,
`ApplicationConfig` and `application.yml` are centrally owned, so the new settings must be
module-local with documented defaults and every bootstrap-facing signature must stay unchanged; the
project's rule (ADR 0099) that every existing configuration behaves byte-for-byte identical, so an
absent setting changes nothing; the pool's discipline that network I/O happens outside the lock;
the dependency-convergence rule and the pool's deliberately JDK-only character; and the cost of the
validation itself — on Trino a validation query is a real query to the coordinator, not a cheap
protocol check.

A driver fact decided the mechanism: the Trino JDBC driver's own `Connection.isValid(int)` cannot
be relied on. Verified against the pinned trino-jdbc 484: unless the driver property
`validateConnection=true` is set, `isValid` answers `true` after the `isClosed` check **without any
network round trip**; only with that property does it issue an HTTP HEAD to `/v1/statement`. The
pool therefore runs its own cheap validation query instead of delegating to the driver.

## Decision

- **`TrinoPoolConfig` gains two components, appended at the END** (insertion-position rule):
  `boolean testOnBorrow` and `Duration validationTimeout`. Documented defaults: `testOnBorrow`
  **false** — validation is **off by default**; `validationTimeout` **5 seconds**, mirroring the
  PostgreSQL pool's validation time-out. A null, zero or negative `validationTimeout` is refused
  with an `IllegalArgumentException`, consistent with the existing time-out validation. The
  previous two- and four-argument constructors are kept as overloads delegating with the documented
  defaults, so every existing call site — among them the bootstrap's `trinoPoolConfigOf`, which
  calls the four-argument constructor — compiles and behaves exactly as before.
- **Default off, stated plainly, and why.** Validation on borrow is **off by default**. The
  validation query costs an extra round trip to the coordinator on *every* borrow of an idle
  connection — on Trino that is a real `SELECT 1` query with planning and scheduling, not a
  protocol-level check — and the eviction defaults of ADR 0098 already recycle a connection before
  the time limits a coordinator or network device typically imposes. ADR 0092's original reasoning
  stands for the default: a connection that fails mid-query has already surfaced its error to the
  caller. A deployment whose infrastructure drops connections aggressively (load balancers with idle
  TCP time-outs, frequent coordinator restarts) opts in explicitly; until central integration
  exposes the setting in YAML, only a direct user of the adapter can.
- **The mechanism: a cheap validation query on idle connections, on borrow only.** When
  `testOnBorrow` is enabled, an idle connection polled on borrow must answer `SELECT 1` (with
  `Statement.setQueryTimeout(validationTimeout)`, rounded up to whole seconds and at least 1)
  before it is handed out. A connection that fails — any `SQLException`, including a dropped
  connection or a refused time-out — is physically closed, discarded and replaced; the borrow
  continues with a fresh connection or another idle one. A **fresh** connection is handed out
  without validation, exactly as before: it was just opened, and the boot-time probe already fails
  fast on an unreachable database. The driver's `isValid(int)` is deliberately not used (see
  Context).
- **Ordering: cheap checks first.** The expiry check (ADR 0098) and the `isClosed` check still run
  before the validation query, because they are cheap and need no network round trip; an expired or
  physically closed connection never wastes a validation round trip.
- **Network I/O stays outside the lock.** The validation query runs outside the `ReentrantLock`,
  mirroring the fresh-connection path: the polled connection is owned by the borrowing thread
  meanwhile and stays counted in `physicalCount`, so a slow round trip never blocks other borrowers
  or returns, and nothing leaks. If the pool closes while a connection is being validated, the
  connection is physically closed and the borrow fails — the same guard as the fresh-connection
  path. A failed validation frees the slot, signals one waiter and retries the borrow, so **the
  discard leaks no slot**; the bounded wait on an exhausted pool is unchanged.
- **Eviction, metrics and close are untouched.** A validation discard is a broken-connection
  discard, deliberately *not* metered as an eviction (ADR 0099 reserved broken-connection discards
  as their own meter, a later phase); a borrow that discards a broken connection and then succeeds
  meters one successful borrow and its acquisition time, validation time included. `release()` and
  `close()` are unchanged: return still checks `isClosed` only, and `close()` drains the idle queue
  without any validation round trip.
- **Every bootstrap-facing signature is unchanged.** `TrinoResourceRepository`'s constructors,
  `TrinoConnections.connect(...)` and all `TrinoConnectionPool` constructors are untouched; no
  repository line needed editing. As with ADRs 0092, 0098 and 0099, the new settings cannot yet be
  set from `application.yml`: exposing them (components appended at the END of
  `DataSourceProperties.TrinoPoolProperties` per the insertion-position rule, mapped in
  `ApplicationConfig.trinoPoolConfigOf`, a commented example in `application.yml`) remains a
  central integration step.

## Consequences

- A deployment that opts in never hands a dropped connection to a query: the connection fails the
  validation query on borrow, is physically closed and replaced, and the request succeeds on a
  fresh connection instead of failing mid-query with the source error.
- **Every existing configuration behaves exactly as before**: validation is off by default, the
  kept constructor overloads delegate with the documented defaults, and the whole pre-existing
  module suite stays green unchanged.
- The accepted cost when opted in: one extra coordinator round trip per borrow of an idle
  connection, bounded by `validationTimeout` (default 5 s) so a half-broken connection cannot hang
  a borrow; the borrow time-out bounds the wait for a connection, not the validation itself.
- No new dependency and no new thread: the module's pom is untouched, dependency convergence is
  unaffected, and the pool keeps its leak-proof close.
- The bootstrap compiles and is wired unchanged (verified by compiling `spiegel-bootstrap` against
  the changed module); bootstrapped deployments run with validation off until central integration
  exposes `test-on-borrow` and `validation-timeout` in YAML.
- **Later phases (not this one)**: YAML-exposed `test-on-borrow` / `validation-timeout` (central
  integration, which should also update the later-phase annotations in ADRs 0092, 0098 and 0099 and
  the `TrinoPoolProperties` javadoc that still call `testOnBorrow` a named later phase — shared
  documents, not edited under this feature's file ownership); broken-connection discards as their
  own meter (named in ADR 0099); an optional background sweeper for eager idle reclamation (ADR
  0098).

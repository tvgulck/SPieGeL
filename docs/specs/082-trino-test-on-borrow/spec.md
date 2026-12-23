# Feature 082: Trino pool validation on borrow — testOnBorrow (ADR 0110)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/082-trino-test-on-borrow` (feature 082)

---

## Problem Statement

Feature 064 (ADR 0092) pools the Trino connections in a JDK-only `TrinoConnectionPool` but
explicitly left usability on borrow at `isClosed` only — "a `testOnBorrow` refinement is a named
later phase". ADR 0098 (feature 070) added lazy eviction and named the validation query on borrow
again as a later phase; ADR 0099 (feature 071) exposed the pool settings in YAML but deliberately
gave Trino no `validation-timeout`, because the pool had no validation query on borrow.

Without validation on borrow, a pooled physical connection that the coordinator or a network device
has dropped — while still reporting `isClosed() == false` — is handed out and fails mid-query: the
request surfaces the existing source error although the pool could have detected the drop cheaply.
The eviction defaults of ADR 0098 recycle connections *before* typical infrastructure time limits,
but a coordinator restart or a load balancer's idle TCP time-out can drop a connection at any
moment. This feature implements the named phase **inside the Trino adapter module only**, with
module-local documented defaults, keeping every signature the bootstrap uses unchanged.

A driver fact shapes the mechanism: the Trino JDBC driver's own `Connection.isValid(int)` answers
`true` after the `isClosed` check without any network round trip unless the driver property
`validateConnection=true` is set (verified against the pinned trino-jdbc 484), so the pool runs its
own cheap validation query instead of delegating to the driver.

## Goals

- **Optional validation on borrow**: when `testOnBorrow` is enabled, an idle connection must answer
  a cheap validation query (`SELECT 1`, bounded by `validationTimeout`) before it is handed out; a
  connection that fails is physically closed, discarded and replaced, so a connection dropped by the
  coordinator or a network device never reaches a query.
- **Off by default, stated plainly**: `testOnBorrow` defaults to **false** — the validation query
  costs an extra round trip to the coordinator on every borrow, and the eviction defaults already
  recycle a connection before typical infrastructure time limits; a deployment that needs the
  protection opts in. With the setting disabled the pool behaves exactly as before.
- **Module-local configuration with documented defaults**: `TrinoPoolConfig` gains `testOnBorrow`
  (default **false**) and `validationTimeout` (default **5 seconds**, mirroring the PostgreSQL
  pool), appended at the END of the record; invalid values are refused.
- **Every bootstrap-facing signature unchanged**: the previous two- and four-argument
  `TrinoPoolConfig` constructors are kept as overloads delegating with the documented defaults, so
  the bootstrap's `trino-pool` mapping compiles and behaves unchanged; `TrinoResourceRepository`'s
  constructors, `TrinoConnections.connect(...)` and all pool constructors are untouched.
- **Existing guarantees intact**: eviction still runs before validation, the exhaustion wait is
  bounded as before, a validation discard leaks no pool slot, closing stays leak-proof, and the
  metrics are unchanged (a validation discard is not an eviction).
- **No new dependency and no new thread**: the validation query runs outside the lock, like opening
  a fresh connection; the module's pom is untouched.
- Tests covering **broken connection discarded on borrow, healthy connection reused, validation
  failure leaking no slot, the disabled setting behaving exactly as before**, and all pre-existing
  module tests green.

## Non-Goals

- **YAML-exposed settings yet**: `DataSourceProperties`, `ApplicationConfig` and `application.yml`
  are shared, centrally owned files; appending `test-on-borrow` / `validation-timeout` to the
  `trino-pool` group (insertion-position rule) and mapping them is a **central integration step**.
  Until then bootstrapped deployments run with validation off; only a direct user of the adapter
  can opt in.
- **Validating fresh connections**: a freshly opened connection is handed out without validation,
  exactly as before; the boot-time probe already fails fast on an unreachable database.
- **Validation on return**: `release()` still checks `isClosed` only, as in ADR 0092.
- **Relying on the driver's `Connection.isValid(int)`**: without `validateConnection=true` it does
  no round trip and cannot detect a dropped connection (trino-jdbc 484).
- **A broken-connection discard meter**: ADR 0099 deliberately reserved broken-connection discards
  as their own meter, a later phase; a validation discard is deliberately not metered as an
  eviction.
- **Changes to the PostgreSQL pool**, which already validates on borrow through `isValid` (ADR
  0091), or to any other adapter.
- **A background sweeper thread** or any change to eviction (ADR 0098); **pooling the health
  indicator's probe**, which stays the one-shot unpooled `TrinoConnections.connect(...)`.
- The opt-in Testcontainers test remains opt-in and skipped by default.

## User Stories

### Story 1: A dropped connection never reaches a query (opt-in)

**As an** operator whose Trino sits behind connection-dropping infrastructure
**I want** the pool to validate an idle connection before handing it out
**So that** a connection dropped by the coordinator or a network device is discarded instead of
failing my request mid-query

**Acceptance criteria:**

- [ ] **AC-1.1** With `testOnBorrow` enabled, an idle connection whose queries fail (dropped
  underneath the pool, `isClosed()` still false) fails the validation query on borrow, is
  physically closed, discarded and replaced; the borrow succeeds on a fresh connection that answers
  queries
- [ ] **AC-1.2** A healthy idle connection passes the validation query and is **reused**: sequential
  borrows open no new physical connection
- [ ] **AC-1.3** A fresh connection is handed out without validation, exactly as before

### Story 2: The discard leaks nothing and the pool's guarantees hold

**As a** developer maintaining the adapter
**I want** validation on borrow to leave eviction, exhaustion, close and metrics untouched
**So that** the pool stays leak-proof and observable exactly as before

**Acceptance criteria:**

- [ ] **AC-2.1** A failed validation frees the connection's slot: on a pool of size 1 the next
  borrow after a discard succeeds with a fresh connection instead of timing out
- [ ] **AC-2.2** The exhaustion behaviour is unchanged with validation enabled: holding the only
  connection, a borrow still fails within the borrow time-out
- [ ] **AC-2.3** The expiry check (ADR 0098) and the `isClosed` check run **before** the validation
  query — an expired connection is evicted without wasting a validation round trip
- [ ] **AC-2.4** `close()` drains the idle queue without any validation round trip, refuses new
  borrows, and a connection being validated when the pool closes is physically closed, not leaked
- [ ] **AC-2.5** Metrics are unchanged: a validation discard is not metered as an eviction, and a
  borrow that discards a broken connection and then succeeds meters one successful borrow

### Story 3: Off by default — existing behaviour byte-for-byte

**As a** deployer of SPieGeL with an existing `trino` data source
**I want** validation on borrow to be off unless I opt in, with the existing wiring untouched
**So that** upgrading changes no behaviour and costs no configuration change

**Acceptance criteria:**

- [ ] **AC-3.1** The documented defaults are `testOnBorrow` **false** and `validationTimeout`
  **5 seconds**, asserted by test
- [ ] **AC-3.2** With validation disabled, a dropped-but-not-closed connection is handed out as
  before: no validation query runs, the failure surfaces mid-query to the caller, and the
  connection is returned as-is
- [ ] **AC-3.3** The pre-feature constructor arities (two-argument and four-argument) keep compiling
  and delegate with the documented defaults; the bootstrap's `trino-pool` mapping (which calls the
  four-argument constructor) compiles and behaves unchanged
- [ ] **AC-3.4** A null, zero or negative `validationTimeout` is refused with an
  `IllegalArgumentException`

## Technical Design

- **`TrinoPoolConfig`** (extended record, module-local per ADR 0028, decision 4): components become
  `int maximumPoolSize`, `Duration borrowTimeout`, `Duration idleTimeout`, `Duration maxLifetime`,
  `boolean testOnBorrow`, `Duration validationTimeout` — the two new components **appended at the
  END** (insertion-position rule). New constants `DEFAULT_TEST_ON_BORROW = false` and
  `DEFAULT_VALIDATION_TIMEOUT = Duration.ofSeconds(5)`; the compact constructor additionally
  rejects a null, zero or negative `validationTimeout`; the previous two- and four-argument
  constructors are kept as overloads delegating with the documented defaults; `defaults()` returns
  all six settings; a package-private `validationTimeoutSeconds()` rounds the time-out up to whole
  seconds, at least 1, as `Statement.setQueryTimeout(int)` takes.
- **`TrinoConnectionPool`** (extended, JDK-only):
  - New fields `testOnBorrow` and `validationTimeoutSeconds`, taken from the config; new constant
    `VALIDATION_QUERY = "SELECT 1"`.
  - `getConnection()` gains an outer retry loop. The locked section is unchanged when validation is
    off (expiry check, `isClosed` check, hand-out; grow or await as before). When validation is on
    and an idle connection passes the cheap checks, the loop **breaks to validate outside the
    lock**, mirroring the fresh-connection path: the polled connection is owned by the borrowing
    thread meanwhile and stays counted in `physicalCount`.
  - `passesValidationQuery(Connection)` (new, private): runs `SELECT 1` with
    `setQueryTimeout(validationTimeoutSeconds)` on the physical connection; any `SQLException`
    fails the validation. The driver's `isValid(int)` is deliberately not used (see Problem
    Statement).
  - Validation passed: re-acquire the lock; if the pool closed meanwhile, physically close the
    connection and fail the borrow (the fresh-path guard); otherwise hand out. Validation failed:
    under the lock, physically close the connection, decrement `physicalCount`, signal one waiter,
    and retry the borrow — **no slot leaks**.
  - `release()`, `close()`, `evictLocked(...)`, `handOut(...)` and the meters are unchanged.
- **`TrinoResourceRepository` and `TrinoConnections`**: unchanged — no edited line; the new
  settings flow through the existing `TrinoPoolConfig` parameter.
- **Dependencies**: none added; the module's pom is untouched.

## Test Strategy

All tests run against **H2 in-memory**, with a `BreakingProvider` (an injected
`TrinoConnectionPool.ConnectionProvider`) that opens real H2 connections, counts opens/closes,
collects the raw physical connections, can **break** a connection underneath the pool — statement
execution then fails while `isClosed()` still reports false, the signature of a connection dropped
by the coordinator — and counts validation queries through the `setQueryTimeout` call only the
pool's validation makes. A `FakeTicker` is advanced by hand where eviction order is tested; no test
sleeps.

- `TrinoConnectionPoolTestOnBorrowTest` (new, 11 tests): a connection that fails the validation
  query is discarded on borrow and replaced (physically closed, fresh connection answers queries);
  a healthy connection is reused after passing validation (no new physical open, validation counted
  per borrow, fresh connections unvalidated); a validation failure leaks no pool slot (size-1 pool:
  borrow succeeds after the discard; exhaustion still fails within the borrow time-out); the
  disabled setting behaves exactly as before (four-argument constructor, dropped connection handed
  out, no validation query, mid-query failure, returned as-is); an expired connection is evicted
  before any validation query; closing drains idle connections without validating and refuses
  borrows; metrics unchanged (discard not an eviction, one metered borrow); the documented defaults
  keep validation off; the pre-feature constructors keep validation off with the documented
  defaults; invalid `validationTimeout` refused; `validationTimeoutSeconds()` rounding.
- Pre-existing tests, **unchanged and green**: `TrinoConnectionPoolTest` (10),
  `TrinoConnectionPoolEvictionTest` (10), `TrinoConnectionPoolMetricsTest` (5),
  `TrinoResourceRepositoryPoolTest` (3), `TrinoResourceRepositoryTest` (24); the opt-in
  `TrinoContainerTest` stays skipped by default (2).
- Executed with the prescribed command
  `mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-trino -am`
  on 2026-12-23: **BUILD SUCCESS** — Trino module **65 tests run, 0 failures, 0 errors, 2 skipped**
  (the opt-in container test); upstream modules built with `-am` also green (model 3, application
  28). Additionally `mvn ... test-compile -pl spiegel-bootstrap -am` was run to prove the bootstrap
  compiles unchanged against the extended record: **BUILD SUCCESS**, no bootstrap file modified.

# Feature 064: Trino connection pooling (FR-DS-02, phase 2)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/064-trino-pooling` (feature 064)

---

## Problem Statement

Feature 049 (ADR 0076) publishes a read-only Trino table as Linked Data over plain JDBC with **no
connection pooling beyond the `DriverManager` default**: every query — the boot-time probe and
every `findByResource` lookup — opens and closes its own connection. ADR 0076 explicitly postponed
pooling to "a later phase that touches only `TrinoConnections`", and listed connection pooling
among the "explicitly later phases, not silent gaps". That was right for phase 1's modest read
load, but under higher traffic a fresh Trino connection per request is expensive: the driver
connects lazily, so the cost surfaces on the first query of every request, and each connection
holds coordinator and worker resources on the Trino side.

Feature 064 implements the postponed phase: a **small JDK-only connection pool** inside
`spiegel-adapter-out-trino`, with **module-local documented defaults** and **unchanged
bootstrap-facing signatures**, so the bootstrap wiring of feature 049 keeps compiling and behaving
exactly as before.

## Goals

- A **`TrinoConnectionPool`** in the Trino adapter module pools the JDBC connections of one Trino
  data source: borrows hand out **logical connections** whose `close()` returns the physical
  connection to the pool, so the repository's try-with-resources shape is unchanged.
- **Bounded concurrency**: never more than `maximumPoolSize` physical connections (idle plus
  borrowed); when the pool is exhausted, a borrow waits up to `borrowTimeout` and then fails with
  an `SQLException` (which the repository turns into the existing `SourceException`) instead of
  queuing forever — and the failed borrow leaks no slot.
- **Module-local configuration with documented defaults**: a new `TrinoPoolConfig` record (ADR
  0028, decision 4) with `maximumPoolSize` default **4** and `borrowTimeout` default **30
  seconds**; invalid settings are refused.
- **Unchanged bootstrap-facing signatures**: `TrinoResourceRepository`'s four-argument constructor
  and `TrinoConnections.connect(...)` keep their exact signatures; `DataSourceProperties`,
  `ApplicationConfig` and the other shared bootstrap records are **not** edited.
- **No leaks**: a physically closed connection is discarded and never reused; closing the pool
  closes every idle connection and physically closes outstanding ones on return; a failing
  boot-time probe closes the half-built pool; closing a logical connection twice returns it only
  once.
- **No new dependencies**: the pool is JDK-only, so the dependency-convergence rule holds unchanged
  and the module's pom is untouched.
- The **fail-fast boot** of feature 049 is preserved: the probe query borrows from the lazily
  created pool, so an unreachable database or wrong credentials still fail the boot.

## Non-Goals

- **YAML-exposed pool settings**: the bootstrap's `DataSourceProperties` has no pool group and is
  shared with other features, so it is not edited here; bootstrap-wired repositories always run
  with the documented defaults. Appending a `trino-pool` group (insertion-position rule) and
  mapping it in `ApplicationConfig` is a **central integration step**, recorded as a limitation in
  ADR 0092.
- **Changes to the mapping, the lookup SQL or the literal/IRI rendering**: single-table,
  read-only, the subject-template id lookup and the column-to-predicate mapping are exactly
  feature 049's (plus feature 050's IRI-valued columns).
- **Pooling the health indicator's probe**: `TrinoConnections.connect(...)` stays the one-shot,
  unpooled `SELECT 1` probe; pooling a single probe connection would add nothing.
- **A validation query on borrow** (`testOnBorrow`): usability is `isClosed` only; a connection
  that fails mid-query has already surfaced its error to the caller. A named later phase.
- **Secret rotation without restart**: the credential key is resolved once at pool construction;
  rotating the secret requires a restart.
- **Pool metrics** (Micrometer gauges) and **pooling the PostgreSQL adapter** of feature 046,
  which still opens a connection per query — both named later phases in ADR 0092.
- **A pool library such as HikariCP**: considered and rejected (see ADR 0092); no dependency is
  added, so there is no new dependency resolution to verify.

## User Stories

### Story 1: Requests reuse connections instead of opening one per query

**As an** operator of a domain that publishes a Trino table
**I want** lookups to borrow and return pooled JDBC connections
**So that** publishing stays cheap under read load and the database sees bounded concurrency

**Acceptance criteria:**

- [ ] **AC-1.1** A borrowed connection answers queries, and closing it returns it to the pool
  instead of physically closing it (idle count rises, physical close count does not)
- [ ] **AC-1.2** A returned connection is **reused**: sequential borrows open no new physical
  connection while an idle one is available
- [ ] **AC-1.3** Under concurrent borrowers the pool never holds more than `maximumPoolSize`
  physical connections at any moment, and every borrow is returned
- [ ] **AC-1.4** The repository answers sequential lookups through the pool exactly as in feature
  049, with the same mapped triples and the same not-found behaviour

### Story 2: An exhausted pool fails a request in bounded time

**As a** visitor of a domain whose Trino source is under heavy load
**I want** a request that finds no free connection to fail within the borrow timeout
**So that** my request is not queued forever and the failure surfaces as the existing source error

**Acceptance criteria:**

- [ ] **AC-2.1** When all `maximumPoolSize` connections are borrowed and none is returned, a borrow
  fails with an `SQLException` after approximately `borrowTimeout`
- [ ] **AC-2.2** The timed-out borrow leaks no slot: once a connection is returned, the next borrow
  succeeds and reuses it
- [ ] **AC-2.3** In the repository, the pool's `SQLException` surfaces as the existing
  `SourceException` (the web layer's 502 source-error), never as an unbounded wait

### Story 3: No connection is leaked and no broken connection is reused

**As an** operator of a long-running deployment
**I want** the pool to close every physical connection it opened and to discard broken ones
**So that** the database and the JVM do not accumulate leaked connections

**Acceptance criteria:**

- [ ] **AC-3.1** Closing the pool physically closes every idle connection and refuses new borrows
- [ ] **AC-3.2** A connection still borrowed when the pool closes is physically closed when it is
  returned
- [ ] **AC-3.3** A physically closed connection is discarded on borrow or return and never handed
  out again; the next borrow opens a fresh connection
- [ ] **AC-3.4** Closing a logical connection twice returns it only once; two simultaneous borrows
  never share one physical connection; a logical connection refuses work after its close
- [ ] **AC-3.5** A failing boot-time probe closes the half-built pool before the `SourceException`
  propagates

### Story 4: The bootstrap wiring is unchanged and the pool life cycle is managed

**As a** deployer of SPieGeL with a `trino` data source
**I want** the feature-049 wiring to keep working unchanged, with documented pool defaults
**So that** upgrading costs no configuration change and shutdown closes the pool

**Acceptance criteria:**

- [ ] **AC-4.1** `TrinoResourceRepository(String, TrinoMapping, String, SecretStore)` and
  `TrinoConnections.connect(String, String, SecretStore)` keep their exact signatures; the
  bootstrap modules are not edited
- [ ] **AC-4.2** The four-argument constructor uses the documented defaults (`maximumPoolSize` 4,
  `borrowTimeout` 30 s); a new five-argument constructor accepts a module-local `TrinoPoolConfig`
- [ ] **AC-4.3** Invalid pool settings (size below 1, null or non-positive timeout) are refused
  with an `IllegalArgumentException`
- [ ] **AC-4.4** The repository implements `AutoCloseable`; closing it closes the pool, and further
  lookups fail with `SourceException` instead of opening new connections
- [ ] **AC-4.5** The boot-time probe still fails fast on an unreachable database, an unknown table
  or column, and wrong credentials; the credential key is resolved once per pool through the
  `SecretStore` port

## Technical Design

- **New `TrinoPoolConfig`** (record, package `…adapter.out.trino.repository`): components
  `int maximumPoolSize`, `Duration borrowTimeout`; constants `DEFAULT_MAXIMUM_POOL_SIZE = 4` and
  `DEFAULT_BORROW_TIMEOUT = Duration.ofSeconds(30)`; `defaults()` factory; compact-constructor
  validation. Module-local per ADR 0028, decision 4 — the adapter never depends on the bootstrap's
  configuration records.
- **New `TrinoConnectionPool`** (final class, `AutoCloseable`):
  - State guarded by one `ReentrantLock` with a `Condition` (`returned`): an idle `ArrayDeque`,
    the physical-connection count, and a `closed` flag. Physical connections are opened **outside**
    the lock (network I/O), with the slot reserved under the lock and released on failure.
  - `getConnection()`: re-checks under the lock — closed → `SQLException`; idle connection usable →
    wrap and return; idle connection physically closed → discard and re-check; count below the
    maximum → reserve a slot and open outside the lock; otherwise await the condition up to the
    remaining borrow timeout, then fail. An interrupt restores the interrupt flag and fails with an
    `SQLException`.
  - Logical connections are **JDK dynamic proxies** over the physical `Connection`: `close()`
    returns to the pool exactly once (`AtomicBoolean`), `isClosed()` reports the logical state,
    `equals`/`hashCode`/`toString` are identity-based, and any other method after close throws an
    `SQLException`.
  - `release(...)`: returns a usable connection to the idle deque, or discards it (physically
    closes, frees the slot) when the pool is closed or the connection is physically closed; signals
    one waiter either way. `close()`: marks closed, wakes all waiters, physically closes every idle
    connection.
  - Package-private seams for tests and monitoring: a `ConnectionProvider` functional interface
    (injects physical connections) and `idleCount()`/`borrowedCount()` metrics.
  - Public constructors take `(jdbcUrl, credentialKey, secretStore)` with defaults or with a
    `TrinoPoolConfig`; the credential key is resolved **once** via `TrinoConnections.credentials(...)`.
- **`TrinoConnections`**: `connect(...)` unchanged (delegates to the shared, package-private
  `credentials(...)` resolution); `credentialsOf(...)` unchanged. The health indicator keeps its
  one-shot unpooled probe.
- **`TrinoResourceRepository`**: the four-argument constructor delegates to the new five-argument
  one with `TrinoPoolConfig.defaults()`; the pool replaces the per-query `TrinoConnections.connect`
  calls in the probe query and in `findByResource`; a failing probe closes the pool before throwing
  `SourceException`; the class implements `AutoCloseable` (`close()` closes the pool), so Spring's
  bean destruction manages the pool without any bootstrap change.
- **Dependencies**: none added; the module's pom is unchanged.

## Test Strategy

All tests run against **H2 in-memory** (the lookup SQL is standard SQL), with a counting
`ConnectionProvider` that records physical opens/closes, the high-water mark of simultaneously open
connections, and the raw physical connections (so a test can break one underneath the pool).

- `TrinoConnectionPoolTest` (new, 10 tests): borrow/return accounting with a working `SELECT 1`;
  reuse of a returned connection (no second physical open); **concurrent borrowers** (8 threads ×
  25 borrows, maximum 3 — never more than 3 physical connections open at any moment, no errors, all
  returned); **borrow timeout** on an exhausted pool (fails after ~the timeout, leaks no slot);
  **pool close** (idle connection closed, borrows refused, outstanding connection closed on
  return); a **physically closed connection discarded** and replaced; **double close** returns once
  and post-close use fails; credentials resolved **once** per pool (and wrong credentials fail on
  first borrow); invalid `TrinoPoolConfig` refused; the documented defaults asserted.
- `TrinoResourceRepositoryPoolTest` (new, 3 tests): a repository built with custom pool settings
  answers sequential lookups like feature 049; `close()` closes the pool (further lookups fail with
  `SourceException`); a failing probe (unknown table) leaks no pool.
- `TrinoResourceRepositoryTest` (pre-existing, 17 tests): **green unchanged** — the feature-049
  behaviour is preserved through the pool.
- `TrinoContainerTest` (opt-in Testcontainers test against a real Trino): untouched, still skipped
  by default.
- Executed with the prescribed command
  `mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-trino -am`
  on 2026-12-23: **BUILD SUCCESS** — Trino module **31 tests run, 0 failures, 0 errors, 1 skipped**
  (the opt-in container test); upstream modules built with `-am` also green (model 3, application
  28).

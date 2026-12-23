# Feature 070: Pool connection eviction (ADR 0098)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/070-pool-eviction` (feature 070)

---

## Problem Statement

Feature 063 (ADR 0091) pools the PostgreSQL connections in a JDK-only `PostgresqlConnectionPool`
and feature 064 (ADR 0092) pools the Trino connections in a JDK-only `TrinoConnectionPool`; both
ADRs explicitly postponed "eviction of connections idle too long or past a maximum lifetime" to a
later phase. Without eviction a pooled physical connection lives until the database or a network
device drops it: a connection that is returned and never borrowed again holds a PostgreSQL backend —
or Trino coordinator and worker resources — indefinitely, and a connection the server has meanwhile
closed surfaces only through the validation on borrow (PostgreSQL) or as a mid-query failure
(Trino). This feature implements the postponed eviction **inside the two adapter modules only**,
with module-local, documented defaults, keeping every signature the bootstrap uses unchanged.

## Goals

- **Idle-time eviction**: a connection that has sat idle in the pool longer than `idleTimeout` is
  physically closed instead of handed out again.
- **Lifetime eviction**: a connection that has lived past `maxLifetime` (from the moment it was
  opened) is physically closed — on return instead of being pooled again, and on borrow instead of
  being handed out.
- **Borrows never hand out an expired connection**: an expired idle connection is discarded and the
  borrow continues with a fresh, usable connection.
- **Module-local configuration with documented defaults** in both modules: idle time-out **10
  minutes**, maximum lifetime **30 minutes**; invalid values (null, zero, negative) are rejected.
- **Every bootstrap-facing signature unchanged**: the repositories' constructors,
  `PostgresqlConnections.connect`, `TrinoConnections.connect`; no repository line needs editing.
- **No leaks**: closing the pool still physically closes every idle connection (expired or not) and
  every borrowed connection on return; exhaustion behaviour is unchanged.
- **No new dependency and no background thread**: eviction is lazy, on borrow and on return.
- Tests covering **idle eviction, lifetime eviction, expired connections not borrowed, validation
  on borrow still working, and leak-proof close races**, with all pre-existing module tests green in
  both modules; tests inject a ticker and never sleep.

## Non-Goals

- **Pool metrics (Micrometer)**: explicitly not this feature; they need bootstrap wiring and are a
  later phase (the pattern of ADR 0075).
- **YAML-configurable eviction settings yet**: `DataSourceProperties` and `ApplicationConfig` are
  shared, centrally owned files; pool groups appended at the END (insertion-position rule) and their
  mapping are a **central integration step**. Until then every source evicts with the documented
  defaults.
- **A background sweeper thread** reclaiming idle connections before they are next borrowed or the
  pool closes: rejected in ADR 0098; lazy eviction plus the leak-proof `close()` covers the
  operational need.
- **Changes to the mapping, the SQL, the subject-template matching or the literal/IRI rendering**:
  query behaviour is byte-for-byte the same, only the connection lifecycle changes.
- **A validation query on borrow for Trino** (`testOnBorrow`, named in ADR 0092): still a later
  phase; the existing `isClosed` check is unchanged.
- **Changes to the health indicators**: their probes deliberately stay unpooled.
- The opt-in Testcontainers tests remain opt-in and skipped by default.

## User Stories

### Story 1: A connection idle too long is recycled

**As an** operator of a domain whose table is published through SPieGeL
**I want** a pooled connection that has been idle too long to be physically closed
**So that** the database does not hold backends or coordinator resources for connections nobody uses

**Acceptance criteria:**

- [ ] **AC-1.1** A connection returned to the pool and left idle past `idleTimeout` is physically
  closed when it is next polled, and is never handed out
- [ ] **AC-1.2** The borrow that finds the expired idle connection succeeds with a fresh physical
  connection that answers queries (PostgreSQL: `totalCreated` increments; Trino: the provider opens
  a new connection)
- [ ] **AC-1.3** A connection idle *within* `idleTimeout` is still reused: no premature eviction

### Story 2: A connection past its maximum lifetime is recycled

**As an** operator whose database or network devices impose connection time limits
**I want** the pool to retire a connection before it has lived past `maxLifetime`
**So that** the pool recycles connections before the infrastructure drops them underneath it

**Acceptance criteria:**

- [ ] **AC-2.1** A borrowed connection that has lived past `maxLifetime` is physically closed on
  return instead of being pooled again (idle count and physical count drop)
- [ ] **AC-2.2** An idle connection past `maxLifetime` — even within its idle time-out — is
  physically closed on borrow and never handed out
- [ ] **AC-2.3** The next borrow after such an eviction opens a fresh connection that answers
  queries

### Story 3: Existing borrow guarantees are preserved

**As a** developer maintaining the adapters
**I want** eviction to leave validation on borrow and the exhaustion behaviour untouched
**So that** broken connections are still discarded and an exhausted pool still fails within the
borrow time-out

**Acceptance criteria:**

- [ ] **AC-3.1** PostgreSQL: a connection the database closed behind the pool's back is still
  detected by the validation on borrow, discarded and replaced
- [ ] **AC-3.2** Trino: a physically closed idle connection is still discarded on borrow and
  replaced
- [ ] **AC-3.3** The expiry check runs before the validation check and needs no network round-trip

### Story 4: Closing stays leak-proof, also when connections expire

**As an** operator restarting or stopping SPieGeL
**I want** every physical connection to be really closed when the pool closes, expired or not
**So that** no connection leaks on close races or shutdown

**Acceptance criteria:**

- [ ] **AC-4.1** `close()` physically closes every idle connection, including ones that expired
  while idle, and refuses new borrows
- [ ] **AC-4.2** A connection still borrowed when the pool closes is physically closed when
  returned — even when it has also expired — exactly once; a second return is a no-op
- [ ] **AC-4.3** All pre-existing pool and repository tests in both modules stay green unchanged

### Story 5: The configuration is module-local with documented defaults

**As a** deployer of SPieGeL
**I want** eviction to work out of the box with sane, documented defaults and the existing wiring
untouched
**So that** no configuration change is needed to benefit from eviction

**Acceptance criteria:**

- [ ] **AC-5.1** The defaults are idle time-out **10 minutes** and maximum lifetime **30 minutes**,
  documented on `PostgresqlPoolOptions` and `TrinoPoolConfig`
- [ ] **AC-5.2** Invalid settings — a null, zero or negative `idleTimeout` or `maxLifetime` — are
  rejected with an `IllegalArgumentException`
- [ ] **AC-5.3** The pre-eviction constructor arity of both records keeps compiling and gains the
  documented eviction defaults; the bootstrap-wired repository constructors are unchanged
- [ ] **AC-5.4** Tests advance an injected ticker by hand; no test sleeps to reach an eviction

## Technical Design

- **`PostgresqlPoolOptions`** (extended record, module-local per ADR 0028, decision 4): components
  become `int maxSize`, `Duration borrowTimeout`, `Duration validationTimeout`, `Duration
  idleTimeout`, `Duration maxLifetime`; new constants `DEFAULT_IDLE_TIMEOUT_SECONDS = 600`,
  `DEFAULT_MAX_LIFETIME_SECONDS = 1800`; the compact constructor additionally rejects null, zero or
  negative eviction time-outs; the previous three-argument constructor is kept as an overload
  delegating with the documented eviction defaults; `defaults()` returns all five settings.
- **`TrinoPoolConfig`** (extended record): components become `int maximumPoolSize`, `Duration
  borrowTimeout`, `Duration idleTimeout`, `Duration maxLifetime`; new constants
  `DEFAULT_IDLE_TIMEOUT = 10 min`, `DEFAULT_MAX_LIFETIME = 30 min`; same validation and the same
  kept two-argument overload; `defaults()` returns all four settings.
- **`PostgresqlConnectionPool`** (extended, JDK-only):
  - The idle `ArrayBlockingQueue` now holds a private holder `PooledConnection` (physical
    connection, `createdAtNanos`, `idleSinceNanos`) instead of a bare `Connection`; the holder
    travels with the physical connection through every borrow/return cycle and is stamped at
    creation (`tryGrow`) and at every return (`release`).
  - All time reading goes through an injectable `LongSupplier` ticker (default
    `System::nanoTime`); a package-private five-argument constructor accepts the ticker so tests
    advance time by hand.
  - `borrow()`: a polled idle connection that `isExpired` (idle too long **or** past its maximum
    lifetime, `now - since >= timeout`) is discarded — physically closed, counter decremented — and
    the loop retries; only then does the existing validation on borrow run. Fresh connections from
    `tryGrow` are handed out directly, as before.
  - `release()`: a connection past its maximum lifetime is physically closed instead of offered
    back to the idle queue; otherwise the existing paths are unchanged (closed pool, physically
    closed connection, the close-race re-check after the offer).
  - `close()`: drains the holder queue, physically closing every idle connection, expired or not.
- **`TrinoConnectionPool`** (extended, JDK-only): the same design under its `ReentrantLock`/
  `Condition` discipline — the idle `ArrayDeque` holds the same holder; `getConnection()` discards
  an expired polled connection under the lock and continues; the fresh-connection path stamps the
  holder after the open outside the lock; `release()` discards a connection that is closed-pool,
  lifetime-expired or physically closed, and otherwise stamps `idleSinceNanos` and offers it back;
  `close()` drains the holder queue. A package-private three-argument constructor
  `(ConnectionProvider, TrinoPoolConfig, LongSupplier)` injects the ticker for tests; the existing
  package-private two-argument constructor delegates with the system ticker.
- **Repositories and `*Connections` classes**: unchanged — no edited line; the bootstrap-wired
  constructors keep building the pools with the module-local defaults.
- **Dependencies**: none added; both modules' poms are untouched.

## Test Strategy

- `PostgresqlConnectionPoolEvictionTest` (new, 10 tests) against **H2 in-memory in PostgreSQL
  compatibility mode**, with a manually advanced `FakeTicker`: idle eviction on borrow (the expired
  physical connection — obtained via H2's `unwrap` — reports `isClosed()`, a fresh one is created
  and answers `SELECT 1`); lifetime eviction on return (idle and physical counts drop to zero, the
  physical connection is closed); lifetime eviction on borrow while still within the idle time-out;
  reuse within both time-outs (control: same physical connection, `totalCreated` stays 1); validation
  on borrow still discarding a connection closed behind the pool's back; `close()` physically closing
  expired idle connections and refusing borrows; a borrowed connection returned after close while
  expired being closed exactly once; the documented eviction defaults; the pre-eviction constructor
  gaining those defaults; rejection of null, zero and negative eviction settings.
- `TrinoConnectionPoolEvictionTest` (new, 10 tests) against **H2 in-memory**, with the same
  `FakeTicker` and a counting `ConnectionProvider` that collects the raw physical connections: the
  same eviction, reuse, discard-on-borrow and close-race scenarios, asserting physical closure
  through the collected connections and the provider's opened count; plus defaults, the kept
  two-argument constructor and validation of the new settings.
- Pre-existing tests, **unchanged and green**: `PostgresqlConnectionPoolTest` (9),
  `PostgresqlResourceRepositoryPoolingTest` (4), `PostgresqlResourceRepositoryTest` (15),
  `TrinoConnectionPoolTest` (10), `TrinoResourceRepositoryPoolTest` (3),
  `TrinoResourceRepositoryTest` (17); the opt-in `PostgresqlContainerTest` and `TrinoContainerTest`
  stay skipped by default.
- Run with
  `mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-postgresql,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-trino -am`
  (Java 21): **BUILD SUCCESS** — PostgreSQL module 39 tests, 0 failures, 1 skipped (the opt-in
  container test); Trino module 41 tests, 0 failures, 1 skipped.

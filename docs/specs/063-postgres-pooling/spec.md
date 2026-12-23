# Feature 063: PostgreSQL connection pooling (FR-DS-02, ADR 0091)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/063-postgres-pooling` (feature 063)

---

## Problem Statement

Feature 046 (ADR 0073) publishes a PostgreSQL table as Linked Data over plain JDBC, and ADR 0073
explicitly postponed connection pooling: every query opens and closes its own `DriverManager`
connection, with the recorded consequence that this is "right for phase 1's modest read load, wrong
for high traffic; a pooled `DataSource` is a later phase that touches only `PostgresqlConnections`".
Every request therefore pays a full connection establishment — TCP, TLS, authentication and a
backend process — against a PostgreSQL server with a finite connection budget (`max_connections`,
100 by default), and nothing bounds how many connections a burst of concurrent requests opens.
This feature implements the postponed pooling **inside the `spiegel-adapter-out-postgresql` module
only**, with module-local, documented defaults, keeping every signature the bootstrap uses
unchanged.

## Goals

- A **bounded pool of physical JDBC connections** per `postgresql` data source, living in the
  adapter module: sequential queries **reuse** a connection; at most `maxSize` physical connections
  exist; borrowers beyond that **wait up to the borrow time-out** and then fail with a clear
  `SQLException`.
- **Validation on borrow**: a connection the database has meanwhile closed is discarded and
  replaced, never handed out.
- **Module-local configuration** — the record `PostgresqlPoolOptions` with documented defaults
  (max size **10**, borrow time-out **30 s**, validation time-out **5 s**); invalid values are
  rejected.
- **Every bootstrap-facing signature unchanged**: the four-argument `PostgresqlResourceRepository`
  constructor and `PostgresqlConnections.connect`; the health indicator keeps probing with a fresh
  connection.
- **No new dependency**: a small JDK-only implementation; the module's `pom.xml` is unchanged.
- **No leaks**: closing the repository closes the pool and physically closes every connection; a
  failed boot leaks no connections.
- Tests covering **connection reuse, borrow/return, concurrent borrowers, the exhaustion time-out,
  validation on borrow and leak-free close**, with all pre-existing module tests staying green.

## Non-Goals

- **YAML-configurable pool settings yet**: `DataSourceProperties` and `ApplicationConfig` are
  shared, centrally owned files; a `postgresql-pool` group (appended at the END, per the
  insertion-position rule) and its mapping are a **central integration step**, recorded as a
  limitation in ADR 0091. Until then every source pools with the documented defaults.
- **Changes to the mapping, the SQL, the subject-template matching or the literal/IRI rendering**
  of features 046 and 050: the query behaviour is byte-for-byte the same, only the connection
  comes from the pool.
- **Pooling for other JDBC sources**: the Trino source (ADR 0076) records the same postponement; it
  is a later phase, not silently included here.
- **Pool metrics or metering** (borrows, wait time, exhaustion on a Micrometer counter, the pattern
  of ADR 0075): a later phase.
- **Eviction policies**: no maximum connection lifetime and no idle-time eviction; validation on
  borrow covers the stale-connection case.
- **Changes to the health indicator**: its probe deliberately stays unpooled — it must prove that a
  *fresh* connection can be opened.
- The opt-in Testcontainers test remains opt-in and skipped by default.

## User Stories

### Story 1: Sequential queries reuse one connection

**As an** operator of a domain whose PostgreSQL table is published through SPieGeL
**I want** consecutive requests to reuse a pooled connection instead of opening a new one each time
**So that** the database is not re-negotiated per request and the request latency drops

**Acceptance criteria:**

- [ ] **AC-1.1** The boot-time probe query and the first resource query share one physical
  connection: after construction the pool holds exactly one physical connection, idle
- [ ] **AC-1.2** Any number of sequential `findByResource` queries still needs exactly one physical
  connection (the pool's created-connection counter does not move)
- [ ] **AC-1.3** A returned connection is handed out again: after borrow and `close()`, the next
  borrow reuses the pooled connection instead of opening a new one, and a logically closed
  connection reports `isClosed() == true`

### Story 2: Concurrent borrowers are bounded and wait their turn

**As an** operator whose domain sees bursts of concurrent requests
**I want** at most `maxSize` physical connections and bounded waiting for the rest
**So that** the database's connection budget is respected and a burst degrades gracefully instead
of exhausting the server

**Acceptance criteria:**

- [ ] **AC-2.1** Under concurrent borrowers the pool never holds more than `maxSize` physical
  connections (idle plus borrowed)
- [ ] **AC-2.2** A borrower that finds the pool exhausted waits for a returned connection and
  succeeds once one is returned
- [ ] **AC-2.3** A borrower that waits longer than `borrowTimeout` fails with a `SQLException`
  naming the time-out and the pool size; the repository surfaces it as the usual `SourceException`
- [ ] **AC-2.4** Concurrent resource queries each answer their own row: eighty parallel queries
  over a pool of two all return the correct description

### Story 3: No leaks, and closing is honest

**As an** operator restarting or stopping SPieGeL
**I want** every physical connection to be really closed when the pool closes
**So that** the database sees no leaked backends and a stopped instance holds no connections

**Acceptance criteria:**

- [ ] **AC-3.1** `close()` on the pool (or the repository) physically closes every idle connection;
  connections still borrowed are physically closed when they are returned
- [ ] **AC-3.2** Borrowing after the close fails with a `SQLException`
- [ ] **AC-3.3** Closing a logical connection twice returns it to the pool only once
- [ ] **AC-3.4** A pooled connection that the database has closed behind the pool's back is
  detected by the validation on borrow, discarded, and replaced by a fresh connection
- [ ] **AC-3.5** A boot that fails on the probe query closes its pool again, so a failed boot leaks
  no connections; a mapping error opens no connection at all

### Story 4: The configuration is module-local with documented defaults

**As a** deployer of SPieGeL
**I want** pooling to work out of the box with sane, documented defaults and the existing wiring
untouched
**So that** no configuration change is needed to benefit from pooling

**Acceptance criteria:**

- [ ] **AC-4.1** The defaults are max size **10**, borrow time-out **30 s**, validation time-out
  **5 s**, documented on `PostgresqlPoolOptions`
- [ ] **AC-4.2** Invalid options — a `maxSize` below 1, a zero or negative time-out, a missing
  time-out — are rejected with an `IllegalArgumentException`
- [ ] **AC-4.3** The four-argument `PostgresqlResourceRepository` constructor used by the bootstrap
  pools with these defaults, and `PostgresqlConnections.connect` keeps its signature and behaviour
- [ ] **AC-4.4** All pre-existing module tests stay green unchanged

## Technical Design

- **`PostgresqlPoolOptions`** (new record, `repository` package, module-local per ADR 0028,
  decision 4): components `int maxSize`, `Duration borrowTimeout`, `Duration
  validationTimeout`; constants `DEFAULT_MAX_SIZE = 10`, `DEFAULT_BORROW_TIMEOUT_SECONDS = 30`,
  `DEFAULT_VALIDATION_TIMEOUT_SECONDS = 5`; a compact constructor rejecting a `maxSize` below 1 and
  null, zero or negative time-outs; `defaults()`; and `validationTimeoutSeconds()` rounding the
  validation time-out up to whole seconds (at least 1) for `Connection.isValid(int)`.
- **`PostgresqlConnectionPool`** (new, `AutoCloseable`, JDK-only):
  - State: the JDBC URL, credential key and `SecretStore` (passed through to
    `PostgresqlConnections.connect`, so credential resolution is unchanged); the options; an
    `ArrayBlockingQueue<Connection>` of idle physical connections with capacity `maxSize`; an
    `AtomicInteger` counting open physical connections (idle plus borrowed); a cumulative
    created-counter; an `AtomicBoolean` closed flag.
  - `borrow()`: poll the idle queue; a polled connection is handed out only when
    `!isClosed() && isValid(validationTimeoutSeconds)` — otherwise it is discarded (physically
    closed, counter decremented) and the loop retries. When the queue is empty, a CAS loop on the
    counter opens a fresh physical connection while below `maxSize`. When the pool is exhausted,
    the borrow waits on the queue with the remaining part of the `borrowTimeout` deadline and then
    throws a `SQLException` naming the time-out and `maxSize`; an interrupt restores the interrupt
    flag and throws. Borrowing while closed throws.
  - Logical connections are **JDK dynamic proxies** over the physical connection: every method
    delegates, except `close()` — which returns the connection to the pool exactly once
    (idempotent) — and `isClosed()`, which is also true once returned. Returning offers the
    connection back to the idle queue (capacity guarantees the offer always fits); when the pool
    has closed, or the connection is no longer open, it is physically closed instead, with a
    re-check after the offer so a close racing a return cannot strand a connection.
  - `close()`: flips the closed flag and drains the idle queue, physically closing each connection;
    borrowed connections are physically closed when returned. Accessors `physicalCount()`,
    `idleCount()`, `totalCreated()`, `isClosed()` expose the pool state for tests and a future
    operational wiring.
- **`PostgresqlResourceRepository`**: the feature-046 four-argument constructor is unchanged and
  delegates to a new five-argument constructor accepting `PostgresqlPoolOptions` (with
  `defaults()`); the `jdbcUrl`/`credentialKey`/`secretStore` fields move into the pool. The pool is
  created only after the mapping validates; the boot-time probe query borrows from it (and returns
  the connection, which the first query reuses); a probe `SQLException` closes the pool and throws
  the usual `SourceException`. `findByResource` borrows instead of calling
  `PostgresqlConnections.connect`. The repository implements `AutoCloseable` — `close()` closes the
  pool, which Spring calls at shutdown through destroy-method inference — and exposes a
  package-private `pool()` accessor for tests.
- **`PostgresqlConnections`**: unchanged — still the pool's physical-connection factory and the
  health indicator's (deliberately unpooled) probe.
- **Dependencies**: none added; the module's `pom.xml` is untouched, so the enforcer's
  dependency-convergence rule and the central Maven settings are unaffected. HikariCP was
  considered and rejected (ADR 0091).

## Test Strategy

- `PostgresqlConnectionPoolTest` (new) against **H2 in-memory in PostgreSQL compatibility mode**:
  five sequential borrow/return cycles need exactly one physical connection (reuse); two concurrent
  borrows grow the pool to two and a later borrow reuses a returned one; a double `close()` returns
  a connection only once; an exhausted pool (max size 1, 300 ms time-out) fails the second borrow
  with a `SQLException` naming the time-out and recovers once the held connection is returned;
  twelve threads × 25 borrows over a pool of three never exceed the pool size, never fail, and end
  with every connection idle; a connection physically closed behind the pool's back (via H2's
  `unwrap`) is discarded on borrow and replaced; `close()` physically closes idle connections,
  forbids new borrows, and closes borrowed connections on return — proven by an in-memory database
  **without** `DB_CLOSE_DELAY=-1` disappearing once the pool closes, so a fresh connection finds no
  table; the documented defaults and the rejection of invalid options.
- `PostgresqlResourceRepositoryPoolingTest` (new): the probe and four queries reuse one physical
  connection; the default constructor pools with the defaults; eighty concurrent queries over a
  pool of two each answer their own row with at most two physical connections; closing the
  repository closes the pool.
- `PostgresqlResourceRepositoryTest` (pre-existing, **unchanged**): all 15 tests stay green —
  mapping, SQL, template matching, credentials and fail-fast behaviour are untouched.
- `PostgresqlContainerTest` (pre-existing, **unchanged**): the opt-in Testcontainers test against a
  real PostgreSQL 16 still runs only with `-Dspiegel.test.postgresql.testcontainers=true` and is
  skipped by default.
- Run with
  `mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-postgresql -am`
  (Java 21): 29 tests in the module, 0 failures, 1 skipped (the opt-in container test).

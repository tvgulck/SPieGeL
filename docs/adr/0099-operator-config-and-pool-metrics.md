# 0099. The pool, file-reader and refresh settings become operator configuration, and both pools gain Micrometer metrics

- **Status:** Accepted (implemented in feature 071, branch `feature/071-operator-config-metrics`)
- **Date:** 2026-12-23

## Context

Five earlier ADRs each shipped their settings **module-local with documented defaults** because the
shared bootstrap records were frozen under the shared-file discipline of the feature branches, and
each named the same later phase: ADR 0091 (PostgreSQL pooling) and ADR 0092 (Trino pooling) deferred
"a `postgresql-pool` / `trino-pool` group appended at the END of `DataSourceProperties`" and
"Micrometer metrics on pool usage (borrows, wait time, exhaustion), following the pattern of ADR
0075"; ADR 0093 (CSV large-file reader) and ADR 0094 (JSON large-file reader) deferred the per-source
threshold as "a central-integration later phase, not a silent gap"; ADR 0097 (parallel cache refresh)
left the parallelism a module-local constant that "central integration may expose later"; ADR 0098
(pool eviction) deferred both the YAML-exposed eviction settings and the pool metrics. Feature 071 is
that central integration step, and this wave's file ownership finally covers the bootstrap *and* the
four outbound adapters at once, so the step can be taken without touching another feature's files.

The forces at play: every existing configuration must behave **byte-for-byte identical**, so the
shipped defaults are exactly the current module-local defaults and an absent setting changes
nothing; the **insertion-position rule** — new components go at the END of a record and every
canonical-constructor call site repo-wide is swept (compile-driven); invalid settings must **fail
the boot at the mapping**, like an invalid layout rule (the pattern of ADR 0075); the hexagonal rule
that outbound adapters own their configuration types (ADR 0028, decision 4) — the bootstrap maps YAML
to the adapters' own records, never the reverse; the project's **dependency-convergence rule** for
the Micrometer dependency the two adapter modules gain; and the operational wish that pool behaviour
be observable on the actuator's metrics endpoint **without changing behaviour when no registry is
present**.

## Decision

**Part (a) — the module-local settings become documented configuration.**

- **`DataSourceProperties` gains four components, appended at the END** (after `xmlMapping`, per the
  insertion-position rule): **`postgresqlPool`** — a `PostgresqlPoolProperties` group (`maxSize`,
  `borrowTimeout`, `validationTimeout`, `idleTimeout`, `maxLifetime`, all nullable) bound from
  `postgresql-pool.*`; **`trinoPool`** — a `TrinoPoolProperties` group (`maximumPoolSize`,
  `borrowTimeout`, `idleTimeout`, `maxLifetime`) bound from `trino-pool.*`; **`csvMaxInMemoryRows`**
  (`Integer`, from `csv-max-in-memory-rows`); and **`jsonStreamThresholdBytes`** (`Long`, from
  `json-stream-threshold-bytes`). A `null` component means "not configured" and takes the documented
  default at the mapping.
- **`SpiegelProperties` gains `cacheRefreshParallelism`** (`Integer`, from
  `spiegel.cache-refresh-parallelism`), appended at the END. It is deliberately a **deployment-wide**
  knob, not a per-tenant setting: ADR 0097 records that the parallelism bounds the load *one
  deployment* puts on its stores, and the per-tenant records belong to another feature's files.
- **`ApplicationConfig` maps the groups onto the adapters' own records** (ADR 0028, decision 4):
  `postgresqlPool` → `PostgresqlPoolOptions` and `trinoPool` → `TrinoPoolConfig` — an absent group
  maps to `defaults()`, a partial group keeps the documented default for every setting it omits, and
  an invalid value (a size below 1, a non-positive time-out) fails the boot at the mapping with the
  `IllegalArgumentException` of the adapter's own record, like an invalid layout rule.
  `csvMaxInMemoryRows` → the CSV repository's explicit-threshold constructor (absent →
  `CsvTable.DEFAULT_MAX_IN_MEMORY_ROWS`; a negative value fails the boot as a `SourceException`).
  `jsonStreamThresholdBytes` → `JsonReaderSettings` (absent → the resolution of ADR 0094 unchanged:
  system property, then environment variable, then the documented default; a negative value fails the
  boot as a `SourceException`). `cacheRefreshParallelism` → a new `CacheRefresher` constructor
  overload (absent → `DEFAULT_PARALLELISM`; below 1 → `IllegalArgumentException` at the mapping).
- **The health indicator probes with the same thresholds** the repository uses, so a large csv/json
  source is parsed without being retained on the probe either.
- **Every canonical-constructor call site is swept**: the 19 `new DataSourceProperties(...)` and 23
  `new SpiegelProperties(...)` sites (all in bootstrap tests) gained their trailing `null`s, and the
  three direct `resourceRepository(...)` bean calls gained the meter-registry provider argument.
  Commented examples of every new key were added to `application.yml`.
- **Trino deliberately has no `validation-timeout`**: the Trino pool has no validation query on
  borrow (ADR 0092), so there is no such module-local setting to expose; `testOnBorrow` remains a
  named later phase. The task's "Trino pool (idem)" is read as "the same treatment", not as
  inventing a setting the pool does not have.

**Part (b) — Micrometer metrics on both pools, following the pattern of ADR 0075.**

- Both pools accept an **optional `MeterRegistry`** (a nullable constructor argument; `null` meters
  nothing and the pool behaves exactly as before — the same guard-clause pattern as `CacheRefresher`
  and `AsyncEventPublisher`). Four signals are metered, all tagged **`kind=postgresql` /
  `kind=trino`** so one dashboard panel serves both pools:
  - **`spiegel.pool.borrows`** (counter): every successful borrow;
  - **`spiegel.pool.borrow.wait`** (timer): the acquisition time of every successful borrow, from
    the call until the logical connection is handed out — near zero when the pool serves from idle,
    up to the borrow time-out when it was exhausted (the well-known HikariCP acquisition-time
    semantics);
  - **`spiegel.pool.exhaustions`** (counter): every borrow that fails because no connection became
    available within the borrow time-out;
  - **`spiegel.pool.evictions`** (counter): every connection physically closed because it was idle
    too long or past its maximum lifetime (ADR 0098), on borrow or on return — deliberately *not*
    the discard of a broken connection and not the `close()` drain, which are different events.
- The repositories gain **six-argument overloads** carrying the registry; every existing constructor
  delegates with `null`, so all pre-existing call sites and tests are unchanged. `ApplicationConfig`
  passes `meterRegistry.getIfAvailable()` through the `resourceRepository` bean into the two JDBC
  repositories.
- **`io.micrometer:micrometer-core` is added to the two adapter poms without a version**: the Spring
  Boot BOM manages it (the same dependency the REST adapter already declares), so the enforcer's
  dependency-convergence rule holds. The pools themselves remain JDK-only — no pool library is
  introduced.

## Consequences

- An operator can tune every pool, file-reader and refresh setting from `application.yml`; every
  omitted setting keeps its documented default, so **every existing configuration behaves exactly as
  before** — verified by the whole pre-existing suite staying green unchanged.
- Pool behaviour is observable on the actuator's metrics endpoint: borrows, acquisition wait,
  exhaustion and evictions per kind, next to the existing `spiegel.cache.refresh.failures` and
  `spiegel.search.source_failures` meters.
- Invalid values fail the boot at the mapping, consistently with ADR 0075's pattern for tenant
  settings; the JSON threshold's precedence is now YAML → system property → environment variable →
  documented default (YAML wins when present; absent YAML resolves exactly as before feature 071).
- The two adapter modules gain a BOM-managed Micrometer dependency; dependency convergence is
  verified by the enforcer in the build. `CsvResourceRepository.isStreaming()` was widened from
  package-private to public so the bootstrap's wiring tests (and operational tooling) can observe the
  read mode, mirroring `JsonResourceRepository.isStreaming()`.
- **Later phases (not this one)**: a validation query on borrow for Trino (`testOnBorrow`, ADR
  0092); an optional background sweeper for eager idle reclamation (ADR 0098); broken-connection
  discards as their own meter; the documentation navigation entries (ADR index, mkdocs nav), which
  central integration adds after this branch merges.

## Amendment (2026-12-23, ADR 0110)

Feature 082 implemented the optional validation on borrow (`testOnBorrow`) named above as a later phase, off by default, with a 5-second validation time-out. See [ADR 0110](0110-trino-test-on-borrow.md).

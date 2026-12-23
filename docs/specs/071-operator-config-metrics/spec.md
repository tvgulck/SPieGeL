# Feature 071: Operator configuration and metrics for the pool, file-reader and refresh mechanisms (ADR 0099)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/071-operator-config-metrics` (feature 071)

---

## Problem Statement

Features 063–070 shipped the PostgreSQL and Trino connection pools (ADRs 0091/0092), the CSV and
JSON large-file readers (ADRs 0093/0094), the parallel cache refresh (ADR 0097) and the pool
connection eviction (ADR 0098) with **module-local settings and documented defaults**: under the
shared-file discipline of the feature branches the bootstrap's configuration records were frozen, so
no setting could be carried through `application.yml` and no pool metric could be wired through the
actuator's `MeterRegistry`. Every one of those ADRs named the same later phase — expose the settings
as YAML configuration appended at the END of the shared records, and meter the pools on Micrometer
following ADR 0075 — and recorded the deferral as an explicit limitation, not a silent gap. This
feature is that central integration step: it owns the bootstrap and the four outbound adapters at
once, so it can append the configuration groups, map them onto the adapters' own records, sweep every
canonical-constructor call site, and wire the pools' metrics through the existing `MeterRegistry` —
with the current module-local defaults as the shipped defaults, so every existing configuration
behaves identically.

## Goals

- **PostgreSQL pool configurable**: `postgresql-pool.max-size`, `borrow-timeout`,
  `validation-timeout`, `idle-timeout`, `max-lifetime` on a `postgresql` data source, mapped onto
  `PostgresqlPoolOptions`; defaults 10, 30 s, 5 s, 10 min, 30 min.
- **Trino pool configurable**: `trino-pool.maximum-pool-size`, `borrow-timeout`, `idle-timeout`,
  `max-lifetime` on a `trino` data source, mapped onto `TrinoPoolConfig`; defaults 4, 30 s, 10 min,
  30 min. No `validation-timeout`: the Trino pool has no validation on borrow (ADR 0092).
- **CSV threshold configurable**: `csv-max-in-memory-rows` (default `CsvTable.DEFAULT_MAX_IN_MEMORY_ROWS`
  = 50 000); **JSON threshold configurable**: `json-stream-threshold-bytes` (default 10 MiB; absent →
  the ADR 0094 resolution unchanged: system property, environment variable, default).
- **Cache-refresh parallelism configurable**: the deployment-wide `spiegel.cache-refresh-parallelism`
  (default `CacheRefresher.DEFAULT_PARALLELISM` = 4), deliberately not a per-tenant setting.
- **Insertion-position rule honoured**: every new component appended at the END of its record; every
  canonical-constructor call site repo-wide swept; existing defaults keep every existing configuration
  behaving exactly as before.
- **Invalid settings fail the boot at the mapping**, like an invalid layout rule (ADR 0075 pattern).
- **Pool metrics on Micrometer**, following ADR 0075: `spiegel.pool.borrows` (counter),
  `spiegel.pool.borrow.wait` (timer), `spiegel.pool.exhaustions` (counter), `spiegel.pool.evictions`
  (counter), all tagged `kind=postgresql` / `kind=trino`, wired through the existing `MeterRegistry`;
  **no behaviour change when no registry is present**.
- Tests covering **binding, mapping and defaults in the bootstrap, the pool metrics in both adapter
  modules, and the registry wiring**, with all pre-existing tests in the owned modules green.

## Non-Goals

- **No behaviour change for existing configurations**: absent settings resolve to exactly the
  module-local defaults of ADRs 0091–0098; the JSON threshold without a YAML key resolves through the
  system property / environment variable / default chain exactly as feature 066 shipped it.
- **No new settings invented**: only the existing module-local settings are exposed. In particular no
  Trino `validation-timeout` (there is no validation on borrow to configure; `testOnBorrow` remains a
  named later phase of ADR 0092) and no new tenant configuration.
- **No changes to the REST adapter, `spiegel-application`, `TenantConfiguration`/`TenantProperties`/
  `EndpointConfiguration`/`EndpointProperties`/`EventPublishing`, or the navigation files**
  (`mkdocs.yml`, `docs/adr/README.md`, `docs/analysis/06-open-questions.md`): those are other
  features' files or centrally updated after integration.
- **No pool library**: the pools stay JDK-only; the only new dependency is BOM-managed
  `micrometer-core` in the two JDBC adapter modules.
- **No new meters beyond the four named signals**: broken-connection discards and `close()` drains
  are deliberately not counted as evictions; further meters are a later phase.
- **No background sweeper** for eager idle reclamation (ADR 0098's named later phase).

## User Stories

### Story 1: An operator tunes the PostgreSQL pool from YAML

**As an** operator of a deployment whose PostgreSQL source sees heavier traffic
**I want** to raise the pool's max size and time-outs from `application.yml`
**So that** the pool fits my database's connection budget without a rebuild

**Acceptance criteria:**

- [ ] **AC-1.1** `postgresql-pool.max-size`, `borrow-timeout`, `validation-timeout`, `idle-timeout`
  and `max-lifetime` bind from YAML onto `DataSourceProperties.postgresqlPool`
- [ ] **AC-1.2** The bootstrap maps the group onto `PostgresqlPoolOptions`: every configured value is
  applied, every omitted setting keeps its documented default
- [ ] **AC-1.3** An absent group maps to `PostgresqlPoolOptions.defaults()` — a source without the
  group pools exactly as before feature 071
- [ ] **AC-1.4** An invalid value (max size below 1, a non-positive time-out) fails the boot at the
  mapping with an `IllegalArgumentException`

### Story 2: An operator tunes the Trino pool from YAML

**As an** operator of a deployment with a Trino source
**I want** to tune `trino-pool.maximum-pool-size`, `borrow-timeout`, `idle-timeout` and
`max-lifetime` from `application.yml`
**So that** the pool fits my coordinator's resources without a rebuild

**Acceptance criteria:**

- [ ] **AC-2.1** The four `trino-pool.*` keys bind onto `DataSourceProperties.trinoPool`
- [ ] **AC-2.2** The bootstrap maps the group onto `TrinoPoolConfig` with the documented defaults for
  every omitted setting; an absent group maps to `TrinoPoolConfig.defaults()`
- [ ] **AC-2.3** An invalid value fails the boot at the mapping with an `IllegalArgumentException`
- [ ] **AC-2.4** No `validation-timeout` key exists: the Trino pool has no validation on borrow
  (ADR 0092)

### Story 3: An operator tunes the file-reader thresholds from YAML

**As an** operator publishing large CSV or JSON extracts
**I want** `csv-max-in-memory-rows` and `json-stream-threshold-bytes` per data source
**So that** I control when a source streams instead of holding the file in memory

**Acceptance criteria:**

- [ ] **AC-3.1** Both keys bind onto the data source's properties
- [ ] **AC-3.2** A configured CSV threshold reaches the repository: a file above it streams
  (`isStreaming()`), a file below it stays in memory; an absent threshold keeps
  `CsvTable.DEFAULT_MAX_IN_MEMORY_ROWS`
- [ ] **AC-3.3** A configured JSON threshold reaches the repository: a file-based source above it
  streams (`isStreaming()`); an absent threshold resolves exactly as feature 066 shipped (system
  property, environment variable, documented default)
- [ ] **AC-3.4** A negative threshold fails the boot as a `SourceException`, at the mapping
- [ ] **AC-3.5** The health indicator probes csv/json sources with the same configured thresholds as
  the repository

### Story 4: An operator tunes the cache-refresh parallelism from YAML

**As an** operator whose deployment refreshes many cached descriptions
**I want** `spiegel.cache-refresh-parallelism` as a deployment-wide knob
**So that** I bound the concurrent load one deployment puts on its stores

**Acceptance criteria:**

- [ ] **AC-4.1** `spiegel.cache-refresh-parallelism` binds onto `SpiegelProperties`
- [ ] **AC-4.2** The configured value reaches the `CacheRefresher`; an absent value keeps
  `CacheRefresher.DEFAULT_PARALLELISM` (4)
- [ ] **AC-4.3** A value below 1 fails the boot at the mapping with an `IllegalArgumentException`
- [ ] **AC-4.4** The knob is deployment-wide, not a per-tenant setting (ADR 0097)

### Story 5: An operator watches the pools on the metrics endpoint

**As an** operator running SPieGeL with the actuator
**I want** pool borrows, wait time, exhaustion and evictions on Micrometer meters
**So that** I see pool pressure and stale-connection eviction without digging through logs

**Acceptance criteria:**

- [ ] **AC-5.1** Every successful borrow increments `spiegel.pool.borrows` and records its
  acquisition time on `spiegel.pool.borrow.wait`, tagged `kind=postgresql` / `kind=trino`
- [ ] **AC-5.2** A borrow that fails on the borrow time-out increments `spiegel.pool.exhaustions`
- [ ] **AC-5.3** A connection physically closed for idle-timeout or max-lifetime expiry (on borrow or
  on return) increments `spiegel.pool.evictions`; broken-connection discards and `close()` drains are
  not counted
- [ ] **AC-5.4** The bootstrap wires the actuator's `MeterRegistry` into both pools through the
  `resourceRepository` bean
- [ ] **AC-5.5** Without a registry (no actuator, a plain unit test) nothing is metered and the pools
  behave exactly as before

## Technical Design

- **`DataSourceProperties`** (bootstrap, `config` package): four components appended at the END after
  `xmlMapping` — `PostgresqlPoolProperties postgresqlPool` (`Integer maxSize`, `Duration
  borrowTimeout`, `Duration validationTimeout`, `Duration idleTimeout`, `Duration maxLifetime`),
  `TrinoPoolProperties trinoPool` (`Integer maximumPoolSize`, `Duration borrowTimeout`, `Duration
  idleTimeout`, `Duration maxLifetime`), `Integer csvMaxInMemoryRows`, `Long
  jsonStreamThresholdBytes`. All components nullable; `null` means "not configured".
- **`SpiegelProperties`**: `Integer cacheRefreshParallelism` appended at the END.
- **`ApplicationConfig`**: `postgresqlPoolOptionsOf` / `trinoPoolConfigOf` (package-private static,
  so the mapping tests can pin them directly) map the groups onto the adapters' records — absent
  group → `defaults()`, partial group → per-setting defaults, invalid → the adapter record's
  `IllegalArgumentException`. `csvRepository` passes the configured threshold (or
  `CsvTable.DEFAULT_MAX_IN_MEMORY_ROWS`) to the five-argument `CsvResourceRepository`;
  `jsonRepository` builds `JsonReaderSettings` from the configured threshold or falls back to
  `JsonReaderSettings.resolve()`; `cacheRefresher` passes the configured parallelism (or
  `DEFAULT_PARALLELISM`) to the new `CacheRefresher` overload `(cache, settings, clock, registry,
  parallelism)`; `resourceRepository` gains an `ObjectProvider<MeterRegistry>` parameter and passes
  `getIfAvailable()` into the two JDBC repository builders.
- **`CacheRefresher`**: the new five-argument overload delegates with `DEFAULT_TICK_SECONDS` and a
  `Random` jitter source; a public `parallelism()` accessor exposes the value for tests and
  operational wiring.
- **`PostgresqlConnectionPool` / `TrinoConnectionPool`**: a nullable `MeterRegistry` field with new
  constructor overloads (public with registry; package-private with ticker + registry for tests);
  public meter-name constants `BORROWS_METER`, `BORROW_WAIT_METER`, `EXHAUSTIONS_METER`,
  `EVICTIONS_METER`. Metering points: the hand-out of every successful borrow (counter + timer,
  acquisition time measured on the pool's own ticker), the borrow-time-out failure (exhaustion
  counter), and the two expiry-discard sites of ADR 0098 (eviction counter, via a dedicated `evict`/
  `evictLocked` helper so broken-connection discards and close drains are never counted). All
  metering is guarded by `registry != null`.
- **`PostgresqlResourceRepository` / `TrinoResourceRepository`**: new six-argument overloads
  `(jdbcUrl, mapping, credentialKey, secretStore, poolOptions/poolConfig, meterRegistry)`; every
  existing constructor delegates with `null`.
- **`DataSourceHealthIndicator`**: probes csv with `CsvTable.load(url, threshold)` and json with
  `JsonTable.load(url, rowsPointer, settings)` using the same configured thresholds as the
  repository.
- **`CsvResourceRepository.isStreaming()`** widened from package-private to public (mirroring
  `JsonResourceRepository.isStreaming()`) so wiring tests and tooling can observe the read mode.
- **POMs**: `io.micrometer:micrometer-core` without a version added to
  `spiegel-adapter-out-postgresql` and `spiegel-adapter-out-trino` (Spring Boot BOM-managed, the same
  dependency the REST adapter declares; the enforcer's dependency-convergence rule holds).
- **`application.yml`**: commented examples of `postgresql-pool.*`, `trino-pool.*`,
  `csv-max-in-memory-rows`, `json-stream-threshold-bytes` and `cache-refresh-parallelism`, with their
  defaults; the stale "no connection pooling" comments of the PostgreSQL/Trino blocks corrected.
- **Call-site sweep**: 19 `new DataSourceProperties(...)` and 23 `new SpiegelProperties(...)` sites
  (all in bootstrap tests) gained trailing `null`s; the three direct `resourceRepository(...)` bean
  calls gained a meter-registry provider argument (`TestMeterRegistryProviders`, a small test stub of
  `ObjectProvider<MeterRegistry>`).

## Test Strategy

- **`DataSourcePoolBindingTest`** (bootstrap, new): the `postgresql-pool.*`, `trino-pool.*`,
  `csv-max-in-memory-rows`, `json-stream-threshold-bytes` and `cache-refresh-parallelism` keys bind
  from a `MockEnvironment` through Spring's `Binder`; all absent when not configured.
- **`ApplicationConfigPoolSettingsTest`** (bootstrap, new, 17 tests): the pool groups map onto
  `PostgresqlPoolOptions`/`TrinoPoolConfig` — absent → defaults, full → configured, partial →
  defaults for the omitted, invalid → `IllegalArgumentException`; the CSV/JSON thresholds reach the
  repositories built through the `resourceRepository` bean (`isStreaming()` true/false; negative →
  `SourceException`); the parallelism reaches the refresher (configured / default / invalid).
- **`ApplicationConfigPoolMetricsTest`** (bootstrap, new): against H2 in-memory, the bean wired with
  a `SimpleMeterRegistry` shows the boot probe's and the query's borrows on `spiegel.pool.borrows`
  and `spiegel.pool.borrow.wait` tagged by kind, and the other kind's meters stay untouched.
- **`PostgresqlConnectionPoolMetricsTest`** (adapter, new, 5 tests) and
  **`TrinoConnectionPoolMetricsTest`** (adapter, new, 5 tests): borrows counted and timed;
  exhaustion metered on a timed-out borrow (and never counted as a borrow); idle eviction on borrow
  and lifetime eviction on return metered through an injected, hand-advanced ticker (no sleeps);
  without a registry the pool behaves exactly as before.
- **All pre-existing tests unchanged and green**: the existing constructors all delegate, so no
  pre-existing test needed an edit beyond the mechanical call-site sweep; the opt-in Testcontainers
  tests remain opt-in and skipped by default.
- Run with
  `mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl spiegel-bootstrap,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-postgresql,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-trino,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-csv,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-json -am`
  (Java 21): BUILD SUCCESS — bootstrap 220 tests (was 196), PostgreSQL adapter 44 (was 39), Trino
  adapter 46 (was 41), CSV 35 and JSON 60 unchanged; 0 failures, 3 skipped (the opt-in container and
  example-verification tests).

# Feature 073: One repository per configured data source, with per-endpoint routing (ADR 0101)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/073-per-endpoint-routing` (feature 073)

---

## Problem Statement

ADR 0029 decided that each endpoint routes to one repository by the route key the web adapter
stamps into the resource, outside the core, validated at start-up. The file and JDBC source
features (043 csv, 045 json, 046 postgresql, 049 trino, 057 xml — ADRs 0070, 0072, 0073, 0076,
0085) each shipped phase 1 with the same **single-repository wiring** as feature 001 and named
per-endpoint routing an explicit later phase: `ApplicationConfig.resourceRepository(...)` built
exactly one `ResourceRepository`, from the tenant's **default** data source only. An endpoint that
names a non-default source of one of those kinds has no repository to route to — its description
queries run on the default source's repository. A domain that keeps its concepts in a CSV file and
its organisations in a PostgreSQL table cannot publish both through one SPieGeL deployment.

## Goals

- **One repository per configured data source**: `ApplicationConfig` builds a repository for every
  data source under `spiegel.data-sources`, of every kind, reusing the existing per-kind
  construction and the operator settings of feature 071 (ADR 0099: `postgresql-pool`, `trino-pool`,
  `csv-max-in-memory-rows`, `json-stream-threshold-bytes`) per source.
- **Per-endpoint routing**: every `document` and `collection` endpoint reads from the repository of
  the data source it names with `data-source` — the tenant's `default-data-source` when it names
  none — through a routing `ResourceRepository` that is the only `ResourceRepository` bean (ADR 0029,
  decisions 2–4). The core (`spiegel-application`) is unchanged.
- **Fail fast at start-up** (ADR 0029, decision 5): an endpoint or tenant that refers to an
  unconfigured data source, or a `document`/`collection` endpoint that refers to no data source at
  all, fails the boot with a clear message naming the tenant, the endpoint and the reason.
- **Every existing configuration behaves identically**: a tenant with only a default source works
  exactly as before.
- A commented `application.yml` example shows two sources of different kinds with endpoints pointing
  at each.

## Non-Goals

- **Merging several data sources into one description** (AC-2.7 of feature 001): one route leads to
  exactly one repository (ADR 0029, decision 4); merging stays deferred and needs a new ADR when
  required.
- **Routing for the other endpoint kinds**: the `sparql`, `page`, `events` and `search` endpoints
  already resolve `endpoint.dataSource()` with the tenant default as fallback through their
  SPARQL-side `DataSourceBinding`s; they do not fetch descriptions through the `ResourceRepository`
  and are unchanged. The SPARQL-only features (query port bindings, search ports, dataset access
  point) still ignore non-SPARQL sources.
- **Configuration record changes**: `EndpointProperties.dataSource` and
  `TenantProperties.defaultDataSource` already exist; no record gains a component.
- **REST adapter changes**: the `document` and `collection` handlers already stamp the route key
  `tenantId:endpointPath` into `SpResource.configid` (ADR 0031, decision 11).
- **Per-access-level credentials for the JDBC sources** and the other later phases the source ADRs
  named: unchanged by this feature.

## User Stories

### Story 1: Publish two sources of different kinds through one deployment

**As a** domain owner whose data lives in a CSV file and in a PostgreSQL table
**I want** to declare both as data sources and point each endpoint at the source it serves
**So that** SPieGeL publishes both as dereferenceable Linked Data from one deployment

**Acceptance criteria:**

- [ ] **AC-1.1** The bootstrap builds one repository per configured data source, of every kind
  (`sparql`, `csv`, `json`, `postgresql`, `trino`, `xml`), not only for the tenant's default
- [ ] **AC-1.2** A `document` or `collection` endpoint with `data-source: <name>` reads from the
  repository of that source; two endpoints naming two sources of different kinds answer from
  different sources (a resource known to one source is not found on the other endpoint)
- [ ] **AC-1.3** The operator settings of feature 071 apply per source exactly as they did for the
  default source (pool groups, reader thresholds)

### Story 2: Keep the tenant default as the fallback

**As a** domain owner with one data source
**I want** endpoints without `data-source` to keep reading from the tenant's `default-data-source`
**So that** every existing configuration behaves exactly as before

**Acceptance criteria:**

- [ ] **AC-2.1** An endpoint without `data-source` routes to the repository of the tenant's
  `default-data-source`
- [ ] **AC-2.2** A tenant with only a default source — including the default endpoint set of ADR
  0031, decision 13 — answers exactly as before feature 073
- [ ] **AC-2.3** Several endpoints and tenants may share one repository

### Story 3: Fail fast on a bad reference

**As an** operator configuring a deployment
**I want** the boot to fail with a clear message when an endpoint or tenant refers to a data source
that does not exist
**So that** I fix the configuration instead of debugging not-found answers at runtime

**Acceptance criteria:**

- [ ] **AC-3.1** An endpoint that names a data source that is not configured fails the boot (the
  pre-existing AC-5.7 rule of `ConfigurationValidator`, now also enforced when the routing table is
  built)
- [ ] **AC-3.2** A tenant whose `default-data-source` is not configured fails the boot (AC-5.7,
  pre-existing)
- [ ] **AC-3.3** A `document` or `collection` endpoint that names no data source while the tenant
  has no `default-data-source` fails the boot with a message naming the tenant, the endpoint and the
  reason (ADR 0029, decision 5) — where the boot previously crashed with a `NullPointerException`
- [ ] **AC-3.4** An endpoint of another kind (e.g. `redirect`) needs no data source and is not
  refused

## Technical Design

- **`RoutingResourceRepository`** (new, `spiegel-bootstrap`, package
  `be.vlaanderen.omgeving.spiegel.repository`) implements `ResourceRepository` and `AutoCloseable`.
  It holds the route map `tenantId:endpointPath` → `ResourceRepository` and delegates
  `findByResource` by `SpResource.configid()`; an unknown or absent key fails with an
  `IllegalStateException` naming the key (at runtime this means a programming error, not a
  misconfiguration — every route is validated at start-up). `close()` closes each **distinct**
  repository that is `AutoCloseable` (the JDBC connection pools) once, a failing close never
  breaking the others — mirroring `RoutingEventPublisher` (feature 044).
- **`ApplicationConfig.resourceRepository(...)`** (same bean name and signature) now builds the
  router: first one repository per configured data source via the extracted package-private
  **`repositoryOf(DataSourceProperties, QueryCatalog, SecretStore, MeterRegistry)`** — the kind
  switch of the old single-repository wiring, unchanged (`csv`/`json`/`postgresql`/`trino`/`xml` to
  their adapters, every other kind to `SparqlEndpointRepository`) — then one route per `document`
  and `collection` endpoint of every tenant (the default endpoint set included, via the existing
  `endpointsOf` helper), resolving the data source name as `endpoint.dataSource()` else
  `tenant.defaultDataSource()`. A `document`/`collection` endpoint whose resolved name is `null` or
  not configured throws `InvalidConfigurationException` with a message naming the tenant, the
  endpoint and the reason. The unused `firstTenant()`/`defaultDataSource()` helpers are removed.
- **`ConfigurationValidator`** gains one rule: a `document` or `collection` endpoint requires a data
  source (its own or the tenant's default), reported with the other violations; the AC-5.7 rules on
  unconfigured references are untouched.
- **`application.yml`** carries a commented example: two sources of different kinds (`csv-store`,
  `json-store`) under `spiegel.data-sources` and two `document` endpoints pointing at each under the
  tenant's `endpoints`.
- **Swept tests** (compile-driven, the same discipline as the record call sites of feature 071): the
  five wiring tests that called the `resourceRepository` bean for its per-kind construction now call
  `repositoryOf(...)` directly, with every assertion unchanged; the routing is pinned by the new
  tests below.

## Test Strategy

- **`RoutingResourceRepositoryTest`** (new): the router on its own with lambdas as repositories, as
  ADR 0029 prescribes — routes to the repository of the route key; several routes may share one
  repository; an unknown key and an absent key fail with a clear message; `close()` closes each
  distinct closeable repository once, and a failing close never breaks the others.
- **`ApplicationConfigRoutingTest`** (new): routing per endpoint across two sources of different
  kinds (csv + json; csv + postgresql on H2 in PostgreSQL mode), a `collection` endpoint routing to
  its own source, fallback to the tenant default, a tenant with only a default source and the default
  endpoint set behaving exactly as before, and the start-up validation failures (endpoint naming an
  unconfigured source, tenant default naming an unconfigured source, a document endpoint without any
  data source, a tenant without endpoints and without default).
- **`ConfigurationValidatorTest`**: a document and a collection endpoint without any data source are
  refused; a redirect endpoint without one is not.
- **All pre-existing tests of the touched modules stay green**, with the five swept wiring tests
  (`ApplicationConfigXmlTest`, `ApplicationConfigPostgresqlTest`, `ApplicationConfigTrinoTest`,
  `ApplicationConfigPoolSettingsTest`, `ApplicationConfigPoolMetricsTest`) pinning the per-kind
  construction through `repositoryOf(...)`.

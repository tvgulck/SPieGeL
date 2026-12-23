# 0101. One repository per configured data source, with per-endpoint routing

- **Status:** Accepted (implemented in feature 073, branch `feature/073-per-endpoint-routing`)
- **Date:** 2026-12-23

## Context

[ADR 0029](0029-route-resources-to-repositories-outside-the-core.md) decided the routing composite
(approach A of [Selecting the outbound adapter](../analysis/05-architecture/data-source-selection.md)):
one routing `ResourceRepository` selects the instance a tenant and endpoint refer to by the route
key, and is the only `ResourceRepository` bean; the routing is validated at start-up (decision 5).
Amended on 2026-12-17: the route is the tenant's *endpoint*, the route key is the opaque endpoint
key in the `Resource` ([ADR 0031](0031-configure-endpoints-by-kind.md), decision 11), and the
repositories are the data sources under `spiegel.data-sources`, to which endpoints refer by name.

The decision was never fully wired. The file and JDBC source ADRs — [0070](0070-csv-source.md)
(csv), [0072](0072-json-source.md) (json), [0073](0073-postgres-source.md) (postgresql),
[0076](0076-trino-source.md) (trino) and [0085](0085-xml-source.md) (xml) — each shipped phase 1
with the same single-repository wiring as feature 001 and named *per-endpoint routing* an explicit
later phase: `ApplicationConfig.resourceRepository(...)` built exactly **one** `ResourceRepository`,
from the first tenant's **default** data source, switching on its kind. An endpoint that names a
non-default source of one of those kinds therefore had no repository to route to: its description
queries ran on the default source's repository.

What already existed, and is not re-implemented here:

- `EndpointRouteRegistrar` already resolves `endpoint.dataSource()` with
  `tenant.defaultDataSource()` as fallback for the SPARQL-side bindings (the `sparql`, `page`,
  `events` and `search` endpoints, through `DataSourceBinding`).
- The `document` and `collection` handlers already stamp the route key `tenantId:endpointPath` into
  `SpResource.configid` (ADR 0031, decision 11), and the core passes it on without interpreting it.
- `ConfigurationValidator` already refuses an endpoint or tenant that names a data source that is
  not configured (AC-5.7), for every endpoint kind.

Forces: the core (`spiegel-application`) stays unchanged, as ADR 0029 requires; every existing
configuration behaves exactly as before; a misconfiguration fails the boot with a clear message
rather than at the first request; the per-kind construction code and the operator settings of
feature 071 ([ADR 0099](0099-operator-config-and-pool-metrics.md): pool groups, reader thresholds)
are reused per source, not duplicated.

## Decision

1. **One repository per configured data source.** `ApplicationConfig` builds a repository for
   *every* data source under `spiegel.data-sources`, of every kind, with the per-kind construction
   extracted into `repositoryOf(...)` — `csv`, `json`, `postgresql`, `trino` and `xml` to their own
   adapters, every other kind (`sparql` in particular) to the SPARQL endpoint repository, exactly as
   the single-repository wiring did. The feature 071 settings apply per source exactly as they did
   for the default source.
2. **One routing `ResourceRepository` is the only bean** (ADR 0029, decision 3). The new
   `RoutingResourceRepository` in `spiegel-bootstrap` holds the route map `tenantId:endpointPath` →
   repository and delegates `findByResource` by the route key of the `SpResource`; an unknown key
   fails with an `IllegalStateException` that names the key. It implements `AutoCloseable` and closes
   each *distinct* repository that holds resources (the JDBC pools) once when the deployment stops,
   a failing close never breaking the others — mirroring `RoutingEventPublisher`.
3. **Routes are built for the `document` and `collection` endpoints only** — the only handlers that
   fetch descriptions through the use case. Each resolves its data source by name: the endpoint's
   `data-source`, else the tenant's `default-data-source`. Several endpoints and tenants may share
   one repository; one route leads to exactly one repository (ADR 0029, decision 4), so merging
   several sources into one description (AC-2.7 of feature 001) stays deferred.
4. **The routing is validated at start-up** (ADR 0029, decision 5). A `document` or `collection`
   endpoint that refers to no repository fails the boot with an `InvalidConfigurationException`
   naming the tenant, the endpoint and the reason: it names no data source while the tenant has no
   `default-data-source`, or it names one that is not configured. `ConfigurationValidator` gains the
   matching rule for the first case (a document or collection endpoint requires a data source),
   collected with all violations; the pre-existing AC-5.7 rules already refuse the second case for
   every endpoint kind, and an unconfigured tenant default.
5. **No configuration record changes, no REST adapter changes, no core changes.**
   `EndpointProperties` already carries `dataSource` and `TenantProperties` `defaultDataSource`; the
   handlers already stamp the route key.

## Consequences

- **A tenant with only a default source behaves exactly as before**: every one of its document and
  collection endpoints routes to the default source's repository — the single repository built
  before feature 073.
- **An endpoint can now name any configured source of any kind**: two endpoints of different kinds
  read from different sources, and `application.yml` carries a commented example with two sources of
  different kinds and endpoints pointing at each.
- **A configured but unreferenced source is now constructed at boot** (ADR 0029, decision 2 creates
  one instance per configured repository): a missing file or an unreachable database of *any*
  configured source fails the boot, where before only the default source's repository was built.
- **A tenant without a default data source previously crashed the boot with a
  `NullPointerException`** in the bean; it now fails with a clear validation message when a document
  or collection endpoint refers to no repository, and boots when no endpoint needs one.
- **The five existing wiring tests are swept** (compile-driven, like the record call sites of feature
  071): `ApplicationConfigXmlTest`, `ApplicationConfigPostgresqlTest`, `ApplicationConfigTrinoTest`,
  `ApplicationConfigPoolSettingsTest` and `ApplicationConfigPoolMetricsTest` pinned the
  `resourceRepository` bean's per-kind construction and now pin the extracted `repositoryOf(...)`
  directly — package-private, like `postgresqlPoolOptionsOf` — with every assertion unchanged. The
  routing itself is pinned by the new `ApplicationConfigRoutingTest` (across two sources of
  different kinds, file and JDBC, fallback to the default, start-up validation failures, a tenant
  with only a default source) and `RoutingResourceRepositoryTest` (the router on its own, with
  lambdas as repositories, as ADR 0029 prescribes).
- The SPARQL-only features — the query port bindings, the search ports, the dataset's SPARQL access
  point — are unchanged and still ignore non-SPARQL sources.
- When a description must merge several data sources, or combine different *kinds* of adapter, the
  core merges the results of several repositories (approach B of the analysis); that needs a new ADR.

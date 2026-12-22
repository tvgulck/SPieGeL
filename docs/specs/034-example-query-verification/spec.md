# Feature 034: Build-time verification of the example queries (FR-SPARQL-04)

**Status:** Draft
**Created:** 2026-12-22
**Branch:** `feature/034-example-query-verification` (feature 034)

---

## Problem Statement

FR-SPARQL-04 requires that "the build runs every example against the domain's store, so that an example that no longer works is noticed". The example queries (feature 014) are `.rq` files under version control, listed on the front page and the `/sparql` editor page, but nothing checked that they still run: a store migration or a schema change could silently break every example of a domain. The default build has no live store, so the verification cannot run unconditionally.

## Goals

- The build **can run every configured example query of every tenant against the tenant's default data source** and fails when an example no longer works, with a message naming the tenant and the example.
- The verification is **opt-in**: the system property `spiegel.examples.verify` set to `true` enables it (JUnit `Assumptions.assumeTrue`); without it the verification test is skipped and the normal build stays green without a store.
- **CI enables it** with `mvn test -Dspiegel.examples.verify=true`; the store URL can be overridden per build, e.g. `-Dspiegel.data-sources.store.url=https://…/sparql`, and credentials resolve through the platform's secret store (`SPIEGEL_SECRET_<KEY>`) like at runtime.
- Each example runs **as a public caller** — the examples are listed for every caller — through the same port as a caller's query (`SparqlQueryPort`, wired like the `/sparql` binding), with the data source's **time-out** and the same maximum-results ceiling as `/sparql` (ADR 0011, decision 9).
- **Which examples would run for a given configuration is unit-tested** and always runs, so the selection logic is covered without a store.
- Boot and verification **read an example the same way**: `ApplicationConfig.examplesOf` delegates to the shared `ExampleQueries.loadQuery`.

## Non-Goals

- Running the examples in the default build: without a live store there is nothing to verify against; the verification is opt-in.
- Verifying the front-page blocks or the sitemap queries (FR-HTML-09, FR-HTML-16): only the example queries of FR-SPARQL-04 are verified.
- Checking the examples against the query policy (ADR 0011): an example is policy-checked in the web adapter when a caller runs it, like any caller's query; the build verification runs the example through the `QueryPort`, past the policy check.
- Verifying tenants without a SPARQL default data source: they contribute no examples to the verification (an unknown `default-data-source` is already refused at boot by the `ConfigurationValidator`, AC-5.7).

## User Stories

### Story 1: Notice an example that no longer works

**As a** maintainer of a domain
**I want** the build to run every example query against the domain's store
**So that** an example broken by a store change is noticed immediately, naming the tenant and the example

**Acceptance criteria:**

- [ ] **AC-1.1** Given CI runs `mvn test -Dspiegel.examples.verify=true`, when every configured example of every tenant runs against its default data source, then the build succeeds
- [ ] **AC-1.2** Given an example that fails against the store, when CI runs with the opt-in set, then the build fails with a message naming the tenant and the example (all failures are collected, so one run shows every broken example)
- [ ] **AC-1.3** Given the default build without the system property, then the verification test is skipped and the build stays green without a store
- [ ] **AC-1.4** Given a configuration, then the selection of which examples would run is unit-tested without a store (tenants without examples, without a default data source, or with a non-SPARQL or unknown default data source are skipped)

## Technical Design

- `ExampleQueries` (bootstrap, `config` package): `loadQuery(file)` reads an example's `.rq` file from the classpath as UTF-8 (a `classpath:` prefix and leading slashes are stripped; a missing file fails with an `IllegalStateException`); `ApplicationConfig.examplesOf` delegates to it. `select(SpiegelProperties)` returns the `SelectedExample`s — tenant name, example name, query text and the tenant's default `DataSourceProperties` — for every example of every tenant whose default data source is a configured SPARQL data source.
- `ExampleQueriesVerificationTest` (bootstrap, `@SpringBootTest`): skipped unless `spiegel.examples.verify` is `true`. When enabled, it builds a `SparqlQueryPort` per selected example, wired like `ApplicationConfig.dataSourceBindings` (the data source's URL, per-level credential keys, default credential key, the platform's `SecretStore` bean), and runs each example as a public caller with the data source's `timeout` and a maximum of 10 000 results (the `/sparql` ceiling, ADR 0011, decision 9; NFR-OPS-02). Every failure is collected and fails the test with a message naming tenant and example.
- `ExampleQueriesTest` (bootstrap): unit tests of `loadQuery` and `select`, binding the configuration with `Binder` over a `MockEnvironment` like `TenantPropertiesBindingTest`; always runs.
- `application.yml` carries a commented note on the opt-in next to the `examples` key.

## Test Strategy

- `ExampleQueriesTest` (7 tests, always runs): loading (classpath prefix and leading slashes stripped, missing file fails) and selection (every example of every tenant with a SPARQL default data source, with query text, URL and time-out carried; tenants without examples, without a default data source, with a non-SPARQL data source or with an unknown data source name are skipped; empty without any configuration; a missing `.rq` file fails the selection).
- `ExampleQueriesVerificationTest` (opt-in): skipped by default; with `-Dspiegel.examples.verify=true` it runs the configured examples against the configured store. Verified both against the configured store (passes) and with an unreachable store URL override (fails, naming tenant `omgeving` and both examples).

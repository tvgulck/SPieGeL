# 0061. Example queries are verified against the store when the build opt-in is set

- **Status:** Accepted (implemented in feature 034, branch `feature/034-example-query-verification`)
- **Date:** 2026-12-22

## Context

FR-SPARQL-04 requires that "the build runs every example against the domain's store, so that an example that no longer works is noticed". The example queries (feature 014) are `.rq` files under version control, listed on the front page and the `/sparql` editor page, but nothing checked that they still run: a store migration or a schema change could silently break every example of a domain. The default build has no live store, so the verification cannot run unconditionally without breaking every build.

## Decision

- The build-time verification is **opt-in**: `ExampleQueriesVerificationTest` skips unless the system property `spiegel.examples.verify` is `true` (JUnit `Assumptions.assumeTrue`). CI enables it with `mvn test -Dspiegel.examples.verify=true`; the default build needs no store and stays green.
- **Every configured example of every tenant runs against the tenant's default data source.** `ExampleQueries.select` chooses them: a tenant without examples, without a default data source, or whose default data source is not a configured SPARQL data source contributes nothing (an unknown `default-data-source` is already refused at boot by the `ConfigurationValidator`, AC-5.7).
- Each example runs **through the same port as a caller's query**: a `SparqlQueryPort` built like the `/sparql` binding of `ApplicationConfig.dataSourceBindings` (the data source's URL, per-level credential keys, default credential key, the platform's secret store), as a **public caller** — the examples are listed for every caller — with the data source's **time-out** and the same maximum-results ceiling as `/sparql` (ADR 0011, decision 9).
- A failing example **fails the build with a message naming tenant and example**; all failures are collected, so one run shows every broken example.
- Boot and verification **read an example the same way**: `ApplicationConfig.examplesOf` delegates to the shared `ExampleQueries.loadQuery`, so the query text the editor opens is the text the build verifies.
- The **selection logic is unit-tested** (`ExampleQueriesTest`) and always runs, so it is covered without a store. The query policy check (ADR 0011) is not part of the build verification: it happens in the web adapter when a caller runs an example, like any caller's query.

## Consequences

- An example broken by a store change fails the CI build that opts in, naming the tenant and the example; the examples cannot silently rot.
- CI needs a reachable store, and credentials through `SPIEGEL_SECRET_<KEY>` when the data source has credential keys; the store URL can be overridden per build, e.g. `-Dspiegel.data-sources.store.url=https://…/sparql`.
- The default build is unchanged: the verification test is skipped and no store is needed; the unit tests of the selection logic always run.

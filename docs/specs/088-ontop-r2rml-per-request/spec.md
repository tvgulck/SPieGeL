# Feature 088: The Ontop/R2RML per-request route — an Ontop source as a SPARQL data source, verified end to end (ADR 0116)

**Status:** Draft (phase 1 implemented and verified on 2026-12-23, see the implementation note at
the end)
**Created:** 2026-12-23
**Branch:** `feature/088-ontop-design` (design); implemented on `feature/088-ontop-implementation`

---

## Problem Statement

ADR 0009 decided that a relational source that must be current is translated per request by Ontop
with R2RML mappings, running as a separate service with its own SPARQL endpoint that SPieGeL reads
through its existing SPARQL adapter as a named data source (FR-DS-01, FR-DS-02). ADR 0080 amended
that decision without reversing it: the direct file and JDBC sources (kinds `csv`, `json`,
`postgresql`, `trino`, `xml`) cover resource descriptions and the application's own lookups only.
**At decision time**, a tenant that needed **full SPARQL** over relational data therefore had no
realised route — the Ontop route existed only as ADR text, and no configuration, deployment
descriptor or test in the repository mentioned Ontop. Feature 088 phase 1 has since realised and
verified that route; the implementation note at the end records the evidence.

Three points were explicitly open at decision time. Their phase-1 outcomes are recorded here so the
historical context is not mistaken for the current state:

1. **The prototype of ADR 0009's consequences** — how far Ontop supports named graphs
   (`rr:graphMap`), property paths for hierarchies (FR-HTML-05) and `DESCRIBE` — had never been run.
   **Phase-1 outcome:** the real-Ontop suite ran and the compatibility matrix in this spec records
   the evidence; arbitrary-length property paths are a verified **refusal** with materialise-instead
   guidance.
2. **Access levels**: ADR 0009, decision 4 wants one named data source per level with its own
   database account, but the wiring routes per endpoint (`tenant:endpointPath`), not per caller
   level; `level-credential-keys` varies credentials on one URL only. **Phase-1 outcome:** this
   limitation remains and per-level routing is a later phase.
3. **The graph-permissions declaration** of ADR 0011, decisions 6–7 is not implemented in
   `DataSourceProperties` or the validator, so the single-level rule for a source without graph
   permissions is convention, not a boot-time check. **Phase-1 outcome:** this declaration remains
   separate, unimplemented work.

This feature realised phase 1 **without new reading-side code** (ADR 0116, decision 1: an Ontop
source is an ordinary `kind: sparql` data source) and proved it with an integration suite against a
real Ontop service, plus the deployment and operator documentation that make the route usable.

## Goals

- **Declaration without new kinds**: an Ontop source is configured as `kind: sparql` with the Ontop
  service's endpoint as `url`; every existing kind switch (`ConfigurationValidator`,
  `ApplicationConfig.repositoryOf`, the `/sparql` `DataSourceBinding`s, the search ports, the
  dataset metadata access point, `DataSourceHealthIndicator`) treats it as a SPARQL endpoint
  unchanged. No new module, no port change, no `DataSourceProperties` component, no validator
  kind-list change.
- **Evidence, not assumption**: an integration-test suite runs against a real Ontop service (pinned
  official Docker image, started through Testcontainers) over a small relational database with an
  example R2RML mapping, and executes SPieGeL's shipped default queries and representative `/sparql`
  queries through the existing `SparqlEndpointRepository` and `SparqlQueryPort`. The results are
  recorded as a **compatibility matrix** in this spec (named graphs, property paths, `DESCRIBE`,
  `CONSTRUCT`, `ASK`, timeout behaviour).
- **Local and documented deployment**: `compose.yaml` gains an optional Ontop service with an
  example mapping and database; `application.yml` gains a commented example data source; a new
  operator document describes deploying one Ontop endpoint per access level, mounting the mapping
  and credentials, and the route's limitations.
- **Every existing configuration behaves identically**: a deployment without an Ontop source is
  untouched, and no existing test changes on the reading side.

## Non-Goals

- **No kind `ontop` and no `spiegel-adapter-out-ontop` module**; no change to the
  `ResourceRepository` port, to `DataSourceProperties` (the insertion-position rule is untouched),
  or to the validator's kind list (ADR 0116, decision 1).
- **Ontop is not embedded** in SPieGeL: its RDF4J dependency stays inside the Ontop service (ADR
  0004, ADR 0009).
- **No SPARQL-to-SQL translation and no query rewriting inside SPieGeL** (ADR 0011, decision 8);
  the rewriting happens inside the Ontop service.
- **No RML materialisation and no loading-chain work** (open question 15); materialisation remains
  the route for sources that need full SPARQL features Ontop lacks, for search, or for joins with a
  store.
- **No federation** over an Ontop source and a store in one query; `SERVICE` stays refused by the
  query policy.
- **No full-text search on an Ontop source** (FR-SRCH-01): search endpoints keep naming a store.
- **No per-level data-source routing**: phase 1 serves exactly one access level per Ontop source
  (typically `PUBLIC`); multi-level relational publishing is a later phase (see Risks and Open
  Choices).
- **No implementation of the graph-permissions declaration** of ADR 0011, decisions 6–7; that is
  separate work and this feature does not smuggle it in.
- **No writes**: no SPARQL UPDATE or any other write access through Ontop.
- **Open question 28 stays open**: which sources need currentness to the second is not settled here.
- **This design phase modifies no existing file**: navigation entries (`mkdocs.yml`,
  `docs/adr/README.md`) stay with central integration, as with earlier features.

## User Stories

### Story 1: Declare an Ontop source and read it like a store

**As a** domain owner whose current relational data must be published with full SPARQL
**I want** to declare the Ontop service's endpoint as a `kind: sparql` data source
**So that** SPieGeL serves descriptions, lists and `/sparql` over always-current data without a new
adapter or module

**Acceptance criteria:**

- [x] **AC-1.1** A data source `kind: sparql` whose URL is an Ontop endpoint passes the
  `ConfigurationValidator` unchanged; no new kind exists
- [x] **AC-1.2** `ApplicationConfig.repositoryOf` builds a `SparqlEndpointRepository` for it through
  the existing fall-through, and `document`/`collection` endpoints route to it per feature 073
  (ADR 0101)
- [x] **AC-1.3** A `sparql` endpoint that names the source gets its `DataSourceBinding` and answers
  callers' queries through the existing `QueryPolicy` check (ADR 0011): `SELECT`, `CONSTRUCT`,
  `ASK`, `DESCRIBE` pass; `SERVICE` and updates are refused with `400` before anything reaches Ontop
- [x] **AC-1.4** When the source is the tenant's `default-data-source`, the dataset metadata
  publishes its URL as the access point, exactly as for a store
- [x] **AC-1.5** The health indicator's `ASK` probe answers against the Ontop endpoint; the
  behaviour when the database behind a live Ontop service is down is verified and documented (see
  Risks)

### Story 2: Prove the SPARQL subset Ontop supports

**As an** architect guarding ADR 0009's prototype requirement
**I want** an integration suite that runs SPieGeL's own queries against a real Ontop service
**So that** the compatibility matrix is evidence recorded in this spec, not assumption

**Acceptance criteria:**

- [x] **AC-2.1** The suite starts a pinned Ontop Docker image (Testcontainers) with an example R2RML
  mapping over a small relational database, both added as new test resources
- [x] **AC-2.2** It runs the shipped default description queries (`CONSTRUCT`/`DESCRIBE`), a list
  query with a hierarchy property path (FR-HTML-05), a named-graph query (`rr:graphMap`), `ASK` and
  a representative `/sparql` pass-through, all through the existing `SparqlEndpointRepository` and
  `SparqlQueryPort`
- [x] **AC-2.3** A slow query is stopped at the data source's configured timeout, bounding the SQL
  generated per request (NFR-OPS-02)
- [x] **AC-2.4** An IRI the mapping does not cover yields not found (`Optional.empty()`), like any
  other source
- [x] **AC-2.5** The compatibility matrix in this spec is filled in with the tested Ontop version,
  per construct: supported, supported with caveats, or not supported — each gap named with the
  guidance that the tenant materialises instead (ADR 0009)
- [x] **AC-2.6** The pinned Ontop version's support for PostgreSQL and Trino is verified and
  recorded; Trino support is confirmed, not assumed (ADR 0009 names both; open question 28 noted
  the RML tooling gap for Trino)

### Story 3: Run the route locally and deploy it as an operator

**As an** operator evaluating or deploying the translation route
**I want** a compose service, an example configuration and an operator document
**So that** I can bring up one Ontop endpoint per access level and declare it in SPieGeL without
reverse-engineering the wiring

**Acceptance criteria:**

- [x] **AC-3.1** `compose.yaml` gains an optional Ontop service with an example R2RML mapping and
  database, so the route runs locally next to the existing Fuseki service
- [x] **AC-3.2** `application.yml` carries a commented example data source pointing at the Ontop
  endpoint, with `credential-key` and `timeout`
- [x] **AC-3.3** A new operator document explains the two credential hops (SPieGeL→Ontop via
  `credential-key`/`level-credential-keys`; Ontop→database inside the Ontop service, which SPieGeL
  never sees), the one-endpoint-per-level deployment rule (ADR 0009, decision 4; ADR 0116, decision
  2), and the limitations: no full-text search, no federation, the query subset of the matrix, one
  extra service to monitor and patch per source per level

## Technical Design

- **Configuration (no record change).** An Ontop source is ordinary YAML under
  `spiegel.data-sources`: `kind: sparql`, `url` pointing at the Ontop service's SPARQL endpoint,
  optional `credential-key` (HTTP Basic towards Ontop, resolved through the existing `SecretStore`,
  ADR 0028 decision 6), optional `level-credential-keys`, and `timeout` bounding each query. The
  R2RML mapping file, the JDBC URL and the database account live in the Ontop service's own
  configuration; SPieGeL never reads the mapping. Two credential hops are distinguished in the
  operator document: SPieGeL→Ontop (SPieGeL's credential keys) and Ontop→database (the Ontop
  service's JDBC credentials, where the access-level restriction actually lives).
- **Wiring (no change).** The design pins, with tests, that every existing kind switch already does
  the right thing for an Ontop endpoint: `ConfigurationValidator` accepts `kind: sparql`;
  `ApplicationConfig.repositoryOf` falls through to `SparqlEndpointRepository`;
  `dataSourceBindings` binds it for `/sparql` endpoints; `datasetMetadataOf` publishes its URL as
  access point when it is the tenant default; `DataSourceHealthIndicator` probes it with `ASK`.
  `searchPorts` and `crossSourceSearchServices` also bind `kind: sparql` sources — the documented
  limitation is that an Ontop source has no full-text index, so search endpoints should name a store
  (FR-SRCH-01; ADR 0009 consequences); no wiring change is made for this.
- **Query policy (unchanged, ADR 0011).** Callers' queries on a `/sparql` endpoint naming an Ontop
  source are checked by the existing `QueryPolicy` in the web adapter: allowed forms `SELECT`,
  `CONSTRUCT`, `ASK`, `DESCRIBE`; `SERVICE` refused also when nested; updates fail at parse; `400`
  on violation. Query templates are not checked at runtime — they must stay within the matrix's
  subset, guarded by the integration suite. The per-data-source timeout and the result ceiling bound
  the SQL each query generates. There is deliberately **no SPieGeL-side connection pool** for an
  Ontop source: pooling is the Ontop service's concern, in contrast with the direct JDBC sources
  (ADR 0091, ADR 0092).
- **Verification suite (new files only).** The implementation agent chooses the location (for
  example `spiegel-bootstrap/src/test/java/.../ontop/` with test resources under
  `src/test/resources/ontop/`, or a dedicated test module). The suite pins the Ontop image version,
  starts the service and a small database through Testcontainers, loads an example R2RML mapping,
  and runs the queries of AC-2.2–AC-2.4 through the existing ports. The compatibility matrix below
  is filled in by that suite; until it has run, every cell is **unverified**.

  | Construct | Why SPieGeL needs it | Ontop version tested | Verdict |
  |---|---|---|---|
  | `CONSTRUCT` description templates | default document queries (FR-RA-02) | 5.5.0 | **supported** — the three shipped default queries run through `SparqlEndpointRepository` and yield exactly the four mapped triples (`OntopContainerTest.shippedDefaultDescriptionQueriesReturnTheMappedCountry`) |
  | `DESCRIBE` | `/sparql` pass-through, ADR 0011 | 5.5.0 | **supported** — answers the concise bounded description of the IRI through `SparqlQueryPort` (`selectAskConstructAndDescribePassThroughTheQueryPort`) |
  | Property paths (`skos:broader*`) | hierarchies (FR-HTML-05) | 5.5.0 | **supported with caveats** — fixed sequence paths (`skos:broader/skos:prefLabel`) are translated to SQL and answered; arbitrary-length paths (`*`, `+`, `?`) are **refused** (`OntopUnsupportedInputQueryException`, mapped by SPieGeL to `SourceException`) and `{n}` fixed-length repetition is a parse error. Transitive hierarchies therefore need materialisation (`sequencePropertyPathsAnswerWhileArbitraryLengthPathsAreRefused`) |
  | Named graphs (`rr:graphMap`) | graph-organised mappings | 5.5.0 | **supported** — `GRAPH ?g` returns the mapped named graph and the default graph stays separate (`namedGraphsAreExposedAndKeptOutOfTheDefaultGraph`) |
  | `ASK` | health probe, `/sparql` | 5.5.0 | **supported** — including the health probe: with the database down behind a live Ontop service the probe fails (HTTP 500, source `DOWN`) and recovers without restarting Ontop (`theHealthProbeDetectsADownDatabaseBehindALiveOntopService`) |
  | Timeout behaviour | NFR-OPS-02 bound on generated SQL | 5.5.0 | **supported** — a query over a `pg_sleep` view (~4 s) completes with a generous timeout and is stopped at a 500 ms data-source timeout, mapped to `SourceTimeoutException` (`aSlowQueryIsStoppedAtTheDataSourceTimeout`) |
  | PostgreSQL JDBC | ADR 0009 names both databases | 5.5.0 + `org.postgresql:postgresql:42.7.15` + `postgres:16-alpine` | **supported** — the official image bundles **no** JDBC driver (verified); the pinned driver jar is mounted into `/opt/ontop/jdbc` |
  | Trino JDBC | ADR 0009 names both databases | 5.5.0 + `io.trino:trino-jdbc:484` + `trinodb/trino:484` | **supported with caveats** — `SELECT` and `ASK` verified through `SparqlQueryPort` (`OntopTrinoContainerTest`); the JDBC URL must name catalog **and** schema (`jdbc:trino://host:8080/tpch/tiny`, otherwise Ontop cannot obtain the default schema) and no password may be set (the Trino JDBC driver requires TLS as soon as a password is set; the default Trino image has no authentication) |

  Verified image: `ontop/ontop:5.5.0` (official), digest
  `sha256:d19a2055b02812c8ecc0a00cca1733c1669c4143dfeb728acbfdff92b45e94d7`. The suite is opt-in
  (`-Dspiegel.test.ontop.testcontainers=true`, skipped without Docker) and lives in
  `spiegel-bootstrap/src/test/java/be/vlaanderen/omgeving/spiegel/ontop/` with the example mapping
  and seed under `src/test/resources/ontop/`; the wiring pins that need no Docker are in
  `ApplicationConfigOntopTest`. Every verdict above comes from a test that actually ran against
  the pinned images on 2026-12-23; a construct Ontop refuses is recorded as refused, never worked
  around inside SPieGeL (ADR 0011, decision 8).

- **Deployment and documentation.** `compose.yaml` gains an optional Ontop service (example mapping
  and database as new files); `application.yml` gains a commented example; a new operator how-to
  document is added. Navigation entries for the new documents stay with central integration.

## Test Strategy

- **New integration suite against a real Ontop service** (Testcontainers, pinned image): the
  acceptance criteria of Story 2, run through the existing `SparqlEndpointRepository`,
  `SparqlQueryPort` and `QueryPolicy` — no test-only back doors into the adapter.
- **Configuration tests**: an Ontop source declared as `kind: sparql` passes the validator and the
  wiring unchanged (pins ADR 0116, decision 1); a `/sparql` endpoint naming it receives a binding
  and the policy check refuses `SERVICE` and updates with `400` before anything reaches Ontop.
- **No existing test changes**: because the reading side gains no code, all pre-existing tests of
  the touched modules stay green unmodified; the suite is purely additive.
- **Matrix discipline**: a construct that the suite shows to be unsupported is recorded in the
  matrix with the materialise-instead guidance, never worked around inside SPieGeL (ADR 0011,
  decision 8).

## Risks and Open Choices

1. **Ontop's SPARQL subset may not cover SPieGeL's default queries** (named graphs, property paths,
   `DESCRIBE`). Mitigation: the suite and the matrix decide before any tenant depends on the route.
   Consequence when a gap exists: the tenant materialises (ADR 0009); closing the gap inside SPieGeL
   is not proposed.
2. **Per-level routing gap (open choice).** A tenant that needs several access levels on relational
   data cannot route a caller's level to that level's Ontop data source today: routing is per
   endpoint, and `level-credential-keys` varies credentials on one URL only. Options when a tenant
   needs it: (a) a level-aware data-source map on the endpoint (wiring change, needs its own ADR);
   (b) an Ontop front-end that maps incoming credentials to different database accounts (deployment
   pattern — Ontop's support for this must be verified); (c) materialise per level. Recommendation:
   decide when the first multi-level tenant arrives; feature 088 phase 1 is single-level only.
3. **The single-level rule is convention until ADR 0011's declaration exists.** Nothing at boot
   validates that an Ontop source serves one access level; implementing the graph-permissions
   declaration (ADR 0011, decisions 6–7) is separate work and a precondition for enforcing this
   rule mechanically.
4. **Trino support must be verified, not assumed.** ADR 0009 names PostgreSQL and Trino; the pinned
   Ontop version's JDBC support for Trino is confirmed by the suite (AC-2.6) — open question 28
   recorded that the RML tooling lacks Trino, which says nothing about Ontop.
5. **Operational load.** One extra service per source per level to deploy, monitor and patch (ADR
   0009 consequences); every SPARQL query becomes SQL, so the source database's capacity is the
   operator's concern — the timeout, result ceiling and cache bound but do not eliminate the load.
6. **Health-check subtlety.** An `ASK` against Ontop may be answered without touching the database;
   the suite verifies whether the health indicator detects a down database behind a live Ontop
   service, and the operator document records the behaviour either way.
7. **Version drift.** The Ontop image pin and SPieGeL's Jena version are independent; the suite
   pins the combination that was verified, and upgrading either side re-runs the matrix.

## Files in Scope for a Later Implementation Agent

The design phase itself created only the two new documents of this feature and modified nothing
existing. A later implementation agent:

**May create (new files):**
- the integration suite and its test resources (example R2RML mapping, SQL seed, Ontop
  configuration), location chosen by the implementer (for example under
  `spiegel-bootstrap/src/test/` or a dedicated test module);
- the example mapping and database seed for the compose service;
- the operator how-to document (for example `docs/how-to/ontop-source.md`);
- the filled-in compatibility matrix in this spec, and status updates of this spec and ADR 0116 per
  project convention.

**May modify (existing files):**
- `compose.yaml` (optional Ontop service);
- `spiegel-bootstrap/src/main/resources/application.yml` (commented example);
- `pom.xml` files, only for test dependencies the suite needs (for example Testcontainers);
- `mkdocs.yml` and `docs/adr/README.md`, navigation entries only, per the central-integration
  convention.

**Must not modify:**
- the `ResourceRepository` port and the core (`spiegel-application`, `spiegel-model`);
- `DataSourceProperties` and `TenantProperties` (no new components; ADR 0116, decision 1);
- `ConfigurationValidator`'s kind list and the existing adapter modules;
- existing ADRs and specs, except status fields per project convention.

---

## Implementation note (phase 1, 2026-12-23, branch `feature/088-ontop-implementation`)

Phase 1 is implemented and **actually run** against the pinned images (Docker Desktop, server
29.10.1, Java 21). No reading-side code changed: no new kind, no new module, no port or config
record change, no validator kind-list change — exactly ADR 0116, decision 1.

**Evidence per acceptance criterion:**

- **AC-1.1, AC-1.2** — `ApplicationConfigOntopTest` (always runs, no Docker): an Ontop URL declared
  as `kind: sparql` passes `ConfigurationValidator` with no violations, and
  `ApplicationConfig.repositoryOf` builds a `SparqlEndpointRepository` through the existing
  fall-through. 3/3 green.
- **AC-1.3** — the allowed forms (`SELECT`, `CONSTRUCT`, `ASK`, `DESCRIBE`) are verified against a
  live Ontop through `SparqlQueryPort` (`selectAskConstructAndDescribePassThroughTheQueryPort`).
  The `QueryPolicy` refusal of `SERVICE` and updates is kind-independent — it runs in the web
  adapter before any data source is consulted — and stays pinned by the web adapter's own tests;
  it is not re-executed here against a live Ontop.
- **AC-1.4** — verified by construction, not separately executed against a live Ontop:
  `datasetMetadataOf` publishes the URL of any `kind: sparql` default data source as the access
  point; no kind switch exists on that path.
- **AC-1.5** — `theHealthProbeDetectsADownDatabaseBehindALiveOntopService`: the `ASK` probe is
  `UP` against the live Ontop, `DOWN` when the database behind it is stopped (Ontop answers every
  query with SQL, so the probe really reaches the database), and recovers without restarting
  Ontop.
- **AC-2.1–AC-2.6** — the opt-in suite (`-Dspiegel.test.ontop.testcontainers=true`) ran green:
  `OntopContainerTest` 7/7 over PostgreSQL, `OntopTrinoContainerTest` 1/1 over Trino. The
  compatibility matrix above is filled in from those runs; the arbitrary-length property paths are
  a verified **refusal**, recorded with the materialise-instead guidance. An IRI the mapping does
  not cover yields `Optional.empty()` (AC-2.4).
- **AC-3.1** — `docker compose --profile ontop up ontop` was started and answered
  `ASK { <https://example.org/id/BE> ?p ?o }` with `true` on `http://localhost:8090/sparql`; the
  default compose (no profile) still contains only `fuseki` and `load-dataset`
  (`docker compose config --services`).
- **AC-3.2, AC-3.3** — the commented `ontop-store` example in `application.yml` and the operator
  document `docs/how-to/ontop-source.md` (two credential hops, one endpoint per level,
  probe/monitoring, limitations).

**Explicitly open (later phases, not cells of this matrix):** none of the phases named here remains
open — see the implementation note below. The recorded residuals of the configured-endpoint
single-level rule are documented in the ADR 0116 amendment (current-status header, deliberate
readings 3–4). **Both were approved on 2026-12-25 and implemented with direct evidence; parent
verification is complete — focused 328-test reactor, full offline reactor BUILD SUCCESS
2,063 tests, 0 failures (ADR 0116 security review block item (8))** (ADR 0116 approval
status block): the six PUBLIC query paths — front page, events,
sitemap, thesaurus, portal and dataset-description (void) statistics — now count when active (the
front-page blocks and the events query on their endpoint's own data source first, else the tenant
default; sitemap, portal, statistics and thesaurus on the tenant default alone), and the search
primary and fan-out sources count PUBLIC only instead of every tenant level, matching the
anonymous runtime. Example queries
are not a separate residual path — the editor opens them on the already-counted `/sparql` endpoint
— and the cross-source fan-out omission is historical: configured SPARQL sources named by
`search-settings.sources` are now counted like the primary search source. **Security review turn 1
(2026-12-25)** hardened this without changing the approved scope: the approval-1 routes count only
on configured SPARQL sources (query bindings exist only for kind sparql), per-route contributions
are evidenced through the package-private `routeLevels` seam with mutation evidence, positive
fan-out refusal coverage is restored, and one residual is recorded pending decision — the
primary source is counted although the runtime replaces it with the cross-source service when both
are wired (primary-replacement and primary-kind residuals explicit and unchanged). The
configuration-mode portal gap is resolved (worker turn 11, option a, inside the approved scope):
configuration-mode portal HTML measurably runs the anonymous catalogue query once per boot on the
default binding, and the validator now counts it — fail-closed, validator-only, no handler change
(ADR 0116 security review turn 1 and worker turn-11 blocks). Config package 229 declared / 228
executed (one opt-in skip), 228 passed in the worker direct run; parent verification
complete (ADR 0116 security review block item (8)). Navigation entries
(`mkdocs.yml`, `docs/adr/README.md`) stay with central integration.

## Implementation note (tech-ontop follow-up, work items A and B)

Two of the later phases named above are now implemented, on branch
`001-dereference-resource-as-rdf`:

- **The graph-permissions declaration (work item A, options A and B).** `DataSourceProperties`
  carries the appended `graphPermissions` component (absent = undeclared = today's behaviour).
  The validator refuses `graph-permissions: false` together with `level-credential-keys` for two
  or more levels (option A), and — since the per-level routing increment — also when two or more
  access levels reach the source through the configured query paths: document and collection
  routing per level, sparql endpoints for every level with credential fallback, and search
  endpoints at PUBLIC only since approval 2 of 2026-12-25 (option B,
  `validateGraphPermissionsReachability`). Since the cross-source search increment the
  count also covers every configured SPARQL source named by the tenant's `search-settings.sources`,
  counted like the search endpoint's own source, with unconfigured and non-SPARQL names skipped
  (`ApplicationConfig.crossSourceSearchServices`). Since approval 1 of 2026-12-25 the count also
  covers the six previously deferred PUBLIC query paths when active (endpoint-first for the
  front-page blocks and the events query, tenant-default alone for sitemap, portal,
  dataset-description statistics and thesaurus), each gated since security review turn 1 on the
  resolved source being a configured SPARQL data source (query bindings exist only for kind
  sparql) — see the status paragraph above and the ADR 0116 approval status and security review
  turn 1 blocks; parent verification is complete (ADR 0116 security review block item (8)) — the
  approved changes are verified by the parent runs; the primary-replacement and primary-kind
  residuals remain open product decisions.
- **Per-level data-source routing (work item B, option 2, ADR 0116 decision 2).** A document or
  collection endpoint may declare `data-sources-per-level` (access-level name to data-source
  name); `RoutingResourceRepository` selects the repository by the caller's `UserContext`
  access level, falling back to the endpoint's `data-source` or the tenant's default for unmapped
  levels. The port and the `configid` meaning are unchanged, and the description cache key
  already carried the access level (ADR 0020), so no cache change was needed. The validator
  enforces known level names, configured sources, document/collection kinds only, no duplicate
  normalized levels, and that every level of the tenant resolves to a source; the boot fails on
  an unconfigured per-level source. At that increment, verified by `RoutingResourceRepositoryTest`,
  `ApplicationConfigRoutingTest`, `ConfigurationValidatorTest` and
  `EndpointPropertiesPerLevelBindingTest`; full reactor 1.612 tests, 0 failures *(evidence at the
  per-level-routing increment only; later increments changed the total)*. The amendment of
  [ADR 0116](../../adr/0116-ontop-r2rml-per-request-design.md) records the deliberate readings,
  including the `@ConstructorBinding` rule for records that gain a convenience constructor.

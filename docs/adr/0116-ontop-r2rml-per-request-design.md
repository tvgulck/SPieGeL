# 0116. An Ontop source is a SPARQL data source like any other; the per-request route is verified, not rebuilt

- **Status:** Accepted
- **Date:** 2026-12-23

> **Current-status header (added 2026-12-25, documentation audit).** Implemented and verified since
> acceptance, in the amendments below: feature 088 phase 1 (implementation note), the
> graph-permissions declaration in its conservative form (work item A option A), per-level routing
> (work item B option 2, depending on the OQ 44 propagation fix of 2026-12-25) and the single-level
> reachability rule over the configured endpoints (work item A option B — the "full single-level
> rule" label is qualified: it is the configured-endpoint rule WITH the recorded residuals of
> readings 3–4, not residual-free). **Both recorded residuals were approved on 2026-12-25 and
> implemented in this increment with direct evidence** (approval status block after the fan-out
> verification entry below): the six PUBLIC query paths of reading 3 (lines 279-300 in the current
> file) now count when active, and the search primary and fan-out sources count PUBLIC only
> instead of every tenant level (reading 4). Parent verification complete: focused 328 tests,
> full offline reactor BUILD SUCCESS 2,063 tests, 0 failures (evidence blocks below). The
> cross-source fan-out
> omission recorded in reading 4 is **historical**: the validator now counts configured SPARQL
> sources named by `search-settings.sources` like the primary source and skips unconfigured and
> non-SPARQL sources (matching `ApplicationConfig.crossSourceSearchServices`) — implemented in this increment, with
> parent integration evidence in the current verification entry below. Both product decisions were
> approved on 2026-12-25 (see above). Statements below that describe unimplemented, gated or
> decision-needed state are marked as state at writing time; the decision text and amendment history
> are preserved unchanged.

## Context

[ADR 0009](0009-ontop-for-relational-sources.md) decided that a relational source that must be
current is translated per request by Ontop with R2RML mappings, that Ontop runs as a **separate
service with its own SPARQL endpoint**, and that SPieGeL configures it as a named data source
(FR-DS-01) and reads it through its SPARQL adapter, like a triple store. [ADR
0080](0080-direct-file-and-jdbc-sources-in-spiegel.md) amended ADR 0009 without reversing it: the
direct file and JDBC sources (kinds `csv`, `json`, `postgresql`, `trino`, `xml`) serve resource
descriptions and the application's own lookups only, and a tenant that needs full SPARQL over
relational data still needs Ontop or materialisation. FR-DS-02 (priority C, phase "later") carries
the requirement; [open question 28](../analysis/06-open-questions.md#architecture-and-operations)
is answered by both ADRs except for which sources need currentness to the second.

At decision time, none of the Ontop route had been realised. No configuration, deployment
descriptor or test in the repository mentioned Ontop; the routes then in code were the SPARQL
stores and the direct sources of ADR 0080. Feature 088 phase 1 has since implemented and verified
the route (see the implementation note below), so the rest of this section records decision
context rather than the current tree. ADR 0009 left three points explicitly open; each point below
also records the phase-1 outcome:

- **The prototype.** ADR 0009's consequences require confirming, before a tenant depends on it, how
  far Ontop supports named graphs (from `rr:graphMap`), property paths for hierarchies (FR-HTML-05)
  and `DESCRIBE`. Where it does not, the tenant materialises instead. **Feature 088 phase-1
  outcome:** the real-Ontop suite ran and the verified compatibility matrix is recorded in
  [spec 088](../specs/088-ontop-r2rml-per-request/spec.md); arbitrary-length property paths are a
  verified **refusal** with materialise-instead guidance.
- **Access levels.** ADR 0009, decision 4 puts one named data source per access level, each with its
  own database account. An Ontop endpoint holds one JDBC account, so each level needs its own Ontop
  endpoint. The wiring routes per endpoint, not per level:
  `DataSourceProperties.levelCredentialKeys` varies the credentials on one source URL (FR-AC-03),
  and the routing repository selects a repository by `tenant:endpointPath` only (ADR 0029, feature
  073). **Feature 088 phase-1 outcome:** this per-endpoint limitation remains; neither the original
  wiring nor phase 1 selects a data source by the caller's access level. Per-level routing is the
  later phase named in decision 2. *(State at phase-1 writing time; per-level routing was
  implemented by the work-item-B option-2 amendment below.)*
- **The graph-permissions declaration.** [ADR 0011](0011-query-policy.md), decisions 6 and 7 let
  each data source declare whether it enforces graph permissions and refuse a source without them
  that serves several levels. **Feature 088 phase-1 outcome:** the declaration remains unimplemented
  in `DataSourceProperties` and in the validator; the rule exists only as ADR text and remains
  separate work, as the Consequences record. *(State at phase-1 writing time; the declaration and
  the validator rules were implemented by the work-item-A option-A and option-B amendments below,
  with the residuals recorded there.)*

Forces that shape the design:

- ADR 0009's consequences state that the core and the data source port do not change and that a
  relational source is a configuration matter: an Ontop service, a mapping and a named data source.
  Every place that switches on the data source kind today (`ConfigurationValidator`,
  `ApplicationConfig.repositoryOf`, the `/sparql` bindings, the search ports, the dataset metadata
  access point, the health indicator) already treats `kind: sparql` as "a SPARQL 1.1 Protocol
  endpoint", which is exactly what an Ontop endpoint is.
- A distinct kind `ontop` would touch every one of those switches, invite drift between them, and
  contradict "like a triple store" without adding behaviour the `sparql` kind does not already give.
- Every SPARQL query against an Ontop source becomes SQL against the source database (ADR 0009).
  The bounds that protect the database are the per-data-source timeout and result ceiling (ADR 0011,
  decision 9; NFR-OPS-02) and the description cache (NFR-OPS-03). Unlike the direct JDBC sources
  ([ADR 0091](0091-postgres-connection-pooling.md), [ADR
  0092](0092-trino-connection-pooling.md)) there is no SPieGeL-side connection pool to configure:
  the pooling lives in the Ontop service.
- Keyword search (FR-SRCH-01) uses the store's full-text index; an Ontop source has none (ADR 0009,
  consequences).

## Decision

1. **An Ontop source is declared as an ordinary data source of kind `sparql`.** Its `url` is the
   SPARQL endpoint of the Ontop service; `credential-key`, `level-credential-keys` and `timeout`
   have exactly the meaning they have for a store. There is no kind `ontop`, no
   `spiegel-adapter-out-ontop` module and no change to the `ResourceRepository` port, to
   `DataSourceProperties` or to the validator's kind list. The R2RML mapping, the JDBC connection
   and the database account are configuration of the Ontop service, outside SPieGeL; SPieGeL never
   sees the mapping and never translates SPARQL into SQL itself. This realises ADR 0009, decision 1
   and keeps its decision 3 intact for the translation route.
2. **One Ontop endpoint per access level, one named data source per level; the first phase serves
   one level per source.** Because an Ontop endpoint holds one JDBC account, the per-level
   separation of ADR 0009, decision 4 is realised by deploying one Ontop endpoint per level — its
   account reads only what that level may see, through views or row-level security — and declaring
   each as its own named data source. An Ontop source enforces no graph permissions at the SPARQL
   level, so under ADR 0011, decisions 6 and 7 it serves exactly one access level. Feature 088
   therefore scopes to sources that serve a single level (typically `PUBLIC`); routing a caller's
   level to that level's data source, which the current per-endpoint wiring does not do, is an
   explicit later phase and not part of this feature.
3. **The query policy of ADR 0011 applies unchanged.** A `/sparql` endpoint may name an Ontop data
   source (ADR 0009, decision 5, as amended by [ADR 0031](0031-configure-endpoints-by-kind.md));
   callers' queries are checked like on any store by the existing `QueryPolicy` of the web adapter
   (allowed forms `SELECT`, `CONSTRUCT`, `ASK`, `DESCRIBE`; `SERVICE` and updates refused), and the
   per-data-source timeout and result ceiling bound the SQL each query generates. Query templates
   are not checked at runtime; they must stay within the SPARQL subset Ontop supports, and that is
   guarded by tests, not by runtime checks. SPieGeL never rewrites a query (ADR 0011, decision 8);
   the SPARQL-to-SQL rewriting happens inside the Ontop service.
4. **The prototype ADR 0009 requires is part of the feature, not a predecessor.** Feature 088
   includes an integration-test suite that runs against a real Ontop service (the pinned official
   Docker image, over a small relational database with an example R2RML mapping) and executes
   SPieGeL's shipped default queries and representative `/sparql` queries through the existing
   `SparqlEndpointRepository` and `SparqlQueryPort`. The suite pins down named graphs (`rr:graphMap`),
   property paths (FR-HTML-05), `DESCRIBE`, `CONSTRUCT` and `ASK`, and its results are recorded as a
   compatibility matrix in the feature's spec. A tenant whose needs exceed the matrix materialises
   instead (ADR 0009); the matrix, not optimism, decides.
5. **Deployment and operator documentation complete the route.** The local development environment
   gains an optional Ontop service with an example mapping and database (`compose.yaml`), the
   commented `application.yml` gains an example data source that points at it, and a new operator
   document describes how to deploy one Ontop service per access level, how to mount the R2RML
   mapping and the database credentials, how to declare the data source in the YAML configuration,
   and the limitations: no full-text search (FR-SRCH-01 needs a store), no federation with a store
   (`SERVICE` is refused), the query subset of the compatibility matrix, and one service to deploy,
   monitor and keep up to date per source per level (ADR 0009, consequences).

## Consequences

- The translation route costs SPieGeL no new code on the reading side: no module, no port, no
  configuration record component. What the feature adds is verification (the integration suite and
  the compatibility matrix), deployment support (compose, example configuration) and documentation.
- Existing configurations are untouched: a deployment without an Ontop source behaves exactly as
  before, and a `kind: sparql` source that happens to be an Ontop endpoint is indistinguishable from
  a store in every kind switch.
- The access-level rule of ADR 0009, decision 4 is honoured in deployment (one endpoint and one data
  source per level) but not yet in routing: a tenant that needs several levels on relational data
  cannot route per level today and must wait for the later phase named in decision 2, or
  materialise. *(State at writing time; per-level routing was implemented by the work-item-B
  option-2 amendment below.)*
- The single-level rule currently rests on ADR text only: until the graph-permissions declaration of
  ADR 0011, decisions 6 and 7 is implemented, nothing at boot validates that an Ontop source serves
  one level. That validation is separate work; this ADR does not smuggle it in. *(State at writing
  time; implemented by the work-item-A option-A and option-B amendments below, with the residuals
  recorded there.)*
- Every query on an Ontop source becomes SQL. The timeout, the result ceiling and the cache bound
  the damage; the database's own capacity remains the operator's responsibility, and the Ontop
  service needs its own monitoring and updates.
- The compatibility matrix may show gaps in Ontop's SPARQL support (named graphs, property paths,
  `DESCRIBE`). Each gap is a documented reason for a tenant to materialise instead; closing a gap
  inside SPieGeL (for example by rewriting templates per source kind) would contradict ADR 0011,
  decision 8 and is not proposed.
- Keyword search over relational data still needs a materialised store or another search-oriented
  source; an Ontop source adds no full-text index (FR-SRCH-01, ADR 0009 consequences).
- Open question 28 remains open on which sources need currentness to the second; this feature
  provides the translation route without settling that question.

## Implementation note (feature 088, phase 1, 2026-12-23)

Phase 1 is implemented on branch `feature/088-ontop-implementation` and verified by tests that
actually ran against the pinned images — `ontop/ontop:5.5.0` (digest
`sha256:d19a2055b02812c8ecc0a00cca1733c1669c4143dfeb728acbfdff92b45e94d7`) over `postgres:16-alpine`
and `trinodb/trino:484` — through the existing `SparqlEndpointRepository`, `SparqlQueryPort` and
`DataSourceHealthIndicator`. Central integration accepted the design on 2026-12-23 after the
implementation mandate and the verified matrix; the later phases remain open. The verified compatibility matrix, the per-criterion evidence
and the explicitly open later phases (per-level routing, decision 2; the graph-permissions
declaration of ADR 0011, decisions 6–7) are recorded in
[spec 088](../specs/088-ontop-r2rml-per-request/spec.md). The matrix holds no unverified cells:
the arbitrary-length property paths are a verified **refusal** (materialise-instead), and both
PostgreSQL and Trino JDBC are verified, the latter with the caveats recorded in the matrix. The
operator document is `docs/how-to/ontop-source.md`.

## Amendment (tech-ontop follow-up, work item A option A)

The graph-permissions declaration of ADR 0011, decisions 6–7 — named here as remaining separate
work — is now implemented in its conservative form: `DataSourceProperties` gains the appended
`graphPermissions` component (absent = undeclared = today's behaviour), and the validator refuses
a source that declares `graph-permissions: false` together with `level-credential-keys` for two or
more access levels. The credential-fallback case and per-level routing (decision 2) remain open,
with their design settled in
[the design analysis](../analysis/05-architecture/ontop-per-level-routing-and-graph-permissions-design.md).
*(State at writing time; both were implemented by the later amendments below.)*

## Amendment (tech-ontop follow-up, work item B option 2: per-level routing)

The later phase named in decision 2 — per-level routing — is now implemented in the form the
design analysis recommended (option 2, level-aware selection inside the router):

- **Configuration.** `EndpointProperties` and `EndpointConfiguration` gain the appended
  `dataSourcesPerLevel` component (access-level name to data-source name, YAML key
  `data-sources-per-level`), after `accept` per the insertion-position rule, with a kept
  convenience constructor so existing call sites compile unchanged. The endpoint's own
  `data-source` or the tenant's `default-data-source` remains the default every unmapped level
  falls back to.
- **Routing.** `RoutingResourceRepository` holds per route a `RouteTargets` (default repository
  plus a repository per upper-case level name) and selects with `userContext.accessLevel()`,
  normalized with `trim().toUpperCase(Locale.ROOT)`; an unmapped level falls back to the default
  repository — the same fallback semantics as `SparqlEndpointRepository.authorizationFor`. The
  port is unchanged: the level already travelled in `UserContext`, and `configid` keeps its
  defined meaning (`tenantId:endpointPath`, ADR 0031, decision 11), so cache keys, metrics and
  logs are untouched.
- **Validation.** The validator refuses the map on kinds other than `document`/`collection`,
  unknown level names (FR-AC-03), unconfigured source names (AC-5.7), two keys that normalize to
  the same level, and any level of the tenant (its role-mapped levels plus `PUBLIC`) that resolves
  to no source. `ApplicationConfig.resourceRepository` fails the boot on an unconfigured per-level
  source, like it does for the default (ADR 0029, decision 5).

**Deliberate readings.**

1. **The default source stays mandatory.** An endpoint with only per-level sources and no
   `data-source`/tenant default remains refused by the existing ADR 0029, decision 5 rule, so the
   router always has a fallback repository. A per-level-only endpoint is a possible later
   relaxation, not smuggled in here.
2. **Level keys are normalized, not case-checked.** Configuration keys and the caller's level are
   compared after upper-casing, so `internal` and `INTERNAL` name the same level; two keys that
   normalize to the same level are refused rather than silently merged.
3. **Cache safety verified, not assumed.** The description cache key already carries the caller's
   access level (`DescriptionCache.CacheKey.accessLevel`, ADR 0020), so a description fetched
   through a level-specific repository is never served to a caller of another level; the
   background refresher reloads with the same user context. No cache change was needed.
4. **Binding regression found and fixed.** Appending the component plus a convenience constructor
   left `EndpointProperties` with two non-private constructors, and Spring Boot deduces a bind
   constructor only when at most one candidate is non-private: endpoint binding silently stopped
   (verified against a clean baseline worktree, where the same YAML bound correctly). The
   canonical compact constructor now carries `@ConstructorBinding`, the pattern
   `DataSourceProperties` already established. **Standing rule for future appends:** a record that
   gains a convenience constructor must annotate its canonical constructor with
   `@ConstructorBinding`, or its YAML binding silently breaks.

**Verification.** `RoutingResourceRepositoryTest` (level A → repository A, level B → repository B,
unmapped and absent level → default, close-once across levels), `ApplicationConfigRoutingTest`
(two real file sources routed per level through the bean wiring, boot failure on an unconfigured
per-level source), `ConfigurationValidatorTest` (five refusal rules plus an acceptance case),
`EndpointPropertiesPerLevelBindingTest` (YAML keys bind; absent keys bind to an empty map), and a
live `@SpringBootTest` check that the real `application.yml` endpoint set still binds. Full
reactor: 1.612 tests, 0 failures. The full single-level rule (work item A, option B) remains open
and is sequenced next in the design analysis. *(State at writing time; the rule was implemented by
the work-item-A option-B amendment below.)*

## Amendment (tech-ontop follow-up, work item A option B: the full single-level rule)

*(Label qualified 2026-12-25: "full single-level rule" names the configured-endpoint rule of
`validateGraphPermissionsReachability` WITH the recorded residuals of deliberate readings 3–4 — it
is not residual-free.)*

The credential-fallback case left open by the option-A amendment is now validated:
`ConfigurationValidator.validateGraphPermissionsReachability` refuses a data source that declares
`graph-permissions: false` when **two or more access levels reach it** through the configured
endpoints. The reaching levels are counted over the query paths the configuration determines:

- every document or collection endpoint resolves a source per level — its `data-sources-per-level`
  entry, else its `data-source`, else the tenant's default — for each level of the tenant (the
  distinct values of its `access-levels` role mapping plus PUBLIC);
- every `sparql` or `search` endpoint is queried by **every** level of the tenant on one URL with
  credential fallback (`SparqlQueryPort.authorizationFor`), so all of the tenant's levels reach
  that endpoint's source.

The effective endpoint set is the configured one, or the default set of ADR 0031, decision 13 when
a tenant configures none — the same fallback `ApplicationConfig.endpointsOf` applies at runtime.
The conservative option-A rule (explicit `level-credential-keys` for several levels) stays in
force next to this one, and undeclared `graph-permissions` never fires either rule.

**Deliberate readings.**

1. **The sparql and search paths count.** The approved design counted document/collection
   routing only; the wiring shows the `/sparql` and search endpoints reach their source for every
   level of the tenant with credential fallback on one URL, which is exactly the sharing the ADR
   targets, so they are counted. A multi-level tenant that declares `graph-permissions: false` on
   a source must therefore give each level its own source and endpoint, or drop the shared
   `/sparql`/`search` endpoint on that source.
2. **Levels are counted as distinct level names, unioned over tenants** (the approved definition);
   cross-tenant sharing of one source by the same level name is a separate concern, not smuggled
   in here.
3. **Residual, recorded not fixed (wording corrected 2026-12-25; state at that amendment —
   approved and implemented later on 2026-12-25, see below):** the deferred PUBLIC query paths —
   the dataset-description (void) statistics (`DatasetStatistics`),
   sitemap (`SitemapHandler`), portal (`PortalEndpointHandler`), front-page blocks
   (`PageEndpointHandler`), events (`EventsEndpointHandler`) and thesaurus
   (`ThesaurusHierarchy`) — are not counted by the rule. The original wording said they run on
   the tenant's default source "with the requesting caller's context"; the code shows they
   execute as **anonymous/public** — `UserContext.of("anonymous", Set.of())`, the public access
   level — on the tenant's default source, except the front-page blocks and the events query,
   which run on their endpoint's own data source first, falling back to the tenant default
   when the endpoint names none (`EndpointRouteRegistrar.registerPage`/`registerEvents`); sitemap,
   portal, statistics and thesaurus (the hierarchy via the document endpoint's registration)
   use the default alone. **These paths sit outside the validator's reachability count and
   can combine with the
   counted routes to share one source across levels**: a source reached by exactly one level
   through the counted endpoint routes can still be reached by PUBLIC through these uncounted
   paths at runtime, so passing validation is not proof of single-level exclusivity (see the
   operator warning below). Example
   queries are not a separate path at all: the editor opens them as `?query=` URLs on the
   tenant's `/sparql` endpoint, which the rule already counts for every level. The residual that
   remains is that these public-level paths sit outside the validator's reachability count;
   counting them explicitly remains a product-gated later tightening, not made here.
4. **Search counting: a conservative over-approximation (recorded 2026-12-25; state at that
   amendment — approved and implemented later on 2026-12-25, see the approval status block below);
   the fan-out omission is historical.** The rule counts every `search` endpoint's
   source as reached by
   **all** of the tenant's levels, but `SearchEndpointHandler` currently executes each keyword as
   **anonymous/public** — `UserContext.of("anonymous", Set.of())` — so the all-level search count
   is a recorded conservative over-approximation of today's reachability and can refuse a
   configuration that is safe as deployed; relaxing it remains a product decision, not made here.
   *(Historical — state at the option-B amendment: the cross-source search fan-out sources
   named in the tenant's `searchSettings.sources` (FR-SRCH-02, feature 054, ADR 0082) were
   **omitted** from the count — only the search endpoint's own data source was counted.)*
   **Current status (fan-out counting implemented in the previous increment; both search sources
   PUBLIC only since approval 2 of 2026-12-25 — see the approval status block below):** the
   validator counts configured SPARQL sources named by `search-settings.sources` like the primary
   source — since approval 2 both count PUBLIC only, matching the anonymous runtime — while
   unconfigured and non-SPARQL sources are skipped and count for nothing, matching the runtime
   wiring of `ApplicationConfig.crossSourceSearchServices`. The six public paths of reading 3 are
   counted when active since approval 1 of 2026-12-25 (approval status block below).

**Operator warning (2026-12-25; state at the option-B amendment — these paths are counted
since approval 1 of 2026-12-25, see the approval status block below).** The PUBLIC query paths —
front page
(`PageEndpointHandler`), events (`EventsEndpointHandler`), sitemap (`SitemapHandler`), thesaurus
(`ThesaurusHierarchy`), portal (`PortalEndpointHandler`) and dataset-description statistics
(`DatasetStatistics`) — execute as anonymous/public: the front-page blocks and the events query
run on their endpoint's own data source first, falling back to the tenant default when the
endpoint names none (`EndpointRouteRegistrar.registerPage`/`registerEvents`), while sitemap,
thesaurus, portal and statistics run on the tenant's default source alone (the hierarchy via
the document endpoint's registration) — and are explicitly deferred by the recorded residual
above (deliberate reading 3; lines 246-257 of this ADR before the 2026-12-25 status header,
lines 279-300 in the current file) and **not counted** by
`validateGraphPermissionsReachability`. A configuration that passes the validator — including a
valid per-level `data-sources-per-level` mapping — can therefore still share one source across
levels through these paths: a passing validation is not proof of single-level exclusivity. The
validator is deliberately not expanded here for these deferred paths; counting these paths and
relaxing the conservative search count remain product decisions.

**Verification (evidence at this option-B amendment of 2026-12-25 only — not current).** Five
validator tests in `ConfigurationValidatorTest`: refusal via the default
endpoint set of a multi-level tenant, refusal via per-level routing that maps two levels to one
source, acceptance when each level resolves to its own source, refusal via a shared `/sparql`
endpoint, and a pin that undeclared `graph-permissions` never fires. Full reactor: 1.617 tests,
0 failures at that amendment. With this increment the three design steps of the tech-ontop design
analysis are implemented; its section 6 records the status. The residuals recorded at this
amendment — the uncounted PUBLIC query paths (deliberate reading 3) and the conservative
all-level search count (deliberate reading 4) — remained open and product-gated at that
amendment (both approved later on 2026-12-25, see the approval status block below); the fan-out
omission also recorded in reading 4 was historical and is addressed by the change implemented in
this increment, described there.

**Verification at the fan-out increment (historical — state at that increment; test names updated
to the current ones).** The change added three validator tests in `ConfigurationValidatorTest`:
`graphPermissionsFalseReachedByPublicViaFanOutAndInternalViaDocumentIsRefused` (positive
two-level refusal: PUBLIC via the fan-out plus INTERNAL via document routing, naming both levels;
restored in security review turn 1 after the approvals turn reworked the original all-levels
refusal test into the PUBLIC-only acceptance
`graphPermissionsFalseReachedByPublicOnlyViaCrossSourceSearchFanOutIsAccepted`),
`graphPermissionsFalseOnANonSparqlCrossSourceSearchSourceIsNotCounted` (non-SPARQL control, now
two-level and kind-filter-sensitive) and
`graphPermissionsFalseReachedByOneLevelViaCrossSourceSearchFanOutIsAccepted`
(one-level control). **Parent integration evidence, 2026-12-25T15:04:50+01:00, on the integrated
working tree:** full offline reactor BUILD SUCCESS in 01:03 — 1,780 tests, 0 failures, 0 errors,
16 skipped across 12 modules; focused runs on the same tree: `ConfigurationValidatorTest` 147/147
(includes the three fan-out tests), `ConfigurationValidatorEmissionOrderTest` 7/7,
`ApplicationConfigMapSettingsTest` 10/10, `SparqlEndpointRepositoryTest` 34/34 and
`DocumentListEmissionOrderIntegrationTest` 8/8, all zero failures/errors. Independent Ontop
reviewer turn3 reported NO BLOCKERS. Supplementary worker evidence, not a substitute for the
parent runs: a direct config-package run of 200/200 tests and a red-on-HEAD check failing exactly
on the new regression test. At that increment the deferred PUBLIC query paths (reading 3) and the
SEARCH all-level over-approximation (reading 4) remained explicitly open and product-gated; both
were approved later on 2026-12-25 — see the approval status block below.

**Approval status (product approvals 1 and 2 of 2026-12-25; implemented in this increment with
direct evidence — parent verification complete, see the security review turn 1 block item (8)
below).** **Approval 1** adds the six deferred PUBLIC query paths
of reading 3 to `validateGraphPermissionsReachability`, counted only when actually active and with
the runtime's source selection: front-page blocks and events anonymous/PUBLIC on the endpoint's own
data source first, else the tenant default (`EndpointRouteRegistrar.registerPage` /
`registerEvents`); sitemap and void/dataset-description statistics anonymous/PUBLIC on the tenant
default; thesaurus hierarchy anonymous/PUBLIC on the tenant default via the document registration,
only when enabled; portal catalogue anonymous/PUBLIC on the tenant default, only with a portal
endpoint and portal-source catalogue or both *(original approval-1 wording — superseded by the
worker turn-11 decision recorded below: configuration mode including unset now also counts PUBLIC
on a configured SPARQL tenant default)*. Example queries stay on the already-counted `/sparql`
endpoint (no duplicate path); the document/collection/SPARQL counting and the configured-SPARQL
fan-out counting are preserved. **Approval 2** counts the search primary source and every wired
fan-out source PUBLIC only, matching the anonymous runtime (`SearchEndpointHandler.runSearch`
creates `UserContext.of("anonymous", Set.of())`), instead of every tenant level; the
configured-SPARQL filtering of `ApplicationConfig.crossSourceSearchServices` is preserved.
**Direct evidence (interim, direct javac/JUnit, not a Maven run):** against the pre-approval
validator exactly seven red-first tests fail — five previous false approvals (deferred default
routes, page-blocks override, events override, portal catalogue, enabled hierarchy: the
graph-permissions:false source reached PUBLIC via the newly counted route and INTERNAL via
document routing) and two previous false refusals (search primary and fan-out counted every tenant
level) — while all six controls and all 200 pre-existing config-package tests pass before and
after; with the fix the config package ran 212/212 at that increment (228 executed / 228 passed
after security review turn 1 and the worker turn-11 portal decision — see the blocks below).
Runtime context-capturing tests prove the anonymous/public context reaches the primary port and
every fan-out source:
`CrossSourceSearchServiceTest` 10/10, `CrossSourceSearchIntegrationTest` 9/9 (three context
proofs), `SearchIntegrationTest` 8/8, `ListSearchIntegrationTest` 7/7. The known limitation
flagged here for the parent security review (now complete — turn 3 reported no findings) — the
sitemap, statistics, hierarchy, portal and default-fallback page/events routes all contributing
PUBLIC on the same tenant default, so their per-route conditions were not independently
observable — is addressed in the security review turn 1 block below (per-route seam plus mutation
evidence). Reading 3's operator warning and
reading 4's over-approximation wording above describe the state at their writing time and are
preserved as history; this block records the approvals, the block below the current status.

**Security review turn 1 (2026-12-25, validation security reviewer; implemented with direct
evidence — parent verification complete (item (8) below).** (1) Restored positive
fan-out coverage: `graphPermissionsFalseReachedByPublicViaFanOutAndInternalViaDocumentIsRefused`
refuses a fan-out source that document routing also gives to INTERNAL, naming [INTERNAL, PUBLIC];
the non-SPARQL fan-out control is now two-level and kind-filter-sensitive. Mutation evidence:
deleting the fan-out loop fails exactly the positive refusal test; removing the SPARQL kind filter
fails exactly the non-SPARQL control. (2) Per-route contributions are exposed through the
package-private `ConfigurationValidator.routeLevels` seam (`QueryRoute` enum), with independent
active/inactive tests for sitemap, statistics, portal, hierarchy and page/events override and
default fallback; disabling each named route fails exactly its own test (mutation runs M3–M7),
and the page/events override positives keep passing when the fallback is disabled (M7). (3) Every
approval-1 PUBLIC route contribution is now gated on the resolved source being a configured SPARQL
data source (`ApplicationConfig.dataSourceBindings` creates query bindings only for kind sparql),
with non-SPARQL default and page/events-override controls for csv, json, postgresql and xml;
removing each gate fails exactly its control (M8–M11). (4) Primary replacement measured:
`CrossSourceSearchIntegrationTest.whenBothPrimaryAndCrossSourceAreWiredThePrimaryPortIsNotCalled`
proves zero primary calls with both wired (cross-source replaces primary at runtime); the
validator counts the primary source too — conservative safe direction, unchanged pending decision.
Pre-existing primary-kind residual unchanged: the runtime wires the primary port only for a
configured SPARQL source (`ApplicationConfig.searchPorts`) while the primary count is not
kind-filtered — conservative safe direction, unchanged pending decision. (5) Portal configuration
mode measured (test `configurationModePortalHtmlRunsTheCatalogueQueryOnceOnTheDefaultBinding` in
`PortalIntegrationTest`): the HTML serve path triggers the tenant's portal query anonymously on
the default binding once per boot, with exact query text and anonymous/public context captured.
**Worker turn-11 decision (inside the approved "all six active PUBLIC routes" scope, option a):**
configuration-mode portal now counts PUBLIC on the tenant default like catalogue/both — a
fail-closed, validator-only change with no handler logic change; the measured once-per-boot
anonymous query is the runtime fact behind it. New pins:
`routeLevelsPortalConfigurationModeCountsPublicOnTheSparqlDefault` (mutation M12, disabling only
the configuration-mode contribution, fails exactly this test), plus end-to-end refused / PUBLIC-
accepted / non-SPARQL-default-excluded / unresolvable-empty controls. Honest scope note: the
portal query runs on the tenant default, where the always-active sitemap/statistics routes
already contribute PUBLIC, so the portal contribution is independently observable at the seam
level; the end-to-end refusal pins the overall behaviour. (6) Option A proven
independent: `graphPermissionsFalseWithLevelCredentialKeysFiresOptionAWhenOptionBDoesNot` — the
credential-map rule fires while the reachability rule does not. (7) Counts reconciled from worker
direct runs — the reviewer has not executed the mutations or Maven: the config package declares
229 `@Test` methods and executes 228 (one opt-in skip per the reviewer's declaration); the worker
direct run found 228, executed 228 and passed 228 on the new validator after worker turn 11
(223/223 after security review turn 1). The separate pre-existing HEAD baseline is 200 executed
tests, all passing on both old and new. The worker-reported HEAD-validator run passed 211 and
failed exactly the 17 post-HEAD behaviour/API tests (7 approval red-first + the worker turn-11
configuration-mode end-to-end refusal + 9 seam tests using the new `routeLevels` API), while the
restored positive fan-out refusal, the upgraded non-SPARQL control, the non-SPARQL kind-gate
controls and the option-A proof pass on both old and new. Worker-run mutations M1–M12 each fail
exactly their intended test(s); no Maven was run by the worker. (8) Parent verification (combined,
complete, parent-run): focused reactor 328 tests — `ConfigurationValidatorTest` 175/175,
`CrossSourceSearchServiceTest` 10/10, `CrossSourceSearchIntegrationTest` 9/9,
`SearchIntegrationTest` 8/8, `ListSearchIntegrationTest` 7/7, `PortalIntegrationTest` 4/4; full
offline reactor BUILD SUCCESS — 2,063 tests, 0 failures, 0 errors, 16 skipped across 211 current
reports; `fmt:check` and `git diff --check` green; validation-security-reviewer turn 3 reported
NO BLOCKERS/HIGH/MEDIUM/LOW. Worker-direct numbers above (229 declared / 228 executed, M1–M12,
211/17) remain worker-attributed, not parent proof.

## Amendment (2026-12-25): per-level routing depends on the OQ 44 propagation fix

The work-item-B amendment above states that "the level already travelled in `UserContext`". That
overstated the implemented state: the inbound `AuthenticationFilter` built the outbound
`UserContext` before recomputing the access level from the roles, so the context stayed `public`
for every caller and per-level routing silently fell back to the default repository. The
access-level request attribute was always correct; only the outbound context was wrong. The filter
now computes `levelOf` before constructing the `UserContext` (OQ 44; [ADR
0037](0037-authentication-and-access-levels-in-the-web-adapter.md), amendment of 2026-12-25), and
`AccessLevelPropagationTest` verifies the real filter through the real `RoutingResourceRepository`.
Per-level routing (decision 2, work item B) therefore depends on this corrected propagation; this is
not a credential end-to-end verification against a live per-level endpoint.

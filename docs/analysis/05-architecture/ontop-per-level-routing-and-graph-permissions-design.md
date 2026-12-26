# Ontop per-level routing and the graph-permissions declaration — design analysis (implemented 2026-12-25; residuals approved, parent verification complete)

*Implementation-status note (2026-12-25):* the header block and §1 below record the state at
writing time and are kept as history. **All three design steps are now implemented** (§6): work
item A option A (the `graphPermissions` declaration and the conservative validator rule), work
item B option 2 (per-level routing through `data-sources-per-level`) and work item A option B
(the single-level reachability rule over the configured endpoints — the "full single-level rule"
label qualified: with recorded residuals, not residual-free — `validateGraphPermissionsReachability`) — recorded in the amendments
of [ADR 0116](../../adr/0116-ontop-r2rml-per-request-design.md); the product decisions of §4 are
settled by those implementations. **Implementation is not residual-free:** both recorded
residuals were approved on 2026-12-25 and implemented with direct evidence — the six PUBLIC
query paths (front page, events, sitemap, thesaurus, portal, void statistics) now count when
active, and the search primary and fan-out sources count PUBLIC only instead of every tenant
level — parent verification complete (focused 328-test reactor; full offline reactor BUILD
SUCCESS 2,063 tests, 0 failures — ADR 0116 security review block item (8)). **Security review
turn 1 (2026-12-25)**
hardened the rule without changing the approved scope: the approval-1 routes count only on
configured SPARQL sources (query bindings exist only for kind sparql), per-route contributions are
evidenced through the package-private `routeLevels` seam with per-route mutation evidence, positive
fan-out refusal coverage is restored, and one residual is recorded pending decision — the
primary source is counted although the runtime replaces it with the cross-source service when both
are wired (measured: zero primary calls; primary-replacement and primary-kind residuals explicit
and unchanged). The configuration-mode portal gap is resolved (worker turn 11, option a, inside
the approved scope): configuration-mode portal HTML measurably runs the anonymous catalogue query
once per boot on the default binding, and the validator now counts it — fail-closed,
validator-only, no handler change. Config package 229 declared / 228 executed (one opt-in skip),
228 passed in the worker direct run; parent verification complete (ADR 0116 security review
block item (8) and worker turn-11 blocks). The cross-source fan-out omission is **historical**:
the validator now counts configured SPARQL sources named by
`search-settings.sources` like the primary source and skips unconfigured and non-SPARQL sources
(matching `ApplicationConfig.crossSourceSearchServices`) — implemented in this increment with
parent integration evidence — see §6 and the ADR 0116
work-item-A option-B amendment (deliberate readings 3–4 and the operator warning). Two §1
statements are specifically overtaken:
`DataSourceProperties` has since gained the appended `graphPermissions` component (work item A
option A), and the `UserContext` propagation bug — `AuthenticationFilter` built the outbound
context before recomputing the caller's level, so it stayed `public` — was fixed in commit
`845eb86` (OQ 44; ADR 0116 amendment of 2026-12-25), so the caller's level now actually travels
in `UserContext`.

- **Status:** Design analysis, partially implemented. **Work item A option A is implemented** (the `graphPermissions` declaration and the conservative validator rule — see ADR 0011's amendment note); work item A option B and work item B (per-level routing) remain design-only and gated on the product decisions in §4. [ADR 0116](../../adr/0116-ontop-r2rml-per-request-design.md) names per-level routing "an explicit later phase" (decision 2) and the graph-permissions declaration "separate work" (Consequences). *(State at writing time, 2026-12-25 — all three steps are now implemented; see the implementation-status note above and §6.)*
- **Date:** 2026-12-25
- **Context:** feature 088 phase 1 realised and verified the Ontop route as an ordinary `kind: sparql` data source ([spec 088](../../specs/088-ontop-r2rml-per-request/spec.md), operator guide `docs/how-to/ontop-source.md`). Two points of [ADR 0009](../../adr/0009-ontop-for-relational-sources.md) remain open in code: per-level routing (one Ontop endpoint holds one JDBC account, so each access level needs its own endpoint and named data source) and the graph-permissions declaration of [ADR 0011](../../adr/0011-query-policy.md), decisions 6–7. *(State at writing time, 2026-12-25 — both points are now implemented; see §6.)*

## 1. Current state (verified in the code at writing time, 2026-12-25)

- **Data sources** (`DataSourceProperties`, spiegel-bootstrap): 15 record components ending in `emissionOrder` (appended per the insertion-position rule, with a kept convenience constructor). `levelCredentialKeys` maps an access-level name to a credential key (FR-AC-03); the validator checks that each key names a known access level, nothing more. *(State at writing time; `graphPermissions` has since been appended — work item A option A, §6.)*
- **Credential fallback** (`SparqlEndpointRepository.authorizationFor`): `credentialKeysByLevel.getOrDefault(level, defaultCredentialKey)` — a level not explicitly mapped is served by the **default** credential on the same URL.
- **Routing** (`RoutingResourceRepository`, ADR 0029/feature 073): the only `ResourceRepository` bean; selects the target by `resource.configid()` = `tenantId:endpointPath` (ADR 0031, decision 11); one repository per data source, several routes may share one. The port method is `findByResource(UserContext, SpResource, Profile)`.
- **The caller's level travels in `UserContext`** (`UserContext.accessLevel`, default `"public"`) — so the router already receives the level without any port change. *(State at writing time; the propagation bug that kept the outbound context `public` for every caller was fixed in commit `845eb86` — OQ 44, ADR 0116 amendment of 2026-12-25.)*
- **Tenants** declare `accessLevels` (role → level name); endpoints name their `dataSource` (the tenant's default when omitted).

## 2. Work item A — the graph-permissions declaration (ADR 0011, decisions 6–7)

**Configuration.** Append `graphPermissions` (Boolean) to `DataSourceProperties`, **after** `emissionOrder`, per the insertion-position rule, with a kept convenience constructor. `null` means **undeclared**.

**Deliberate reading (proposed):** undeclared keeps today's behaviour — no validation change. The ADR's mandatory declaration becomes enforceable per source as tenants declare it; making the declaration mandatory for every source is a later, breaking change of its own. This reading exists because defaulting to either `true` or `false` would silently change the validation outcome for every existing configuration.

**The validator rule (decision 7) and its operationalization.** "A data source that does not enforce graph permissions is shared by more than one access level" admits two readings, because of the credential fallback in §1:

- **Option A (conservative, unambiguous):** refuse when `graph-permissions: false` **and** `level-credential-keys` names **two or more** levels — the source is explicitly configured to serve several levels on one URL, which a store without graph permissions cannot honour.
- **Option B (full):** also refuse when a tenant with two or more access levels uses the source and some of those levels are **not** separately mapped — they fall back to the default credential and therefore share one account's graph visibility. This requires the validator to cross-reference tenants → endpoints → data sources and to model the fallback; it is the reading that actually prevents the leak the ADR targets.

**Recommendation:** implement **Option A now** (unambiguous, and harmless to existing configurations because the declaration is opt-in), and fold **Option B** into the per-level routing phase (§3), which needs the same tenant → level → source model. Both options need validator tests; Option A needs none of the routing machinery.

## 3. Work item B — per-level routing (ADR 0116, decision 2)

**Problem.** An Ontop endpoint holds one JDBC account, so each access level needs its own Ontop endpoint, declared as its own named data source. Today the router selects by `configid` only, so a caller's level cannot pick that level's data source; `levelCredentialKeys` varies credentials on one URL, which is exactly what an Ontop endpoint cannot honour.

**Design options:**

- **Option 1 — level in the opaque route key.** The web adapter appends the caller's level to the `configid` it fills in (`tenantId:endpointPath:level`); the router holds one repository per (route, level). The port is unchanged (the key is opaque to the core), but the meaning of `configid` — defined by ADR 0031, decision 11 as `tenantId:endpointPath` — changes, and every consumer of `configid` (cache keys, metrics, logs) must be reviewed.
- **Option 2 — level-aware selection inside the router (recommended).** The router holds, per route, a map from access level to repository and selects with `userContext.accessLevel()` — which §1 verified already travels in the port method. `configid` keeps its defined meaning; the port is unchanged; the cache key already includes the level (NFR-SEC-03). Configuration: an endpoint gains an **appended** per-level data-source map (level name → data source name, with the existing `dataSource` as the default), and the validator enforces that every level of the tenant resolves to a source.

**Recommendation: Option 2**, sequenced after work item A so the validator can also enforce the single-level rule per routed source (a level-routed endpoint's sources each serve exactly one level — which is what makes an Ontop source without graph permissions safe to route).

**Verification.** The Docker Compose Ontop profile (`docker compose --profile ontop up ontop`) provides a real Ontop service over PostgreSQL for integration evidence; per-level routing itself can be pinned with two stub repositories in a `RoutingResourceRepository` test (level A → repository A, level B → repository B, unmapped level → default), plus validator tests for the new endpoint component.

## 4. Product decisions needed before any build

*(State at writing time, 2026-12-25 — all four decisions below were settled by the implementations
recorded in §6; the section is kept as history.)*

1. **Declaration default:** undeclared = no validation change (recommended, §2) versus mandatory declaration now (breaking).
2. **Validator rule:** Option A now, Option B with the routing phase (recommended) versus Option B immediately.
3. **Per-level routing:** Option 2, level-aware selection inside the router (recommended) versus Option 1, level in the route key.
4. **Endpoint configuration:** appended per-level data-source map with the existing `dataSource` as default (recommended) versus a new endpoint kind or a tenant-level map.

## 5. Sequencing proposal

*(State at writing time, 2026-12-25 — all three steps were implemented as recorded in §6; the
section is kept as history.)*

1. Work item A, Option A: declaration component + mapping + conservative validator rule + tests (small, no runtime behaviour change for undeclared sources).
2. Work item B, Option 2: per-level endpoint configuration + level-aware router + tests (the ADR 0116 later phase).
3. Work item A, Option B: the full single-level rule, reusing the tenant → level → source model from step 2.

Each step is a separate coherent increment with its own tests, ADR 0116/spec 088 notes and full-reactor verification.

## 6. Implementation status

- **Step 1 (work item A, option A) — done.** `graphPermissions` appended to
  `DataSourceProperties` (undeclared = today's behaviour), conservative validator rule, binding
  and validator tests; recorded in the amendments of ADR 0011 and ADR 0116.
- **Step 2 (work item B, option 2) — done.** `dataSourcesPerLevel` appended to
  `EndpointProperties`/`EndpointConfiguration` (YAML `data-sources-per-level`), per-route
  `RouteTargets` in `RoutingResourceRepository` with level-aware selection and default fallback,
  boot-time and validator enforcement, commented `application.yml` example, and tests
  (`RoutingResourceRepositoryTest`, `ApplicationConfigRoutingTest`, `ConfigurationValidatorTest`,
  `EndpointPropertiesPerLevelBindingTest`). Full reactor 1.612 tests, 0 failures *(evidence at the
  per-level-routing increment only; later increments changed the total)*. Deliberate
  readings — mandatory default source, normalized level keys, cache safety via the existing
  `CacheKey.accessLevel`, and the `@ConstructorBinding` rule for records with convenience
  constructors — are recorded in the amendment of
  [ADR 0116](../../adr/0116-ontop-r2rml-per-request-design.md).
- **Step 3 (work item A, option B) — done as the configured-endpoint rule with recorded
  residuals** (the "full single-level rule" label is qualified: not residual-free).
  `validateGraphPermissionsReachability` refuses a
  `graph-permissions: false` source that two or more access levels reach through the configured
  endpoints (document/collection routing per level; sparql and search endpoints for every level
  with credential fallback), with the default endpoint set applied when a tenant configures none.
  Five validator tests; full reactor 1.617 tests, 0 failures *(evidence at the option-B amendment
  of 2026-12-25 only, not current)*. Deliberate readings — the sparql and
  search paths count, levels are distinct names unioned over tenants, and the deferred PUBLIC
  query paths (void statistics, sitemap, portal, front page, events, thesaurus) are a recorded
  residual, while example queries use the counted `/sparql` endpoint — are in the
  amendment of [ADR 0116](../../adr/0116-ontop-r2rml-per-request-design.md). The three design
  steps are implemented; the analysis is **not residual-free**. Recorded residuals at the
  option-B amendment (ADR 0116, work-item-A option-B amendment, deliberate readings 3–4; state at
  that increment): the PUBLIC query paths — front page, events, sitemap, thesaurus, portal, void
  statistics — ran anonymous/public (`UserContext.of("anonymous", Set.of())`) and were explicitly
  deferred and not counted — they could combine with counted routes to share a source across
  levels; the all-level search count was a recorded conservative over-approximation although
  `SearchEndpointHandler` already queried as anonymous/public. **Both were approved on 2026-12-25
  and implemented with direct evidence** — the six paths now count when active and the search
  primary and fan-out sources count PUBLIC only; parent verification complete (ADR 0116 security
  review block item (8)).
  *(Historical — state at the option-B amendment: the cross-source search fan-out
  sources (`searchSettings.sources`, FR-SRCH-02, feature 054) were omitted from the count.)*
  **Current status (implemented in this increment; parent evidence below):** the validator now
  counts configured SPARQL sources named by `search-settings.sources` like the primary source, and
  skips unconfigured and non-SPARQL sources, matching `ApplicationConfig.crossSourceSearchServices`.
  **Operator warning (state at the option-B amendment):** a valid per-level configuration could
  still share a source across levels through the then-deferred paths — passing the validator was
  not proof of single-level exclusivity. Both product decisions were approved on 2026-12-25 and
  implemented (ADR 0116 approval status block); the known limitation of the level-set accounting
  on the shared tenant default is flagged there for the parent security review, now complete
  (turn 3 reported no findings).
- **Change at the fan-out increment (historical — state at that increment; test names updated to
  the current ones).** Three validator tests were added in `ConfigurationValidatorTest`:
  `graphPermissionsFalseReachedByPublicViaFanOutAndInternalViaDocumentIsRefused` (positive
  two-level refusal, restored in security review turn 1 after the approvals turn reworked the
  original all-levels test into the PUBLIC-only acceptance
  `graphPermissionsFalseReachedByPublicOnlyViaCrossSourceSearchFanOutIsAccepted`),
  `graphPermissionsFalseOnANonSparqlCrossSourceSearchSourceIsNotCounted` (non-SPARQL control, now
  two-level and kind-filter-sensitive) and
  `graphPermissionsFalseReachedByOneLevelViaCrossSourceSearchFanOutIsAccepted` (one-level control).
  **Parent integration evidence, 2026-12-25T15:04:50+01:00, on the integrated working tree:** full
  offline reactor BUILD SUCCESS in 01:03 — 1,780 tests, 0 failures, 0 errors, 16 skipped across 12
  modules; focused `ConfigurationValidatorTest` 147/147 (includes the three fan-out tests), zero
  failures/errors; the remaining focused runs of the same parent evidence are recorded in ADR 0116.
  Independent Ontop reviewer turn3 reported NO BLOCKERS. Supplementary worker evidence, not a
  substitute for the parent runs: a direct config-package run of 200/200 tests and a red-on-HEAD
  check failing exactly on the new regression test. At that increment the deferred PUBLIC paths
  and the SEARCH all-level over-approximation remained explicitly open and product-gated; both
  were approved later on 2026-12-25 — see the status note above and the ADR 0116 approval status
  block.

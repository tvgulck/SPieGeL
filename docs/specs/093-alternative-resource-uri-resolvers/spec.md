# Feature 093: Alternative resource URI resolvers — `?uri=` parameter and data lookup (FR-URI-13, open question 46; ADR 0121)

**Status:** Draft (per repository convention; accepted phased on 2026-12-25 — ADR 0121 Accepted: `uri-parameter` first, `data-lookup` on demonstrated need; parameter name `uri` confirmed). Phase 1 (`uri-parameter`) is implemented in three landed increments plus the test-only increment 4 (configuration/validation, then resolver + handler wiring + tests, then the remaining phase-1 acceptance evidence, then the AC-1.3 cache-identity evidence), **with the AC-1.3 amendment approved on 2026-12-25 and now verified**: the product owner chose "Alleen situatie 1" — AC-1.3 means exact once-decoded-string identity only (two `?uri=` wire encodings that the servlet decodes once to the exact same string share one cache entry and entity tag; once-decoded strings that differ remain separate even when the allowlist comparison normalises them equal), cache entries stay keyed by the raw URI as sent ([ADR 0121](../../adr/0121-alternative-resource-uri-resolvers-design.md) decision 9 and implementation note, deliberate reading 4, amended), and AC-1.3 is ticked on the combined parent verification of 2026-12-26 (focused reactor 328 tests with `UriParameterResolverIntegrationTest` 20/20 inside it; full offline reactor BUILD SUCCESS, 2,063 tests, 0 failures, 0 errors, 16 skipped across 211 current reports, 0 stale; `fmt:check` and `git diff --check` green; independent uri-fill reviewer NO BLOCKERS/HIGH/MEDIUM — evidence in increment 4). Phase 2 (`data-lookup`) is not built. See the implementation note at the end.
**Created:** 2026-12-23
**Branch:** `feature/093-uri-resolver-design` (feature 093)

---

## Problem Statement

FR-URI-13 requires that a document endpoint can describe a resource URI of any shape and any host. [ADR 0031](../../adr/0031-configure-endpoints-by-kind.md), decision 3, delivered that as the first *resource URI resolver*: the endpoint's resource URI template, filled in with the variables of its path (`ResourceUriTemplates.fillResourceUri`, called from `DocumentEndpointHandler` and `CollectionEndpointHandler`). That covers every URI that fits a path pattern, but [open question 46](../../analysis/06-open-questions.md#uri-policy) explicitly left two other resolvers for later:

- a `?uri=` parameter, for URIs that fit no path pattern — which needs a rule for the URIs it accepts;
- a lookup in the data, for URLs with a code that is not part of the resource URI — which costs a query and can find several resources.

Both cases occur in practice: datasets that mix URI shapes whose variables cannot all be captured by one path template (including URIs with their own query or fragment, and hash-URI terms the server never sees through a path, FR-URI-12), and domains whose public codes or legacy URLs live only as property values in the data, not in any URI.

*(Historical — the original phase-0 design-only statement, superseded by the landed phase-1 increments recorded in the implementation note below.)* **This spec was design-only at phase 0; it implemented nothing then.** It worked out the acceptance rules, percent-encoding, query and fragment behaviour, route conflicts, multiple lookup results, the security requirements (NFR-SEC-06, NFR-SEC-07, NFR-SEC-04), caching and deterministic error answers for both resolvers, and compared the alternatives with a recommendation and explicit product choices. [ADR 0121](../../adr/0121-alternative-resource-uri-resolvers-design.md) records the decision (Status: Accepted, 2026-12-25; phased build confirmed, parameter name `uri`).

## Should This Be Built Now? (assessment against open question 46)

*(Historical — the original phase-0 assessment and build recommendation below are state at writing time, kept for the record. Superseded for phase 1 by the landed increments 1–3: `uri-parameter` is implemented — see the status line above and the implementation note below. Still in force: implementation remains opt-in per endpoint, and the phase-2 gate — `data-lookup` is built only when a domain demonstrates codes that live only in the data (ADR 0121, decision 12).)*

**Recommendation: record the design now (this spec and ADR 0121); build `uri-parameter` on the first demonstrated tenant need; defer `data-lookup` until a domain shows codes that live only in the data.**

- **Open question 46 is the gate, and this design answers it.** Once ADR 0121 is accepted, the question is answered; implementation remains opt-in per endpoint, so building later is a configuration decision per tenant, not a redesign.
- **The need is real but unproven per domain.** No tenant is known today to hold URIs that fit no path template, nor codes outside URIs. The path-template resolver covers every configured endpoint now.
- **The two resolvers differ in cost and risk.** `uri-parameter` needs no data query for resolution and is fully determined by configuration — small and safe to build on demand. `data-lookup` adds a query on every uncached request, a lookup cache with its own key (data version, access level, endpoint) and the multiple-results question — build it only when a domain demonstrates the need.
- **Trigger to build:** a tenant configuration request that names URIs fitting no pattern (phase 1: `uri-parameter`) or codes/URLs present only as data (phase 2: `data-lookup`), recorded with the feature that implements it.

## Goals

- **One resolver per document or collection endpoint** (ADR 0121, decision 1): `path-template` (default, today's behaviour), `uri-parameter`, `data-lookup`. Everything after resolution — the `namespace`/`pad`/`localid` split, the `Resource`, the use case, negotiation, cache key and entity tag — is unchanged.
- **`uri-parameter` with a strict allowlist** (decisions 2–5): a fixed-path endpoint reads the resource URI from one `uri` query parameter; only absolute `https` URIs matching a configured prefix list are accepted, checked before any data access; the value is decoded exactly once and used as sent.
- **Query and fragment behaviour defined** (decision 5): the accepted URI's own query and fragment are part of the resource URI; a fragment inside `?uri=` is visible to the server and makes a single hash-URI term describable; other request parameters keep their meaning; `uri` combined with list parameters is refused with `400` in phase 1.
- **No server-side fetching** (NFR-SEC-06, decision 6): a presented URI or code is only ever bound as a term in configured queries on configured data sources.
- **No existence disclosure** (NFR-SEC-07, decisions 7 and 10): allowlist refusal is a `400` about request shape from public configuration; absent and not-visible resources give the same `404`; lookups run at the caller's access level.
- **Deterministic errors and caching** (decisions 9–11): stable problem types per refusal kind (FR-CN-10, ADR 0016); cache key and entity tags unchanged in structure; negative results cached per data version; lookup outcomes cached per data version, access level and endpoint.
- **Multiple lookup results answered honestly** (decision 10): `300 Multiple Choices` with the candidates, never a silently picked first result.
- **Byte-compatibility**: a tenant that configures no resolver sees identical routes, responses, cache keys and entity tags, with one approved exception — the narrowed PATH_TEMPLATE raw-fill fix (product-owner approval 2026-12-25, narrowed the same day; amendments of ADR 0031 and ADR 0115), which applies **only to clear whole-segment, single-capture placeholders** such as `{concept}`, `{id}` and `{id:[0-9]+}`: for those, the raw segment spelling — an encoded unreserved (`%41`), UTF-8 octets (`%C3%A9`), hex case (`%3f` versus `%3F`) — can change resource URI strings, the `namespace`/`pad`/`localid` split, cache keys, ETags and spelling-sensitive comparisons. Complex template forms (`{a}-{b}`, `{*path}` and all other complex shapes) remain byte-identical to the legacy decoded behaviour as an explicit documented residual, and the entire `uri-parameter` resolver remains unchanged.

## Non-Goals

*(Framing note: the phase-0 commit-scoped non-goals in this section — the first and the last bullet — are historical state at writing time, superseded by the landed increments 1–3 (see the status line above and the implementation note below); the standing non-goals between them are unchanged.)*

- *(Historical — phase-0 design commit, state at writing time; superseded by the landed increments 1–3 recorded in the implementation note below.)* **No implementation in this feature.** This commit added only this spec and ADR 0121; the File Ownership section described the *later* implementation feature.
- **No change to the path-template resolver's behaviour** beyond the narrowed raw-fill fix recorded under Byte-compatibility above (product-owner approval 2026-12-25, narrowed the same day; ADR 0031/ADR 0115 amendments) — whole-segment, single-capture placeholders only, complex forms keeping the legacy decoded behaviour byte-identical as an explicit documented residual; its deliberate inability to see fragments (FR-URI-12) and its move/tombstone handling (FR-URI-08 to 11) stay unchanged.
- **No server-side fetching of caller-supplied URLs**, now or later (NFR-SEC-06); discovering a document by dereferencing a presented URI is ruled out.
- **No automatic discovery of lookup predicates or codes**: the lookup query is explicit, validated configuration.
- **No sitemap or robots changes**: `?uri=` URLs are not entry points and are not listed (FR-HTML-16).
- *(Historical — phase-0 design commit, state at writing time.)* **No changes in this commit** to `mkdocs.yml`, `docs/adr/README.md`, existing ADRs and specs, `docs/analysis/03-requirements/traceability.md`, `docs/analysis/06-open-questions.md`, POMs, `application.yml` or templates (repository convention: navigation and analysis updates land with the implementing feature).

## Users and Context

- **Data owners** whose datasets mix URI shapes (FR-URI-13) or whose public identifiers are codes stored as data rather than URI parts; they configure the resolver, the allowlist or the lookup query per endpoint.
- **Consumers** dereferencing URIs that fit no pattern, hash-URI terms, or public URLs built from codes; they get the same description pipeline, formats, profiles and error contract as today.
- **Maintainers** of existing tenants: nothing changes unless a resolver is configured; the start-up validation refuses misconfiguration with all violations named.

## User Stories

### Story 1: A URI that fits no path pattern is described through `?uri=`

**As a** consumer of a dataset with mixed URI shapes
**I want** to retrieve a description by presenting the full resource URI in a `uri` query parameter on a fixed-path endpoint
**So that** resources whose URIs fit no path template are still describable (FR-URI-13)

**Acceptance criteria:**

- [x] **AC-1.1** Given a tenant with a document endpoint `path: /describe`, `resolver: uri-parameter` and `accept: ["https://data.example.org/"]`, when a client requests `/describe?uri=https%3A%2F%2Fdata.example.org%2Fweird%2Fshape%3Fx%3D1`, then the response is the description of the resource `https://data.example.org/weird/shape?x=1`, negotiated like any document (`_format`, `_profile`, `Accept`)
- [x] **AC-1.2** The resolved URI feeds the existing `namespace`/`pad`/`localid` split and the `Resource`; the description, `foaf:primaryTopic`/`foaf:page` links and cache key behave exactly as for a path-template endpoint (ADR 0031, decisions 11–12)
- [x] **AC-1.3** Two different `?uri=` wire encodings that the servlet decodes once to the exact same string produce the same cache entry and the same entity tag; once-decoded strings that differ — even when the allowlist comparison normalises them equal — remain separate cache entries and entity tags *(amended 2026-12-25 with product-owner approval, "Alleen situatie 1": only situation 1 shares; ticked on the combined parent verification of 2026-12-26 — focused reactor 328 tests with `UriParameterResolverIntegrationTest` 20/20, full offline reactor 2,063 tests, 0 failures, 0 errors — with the situation-1 and situation-2 evidence in increment 4 of the implementation note)*
- [x] **AC-1.4** A URI on a host other than the tenant's base is described when an `accept` prefix names that host; every URL SPieGeL sends still comes from the tenant's `base` (ADR 0031, decision 7)

### Story 2: A URI outside the allowlist gets a deterministic `400`, before any data access

**As a** maintainer guarding the endpoint's surface
**I want** every presented URI validated against the configured allowlist before any query runs
**So that** the endpoint never becomes an open description proxy and every refusal is deterministic

**Acceptance criteria:**

- [x] **AC-2.1** A relative URI, a non-`https` scheme (while the tenant base is `https`), userinfo, a value over 2048 characters, or a URI matching no `accept` prefix each get `400` with a stable problem type per violation kind (FR-CN-10, ADR 0016), and no data source is contacted
- [x] **AC-2.2** Percent-encoding bypasses fail: `%2F` does not satisfy a prefix containing `/`, `%25` does not decode twice, and scheme/host case variants are normalised only for the comparison
- [x] **AC-2.3** A raw `+` in the parameter value (decodes to a space, invalid in a URI) gets `400`; a correctly encoded `%2B` is accepted as a literal plus
- [x] **AC-2.4** Several `uri` parameters on one request, an empty `uri` value, or `uri` combined with `_property`/`_inverse`/`_page`/`_search` each get `400`
- [x] **AC-2.5** On endpoints with another resolver, a `uri` parameter is ignored, as unknown parameters are today

### Story 3: A hash-URI term is individually describable through a fragment in `?uri=`

**As a** consumer of a vocabulary published as hash URIs
**I want** to present `https://data.example.org/ns/cbb#Exploitatie` inside the `uri` parameter
**So that** a single term gets its own description and its own `404`, which a path cannot offer (FR-URI-12)

**Acceptance criteria:**

- [x] **AC-3.1** Given an `accept` prefix covering `https://data.example.org/ns/`, a request with `uri=https%3A%2F%2Fdata.example.org%2Fns%2Fcbb%23Exploitatie` describes the resource `https://data.example.org/ns/cbb#Exploitatie`, with the fragment preserved in `localid` (ADR 0031, decision 11)
- [x] **AC-3.2** A fragment that does not exist in the data gives the same `404` as any absent resource; the server sees this fragment, unlike a request fragment
- [x] **AC-3.3** The accepted URI's own query and fragment never collide with the request's own parameters: `_format`, `_profile` and `lang` on the request keep their existing meaning and are not part of the resource URI

### Story 4: A code lookup with exactly one result describes that resource

**As a** consumer of a domain whose public codes live only in the data
**I want** `/doc/obj/{code}` to resolve the code to its resource URI through the endpoint's configured lookup query
**So that** URLs built from codes lead to descriptions without the code being part of any URI

**Acceptance criteria:**

- [ ] **AC-4.1** Given a document endpoint `path: /doc/obj/{code}`, `resolver: data-lookup` and a configured single-variable `SELECT` lookup query, when exactly one resource matches the bound code, then that resource is described as for any resolver
- [ ] **AC-4.2** The code is bound as a typed literal term, never pasted into query text (NFR-SEC-04); the query runs only on the endpoint's configured data source (NFR-SEC-06)
- [ ] **AC-4.3** The lookup outcome (positive and negative) is cached per data version, access level and endpoint; a repeated request within one data version runs no lookup query
- [ ] **AC-4.4** The description itself is cached under the resolved URI with the usual key (endpoint, split, profile, access level)

### Story 5: A code lookup with several results answers `300` with the candidates

**As a** data owner
**I want** an ambiguous code to be reported with all its candidate resources
**So that** data-quality problems surface instead of being hidden or resolved non-deterministically

**Acceptance criteria:**

- [ ] **AC-5.1** When the lookup query returns several resources, the response is `300 Multiple Choices` listing the candidate resource URIs (and their document URLs where the endpoint's template maps them), as HTML and as `application/problem+json`
- [ ] **AC-5.2** SPieGeL never picks a first or "best" result; the answer is deterministic for a given data version and cached per data version, access level and endpoint
- [ ] **AC-5.3** Zero results give the same `404` problem as a resource that does not exist

### Story 6: An invisible resource is indistinguishable from a non-existent one

**As a** security officer
**I want** both resolvers to preserve NFR-SEC-07 at every access level
**So that** probing never reveals which resources exist but are not visible to the caller

**Acceptance criteria:**

- [x] **AC-6.1** An accepted `?uri=` URI that is absent, and one that exists only above the caller's access level, give identical `404` problem responses except for the FR-4 per-request `instance` UUID, which remains random and unique per request and is never made deterministic (criterion text amended with product-owner approval, 2026-12-25; spec 001 FR-4)
- [ ] **AC-6.2** A lookup code that matches only resources above the caller's level gives zero results at that level and therefore the same `404` as an unknown code; the lookup cache key includes the access level (NFR-SEC-03), so no mapping derived at a higher level is ever served to a lower one
- [x] **AC-6.3** Allowlist refusals (`400`) depend only on the request shape and the public configuration, never on data content

### Story 7: A tenant without resolvers is byte-identical

**As a** maintainer of existing tenants
**I want** nothing to change when no `resolver` is configured
**So that** all current behaviour and tests are untouched

**Acceptance criteria:**

- [x] **AC-7.1** Given a tenant with only `path-template` endpoints (or none configured), every route, response, cache key and entity tag is exactly as before feature 093, except for the narrowed PATH_TEMPLATE raw-fill fix (product-owner approval 2026-12-25, narrowed the same day; ADR 0031/ADR 0115 amendments), which applies only to clear whole-segment, single-capture placeholders such as `{concept}`, `{id}` and `{id:[0-9]+}` and may change resource URI strings, the `namespace`/`pad`/`localid` split, cache keys, ETags and spelling-sensitive comparisons for raw segment spellings (encoded unreserved `%41`, UTF-8 octets `%C3%A9`, hex case `%3f` versus `%3F`); complex template forms remain byte-identical to the legacy decoded behaviour as an explicit documented residual (the excepted fix's own final parent evidence of 2026-12-25 is recorded in ADR 0031's amendment and is not covered by this tick)
- [x] **AC-7.2** All existing routing, document, collection and cache assertions stay green unchanged
- [x] **AC-7.3** The start-up overlap check (FR-EP-03) refuses a fixed resolver path that collides with an existing template of equal precedence, naming both endpoints

### Story 8: Misconfiguration is refused at start-up

**As a** maintainer
**I want** invalid resolver configuration refused at start-up with all violations named
**So that** a broken resolver never reaches production

**Acceptance criteria:**

- [x] **AC-8.1** An unknown `resolver` name, a `uri-parameter` endpoint with an empty or absent `accept` list, a malformed prefix, or a variable-holding path on a `uri-parameter` endpoint are configuration violations, all named, one stops start-up (AC-5.4 pattern of spec 092)
- [ ] **AC-8.2** A `data-lookup` endpoint without a lookup query, or with a query that is not a `SELECT` with a single `?resource` result variable, is refused the same way
- [x] **AC-8.3** A resolver configured on an endpoint kind other than `document` or `collection` is refused

## Technical Design

- **Configuration** (`spiegel-bootstrap …/config/EndpointProperties.java`, `ApplicationConfig.java`, `ConfigurationValidator.java`; web adapter `…/adapter/in/rest/configuration/EndpointConfiguration.java`): append an optional `resolver` component (enum `PATH_TEMPLATE`, `URI_PARAMETER`, `DATA_LOOKUP`; absent maps to `PATH_TEMPLATE`), an `accept` list of URI-prefix strings for `URI_PARAMETER`, and a `lookup-query` string for `DATA_LOOKUP`, each appended LAST per the record convention. The validator enforces AC-8.1 to 8.3 and the overlap check of AC-7.3.
- **Resolver abstraction** (new, `…/adapter/in/rest/endpoint/ResourceUriResolver.java` next to `ResourceUriTemplates.java`): one interface `String resolve(TenantConfiguration, EndpointConfiguration, Map<String,String> pathVariables, HttpServletRequest)` with three implementations — `PathTemplateResolver` (delegates to today's `ResourceUriTemplates.fillResourceUri`, behaviour unchanged), `UriParameterResolver` (decisions 2–5 of ADR 0121: single `uri` parameter, one decode, allowlist comparison on the encoded form after scheme/host normalisation, length bound, `400` problem types per violation) and `DataLookupResolver` (binds the code variable into the configured lookup query through the endpoint's data-source binding at the caller's access level; zero/one/many results per decision 10). `ResourceUriTemplates` itself stays unchanged for the move/successor mappings (FR-URI-08, ADR 0113).
- **Handlers**: `DocumentEndpointHandler` and `CollectionEndpointHandler` obtain the resource URI through the endpoint's resolver instead of calling `fillResourceUri` directly; everything downstream (split, `SpResource`, use case, negotiation, `EntityTags`, `DescriptionCache`) is untouched. The list-parameter combination refusal (AC-2.4) sits at the start of the `uri-parameter` branch.
- **Lookup cache** (new, application port + adapter, next to `DescriptionCache`): key = endpoint + code + access level + data version; value = resolved URI, a not-found marker, or the candidate list for the `300` case; negative entries included (AC-4.3, AC-5.2, AC-6.2).
- **Errors**: new stable problem types in the existing `…/model/exception/` package and advice (FR-CN-10, ADR 0016) for each `400` violation kind and for the `300` answer; the `404` problem is the existing one, reused unchanged (AC-6.1, AC-6.2).
- **Routing**: `EndpointRouteRegistrar` registers resolver endpoints like any other endpoint behind `TenantRequestCondition`; no new route mechanism. `TenantResolver` is unchanged.
- **Logging** (NFR-PRIV-02): the raw query string is never logged wholesale; the `uri` value is treated like path variables under the existing request-logging rule.
- **Unchanged by design:** `ResourceUriTemplates`' move/successor arithmetic, the cache-key and entity-tag code, `ContentNegotiator`, `ProfileNegotiator`, `LanguageNegotiator`, `ListRequest`, all templates, all POMs. **No new Maven dependencies.**

## File Ownership

Files **owned** by the later implementation feature (changed during its implementation):

| File | Change |
|---|---|
| `spiegel-bootstrap/src/main/java/be/vlaanderen/omgeving/spiegel/config/EndpointProperties.java` | append `resolver`, `accept` components + javadoc (ADR 0121, decision 1; per-endpoint, not tenant-wide — corrected in the implementation note; `lookupQuery` deferred to phase 2) |
| `spiegel-bootstrap/src/main/java/be/vlaanderen/omgeving/spiegel/ApplicationConfig.java` | map the new components into `EndpointConfiguration` |
| `spiegel-bootstrap/src/main/java/be/vlaanderen/omgeving/spiegel/config/ConfigurationValidator.java` | resolver validation and overlap rules (AC-8.1–8.3, AC-7.3) |
| `spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest/src/main/java/be/vlaanderen/omgeving/spiegel/adapter/in/rest/configuration/EndpointConfiguration.java` | append the resolver components + resolver accessor |
| `…/adapter/in/rest/endpoint/ResourceUriResolver.java` (new) | the resolver interface and the three implementations (or one file per implementation) |
| `…/adapter/in/rest/endpoint/DocumentEndpointHandler.java` | resolve through the endpoint's resolver; `uri`/list combination refusal |
| `…/adapter/in/rest/endpoint/CollectionEndpointHandler.java` | idem |
| `…/adapter/in/rest/endpoint/EndpointRouteRegistrar.java` | only if registration needs resolver-specific wiring; otherwise unchanged |
| lookup cache port + adapter (new, application/outbound modules) | code→outcome cache per data version, access level, endpoint (AC-4.3) |
| `…/adapter/in/rest/model/exception/` (new problem types + advice wiring) | the `400` violation kinds and the `300` answer (FR-CN-10, ADR 0016) |
| `spiegel-bootstrap/src/test/java/…/ConfigurationValidatorTest.java` | AC-8.1–8.3 cases |
| `…/src/test/java/…/adapter/in/rest/endpoint/UriParameterResolverIntegrationTest.java` (new) | stories 1–3 and 6 with MockMvc |
| `…/src/test/java/…/adapter/in/rest/endpoint/DataLookupResolverIntegrationTest.java` (new) | stories 4–6 with MockMvc |
| `…/src/test/java/…/adapter/in/rest/endpoint/ResourceUriResolverUnitTest.java` (new) | allowlist matching incl. encoding bypasses (AC-2.2, AC-2.3), decode-once rules |

Files **explicitly not touched** by the implementation feature: `mkdocs.yml`, `docs/adr/README.md` (navigation entries are a separate docs commit per repository convention), all existing ADRs and specs except the status fields of ADR 0121 and this spec when the feature lands, `docs/analysis/03-requirements/traceability.md` and `docs/analysis/06-open-questions.md` (updated only when the feature lands and question 46 is answered), all pom files, `application.yml`, `TenantResolver.java`, `ResourceUriTemplates.java`'s move/successor arithmetic, the cache-key/entity-tag code, all templates.

## Test Strategy

- **`UriParameterResolverIntegrationTest`** (new, web adapter, MockMvc): story 1 (description through `?uri=`, foreign host within the allowlist, `_format`/`_profile` negotiation, AC-1.1–1.4), story 2 (every `400` kind, encoding bypasses, raw `+`, multiple/empty `uri`, list-parameter combination, ignored `uri` on path-template endpoints, AC-2.1–2.5), story 3 (fragment term described; absent fragment `404`; request parameters not absorbed, AC-3.1–3.3), story 6 (absent vs not-visible identical `404` apart from the FR-4 per-request `instance` UUID, AC-6.1, AC-6.3), story 7 (byte-compatibility, AC-7.1–7.2).
- **`DataLookupResolverIntegrationTest`** (new): story 4 (single result, bound-term verification, lookup caching within a data version, AC-4.1–4.4), story 5 (`300` with candidates, determinism, zero-results `404`, AC-5.1–5.3), story 6 (level-scoped lookup and lookup-cache key, AC-6.2).
- **`ResourceUriResolverUnitTest`** (new): the allowlist comparison table — scheme/host case normalisation, default-port removal, `%2F` vs `/`, `%25` double-encoding, dot segments treated as data, length bound; the decode-once rule including `+` handling.
- **`ConfigurationValidatorTest`**: every AC-8 violation named; valid resolver configurations pass; the overlap refusal of AC-7.3.
- **Existing suites stay green unchanged**: every routing, document, collection, cache and entity-tag assertion (AC-7.2) — the byte-compatibility evidence.
- **Red-first**: wire the story integration tests before the resolvers exist and demonstrate the current `404`-fallback behaviour.

## Risks

- **Personal data in `?uri=` values** (NFR-PRIV-02): a resource URI can embed personal data; the raw query string must never be logged wholesale. Mitigation: the logging rule in Technical Design, verified in review.
- **Long URLs**: `?uri=` URLs can exceed proxy or client query-string limits. Mitigation: the 2048-character bound gives a deterministic `400`; deployments keep their proxy limits aligned.
- **Lookup-cost abuse**: many distinct codes each run a lookup query on a cache miss. Mitigation: negative caching per data version (AC-4.3), the existing rate limiting (NFR-OPS-08) and query time-outs (NFR-OPS-02).
- **Cache growth**: an allowlist that accepts many distinct URIs grows the description cache. Mitigation: the allowlist is deliberately narrow per endpoint; existing cache ceilings apply.
- **`300 Multiple Choices` is less known to clients** than `404`/`303`. Accepted deliberately: honesty about ambiguity outweighs familiarity; the problem+json body carries the candidates for machines.
- **Fragment capability confusion**: `?uri=` can see fragments where paths cannot (FR-URI-12). Mitigation: documented per resolver; the product choice on allowing fragments is explicit (Open Choices 4).

## Implementation Order

1. **Phase 0 (this feature, historical):** ADR 0121 was Proposed and this spec was Draft only; no code was added — superseded by the landed increments 1–3 recorded in the implementation note below.
2. **Phase 1 — `uri-parameter`:** configuration and validation (AC-8), the resolver abstraction with `PathTemplateResolver` and `UriParameterResolver`, handler wiring, problem types, tests of stories 1–3, 6 and 7. Built on the first demonstrated tenant need.
3. **Phase 2 — `data-lookup`:** the lookup resolver, the lookup cache, the `300` answer, tests of stories 4–6. Built when a domain demonstrates codes that live only in the data.
4. **Landing:** when a phase ships, update the status fields of ADR 0121 and this spec, the traceability entry for FR-URI-13 and open question 46, and the docs navigation — each as its own commit per repository convention.

## Open Choices

*(Historical — the original phase-0 open choices below are state at writing time, kept for the record; which recommendations the landed phase 1 adopted is recorded in the status line above, ADR 0121 and the implementation note below, and choices concerning the unbuilt phase 2 (`data-lookup`) remain open.)* Product decisions to settle **before** implementation (ADR 0121, Consequences); each lists the recommendation:

1. **Parameter name:** `uri` as open question 46 and ADR 0031 name it (**recommended**) versus `_uri`, matching the underscore convention of `_format`, `_profile` and the list parameters.
2. **The fixed path of a `uri-parameter` endpoint:** freely configurable per endpoint, example `/describe` (**recommended**) versus one SPieGeL-fixed path for every tenant.
3. **Allowlist grain:** a list of absolute URI prefixes (**recommended**) versus host names only, or both side by side.
4. **Fragments in accepted URIs:** allowed, so a single hash-URI term is describable (**recommended**) versus refused with `400`, keeping FR-URI-12's limitation for every resolver.
5. **Schemes:** `https` only, `http` only when the tenant's `base` is `http` (**recommended**) versus both always accepted.
6. **Length bound:** a fixed 2048 characters (**recommended**) versus a tenant-configurable limit.
7. **Several lookup results:** `300 Multiple Choices` with the candidates (**recommended**) versus `404` (hides the ambiguity) — first-result-wins is already rejected in ADR 0121.
8. **`uri` combined with list parameters:** refused with `400` in phase 1 (**recommended**) versus supported immediately.
9. **Build gate:** implement `uri-parameter` on the first tenant demand and defer `data-lookup` (**recommended**) versus build both resolvers now regardless of demonstrated need.

## Implementation Note (phase 1, increments 1–4)

Phase 1 (`uri-parameter`) is implemented in three landed increments plus the test-only increment 4 below; phase 2 (`data-lookup`) is not built. The ticked acceptance criteria above are the ones with direct evidence; the unticked ones are listed with their reason at the end of this note. ADR 0121's implementation note records the same deliberate readings and links back to this note's increment-3 evidence. The separately approved narrowed PATH_TEMPLATE raw-fill fix was verified in the uncommitted working tree on top of HEAD `a71a702` with the final parent evidence of 2026-12-25 recorded in ADR 0031's amendment (focused reactor 352 tests; full reactor 1,942 tests, 0 failures/0 errors); it is a separate fix and is not counted among these landed increments.

**Increment 1 — configuration and validation** (commit `750da4a`):

- `resolver` and `accept` appended LAST to `EndpointProperties` (`spiegel-bootstrap …/config/EndpointProperties.java`) and `EndpointConfiguration` (web adapter), per endpoint per ADR 0121 decision 1. **Correction:** the File Ownership table and the Technical Design bullet originally named `TenantProperties.java`; the components are per-endpoint and live on `EndpointProperties`/`EndpointConfiguration` — corrected in both places.
- `EndpointConfiguration.Resolver` enum (`PATH_TEMPLATE` default, `URI_PARAMETER`, `DATA_LOOKUP`); kebab-case configuration names (`uri-parameter`) normalised to the enum; `ApplicationConfig` maps both components; 46 call sites updated for the appended record components.
- `ConfigurationValidator.validateResolver` refuses, with all violations named: unknown resolver names, a resolver on a kind other than `document`/`collection`, `accept` without `resolver: uri-parameter`, a variable-holding path on a `uri-parameter` endpoint, an empty `accept` list, and prefixes that are not absolute http(s) URIs with a host. The resource-template rule is amended so a `uri-parameter` endpoint configures no resource template. Eight new tests in `ConfigurationValidatorTest` (126 total). (Cosmetic: the validator's violation messages cite AC numbers that do not all match this spec's numbering; the substance matches AC-8.1 and AC-8.3.)
- **Deliberate reading:** `data-lookup` is refused outright ("not implemented yet (ADR 0121, phase 2)") until phase 2 builds it; the lookup-query validation of AC-8.2 lands with phase 2, so AC-8.2 stays unticked.

**Increment 2 — resolver, handler wiring, tests** (this commit):

- New `…/adapter/in/rest/endpoint/ResourceUriResolver.java`: one package-private final class with a switch. `PATH_TEMPLATE` delegates to `ResourceUriTemplates.fillResourceUri`, byte-identical to before; `URI_PARAMETER` implements ADR 0121 decisions 2–5 (single `uri` parameter, decoded once by the servlet and used verbatim; list-parameter combination refused; length bound 2048; absolute URI with host; `https` — `http` only when the tenant base is `http`; no userinfo; allowlist comparison on the encoded form after lowercasing scheme/host and removing a default port, so `%2F` never equals `/`).
- New `…/adapter/in/rest/model/exception/InvalidResourceUriException.java` (extends `InvalidRequestException`; the existing `400` `invalid-request` problem mapping applies unchanged).
- `DocumentEndpointHandler.doDescribe` and `CollectionEndpointHandler.doServe` obtain the resource URI through `ResourceUriResolver.resolve`; everything downstream (split, `SpResource`, use case, negotiation, cache key, entity tag) is untouched.
- **Tests:** `ResourceUriResolverUnitTest` — 20 tests (allowlist table: `%2F` bypass refused, scheme/host case and default port normalised for the comparison only, non-default port must match the prefix, `http` rules against the tenant base, userinfo, relative URI, overlong, blank, missing, repeated, raw `+` decoding to a space refused, `%2B` decoding to a literal plus accepted as sent, list-parameter combination, dot segments inert, bare authority refused). `UriParameterResolverIntegrationTest` — 12 MockMvc tests (path-template endpoint unchanged; foreign URI within the allowlist described with the exact captured `SpResource`; outside the allowlist `400`; encoded slash `400`; case/default-port variant `200`; bare authority `400`; repeated `400`; missing `400`; list combination `400`; `uri` ignored on a path-template endpoint; fragment term described with the fragment preserved in `localid`; absent fragment term `404`). Every `400` test also asserts the use case never saw a resource (refusal before any data access, AC-2.1/AC-6.3). The shared `StubDescriptionCache` and the capture are reset between tests.
- **Full reactor green:** 1.575 tests, 0 failures, 0 errors (REST module 770, bootstrap 347); `fmt:format` clean.

**Increment 3 — phase-1 acceptance evidence** (this commit; amended after independent review):

- `UriParameterResolverIntegrationTest` (12 → 15 tests) gains resolver-specific evidence for the three remaining phase-1 criteria — full evidence for AC-3.3 and AC-7.3, partial web-layer evidence for AC-6.1, since ticked under the amended criterion text (see below); no production code changed — the new tests exposed no phase-1 bug. **AC-3.3**: `requestParametersKeepTheirMeaningAndAreNotPartOfTheResourceUri` presents a URI whose own query carries inner `_format`, `_profile` and `lang` names plus a fragment, next to the request's own `_format`/`_profile`/`lang`, and asserts the request's parameters keep their meaning (the response format and `Content-Profile` follow the request, not the URI's inner names) while the captured resource URI stays exactly the presented value; `langKeepsItsMeaningOnAUriParameterRequest` presents a URI with inner `lang`/`_profile` names and asserts the HTML answer's `Content-Language` follows the outer `lang=en` while the captured resource URI stays exactly the presented value. **AC-6.1 (partial web-layer evidence only, criterion now ticked):** `anAbsentAndANotVisibleUriAnswerTheSame404ApartFromTheRequestInstance` models both data states for one presented URI — absent at every level, and present only above the caller's public level (an internal caller is served, the fixture control) — and asserts the two anonymous `404` problem responses carry distinct, present FR-4 `instance` UUIDs and are otherwise identical (same status, type, title, detail), both UUIDs asserted present and distinct before the comparison masks them. The stub models the data states; it is not a store and runs no level-scoped query, so this remains partial web-layer evidence, not a real store test. The product owner approved on 2026-12-25 that the absent and the not-visible `404` problem responses must be identical except for the FR-4 per-request `instance` UUID; the criterion text is amended to say that explicitly and is ticked on this test's evidence. Random request IDs remain mandatory and are never made deterministic (spec 001 FR-4). **AC-7.3**: two `ConfigurationValidatorTest` cases (142 → 144 tests) — a `uri-parameter` fixed path identical to another endpoint's fixed path is refused, naming both endpoints, and a fixed resolver path more specific than an existing variable template stays accepted (the refusal reaches equal precedence only).
- **Full reactor green:** 1.678 tests, 0 failures, 0 errors (REST module 833, bootstrap 378; 16 skipped in test classes this increment did not touch; counts include the tests other features added since increment 2); `fmt:check` clean.

**Increment 4 — AC-1.3 cache-identity evidence** (test-only, no production code; situation 1 landed as `928d0de`, situation 2 verified with it in the combined parent verification recorded below):

- The product owner chose on 2026-12-25 between the two readings of AC-1.3 ("Alleen situatie 1"): only different `?uri=` wire encodings that the servlet decodes once to the EXACT SAME once-decoded string share one cache entry and entity tag (situation 1); once-decoded strings that differ remain separate even when the allowlist comparison normalises them equal (situation 2). The AC-1.3 criterion text above is amended accordingly and is ticked on the combined parent verification recorded in this increment.
- **Situation 1 (committed `928d0de`):** `UriParameterResolverIntegrationTest` (15 → 18 tests) gains three wire-level tests — `wireEncodingsThatDifferOnlyInHexCaseShareTheCacheEntryAndETag`, `aRawAndAFullyEncodedWireOfTheSameUriShareTheCacheEntryAndETag`, `wiresDecodingToTheSameStillEncodedUriShareTheCacheEntryAndETag`. A `wireQuery` post-processor puts the raw query string on the request verbatim and emulates the container's one-time decode into the parameter map (MockMvc's builder does not decode), so each pair of distinct wires that decode once to the same string asserts the verbatim-wire and identical-decoded-parameter controls, the same captured resource URI, ONE cache entry with ONE use-case call, equal non-null `W/"…"` ETags with the public `Cache-Control`, and a cross-wire `If-None-Match` answered `304` with the same tag and an empty body. Worker evidence at landing (DIRECT javac/JUnit interim runner only, not Maven — historical, superseded by the combined parent verification below): 3/3 green, then 153/153 across the seven directly affected URI classes.
- **Situation 2 (this increment):** two pair tests on the reviewed example `HTTPS://DATA.EXAMPLE.ORG:443/id/42` versus `https://data.example.org/id/42` — `normalizedEquivalentButDifferentDecodedStringsKeepSeparateCacheEntriesAndETags` (both strings pass the allowlist comparison with `200`, yet each is captured verbatim and resolved on its own: TWO use-case calls, TWO cache entries, distinct non-null `W/"…"` ETags for the same variant) and `aConditionalRequestWithTheOtherNormalizedEquivalentStringsTagIsNotAnswered304` (each string's conditional request carrying the other string's tag is answered `200` with its own tag and a full body from its own cache entry — never an incorrect `304`; no third use-case call or cache entry). No other normalisation form is pinned. Worker evidence at the time (DIRECT javac/JUnit interim runner only, not Maven — historical): the two new tests 2/2 green first, then the full class 20/20 and 155/155 across the seven directly affected URI classes, all exit 0. **Combined parent verification of 2026-12-26 (evidence of record for both situations):** focused reactor 328 tests with `UriParameterResolverIntegrationTest` 20/20 inside it; full offline reactor BUILD SUCCESS — 2,063 tests, 0 failures, 0 errors, 16 skipped across 211 current reports (0 stale); `fmt:check` and `git diff --check` green; the independent uri-fill reviewer reported NO BLOCKERS/HIGH/MEDIUM.
- This increment concerns only the `uri-parameter` resolver; the separately approved PATH_TEMPLATE raw-spelling policy (approved contract amendment (2) below) is completely separate and unchanged.

**Deliberate readings** (deviations from the design text; also recorded in ADR 0121's implementation note):

1. One final class with a switch instead of the interface with three implementations of the Technical Design — two branches exist today; the interface is deferred until phase 2 adds the third.
2. The `400` kinds share the existing `invalid-request` problem type with a stable detail message per kind (`InvalidResourceUriException.Kind`), instead of a stable problem type per violation kind (AC-2.1's literal text) — every `400` of the API stays on one problem type (ADR 0016); the kind remains machine-readable in the detail.
3. `lookupQuery` is not appended in phase 1; `data-lookup` is refused at validation until phase 2.
4. Cache entries are keyed by the raw URI as sent (decision 4, verbatim); the allowlist normalisation is comparison-only, so raw strings that compare equal split differently and get different cache entries. *(Amended 2026-12-25 with product-owner approval, "Alleen situatie 1": this separation is the approved behaviour, not an open deviation — AC-1.3 now means exact once-decoded-string identity only and is ticked on the combined parent verification; see increment 4.)*
5. New refusal kind `NO_PATH`: a `uri` without a path after the host is refused with `400` because the ADR 0031 decision-11 split cannot represent a bare authority; a client-controlled value must not surface as a `500` in the shared split.

**Known residuals (historical — superseded)** (status at phase-1 landing, kept for the record: pre-existing limitations of the shared ADR 0031 decision-11 split, then directly client-reachable through `?uri=`; they were referred to the tech-uri residual increment of ADR 0115, not fixed here because the split is shared by every endpoint): `localid` was taken from the raw string after the last `/`, so an accepted URI whose own query contains a `/` split incorrectly; `namespace` dropped a non-default port. **Current residual list:** both were closed in the committed tech-uri residual follow-ups `fa61b8a` and `e3ca8bd` (the split is now lossless by construction — port preserved, `localid` from the parsed URI — and query parse failures are attributed at the repository), so no residual from this list remains open; the only related residual still open is the PATH_TEMPLATE template fill itself, governed by the narrowed raw-fill amendment below and by ADR 0031/ADR 0115 (complex template shapes keep the legacy decoded behaviour as an explicit documented residual), with its final parent evidence of 2026-12-25 recorded in ADR 0031's amendment and the documented residuals listed there remaining open.

**Unticked acceptance criteria and why:** AC-4.1–4.4, AC-5.1–5.3, AC-6.2 (phase 2, `data-lookup`); AC-8.2 (deliberate reading 3 — `data-lookup` refused outright until phase 2). AC-1.3 is ticked since the combined parent verification of 2026-12-26 on the amended criterion text (exact once-decoded-string identity, "Alleen situatie 1") — focused reactor 328 tests with `UriParameterResolverIntegrationTest` 20/20 and full offline reactor 2,063 tests, 0 failures, 0 errors, 16 skipped across 211 current reports (0 stale), with the situation-1 and situation-2 evidence of increment 4 and the independent uri-fill reviewer's NO BLOCKERS/HIGH/MEDIUM. AC-3.3 and AC-7.3 are ticked since increment 3 added their resolver-specific evidence. AC-6.1 is ticked since the product owner approved the amended criterion text on 2026-12-25 — absent and not-visible `404` problem responses identical except for the FR-4 per-request `instance` UUID — on the increment-3 evidence of `anAbsentAndANotVisibleUriAnswerTheSame404ApartFromTheRequestInstance` (both FR-4 `instance` UUIDs asserted present and distinct before the comparison masks them; identical status, type, title and detail); that evidence remains partial web-layer evidence, not a real store test, and random request IDs remain mandatory and are never made deterministic.

**Approved contract amendments (product owner, 2026-12-25):** (1) AC-6.1 above — absent versus not-visible `404` problem responses must be identical except for the FR-4 per-request `instance` UUID; random request IDs remain mandatory and are never made deterministic, and both UUIDs must be asserted present and distinct in the test before the comparison masks them. (2) The narrowed PATH_TEMPLATE raw-fill fix — approved 2026-12-25 and narrowed the same day to **clear whole-segment, single-capture placeholders only** (`{concept}`, `{id}`, `{id:[0-9]+}`): the successful decoded route match is authoritative, raw request-path segments are aligned with the decoded route segments by position and decoded content, the original raw segments are captured verbatim for those variables, and matrix suffixes are handled identically to the decoded route capture. Complex forms (`{a}-{b}`, `{*path}` and all other complex shapes) remain byte-identical to the legacy decoded behaviour as an explicit documented residual. No new 400/refusal class and no silent decoded fallback for an approved simple shape when raw alignment fails; alignment that cannot be proven without a new refusal is a blocker to report, not ship. For the approved simple shapes, raw spelling (encoded unreserved `%41`, UTF-8 octets `%C3%A9`, hex case `%3f` versus `%3F`) can change resource URI strings, the `namespace`/`pad`/`localid` split, cache keys, ETags and spelling-sensitive comparisons, while the entire `uri-parameter` resolver remains unchanged. The earlier same-day broad wording (raw values for every variable in one substitution pass) is withdrawn; no hybrid matcher is introduced or shipped and no multi-capture refusal is claimed. The ADR 0031 and ADR 0115 amendments own this fix; its final parent evidence of 2026-12-25 (focused reactor 352 tests; full reactor 1,942 tests, 0 failures/0 errors; reviewer turn 11: no blockers/high/medium beyond the documented residuals, which remain open) is recorded in ADR 0031's amendment. The increment-2 statement that `PATH_TEMPLATE` delegates to `ResourceUriTemplates.fillResourceUri` byte-identical to before describes that increment, not the approved fix. (3) AC-1.3 — the product owner chose "Alleen situatie 1" on 2026-12-25: only different `?uri=` wire encodings that the servlet decodes once to the exact same string share one cache entry and entity tag; once-decoded strings that differ remain separate even when the allowlist comparison normalises them equal (the reviewed example `HTTPS://DATA.EXAMPLE.ORG:443/id/42` versus `https://data.example.org/id/42` keeps two cache entries, two use-case calls and distinct non-null ETags, and one string's tag never answers the other string's conditional request with `304`). This amendment concerns only the `uri-parameter` resolver; the PATH_TEMPLATE raw-spelling policy under (2) is completely separate and unchanged. AC-1.3 is ticked on the combined parent verification of 2026-12-26 (focused reactor 328 tests with `UriParameterResolverIntegrationTest` 20/20; full offline reactor 2,063 tests, 0 failures, 0 errors, 16 skipped across 211 current reports, 0 stale; independent uri-fill reviewer NO BLOCKERS/HIGH/MEDIUM); the evidence is increment 4 above.

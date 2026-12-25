# Feature 093: Alternative resource URI resolvers — `?uri=` parameter and data lookup (FR-URI-13, open question 46; ADR 0121)

**Status:** Draft (per repository convention; accepted phased on 2026-12-25 — ADR 0121 Accepted: `uri-parameter` first, `data-lookup` on demonstrated need; parameter name `uri` confirmed)
**Created:** 2026-12-23
**Branch:** `feature/093-uri-resolver-design` (feature 093)

---

## Problem Statement

FR-URI-13 requires that a document endpoint can describe a resource URI of any shape and any host. [ADR 0031](../../adr/0031-configure-endpoints-by-kind.md), decision 3, delivered that as the first *resource URI resolver*: the endpoint's resource URI template, filled in with the variables of its path (`ResourceUriTemplates.fillResourceUri`, called from `DocumentEndpointHandler` and `CollectionEndpointHandler`). That covers every URI that fits a path pattern, but [open question 46](../../analysis/06-open-questions.md#uri-policy) explicitly left two other resolvers for later:

- a `?uri=` parameter, for URIs that fit no path pattern — which needs a rule for the URIs it accepts;
- a lookup in the data, for URLs with a code that is not part of the resource URI — which costs a query and can find several resources.

Both cases occur in practice: datasets that mix URI shapes whose variables cannot all be captured by one path template (including URIs with their own query or fragment, and hash-URI terms the server never sees through a path, FR-URI-12), and domains whose public codes or legacy URLs live only as property values in the data, not in any URI.

**This spec designs only; it implements nothing.** It works out the acceptance rules, percent-encoding, query and fragment behaviour, route conflicts, multiple lookup results, the security requirements (NFR-SEC-06, NFR-SEC-07, NFR-SEC-04), caching and deterministic error answers for both resolvers, and compares the alternatives with a recommendation and explicit product choices. [ADR 0121](../../adr/0121-alternative-resource-uri-resolvers-design.md) records the decision (Status: Accepted, 2026-12-25; phased build confirmed, parameter name `uri`).

## Should This Be Built Now? (assessment against open question 46)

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
- **Byte-compatibility**: a tenant that configures no resolver sees identical routes, responses, cache keys and entity tags.

## Non-Goals

- **No implementation in this feature.** This commit adds only this spec and ADR 0121; the File Ownership section describes the *later* implementation feature.
- **No change to the path-template resolver's behaviour**, including its deliberate inability to see fragments (FR-URI-12) and its move/tombstone handling (FR-URI-08 to 11).
- **No server-side fetching of caller-supplied URLs**, now or later (NFR-SEC-06); discovering a document by dereferencing a presented URI is ruled out.
- **No automatic discovery of lookup predicates or codes**: the lookup query is explicit, validated configuration.
- **No sitemap or robots changes**: `?uri=` URLs are not entry points and are not listed (FR-HTML-16).
- **No changes in this commit** to `mkdocs.yml`, `docs/adr/README.md`, existing ADRs and specs, `docs/analysis/03-requirements/traceability.md`, `docs/analysis/06-open-questions.md`, POMs, `application.yml` or templates (repository convention: navigation and analysis updates land with the implementing feature).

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

- [ ] **AC-1.1** Given a tenant with a document endpoint `path: /describe`, `resolver: uri-parameter` and `accept: ["https://data.example.org/"]`, when a client requests `/describe?uri=https%3A%2F%2Fdata.example.org%2Fweird%2Fshape%3Fx%3D1`, then the response is the description of the resource `https://data.example.org/weird/shape?x=1`, negotiated like any document (`_format`, `_profile`, `Accept`)
- [ ] **AC-1.2** The resolved URI feeds the existing `namespace`/`pad`/`localid` split and the `Resource`; the description, `foaf:primaryTopic`/`foaf:page` links and cache key behave exactly as for a path-template endpoint (ADR 0031, decisions 11–12)
- [ ] **AC-1.3** Two different `?uri=` strings that decode to the same URI produce the same cache entry and the same entity tag
- [ ] **AC-1.4** A URI on a host other than the tenant's base is described when an `accept` prefix names that host; every URL SPieGeL sends still comes from the tenant's `base` (ADR 0031, decision 7)

### Story 2: A URI outside the allowlist gets a deterministic `400`, before any data access

**As a** maintainer guarding the endpoint's surface
**I want** every presented URI validated against the configured allowlist before any query runs
**So that** the endpoint never becomes an open description proxy and every refusal is deterministic

**Acceptance criteria:**

- [ ] **AC-2.1** A relative URI, a non-`https` scheme (while the tenant base is `https`), userinfo, a value over 2048 characters, or a URI matching no `accept` prefix each get `400` with a stable problem type per violation kind (FR-CN-10, ADR 0016), and no data source is contacted
- [ ] **AC-2.2** Percent-encoding bypasses fail: `%2F` does not satisfy a prefix containing `/`, `%25` does not decode twice, and scheme/host case variants are normalised only for the comparison
- [ ] **AC-2.3** A raw `+` in the parameter value (decodes to a space, invalid in a URI) gets `400`; a correctly encoded `%2B` is accepted as a literal plus
- [ ] **AC-2.4** Several `uri` parameters on one request, an empty `uri` value, or `uri` combined with `_property`/`_inverse`/`_page`/`_search` each get `400`
- [ ] **AC-2.5** On endpoints with another resolver, a `uri` parameter is ignored, as unknown parameters are today

### Story 3: A hash-URI term is individually describable through a fragment in `?uri=`

**As a** consumer of a vocabulary published as hash URIs
**I want** to present `https://data.example.org/ns/cbb#Exploitatie` inside the `uri` parameter
**So that** a single term gets its own description and its own `404`, which a path cannot offer (FR-URI-12)

**Acceptance criteria:**

- [ ] **AC-3.1** Given an `accept` prefix covering `https://data.example.org/ns/`, a request with `uri=https%3A%2F%2Fdata.example.org%2Fns%2Fcbb%23Exploitatie` describes the resource `https://data.example.org/ns/cbb#Exploitatie`, with the fragment preserved in `localid` (ADR 0031, decision 11)
- [ ] **AC-3.2** A fragment that does not exist in the data gives the same `404` as any absent resource; the server sees this fragment, unlike a request fragment
- [ ] **AC-3.3** The accepted URI's own query and fragment never collide with the request's own parameters: `_format`, `_profile` and `lang` on the request keep their existing meaning and are not part of the resource URI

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

- [ ] **AC-6.1** An accepted `?uri=` URI that is absent, and one that exists only above the caller's access level, give byte-identical `404` problem responses
- [ ] **AC-6.2** A lookup code that matches only resources above the caller's level gives zero results at that level and therefore the same `404` as an unknown code; the lookup cache key includes the access level (NFR-SEC-03), so no mapping derived at a higher level is ever served to a lower one
- [ ] **AC-6.3** Allowlist refusals (`400`) depend only on the request shape and the public configuration, never on data content

### Story 7: A tenant without resolvers is byte-identical

**As a** maintainer of existing tenants
**I want** nothing to change when no `resolver` is configured
**So that** all current behaviour and tests are untouched

**Acceptance criteria:**

- [ ] **AC-7.1** Given a tenant with only `path-template` endpoints (or none configured), every route, response, cache key and entity tag is exactly as before feature 093
- [ ] **AC-7.2** All existing routing, document, collection and cache assertions stay green unchanged
- [ ] **AC-7.3** The start-up overlap check (FR-EP-03) refuses a fixed resolver path that collides with an existing template of equal precedence, naming both endpoints

### Story 8: Misconfiguration is refused at start-up

**As a** maintainer
**I want** invalid resolver configuration refused at start-up with all violations named
**So that** a broken resolver never reaches production

**Acceptance criteria:**

- [ ] **AC-8.1** An unknown `resolver` name, a `uri-parameter` endpoint with an empty or absent `accept` list, a malformed prefix, or a variable-holding path on a `uri-parameter` endpoint are configuration violations, all named, one stops start-up (AC-5.4 pattern of spec 092)
- [ ] **AC-8.2** A `data-lookup` endpoint without a lookup query, or with a query that is not a `SELECT` with a single `?resource` result variable, is refused the same way
- [ ] **AC-8.3** A resolver configured on an endpoint kind other than `document` or `collection` is refused

## Technical Design

- **Configuration** (`spiegel-bootstrap …/config/TenantProperties.java`, `ApplicationConfig.java`, `ConfigurationValidator.java`; web adapter `…/adapter/in/rest/configuration/EndpointConfiguration.java`): append an optional `resolver` component (enum `PATH_TEMPLATE`, `URI_PARAMETER`, `DATA_LOOKUP`; absent maps to `PATH_TEMPLATE`), an `accept` list of URI-prefix strings for `URI_PARAMETER`, and a `lookup-query` string for `DATA_LOOKUP`, each appended LAST per the record convention. The validator enforces AC-8.1 to 8.3 and the overlap check of AC-7.3.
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
| `spiegel-bootstrap/src/main/java/be/vlaanderen/omgeving/spiegel/config/TenantProperties.java` | append `resolver`, `accept`, `lookupQuery` components + javadoc (ADR 0121, decision 1) |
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

- **`UriParameterResolverIntegrationTest`** (new, web adapter, MockMvc): story 1 (description through `?uri=`, foreign host within the allowlist, `_format`/`_profile` negotiation, AC-1.1–1.4), story 2 (every `400` kind, encoding bypasses, raw `+`, multiple/empty `uri`, list-parameter combination, ignored `uri` on path-template endpoints, AC-2.1–2.5), story 3 (fragment term described; absent fragment `404`; request parameters not absorbed, AC-3.1–3.3), story 6 (absent vs not-visible byte-identical `404`, AC-6.1, AC-6.3), story 7 (byte-compatibility, AC-7.1–7.2).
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

1. **Phase 0 (this feature):** ADR 0121 (Proposed) and this spec (Draft) only; no code.
2. **Phase 1 — `uri-parameter`:** configuration and validation (AC-8), the resolver abstraction with `PathTemplateResolver` and `UriParameterResolver`, handler wiring, problem types, tests of stories 1–3, 6 and 7. Built on the first demonstrated tenant need.
3. **Phase 2 — `data-lookup`:** the lookup resolver, the lookup cache, the `300` answer, tests of stories 4–6. Built when a domain demonstrates codes that live only in the data.
4. **Landing:** when a phase ships, update the status fields of ADR 0121 and this spec, the traceability entry for FR-URI-13 and open question 46, and the docs navigation — each as its own commit per repository convention.

## Open Choices

Product decisions to settle **before** implementation (ADR 0121, Consequences); each lists the recommendation:

1. **Parameter name:** `uri` as open question 46 and ADR 0031 name it (**recommended**) versus `_uri`, matching the underscore convention of `_format`, `_profile` and the list parameters.
2. **The fixed path of a `uri-parameter` endpoint:** freely configurable per endpoint, example `/describe` (**recommended**) versus one SPieGeL-fixed path for every tenant.
3. **Allowlist grain:** a list of absolute URI prefixes (**recommended**) versus host names only, or both side by side.
4. **Fragments in accepted URIs:** allowed, so a single hash-URI term is describable (**recommended**) versus refused with `400`, keeping FR-URI-12's limitation for every resolver.
5. **Schemes:** `https` only, `http` only when the tenant's `base` is `http` (**recommended**) versus both always accepted.
6. **Length bound:** a fixed 2048 characters (**recommended**) versus a tenant-configurable limit.
7. **Several lookup results:** `300 Multiple Choices` with the candidates (**recommended**) versus `404` (hides the ambiguity) — first-result-wins is already rejected in ADR 0121.
8. **`uri` combined with list parameters:** refused with `400` in phase 1 (**recommended**) versus supported immediately.
9. **Build gate:** implement `uri-parameter` on the first tenant demand and defer `data-lookup` (**recommended**) versus build both resolvers now regardless of demonstrated need.

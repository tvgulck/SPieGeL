# Feature 092: Licence per access level — tenant default with optional per-level overrides (FR-META-02, per-level clause; ADR 0120)

**Status:** Draft (per repository convention; implemented 2026-12-25 — ADR 0120 Accepted, see the implementation note at the end)
**Created:** 2026-12-23
**Branch:** `feature/092-license-levels-design` (feature 092)

---

## Problem Statement

FR-META-02 requires a licence a consumer can find: an IRI in the tenant configuration, as `dct:license` in the dataset description (FR-META-01), as a `Link: <…>; rel="license"` header on every response (RFC 8288) and visibly on every HTML page. Its last sentence adds: *"Where data at a higher access level comes with other terms of use, the licence can be set per access level."* Feature 006 ([ADR 0033](../../adr/0033-dataset-description-and-operations.md)) delivered the tenant-wide licence — `TenantProperties.licence` mapped to `TenantConfiguration.DatasetMetadata.licence`, the `Link` header added by `TenantFilter`, repeated in the handlers' composed `Link` headers, `dct:license` in the dataset description and the SPARQL service description, and the footer of every HTML page. Spec 006's Non-Goals deferred the per-level part to "phase 2, when access levels beyond public exist"; spec 010's Non-Goals deferred it as "later".

The access-level machinery now exists: feature 010 ([ADR 0037](../../adr/0037-authentication-and-access-levels-in-the-web-adapter.md)) derives the caller's level from the tenant's `access-levels` role mapping, sets it as the `ACCESS_LEVEL_ATTRIBUTE` request attribute on every request (`public` when anonymous) and puts it in every cache key and entity tag (NFR-SEC-03); feature 020 ([ADR 0047](../../adr/0047-per-access-level-store-credentials-via-secret-store-keys.md)) established the per-level map-with-fallback configuration pattern for store credentials. The licence itself is still resolved tenant-wide, and `TenantFilter` adds its `Link` header before authentication runs, so no component today can answer "which licence applies to *this* caller".

**This spec designs only; it implements nothing.** Whether the design should be built at all is gated on open question 2 — see the assessment below.

## Should This Be Built Now? (assessment against open question 2)

**Settled on 2026-12-25:** the product owner answered open question 2 **positively** (non-public access levels are in use), so the deferral recommendation below is overtaken and implementation proceeds per this spec; the Open Choices were settled with the ADR defaults (PUBLIC key allowed but redundant; catalogue-metadata pages default-facing; one licence IRI per level).

**Recommendation: no — record the design now (this spec and ADR 0120), defer implementation until open question 2 is answered with usage data.**

- **Open question 2 is unanswered.** "Are the non-public access levels still used?" The X-Cite project assumes authentication is "no longer used in practice". If that holds for every domain, phase 2 can drop access control — and per-level licences become moot. The question explicitly asks for usage data per domain before FR-AC-01 to 03 are built on.
- **The machinery exists, the need is unproven.** Features 010 and 020 built authentication, levels and per-level credentials, but no tenant is known to configure non-public levels, let alone differing terms of use per level. FR-META-02's clause is conditional ("where data at a higher access level comes with other terms"), and specs 006 and 010 deferred it deliberately.
- **The cost of deferral is two documents; the cost of building now is a maintained feature and configuration surface that possibly nobody uses.**
- **Trigger to build:** per-domain usage data showing non-public levels in use, recorded as the ADR that answers open question 2. **If the answer is negative:** ADR 0120 is superseded by a "not needed" decision and only the tenant-default licence remains (already shipped in feature 006).

## Goals

- **Configuration model (ADR 0120, decisions 1–2).** The existing `licence` (URI) keeps its meaning as the tenant default. A new optional `licence-per-level` map (level name → licence IRI) is appended at the end of `TenantProperties` and `TenantConfiguration`. Fallback: level override → tenant default → absent.
- **Per-request resolution (decision 3).** One shared resolver computes the licence from the configuration and the caller's level attribute; a pure function, no cached state.
- **`Link` header (decision 4).** `TenantFilter` keeps adding the default licence link (byte-compatible, including early responses); a new `LicenceLinkFilter` after `AuthenticationFilter` replaces the license link with the resolved one when an override applies — never two license links. Handlers repeat the resolved value in their composed `Link` headers.
- **Catalogue metadata stays default-facing (decision 5).** `dct:license` in configuration-built models remains the tenant default everywhere; the front page, `/.well-known/void` and the SPARQL service description keep the default in model, `Link` header and HTML footer, in every format. All other responses and pages resolve per level.
- **HTML footer (decision 6).** The resolved licence flows through the existing `licence` model attribute; no template changes.
- **Validation (decision 7).** Unknown level names in `licence-per-level` are refused at start-up with all violations named; IRIs bind as `URI`.
- **Byte-compatibility (decisions 8–9).** A tenant without `licence-per-level` sees identical headers, footers, models and entity tags; all existing licence tests stay green unchanged; migration is configuration-only.

## Non-Goals

- **Implementation itself.** This is a design spec; the implementation is a later feature, gated on the assessment above and the Open Choices below.
- **A level-aware dataset description or SPARQL service description** (`dct:license` varying per caller): rejected in ADR 0120 — harvesters are anonymous, the models are configuration-built, and a level-varying footer would contradict the embedded JSON-LD/schema.org licence and force level-dependent ETags.
- **Several licence IRIs per level** (a list per level, repeated `rel="license"` links): a possible later extension; one IRI per level now.
- **Free-text terms of use per level** instead of an IRI: FR-META-02 requires an IRI, machine-readable via the `Link` header.
- **Per-level licences as data in the store**: rejected — the licence is configuration (FR-META-02, ADR 0013, ADR 0028).
- **Changes to the cache key, the `AccessLevel` enum, `AuthenticationFilter`, the templates, `HtmlView`, `HtmlEmbed`, `InterfaceTexts`, `DatasetDescriptionHandler` or `PageEndpointHandler`**: none are needed (see File Ownership).
- **Answering open question 2 itself**: this spec records the gate; the usage-data analysis belongs to the product owner.

## Users and Context

**Primary users:** consumers at a non-public level, who must see the terms that apply to what they may see; harvesters and the umbrella catalogue, who keep seeing the public default licence on the catalogue-metadata pages.

**Secondary users:** the Linked Data team, which declares the tenant default licence and any per-level overrides in the YAML configuration.

## User Stories

### Story 1: A tenant without per-level configuration is byte-identical

**As a** maintainer of existing tenants
**I want** nothing to change when no `licence-per-level` is configured
**So that** feature 006's behaviour and tests are untouched

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with only `licence` configured, when any endpoint answers, then the `Link` header's `rel="license"` value, every HTML footer and every `dct:license` triple are exactly as before feature 092
- [ ] **AC-1.2** All existing licence assertions in `MetaOpsIntegrationTest` and `AccessLevelIntegrationTest` stay green unchanged
- [ ] **AC-1.3** Given a tenant with no `licence` at all, no `Link` license header and no footer licence appear, as today

### Story 2: A caller at an overridden level gets that level's terms

**As a** consumer authenticated at a non-public level
**I want** the terms of use of my level on every response and page
**So that** I know what I may do with the data I can see

**Acceptance criteria:**

- [ ] **AC-2.1** Given a tenant with `licence: A` and `licence-per-level: {INTERNAL: B}`, when a caller whose role maps to INTERNAL requests a document, then the response's `Link` header contains exactly one `rel="license"` value, pointing at B (not A)
- [ ] **AC-2.2** The same caller's HTML document page shows B in the footer
- [ ] **AC-2.3** An anonymous (public) caller on the same tenant gets A in the `Link` header and the footer, as today
- [ ] **AC-2.4** A caller at a level without an override (e.g. CONFIDENTIAL) falls back to A
- [ ] **AC-2.5** The RDF body of a document response is unchanged — no `dct:license` is added to resource descriptions; only the `Link` header and the HTML footer carry the resolved licence
- [ ] **AC-2.6** Given a tenant with no `licence` but with `licence-per-level: {INTERNAL: B}`, a public caller gets no license header while an INTERNAL caller gets B

### Story 3: Catalogue metadata keeps the public default

**As a** harvester of the umbrella catalogue
**I want** the dataset description to keep declaring the tenant's public licence
**So that** the catalogued licence does not depend on who asks

**Acceptance criteria:**

- [ ] **AC-3.1** Given the tenant of story 2, when an INTERNAL caller requests `/.well-known/void` as Turtle, the model carries `dct:license` A (the default), and the `Link` header and (for the HTML variant) the footer show A as well
- [ ] **AC-3.2** The weak ETag of `/.well-known/void` is identical for public and INTERNAL callers and identical to before `licence-per-level` was added (the model is unchanged)
- [ ] **AC-3.3** The front page (HTML and RDF) and the SPARQL service description (the no-query `/sparql` response) behave the same way: default `dct:license`, default `Link` license value, default footer
- [ ] **AC-3.4** The schema.org `license` embedded in those pages (via `HtmlEmbed`) still matches the footer — no page contradicts its own machine-readable data

### Story 4: Misconfiguration is refused at start-up

**As a** maintainer of the tenant configuration
**I want** invalid per-level licences refused with a named violation
**So that** a typo never silently changes the terms a caller sees

**Acceptance criteria:**

- [ ] **AC-4.1** Given a `licence-per-level` key that is not an `AccessLevel` name, start-up fails and the violation names the tenant and the key (the `ConfigurationValidator` pattern of spec 010's `access-levels`)
- [ ] **AC-4.2** Given a value that is not a valid URI, binding fails as it does for `licence` today
- [ ] **AC-4.3** A PUBLIC key is accepted (ADR 0120 decision 2) and wins for public callers — redundant with `licence` but harmless; see Open Choices

### Story 5: Levels never share a cached page with different terms

**As an** operator
**I want** the per-level footer to be cache-correct by construction
**So that** no caller is served another level's terms from a cache

**Acceptance criteria:**

- [ ] **AC-5.1** Given the same document requested at PUBLIC and at INTERNAL (with an override), the entity tags differ (the level is already in the cache key, feature 010) and the HTML bodies differ only in the footer licence
- [ ] **AC-5.2** The non-public response keeps `Cache-Control: private, max-age=0, must-revalidate` and `X-Robots-Tag: noindex`; no new `Vary` header is introduced
- [ ] **AC-5.3** The catalogue-metadata pages of story 3 keep their level-independent ETag and `Cache-Control: public, max-age=0, must-revalidate`

## Technical Design

- **`TenantProperties`** (`spiegel-bootstrap …/config/TenantProperties.java`): append `Map<String, URI> licencePerLevel` as the LAST record component (after `withdrawnStatus`), with the insertion-position javadoc the record's convention requires. YAML key `licence-per-level`, bound by Spring's relaxed binding; values bind as `URI` like `licence`.
- **`ApplicationConfig`** (`spiegel-bootstrap …/ApplicationConfig.java`): map `licencePerLevel` into `TenantConfiguration`, next to the existing `accessLevels` → `roleAccessLevels` mapping; null becomes an empty map.
- **`TenantConfiguration`** (`…/adapter/in/rest/configuration/TenantConfiguration.java`): append `Map<String, URI> licencePerLevel` as the LAST component (after `withdrawnStatus`) and add one convenience method (precedent: `QueryEditor.comunicaScriptUrl()`):
  `URI licenceFor(String levelName)` — normalise the level name (trim, uppercase, as `AuthenticationFilter.levelOf` does), return the map entry when present, else `dataset() != null ? dataset().licence() : null`.
- **`ConfigurationValidator`** (`spiegel-bootstrap …/config/ConfigurationValidator.java`): validate every `licence-per-level` key against `AccessLevel.valueOf` (trimmed, uppercased); unknown names are violations, all named, one stops start-up (AC-5.4 pattern).
- **`TenantFilter`**: **unchanged** — it keeps adding the default licence `Link` header before authentication, preserving today's behaviour on every response, including early ones (security-chain `401`).
- **`LicenceLinkFilter`** (new, `…/adapter/in/rest/request/LicenceLinkFilter.java`, next to `AuthenticationFilter`): `@Order(-80)`, immediately after `AuthenticationFilter`. Reads the tenant attribute (absent → pass through, as today) and the level attribute (`public` when absent); computes `resolved = tenant.licenceFor(level)` and `default = dataset().licence()`. When `resolved` is null or equals the default, it does nothing (byte-identical). Otherwise it rewrites the response's `Link` header: drop every existing value carrying `rel="license"`, keep the other values, add `<resolved>; rel="license"` — never two license links, and it adds the header when no default existed.
- **Level-resolved handlers** — `DocumentEndpointHandler`, `CollectionEndpointHandler`, `HtmlErrorPages`, and the query-result and editor-page branches of `SparqlEndpointHandler`: replace the private `licenceOfTenant()` lookups with a request-scoped resolution (level from `ACCESS_LEVEL_ATTRIBUTE`, `public` fallback — the same pattern as `DocumentEndpointHandler.accessLevelOf`) feeding both the composed `Link` headers and the HTML model's `licence` attribute. On an error dispatch the level attribute of the original request is used; when it is absent the resolution falls back to the default (verify error-dispatch attribute availability during implementation).
- **Default-facing handlers** — `DatasetDescriptionHandler`, `PageEndpointHandler` and the service-description branch of `SparqlEndpointHandler`: **unchanged**; they keep using the tenant default for model, `Link` header and footer (story 3).
- **Unchanged by design:** `AccessLevel`, `AuthenticationFilter`, `HtmlView` (already takes the licence as a parameter), `HtmlEmbed`, `InterfaceTexts`, all templates, the cache key and entity-tag code, all POMs.
- **No new Maven dependencies.**

## File Ownership

Files **owned** by the later implementation feature (changed during its implementation):

| File | Change |
|---|---|
| `spiegel-bootstrap/src/main/java/be/vlaanderen/omgeving/spiegel/config/TenantProperties.java` | append `licencePerLevel` component + javadoc (ADR 0120, decision 1) |
| `spiegel-bootstrap/src/main/java/be/vlaanderen/omgeving/spiegel/ApplicationConfig.java` | map `licencePerLevel` into `TenantConfiguration` |
| `spiegel-bootstrap/src/main/java/be/vlaanderen/omgeving/spiegel/config/ConfigurationValidator.java` | validate level names (AC-4.1) |
| `spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest/src/main/java/be/vlaanderen/omgeving/spiegel/adapter/in/rest/configuration/TenantConfiguration.java` | append `licencePerLevel` component + `licenceFor(level)` resolver |
| `…/adapter/in/rest/request/LicenceLinkFilter.java` (new) | the post-authentication correction of the license `Link` header (decision 4) |
| `…/adapter/in/rest/endpoint/DocumentEndpointHandler.java` | request-scoped licence resolution for `Link` headers and HTML model |
| `…/adapter/in/rest/endpoint/CollectionEndpointHandler.java` | idem |
| `…/adapter/in/rest/endpoint/SparqlEndpointHandler.java` | idem for the query-result and editor-page branches only; the service-description branch stays default-facing |
| `…/adapter/in/rest/model/exception/HtmlErrorPages.java` | request-scoped licence resolution for the error-page footer |
| `spiegel-bootstrap/src/test/java/be/vlaanderen/omgeving/spiegel/config/ConfigurationValidatorTest.java` | unknown-level and valid-map cases (AC-4.1, AC-4.3) |
| `spiegel-bootstrap/src/test/java/be/vlaanderen/omgeving/spiegel/config/TenantPropertiesBindingTest.java` | binding of `licence-per-level` (URI values, absent map) |
| `…/src/test/java/…/adapter/in/rest/endpoint/LicencePerLevelIntegrationTest.java` (new) | stories 1–5 with MockMvc and `jwt()` post-processors, as in `AccessLevelIntegrationTest` |
| `…/src/test/java/…/adapter/in/rest/endpoint/MetaOpsIntegrationTest.java` | **assertions unchanged**, stays green (AC-1.2); at most new tenant fixtures added |
| `…/src/test/java/…/adapter/in/rest/endpoint/AccessLevelIntegrationTest.java` | **assertions unchanged**, stays green (AC-1.2); at most new cases for the licence per level |

Files **explicitly not touched** by the implementation feature: `mkdocs.yml`, `docs/adr/README.md` (navigation entries are a separate docs commit per repository convention), all existing ADRs and specs, `docs/analysis/03-requirements/traceability.md` and `docs/analysis/06-open-questions.md` (updated only when the feature lands and question 2 is answered), all pom files, `application.yml`, `TenantFilter.java`, `AuthenticationFilter.java`, `DatasetDescriptionHandler.java`, `PageEndpointHandler.java`, `HtmlView.java`, `HtmlEmbed.java`, `InterfaceTexts.java`, `AccessLevel.java`, all templates, and the cache-key/entity-tag code.

## Test Strategy

- **`LicencePerLevelIntegrationTest`** (new, web adapter, MockMvc with `spring-security-test`'s `jwt()`): a tenant with default A and override INTERNAL→B — an INTERNAL caller gets exactly one license link with B on a document (RDF and HTML) and footer B; a public caller gets A; a CONFIDENTIAL caller falls back to A; a tenant with only the override map gives public callers no header and INTERNAL callers B (AC-2.6); `/.well-known/void`, the front page and the SPARQL service description keep A in model, header and footer for every caller, with identical ETags across levels (story 3); distinct ETags per level on one document (AC-5.1); `private`/`noindex` preserved (AC-5.2).
- **`ConfigurationValidatorTest`**: an unknown level name in `licence-per-level` is refused with the tenant and key named; a valid map (including a PUBLIC key) passes.
- **`TenantPropertiesBindingTest`**: `licence-per-level` binds from YAML with URI values; absent map binds empty.
- **Existing suites stay green unchanged**: `MetaOpsIntegrationTest`, `AccessLevelIntegrationTest` and every other licence assertion (AC-1.2) — the byte-compatibility evidence.
- **Red-first**: wire the story 2–5 integration tests before the resolver and filter exist and demonstrate the current default-only behaviour.

## Risks

- **Building for levels nobody uses.** Mitigated by the gate: implementation starts only after open question 2 is answered with usage data (see the assessment).
- **Two license links on one response** if the correction filter adds instead of replaces. Mitigated by AC-2.1's "exactly one" assertion and the filter's rewrite-not-add contract.
- **A page contradicting its embedded licence** on the catalogue-metadata pages if they were resolved per level. Mitigated by decision 5 and AC-3.4.
- **Error dispatches losing the level attribute**, silently falling back to the default footer on error pages. Mitigated by the explicit verification point in Technical Design and a story-2 error-page case in the integration test.
- **Scope creep toward level-aware catalogue metadata or per-level lists.** ADR 0120 records why those are out; any change requires an ADR amendment, not a quiet branch.

## Implementation Order

1. **Gate:** settle open question 2 with per-domain usage data and record the answer as an ADR; settle the Open Choices below with the product owner. Without a positive answer, stop here — ADR 0120 is superseded and nothing is built.
2. Red-first: add `LicencePerLevelIntegrationTest` (stories 2–5) and demonstrate the current default-only behaviour.
3. Implement the configuration append, mapping, validation and the `licenceFor` resolver with their unit tests.
4. Implement `LicenceLinkFilter` and the request-scoped resolution in the level-resolved handlers; run the full module suites green (AC-1.2, AC-5.1–5.3).
5. Separate docs commit for the navigation entries (`mkdocs.yml`, `docs/adr/README.md`) and the traceability update, per repository convention — not part of the implementation feature's own diff.

## Open Choices

Product decisions to settle **before** implementation (ADR 0120, Consequences); each lists the recommendation:

1. **The gate itself — open question 2:** are non-public access levels still used, per domain? Defer implementation until the usage data answers this (**recommended**) versus implement now regardless.
2. **A PUBLIC key in `licence-per-level`:** allowed but redundant, map wins (recommended, mirrors ADR 0047's level-agnostic map) versus refused at validation so that `licence` is the only way to set the public licence.
3. **Catalogue-metadata pages** (front page, `/.well-known/void`, SPARQL service description): stay default-facing in model, header and footer (**recommended**) versus fully level-resolved like document pages.
4. **One licence IRI per level** (**recommended**) versus a list of IRIs per level (repeated `rel="license"` links) as a later extension.

---

## Implementation note (2026-12-25)

Implemented in three increments (config layer, its tests, behavioural layer). The Open Choices were
settled with the recommendations: open question 2 answered positively, a PUBLIC key allowed but
redundant, catalogue-metadata pages default-facing, one IRI per level. New files:
`request/LicenceResolver.java` (level, resolved licence, default-facing determination),
`request/LicenceLinkFilter.java` (order -80, corrects the early `TenantFilter` header when an
override applies and the request is not default-facing), and
`endpoint/LicencePerLevelIntegrationTest.java` (7 tests, stories 1–5). Changed:
`TenantProperties`, `TenantConfiguration` (+`licenceFor`), `ApplicationConfig`,
`ConfigurationValidator`, `DocumentEndpointHandler`, `CollectionEndpointHandler`,
`SparqlEndpointHandler` (query-result and editor branches only), `HtmlErrorPages`; 82 canonical
constructor call sites gained the trailing argument. Unchanged as designed: `TenantFilter`,
`AuthenticationFilter`, `DatasetDescriptionHandler`, `PageEndpointHandler`, the service-description
branch, `HtmlView`, `HtmlEmbed`, all templates, the cache-key/entity-tag code, all POMs. The
behavioural reading of decision 4 (filter corrects the early header; handlers write the resolved
licence themselves) is documented in ADR 0120's implementation note. Full reactor green on Java 21:
1,531 tests, 0 failures, 0 errors.

## Amendment (2026-12-25): effective-query classification; output decision remains open

`EffectiveQuery` now supplies the same effective query to licence classification and query
execution: direct `application/sparql-query` POST body first (cached as a request attribute against
double consumption), otherwise the `query` parameter; null/blank means default-facing service
description. This fixes direct-POST and blank-query misclassification within the existing ADR 0120
decision 5. Thirty-five focused unit/integration tests cover body precedence, single-read caching,
blank bodies/parameters, GET/form POST preservation and actual query execution; full reactor
1,673 tests, 0 failures/errors.

The implementation note above also overstated SPARQL editor/service-description output coverage:
`editorPage` and `serviceDescription` do not currently compose a licence Link and `sparql.html`
has no licence footer/model attribute. ADR 0120 decisions 5–6 require that output, but this spec's
no-template-changes/file-ownership and byte-compatibility constraints forbid changing it silently.
The footer/composed-Link correction is therefore **gated on a narrow ADR/spec amendment and an
explicit product decision**; it is not implemented by the classification fix. Level-aware
configuration-built RDF models remain out of scope.

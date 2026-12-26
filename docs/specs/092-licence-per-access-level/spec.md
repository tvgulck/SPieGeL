# Feature 092: Licence per access level — tenant default with optional per-level overrides (FR-META-02, per-level clause; ADR 0120)

**Status:** Draft (per repository convention; implemented 2026-12-25 — the four former /editor, /search, /events and /portal footer/model gaps are completed by the decision-6 amendment below with worker-direct and combined parent reactor evidence; parent Maven and independent licence-footer review are complete — ADR 0120 Accepted; design-era gate/assessment passages below are marked *state at writing* and preserved as superseded history)
**Created:** 2026-12-23
**Branch:** `feature/092-license-levels-design` (feature 092)

---

## Problem Statement

FR-META-02 requires a licence a consumer can find: an IRI in the tenant configuration, as `dct:license` in the dataset description (FR-META-01), as a `Link: <…>; rel="license"` header on every response (RFC 8288) and visibly on every HTML page. Its last sentence adds: *"Where data at a higher access level comes with other terms of use, the licence can be set per access level."* Feature 006 ([ADR 0033](../../adr/0033-dataset-description-and-operations.md)) delivered the tenant-wide licence — `TenantProperties.licence` mapped to `TenantConfiguration.DatasetMetadata.licence`, the `Link` header added by `TenantFilter` and repeated in the handlers' composed `Link` headers, `dct:license` in the dataset description, and the document/error HTML footers covered by spec 006 AC-1.2. The four former standalone-page footer/model gaps recorded under Risks are completed by the decision-6 amendment below; the `/sparql` service description with its `dct:license` arrived in feature 008 ([spec 008](../008-sparql-endpoint/spec.md), FR-META-03). Spec 006's Non-Goals deferred the per-level part to "phase 2, when access levels beyond public exist"; spec 010's Non-Goals deferred it as "later".

The access-level machinery now exists: feature 010 ([ADR 0037](../../adr/0037-authentication-and-access-levels-in-the-web-adapter.md)) derives the caller's level from the tenant's `access-levels` role mapping, sets it as the `ACCESS_LEVEL_ATTRIBUTE` request attribute on every request (`public` when anonymous) and puts it in every cache key and entity tag (NFR-SEC-03); feature 020 ([ADR 0047](../../adr/0047-per-access-level-store-credentials-via-secret-store-keys.md)) established the per-level map-with-fallback configuration pattern for store credentials. The licence itself is still resolved tenant-wide, and `TenantFilter` adds its `Link` header before authentication runs, so no component today can answer "which licence applies to *this* caller".

**This spec designs only; it implements nothing.** Whether the design should be built at all is gated on open question 2 — see the assessment below. *(State at writing, 2026-12-23 — superseded: the gate was settled positively on 2026-12-25 (assessment below) and this spec is implemented; see the implementation note and amendments at the end. Preserved as history.)*

## Should This Be Built Now? (assessment against open question 2)

**Settled on 2026-12-25:** the product owner answered open question 2 **positively** (non-public access levels are in use), so the deferral recommendation below is overtaken and implementation proceeds per this spec; the Open Choices were settled with the ADR defaults (PUBLIC key allowed but redundant; catalogue-metadata pages default-facing; one licence IRI per level).

*(The recommendation and bullets below are the state at writing (2026-12-23), preserved as history; the Settled note above overtakes them — open question 2 was answered positively on 2026-12-25.)*

**Recommendation: no — record the design now (this spec and ADR 0120), defer implementation until open question 2 is answered with usage data.**

- **Open question 2 is unanswered.** "Are the non-public access levels still used?" The X-Cite project assumes authentication is "no longer used in practice". If that holds for every domain, phase 2 can drop access control — and per-level licences become moot. The question explicitly asks for usage data per domain before FR-AC-01 to 03 are built on.
- **The machinery exists, the need is unproven.** Features 010 and 020 built authentication, levels and per-level credentials, but no tenant is known to configure non-public levels, let alone differing terms of use per level. FR-META-02's clause is conditional ("where data at a higher access level comes with other terms"), and specs 006 and 010 deferred it deliberately.
- **The cost of deferral is two documents; the cost of building now is a maintained feature and configuration surface that possibly nobody uses.**
- **Trigger to build:** per-domain usage data showing non-public levels in use, recorded as the ADR that answers open question 2. **If the answer is negative:** ADR 0120 is superseded by a "not needed" decision and only the tenant-default licence remains (already shipped in feature 006).

## Goals

- **Configuration model (ADR 0120, decisions 1–2).** The existing `licence` (URI) keeps its meaning as the tenant default. A new optional `licence-per-level` map (level name → licence IRI) is appended at the end of `TenantProperties` and `TenantConfiguration`. Fallback: level override → tenant default → absent.
- **Per-request resolution (decision 3).** One shared resolver computes the licence from the configuration and the caller's level attribute; a pure function, no cached state.
- **`Link` header (decision 4).** `TenantFilter` keeps adding the default licence link (byte-compatible, including early responses); a new `LicenceLinkFilter` after `AuthenticationFilter` applies the verified response-aware algorithm (Technical Design and the final amendment at the end): a stateless/idempotent wrapper installed only when an override applies, recomputing from the current status and selected handler at every commitment point while uncommitted — resolved licence for error responses, redirects and everything non-default-facing, tenant default for successful default-facing VOID/PAGE and blank-query SPARQL — normalizing only licence relations, never two license links. Handlers repeat the resolved value in their composed `Link` headers.
- **Catalogue metadata stays default-facing (decision 5).** `dct:license` in configuration-built models remains the tenant default everywhere; the front page, `/.well-known/void` and the SPARQL service description keep the default in model, `Link` header and HTML footer, in every format. All other responses and pages resolve per level — design target preserved; the four former footer/model gaps are implemented by the decision-6 amendment below, with their measured **HTML GET** Link-header baselines unchanged (RDF and HEAD variants outside this evidence). *(Front-page `Link` header restored per the approved 2026-12-25 amendment at the end: the HTML answer composed only `describedby`, replacing the early header, and gains exactly one tenant-default `rel="license"` next to it; the RDF branch is unchanged and retains the early `TenantFilter` default only when the actual PAGE route is correctly classified default-facing (route classification and context-path/integration evidence verified — final amendment at the end); model and footer stay default and level-independent.)*
- **HTML footer (decision 6).** The resolved licence flows through the existing `licence` model attribute. Approved template exceptions are `sparql.html` and, by the explicit **“Ja, vier pagina’s afwerken”** approval of 2026-12-25, `editor.html`, `events.html`, `portal.html` and `search.html`. The four standalone handlers add `licence` and `texts.licenceLabel` through `LicenceResolver.licenceOf(request)`; default fallback and no-licence behaviour are preserved, Link construction and configuration-built RDF models are unchanged, and no `ETag`/`Cache-Control` generation is added; the measured compatibility evidence is **HTML GET only**, with RDF and HEAD Link variants outside that evidence. See the decision-6 amendment below for direct evidence and residuals.
- **Validation (decision 7).** Unknown level names in `licence-per-level` are refused at start-up with all violations named; IRIs bind as `URI`.
- **Byte-compatibility (decisions 8–9).** A tenant without `licence-per-level` sees identical headers, footers, models and, on responses that actually emit them, entity tags; all existing licence tests stay green unchanged; migration is configuration-only — with all three approved exceptions of 2026-12-25: (a) the SPARQL service-description and editor/query pages gain the licence `Link` header and HTML footer decision 5 requires; (b) the front page gains exactly one tenant-default licence `Link` (HTML next to the existing `describedby`; RDF branch unchanged, retaining the early `TenantFilter` default only when the actual PAGE route is correctly classified default-facing); and (c) `/editor`, `/events`, `/portal` and `/search` gain licence models/footers with measured **HTML GET** Link headers unchanged (RDF and HEAD variants outside this evidence) — all three product-owner decisions; amendments at the end.

## Non-Goals

- **Implementation itself.** This is a design spec; the implementation is a later feature, gated on the assessment above and the Open Choices below. *(State at writing, 2026-12-23 — superseded: implementation proceeded after the 2026-12-25 settlement; see the implementation note at the end.)*
- **A level-aware dataset description or SPARQL service description** (`dct:license` varying per caller): rejected in ADR 0120 — harvesters are anonymous, the models are configuration-built, and a level-varying footer would contradict the embedded JSON-LD/schema.org licence and, on responses that actually emit ETags (such as `/.well-known/void`), force level-dependent ETags on pages that are deliberately level-independent; the SPARQL and front-page handlers emit neither `ETag` nor `Cache-Control`, so their caching is a separate residual decision, not an ETag consequence.
- **Several licence IRIs per level** (a list per level, repeated `rel="license"` links): a possible later extension; one IRI per level now.
- **Free-text terms of use per level** instead of an IRI: FR-META-02 requires an IRI, machine-readable via the `Link` header.
- **Per-level licences as data in the store**: rejected — the licence is configuration (FR-META-02, ADR 0013, ADR 0028).
- **Changes to the cache key, the `AccessLevel` enum, `AuthenticationFilter`, `HtmlView`, `HtmlEmbed`, `InterfaceTexts`, `DatasetDescriptionHandler` or `PageEndpointHandler`**: none are introduced by this feature, with the approved exceptions of `sparql.html`, `PageEndpointHandler`’s composed `Link` header and, by the later decision-6 approval, the HTML models of `QueryEditorHandler`, `EventsEndpointHandler`, `PortalEndpointHandler` and `SearchEndpointHandler` plus `editor.html`, `events.html`, `portal.html` and `search.html`. Their Link construction is unchanged and no cache key or `ETag`/`Cache-Control` generation is added; compatibility evidence for the four pages is **HTML GET only**, with RDF and HEAD Link variants outside that evidence.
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

- [ ] **AC-1.1** Given a tenant with only `licence` configured, when any endpoint answers, then the `Link` header's `rel="license"` value, every HTML footer and every `dct:license` triple are exactly as before feature 092 — with all three approved exceptions of 2026-12-25: (a) the SPARQL service-description and editor/query pages gain the default licence `Link` header and HTML footer; (b) the front page gains exactly one tenant-default licence `Link` (HTML next to the existing `describedby`; RDF branch unchanged, retaining the early `TenantFilter` default only when the actual PAGE route is correctly classified default-facing; model and footer unchanged); and (c) `/editor`, `/events`, `/portal` and `/search` gain licence models/footers with measured **HTML GET** Link headers unchanged (RDF and HEAD variants outside this evidence), under all three product-owner decisions (output decision 5 required already before this feature)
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
- [ ] **AC-5.3** `/.well-known/void` keeps its level-independent ETag and `Cache-Control: public, max-age=0, must-revalidate`. The front-page and SPARQL handlers emit neither header, so no ETag/Cache-Control equality is claimed for those responses; AC-3.3 continues to cover their default model/Link/footer behaviour, and SPARQL caching headers remain a separate residual decision

## Technical Design

- **`TenantProperties`** (`spiegel-bootstrap …/config/TenantProperties.java`): append `Map<String, URI> licencePerLevel` as the LAST record component (after `withdrawnStatus`), with the insertion-position javadoc the record's convention requires. YAML key `licence-per-level`, bound by Spring's relaxed binding; values bind as `URI` like `licence`.
- **`ApplicationConfig`** (`spiegel-bootstrap …/ApplicationConfig.java`): map `licencePerLevel` into `TenantConfiguration`, next to the existing `accessLevels` → `roleAccessLevels` mapping; null becomes an empty map.
- **`TenantConfiguration`** (`…/adapter/in/rest/configuration/TenantConfiguration.java`): append `Map<String, URI> licencePerLevel` as the LAST component (after `withdrawnStatus`) and add one convenience method (precedent: `QueryEditor.comunicaScriptUrl()`):
  `URI licenceFor(String levelName)` — normalise the level name (trim, uppercase, as `AuthenticationFilter.levelOf` does), return the map entry when present, else `dataset() != null ? dataset().licence() : null`.
- **`ConfigurationValidator`** (`spiegel-bootstrap …/config/ConfigurationValidator.java`): validate every `licence-per-level` key against `AccessLevel.valueOf` (trimmed, uppercased); unknown names are violations, all named, one stops start-up (AC-5.4 pattern).
- **`TenantFilter`**: **unchanged** — it keeps adding the default licence `Link` header before authentication, preserving today's behaviour on every response, including early ones (security-chain `401`).
- **`LicenceLinkFilter`** (new, `…/adapter/in/rest/request/LicenceLinkFilter.java`, next to `AuthenticationFilter`): `@Order(-80)`, immediately after `AuthenticationFilter`. Reads the tenant attribute (absent → pass through, as today) and the level attribute (`public` when absent); computes `resolved = tenant.licenceFor(level)` and `default = dataset().licence()`. When `resolved` is null or equals the default, it does nothing (byte-identical exact-match no-op). Otherwise the verified response-aware algorithm applies (full text in the final amendment at the end): a stateless/idempotent wrapper installed only when an override applies, with nullable `defaultLicence`/`resolved`, recomputing from the current status and selected handler (`BEST_MATCHING_HANDLER_ATTRIBUTE`) at every commitment point while uncommitted (write/flush/close, `flushBuffer`, `sendError`, `sendRedirect`, post-chain); only licence relations are normalized — surviving non-licence values/relations and their surviving parameters are kept, parameters on dropped licence-only values may be discarded/canonicalized, and an exact match is a byte/order-preserving no-op while a rebuild trims pieces (outer whitespace not guaranteed) — never two license links; committed guards; `reset` drops only the cached writer/stream; classification failures logged WARN with request ID/exception type only and retried; normalization failures attempt best-effort rollback and log restored or MAY BE PARTIAL; post-chain skips async-started. `EffectiveQuery` caches the first read outcome (body or same `IOException`) and never rereads a one-shot stream; classification: status >= 400 and redirects 301/302/303/307/308 resolved (304 not a redirect), successful VOID/PAGE default, SPARQL default exactly when `EffectiveQuery.isBlank`, everything else resolved. *(Verified 2026-12-25; supersedes the earlier pre-commitment rewrite description.)*
- **Level-resolved handlers** — `DocumentEndpointHandler`, `CollectionEndpointHandler`, `HtmlErrorPages`, and the query-result and editor-page branches of `SparqlEndpointHandler`: replace the private `licenceOfTenant()` lookups with a request-scoped resolution (level from `ACCESS_LEVEL_ATTRIBUTE`, `public` fallback — the same pattern as `DocumentEndpointHandler.accessLevelOf`) feeding both the composed `Link` headers and the HTML model's `licence` attribute. On an error dispatch the level attribute of the original request is used; when it is absent the resolution falls back to the default (verify error-dispatch attribute availability during implementation). *(Verified final state, 2026-12-25: ordinary in-dispatch error responses (IN-DISPATCH `@ControllerAdvice`/`@ExceptionHandler` and fallback HTML paths via MockMvc GETs, including INTERNAL 406 PAGE/SPARQL/VOID + HTML) are covered by the verified response-aware algorithm and the final evidence; the literal servlet container ERROR dispatch remains **UNMEASURED** as a preserved residual — no literal ERROR-dispatch case is claimed.)*
- **Standalone-page footer/models (decision-6 amendment):** `QueryEditorHandler`, `EventsEndpointHandler`, `PortalEndpointHandler` and `SearchEndpointHandler` resolve `LicenceResolver.licenceOf(request)` for the HTML model only, add `licence` and `texts.licenceLabel`, and render the established conditional footer in their four templates. Their composed Link headers and RDF models are unchanged by code inspection; measured compatibility evidence is **HTML GET only**, with RDF and HEAD Link variants unmeasured.
- **Default-facing handlers** — `DatasetDescriptionHandler` and `PageEndpointHandler`: **unchanged**; they keep using the tenant default for model, `Link` header and footer (story 3) — with the approved 2026-12-25 exception for `PageEndpointHandler` (front-page amendment at the end): its HTML answer composed only `describedby`, replacing the early default and dropping it, and now composes exactly one tenant-default `rel="license"` next to the existing `describedby`; the RDF branch is unchanged and retains the early `TenantFilter` default only when the actual PAGE route is correctly classified default-facing (route classification and context-path/integration evidence verified — final amendment at the end); model and footer stay default and level-independent. The service-description branch of `SparqlEndpointHandler` keeps the tenant default in model, `Link` header and footer as well, but per the approved 2026-12-25 amendment (at the end) it now **composes** that default licence `Link` itself — its handler-composed header previously replaced the early default and dropped it — and the editor model gains the `licence` attribute and `texts.licenceLabel`.
- **Unchanged by design:** `AccessLevel`, `AuthenticationFilter`, `HtmlView` (already takes the licence as a parameter), `HtmlEmbed`, `InterfaceTexts`, all templates except `sparql.html`, `editor.html`, `events.html`, `portal.html` and `search.html` (approved decision-6 amendments), the cache key and entity-tag code, all POMs.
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
| `…/adapter/in/rest/endpoint/SparqlEndpointHandler.java` | idem for the query-result and editor-page branches; per the approved 2026-12-25 amendment the service-description responses also compose the default licence `Link` header and the editor/query pages the resolved one — the RDF models stay default-facing |
| `…/src/main/resources/templates/sparql.html` | gains the licence footer and the `licence` model attribute (approved 2026-12-25 amendment; the first template exception to decision 6 — the four other standalone pages follow in the later decision-6 amendment below) |
| `…/adapter/in/rest/endpoint/QueryEditorHandler.java`, `EventsEndpointHandler.java`, `PortalEndpointHandler.java`, `SearchEndpointHandler.java` | decision-6 amendment: resolve `LicenceResolver.licenceOf(request)` for the HTML model and add `licence` + `texts.licenceLabel`; Link construction unchanged; measured compatibility evidence is HTML GET only (RDF/HEAD unmeasured) |
| `…/src/main/resources/templates/editor.html`, `events.html`, `portal.html`, `search.html` | decision-6 amendment: established conditional licence footer; `hierarchy.html` unchanged |
| `…/src/test/java/…/adapter/in/rest/endpoint/StandalonePageLicenceIntegrationTest.java` (new) | 14 focused direct tests: red-first 14/6/8, green 14/14; affected-class direct run 158/158; Link evidence is HTML GET only, RDF/HEAD unmeasured |
| `…/adapter/in/rest/endpoint/PageEndpointHandler.java` | per the approved 2026-12-25 front-page amendment: the HTML answer composes exactly one tenant-default `rel="license"` next to the existing `describedby`; the RDF branch is unchanged, retaining the early `TenantFilter` default only when the actual PAGE route is correctly classified default-facing — model and footer stay default-facing |
| `…/adapter/in/rest/model/exception/HtmlErrorPages.java` | request-scoped licence resolution for the error-page footer |
| `spiegel-bootstrap/src/test/java/be/vlaanderen/omgeving/spiegel/config/ConfigurationValidatorTest.java` | unknown-level and valid-map cases (AC-4.1, AC-4.3) |
| `spiegel-bootstrap/src/test/java/be/vlaanderen/omgeving/spiegel/config/TenantPropertiesBindingTest.java` | binding of `licence-per-level` (URI values, absent map) |
| `…/src/test/java/…/adapter/in/rest/endpoint/LicencePerLevelIntegrationTest.java` (new) | stories 1–5 with MockMvc and `jwt()` post-processors, as in `AccessLevelIntegrationTest` |
| `…/src/test/java/…/adapter/in/rest/endpoint/MetaOpsIntegrationTest.java` | **assertions unchanged**, stays green (AC-1.2); at most new tenant fixtures added |
| `…/src/test/java/…/adapter/in/rest/endpoint/AccessLevelIntegrationTest.java` | **assertions unchanged**, stays green (AC-1.2); at most new cases for the licence per level |

Files **explicitly not touched** by the implementation feature: `mkdocs.yml`, `docs/adr/README.md` (navigation entries are a separate docs commit per repository convention), all existing ADRs and specs except ADR 0120 and spec 092 under their approved 2026-12-25 amendments, `docs/analysis/03-requirements/traceability.md` and `docs/analysis/06-open-questions.md` (updated only when the feature lands and question 2 is answered), all pom files, `application.yml`, `TenantFilter.java`, `AuthenticationFilter.java`, `DatasetDescriptionHandler.java`, `PageEndpointHandler.java` (except its composed `Link` header, per the approved 2026-12-25 front-page amendment), `HtmlView.java`, `HtmlEmbed.java`, `InterfaceTexts.java`, `AccessLevel.java`, all templates except `sparql.html`, `editor.html`, `events.html`, `portal.html` and `search.html` (approved decision-6 amendments), and the cache-key/entity-tag code.

## Test Strategy

- **`LicencePerLevelIntegrationTest`** (new, web adapter, MockMvc with `spring-security-test`'s `jwt()`): a tenant with default A and override INTERNAL→B — an INTERNAL caller gets exactly one license link with B on a document (RDF and HTML) and footer B; a public caller gets A; a CONFIDENTIAL caller falls back to A; a tenant with only the override map gives public callers no header and INTERNAL callers B (AC-2.6); `/.well-known/void`, the front page and the SPARQL service description keep A in model, header and footer for every caller (story 3; the front-page `Link` header is restored per the approved 2026-12-25 amendment at the end — exactly one tenant-default `rel="license"` next to `describedby` on HTML, RDF branch unchanged and retaining the early `TenantFilter` default only when the actual PAGE route is correctly classified default-facing, PUBLIC+INTERNAL HTML/RDF tests verified, with route-classification/context-path evidence verified (final amendment at the end)) — identical ETags across levels are claimed only for `/.well-known/void`, which actually emits one: the front-page and SPARQL handlers emit neither `ETag` nor `Cache-Control`, so the earlier identical-SPARQL-ETag phrase here was unmeasured and is **withdrawn**, and SPARQL caching headers are recorded as a residual, separate decision (amendment at the end); distinct ETags per level on one document (AC-5.1); `private`/`noindex` preserved (AC-5.2).
- **`StandalonePageLicenceIntegrationTest`** (new; worker-direct JUnit Platform launcher plus parent reactor verification): eight scenarios on each of /editor, /events, /portal and /search prove PUBLIC vs INTERNAL override, default fallback, override-only and no-licence behaviour, captured model attributes/labels, visible footers and exact pre-edit **HTML GET** Link baselines; RDF and HEAD Link variants are outside this evidence. VOID and hierarchy no-duplication controls are included, with the hierarchy control strengthened to render a visible non-empty node with non-null licence and licenceLabel before asserting no footer/licence. Red-first 14 found/6 successful/8 failed; focused green 14/14; affected-class direct run 158/158. Latest parent verification, including focused 14/14 within the 328-test focused reactor, is recorded in the final addendum.
- **`ConfigurationValidatorTest`**: an unknown level name in `licence-per-level` is refused with the tenant and key named; a valid map (including a PUBLIC key) passes.
- **`TenantPropertiesBindingTest`**: `licence-per-level` binds from YAML with URI values; absent map binds empty.
- **Existing suites stay green unchanged**: `MetaOpsIntegrationTest`, `AccessLevelIntegrationTest` and every other licence assertion (AC-1.2) — the byte-compatibility evidence.
- **Red-first**: wire the story 2–5 integration tests before the resolver and filter exist and demonstrate the current default-only behaviour.

## Risks

- **Building for levels nobody uses.** Mitigated by the gate: implementation starts only after open question 2 is answered with usage data (see the assessment).
- **Two license links on one response** if the correction filter adds instead of replaces. Mitigated by AC-2.1's "exactly one" assertion and the filter's rewrite-not-add contract.
- **A page contradicting its embedded licence** on the catalogue-metadata pages if they were resolved per level. Mitigated by decision 5 and AC-3.4.
- **Error dispatches losing the level attribute**, silently falling back to the default footer on error pages. *(Corrected 2026-12-25: the earlier wording claimed mitigation by the Technical Design verification point and a story-2 error-page case in the integration test. Current tests cover IN-DISPATCH `@ControllerAdvice`/`@ExceptionHandler` and fallback HTML paths via ordinary MockMvc GETs only; the literal servlet container ERROR dispatch remains **UNMEASURED** — the original literal ERROR-dispatch case is not claimed to exist and no test count is claimed for it; it remains a preserved **UNMEASURED** residual, not a pending fix.)*
- **Pre-handler classification on error responses — verified fixed (found turn 7, verified turn 11, 2026-12-25).** The turn-7 finding (pre-handler default-facing classification preserving default A on a 406/error from `PageEndpointHandler`, the no-query SPARQL route or VOID although ADR 0120 decision 5 requires resolved B) is resolved by the verified response-aware algorithm: status >= 400 is resolved, and the INTERNAL 406 PAGE/SPARQL/VOID + HTML error tests are verified in the final evidence (final amendment at the end). This concerns ordinary in-dispatch error responses and remains distinct from the literal servlet container ERROR dispatch above, which stays **UNMEASURED** as a residual.
- **Stream/link/async normalization — verified (turns 9–11, 2026-12-25):** consumed direct-POST stream outcome caching with no second read and structural multi-link/`rel` parsing with relation preservation are verified in the final evidence; header-removal/container differences verified on Tomcat. Preserved residuals: async no-body completion **UNSUPPORTED** (no production async handlers); best-effort rollback **not guaranteed** (failures attempt rollback and log restored or MAY BE PARTIAL, with accurate partial-failure logging). The literal servlet container ERROR dispatch remains **UNMEASURED** and distinct; the verified mechanism text is in Technical Design and the final amendment.
- **Parser verified within tested bounds, container residual preserved (turns 10–13, 2026-12-25):** the implemented structural checks are applied all-or-nothing to the complete trimmed piece, with pieces failing those checks kept opaque and the required licence added separately when applicable (the earlier parser could drop malformed values and alternate in repeated-`rel` examples); remaining relations accumulated across repeated `rel` parameters on surviving values. RFC 8288 §3.1 defines `link-param = token BWS [ "=" BWS ( token / quoted-string ) ]`, so a valueless parameter such as `; foo` is accepted, is not malformed and is not covered by the opacity guarantee for values failing the implemented checks; it may be discarded/canonicalized with a dropped licence-only value. Exact-match no-op preserves bytes/order; otherwise rebuilding trims pieces and does not guarantee outer-whitespace preservation, and parameters attached to dropped licence-only values may be discarded/canonicalized — no universal raw byte preservation is claimed. Preserved residuals: non-Tomcat response mutation **UNVERIFIED**; opacity limited to values failing the implemented structural checks; the literal servlet container ERROR dispatch **UNMEASURED** and distinct.
- **Standalone-page footer/model gaps completed for /editor, /search, /events and /portal (product-owner decision-6 approval, 2026-12-25).** The four handlers now add the resolved `licence` and `texts.licenceLabel`, and the four templates render the conditional footer. Direct evidence is in the decision-6 amendment below. The measured **HTML GET** Link baselines are unchanged (RDF and HEAD variants outside this evidence): events/portal retain `describedby` only when resolved equals the default, so any related Link concern remains separate and is not closed here. `hierarchy.html` remains a fragment of `description.html`, not a fifth gap; description/hierarchy controls are green.
- **Scope creep toward level-aware catalogue metadata or per-level lists.** ADR 0120 records why those are out; any change requires an ADR amendment, not a quiet branch.

## Implementation Order

*(State at writing, 2026-12-23 — preserved as history: step 1's gate was settled positively on 2026-12-25 (see the assessment above) and steps 2–4 were executed; see the implementation note and amendments at the end.)*

1. **Gate:** settle open question 2 with per-domain usage data and record the answer as an ADR; settle the Open Choices below with the product owner. Without a positive answer, stop here — ADR 0120 is superseded and nothing is built.
2. Red-first: add `LicencePerLevelIntegrationTest` (stories 2–5) and demonstrate the current default-only behaviour.
3. Implement the configuration append, mapping, validation and the `licenceFor` resolver with their unit tests.
4. Implement `LicenceLinkFilter` and the request-scoped resolution in the level-resolved handlers; run the full module suites green (AC-1.2, AC-5.1–5.3).
5. Separate docs commit for the navigation entries (`mkdocs.yml`, `docs/adr/README.md`) and the traceability update, per repository convention — not part of the implementation feature's own diff.

## Open Choices

Product decisions to settle **before** implementation (ADR 0120, Consequences); each lists the recommendation. *(All four were settled on 2026-12-25 with the recommendations — see the assessment above and ADR 0120's Consequences; preserved as history.)*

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
`AuthenticationFilter`, `DatasetDescriptionHandler`, `PageEndpointHandler`, `HtmlView`, `HtmlEmbed`,
the cache-key/entity-tag code, all POMs — with the approved 2026-12-25 amendment below excepting
the service-description branch of `SparqlEndpointHandler` and `sparql.html` from this list, since
the baseline correction changes exactly those two, and — per the approved 2026-12-25 front-page
amendment at the end — `PageEndpointHandler`'s composed `Link` header (exactly one tenant-default
`rel="license"` next to `describedby` on HTML; RDF branch unchanged, retaining the early `TenantFilter` default only when the actual PAGE route is correctly classified default-facing). The
behavioural reading of decision 4 (filter corrects the early header; handlers write the resolved
licence themselves — historical increment wording, superseded by the verified response-aware
algorithm in Technical Design and the final amendment at the end) is documented in ADR 0120's
implementation note. Full reactor green on Java 21:
1,531 tests, 0 failures, 0 errors — historical increment count. *(Superseded in part on 2026-12-25: the SPARQL output coverage
stated here was overstated — see the amendments below; the second records the product-owner decision
approving the baseline correction. The test counts above describe that increment only, not the
corrected state.)* *(Mechanism wording above is likewise historical: the early-header correction
description is superseded by the verified response-aware algorithm in Technical Design and the final
amendment at the end.)*

## Amendment (2026-12-25): effective-query classification; output decision remains open

`EffectiveQuery` now supplies the same effective query to licence classification and query
execution: direct `application/sparql-query` POST body first (cached as a request attribute against
double consumption), otherwise the `query` parameter; null/blank means default-facing service
description. This fixes direct-POST and blank-query misclassification within the existing ADR 0120
decision 5. Thirty-five focused unit/integration tests cover body precedence, single-read caching,
blank bodies/parameters, GET/form POST preservation and actual query execution; full reactor
1,673 tests, 0 failures/errors — historical increment count.

The implementation note above also overstated SPARQL editor/service-description output coverage:
`editorPage` and `serviceDescription` do not currently compose a licence Link and `sparql.html`
has no licence footer/model attribute. ADR 0120 decisions 5–6 require that output, but this spec's
no-template-changes/file-ownership and byte-compatibility constraints forbid changing it silently.
The footer/composed-Link correction is therefore **gated on a narrow ADR/spec amendment and an
explicit product decision**; it is not implemented by the classification fix. Level-aware
configuration-built RDF models remain out of scope.

*Resolved by the amendment below: the product owner approved the baseline correction on
2026-12-25.*

## Amendment (2026-12-25): SPARQL licence Link+footer baseline correction approved

The product owner decided on 2026-12-25 that restoring the required licence `Link` header and HTML
footer on the SPARQL service-description and editor/query pages is **approved** as a narrow amendment
to this spec's no-template and byte-compatibility constraints (ADR 0120 decisions 6 and 9, amended
accordingly). This resolves the gate recorded in the amendment above and explicitly supersedes the
implementation note's earlier statement that SPARQL output coverage was complete: `editorPage`
composed only `describedby`, the RDF service description composed only alternates, and `sparql.html`
had no licence footer or licence model attribute — a gap that predates this feature; the correction
restores the required baseline, it does not change per-level behaviour.

Approved scope: the service-description RDF models stay default and level-independent; the service
description gains the default licence `Link` header (RDF responses) and the default licence in the
HTML footer; the editor/query pages carry the resolved per-level licence in the `Link` header and
footer; `sparql.html` gains the licence footer and the editor model the `licence` attribute as the
first template exception; the four other standalone pages are completed by the later decision-6 amendment below (Risks and
final amendment); configuration-built models never become level-aware; cache keys do not
change and no `ETag` or `Cache-Control` generation is added — the SPARQL handler emits neither
header, so no identical-ETag claim is measured for SPARQL responses and SPARQL caching headers
remain a residual, separate decision, not a regression of this correction; behaviour everywhere
else remains compatible. The Goals, AC-1.1 and File Ownership
above are amended accordingly.

Implementation and test evidence verified — see the final amendment at the end.

## Implementation evidence (2026-12-25)

The approved correction is implemented in three files. `SparqlEndpointHandler.java`: the service
description composes the tenant default licence `Link` next to the complete preserved alternate set
on the RDF answers and next to the preserved `describedby` on the HTML editor page; `editorPage`
and `editorModel` take an explicit licence — the tenant default on the default-facing service
description, `LicenceResolver.licenceOf(request)` on query-result/editor pages — and every composed
`Link` carries at most one `rel="license"`. `sparql.html`: the established licence footer pattern,
fed by the new `licence` model attribute and `texts.licenceLabel` (`InterfaceTexts.LICENCE_LABEL`).
`SparqlEffectiveQueryLicenceIntegrationTest.java`: 30 focused tests — default-facing model, Link
and footer for the no-query, blank-parameter and blank-direct-body variants in RDF and HTML;
resolved-licence footer and Link on query HTML, non-blank direct-POST HTML and CONSTRUCT HTML; the complete preserved alternate set; and anonymous-vs-INTERNAL equality of body, default
licence Link and footer across all default-facing variants, plus the two new precedence cases (blank direct body with nonblank query parameter; nonblank ASK body with nonblank SELECT parameter) and the route counterexamples (catchall ASK/non-HTML route case; CONSTRUCT-HTML route case). The default-facing RDF model is
unchanged, and no `ETag`/`Cache-Control` generation was added: the handler emits neither header, so
SPARQL caching headers remain a residual, separate decision. Historical turn-11 evidence: worker-reported direct JUnit Platform launcher results are DIRECT evidence, not Maven reactor proof — class counts FrontPage (20), LicencePerLevel (33), SparqlEffectiveQuery (30), EffectiveQuery (23), LicenceResolver (16), LicenceLinkFilterTest (53); suite-level direct runs route 92/92, output 83/83, REST 1088/1088; latest route negative control: 7/8 new tests failed pre-fix while all 46 pre-existing passed. Historical turn-11 parent Maven evidence (superseded as the latest tree result by the combined verification in the final addendum): focused reactor 352 tests, 0 failures/errors, BUILD SUCCESS at 2026-12-25T16:41:08+01:00; full offline Java 21 reactor BUILD SUCCESS at 2026-12-25T16:44:18+01:00, independently summed from 198 current TEST-*.xml headers — 1,942 tests, 0 failures, 0 errors, 16 skipped; REST 1,088/1,088 and bootstrap 383 with 9 skipped. Evidence provenance (turn 11 correction): required-B redirect shape cases (`malformedLicenceValueIsPreservedAndResolvedLicenceIsAddedSeparately` and both required-B repeated-`rel` cases) use pre-handle redirect injection (`performRedirectWithShape`, parameter `test-link-shape`, consumed by the test interceptor `preHandle`) — NOT `LinkShapeAdvice`/ResponseBodyAdvice; only required-null VOID cases use `performDefaultFacingNullLicenceWithShape` with the post-ResponseEntity ResponseBodyAdvice (parameter `test-link-shape-advice`). The production ResponseEntity redirect test remains valid and separately labelled, separate from test-only sendRedirect; no genuine post-copy body-bearing required-B coverage is claimed and no null==null header comparison is used as evidence. Production ResponseEntity redirect and licence-enabled streaming evidence is present (direct evidence), with test-only sendRedirect kept separate. Full algorithm and preserved residuals: see the final amendment at the end.

## Amendment (2026-12-25): front-page licence-Link baseline correction approved

The product owner decided on 2026-12-25 that restoring exactly one tenant-default licence `Link` on
the front page is **approved** as a narrow amendment to this spec's byte-compatibility constraint
(ADR 0120 decision 9) and to the `PageEndpointHandler`-untouched file ownership — analogous to the
approved SPARQL amendment above. The gap: the front-page HTML answer composed only
`rel="describedby"`, and that handler-composed header replaced the early `TenantFilter` header, so
the default licence `Link` that ADR 0120 decision 5 and FR-META-02 require was missing on the HTML
front page — a gap that predates this feature; the RDF answer composes no `Link` header of its own.

Approved scope: the HTML front page composes the existing `describedby` plus exactly one
tenant-default `rel="license"` (never a second license link); the RDF branch is unchanged and
retains the early `TenantFilter` default only when the actual PAGE route is correctly classified
default-facing (route classification and context-path/integration evidence verified — final
amendment at the end); the model and footer remain default
and level-independent (no template change — `frontpage.html` already renders the default licence
footer); PUBLIC and INTERNAL HTML/RDF tests are verified; this is a baseline correction of decision
5/FR-META-02, not per-level behaviour; no `ETag` or `Cache-Control` generation is added and
front-page caching remains a separate residual decision. The Goals, AC-1.1, Technical Design, File
Ownership and Test Strategy above are amended accordingly.

Implementation and test evidence verified — see the final amendment at the end. Error-dispatch evidence: ordinary in-dispatch error responses are covered by the verified algorithm and the final evidence; the literal servlet container ERROR dispatch remains **UNMEASURED** as a preserved residual. Frontpage templated/context-path equality and structural no-default evidence are verified in the final evidence. The turn-7 pre-handler classification issue on 406/error responses (PAGE/SPARQL/VOID) is resolved — see Risks and the final amendment.

## Amendment (2026-12-25): four standalone-page licence footers/models approved (decision 6)

The product owner explicitly approved **“Ja, vier pagina’s afwerken”** on 2026-12-25. This amends decisions 5, 6 and 9 for exactly `/editor`, `/events`, `/portal` and `/search`. `hierarchy.html` remains a recursive fragment of `description.html`, not a fifth standalone gap; `description.html` and `description-compact.html` are not changed by this amendment.

**Implemented mechanism.** `QueryEditorHandler`, `EventsEndpointHandler`, `PortalEndpointHandler` and `SearchEndpointHandler` now resolve the caller's licence with `LicenceResolver.licenceOf(request)` in the HTML branch and put it in the Thymeleaf model as `licence` (the key is present with a `null` value when no licence resolves), together with `texts.licenceLabel` from `InterfaceTexts.LICENCE_LABEL`. `editor.html`, `events.html`, `portal.html` and `search.html` render the established conditional footer (`th:if="${licence != null}"`). Tenant-default fallback and no-licence behaviour are preserved. The anonymous `UserContext` used for events/search/portal data queries is not used as the caller's licence level. This amendment changes no Link construction, configuration-built RDF model or cache key and adds no `ETag` or `Cache-Control` generation.

**Worker-direct evidence and current verification status.** The new `StandalonePageLicenceIntegrationTest` covers eight PUBLIC/INTERNAL/default-fallback/no-licence/override-only scenarios per page. Red-first direct JUnit Platform launcher evidence before the production edit was **14 found / 6 successful / 8 failed**: all four footer tests and all four captured-model tests failed, while all four **HTML GET** Link-baseline tests and the then-current description/hierarchy controls passed. After the edit the focused class was **14/14 green**, the affected-class direct run **158/158 green**, and the disposable HEAD-only copy's full REST module direct run **1105/1105 green** across 104 test classes (module evidence, not a reactor result). The tests capture each handler's `IContext` to prove `licence` and `texts.licenceLabel`, exercise the real tenant/authentication/licence-filter chain, pin the complete measured **HTML GET** Link lists, and check one default footer plus one `dct:license` triple on VOID. Reviewer turn 1 subsequently strengthened the hierarchy control to render a visible non-empty node with non-null licence and licenceLabel before asserting that no footer/licence appears; fresh focused, affected-class and full-module reruns after that correction again measured **14/14**, **158/158** and **1105/1105**. **Evidence boundary:** every new standalone-page Link assertion is an **HTML GET measurement only**, because the fixture forces `Accept: text/html`; **RDF and HEAD variants are outside this evidence and are not claimed measured**, and the module count does not close that limitation. Parent Maven and independent licence-footer review are now complete. Exact combined reactor counts and the turn-2 review result are recorded under **Latest combined parent verification** in the final addendum below. Those reactor results do not expand the HTML-GET-only Link evidence or close the RDF/HEAD and async/container residuals.

**Preserved Link behaviour and residuals.** The pre-edit **HTML GET** Link baseline is pinned explicitly: `/editor` and `/search` carry the early/resolved licence value only; `/events` and `/portal` carry `describedby` only when the resolved licence equals the tenant default (including PUBLIC and default-fallback callers), and `describedby` plus B for the measured override-B cases. **Evidence boundary:** the fixture forces `Accept: text/html`; RDF and HEAD variants are outside this evidence and are not claimed measured. Code inspection only: the `EventsEndpointHandler` and `PortalEndpointHandler` RDF branches compose no `describedby` Link; no RDF or HEAD response measurement is claimed. That existing default-fallback Link behaviour is **not redesigned or claimed fixed** by this footer/model amendment; any related Link concern remains separate. Async no-body completion, non-Tomcat/container mutation, literal servlet container ERROR dispatch and the other previously recorded external/async/container residuals remain unchanged.

## Amendment (2026-12-25): verified response-aware algorithm, evidence and preserved residuals (turn 11 mechanism; latest combined parent verification below)

The parent has sent the final mechanism and the final verified evidence; the pending notes of turns 6–10 are resolved here and in Risks/Technical Design. This amendment supersedes the earlier pre-commitment rewrite description (the Technical Design `LicenceLinkFilter` bullet now carries the verified algorithm).

**Verified response-aware algorithm.** `LicenceLinkFilter` (order -80) is a stateless, idempotent response wrapper installed only when an override applies, with nullable `defaultLicence`/`resolved`. It recomputes the licence from the current status and the selected handler at every commitment point while the response is uncommitted — body write/flush/close, `flushBuffer`, `sendError`, `sendRedirect`, and post-chain — normalizing only licence relations — an exact match is a no-op preserving bytes/order (tested), while a rebuild trims pieces (outer whitespace not guaranteed byte-for-byte) and keeps surviving non-licence values/relations and their surviving parameters, with parameters attached to dropped licence-only values possibly discarded/canonicalized; committed responses are guarded; `reset` drops only the cached writer/stream. Classification failures are logged WARN with request ID and exception type only and retried; normalization failures attempt best-effort rollback and log whether the original was restored or the result MAY BE PARTIAL; the post-chain skips async-started responses. `EffectiveQuery` caches the first read outcome (body or the same `IOException`) and never rereads a one-shot stream. `LicenceResolver` classifies from `HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE`: status >= 400 and redirects 301/302/303/307/308 are resolved (304 is not a redirect); successful VOID/PAGE are default-facing; SPARQL is default-facing exactly when `EffectiveQuery.isBlank`; everything else is resolved.

**Turn-11 evidence (historical increment).** Worker-reported direct JUnit Platform launcher results (DIRECT evidence, not Maven reactor proof): class counts FrontPage (20), LicencePerLevel (33), SparqlEffectiveQuery (30), EffectiveQuery (23), LicenceResolver (16), LicenceLinkFilterTest (53); suite-level direct runs route 92/92, output 83/83, REST 1088/1088. Latest route negative control: 7/8 new tests failed pre-fix while all 46 pre-existing passed. Turn-11 parent evidence (Maven, historical increment): focused reactor 352 tests, 0 failures/errors, BUILD SUCCESS at 2026-12-25T16:41:08+01:00; full offline Java 21 reactor BUILD SUCCESS at 2026-12-25T16:44:18+01:00, independently summed from 198 current TEST-*.xml headers: 1,942 tests, 0 failures, 0 errors, 16 skipped; REST 1,088/1,088 and bootstrap 383 with 9 skipped. Earlier counts (1,531 and 1,673) are historical increment counts only.

**Latest combined parent verification.** Parent Maven verification is complete: the focused reactor ran 328 tests, including `StandalonePageLicenceIntegrationTest` at **14/14**; the full offline reactor finished with **BUILD SUCCESS** — **2,063 tests, 0 failures, 0 errors, 16 skipped across 211 current reports**. `fmt:check` and `git diff --check` are green. Independent licence-footer-reviewer turn 2 reported **NO BLOCKERS/HIGH/MEDIUM**. These results do not expand the standalone-page Link evidence beyond **HTML GET**; RDF and HEAD remain unmeasured, the existing Link behaviour is unchanged, `hierarchy.html` remains a fragment, and all async/container residuals remain unchanged.

**Evidence provenance (turn 11 correction).** Required-B redirect shape cases — `malformedLicenceValueIsPreservedAndResolvedLicenceIsAddedSeparately` and both required-B repeated-`rel` cases — use pre-handle redirect injection: `performRedirectWithShape` supplies `test-link-shape`, consumed by the test interceptor's `preHandle`; they do NOT use `LinkShapeAdvice`. Only the required-null VOID cases use `performDefaultFacingNullLicenceWithShape` with the post-ResponseEntity `ResponseBodyAdvice` (`LinkShapeAdvice`, parameter `test-link-shape-advice`). The production ResponseEntity redirect test remains valid and separately labelled, separate from test-only sendRedirect. No genuine post-copy body-bearing required-B coverage is claimed, and no null==null header comparison is used as evidence.

**Preserved residuals (unchanged).** Async no-body completion UNSUPPORTED (no production async handlers); non-Tomcat response mutation UNVERIFIED; literal servlet container ERROR dispatch UNMEASURED; opacity limited to values failing the implemented structural checks; accepted valueless parameters may be canonicalized; best-effort rollback not guaranteed (normalization failures log restored or MAY BE PARTIAL); production ResponseEntity redirect evidence separate from test-only sendRedirect; front-page and SPARQL handlers emit neither `ETag` nor `Cache-Control` and their caching remains a separate residual decision; only `/.well-known/void` carries the claimed level-independent weak ETag/Cache-Control.

**Standalone-page footer/model status.** The four former /editor, /search, /events and /portal gaps are implemented by the decision-6 amendment above, which records the approval, worker-direct evidence, latest combined parent verification and preserved **HTML GET** Link baseline; RDF and HEAD variants are unmeasured. Parent Maven and independent licence-footer review are complete. `hierarchy.html` remains a fragment of `description.html`, not a fifth gap; no external/async/container residual is closed by that amendment.

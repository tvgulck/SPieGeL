# Feature 089: Accessibility checks and language fixes — jsoup structural assertions in the MockMvc tests, truthful page languages, skip links, named landmarks and scoped tables (NFR-UI-02, NFR-UI-03, ADR 0117)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/089-accessibility-design` (feature 089)

---

## Problem Statement

NFR-UI-02 obliges the HTML pages to meet WCAG 2.1 AA (a legal requirement for government sites)
with a route to WCAG 2.2 AA, and requires automated accessibility checks in the end-to-end tests.
NFR-UI-03 requires a strict Content Security Policy without inline scripts or style blocks. The
traceability matrix records both as "not assessed", and an audit of the rendered HTML confirmed
the gap with concrete defects:

- no automated accessibility check exists anywhere in the suite;
- `error.html` hardcodes `lang="nl"` while `HtmlErrorPages` renders the English problem title and
  detail with `Locale.ENGLISH` and no page language at all — the declared language and the content
  disagree (WCAG 3.1.1/3.1.2);
- `DatasetDescriptionHandler` and `SparqlEndpointHandler` hardcode `pageLang` `"nl"` for the
  dataset description and the SPARQL service description and send no `Content-Language`, deviating
  from ADR 0039; spec 078 deferred wiring negotiation there as "a separate concern";
- `?lang=` is reflected into `<html lang>` and `Content-Language` without any validation;
- no template has a skip link;
- the property tables of `description.html` and `description-compact.html` have no `scope` on
  their row headers and no `<caption>`;
- six `<nav>` landmarks across `description.html`, `description-compact.html` and `frontpage.html`
  have no accessible name;
- several templates still hardcode English chrome texts, phased per family since ADR 0102
  decision 5.

This feature is the **first implementation step**: it fixes the language declaration and the
structural defects pragmatically on the existing server-rendered templates, and it pins every fix
with jsoup structural assertions inside the existing MockMvc integration tests. Heavy
browser-based accessibility automation (axe-core on Selenium/Cypress) is explicitly deferred to a
follow-up feature with its own infrastructure decision (ADR 0117, decision 1).

## Goals

- **Every page declares the language it renders in.** The error page negotiates like any other
  page; the dataset description and the SPARQL service description negotiate instead of
  hardcoding `"nl"` and gain `Content-Language` (plus `Vary: Accept-Language` when the header
  decided), per ADR 0039.
- **`?lang=` is validated**: ill-formed tags are ignored, well-formed tags must resolve against
  the tenant's offered languages (regional fallback included); a tenant without offered languages
  accepts any well-formed tag.
- **Every HTML template offers a skip link** as the first focusable element of the body, targeting
  the `id` of its existing `<main>`; it works without JavaScript and adds no inline script or
  style.
- **Tables and landmarks are structurally understandable**: `scope="row"` and a `<caption>` on
  the property tables of both description templates; a unique accessible name on every `<nav>`.
- **All new and newly wired texts come from the existing `InterfaceTexts` bundles** (base bundle
  English, `nl` bundle Dutch per the feature 078 precedent; `fr`/`de` fall back per key until
  translated), including the error page's `Request id:`/`Licence:` chrome.
- **Every fix is pinned by automated structural checks**: a test-scoped jsoup dependency and one
  shared test helper assert the rules on the rendered HTML inside the existing MockMvc tests.
- **The remaining deferrals are explicit, not silent**: browser-based axe-core automation, the
  extraction of the two known inline executable scripts (NFR-UI-03), and the per-family rewiring
  of the remaining hardcoded English chrome are named follow-up features.

## Non-Goals

- **Browser-based accessibility automation** (axe-core on Selenium, Cypress or similar): no new
  test infrastructure, no CI changes. NFR-UI-02's "end-to-end tests include automated
  accessibility checks" is met incrementally — structural jsoup checks now, browser checks in a
  follow-up feature; the traceability matrix stays "not assessed" until then.
- **Extracting the inline executable `<script>` blocks** of `description.html` (map island) and
  `editor.html` (Comunica wiring) to external files: a separate NFR-UI-03 follow-up. This feature
  only guards them with a documented exception list so no new inline script appears unnoticed.
  The inert JSON-LD data islands are not scripts and stay as they are.
- **Rewiring the remaining hardcoded English chrome** of `collection.html`, `search.html`,
  `sparql.html`, `editor.html`, `portal.html`, `events.html` and `frontpage.html` (their handlers
  build their own models): stays phased per template family per ADR 0102 decision 5, as a named
  follow-up feature. Only the error family is wired here, because decision 2 requires it.
- **Adopting `vl-header-next`/`vl-functional-header` with `skip-to-content-id`** (the Flux route
  named in the design-system analysis): a separate design-system feature. The plain HTML skip
  link is the pragmatic phase 1.
- **Visually-hidden-until-focused styling of the skip link**: no external stylesheet exists and
  NFR-UI-03 forbids inline style blocks; the link is plainly visible in phase 1.
- **Answering invalid `?lang=` with `400`**: invalid values are ignored and negotiation continues
  (ADR 0117, decision 3).
- **Changing label selection, the cache key, the RDF answers, `ContentNegotiator`, the shared
  configuration records, the bootstrap or `application.yml`.**
- **Full WCAG 2.1 AA certification**: this feature fixes the audited defects and pins them; it
  does not claim conformance.

## User Stories

### Story 1: Read every page in the language it declares

**As a** visitor using assistive technology or a translation tool
**I want** the `lang` attribute of every page to match the language of its content
**So that** screen readers and translators pronounce and interpret the page correctly

**Acceptance criteria:**

- [ ] **AC-1.1** Given a request that prefers HTML and triggers an error page (404, 406, 500),
  when the tenant is resolved, then the error page's `<html lang>` equals the language negotiated
  by `LanguageNegotiator` for that request, the Thymeleaf `Locale` matches it, and the
  `Content-Language` header carries the same value — no more hardcoded `lang="nl"` on English
  content
- [ ] **AC-1.2** Given an error path where no tenant is resolved, then the error page falls back
  to the default language (`nl`) consistently in `lang`, `Locale` and `Content-Language`
- [ ] **AC-1.3** Given the dataset description or the SPARQL service description requested as
  HTML, when `?lang=`, `Accept-Language` or the tenant default selects a language, then the page
  renders in that language (no hardcoded `"nl"`), carries `Content-Language`, and carries `Vary:
  Accept-Language` exactly when the header decided — as ADR 0039 prescribes for every HTML
  response
- [ ] **AC-1.4** Given `?lang=` with an ill-formed value (for example `?lang=<script>` or
  `?lang=123`), then the value is ignored and the page renders in the language negotiated from
  `Accept-Language` or the tenant default; the ill-formed value never appears in `<html lang>` or
  `Content-Language`
- [ ] **AC-1.5** Given a tenant offering `nl, en, fr, de`, when `?lang=es` (well-formed but not
  offered) asks for a language, then the request falls back to header/default negotiation; when
  `?lang=nl-BE` asks for a regional tag, then it resolves to the offered base language `nl`
- [ ] **AC-1.6** Given a tenant that offers no languages, when `?lang=es`, `?lang=en` or the
  test-only `?lang=qaa` is used, then the page renders as before — every previously valid request
  stays byte-identical
- [ ] **AC-1.7** Given the error page in any negotiated language, then its chrome texts
  (`Request id:`, `Licence:`) come from the `InterfaceTexts` bundles in that language

### Story 2: Skip repeated blocks with one keystroke

**As a** keyboard or screen-reader user
**I want** a skip link as the first focusable element of every page
**So that** I can bypass repeated navigation and jump straight to the main content (WCAG 2.4.1)

**Acceptance criteria:**

- [ ] **AC-2.1** Given any HTML page of the eleven templates (including the error page), then the
  first focusable element in `<body>` is a skip link whose `href` fragment targets the `id` of
  the page's `<main>`
- [ ] **AC-2.2** Given any HTML page, then the skip link's text comes from the `InterfaceTexts`
  bundles (`skipToContent.label`) in the negotiated page language
- [ ] **AC-2.3** Given any HTML page, then the skip link works without JavaScript and the page
  contains no new inline script or inline style block (NFR-UI-03, NFR-UI-04)

### Story 3: Understand the tables and the landmarks

**As a** screen-reader user
**I want** data tables to announce their headers and purpose, and each navigation landmark to
have its own name
**So that** I can navigate by table headers and by landmark (WCAG 1.3.1)

**Acceptance criteria:**

- [ ] **AC-3.1** Given a description page with a property table (both `description.html` and
  `description-compact.html`), then every predicate `<th>` carries `scope="row"` and the table
  carries a `<caption>` whose text comes from the bundles
- [ ] **AC-3.2** Given a page with several `<nav>` landmarks (description, compact description,
  front page), then each `<nav>` carries a unique `aria-label` from the bundles, so the landmarks
  are distinguishable
- [ ] **AC-3.3** Given any HTML page, then no `<nav>` landmark lacks an accessible name

### Story 4: Keep every fix pinned by automated checks

**As a** developer changing a template or handler
**I want** the build to fail when a page loses its language declaration, skip link, landmark
names or table structure
**So that** accessibility regressions are caught by the ordinary module tests (NFR-UI-02 phase 1)

**Acceptance criteria:**

- [ ] **AC-4.1** Given the test-scoped jsoup dependency and the shared test helper, when an
  existing MockMvc test renders an HTML page, then the helper can assert: `<html lang>` present,
  well-formed and equal to `Content-Language`; skip link first in body with an existing target;
  every `<nav>` named; every data table captioned with scoped row headers; no inline executable
  `<script>` outside the documented exception list
- [ ] **AC-4.2** Given the helper wired into the existing MockMvc integration tests (language
  negotiation, page layouts, error handling, dataset description, SPARQL), when any of the rules
  of AC-4.1 is violated, then the module test suite fails
- [ ] **AC-4.3** Given the two known inline scripts (map island, Comunica editor), then they are
  listed as documented exceptions in the helper and the guard fails if a *new* inline executable
  script appears on any checked page
- [ ] **AC-4.4** Given the full pre-existing REST suite, then it is green after the feature with
  every byte-pin update deliberate and reviewed (the suite was green before the feature)

## Technical Design

- **Language validation in `LanguageNegotiator`.** `negotiate` validates the `?lang=` parameter
  before reflecting it: a tag must match a conservative BCP-47 shape (alpha primary subtag,
  alphanumeric subtags of 1–8 characters, hyphen-separated) after trim/lowercase; ill-formed
  values are ignored and negotiation continues. A well-formed value resolves against the tenant's
  offered languages — exact match, or regional fallback to an offered base language (`nl-BE` →
  `nl`); when the tenant offers no languages, any well-formed tag is accepted as today. No
  signature change: `Selection(language, byHeader)` is unchanged.
- **Error page negotiation in `HtmlErrorPages`.** `render` reads the tenant from the request
  attribute (`TenantResolver.TENANT_ATTRIBUTE`, already used for the licence), negotiates with
  `LanguageNegotiator` (default language when no tenant is present), puts `pageLang` on the model,
  uses a matching `Locale`, and sets `Content-Language` on the response. `error.html` renders
  `th:attr="lang=${pageLang}"` and takes `Request id:`/`Licence:` from the `texts` map.
- **Negotiation wiring in the two handlers.** `DatasetDescriptionHandler` and
  `SparqlEndpointHandler` replace the hardcoded `"nl"` argument of their `HtmlView.of(...)` calls
  with `languageNegotiator.negotiate(request, tenant)` — both already hold the negotiator — and
  add `Content-Language` plus conditional `Vary: Accept-Language` to the HTML response, mirroring
  the existing editor-page code in `SparqlEndpointHandler`. The short `HtmlView` overloads that
  default to `"nl"` stay for compatibility; their class documentation is updated where it becomes
  untrue.
- **Template structure.** All eleven templates get `<main id="main-content">` (or equivalent
  unique id) and a skip link `<a class="skip-link" href="#main-content">` as the first focusable
  element of `<body>`, its text via `th:block` from the `texts` map. The property tables of
  `description.html` and `description-compact.html` get `scope="row"` on the predicate `<th>` and
  a `<caption>`; the six `<nav>` elements get unique `aria-label` values. New interface texts are
  rendered through the existing `th:block` pattern so untranslated languages keep the base
  bundle's words byte-identical.
- **New bundle keys** in `interface-texts.properties` (base, English) and
  `interface-texts_nl.properties` (Dutch): `skipToContent.label`, `properties.caption`,
  `nav.lists.label`, `nav.inverseRelations.label`, `nav.distributions.label`,
  `nav.fragments.label`, `nav.frontPage.label`, `error.requestId.label` — final key names are
  fixed during implementation; `fr`/`de` fall back per key until translated. Where a handler
  builds its own model instead of using `HtmlView`'s `texts` map (the error page), the handler
  resolves the same keys through `InterfaceTexts` directly.
- **Phase-1 test helper.** One new class in `spiegel-adapter-in-rest` test sources (for example
  `HtmlStructureAsserts`) wraps jsoup: `parse(mvcResult)` plus assert methods for each rule of
  AC-4.1, with a documented exception list for the two known inline scripts. Bodies are decoded
  as UTF-8 explicitly, the pattern features 074/078 introduced. jsoup is added test-scoped to
  `spiegel-adapter-in-rest/pom.xml` — the only pom change of this feature.

## File Ownership

Files **owned** by this feature (changed during its implementation):

| File | Change |
|---|---|
| `spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest/pom.xml` | add test-scoped jsoup (only pom touched) |
| `.../endpoint/LanguageNegotiator.java` | `?lang=` validation (decision 3) |
| `.../model/exception/HtmlErrorPages.java` | negotiate page language, `pageLang` model, `Content-Language` |
| `.../endpoint/DatasetDescriptionHandler.java` | negotiated language instead of `"nl"`, `Content-Language`/`Vary` |
| `.../endpoint/SparqlEndpointHandler.java` | same for the service description branch |
| `.../endpoint/HtmlView.java` | documentation comments only where notes become untrue |
| `.../src/main/resources/templates/*.html` (all eleven) | skip link + `<main>` id; error.html also `lang` and chrome texts |
| `.../templates/description.html`, `description-compact.html` | table `scope`/`<caption>`, nav `aria-label`s |
| `.../templates/frontpage.html` | nav `aria-label` |
| `.../src/main/resources/interface-texts.properties`, `interface-texts_nl.properties` | new keys (base + `nl`) |
| `.../src/test/java/.../HtmlStructureAsserts.java` (new) | shared jsoup assertion helper |
| existing MockMvc tests (language negotiation, page layouts, error handling, dataset description, SPARQL) | wire in the helper; deliberate byte-pin updates |
| new unit tests for `LanguageNegotiator` validation and `HtmlErrorPages` language selection | new test classes |

Files **explicitly not touched** by this feature: `mkdocs.yml`, `docs/adr/README.md` (navigation
entries are a separate docs commit per repository convention), all existing ADRs and specs,
`docs/analysis/03-requirements/traceability.md` (updated only when the browser-check follow-up
lands), all other pom files, `spiegel-bootstrap`, `application.yml`, the shared configuration
records, and the templates' inline scripts (follow-up feature). `interface-texts_fr.properties`
and `interface-texts_de.properties` are optional additions, not required.

## Test Strategy

- **Red-first:** wire the helper into a few existing MockMvc tests before fixing anything, and
  demonstrate the current failures (error-page `lang` mismatch, missing skip link, unnamed
  landmarks, unscoped table headers, unvalidated `?lang=`).
- **Unit tests:** `LanguageNegotiator` validation — ill-formed tags ignored, unoffered well-formed
  tags fall back, regional fallback `nl-BE` → `nl`, tenant without languages accepts any
  well-formed tag, tenants without offered languages keeping the existing `es`/`en`/`qaa` pins and
  unoffered tags on tenants with languages falling back per AC-1.5; `HtmlErrorPages` — negotiated
  language with tenant, default language without tenant, `Content-Language` on the response.
- **Structural checks (phase 1):** the helper asserts the AC-4.1 rules on the pages rendered by
  the existing MockMvc integration tests — `LanguageNegotiationIntegrationTest`,
  `PageLayoutsIntegrationTest`, `Story4ErrorHandlingTest`, the dataset-description and
  SPARQL-editor tests — covering every template family at least once.
- **Deliberate pin updates:** adding a skip link changes every HTML response byte-wise; all
  affected byte-pins are updated in the same feature and reviewed, as feature 078 did for the
  Dutch words. Negative pins assert absence so they cannot pass vacuously.
- **Full suite green** before and after, verified with the module's test command.
- **Deferred:** browser-based axe-core checks (Selenium/Cypress) — follow-up feature with its own
  ADR; the traceability matrix row moves only then.

## Risks

| Risk | Impact | Mitigation |
|---|---|---|
| Skip link changes every HTML page byte-wise; many existing byte-pin tests break | High — large pin-update surface | Update pins deliberately in the same feature; red-first demonstration; full suite green before/after; keep the `th:block` pattern so untranslated languages stay byte-identical |
| Dataset description and SPARQL service pages visibly change language for non-Dutch `Accept-Language` visitors | Medium — intentional behavior change | Release-note it; product-owner sign-off as in feature 078; pins updated deliberately; RDF answers and cache key untouched |
| Error paths without a resolved tenant (for example early 404s) | Medium — negotiation needs the tenant attribute | Fall back to the default language when the tenant attribute is absent; `licenceOf` already handles a null tenant; unit-test both paths |
| jsoup structural checks create false confidence about WCAG conformance | Medium — legal claim risk | ADR 0117 records the deferral explicitly; no conformance claim in docs; traceability stays "not assessed" until the browser-check follow-up |
| The inline-script guard fails the build on the two known scripts | Low — build friction | Documented exception list in the helper (AC-4.3); extraction scheduled as follow-up |
| `?lang=` validation changes unoffered but well-formed tags on tenants with offered languages | Medium — intentional behaviour change (`es` falls back) | AC-1.5 prevails over the old pins; base-bundle fallback pins moved to `en`; AC-1.6 tenants without offered languages are unchanged; the alternative is isolated to `resolveOffered` |
| Skip link always visible (no stylesheet, inline styles forbidden) | Low — aesthetic | Accepted for phase 1 and recorded in ADR 0117 consequences; styling follows with a stylesheet decision |

## Implementation Order

1. **Test infrastructure first:** add test-scoped jsoup and the `HtmlStructureAsserts` helper;
   wire it into a few existing MockMvc tests and demonstrate the current failures (red).
2. **`LanguageNegotiator` validation** with unit tests (AC-1.4–AC-1.6).
3. **Error page language fix:** `HtmlErrorPages` + `error.html` + error chrome bundle keys
   (AC-1.1, AC-1.2, AC-1.7).
4. **Handler negotiation wiring:** `DatasetDescriptionHandler` and `SparqlEndpointHandler` with
   `Content-Language`/`Vary` (AC-1.3).
5. **Structural template fixes:** skip links and `<main>` ids on all eleven templates; table
   `scope`/`<caption>` on both description templates; nav `aria-label`s (AC-2.1–AC-3.3), with the
   new bundle keys (base + `nl`).
6. **Wire the helper into the remaining existing MockMvc tests** and update all affected
   byte-pins deliberately; full suite green (AC-4.1–AC-4.4).
7. **Documentation follow-through (separate commit per repository convention):** ADR 0117 to
   Accepted, this spec's status update, navigation entries in `mkdocs.yml` and
   `docs/adr/README.md` — deliberately not part of the design commit.
8. **Named follow-ups (own features/ADRs):** browser-based axe-core automation (NFR-UI-02 e2e
   checks + traceability update); inline-script extraction (NFR-UI-03); per-family rewiring of
   the remaining hardcoded English chrome (ADR 0102 decision 5); Flux `vl-header-next` adoption
   with `skip-to-content-id`.

## Integration note (feature 084)

Feature 084 (ADR 0112) already delivers the `pageLang`/`lang` portion of AC-1.1 and AC-1.2 and the bundle portion of AC-1.7, plus the localised chrome of the collection, front-page, portal, search, editor and error templates. It does **not** yet provide the matching Thymeleaf `Locale` or `Content-Language` header, so AC-1.1 and AC-1.2 are still open. The remaining criteria and the event/SPARQL template chrome are unchanged. Implement this spec against the post-084 code rather than duplicating feature 084.

## Implementation note (feature 089)

Implemented against the post-084 code on branch `feature/089-accessibility-implementation`
(`integration/084` @ `2481b9b` as the base), without repeating feature 084's delivered work. The
spec's own status stays `Draft` per repository convention; implementation status is tracked in ADR
0117 (`Accepted`). Verified with
`mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest -am`
on Java 21: **REST adapter 514 tests, 0 failures/errors/skipped** (baseline post-084: 490; +24 new
tests), Model 3 and Application 28, all green — before and after.

**Acceptance-criteria status.** AC-1.1, AC-1.2 (matching `Locale` + `Content-Language` on the error
page), AC-1.3 (dataset description and SPARQL result page negotiate + `Content-Language`/`Vary`),
AC-1.4, AC-1.5, AC-1.6 (`?lang=` validation), AC-2.1–AC-2.3 (skip links), AC-3.1–AC-3.3 (captions,
scoped row headers, named landmarks) and AC-4.1–AC-4.4 (jsoup helper wired into the existing
MockMvc tests, suite green) are met. AC-1.7 was already delivered by feature 084 and is unchanged.
Two scope readings are documented here so they are deliberate rather than silent:

- **AC-2.1 "eleven templates".** `hierarchy.html` is a `th:fragment` included into
  `description.html`, not a standalone page, so it correctly gets no skip link of its own. The ten
  page templates all carry one.
- **Event/SPARQL chrome.** Only the skip-link text the spec explicitly requires (AC-2.2) was wired
  on `events.html`/`sparql.html` (their handlers now carry a `texts` map for it); their remaining
  fixed chrome stays phased per family (ADR 0102, decision 5), as the Non-Goals state.

**Central integration decision (AC-1.5).** The original spec was internally inconsistent about `?lang=` validation:
AC-1.5 says a well-formed but unoffered tag on a tenant *with* offered languages falls back to
header/default, while the original decision 3 prose and risk table assumed the existing `?lang=es` pins
"keep passing". Those pins sit on tenants offering `nl,en,fr,de`, so AC-1.5 and the pins cannot
both hold. Central integration follows **AC-1.5 literally** (the normative criterion, and
consistent with the feature's goal of declaring only the language a page actually renders).
Consequence: `?lang=es` on such a tenant now falls back to the default instead of rendering `es`.
The affected pins were updated deliberately — the base-bundle-fallback intent moved to `en`
(offered but shipping no bundle) and explicit AC-1.4/AC-1.5 fallback tests were added. AC-1.6
(tenants *without* offered languages keep `es`/`en`/`qaa` byte-identical) is unchanged. The alternative of preserving the old pins was considered and rejected because it would declare a
language the page does not render; it remains isolated to `LanguageNegotiator.resolveOffered` plus
the updated pins should the product owner reverse this decision.

**Deliberate pin updates** (all reviewed, suite green after): the `?lang=es`→fallback pins in
`MultilingualInterfaceTextsIntegrationTest`, `InterfaceTextsPhase2IntegrationTest` and
`InterfaceTextsRemainingTemplatesIntegrationTest` (moved to `en`); the `<th>`→`<th scope="row">`
pins in `VocabularyLabelsIntegrationTest`; the `<main>`→`<main id="main-content">`+`<caption>`
baseline pins in `WithdrawnResourcesIntegrationTest`/`WithdrawnPhase3IntegrationTest`; and the
`texts`-map key set in `InterfaceTextsPhase2Test` (extended with the six feature-089 keys, whose
`fr`/`de` columns carry the base word because those bundles fall back per key until translated).

**New tests.** `LanguageNegotiatorTest` (validation, AC-1.4–1.6) and `HtmlErrorPagesTest`
(language selection + matching `Locale` via a captured context, AC-1.1/1.2); structural wiring of
`HtmlStructureAsserts` into `LanguageNegotiationIntegrationTest`, `PageLayoutsIntegrationTest`,
`MetaOpsIntegrationTest` (dataset description + error page + AC-1.3 negotiation),
`SparqlEditorIntegrationTest`, `QueryEditorIntegrationTest` (documented Comunica inline-script
exception, AC-4.3) and `MultilingualInterfaceTextsIntegrationTest` (validation + named
landmarks).

**Unchanged / not touched** (per Non-Goals and ownership): browser-based axe-core automation,
inline-script extraction, per-family rewiring of the remaining chrome, label selection, the cache
key, the RDF answers, `ContentNegotiator`, the shared configuration records, `spiegel-bootstrap`,
`application.yml`, `SecurityConfig`, the root pom, `mkdocs.yml`, `docs/adr/README.md` and
`docs/analysis/06-open-questions.md`. `fr`/`de` bundle translations of the new keys are optional
follow-ups (they fall back to the base bundle per key until then).

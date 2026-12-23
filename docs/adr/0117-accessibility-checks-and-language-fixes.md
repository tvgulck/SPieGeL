# 0117. Accessibility checks start as jsoup structural assertions in the existing MockMvc tests, and every HTML page declares its true language, offers a skip link, names its landmarks and scopes its table headers

- **Status:** Accepted (implemented in feature 089, branch `feature/089-accessibility-implementation`)
- **Date:** 2026-12-23

## Context

[NFR-UI-02](../analysis/03-requirements/non-functional.md) (Must) requires the pages to meet WCAG
2.1 AA — a legal obligation for government sites — to follow Flux's route to *silver [plus]*
(WCAG 2.2 AA), and states that **end-to-end tests include automated accessibility checks**.
[NFR-UI-03](../analysis/03-requirements/non-functional.md) (Should) requires a Content Security
Policy as strict as Flux allows, with no inline scripts and no inline style blocks. The
[traceability matrix](../analysis/03-requirements/traceability.md) today records "Accessibility
and CSP — not assessed" for `spiegel-adapter-in-rest`. A recent audit of the HTML rendering
confirmed the gap with concrete findings:

- **No automated accessibility checks exist.** No test parses the rendered HTML structurally, and
  no HTML-parsing test dependency (such as jsoup) is present in any module.
- **`error.html` hardcodes `<html lang="nl">`** while `HtmlErrorPages.render` processes the
  template with `Locale.ENGLISH` and passes no page language at all: the page declares Dutch but
  renders the English problem title and detail (WCAG 3.1.1/3.1.2 mismatch).
- **`DatasetDescriptionHandler` and `SparqlEndpointHandler` hardcode `pageLang` `"nl"`** in their
  `HtmlView.of(...)` calls for the dataset description and the SPARQL service description (the
  SPARQL *editor* page already negotiates). These HTML responses also carry no
  `Content-Language`, deviating from [ADR 0039](0039-page-language-negotiation.md) ("every HTML
  response carries `Content-Language`"). [ADR 0106](0106-dutch-interface-texts.md) and spec 078
  deliberately deferred wiring negotiation on these pages as "a separate concern".
- **`?lang=` is not validated.** `LanguageNegotiator.negotiate` trims and lowercases the raw
  parameter and returns it unchecked: any value is reflected into `<html lang>` and
  `Content-Language`, whether or not it is a well-formed language tag or offered by the tenant.
- **No skip link** exists on any of the eleven templates, although
  [the design-system analysis](../analysis/03-requirements/design-system.md) names the skip link
  as part of NFR-UI-02.
- **The property tables** of `description.html` and `description-compact.html` render predicate
  `<th>` cells without `scope` and without a `<caption>`.
- **Six `<nav>` landmarks** (four in `description.html`, one in `description-compact.html`, one in
  `frontpage.html`) carry no accessible name; no template uses `aria-label`/`aria-labelledby` at
  all, so a page with several navigation landmarks presents them indistinguishably to assistive
  technology.
- **Several templates still hardcode English chrome texts** (`search.html`, `sparql.html`,
  `editor.html`, `collection.html`, `portal.html`, `error.html`). [ADR
  0102](0102-interface-texts-phase2.md) decision 5 phased these per template family over the
  existing `InterfaceTexts` bundles; only the description family is wired today.

The audit also showed that `description.html` (map island) and `editor.html` (Comunica wiring)
contain **inline executable `<script>` blocks**, which NFR-UI-03 forbids; the JSON-LD data islands
are inert data and are not a violation. Extracting those scripts is a substantial separate change.

Four forces shape the decision. **The legal requirement is real but the tooling must be
pragmatic**: browser-driven axe-core checks (Selenium/Cypress) need infrastructure this project
does not have, and a first feature should not block on it. **The fixes must be testable with what
exists**: the module already has a rich MockMvc integration-test suite, so structural assertions
on the rendered HTML give immediate, deterministic regression protection. **The existing
mechanisms should be reused**: `LanguageNegotiator`, `InterfaceTexts` with its module-local
bundles and per-key fallback, and the `th:block` template pattern that features 072/074/078
established. **Behavior changes must be deliberate and scoped**: several findings can only be
fixed by intentionally changing rendered pages, as feature 078 did for the Dutch words.

## Decision

1. **Automated accessibility checks start as jsoup structural assertions inside the existing
   MockMvc integration tests (phase 1).** A test-scoped jsoup dependency is added to
   `spiegel-adapter-in-rest`, plus one small shared test helper that parses a mock response body
   and asserts the structural rules of this ADR: the `<html lang>` attribute is present,
   well-formed and equal to the `Content-Language` header; a skip link is the first focusable
   element of the body and its fragment target exists; every `<nav>` has an accessible name;
   every data table has a `<caption>` and its row headers carry `scope`; no inline executable
   `<script>` blocks appear outside a documented exception list. The helper is wired into the
   existing MockMvc tests rather than into a new parallel suite. **Browser-based automation
   (axe-core on Selenium or Cypress) is explicitly deferred** to a later feature with its own
   infrastructure decision; this ADR records that deferral so NFR-UI-02's end-to-end-check
   requirement is tracked as partially met, not silently dropped.
2. **Every page declares the language it actually renders in.** `HtmlErrorPages` negotiates the
   page language with the existing `LanguageNegotiator` against the request's tenant (falling
   back to the default language when no tenant is resolved on the error path), passes it to the
   template as `pageLang`, and uses a matching `Locale`; `error.html` renders
   `lang="${pageLang}"` instead of the hardcoded `nl`. The dataset description and the SPARQL
   service description negotiate like any other page — both handlers already hold a
   `LanguageNegotiator` — and their HTML responses gain `Content-Language`, plus `Vary:
   Accept-Language` when the header decided, exactly as ADR 0039 prescribes. The hardcoded
   `"nl"` overloads of `HtmlView` remain for compatibility but the two handlers stop using them.
3. **`?lang=` is validated before it is reflected.** A syntactically ill-formed tag is ignored and
   negotiation continues with `Accept-Language` and the tenant default; a well-formed tag must
   resolve against the tenant's offered languages (exact match, or a regional tag falling back to
   its offered base language, `nl-BE` → `nl`); a tenant that offers no languages accepts any
   well-formed tag, so tenants without offered languages keep pins such as `?lang=es`, `?lang=en`
   and the test-only `qaa` bundle. On a tenant with offered languages, an unoffered tag falls back
   to header/default negotiation (AC-1.5); this intentionally changes the earlier `?lang=es` pins.
   Rejecting the request with `400` was considered and rejected: ignoring the invalid value adds no
   new error surface.
4. **The structural fixes are plain server-rendered HTML.** Every template gets a skip link as
   the first focusable element of `<body>`, targeting an `id` on its existing `<main>`; the
   property tables of both description templates get `scope="row"` on the predicate `<th>` and a
   `<caption>`; every `<nav>` landmark gets a unique `aria-label`. All new texts — skip link,
   caption, landmark names, and the error page's `Request id:`/`Licence:` chrome — become
   `InterfaceTexts` keys in the existing module-local bundles, shipped in the base bundle
   (English) and the `nl` bundle (Dutch, per the feature 078 precedent); `fr`/`de` fall back per
   key until translated. The skip link is a plain anchor: it works without JavaScript (NFR-UI-04)
   and adds no inline script or style (NFR-UI-03).
5. **The remaining hardcoded English chrome of the other template families stays phased per
   family**, as ADR 0102 decision 5 decided: their handlers build their own models, and rewiring
   them is a named follow-up feature. This feature takes the error family (required for
   decision 2) and introduces every *new* text through the bundles, proving the pattern on the
   remaining templates where it already touches them.
6. **The inline executable scripts of `description.html` and `editor.html` are a recorded NFR-UI-03
   follow-up**, not part of this feature. The phase-1 jsoup helper guards them with a documented
   exception list so no *new* inline script can appear unnoticed; extracting the existing two to
   external files is scheduled separately.

## Consequences

- **The regression guard exists and runs with the ordinary module tests.** Structural
  accessibility and language-declaration errors fail the build from day one, without any new
  runtime infrastructure. Full WCAG coverage still needs the deferred browser-based checks; the
  jsoup assertions are necessary but not sufficient, and the traceability matrix should only move
  from "not assessed" once that follow-up lands.
- **Several pages change visibly and intentionally.** The dataset description and SPARQL service
  description now follow the negotiated language instead of always rendering Dutch — visitors
  with a non-Dutch `Accept-Language` see a different page than before. The error page declares
  and renders one consistent language. Every HTML page gains a skip link, table captions and
  landmark names, so byte-pin tests across the suite need deliberate updates, as feature 078 did
  for the Dutch words.
- **The skip link is visible without focus styling in phase 1.** No external stylesheet exists
  and NFR-UI-03 forbids inline style blocks, so the visually-hidden-until-focused pattern waits
  for a stylesheet decision; a plain always-available skip link already satisfies the bypass-
  blocks requirement.
- **Invalid `?lang=` values are silently ignored** rather than answered with `400`; clients that
  sent garbage keep working and simply get the negotiated default page.
- **Two known NFR-UI-03 violations remain** (the inline scripts of the map island and the Comunica
  editor) until their own follow-up feature; they are now guarded and listed instead of invisible.

## Integration amendment (feature 084)

Feature 084 (ADR 0112) has since implemented part of decisions 2 and 5: the error page now negotiates `pageLang`, renders the `lang` attribute from it and resolves `Request id:`/`Licence:` through the bundles; the collection, front-page, portal, search, editor and error chrome is localised as well. The error renderer still uses `Locale.ENGLISH` and does not set `Content-Language`, so AC-1.1 and AC-1.2 remain open. The dataset-description and SPARQL hardcoded `nl`, `?lang=` validation, skip links, table/landmark structure, jsoup checks, and the event/SPARQL template chrome also remain open. A future implementation must start from the post-084 code and must not repeat the work already delivered there.

## Implementation note (feature 089)

Feature 089 implemented the remaining scope against the post-084 code, without repeating feature
084's work. What landed, per decision:

- **Decision 1 (jsoup checks).** A test-scoped jsoup dependency was added to
  `spiegel-adapter-in-rest/pom.xml` (the only pom touched) and one shared helper,
  `HtmlStructureAsserts`, now asserts the structural rules inside the existing MockMvc tests
  (language negotiation, page layouts, error handling, dataset description, SPARQL editor and
  query editor). The two known inline scripts (map island, Comunica wiring) are a documented
  exception list recognised by a content marker; the guard fails on any *new* inline executable
  script. Browser-based axe-core automation remains a deferred follow-up.
- **Decision 2 (truthful language).** `HtmlErrorPages` now processes the error template with a
  `Locale` matching the negotiated `pageLang` and sets `Content-Language` (plus `Vary:
  Accept-Language` when the header decided); feature 084 had already delivered `pageLang`/`lang`.
  `DatasetDescriptionHandler` and `SparqlEndpointHandler` replaced their hardcoded `"nl"` with
  `languageNegotiator.negotiate(request, tenant)` and gained `Content-Language` plus conditional
  `Vary: Accept-Language`, mirroring the editor page. Label selection, the cache key and the RDF
  answers are unchanged.
- **Decision 3 (`?lang=` validation).** Implemented as written in AC-1.4–AC-1.6: ill-formed tags
  are ignored, well-formed tags must resolve against the tenant's offered languages (exact or
  regional fallback `nl-BE` → `nl`), and a tenant without offered languages accepts any well-formed
  tag. **Central integration decision (AC-1.5):** the pre-existing `?lang=es` pins in the feature 078/084 suites sit on
  tenants that *do* offer languages (`nl,en,fr,de`), so under AC-1.5 they now fall back to the
  default instead of rendering `es`. The original risk table's assumption that "existing es/en/qaa pins keep
  passing" holds only for tenants *without* offered languages (AC-1.6), which is unchanged. The
  affected pins were updated deliberately: the base-bundle-fallback intent moved to `en` (offered
  but shipping no bundle), and explicit AC-1.4/AC-1.5 fallback tests were added. The alternative of preserving the old pins was considered and rejected because it would declare a
  language the page does not render; it remains isolated to `LanguageNegotiator.resolveOffered` and
  the updated pins should the product owner reverse this decision.
- **Decision 4 (structural fixes).** All ten *page* templates gained a skip link as the first
  focusable element of `<body>` targeting `<main id="main-content">`; the property tables of
  `description.html`/`description-compact.html` gained `scope="row"` and a `<caption>`; the six
  `<nav>` landmarks gained unique `aria-label`s. New texts (`skipToContent.label`,
  `properties.caption`, `nav.*.label`) ship in the base bundle (English) and the `nl` bundle
  (Dutch); `fr`/`de` fall back per key until translated. **Scope note:** `hierarchy.html` is a
  `th:fragment` included into `description.html`, not a standalone page, so it correctly gets no
  skip link of its own — the spec's "eleven templates" counts ten pages plus this fragment. The
  event/SPARQL templates received only the skip-link text the spec explicitly requires (AC-2.2);
  their remaining fixed chrome stays phased per family (ADR 0102, decision 5).

All affected byte-pins were updated deliberately in the same feature; the full module suite is
green before and after (see the spec's implementation note for the exact counts and the pin list).

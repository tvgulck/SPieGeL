# Feature 096: SPARQL editor island — a self-built, progressively enhanced editor on a pinned self-hosted library, strict CSP, keyboard-safe (FR-SPARQL-03, FR-SPARQL-04, NFR-UI-02, NFR-UI-03, NFR-UI-04, open question 37; ADR 0124)

**Status:** Draft (per repository convention; phase 1 implemented — see the implementation note at the end)
**Created:** 2026-12-23
**Branch:** `feature/096-sparql-editor-design` (design); `feature/096-sparql-editor-island` (phase 1 implementation)
**Library spike:** [completed report](../../analysis/04-landscape/sparql-editor-library-spike.md) — CodeMirror 6 conditional GO; pinned YASQE NO-GO

---

## Problem Statement

FR-SPARQL-03 wants people to write, run and share queries in the browser — an editor, results as a table with clickable IRIs, a URL per query, insertable `PREFIX` lines — and FR-SPARQL-04 wants example queries as `.rq` files that open in the editor through their URL. [Open question 37](../../analysis/06-open-questions.md#front-end) asked for the central choice: adopt, fork or build the editor, with `@sib-swiss/sparql-editor` (MIT) as the candidate. [ADR 0124](../../adr/0124-sparql-editor-island-design.md) proposes the answer: **self-build as an island on a pinned, self-hosted editor library; do not adopt or fork the SIB component** (Status: Accepted, 2026-12-24; phase 1 implemented). The [completed library spike](../../analysis/04-landscape/sparql-editor-library-spike.md) supplies measurements, not product acceptance: CodeMirror 6 is conditional GO with an explicit CSP-mitigation choice still open, and pinned YASQE is NO-GO.

Today the `/sparql` page ([ADR 0041](../../adr/0041-the-sparql-editor-is-server-rendered-html-on-the-sparql-endpoint.md)) is fully server-rendered with CSP `default-src 'self'` — no scripts, no syntax highlighting, no island. The opt-in `/editor` page ([ADR 0079](../../adr/0079-comunica-editor.md), [ADR 0083](../../adr/0083-comunica-phase4.md)) carries an inline wiring script and `'unsafe-inline'` in its CSP, a recorded NFR-UI-03 deviation that [ADR 0117](../../adr/0117-accessibility-checks-and-language-fixes.md), decision 6, scheduled as a follow-up. NFR-UI-03 forbids inline scripts and inline style blocks; NFR-UI-02 requires WCAG 2.1 AA keyboard operation — a code editor's Tab-to-indent is the exact keyboard-trap risk the Flux team raised; NFR-UI-04 requires the page to stay readable and usable without JavaScript, with scripts only adding interaction.

**This spec designs only; it implements nothing.** It records the island architecture, acceptance criteria, test strategy, file ownership, the completed library spike and the explicit remaining product choices for the later implementation feature. It was originally written against `integration/093`; feature 089 ([ADR 0117](../../adr/0117-accessibility-checks-and-language-fixes.md), spec 089) has since landed, so implementation must start from the current post-089 mainline and revalidate RP-1 to RP-12 below.

## Should This Be Built Now? (assessment against open question 37)

**Recommendation: the design and library spike are complete; build phase 1 only after ADR 0124 is accepted and the remaining product choices — including CSP mitigation — are explicit, starting from the post-089 code.**

- **Open question 37 is the gate, and this design proposes the answer.** Once ADR 0124 is accepted, the adopt/fork/build question is settled: self-build, phased. Implementation remains a separate feature.
- **The need is real but not urgent.** The server-rendered `/sparql` editor already satisfies FR-SPARQL-03/04 functionally (write, run, share, prefixes, examples, results). The island adds syntax highlighting, prefix insertion and example filling as interaction — valuable, but an enhancement, not a blocker.
- **Feature 089 has landed.** Implementation must re-base on its skip-link, language-negotiation and jsoup-guard work, revalidating RP-1 to RP-6 for feature 089 and RP-7 to RP-12 for the spike below; it must not repeat that feature.
- **The library spike has run.** The [report](../../analysis/04-landscape/sparql-editor-library-spike.md) records CodeMirror 6 as conditional GO with three measured CSP mitigations and pinned YASQE as NO-GO. The mitigation choice and RP-7 to RP-12 remain open; Safari, real screen readers and axe-core inside the shadow root are explicitly unverified.
- **Trigger to build:** acceptance of ADR 0124 + explicit decisions on the remaining Open Choices, including CSP mitigation. Feature 089 and the spike are complete. Phase 2 (Comunica engine on the island, VoID autocomplete) is gated separately on the polite fetch of ADR 0025 decision 4 and a rate-limit assessment (NFR-OPS-08).

## Goals

- **A SPieGeL-owned editor island** on the `/sparql` page: syntax highlighting, `PREFIX`-line insertion and example filling as progressive enhancement (ADR 0124, decisions 1–2); the no-JavaScript form stays byte-identical in behaviour (NFR-UI-04).
- **Strict CSP everywhere** (NFR-UI-03): the island script is an external file from SPieGeL's own host; no inline executable script and no inline style block on either editor page; `'unsafe-inline'` leaves the `/editor` policy when its wiring script moves into the island script (ADR 0124, decision 7; delivers the `editor.html` half of ADR 0117 decision 6).
- **Results stay server-rendered** (ADR 0124, decision 3): query policy check, time-out, result ceiling, streaming decision and shareable URL unchanged.
- **Keyboard and screen-reader operation designed in** (NFR-UI-02): a documented Esc-then-Tab escape hatch (WCAG 2.1.2), labelled textarea, `aria-live` status, all chrome texts from the `InterfaceTexts` bundles.
- **Prefixes and examples from the page model** (ADR 0124, decision 5): no extra browser→`/sparql` metadata fetches in phase 1; examples are not published as SHACL (FR-SPARQL-04 stands).
- **A pinned, self-hosted script** (ADR 0124, decision 6): vendored classpath file through the existing `static` endpoint kind (recommended) or a webjar; no CDN.
- **Every fix pinned by automated checks**: the existing MockMvc suite plus the jsoup structural helper of feature 089 guard markup, CSP headers and the inline-script exception list.

## Non-Goals

- **No implementation in this feature.** This commit adds only this spec and ADR 0124; the File Ownership section describes the *later* implementation feature.
- **Adopting or forking `@sib-swiss/sparql-editor`**: rejected in ADR 0124 decision 1; not a spike candidate.
- **Client-side query execution on `/sparql`** in phase 1: results stay server-rendered; browser-side execution belongs to the federated `/editor` page and its own phases (ADR 0025).
- **VoID-driven autocompletion**: deferred to phase 2, gated on the polite fetch (ADR 0025 decision 4) and a rate-limit assessment (NFR-OPS-08, OQ 37's load concern).
- **Publishing example queries as SHACL `sh:SPARQLExecutable`**: rejected; FR-SPARQL-04 and ADR 0011 decision 5 keep examples as `.rq` files checked when run.
- **The map island of `description.html`**: the other half of ADR 0117 decision 6 stays that follow-up feature's own scope.
- **Browser-based axe-core automation**: stays deferred per ADR 0117 decision 1; no new test infrastructure in this feature.
- **Flux web-component adoption** (`vl-rich-data-table` rendering of results, Lit component with own prefix): the design-system analysis's target picture; phase 1 keeps the existing server-rendered table and plain markup. A later design-system feature may restyle the island as a Flux-convention component.
- **No changes in this commit** to `mkdocs.yml`, `docs/adr/README.md`, existing ADRs and specs, `docs/analysis/03-requirements/traceability.md`, `docs/analysis/06-open-questions.md`, POMs, `application.yml` or templates (repository convention: navigation and analysis updates land with the implementing feature).

## Users and Context

- **Visitors** writing and running queries on a domain's `/sparql` page, with or without JavaScript, with keyboard only or with a screen reader; they get syntax highlighting and one-click prefixes and examples as enhancement, and the same working form without it.
- **Visitors of the federated `/editor` page** (tenants that opt in): the same island script replaces today's inline wiring, removing the `'unsafe-inline'` CSP deviation.
- **Maintainers** of tenants: no new configuration in phase 1; the pin update is a deliberate change like any dependency.
- **The feature 089 implementation** (parallel): shares templates, handler and test helper; the revalidation points below are the coordination surface.

## User Stories

### Story 1: The page works without JavaScript, exactly as today

**As a** visitor without JavaScript (or with a script-blocking CSP)
**I want** the `/sparql` form, prefix list, example links and results table to keep working
**So that** the editor remains usable for everyone (NFR-UI-04)

**Acceptance criteria:**

- [ ] **AC-1.1** Given a request for `/sparql` as HTML without a query, then the response contains the server-rendered form (textarea pre-filled with the first example query or the fixed default), the prefix list and the example links — byte-identical to before feature 096 except the deliberate additions of AC-2.1
- [ ] **AC-1.2** Given a no-JavaScript submission of the form (`GET /sparql?query=…` with `Accept: text/html`), then the answer is the editor page with the results appended as a table with clickable IRIs (SELECT) or the boolean (ASK), exactly as ADR 0041 prescribes
- [ ] **AC-1.3** Given any editor page, then every example link opens its query through its URL (`/sparql?query=…`) without any script
- [ ] **AC-1.4** Given a protocol client without an `Accept` header asking for HTML, then the SPARQL JSON default is unchanged (ADR 0041)

### Story 2: With JavaScript, the textarea becomes a real editor

**As a** visitor writing a query
**I want** syntax highlighting, one-click insertion of the tenant's `PREFIX` lines, and example filling without a page reload
**So that** writing correct SPARQL is faster and less error-prone (FR-SPARQL-03, FR-SPARQL-04)

**Acceptance criteria:**

- [ ] **AC-2.1** Given the `/sparql` page rendered as HTML, then it references exactly one external island script from SPieGeL's own host (a pinned, versioned URL), and no inline executable `<script>` block
- [ ] **AC-2.2** Given the island script loaded, when the visitor edits the query, then the textarea is upgraded to a code editor with SPARQL syntax highlighting while the underlying form control keeps its value, so submission still works *(scope: the `/sparql` page; the `/editor` textarea stays a plain textarea in phase 1 — the decision-10 reading recorded in the implementation note)*
- [ ] **AC-2.3** Given the tenant configures prefixes, when the visitor activates the prefix control, then the tenant's `PREFIX` lines (from the server-rendered model, AC-6.1) are inserted into the editor
- [ ] **AC-2.4** Given the tenant configures example queries, when the visitor chooses one, then the editor fills with that example's SPARQL from the page's JSON data block without a page reload; the server-rendered links of AC-1.3 remain as the no-JavaScript path
- [ ] **AC-2.5** Given the island script fails to load (offline, blocked), then the page degrades to the Story-1 behaviour with no broken controls

### Story 3: The CSP stays strict and the `/editor` deviation disappears

**As a** security officer
**I want** no inline scripts and no inline style blocks on either editor page
**So that** NFR-UI-03 holds and the recorded `/editor` deviation is resolved

**Acceptance criteria:**

- [ ] **AC-3.1** Given the `/sparql` HTML page, then its `Content-Security-Policy` is `default-src 'self'` plus at most `script-src 'self'` (and the directives the page already needs) — no `'unsafe-inline'` in any directive
- [ ] **AC-3.2** Given the `/editor` page of a tenant that enables `query-editor`, then its wiring script is the external island script, its CSP no longer contains `'unsafe-inline'`, and the Comunica script host allowed by the policy still follows the configured `script-url`/pinned CDN host (ADR 0083)
- [ ] **AC-3.3** Given any editor page, then the jsoup structural helper of feature 089 finds no inline executable `<script>` outside its documented exception list, and the `editor.html` entry is removed from that list in the same feature
- [ ] **AC-3.4** Given the island's editor library, then it injects no inline style blocks at run time under the page's CSP (verified in the library spike and re-verified in the implementation's browser check)
- [ ] **AC-3.5** Given the JSON data blocks (sources, examples, prefixes), then they remain inert `<script type="application/json">` data islands with the existing `escapeJson` escaping (literal `<` and `>` leave the data block as unicode escapes \u003C/\u003E), not executable scripts

### Story 4: A keyboard user can operate and leave the editor

**As a** keyboard-only user
**I want** a documented way to move focus into and out of the code editor
**So that** the editor never traps focus (WCAG 2.1.2, NFR-UI-02)

**Acceptance criteria:**

- [ ] **AC-4.1** Given the island editor focused, when the visitor presses Esc then Tab (or Shift+Tab), then focus leaves the editor to the next (previous) focusable element; the page documents this escape hatch next to the editor
- [ ] **AC-4.2** Given the editor page, then every control (run button, prefix insertion, example choices) is reachable and operable by keyboard alone
- [ ] **AC-4.3** Given the escape-hatch help text, then it comes from the `InterfaceTexts` bundles in the negotiated page language

### Story 5: A screen-reader user understands the editor and its status

**As a** screen-reader user
**I want** the editor labelled, the instructions associated, and run status announced
**So that** the island is usable with assistive technology (NFR-UI-02)

**Acceptance criteria:**

- [ ] **AC-5.1** Given the editor page, then the code editor's focusable element carries an accessible name from the `InterfaceTexts` bundles, associated with the visible query label
- [ ] **AC-5.2** Given a query run on the `/editor` page, then the status and result count are announced through the existing `aria-live="polite"` results region
- [ ] **AC-5.3** Given any editor page, then `<html lang>` and `Content-Language` carry the negotiated page language (post-089 behaviour, RP-2) and all island chrome texts resolve through the bundles (base English, `nl` Dutch; `fr`/`de` fall back per key)

### Story 6: Prefixes and examples come from the page, not from extra endpoint load

**As a** operations engineer guarding the endpoint
**I want** the island to cause no extra browser→`/sparql` metadata requests in phase 1
**So that** the rate limits (NFR-OPS-08) and the load concern of open question 37 are not worsened

**Acceptance criteria:**

- [ ] **AC-6.1** Given the `/sparql` page, then the prefixes and the example queries are present in the server-rendered model (the `PREFIX` lines list and a JSON data block built like `QueryEditorHandler.examplesJson`), and the island reads them from there
- [ ] **AC-6.2** Given the island loaded on `/sparql`, then it issues no fetch to the service description or to `/sparql` for prefixes, examples or autocomplete in phase 1
- [ ] **AC-6.3** Given the example queries, then they remain `.rq` files under version control, verified against the store by the opt-in build of ADR 0061, and are not published as SHACL

### Story 7: Running a query keeps the server-side contract

**As a** visitor sharing a query URL
**I want** the run to keep the query policy check, time-out, result ceiling and shareable URL
**So that** behaviour and security are unchanged (ADR 0011, ADR 0041)

**Acceptance criteria:**

- [ ] **AC-7.1** Given a query submitted from the island editor, then it reaches `/sparql` as a normal request and is checked against the query policy before running; a violation is the same `400` problem as today
- [ ] **AC-7.2** Given a SELECT or ASK run with `Accept: text/html`, then the results render server-side as today's table with clickable IRIs (or boolean); the streaming path of feature 081 keeps skipping HTML
- [ ] **AC-7.3** Given a run query, then its URL (`/sparql?query=…`) opens the same query in the editor, with or without JavaScript

### Story 8: Tenants that change nothing are unaffected

**As a** maintainer of existing tenants
**I want** no new required configuration and no behaviour change outside the two editor pages
**So that** every existing tenant keeps working (insertion-position rule, byte-compatibility)

**Acceptance criteria:**

- [ ] **AC-8.1** Given any tenant configuration valid today, then it stays valid; phase 1 adds no required setting and appends no component to the configuration records
- [ ] **AC-8.2** Given pages other than `/sparql` and `/editor`, then their responses are byte-identical to before feature 096 (post-089 baseline)
- [ ] **AC-8.3** Given a tenant that does not enable `query-editor`, then `/editor` still answers 404 and nothing else changes

## Technical Design

- **Island script (new).** One external, version-pinned JavaScript file, vendored on the classpath (recommended) and served from SPieGeL's own host — through the existing `static` endpoint kind (classpath-first, immutable caching per ADR 0017/0031) or a dedicated fixed route registered next to `/editor` in `EndpointRouteRegistrar`; a webjar is the alternative (product choice 3). The script upgrades the `/sparql` textarea (syntax highlighting via the spiked library), wires the prefix-insertion control and the example filling, and — on `/editor` — replaces today's inline wiring script (example filling, Comunica run, results rendering into the existing `aria-live` region). It reads its data from inert JSON data blocks and the rendered markup; it contains no inline styles and injects none (AC-3.4).
- **Library spike (completed; mitigation gate remains).** The [report](../../analysis/04-landscape/sparql-editor-library-spike.md) records CodeMirror 6 as **conditional GO** with three measured CSP mitigations — shadow root preferred, per-response nonce or pinned SHA-256 hash — and pinned YASQE as **NO-GO**. The strict policy without mitigation failed. Before any pin, the product owner must choose the mitigation and record any necessary NFR-UI-03/spec wording amendment; the implementation must then reverify RP-7 to RP-12 on the real post-089 templates. Safari, real screen readers and axe-core inside the shadow root remain unverified.
- **Handler model additions.** `SparqlEndpointHandler.editorModel` gains the island data: the pinned script URL, the prefixes as a JSON data block (alongside the existing rendered `PREFIX` lines), and the examples as a JSON data block (the `QueryEditorHandler.examplesJson` pattern, escaping included). `QueryEditorHandler` drops its inline wiring script and references the island script instead; its CSP loses `'unsafe-inline'` (AC-3.2). Both handlers keep the negotiated `pageLang` wiring exactly as feature 089 delivers it (RP-2).
- **Templates.** `sparql.html` gains the island mount markup: the external script reference, the prefix-insertion control, the JSON data blocks and the escape-hatch help text, all texts via `th:block` from the `texts` map. `editor.html` loses its inline `<script>` and gains the same external reference. Both templates are re-based on the post-089 markup (skip link, `<main>` id — RP-1).
- **Interface texts.** New bundle keys for the island chrome (prefix-insert label, escape-hatch help, editor accessible name) in `interface-texts.properties` (base) and `interface-texts_nl.properties`, coordinated with feature 089's new keys (RP-4); `fr`/`de` fall back per key.
- **CSP.** `/sparql`: `default-src 'self'; script-src 'self'` (plus existing directives). `/editor`: `default-src 'self'; script-src 'self' https://<communicaHost>; connect-src 'self' https:; img-src 'self'` — `'unsafe-inline'` removed; the Comunica host still derives from the effective script URL (ADR 0083).
- **Unchanged by design:** `QueryPolicy`, the streaming path, `ContentNegotiator`, `LanguageNegotiator`, the configuration records (no new settings in phase 1), the example-query loading and verification (ADR 0061), all other templates, all other POMs. **No new Maven dependency** in the recommended (vendored-file) variant.

## File Ownership

Files **owned** by the later implementation feature (changed during its implementation; paths relative to `spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest` unless noted):

| File | Change |
|---|---|
| `.../src/main/resources/templates/sparql.html` | island mount markup, external script ref, prefix control, JSON data blocks, help text (re-based post-089, RP-1) |
| `.../src/main/resources/templates/editor.html` | inline wiring script removed; external island script ref (re-based post-089, RP-1, RP-6) |
| `.../endpoint/SparqlEndpointHandler.java` | island model additions (script URL, prefixes/examples JSON); CSP `script-src 'self'` (post-089 version, RP-2) |
| `.../endpoint/QueryEditorHandler.java` | inline script out of the model/template contract; CSP without `'unsafe-inline'` (AC-3.2) |
| `.../endpoint/EndpointRouteRegistrar.java` | only if the island script gets a dedicated fixed route; unchanged when served via a `static` endpoint |
| `.../src/main/resources/` island script + pinned library file (new) | the vendored, version-pinned assets (recommended variant) |
| `.../src/main/resources/interface-texts.properties`, `interface-texts_nl.properties` | new island chrome keys (RP-4) |
| `.../src/test/java/.../SparqlEditorIntegrationTest.java` | AC-1, AC-2.1, AC-3.1, AC-6, AC-7 assertions; deliberate pin updates (RP-5) |
| `.../src/test/java/.../QueryEditorIntegrationTest.java` | AC-3.2, AC-3.3, Story 5 assertions; deliberate pin updates |
| `.../src/test/java/.../EditorIslandIntegrationTest.java` (new) | island markup, JSON data blocks, escaping, CSP headers, no-inline-script guard (AC-3.3) |
| feature 089's `HtmlStructureAsserts` helper + exception list | `editor.html` entry removed; no new exceptions added (RP-3) |
| `spiegel-bootstrap` POM or `spiegel-adapter-in-rest/pom.xml` | **only** in the webjar variant (product choice 3); the vendored variant touches no POM |

Files **explicitly not touched** by the implementation feature: `mkdocs.yml`, `docs/adr/README.md` (navigation entries are a separate docs commit per repository convention), all existing ADRs and specs except the status fields of ADR 0124 and this spec when the feature lands, `docs/analysis/03-requirements/traceability.md` and `docs/analysis/06-open-questions.md` (updated only when the feature lands and question 37 is answered), `application.yml`, `TenantConfiguration`/`TenantProperties` and the other shared configuration records, `QueryPolicy`, `LanguageNegotiator`, `ContentNegotiator`, the streaming code, all templates other than `sparql.html`/`editor.html`, and all POMs in the vendored variant.

## Test Strategy

- **Library spike evidence (completed):** the [report](../../analysis/04-landscape/sparql-editor-library-spike.md) measured strict-CSP behaviour, Esc-then-Tab and bundle size in Chrome 147 and Firefox 162. It records CodeMirror 6 as conditional GO with three mitigations and pinned YASQE as NO-GO. Before any pin, choose the mitigation explicitly; repeat the browser measurements on the real post-089 templates under RP-7 to RP-12 rather than treating the spike pages as production verification.
- **Red-first:** wire the new integration tests before the island exists and demonstrate the current state (no external script reference, inline script present on `/editor`, `'unsafe-inline'` in its CSP).
- **Server-side MockMvc tests (existing pattern):** `SparqlEditorIntegrationTest` and `QueryEditorIntegrationTest` extended for Stories 1–3 and 5–8 — external script URL present and pinned, no inline executable script (via the post-089 jsoup helper, RP-3), exact CSP headers, JSON data blocks well-formed and escaped (AC-3.5), no-JS form behaviour byte-compatible (AC-1.1–1.4), 404 on `/editor` for disabled tenants (AC-8.3), HEAD Content-Length unchanged.
- **Unit tests (new):** the island model building — prefixes/examples JSON escaping (`<`, `>`, quotes, newlines), the CSP string construction for both pages, the pinned-URL derivation.
- **Structural checks:** the feature 089 jsoup helper wired into the editor-page tests; the exception list shrinks by the `editor.html` entry in the same feature (AC-3.3, RP-3).
- **Browser check (manual, documented):** with the island loaded — syntax highlighting works, prefix insertion fills the editor, example filling works without reload, Esc-then-Tab leaves the editor, status is announced; with the script blocked — Story-1 behaviour. Browser-based axe-core automation stays deferred (ADR 0117 decision 1).
- **Deliberate pin updates:** every byte-pin change on the two editor pages is updated in the same feature on top of the post-089 pins (RP-5) and reviewed; negative pins assert absence so they cannot pass vacuously.
- **Full suite green** before and after, verified with the module's test command; the opt-in example verification of ADR 0061 is unaffected (AC-6.3).

## Risks

| Risk | Impact | Mitigation |
|---|---|---|
| The chosen CSP mitigation fails on the real templates | High — NFR-UI-03 conflict | The spike measured three mitigations; choose one explicitly and reverify RP-7 to RP-12. No mitigation and pinned YASQE are NO-GO. If no measured mitigation works, limit phase 1 to the `/editor` inline-script extraction with a hand-written minimal editor wrapper |
| Collision with feature 089 on the same templates/handler | High — merge conflicts, duplicated work | Implementation starts post-089; RP-1 to RP-6 re-checked; scope of `editor.html` coordinated (RP-6) |
| Keyboard trap ships despite the design | High — WCAG 2.1.2 legal exposure | Esc-then-Tab is an acceptance criterion (AC-4.1) with a manual browser check; the Flux team's concern is named in the spike gate |
| Pinned bundle is large and slows the editor pages | Medium — performance | Bundle size is a spike criterion; the script loads only on the two editor pages; immutable caching via the `static` endpoint kind |
| Vendored file drifts from its upstream version | Medium — supply chain | The pin is versioned in the file path and updated deliberately, like the Comunica pin (ADR 0079/0083); the license notice travels with the file |
| Island JS regressions escape server-side tests | Medium — no browser automation exists | Documented manual browser check per release; browser automation stays a named follow-up (ADR 0117 decision 1) |
| Scope creep into autocomplete or client-side execution | Medium — endpoint load, policy bypass | Non-goals and phase gates (Story 6, phase 2) keep phase 1 free of extra endpoint traffic and browser-side execution on `/sparql` |

## Implementation Order

1. **Phase 0 (completed):** ADR 0124 (Proposed) and this spec (Draft) record the design; no production code was added.
2. **Library spike (completed):** the [report](../../analysis/04-landscape/sparql-editor-library-spike.md) records CodeMirror 6 as conditional GO with three CSP mitigations and pinned YASQE as NO-GO. Feature 089 has also landed.
3. **Phase 1 — the island (gated):** after ADR 0124 acceptance and explicit decisions on the Open Choices, including CSP mitigation; revalidate RP-1 to RP-12 against the current post-089 code, vendor and pin the library, build the `/sparql` island (Stories 1–8) and the `/editor` inline-script extraction (AC-3.2, AC-3.3), and run the Test Strategy.
4. **Phase 2 (separate feature, own spike):** the Comunica engine on the same island for `/editor` (ADR 0025 decision 3), gated on the polite fetch of ADR 0025 decision 4; VoID autocomplete only after a rate-limit assessment (NFR-OPS-08).
5. **Landing:** when a phase ships, update the status fields of ADR 0124 and this spec, the traceability entries for FR-SPARQL-03/04 and NFR-UI-02/03/04, and open question 37, plus the docs navigation — each as its own commit per repository convention.

## Revalidation Points (post-089 code)

The implementation must re-check each point against the post-089 mainline before writing code (ADR 0124, decision 9):

- **RP-1 Templates:** `sparql.html`/`editor.html` carry feature 089's skip link and `<main>` id; island mount points and label wiring re-base on that markup.
- **RP-2 Handler language:** `SparqlEndpointHandler` negotiates `pageLang` with `Content-Language`/`Vary` instead of hardcoded `"nl"`; the island model carries the negotiated language.
- **RP-3 Exception list:** the jsoup helper's inline-script exception list loses the `editor.html` entry in the same feature; no new exceptions.
- **RP-4 Bundle keys:** island chrome keys are coordinated with feature 089's new `InterfaceTexts` keys.
- **RP-5 Byte-pins:** all pin updates layer on the post-089 pins.
- **RP-6 Scope:** the `editor.html` inline-script extraction is claimed here as phase 1; feature 089's own follow-up must not implement the same change.
- **RP-7 CSP mitigation:** reverify the chosen shadow-root, nonce or hash mitigation on the real templates: zero `securitypolicyviolation` events, visible highlighting and working Esc-then-Tab. Recompute a hash on every library update; treat a nonced style as allowed-but-monitored rather than adding an inline-script exception.
- **RP-8 Shadow DOM:** if chosen, verify axe-core inside the shadow root, accessible name/description across the boundary, focus order and the jsoup checks on the host markup. These were not measured in the spike.
- **RP-9 Browser matrix:** Chrome 147 and Firefox 162 were measured; Safari, older browsers and real screen readers were not. Re-run the relevant probes for every supported browser.
- **RP-10 Pin updates:** any library version update invalidates the spike's bundle, style-hash and keymap measurements; rerun the spike before merging the update.
- **RP-11 No-JS and form contract:** reverify the no-JavaScript baseline, textarea synchronisation and real form submission on the real templates. The spike measured no-JS only in Chrome.
- **RP-12 Interface texts:** verify every island chrome text through `InterfaceTexts` in the negotiated language; the spike used hardcoded English strings.

## Product Choices (settled 2026-12-24)

The open choices are settled by the product owner on 2026-12-24; phase 1 implements these
decisions. The recommendations of the design are followed for everything not listed explicitly.

1. **Adopt/fork/build:** **self-build on a pinned library** (ADR 0124 decision 1) — adopting or
   forking `@sib-swiss/sparql-editor` is rejected; YASQE is not used.
2. **Editor library:** **CodeMirror 6**, pinned at the versions the library spike measured
   (see the [measured evidence](../../analysis/04-landscape/sparql-editor-library-spike.md)).
3. **Script serving:** **vendored classpath file served through the existing `static` endpoint
   machinery** (a fixed per-tenant route reusing `StaticEndpointHandler`, immutable caching
   included), with the licence notice travelling next to the script as `NOTICE.txt`; **no CDN**.
4. **Results rendering in phase 1:** server-rendered table with clickable IRIs (AC-7.2);
   client-side rendering rejected for `/sparql` in phase 1 (policy, ceiling, shareable URL).
5. **Examples delivery to the island:** JSON data block from the page model, feature 055 pattern;
   publishing examples as SHACL remains rejected (FR-SPARQL-04).
6. **Prefixes delivery:** server-rendered model (AC-6.1); browser fetch of the service
   description's `sh:prefix` remains deferred with autocomplete (phase 2, NFR-OPS-08).
7. **Island availability:** **on by default on `/sparql` as progressive enhancement, no tenant
   setting** (AC-8.1); no opt-in/opt-out setting in phase 1.
8. **Keyboard escape hatch:** **Esc then Tab**, documented next to the editor (AC-4.1); Tab still
   indents.
9. **Build gate:** satisfied — ADR 0124 accepted and the choices above explicit; implementation
   started from the post-089 code with RP-1 to RP-12 revalidated.
10. **CSP mitigation for CodeMirror 6 style injection:** **shadow root** (the spike's preferred
    mitigation) — zero measured violations in both browsers with the policy unchanged and no
    `<style>` element in the DOM; the nonce and SHA-256 hash alternatives are not used, and "no
    mitigation" remains rejected.

## Integration note (feature 089 and library spike)

Feature 089 ([ADR 0117](../../adr/0117-accessibility-checks-and-language-fixes.md), spec 089) has landed, and the [library spike](../../analysis/04-landscape/sparql-editor-library-spike.md) is complete. The original `integration/093` references in this spec are historical design context, not the current mainline. Implementation must start from the current post-089 code, revalidate RP-1 to RP-12, must not repeat feature 089's skip-link, language-negotiation or jsoup-helper work, and must shrink that helper's inline-script exception list rather than grow it. ADR 0124 is **Accepted** and the product choices above are settled; phase 1 is implemented on
`feature/096-sparql-editor-island` — see the implementation note at the end of this spec.

## Implementation note (feature 096, phase 1, 2026-12-24)

Phase 1 implemented on `feature/096-sparql-editor-island` (base `ec43262`, the post-089 mainline)
after the product owner settled the product choices above on 2026-12-24. The spec's own status
stays `Draft` per repository convention; implementation status is tracked in ADR 0124
(`Accepted`). Full evidence, owned files and the decision record are in the phase-1 implementation
report (`/tmp/sparql-editor-island-implementation.md`, not committed); the browser evidence lives
in `/tmp/sparql-editor-island-browser/` (not committed).

**What landed.** The `/sparql` page gains the editor island: one external, pinned script
(`tenant.base()` + `/editor-island/1.0.1/sparql-editor-island.js`, served per tenant through the
existing `StaticEndpointHandler` at the fixed route `/editor-island/{*file}`, immutable caching,
licence notice as `NOTICE.txt` next to it, no CDN) upgrades the textarea to a CodeMirror 6 editor
inside a shadow root (the chosen CSP mitigation), inserts the tenant's `PREFIX` lines and fills
examples from inert JSON data blocks; the no-JavaScript form stays byte-identical apart from the
deliberate additions. The `/editor` page loses its inline wiring script, its inline `onsubmit`
attribute and `'unsafe-inline'` from its CSP; the wiring (example filling, Comunica run, results
rendering into the existing `aria-live` region) moved into the same external script, with the
result-compatibility adapter recorded in the real-backend hotfix below.
New `InterfaceTexts` keys `island.queryLabel`, `island.escapeHint`, `island.insertPrefixes` (base
English, `nl` Dutch, `fr`/`de` fall back per key). New shared `JsonDataBlocks` helper carries the
data-block escaping for both editor pages. The jsoup guard's inline-script exception list shrank
by the `editor.html` entry.

**Acceptance-criteria status.** AC-1.1–1.4 (no-JavaScript baseline byte-compatible apart from the
deliberate additions; results table, boolean, example URLs, SPARQL JSON default unchanged),
AC-2.1–2.5 (exactly one external pinned script, no inline executable script; editor upgrade with
textarea sync; prefix insertion; example filling without reload; hidden-until-wired controls so a
blocked script leaves nothing broken), AC-3.1–3.5 (`/sparql` CSP exactly `default-src 'self';
script-src 'self'`; `/editor` CSP without `'unsafe-inline'`, Comunica host still derived from the
configured script URL; guard list shrunk; zero run-time style injection measured in both browsers;
JSON blocks inert with the `\u003C`/`\u003E` escaping), AC-4.1–4.3 (Esc-then-Tab hatch measured
in both browsers, help text next to the editor from the bundles; all controls keyboard-reachable
in the measured focus order), AC-5.1–5.3 (accessible name and description measured in Chrome's AX
tree across the shadow boundary; `aria-live` region unchanged on `/editor`; `<html lang>` and
`Content-Language` negotiated, island texts from the bundles), AC-6.1–6.3 (prefixes and examples
from the page model; request log shows no extra endpoint fetches; examples remain `.rq` files),
AC-7.1–7.3 (policy check, server-rendered results, shareable URL unchanged — existing suite plus
new assertions), AC-8.1–8.3 (no new configuration; other pages untouched — full reactor green;
`/editor` still 404 for disabled tenants). Browser-automation ACs are evidenced manually per the
test strategy (ADR 0117 decision 1 keeps axe automation deferred; the phase-1 browser check ran
axe-core explicitly, including inside the shadow root).

**Two scope readings, documented so they are deliberate rather than silent:**

- **`/editor` textarea not upgraded (decision 10 reading).** Phase 1 extracts the `/editor` wiring
  only; the textarea stays a plain textarea there. ADR 0124 decision 10 reserves "the same editor
  with Comunica as its engine" for phase 2, and the spec's Technical Design lists only example
  filling, the Comunica run and results rendering for `/editor` in phase 1. The pre-existing
  client-side run-status strings stay fixed per ADR 0112 decision 4 (they moved with the wiring
  into the external script; their pin moved with them).
- **AC-5.1 accessible name.** The editor's accessible name is associated with the visible query
  label via `aria-labelledby`, with the label and help moved into the same shadow tree at runtime
  (ID references do not cross a shadow boundary). The new `island.queryLabel` key deliberately
  carries only the word the page already showed ("Query"), so the visible label stays
  byte-identical in every language — including `fr`/`de`, where the existing `query.label` key
  carries translations that would change the visible word — while the name is sourced from the
  bundles. Reusing `query.label` was considered and rejected for that byte-compatibility reason.

**Red-first.** The new and updated tests were run before the implementation: 16 failures across
`EditorIslandIntegrationTest` (14 of 19), `QueryEditorIntegrationTest` (the shrunk guard flagging
the still-inline wiring) and `InterfaceTextsRemainingTemplatesIntegrationTest` (the script strings
still inline) — reports preserved in `/tmp/sparql-editor-island-browser/*-RED.txt`.

**Deliberate pin updates** (RP-5, all reviewed, suite green after): the `'Running…'` /
`' result(s).'` pins in `InterfaceTextsRemainingTemplatesIntegrationTest` moved from the HTML to
the served island script (the strings left the page with the extraction; ADR 0112 decision 4's
"fixed in every language" intent is now pinned on the one static file); the
`QueryEditorIntegrationTest` structural test was rewritten for the no-inline-script state; the
`HtmlStructureAsserts` exception list lost its `editor.html` entry (RP-3).

**New tests.** `EditorIslandIntegrationTest` (19: island route serving, caching, licence notice,
404 and escape refusal, HEAD contract, single external script reference, island markup, data-block
escaping, exact CSP headers both pages, no-JS byte-compatibility, negotiated-language texts
including the `fr`/`de` label fallback, structural accessibility, server-side query contract,
`/editor` extraction, disabled-tenant 404) and `JsonDataBlocksTest` (5: escaping and block
shapes). Focused run: 52 tests green. Full central verify on Java 21 with
`mvn -s /tmp/maven-settings-central.xml -Dmaven.legacyLocalRepo=true verify`:
**1398 tests, 0 failures, 0 errors, 16 skipped, BUILD SUCCESS** (REST adapter 636, baseline 612 +
24 new; Model 3; Application 28; file reader 39; sparqlendpoint 63; CSV 46; JSON 101; PostgreSQL
44/1 skipped; Trino 76/6 skipped; XML 50; bootstrap 312/9 skipped). Strict MkDocs build green
(`mkdocs build --strict`).

**Revalidation RP-1 to RP-12** (against the post-089 code, base `ec43262`):

- **RP-1 Templates.** Re-based on the post-089 markup: skip link and `<main id="main-content">`
  untouched; the island mount points and label wiring layer on top; `assertSkipLink` still passes
  on both pages.
- **RP-2 Handler language.** The island model carries the negotiated `pageLang` and texts from
  `InterfaceTexts.of(pageLang)`; no hardcoded language re-introduced; `Content-Language`/`Vary`
  behaviour unchanged (existing negotiation tests green).
- **RP-3 Exception list.** Shrank by the `editor.html` entry in the same feature; no new exceptions;
  the guard fails on any new inline executable script.
- **RP-4 Bundle keys.** New keys `island.*` coordinated with feature 089's keys; no collisions or
  duplicate wording.
- **RP-5 Byte-pins.** All pin updates layer on the post-089 pins (see above); negative pins assert
  absence so they cannot pass vacuously.
- **RP-6 Scope.** The `editor.html` extraction is claimed here as phase 1; the `description.html`
  map island stays the other follow-up's scope (its exception entry remains).
- **RP-7 CSP mitigation.** Shadow root re-verified on the real templates in both browsers: zero
  `securitypolicyviolation` events, visible highlighting, working Esc-then-Tab.
- **RP-8 Shadow DOM.** axe-core run explicitly on the shadow host: 0 violations in both browsers
  (13 passes); accessible name/description measured across the boundary in Chrome's AX tree (name
  "Query", description = help text) — solved structurally by moving label and help into the same
  tree; focus order in and out of the host measured; the jsoup checks assert on the server-rendered
  host markup.
- **RP-9 Browser matrix.** Chrome 147.0.7727.138 and Firefox 162.0.2 measured. *Not measured
  (recorded honestly): Safari, older browsers, real screen readers; the Firefox AX-tree readout and
  the Firefox no-JavaScript baseline are WebDriver BiDi limitations (the Chrome no-JavaScript
  baseline was measured — see RP-11).*
- **RP-10 Pin updates.** The pin is recorded in `NOTICE.txt` and `tools/editor-island/package.json`;
  any update invalidates the spike's measurements and must re-run them (documented in
  `tools/editor-island/README.md`).
- **RP-11 No-JS and form contract.** Re-verified on the real templates in Chrome (no-JS baseline
  and real submission) and in both browsers (textarea sync, real submission with results);
  Firefox no-JS not runnable (BiDi limitation).
- **RP-12 Interface texts.** Every island chrome text resolves through the bundles in the
  negotiated language, verified server-side in four languages and in the real browser (`?lang=nl`
  renders the Dutch texts).

**Unchanged / not touched** (per Non-Goals and ownership): `QueryPolicy`, the streaming path,
`ContentNegotiator`, `LanguageNegotiator`, the configuration records (no new settings),
`application.yml`, all POMs (the vendored variant needs none), all templates other than
`sparql.html`/`editor.html`, the `description.html` map island, `mkdocs.yml`,
`docs/adr/README.md`, `docs/analysis/03-requirements/traceability.md` and
`docs/analysis/06-open-questions.md` (landing updates per repository convention, at integration).

**Real-backend hotfix (island 1.0.1, 2026-12-24).** The phase-1 `/editor` browser evidence used a
same-origin stub and therefore could not detect two real Comunica incompatibilities. A real-browser
matrix against QLever 0.7.0 through SPieGeL's actual `/sparql` route proved that both the configured
source object and a plain URL string fail with `query-sparql-rdfjs` before any endpoint request,
while both succeed with `query-sparql`. The default engine path and template fallback were corrected;
the source-object contract was retained because changing it was unnecessary. The alternatives of
replacing Comunica or moving federation server-side were rejected as disproportionate and contrary
to ADR 0025 (ADR 0079 amendment).

The same matrix proved that Comunica 5.2.0 returns `resultType` + `execute()` and RDF Variable keys,
not the legacy `type` + `bindingsStream` and string keys expected by the extracted wiring. Island
1.0.1 adds `tools/editor-island/src/comunica-result.mjs`: seven Node tests cover the new and legacy
result shapes, non-SELECT results and stable variable names. The island pin moved from 1.0.0 to
1.0.1 because the asset is immutable. Two independent clean npm builds were byte-identical
(SHA-256 `5e58ecccb57f5ddda7fa540a8706965b9dbd63b20b783c7229bfd1feb8242469`; 313,726 bytes raw,
103,519 bytes gzip-9).

The final real `/editor` run **passed in Chrome 147.0.7727.138 and Firefox 162.0.2**: two invented
QLever organisations, headers exactly `?s` and `?label`, clickable IRIs, the original source object,
a real request through SPieGeL `/sparql`, no direct browser request to QLever, no inline executable
script and zero CSP violations. Evidence is in `/tmp/qlever-editor-verification.md` and
`/tmp/qlever-editor-verification/evidence/editor-comunica-{chrome,firefox}.json`; the pre-hotfix
failure and engine matrix are preserved beside them.

An incremental artifact initially retained the deleted 1.0.0 resource in `target/classes`. The new
`previousIslandPinIsNotServed` test first failed red (200 instead of 404), after which a full clean
verify passed: **1,479 tests, 0 failures, 0 errors, 16 skipped**, plus the seven Node tests. The clean
artifact contains only island 1.0.1. This hotfix amends the phase-1 ownership list only for the
Communica URL derivation/fallback, island source, bundle, pin and their tests/docs; it adds no
configuration key and leaves the query policy and server-side `/sparql` contract unchanged.

**Remaining limitations.** The legacy result shape and string-key branch are unit-tested with mocks,
not with a real legacy-engine browser run; Safari, other triplestores and real screen readers are
unmeasured;
Firefox AX readout and no-JS baseline remain not runnable over BiDi; long editing sessions, IME
composition and very large queries are untested; browser-based axe automation in the build stays
deferred (ADR 0117 decision 1). The real-backend result is evidence for Comunica 5.2.0 with QLever
0.7.0 and the tested query/source family, not a guarantee for every engine version or backend.
Phase 2 (Comunica engine on the same CodeMirror island, VoID autocomplete) remains a separate
feature with its own gates.

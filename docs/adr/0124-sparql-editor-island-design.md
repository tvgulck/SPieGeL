# 0124. The SPARQL editor is a self-built island on a pinned, self-hosted editor library; adopting or forking `@sib-swiss/sparql-editor` is rejected

- **Status:** Accepted (phase 1 implemented in feature 096, branch `feature/096-sparql-editor-island`; phase 2 remains a separate feature)
- **Date:** 2026-12-23

## Context

[Open question 37](../analysis/06-open-questions.md#front-end) asks whether SPieGeL adopts, forks or builds the SPARQL editor, with [`@sib-swiss/sparql-editor`](https://github.com/sib-swiss/sparql-editor) (MIT) as the candidate: a web component built on YASGUI that autocompletes classes and properties from an endpoint's VoID description, lists example queries from their SHACL `sh:SPARQLExecutable` descriptions, and reads prefixes from `sh:prefix`/`sh:namespace`. The question names the points to check before choosing: CSP without inline scripts and styles (NFR-UI-03), Flux house style and accessibility (NFR-UI-01, NFR-UI-02), results rendering (FR-SPARQL-03), example queries from the page rather than from SHACL (FR-SPARQL-04), translation of its interface texts (FR-HTML-12), the load its autocompletion puts on `/sparql` (NFR-OPS-08), the build and supply chain, the keyboard trap a code editor can create (WCAG 2.1.2, raised by the Flux team), and whether its query engine can be replaced by Comunica ([ADR 0025](0025-federated-query-in-the-portal.md), decision 3).

At decision time, the mainline (`integration/093`) had two editor pages. The `/sparql` page ([ADR 0041](0041-the-sparql-editor-is-server-rendered-html-on-the-sparql-endpoint.md), feature 014) is fully server-rendered: a form pre-filled with the first example query, the tenant's prefixes as `PREFIX` lines, the example queries as links, and results appended as a server-rendered table with clickable IRIs; its CSP is `default-src 'self'` — no scripts at all. The opt-in `/editor` page ([ADR 0079](0079-comunica-editor.md) feature 052, [ADR 0083](0083-comunica-phase4.md) feature 055) runs federated queries with Comunica in the browser and carries an **inline wiring script** with `'unsafe-inline'` in its CSP — a recorded NFR-UI-03 deviation that [ADR 0117](0117-accessibility-checks-and-language-fixes.md), decision 6, schedules for a separate follow-up feature.

Four forces shape the decision:

- **NFR-UI-03 forbids inline scripts and inline style blocks.** At decision time, YASQE's CodeMirror 5 base and its run-time style injection were treated as a strict-CSP risk (codemirror/dev#395, codemirror5#6707), and the SIB component inherits that base. The later spike did not reproduce style blocking for pinned YASQE in Chrome 147 or Firefox 162; decision 4 records the measured outcome rather than treating the original risk as proof.
- **FR-SPARQL-04 keeps example queries as `.rq` files**, checked when run ([ADR 0011](0011-query-policy.md), decision 5; [ADR 0061](0061-example-queries-are-verified-against-the-store-when-the-build-opt-in-is-set.md)); SPieGeL deliberately does not publish them as SHACL in the endpoint. The SIB component's examples mechanism reads them from SHACL, so it does not fit without changing that decision.
- **The design-system analysis already plans the editor as a component SPieGeL builds itself**: "an editor library behind a Flux-styled wrapper; results in `vl-rich-data-table`" ([design-system.md](../analysis/03-requirements/design-system.md#components-spiegel-has-to-build)), following Flux's conventions for new components — own tag prefix, no inline `<style>` blocks or scripts, WCAG AA keyboard operation and ARIA.
- **SPieGeL has no front-end build infrastructure today**: no `package.json`, no webjars, no static resources; the build is Maven-only and every page is a Thymeleaf template. Any option — adopting the SIB component included — therefore starts by introducing a way to serve a pinned JavaScript asset from SPieGeL's own host. The existing `static` endpoint kind ([ADR 0031](0031-configure-endpoints-by-kind.md)) already serves classpath files with long-lived immutable caching, which fits that need without new machinery.

The [UniProt reference](../analysis/04-landscape/uniprot-reference.md) shows the pattern at production scale: SIB's own `sparql.uniprot.org` is server-rendered HTML plus YASQE plus one small self-written script that reads prefixes from `sh:prefix` — "the approach SPieGeL takes" per that analysis. The SIB component is the newer, metadata-driven successor of exactly that script, maintained by one small team at SIB (last change August 2026); open question 37 explicitly flags the dependence on that team as a risk to weigh.

Feature 089 ([ADR 0117](0117-accessibility-checks-and-language-fixes.md), spec 089) has since landed. It touched the same surface: skip links and `<main>` ids on all eleven templates including `sparql.html` and `editor.html`, language negotiation in `SparqlEndpointHandler`, new `InterfaceTexts` keys, and a jsoup structural helper whose inline-script exception list names the `editor.html` wiring script. This ADR records the original design context; decision 9 lists the revalidation points for implementation on the post-089 code.

## Decision

1. **Build the editor as a SPieGeL-owned island on a pinned, self-hosted editor library. Do not adopt `@sib-swiss/sparql-editor` as-is, and do not fork it.** The comparison against open question 37's check points:

   | Check point (OQ 37) | Adopt as-is | Fork | Self-build on a pinned library |
   |---|---|---|---|
   | Licence | MIT, attribution only — fits | MIT, fits; fork must keep the notice | own code + library licence (MIT/Apache-2.0 candidates) — fits |
   | Maintenance / supply | one small SIB team; SPieGeL tracks upstream releases | bus factor moves in-house; upstream fixes must be re-applied by hand | SPieGeL owns the wiring; only the library pin is tracked |
   | CSP, no inline scripts/styles (NFR-UI-03) | **fail risk**: CodeMirror 5 base injects inline styles; needs a spike and likely `style-src 'unsafe-inline'` | same base, same problem, now owned by SPieGeL | library chosen by a strict-CSP spike; CodeMirror 6 is the recommended candidate |
   | Keyboard / screen reader (NFR-UI-02, WCAG 2.1.2) | YASQE's Tab-indent trap is the exact concern the Flux team raised; escape hatch not guaranteed | SPieGeL must implement and own the fix (Esc+Tab pattern exists in forks) | Esc+Tab escape hatch designed in from day one |
   | Results (FR-SPARQL-03, Flux `vl-rich-data-table`) | YASGUI renders its own results; replacing them means forking | same | results stay server-rendered (today's table with clickable IRIs) in phase 1 |
   | Example queries (FR-SPARQL-04) | reads them from SHACL `sh:SPARQLExecutable`; SPieGeL publishes none — mismatch | rewire to page-supplied examples = fork work | examples arrive from the page model (JSON data block, feature 055 pattern) |
   | Prefixes / SHACL | reads `sh:prefix` from the endpoint — fits, but costs extra browser→`/sparql` requests | same | prefixes come from the server-rendered model; no extra endpoint load (NFR-OPS-08) |
   | Interface texts Dutch (FR-HTML-12) | component texts translatable only as far as upstream allows | owned | all island chrome via the existing `InterfaceTexts` bundles |
   | Federation engine swap (ADR 0025 decision 3) | YASGUI's engine is endpoint-HTTP; swapping in Comunica means forking | the fork's purpose | the island is engine-agnostic; Comunica plugs in in phase 2 |
   | Bundle / build infrastructure | none exists; CDN use conflicts with NFR-UI-03 and ADR 0025 decision 6 | same, plus fork build | one pinned vendored file served from own host; infrastructure reusable for Comunica self-hosting (ADR 0083) |

2. **The island is progressive enhancement on the server-rendered page (NFR-UI-04).** The `/sparql` page keeps its server-rendered form as the no-JavaScript baseline: textarea, submit, prefix list, example links and results table work exactly as today without any script. The island script — an external file from SPieGeL's own host, never inline — upgrades the textarea to a code editor with syntax highlighting, inserts the tenant's `PREFIX` lines on request, and fills the textarea when a visitor chooses an example. Scripts only add interaction; content stays readable without JavaScript.

3. **Results stay server-rendered in phase 1.** Running a query remains a form submission to `/sparql` whose HTML answer appends the results table with clickable IRIs (ADR 0041). The query policy check ([ADR 0011](0011-query-policy.md)), the per-data-source time-out and result ceiling, the streaming decision of feature 081 and the shareable URL per query are unchanged; no query text is executed from the browser against the endpoint in phase 1.

4. **The editor library is chosen by a spike, not by this ADR.** The spike gates on three measurable criteria: (a) the editor works under a strict CSP with no inline scripts and no inline styles (NFR-UI-03); (b) a documented keyboard way out of the editor exists (Esc then Tab, WCAG 2.1.2); (c) the pinned bundle size is acceptable for a page that loads it only on the editor pages. **CodeMirror 6 was the recommended candidate**; pinned YASQE was the fallback. Adopting the SIB component was not a spike candidate, for the reasons in decision 1.

   **Spike outcome (2026-12-23):** the [completed library spike](../analysis/04-landscape/sparql-editor-library-spike.md) records **GO for CodeMirror 6, conditional on one of three measured CSP mitigations** — shadow root preferred, per-response nonce or pinned SHA-256 hash as alternatives — and **NO-GO for pinned YASQE**. YASQE's disqualifying evidence is the measured Tab trap, its default third-party `prefix.cc` fetch and its larger bundle; the spike did **not** reproduce style blocking in Chrome 147 or Firefox 162, so that is not the recorded reason for rejection. The CSP-mitigation choice and the report's RP-7 to RP-12 revalidation points remain implementation gates. Safari, real screen readers and axe-core inside the shadow root were not measured. This evidence does not itself constitute product acceptance of this proposed ADR.

5. **Prefixes and example queries come from the page model, not from extra endpoint fetches.** The handler already renders the tenant's prefixes as `PREFIX` lines and the examples as links; the island reads them from a JSON data block (`<script type="application/json">`, inert data, escaped like the existing `escapeJson` in `QueryEditorHandler`) or from the rendered markup. Examples are **not** published as SHACL `sh:SPARQLExecutable` — FR-SPARQL-04 and ADR 0011 decision 5 stand. Autocompletion from the VoID description is **deferred to phase 2**: its browser→`/sparql` queries count towards the rate limits (NFR-OPS-08) and need the polite-fetch work of ADR 0025 decision 4 first (OQ 37's load concern).

6. **The pinned script is served from SPieGeL's own host; no CDN.** The recommended mechanism is a vendored, version-pinned file on the classpath, served through the existing `static` endpoint kind (immutable caching included); a webjar is the alternative and costs one pom change. Loading from a CDN (esm.sh or similar) is rejected: NFR-UI-03's strict policy and ADR 0025 decision 6 (nothing fetched from a third party at run time) both rule it out. An update of the pin is a deliberate change, like any other dependency.

7. **CSP stays strict and the `/editor` deviation is resolved.** The `/sparql` page keeps `default-src 'self'` and gains only `script-src 'self'` for the island file. On `/editor`, the inline wiring script moves into the external island script and `'unsafe-inline'` leaves the policy — this delivers the editor.html half of the follow-up ADR 0117 decision 6 scheduled (the map island of `description.html` stays that feature's own scope). The inert JSON data blocks are not scripts and remain allowed.

8. **Keyboard and screen-reader operation are designed in, not bolted on (NFR-UI-02).** The island documents and tests an escape hatch from the editor (Esc then Tab moves focus out; WCAG 2.1.2), keeps a visible label and instructions tied to the textarea, announces run status through the existing `aria-live` results region, and takes every chrome text from the `InterfaceTexts` bundles (base English, `nl` Dutch per the feature 078 precedent). Browser-based axe-core automation stays deferred per ADR 0117 decision 1; the jsoup structural checks of feature 089 guard the markup.

9. **Revalidation points for the post-089 code** (feature 089 has since landed; the implementation of this design must start from the post-089 mainline and re-check each point):
   - **RP-1 Templates.** `sparql.html` and `editor.html` carry skip links and `<main>` ids from feature 089; the island mount point, skip-link target and label wiring must be re-based on that markup rather than on the pre-089 markup.
   - **RP-2 `SparqlEndpointHandler`.** Feature 089 replaced the hardcoded `"nl"` with negotiated `pageLang` plus `Content-Language`/`Vary` on the service-description branch; the island model must carry the negotiated language and must not re-introduce a hardcoded one.
   - **RP-3 Inline-script exception list.** The jsoup helper's exception list names the `editor.html` wiring script until phase 1 removes it; the list must shrink, and the guard must fail if the island introduces any *new* inline executable script.
   - **RP-4 `InterfaceTexts` keys.** Feature 089 added bundle keys (skip link, captions, landmark names); the island's chrome keys must be coordinated with those to avoid collisions and duplicate wording.
   - **RP-5 Byte-pins.** Feature 089 changed every HTML page byte-wise; all pin updates of this design must layer on top of the post-089 pins.
   - **RP-6 Scope collision on `editor.html`.** ADR 0117 decision 6 named the inline-script extraction "a separate follow-up feature"; this design assigns the `editor.html` half of it to phase 1, so the two implementations must not overlap.

10. **Phasing.** **Phase 1** (this design): the `/sparql` island (syntax highlighting, prefix insertion, example filling) plus the `/editor` inline-script extraction, both on the pinned self-hosted library. **Phase 2** (a separate feature with its own spike): the Comunica engine on the same island for the federated `/editor` page (ADR 0025 decision 3 — the same editor with Comunica as its engine), and VoID-driven autocompletion only after the polite fetch and a rate-limit assessment exist. Open question 37 is answered by this ADR once accepted: self-build, phased.

*Alternatives considered.* **Adopting `@sib-swiss/sparql-editor` as-is** — rejected: the CodeMirror 5 inline-style problem puts NFR-UI-03 at risk, its examples mechanism contradicts FR-SPARQL-04, its results rendering contradicts the Flux wrapper the design-system analysis plans, and it ties SPieGeL to one small SIB team for the component with the least Flux support. **Forking it with Flux styling** — rejected: a fork inherits every one of those problems and adds upstream tracking; it converges to self-build with extra cost. **Loading any editor from a CDN** — rejected by NFR-UI-03 and ADR 0025 decision 6. **Client-side query execution on `/sparql` in phase 1** — rejected: it would move query execution outside the server-side policy check, time-out and result ceiling, and break the shareable-URL contract of ADR 0041. **Publishing the example queries as SHACL in the endpoint** to fit the SIB component — rejected: it contradicts FR-SPARQL-04 and ADR 0011 decision 5, which keep examples as `.rq` files checked when run.

## Consequences

- Open question 37 is answered once this ADR is accepted: SPieGeL builds the editor itself, on a pinned library, phased; the SIB component is not adopted or forked. The open-questions file and the traceability matrix are updated only when the feature lands, per repository convention.
- SPieGeL owns the editor wiring, the keyboard escape hatch, the Flux styling and the interface texts; the only upstream dependency is the pinned editor library, updated deliberately.
- The project gains its first JavaScript asset and a serving mechanism for it (vendored classpath file through the `static` endpoint kind, recommended). That infrastructure is reusable for the Comunica self-hosting phase (ADR 0083 names bundling the engine as a later phase) and for the map island's follow-up.
- The `/editor` page's recorded NFR-UI-03 deviation (`'unsafe-inline'`) is resolved for its wiring script in phase 1; the `/sparql` page gains an external script while keeping a strict policy.
- No new tenant configuration in phase 1: the island needs no settings, so the insertion-position rule for the configuration records is not triggered. Whether tenants can disable the island is an explicit product choice (spec 096).
- Autocompletion from VoID is deferred; the endpoint-load concern of open question 37 is not introduced in phase 1.
- The implementation must start from the post-089 code and re-validate the six revalidation points of decision 9; designing against today's templates would collide with feature 089's skip-link, language and jsoup work.
- [Spec 096](../specs/096-sparql-editor-island/spec.md) holds the acceptance criteria, test strategy, file ownership and the explicit product choices.

## Implementation note (feature 096, phase 1)

Phase 1 was implemented on `feature/096-sparql-editor-island` (base `ec43262`, the post-089
mainline) after the product owner settled the spec's open choices on 2026-12-24: self-build around
pinned CodeMirror 6, the shadow root as the CSP mitigation, the editor on by default on `/sparql`
with no tenant setting, the vendored script through the existing static endpoint machinery, and
the recommendation design for everything else. What landed, per decision:

- **Decision 1 (self-build).** The island is SPieGeL-owned wiring (source in
  `tools/editor-island/src/`) on the pinned CodeMirror 6 bundle; `@sib-swiss/sparql-editor` is
  neither adopted nor forked and YASQE is not used.
- **Decision 2 (progressive enhancement).** The `/sparql` form stays the no-JavaScript baseline,
  byte-identical apart from the deliberate additions (label id, hidden escape-hatch help, hidden
  prefix-insertion control, `data-example` indices, inert JSON data blocks, the external script
  reference); the island reveals and wires its controls only when it runs, so a blocked script
  leaves no broken controls.
- **Decision 3 (server-rendered results).** Unchanged: query policy check, time-out, result
  ceiling, streaming decision and shareable URL all verified by the existing and new tests; no
  query text is executed from the browser on `/sparql`.
- **Decision 4 (library by spike).** CodeMirror 6 pinned at the spike's measured versions
  (`@codemirror/state` 6.7.6, `@codemirror/view` 6.44.4, `@codemirror/commands` 6.11.2,
  `@codemirror/language` 6.13.1, `@codemirror/legacy-modes` 6.5.5 with the SPARQL mode, and their
  transitive dependencies), bundled with esbuild 0.28.2 into one 313,482-byte file (103,412 bytes
  gzip-9).
- **Decision 5 (page model).** Prefixes and examples travel as inert
  `<script type="application/json">` data blocks built by the shared `JsonDataBlocks` escaping
  (literal `<`/`>` leave as `\u003C`/`\u003E`); the browser evidence shows no extra endpoint
  requests.
- **Decision 6 (own host).** The vendored file is served per tenant through the existing
  `StaticEndpointHandler` at the fixed route `/editor-island/{*file}` (immutable caching,
  classpath-first, 404 and escape refusal included), referenced as `tenant.base()` plus the pinned
  path — the same absolute-URL form as the hydra context. The licence notice travels next to the
  script as `NOTICE.txt`. No CDN.
- **Decision 7 (strict CSP).** `/sparql` keeps `default-src 'self'` and gains `script-src 'self'`;
  `/editor` loses its inline wiring script, its inline `onsubmit` attribute and `'unsafe-inline'`
  from the policy; the jsoup guard's exception list shrank by the `editor.html` entry in the same
  feature (the `description.html` map island stays that follow-up's scope).
- **Decision 8 (keyboard and screen reader).** Tab indents and CodeMirror 6's native Escape
  handler opens the tab-focus mode, so **Esc then Tab (or Shift+Tab) leaves the editor** — measured
  in both browsers, with the focus order walk skip link → editor → [hatch] → Run → prefix control
  → example links. The editor mounts in a **shadow root** (the chosen CSP mitigation): zero
  `<style>` elements anywhere, constructed stylesheets only. The visible label and the escape-hatch
  help are moved into the same shadow tree at runtime, so `aria-labelledby`/`aria-describedby`
  resolve within one tree; Chrome's AX tree measures role `textbox`, name "Query" (the visible,
  bundle-sourced label) and the help text as description. All island chrome texts come from the
  `InterfaceTexts` bundles (new keys `island.queryLabel`, `island.escapeHint`,
  `island.insertPrefixes`; base English, `nl` Dutch, `fr`/`de` fall back per key).
- **Decision 9 (revalidation).** RP-1 to RP-12 re-checked against the post-089 code; the results,
  the deliberate pin updates and the exact test totals are recorded in spec 096's implementation
  note and in the phase-1 implementation report.
- **Decision 10 (phasing).** Phase 1 only: the `/sparql` island plus the `/editor` inline-script
  extraction. The `/editor` textarea stays a plain textarea — its CodeMirror upgrade belongs to
  phase 2 with the Comunica engine on the same island; no VoID autocomplete and no client-side
  query execution on `/sparql`.

**Browser evidence** (2026-12-24, Chrome 147.0.7727.138 and Firefox 162.0.2, real templates,
handlers and vendored script): zero CSP violations on both editor pages and on the results page;
visible highlighting (two distinct token colours); axe-core 4.14.1 reports 0 violations on the page
and 0 when run explicitly on the shadow host, in both browsers; the Esc-then-Tab hatch and focus
order verified in both. Recorded honestly as *not* measured: Safari, real screen readers, the
Firefox AX-tree readout and the Firefox no-JavaScript baseline (WebDriver BiDi limitations); the
`/editor` engine was a same-origin stub implementing exactly the wiring's surface.

Two scope readings are documented in spec 096's implementation note so they are deliberate rather
than silent: the `/editor` textarea is not upgraded in phase 1 (decision 10 reading), and
`island.queryLabel` deliberately carries only the word the page already showed so the visible label
stays byte-identical in every language while the accessible name is bundle-sourced (AC-5.1
reading).

## Real-backend amendment — island 1.0.1 (2026-12-24)

The phase-1 browser evidence used a same-origin `/editor` engine stub. Real QLever verification
showed why that was insufficient: the pinned `query-sparql-rdfjs` build cannot query a remote
SPARQL source, and the extracted wiring also expected an older Comunica result shape. An isolated
real-browser matrix proved that `query-sparql` works with both the existing source object and a
plain URL string. The engine path was corrected; the source object was retained, and replacing
Comunica or moving federation server-side was rejected (see the ADR 0079 amendment for the measured
error and alternatives).

Island 1.0.1 adds a seven-test compatibility adapter for Comunica 5 `resultType` + `execute()`, the
legacy `bindingsStream` shape and RDF Variable keys. The final real `/editor` verification passed in
Chrome 147.0.7727.138 and Firefox 162.0.2 with two QLever organisations, stable `?s`/`?label`
headers, clickable IRIs, a request through SPieGeL `/sparql`, no direct browser-to-QLever request,
no inline executable script and zero CSP violations. This supersedes the stub limitation only for
the tested Comunica 5.2.0/QLever 0.7.0 configuration; other backends and Safari remain unmeasured.

Two independent clean builds produced byte-identical island 1.0.1 output (SHA-256
`5e58ecccb57f5ddda7fa540a8706965b9dbd63b20b783c7229bfd1feb8242469`). An incremental-build check
also exposed a stale 1.0.0 resource; a red-first 404 test and subsequent clean verify resolved it.
Final verification: **1,479 Maven tests, 0 failures, 0 errors, 16 skipped**, plus seven Node tests.
Full evidence and limitations are recorded in spec 096 and `/tmp/qlever-editor-verification.md`.

# SPARQL editor library spike (feature 096)

This report records the isolated library spike that [ADR 0124](../../adr/0124-sparql-editor-island-design.md), decision 4, and [spec 096](../../specs/096-sparql-editor-island/spec.md) ("Library spike (gate)") require before any editor library may be pinned for the SPARQL editor island. It answers open question 37's library choice with measurements, not assumptions. The spike ran on **23 December 2026** against the post-089 mainline (`001-dereference-resource-as-rdf`, HEAD `a995f7b`, which includes feature 089, commit `d1962a9`).

**Summary recommendation: GO for CodeMirror 6, conditional on one of three measured CSP mitigations for its run-time style injection (shadow-root mounting preferred); NO-GO for pinned YASQE as the phase-1 library.** Details and evidence below; section 9 states the recommendation, section 10 the revalidation points, section 11 what remains *unverified*.

## 1. The gate

ADR 0124, decision 4, gates the library choice on three measurable criteria:

- **(a) Strict CSP.** The editor works under a strict CSP with no inline scripts and no inline styles (NFR-UI-03: "Pages send a CSP that is as strict as Flux allows … There are no inline scripts and no inline style blocks"; spec 096 AC-3.1/AC-3.4: no `'unsafe-inline'` in any directive, no run-time inline style injection).
- **(b) Keyboard escape hatch.** A documented way out of the editor exists (Esc then Tab, WCAG 2.1.2; spec 096 AC-4.1) — the exact keyboard-trap risk the Flux team raised.
- **(c) Bundle size.** The pinned bundle is acceptable for a page that loads it only on the editor pages.

Candidate order per the ADR: **CodeMirror 6** (recommended), then **pinned YASQE** (fallback). `@sib-swiss/sparql-editor` is not a spike candidate (ADR 0124, decision 1).

## 2. Method and environment

The spike ran **outside the repository**, in `/tmp/spiegel-editor-spike` (throwaway; no repo code, POMs, templates or docs were touched). A small Node static server (`server.mjs`, `127.0.0.1:8123`) served test pages with a `Content-Security-Policy` **header** — the same mechanism SPieGeL uses — containing no `'unsafe-inline'` in any directive. The pages mirror the post-089 `sparql.html` structure (skip link, `<main id="main-content">`, label + textarea + submit button, prefix list, example links, inert `<script type="application/json">` data blocks with the `escapeJson` `\u003C`/`\u003E` escaping). One external island bundle upgrades the textarea; all page styles live in an external stylesheet. No inline `<script>`, no inline `<style>`, no `style` attributes exist in the served HTML.

Two headless browsers were driven with `puppeteer-core` (Chrome via CDP, Firefox via WebDriver BiDi), recording `securitypolicyviolation` events, console errors, DOM state, keyboard focus moves, the accessibility tree and axe-core results:

| Item | Version |
|---|---|
| Node.js / npm | v26.12.1 / 11.20.0 (macOS, darwin-arm64) |
| Google Chrome | 147.0.7727.138 (headless) |
| Mozilla Firefox | 162.0.2 (headless) |
| esbuild (bundler) | 0.28.2 |
| puppeteer-core (driver) | 26.3.0 |
| axe-core (accessibility check) | 4.14.1 |

Exact commands (run from `/tmp/spiegel-editor-spike`):

```sh
npm install --no-audit --no-fund esbuild codemirror @codemirror/legacy-modes \
  codemirror-lang-sparql @triply/yasqe puppeteer-core axe-core
sh build.sh                      # esbuild bundles + byte/gzip measurements (see section 8)
node server.mjs &                # strict-CSP static server on 127.0.0.1:8123
node test/run-spike.mjs          # pages A/B/C/D, form submission, no-JS baseline (Chrome)
node test/run-spike.mjs --firefox
node test/run-extra.mjs          # CSP probe, shadow-aware page C, refined YASQE keyboard
node test/run-extra.mjs --firefox
node test/run-hash.mjs           # page E (hash mitigation)
node test/run-hash.mjs --firefox
```

`build.sh` runs `npx esbuild src/island.js --bundle --minify --format=iife --target=es2022 --outfile=public/island.js` (and the same for the YASQE wiring), then measures `wc -c` and `gzip -9`.

### Test pages

| Page | CSP header (no `'unsafe-inline'` anywhere) | What it tests |
|---|---|---|
| A `index.html` | `default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self'` | CodeMirror 6 under the strictest reading of AC-3.1, no mitigation |
| B `index-nonce.html` | as A, but `style-src 'self' 'nonce-<per-response>'`; the nonce travels in a `<meta name="csp-nonce">` and is passed to CM6's `EditorView.cspNonce` facet | nonce mitigation |
| C `index-shadow.html` | as A | editor mounted inside a shadow root (style-mod then uses constructed stylesheets) |
| D `yasqe.html` | as A | pinned YASQE fallback (`@triply/yasqe`) |
| E `index-hash.html` | as A, but `style-src 'self' 'sha256-Oo2O5Wf7VZ5x6Ij36VVjPzRIgcdPAvgkpzzaX6weuGw='` | hash mitigation (hash as reported by both browsers for the generated style content) |
| `csp-probe.html` | as A | which run-time injection techniques the browser blocks at all (section 5) |

## 3. Shortlist

| Library | Licence | Base | Self-hosted | CSP behaviour | Keyboard | Bundle | Status in this spike |
|---|---|---|---|---|---|---|---|
| **CodeMirror 6** (`@codemirror/*`) | MIT | own (v6) | yes, one vendored file | measured, section 6.1 | measured, section 6.3 | measured, section 8 | **tested — recommended** |
| **YASQE** (`@triply/yasqe`) | MIT | CodeMirror **5** | yes | measured, section 7 | measured, section 7 | measured, section 8 | **tested — fallback, not recommended** |
| Monaco (`monaco-editor`) | MIT | own | yes (AMD loader + workers) | *unverified* — static only: ships its own style injection and worker loading, both CSP-sensitive | *unverified* | *unverified* (not measured) | static assessment only |
| Ace (`ace-builds`) | BSD-3-Clause | own (CM5-era architecture) | yes | *unverified* — static only: known to set inline styles at run time | *unverified* | *unverified* (not measured) | static assessment only |
| CodeJar (`codejar`) | MIT | micro-wrapper around an external highlighter | yes | *unverified* — static only | *unverified* | *unverified* (not measured) | static assessment only |

Monaco, Ace and CodeJar were **not** exercised in a browser; everything said about them is static assessment and marked *unverified*. They remain available for a later spike if CodeMirror 6 fails revalidation. `@sib-swiss/sparql-editor` was not shortlisted: ADR 0124, decision 1, rejects adopting or forking it, and it builds on YASGUI/YASQE (CodeMirror 5 base).

## 4. Exact library versions measured

All versions below are the resolved versions in `/tmp/spiegel-editor-spike/package-lock.json` (npm registry, 23 December 2026). A production pin must record exactly these (or newer, re-spiked) versions.

**CodeMirror 6 bundle (page A/B/C/E):**

| Package | Version | Package | Version |
|---|---|---|---|
| `@codemirror/state` | 6.7.6 | `@codemirror/streamparser` | 6.0.0 |
| `@codemirror/view` | 6.44.4 | `@codemirror/legacy-modes` (SPARQL mode) | 6.5.5 |
| `@codemirror/commands` | 6.11.2 | `@lezer/common` | 1.5.7 |
| `@codemirror/language` | 6.13.1 | `@lezer/highlight` | 1.2.5 |
| `style-mod` | 4.1.5 | `w3c-keyname` | 2.2.8 |
| `crelt` | 1.0.7 | `@marijn/find-cluster-break` | 1.0.4 |

The SPARQL syntax mode is `@codemirror/legacy-modes/mode/sparql` (the CodeMirror project's own port of the CM5 SPARQL mode, MIT, same maintainer as the editor). `codemirror-lang-sparql` 2.1.0 (MIT, Lezer-based) was installed and assessed statically as an alternative, but **not** used in the bundle: it has a single maintainer, which is a supply-chain concern for a pinned vendored file.

**YASQE bundle (page D):** `@triply/yasqe` 4.2.28, `@triply/yasgui-utils` 4.2.28, with its nested **CodeMirror 5.65.21** — confirming the ADR's concern that YASQE carries a CM5 base.

## 5. What the browsers block under a strict CSP (probe)

Before judging the libraries, a probe page measured which run-time injection techniques Chrome 147 and Firefox 162 actually block under `default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self'`. **Both browsers gave the same verdicts:**

| Technique (all executed from an external, self-hosted script) | Chrome 147 | Firefox 162 |
|---|---|---|
| `el.style.property = …` (CSSOM) | allowed, applied | allowed, applied |
| `el.style.cssText = …` | **allowed, applied** (no violation) | **allowed, applied** (no violation) |
| `el.setAttribute('style', …)` | **blocked** (`style-src-attr`; Chrome stores the attribute but does not apply it) | **blocked** (`style-src-attr`; attribute not stored) |
| JS-created `<style>` + `textContent` + `appendChild` | **blocked** (`style-src-elem`) | **blocked** (`style-src-elem`) |
| JS-created `<style>` + `appendChild` + `sheet.insertRule` | **blocked** (`style-src-elem`; `sheet` is null, `insertRule` throws) | **blocked** (same) |
| constructed `CSSStyleSheet` + `adoptedStyleSheets` | allowed, applied | allowed, applied |
| `<style>` carrying a CSP nonce | allowed (page B) | allowed (page B) |
| `<style>` whose content matches a `sha256-…` in `style-src` | allowed (page E) | allowed (page E) — **same hash in both browsers** |
| inline event-handler attribute (`setAttribute('onclick', …)`) | not blocked at set time (checked at invocation; invocation not measured) | **blocked at set time** (`script-src-attr`) |

Two consequences shape everything below. First, the classic "CM5 injects inline styles" problem does **not** materialise as CSP violations in current Chrome and Firefox when the styles are set through CSSOM/`cssText` — both browsers exempt CSSOM writes; only `setAttribute('style')` and JS-inserted `<style>` **elements** are blocked. Second, a library that injects a `<style>` element (as CodeMirror 6's `style-mod` does when mounted on `document`) **is** blocked unless the page allows it by nonce or hash, or the library is mounted where `style-mod` switches to constructed stylesheets (a shadow root).

## 6. CodeMirror 6 results

The island bundle upgrades the server-rendered textarea to a CM6 editor (SPARQL mode, highlighting, history, line numbers), wires prefix insertion and example filling from the inert JSON data blocks, keeps the textarea's value in sync on every change, and associates the editor with the visible label and the escape-hatch help text (`aria-labelledby`/`aria-describedby`). Tab is bound to indent (`indentWithTab`) — deliberately, to test the trap and the hatch.

### 6.1 Gate (a): strict CSP

| Page | CSP violations (both browsers) | Editor mounted | Syntax highlighting |
|---|---|---|---|
| A — strict, no mitigation | **1**: `style-src-elem`, source `island.js` — style-mod's JS-inserted `<style>` element is blocked | yes | token spans present (6 classified spans on the first line) but **colours blocked** (1 distinct computed colour) |
| B — `style-src` nonce | **0** | yes | **works** (2 distinct colours) |
| C — shadow root | **0** | yes | **works** (2 distinct colours); zero `<style>` elements anywhere — style-mod used a constructed stylesheet on the shadow root (`adoptedStyleSheets` = 1 on the shadow root, 0 `<style>` tags in document or shadow) |
| E — `style-src` hash | **0** | yes | **works** (2 distinct colours) |

On page A the single blocked injection is style-mod's `<style>` element (style-mod 4.1.5 takes its `textContent` path because `document.head` exists; source: `node_modules/style-mod/src/style-mod.js`, `StyleSet` constructor and `mount`). CM6's other run-time style write — the `tab-size: 4` on the content element, set via `cssText` — was **allowed** by both browsers (consistent with the probe) and caused no violation. Both browsers' console messages offered the same remedy and the same content hash (`sha256-Oo2O5Wf7VZ5x6Ij36VVjPzRIgcdPAvgkpzzaX6weuGw=`), which page E then used successfully.

**Finding: gate (a) passes for CodeMirror 6 only with one of the three mitigations (B, C or E). Under the strictest reading of AC-3.1 with no mitigation (page A) it fails: one CSP violation and no visible highlighting.** Section 9 weighs the mitigations.

### 6.2 Functional behaviour (pages A, B, C — identical in both browsers)

- **PREFIX insertion** from the inert JSON data block works: activating the prefix control inserts the tenant's `PREFIX` lines at the top of the editor; the `\u003C`/`\u003E` escapes in the data block decode correctly (spec 096 AC-2.3, AC-3.5, AC-6.1).
- **Example filling** works without a page reload: the editor fills with the chosen example's SPARQL and the URL does not change (AC-2.4); the server-rendered links remain the no-JavaScript path.
- **Form sync**: typing in the editor updates the underlying textarea on every change (`textarea.value` equals the editor document), and a real form submission carried the editor content — the browser navigated to `/sparql?query=SELECT+*+WHERE+…+%23typed` (AC-2.2, AC-7.1). The spike server answers 404 for `/sparql`; the URL is the evidence.
- **No-JavaScript baseline** (Chrome only): with JavaScript disabled the page shows the visible textarea, no editor, the prefix list, the example links and both JSON data blocks (NFR-UI-04, AC-1.1). *Firefox: unverified* (BiDi cannot disable JavaScript; see section 11).
- **Self-hosted**: the whole editor is one external file from the page's own origin; no CDN, no third-party request was observed on pages A/B/C/E (contrast page D, section 7).

### 6.3 Gate (b): keyboard (pages A, B, C — identical in both browsers)

| Sequence | Result |
|---|---|
| Tab (no Escape) | focus **stays** in the editor; the line is indented (`indentWithTab`) — the trap is real when Tab indents |
| Escape alone | focus stays in the editor (CM6's default `Escape` binding only simplifies the selection) |
| **Escape, then Tab** | focus **leaves the editor** to the next focusable element (the Run button) |
| **Escape, then Shift+Tab** | focus **leaves the editor** to the previous focusable element (the skip link) |

The hatch is **native to CodeMirror 6**, not wrapper code: on Escape the view opens a two-second *tab-focus mode* (`@codemirror/view` 6.44.4, `handlers.keydown`: `if (event.keyCode == 27 …) view.inputState.tabFocusMode = Date.now() + 2000`), and while it is active the editor's key bindings do not capture Tab (`InputState.keydown` returns early for keyCode 9), so the browser moves focus normally. `Ctrl-m` toggles a permanent tab-focus mode (`toggleTabFocusMode`, in the default keymap). The hatch also works inside the shadow root (page C). **Gate (b) passes**, and the island only has to document it next to the editor (AC-4.1, AC-4.3).

### 6.4 Accessibility (NFR-UI-02)

- The editor's focusable element exposes `role="textbox"` with accessible name **"Query"** (from `aria-labelledby` pointing at the visible label) and accessible description = the escape-hatch help text (from `aria-describedby`) — measured in Chrome's accessibility tree (AC-5.1). *Firefox: the AX-tree readout is unsupported over BiDi; unverified there.*
- **axe-core 4.14.1** (WCAG 2.0/2.1 A + AA rule tags) reported **0 violations, 24 passes** on pages A and B, in **both** browsers. (axe-core was run here as spike evidence; browser-based axe automation remains deferred for the implementation per ADR 0117, decision 1. axe on the shadow-root page C was not run — *unverified*, section 11.)

## 7. YASQE fallback results (page D, both browsers identical)

`@triply/yasqe` 4.2.28 (CodeMirror 5.65.21 base) with its default configuration, under the same strict CSP as page A:

- **CSP**: one violation — `connect-src` blocks a run-time fetch to **`http://prefix.cc/popular/all.file.json`**. The URL is YASQE's own default (`@triply/yasqe/src/defaults.ts`, the default prefixes resource). Under SPieGeL's policy this fetch is blocked, which breaks its prefix autocompletion, and it is a third-party run-time request, which ADR 0025, decision 6, rules out independently of CSP.
- **Inline styles**: 19–20 elements in the body carry `style` attributes (sample: `height: 300px;`). They were set through CSSOM/`cssText` and were **not** blocked by either browser (section 5) — so the ADR's CodeMirror-5 inline-style risk did **not** materialise as CSP violations in the two tested browsers. The attributes are still inline styles in the DOM (an NFR-UI-03 hygiene concern), and Safari is *unverified*.
- **Keyboard**: Tab inserts a literal tab character (CM5 `defaultTab`) and focus **stays** in the editor — the keyboard trap the Flux team raised is **confirmed**. Escape blurs the input field (YASQE's default `extraKeys` binds `Esc` to `getInputField().blur()`), dropping focus to `<body>` — the user loses their place; a following Tab then reaches the next control (the share button). A de facto escape exists, but it is an undocumented blur-to-body, not a controlled move to the next element.
- **Bundle**: larger than CodeMirror 6 (section 8).

**Finding: gate (b) fails for YASQE as shipped** (Tab trap; the blur-on-Escape is a workaround, not a designed hatch), and its default third-party fetch conflicts with ADR 0025, decision 6. Configuring both away would mean owning a fork-like configuration of a CM5-based editor — exactly what ADR 0124, decision 1, rejected for the SIB component.

## 8. Bundle sizes (measured)

Built with esbuild 0.28.2 (`--bundle --minify --format=iife --target=es2022`), measured with `wc -c` and `gzip -9`:

| Asset | Raw | gzip-9 |
|---|---|---|
| `island.js` — CodeMirror 6 + SPARQL mode + island wiring | **310,334 B** | **101,171 B** |
| `yasqe-island.js` — YASQE + CM5 + dependencies | **510,792 B** | **131,050 B** |
| `styles.css` (spike page styles) | 1,061 B | 566 B |
| `yasqe.min.css` (YASQE's own stylesheet) | 11,597 B | 3,005 B |

Composition of the CodeMirror 6 bundle (minified contribution, esbuild metafile): `@codemirror/view` 176,325 B (56.8%), `@codemirror/state` 47,022 B (15.2%), `@codemirror/commands` 23,240 B (7.5%), `@codemirror/language` 22,803 B (7.3%), `@lezer/common` 20,659 B (6.7%), `@lezer/highlight` 7,084 B (2.3%), `@codemirror/legacy-modes` 3,567 B (1.1%, including the SPARQL mode), `style-mod` 2,507 B, `@marijn/find-cluster-break` 2,329 B, the island wiring itself 1,686 B (0.5%), `@codemirror/streamparser` 1,605 B, `w3c-keyname` 1,495 B. No search or autocomplete packages are included; a production pin can trim further (e.g. line numbers) if wished.

**Gate (c)**: both bundles are acceptable for two pages that load them behind immutable caching (the `static` endpoint kind); CodeMirror 6 is the smaller of the two. The island wiring itself is under 2 kB minified — the weight is the editor library, as expected.

## 9. Go/no-go recommendation

**GO — pin CodeMirror 6** (versions in section 4) as the editor library for the feature 096 implementation, **conditional on adopting one of the three measured CSP mitigations** for style-mod's run-time `<style>` injection. In order of preference:

1. **Mount the editor inside a shadow root (page C).** Zero CSP violations in both browsers with the policy unchanged (`default-src 'self'; script-src 'self'; style-src 'self'` — inside AC-3.1's letter), and **no `<style>` element exists in the DOM at all** (constructed stylesheets), which satisfies NFR-UI-03's "no inline style blocks" literally. It also matches the Flux convention of web components with shadow roots. Costs to design in: page-level CSS no longer pierces the editor (island chrome styles move inside the shadow root or use CSS custom properties), and the mount markup, jsoup guards and byte-pins must account for the shadow host.
2. **Per-response nonce in `style-src` + `EditorView.cspNonce` (page B).** Zero violations in both browsers, full highlighting. Costs: the handler must generate a nonce per response and the template must carry it (a `<meta>` or data attribute); `style-src` gains a nonce — no `'unsafe-inline'`, but an inline `<style>` block does exist in the DOM, which sits uneasily with NFR-UI-03's literal wording and with AC-3.1's "at most `script-src 'self'`". This needs an explicit product decision and a spec-text update.
3. **Pinned `sha256` hash of the generated style content in `style-src` (page E).** Zero violations in both browsers — notably the **same hash in Chrome and Firefox**, so one pin serves both. Costs: no runtime machinery, but the hash covers the exact generated CSS of the pinned bundle and must be recomputed and re-pinned on every library update (a deliberate, reviewable change, like any pin update); same NFR-UI-03 wording tension as the nonce.

**Rejected: the strictest policy without mitigation (page A)** — one CSP violation and no visible highlighting; the editor stays functional but unstyled, which fails AC-3.4.

**NO-GO — pinned YASQE as the phase-1 library.** The measured Tab trap (WCAG 2.1.2), the default third-party fetch to `prefix.cc` (blocked by SPieGeL's CSP and ruled out by ADR 0025, decision 6) and the larger bundle independently disqualify it; the spike shows CodeMirror 6 meets the Flux wrapper needs, so the ADR's fallback is not needed. Recorded honestly: YASQE's run-time inline styles did **not** trigger CSP violations in the two tested browsers (CSSOM/`cssText` writes are exempt, section 5), so the ADR's CodeMirror-5 style risk should be re-worded when ADR 0124 is next touched — the disqualifying findings are the keyboard trap and the third-party fetch, not style blocking.

**Product decisions this spike feeds** (spec 096, "Open Choices"): choice 2 (editor library) is answered — CodeMirror 6; choice 8 (escape hatch) is answered — Esc then Tab, native to CM6, documented next to the editor; AC-3.1/AC-3.4 and NFR-UI-03's wording need the mitigation choice above recorded explicitly (recommended: shadow root, which needs no policy change at all).

## 10. Revalidation points for the post-089 implementation

In addition to ADR 0124 decision 9's RP-1 to RP-6 (which this spike assumes: the spike pages already mirror the post-089 markup — skip link, `<main id>`, negotiated `pageLang`):

- **RP-7 CSP mitigation choice.** Whatever mitigation section 9 chooses must be re-verified in the implementation's browser check on the real post-089 templates (AC-3.4): zero `securitypolicyviolation` events, visible highlighting, working Esc-then-Tab. If the hash route is chosen, the hash must be recomputed on every library pin update; if the nonce route is chosen, the jsoup helper (RP-3) must treat the nonced `<style>` as allowed-but-monitored rather than adding it to the inline-script exception list.
- **RP-8 Shadow-DOM specifics (if chosen).** Re-check: axe-core inside the shadow root (*unverified* in this spike), the accessibility tree name/description across the shadow boundary, focus order in and out of the host, and that the feature 089 jsoup structural helper can still see the label/help wiring (it may need to pierce the shadow host or assert on the host markup).
- **RP-9 Browser matrix.** This spike measured Chrome 147 and Firefox 162 only. Safari (and older browser versions in the field) are *unverified*; the CSSOM/`cssText` exemption and the constructed-stylesheet path are the pieces most likely to differ. Re-run the probe (section 5) per supported browser before pinning.
- **RP-10 Pin updates.** Any update of the pinned versions in section 4 invalidates this spike's measurements (bundle size, style content hash, keymap behaviour); re-run the spike commands on the new pin before merging the update.
- **RP-11 No-JS and form contract.** Re-verify on the real templates: no-JavaScript baseline (AC-1.1–1.4), textarea sync and real form submission (AC-2.2, AC-7.1) — measured here only on the spike pages.
- **RP-12 Interface texts.** The island chrome texts (editor accessible name, escape-hatch help, prefix-insert label) must come from the `InterfaceTexts` bundles in the negotiated language (AC-4.3, AC-5.3, RP-4); the spike used hardcoded English strings.

## 11. Unverified items (explicitly not measured)

- **Safari** (and any browser other than Chrome 147 / Firefox 162): not tested.
- **Firefox no-JavaScript baseline**: not run (WebDriver BiDi cannot disable JavaScript); measured in Chrome only.
- **Firefox accessibility tree readout**: unsupported over BiDi; the accessible name/description was verified in Chrome only (axe-core did run in Firefox: 0 violations).
- **axe-core on the shadow-root page (C)**: not run.
- **Monaco, Ace, CodeJar**: static assessment only; no browser measurements, no bundle measurements.
- **Chrome's inline event-handler check at invocation time**: the probe set an `onclick` attribute but never invoked it; Firefox blocked it at set time, Chrome did not report at set time.
- **Screen-reader behaviour with real assistive technology** (NVDA/JAWS/VoiceOver): not tested; only the accessibility tree and axe-core were measured.
- **Long editing sessions, IME composition, very large queries**: not tested.

## 12. Evidence inventory

All raw evidence is in the throwaway spike directory `/tmp/spiegel-editor-spike` (not committed; re-creatable with the commands in section 2):

| File | Contents |
|---|---|
| `spike-results-chrome.json`, `spike-results-firefox.json` | main driver output: pages A/B/C/D, CSP violations, console errors, DOM state, highlighting, prefix/example/typing checks, keyboard sequences, AX tree, axe-core, form submission, no-JS baseline |
| `spike-extra-chrome.json`, `spike-extra-firefox.json` | CSP probe results, shadow-aware page C re-measurement, refined YASQE keyboard measurement |
| `spike-hash-chrome.json`, `spike-hash-firefox.json` | page E (hash mitigation) results |
| `meta-island.json` | esbuild metafile (bundle composition) |
| `build.sh`, `server.mjs`, `src/island.js`, `src/yasqe-island.js`, `public/*.html`, `public/probe.js`, `public/styles.css`, `test/run-spike.mjs`, `test/run-extra.mjs`, `test/run-hash.mjs` | the exact spike sources |
| `package-lock.json` | the exact resolved versions (section 4) |

Measurement notes: the first page-C run in the main driver under-reported (document-level selectors do not pierce a shadow root); the corrected shadow-aware measurements in `run-extra.mjs` are the ones reported here. The single Chrome console 404 on the first page load is favicon noise, not a CSP issue. Firefox's console messages appeared in Dutch (the machine's locale); the violation data itself is locale-independent.

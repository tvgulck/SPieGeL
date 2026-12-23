# Feature 078: Dutch interface texts — the `nl` bundle the product owner chose (FR-HTML-12, ADR 0106)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/078-dutch-interface-texts` (feature 078)

---

## Problem Statement

FR-HTML-12 wants a visitor to read HTML pages in one of the languages a domain offers, and the
choice applies both to the data (which label is chosen first, FR-HTML-10) and to the interface
texts — block titles, buttons, messages — which must live in translation files, not in templates.
Feature 072 ([ADR 0100](../../adr/0100-multilingual-interface-texts.md)) was the first phase of the
interface texts: the `boolean` renderer's `yes`/`no` and the status banner's `Status:`/`Successor:`
labels follow the negotiated page language from module-local resource bundles. Feature 074 ([ADR
0102](../../adr/0102-interface-texts-phase2.md)) was the second phase: the eleven remaining fixed
labels of the description templates follow the same language through the same bundles. Both phases
deliberately shipped no bundle for the default language, because the standing byte-identical
constraint forbade changing the default-language pages, and both named translating the default
language a later phase that intentionally changes those pages — "a separate product decision".

This feature is that decision, taken by the product owner: **the `nl` bundle ships.** The default
page language is `nl` (ADR 0039), so the pages negotiated in Dutch — the large majority of page
views on a Flemish domain — now intentionally render Dutch interface texts instead of the current
English words. The visible change is the point of the feature.

## Goals

- **The default language renders Dutch on purpose.** Every page negotiated in `nl` shows the Dutch
  interface texts: `ja`/`nee`, `Status:`/`Opvolger:`, `Type:`, `Bekijk op kaart`, `Collectie`,
  `Doorzoek deze lijst:`, `Zoeken`, `Lijsten`, `Inkomende relaties`, `Hiërarchie`, `Ook beschikbaar
  als`, `Fragmenten`, `Licentie:` — the yes/no and status/successor labels of feature 072 and the
  eleven labels of feature 074, every key translated.
- **The texts come from the same module-local resource bundles**, resolved per request by the
  existing `InterfaceTexts` class — **not from new tenant configuration**: the shared configuration
  records, `application.yml` and the bootstrap are untouched, and no code changes at all (only
  documentation comments that had become untrue are updated).
- **The fallback rules are unchanged**: a language without a bundle falls back to the base bundle as
  a whole; a key missing from a language bundle falls back per key (to the base bundle's value, or
  through a regional tag to its base language's bundle); a regional tag falls back through its base
  language (`nl-BE` → `nl`); the JVM's default locale never takes part; a key missing everywhere
  fails fast as a packaging error.
- **Every other language is unchanged**: the `fr` and `de` bundles are untouched, `en` and every
  other unbundled language still render the base bundle's words byte-identical to before, and which
  language is negotiated (`?lang=`, then `Accept-Language`, then the tenant's default) does not
  change — nor do `Content-Language`, `Vary`, the cache key or the RDF answers.
- **The data labels are untouched**: they keep following the tenant's language priority (ADR 0039);
  only the interface texts follow the page language.
- **The change is pinned deliberately**: the byte-pin tests that asserted the old English words
  under `nl` are updated to pin the Dutch output; the tests for other languages stay unchanged.

## Non-Goals

- **Reverting or avoiding the visible change**: the product owner decided that Dutch pages render
  Dutch; the byte-identical constraint of ADR 0100/0102 is lifted for the default language by that
  decision, and only for it.
- **Changing which language is negotiated**, the `Content-Language`/`Vary` behaviour, the cache key
  or the RDF answers.
- **Changing `ContentNegotiator`** or the content type: the pre-existing observation stands that the
  HTML bodies are UTF-8 while the content type carries no charset parameter; browsers rely on the
  templates' `<meta charset="utf-8">`, and the tests decode the bodies as UTF-8 explicitly.
- **Language negotiation on the pages that do not negotiate today** (the dataset description and the
  SPARQL result pages hardcode `pageLang` `"nl"`): they render Dutch now because they resolve the
  same bundles, but wiring negotiation there is a separate concern.
- **The fixed texts of the other templates** (collection, front page, portal, search, events,
  editor, SPARQL, error): their handlers build their own models; wiring the texts through those
  handlers is a later phase per template family over the same bundles (ADR 0102, decision 5).
- **Tenant-configurable interface texts**: no new tenant setting.
- **A dedicated `en` bundle**: `en` is still served by the base bundle, its words being the current
  English ones; a dedicated `en` bundle can be added when the base bundle ever diverges.
- **Changes to the shared configuration records, the bootstrap, `application.yml`, the navigation
  files or any handler other than the owned ones.**

## User Stories

### Story 1: Read the page chrome in Dutch

**As a** visitor who reads Dutch
**I want** the interface texts of a page in Dutch when I read the default-language page
**So that** I can read the domain without knowing the fixed English words

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant offering `nl, en, fr, de`, when `GET /doc/…` with no language hints
  (the default language `nl`), then `200` with `Content-Language: nl`, `lang="nl"`, and the page
  chrome in Dutch: the boolean value rendered as `ja`, the banner reading `Status: …` (identical
  word in Dutch) and `Opvolger: <link>`, the type label `Type:` (identical word), the map link
  `Bekijk op kaart`, `<h2>Lijsten</h2>`, `<h2>Inkomende relaties</h2>`, `<h2>Ook beschikbaar
  als</h2>`, `Licentie: <link>`
- [ ] **AC-1.2** Given the same tenant, when `GET /doc/…?lang=nl` asks for Dutch explicitly, then
  the same Dutch words render — the negotiation itself is unchanged
- [ ] **AC-1.3** Given a list page (`?_property=…`), when the page is negotiated in `nl`, then the
  collection heading reads `<h2>Collectie</h2>`, the search-form label `Doorzoek deze lijst:` and
  the submit button `Zoeken`
- [ ] **AC-1.4** Given a concept scheme page, when the page is negotiated in `nl`, then the
  hierarchy block reads `<h2>Hiërarchie</h2>`; given a hash-URI document, then the fragments block
  reads `<h2>Fragmenten</h2>` and a withdrawn term's per-term banner reads `(Status: …; Opvolger:
  <link>)` in both description templates
- [ ] **AC-1.5** Given the dataset description or a SPARQL result page (which hardcode `pageLang`
  `"nl"`), then the page renders the Dutch words too
- [ ] **AC-1.6** Given any negotiated language, then the data labels keep following the tenant's
  language priority (ADR 0039) — only the interface texts follow the page language

### Story 2: Keep every other language exactly as it was

**As a** operator of an existing domain
**I want** the pages in every other language to render exactly as before the feature
**So that** no visitor but the Dutch-reading one sees a change

**Acceptance criteria:**

- [ ] **AC-2.1** Given a page negotiated in `fr` or `de`, then the interface texts are exactly the
  `fr`/`de` bundle's words, byte-identical to before feature 078 — the bundles are untouched
- [ ] **AC-2.2** Given a language without a bundle (`?lang=es`, or `?lang=en` which ships no
  bundle), then the page falls back to the base bundle and carries the current English words,
  byte-identical to before feature 078
- [ ] **AC-2.3** Given an RDF request, then no `Content-Language` header and no interface texts in
  the answer: the lexical forms and all language tags are served as before
- [ ] **AC-2.4** Given any request, then the negotiated language, `Content-Language`, `Vary` and the
  cache key are exactly as ADR 0039 decided — the feature changes words, not negotiation

### Story 3: Trust the fallback when a translation is missing

**As a** maintainer of SPieGeL
**I want** the documented fallback rules to hold now that `nl` has a bundle too
**So that** an incomplete bundle never breaks a page

**Acceptance criteria:**

- [ ] **AC-3.1** Given a key missing from a language bundle, then the lookup falls back per key —
  to the base bundle's value (pinned with the test-only `qaa` bundle), and for a regional Dutch tag
  to the `nl` bundle (pinned with the test-only `nl-BE` bundle, which carries only `boolean.yes`)
- [ ] **AC-3.2** Given a regional tag (`nl-BE`, `fr-BE`), then the base language's bundle applies,
  the same prefix matching the negotiation uses
- [ ] **AC-3.3** Given a key missing from the base bundle too, then the lookup fails fast with
  `MissingResourceException` — a packaging error, not a silent gap

## Technical Design

- **`interface-texts_nl.properties`** (new, `spiegel-adapter-in-rest/src/main/resources`): the Dutch
  translation of all fifteen keys — `boolean.yes=ja`, `boolean.no=nee`, `status.label=Status:`
  (identical word in Dutch, deliberately kept, as the German bundle does), `successor.label=Opvolger:`,
  `type.label=Type:` (identical word in Dutch), `viewOnMap.label=Bekijk op kaart`,
  `collection.label=Collectie`, `listSearch.label=Doorzoek deze lijst:`, `search.label=Zoeken`,
  `lists.label=Lijsten`, `inverseRelations.label=Inkomende relaties`, `hierarchy.label=Hiërarchie`,
  `distributions.label=Ook beschikbaar als`, `fragments.label=Fragmenten`, `licence.label=Licentie:`.
  UTF-8 like the other bundles (`Hiërarchie` is non-ASCII); a value carries no leading or trailing
  space, as the templates keep the whitespace around the words.
- **No code change.** `InterfaceTexts.of(pageLang)` resolves the shipped bundle through the JDK
  `ResourceBundle` exactly like `fr` and `de`; the parent chain gives the per-key fallback and
  `nl-BE` falls back through `nl`. Only the class documentation of `InterfaceTexts` and `HtmlView`
  and the header comment of the base bundle are updated, because their "the default language
  resolves to the base bundle" notes are no longer true; no public signature changes, so
  `spiegel-bootstrap` is unaffected. `DataDrivenRendering`, `DocumentEndpointHandler`, the templates
  and `ContentNegotiator` are untouched.
- **The visible change, scoped.** Every page negotiated in `nl` renders the Dutch words — the
  default-language document pages, list pages, concept scheme pages, hash-URI documents, both
  layouts, and the dataset description and SPARQL result pages that hardcode `"nl"`. A page in a
  language without its own bundle still renders the base bundle's words byte-identical.
- **`interface-texts_nl_BE.properties`** (new, test-only, `src/test/resources`): carries only
  `boolean.yes=nl-BE-yes`, so the unit tests pin the per-key fallback of a regional bundle to the
  `nl` bundle — the Dutch link of the parent chain, next to the test-only `qaa` bundle that pins the
  fall-back to the base bundle. No production code and no other test negotiates `nl-BE`.
- **The pin updates, deliberately.** Positive pins that asserted the old English words under `nl`
  move to the Dutch words, keeping the exact byte sequences around them pinned (the `th:block`
  mechanism adds not one byte); negative pins on default-language pages assert the absence of both
  the Dutch and the English word, so they cannot pass vacuously now that the word changed. Tests for
  `fr`, `de`, `en`, `es` and the RDF answers are unchanged. Thirteen pre-existing test classes
  pinned the old words and are updated; the suite was green before (424 tests) and is green after
  (427 tests).
- **UTF-8 decoding in the tests.** The HTML answers are written as UTF-8 bytes while the content
  type carries no charset parameter, so the mock response's default `getContentAsString()` would
  decode them as ISO-8859-1 and mojibake non-ASCII translations. The Dutch assertions decode the
  bodies as UTF-8 explicitly (`new String(bytes, StandardCharsets.UTF_8)`), the pattern feature 074
  introduced — needed here for `Hiërarchie`, the one non-ASCII Dutch word.

## Test Strategy

- **`InterfaceTextsTest`** (unit): the base bundle still holds the current words; `nl` resolves to
  the Dutch bundle; **every key in `nl`** is pinned to its Dutch word; the `fr` and `de` bundles are
  unchanged; a language without a bundle (`es`, `en`, `it`) falls back as a whole; a key missing
  from a language bundle falls back per key to the base bundle (test-only `qaa` bundle) **and to the
  `nl` bundle for a regional Dutch tag** (test-only `nl-BE` bundle carrying only `boolean.yes`); a
  regional tag falls back through its base language; case-insensitive and trimmed tags; `null`,
  blank and ill-formed tags resolve to the base bundle.
- **`InterfaceTextsPhase2Test`** (unit and view level): the eleven labels of feature 074 carry a
  fourth, Dutch column in the pinned words; `nl` resolves to it; `nl-BE` falls back per key into the
  `nl` bundle; the full `HtmlView.of` overload carries the Dutch labels on the `texts` map for `nl`
  — including the short overloads that hardcode `"nl"` (the dataset description and the SPARQL
  result pages) — and the base words for a language without a bundle; `fr`/`de` unchanged.
- **`MultilingualInterfaceTextsIntegrationTest`** and **`InterfaceTextsPhase2IntegrationTest`**
  (end to end, MockMvc): the default-language pins now assert the exact byte sequences of the Dutch
  words on every localised block (plain page, list page, concept scheme page, hash-URI documents,
  both layouts, the per-term banners); an explicit `?lang=nl` renders the same Dutch words;
  `?lang=fr`/`?lang=de`/`Accept-Language: fr-BE, nl;q=0.5` are unchanged; `?lang=es`/`?lang=en`
  fall back to the base bundle's words; the visible title keeps the tenant-priority label on a
  translated page; RDF responses carry no `Content-Language` and no interface texts. Bodies are
  decoded as UTF-8 explicitly.
- **The pre-existing byte-pin tests are updated deliberately** where they asserted the old English
  words under `nl`: `DataDrivenRenderingIntegrationTest` (`ja`/`nee` for the boolean renderer),
  `MapsIntegrationTest` and `InteractiveMapsIntegrationTest` (`Bekijk op kaart`, including the
  link-count pin), `ThesaurusHierarchyIntegrationTest` (`Hiërarchie`, decoded as UTF-8),
  `DistributionLinksIntegrationTest` (`Ook beschikbaar als`), `HashUriFragmentsIntegrationTest`
  (`Fragmenten`), `HtmlViewStatusBannerTest` (the view-level banner word and labels for the
  hardcoded `"nl"` views; the `statusBanner` overloads called without an `InterfaceTexts` keep the
  base bundle's words, as pinned there), `WithdrawnResourcesIntegrationTest` and
  `WithdrawnPhase3IntegrationTest` (`Status:`/`Opvolger:`, `ja`, `Fragmenten`, on the document pages,
  the compact layout, the dataset description, the SPARQL result pages and the per-term banners).
  Negative pins on default-language pages assert the absence of both the Dutch and the English word.
- **The full pre-existing REST suite stays green**: 427 tests, 0 failures (424 before the feature,
  plus the three new pins), verified with the module's test command; `fr`, `de`, `en`, `es` and RDF
  pins untouched.

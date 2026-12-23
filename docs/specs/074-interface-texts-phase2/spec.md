# Feature 074: Interface texts phase 2 — the remaining fixed labels of the description templates follow the negotiated page language (FR-HTML-12, ADR 0102)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/074-interface-texts-phase2` (feature 074)

---

## Problem Statement

FR-HTML-12 wants a visitor to read HTML pages in one of the languages a domain offers, and the
choice applies both to the data (which label is chosen first, FR-HTML-10) and to the interface
texts — block titles, buttons, messages — which must live in translation files, not in templates.
Feature 072 (ADR 0100, FR-HTML-12 phase 2) was the first phase of the interface texts: the
`boolean` renderer's `yes`/`no` and the status banner's `Status:`/`Successor:` labels follow the
negotiated page language from module-local resource bundles. Its ADR named the remaining fixed
texts as later phases over the same mechanism and bundles. This feature is the second phase of the
interface texts: the remaining fixed labels of the two description templates, `description.html`
and `description-compact.html` — `Type:`, `View on map`, `Collection`, `Search this list:`,
`Search`, `Lists`, `Incoming relations`, `Hierarchy`, `Also available as`, `Fragments` and
`Licence:` — localised through the same bundles, the same fallback rules and the same
byte-identical constraint.

## Goals

- **The remaining labels of the description templates follow the negotiated page language** of ADR
  0039 — `?lang=`, then `Accept-Language` with quality values and prefix matching, then the
  tenant's default — instead of being fixed in the templates. All eleven labels, on the plain
  document page, the list page, the concept scheme page, the hash-URI documents and both layouts.
- **The texts come from the same module-local resource bundles** as feature 072
  (`interface-texts.properties`, `interface-texts_fr.properties`, `interface-texts_de.properties`),
  resolved per request by the existing `InterfaceTexts` class — **not from new tenant
  configuration**: the shared configuration records, `application.yml` and the bootstrap are
  untouched.
- **The fallback rules are unchanged**: a language without a bundle falls back to the base bundle as
  a whole; a key missing from a language bundle falls back to the base bundle's value per key; a
  regional tag falls back through its base language (`fr-BE` → `fr`); the JVM's default locale never
  takes part; a key missing everywhere fails fast as a packaging error.
- **The current language stays the unchanged default**: the base bundle holds the words the
  templates showed before this feature, and no bundle ships for the default language, so **a page
  negotiated in the default language renders byte-identical to before** — not one byte added or
  changed. The first translations ship for `fr` and `de`; `en` is served by the base bundle today.
- **One wiring point covers every description page**: the labels are resolved in `HtmlView`'s full
  `of` overload — the single view builder behind the document endpoint, the dataset description and
  the SPARQL result pages — so no handler changes are needed and the pages that hardcode `pageLang`
  `"nl"` keep the current words automatically.
- **The data labels are untouched**: they keep following the tenant's language priority (ADR 0039);
  only the interface texts follow the page language. The RDF answers, the cache key, the entity tags
  and the `Content-Language`/`Vary` behaviour are unchanged.

## Non-Goals

- **The fixed texts of the other templates** (collection, front page, portal, search, events,
  editor, SPARQL, error): their handlers build their own models, outside this feature's owned
  files; wiring the texts through those handlers is a later phase per template family over the same
  bundles and fallback.
- **Translating the default language** (`nl`): no `interface-texts_nl.properties` ships in this
  phase, because translating it would change the default-language pages on purpose — that is a
  separate product decision, not this one.
- **Tenant-configurable interface texts**: no new tenant setting.
- **Language negotiation on the pages that do not negotiate today** (the dataset description and
  the SPARQL result pages hardcode `pageLang` `"nl"`): they keep the current words; wiring
  negotiation there is a separate concern.
- **Localising punctuation separators** (the colons after nested predicates and inverse-relation
  links, the commas between values, the brackets around a per-term banner): they stay in the
  templates.
- **A language switcher in the page** and **literal-language negotiation in RDF responses**:
  front-end work and a separate concern, as in spec 012.
- **Changes to the shared configuration records, the bootstrap, `application.yml`, the navigation
  files or any handler other than the owned ones.**

## User Stories

### Story 1: Read the page chrome in your language

**As a** visitor who reads French or German
**I want** the labels of a description page in my language when I ask for that page
**So that** I can read the domain without knowing the fixed words

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant offering `nl, en, fr, de`, when `GET /doc/…?lang=fr` with `Accept:
  text/html`, then `200` with `Content-Language: fr`, `lang="fr"`, and the page chrome in French:
  `Voir sur la carte` on the map link, `<h2>Listes</h2>`, `<h2>Relations entrantes</h2>`,
  `<h2>Hiérarchie</h2>` on a concept scheme page, `<h2>Également disponible en</h2>`, while
  `Type:`, `Collection`, `Fragments` and `Licence:` keep their (identical) French words
- [ ] **AC-1.2** Given the same tenant, when `GET /doc/…?lang=de`, then the chrome reads `Typ:`,
  `Auf der Karte anzeigen`, `<h2>Listen</h2>`, `<h2>Eingehende Beziehungen</h2>`,
  `<h2>Hierarchie</h2>`, `<h2>Auch verfügbar als</h2>`, `Lizenz:`, and on a list page
  `<h2>Kollektion</h2>`, `Diese Liste durchsuchen:` and the `Suchen` button
- [ ] **AC-1.3** Given the same tenant, when `Accept-Language: fr-BE, nl;q=0.5` decides the
  language, then the interface texts are French and the response carries `Vary: Accept-Language`,
  as in ADR 0039
- [ ] **AC-1.4** Given a list page (`?_property=…`), when the page is negotiated in `fr` or `de`,
  then the collection heading, the search-form label and the submit button are translated
- [ ] **AC-1.5** Given the compact layout, when the page is negotiated in `fr` or `de`, then its
  labels (`Type:`, `Fragments`, `Licence:`) follow the page language too
- [ ] **AC-1.6** Given any negotiated language, then the data labels keep following the tenant's
  language priority (ADR 0039) — only the interface texts follow the page language

### Story 2: Keep every existing page byte-identical

**As a** operator of an existing domain
**I want** the pages in the default language to render exactly as before the feature
**So that** no visitor sees a change they did not ask for

**Acceptance criteria:**

- [ ] **AC-2.1** Given a tenant whose default language is `nl`, when `GET /doc/…` with no language
  hints, then the page carries the current words — the exact byte sequences are pinned per block:
  `<p>\n        Type: <span>…</span>\n      </p>`, `>View on map</a>`, `<h2>Lists</h2>`,
  `<h2>Incoming relations</h2>`, `<h2>Hierarchy</h2>`, `<h2>Also available as</h2>`,
  `<h2>Fragments</h2>`, `<h2>Collection</h2>`, `Search this list: <input…`,
  `<button type="submit">Search</button>`, `Licence: <a href="…">` — byte-identical to before
  feature 074
- [ ] **AC-2.2** Given a language without a bundle (`?lang=es`, or `?lang=en` which ships no
  bundle), then the page falls back to the base bundle and carries the current words, byte-identical
  to the default language's page
- [ ] **AC-2.3** Given a page without one of the blocks (no types, no geometry, no lists, no
  fragments, no licence), then that block renders nothing, as before — the label mechanism adds
  nothing where no block stands
- [ ] **AC-2.4** Given the dataset description or a SPARQL result page (which hardcode `pageLang`
  `"nl"`), then the page keeps the current words, byte-identical to before
- [ ] **AC-2.5** Given an RDF request, then no `Content-Language` header and no interface texts in
  the answer: the lexical forms and all language tags are served as before

### Story 3: Add a language without touching code

**As a** maintainer of SPieGeL
**I want** a new language to be one properties file
**So that** translations grow without a release of the rendering code

**Acceptance criteria:**

- [ ] **AC-3.1** Given a new `interface-texts_<lang>.properties` on the module's classpath, when a
  page is negotiated in `<lang>`, then its keys are used and every key the file does not carry falls
  back to the base bundle's value
- [ ] **AC-3.2** Given a regional tag (`fr-BE`), then the base language's bundle applies (`fr`), the
  same prefix matching the negotiation uses
- [ ] **AC-3.3** Given a key missing from the base bundle too, then the lookup fails fast with
  `MissingResourceException` — a packaging error, not a silent gap

## Technical Design

- **`InterfaceTexts`** (extended, `…adapter.in.rest.endpoint`): eleven new key constants —
  `TYPE_LABEL` (`type.label`), `VIEW_ON_MAP_LABEL` (`viewOnMap.label`), `COLLECTION_LABEL`
  (`collection.label`), `LIST_SEARCH_LABEL` (`listSearch.label`), `SEARCH_LABEL` (`search.label`),
  `LISTS_LABEL` (`lists.label`), `INVERSE_RELATIONS_LABEL` (`inverseRelations.label`),
  `HIERARCHY_LABEL` (`hierarchy.label`), `DISTRIBUTIONS_LABEL` (`distributions.label`),
  `FRAGMENTS_LABEL` (`fragments.label`), `LICENCE_LABEL` (`licence.label`). The resolution mechanism
  and fallback of ADR 0100 are unchanged. Bundles: the base bundle gains the eleven current words;
  `interface-texts_fr.properties` and `interface-texts_de.properties` gain their translations.
- **`HtmlView`** (extended): the full `of` overload resolves the eleven labels once per page from
  `InterfaceTexts.of(pageLang)` and puts them on the view as one `texts` map (`typeLabel`,
  `viewOnMapLabel`, `collectionLabel`, `listSearchLabel`, `searchLabel`, `listsLabel`,
  `inverseRelationsLabel`, `hierarchyLabel`, `distributionsLabel`, `fragmentsLabel`,
  `licenceLabel`; every key always present). Every `of` overload chains to the full one, so the
  document endpoint, the dataset description and the SPARQL result pages all receive the map with no
  handler change; the latter two hardcode `"nl"` and resolve to the base bundle. No public signature
  changes; `DocumentEndpointHandler` and `DataDrivenRendering` are untouched.
- **Templates**: each fixed word in `description.html` and `description-compact.html` becomes
  `<th:block th:text="${texts…}">word</th:block>` inline on the same line — Thymeleaf strips
  `th:block` without a trace and no line is added or removed (an added line would keep its
  whitespace in the output), so the base-bundle words reproduce the previous bytes exactly and the
  surrounding whitespace stays in the template.
- **Fallback summary** (unchanged from ADR 0100): language without a bundle → base bundle; key
  missing in a language bundle → base bundle's value; regional tag → base language; JVM default
  locale → never; key missing everywhere → `MissingResourceException` (packaging error).
- **Scope boundary**: the other templates keep their fixed words until their own handlers pass the
  texts through (later phases, ADR 0102 decision 5).

## Test Strategy

- **`InterfaceTextsPhase2Test`** (unit and view level): the base bundle holds the current words for
  every new key; `nl` (the default language) resolves to the base bundle; the `fr` and `de` bundles
  translate every key; a language without a bundle (`es`, `en`, `it`) falls back as a whole; a key
  missing from a language bundle falls back per key (the test-only `interface-texts_qaa.properties`
  for the private-use tag `qaa`, carrying only `boolean.yes` and `type.label`); a regional tag falls
  back through its base language; case-insensitive and trimmed tags; `null`, blank and ill-formed
  tags resolve to the base bundle; and the view contract — the full `HtmlView.of` overload carries
  all eleven labels on the `texts` map in the page language (`fr`, `de`), the current words for
  `nl` and for a language without a bundle, and the short overloads that hardcode `"nl"` likewise.
- **`InterfaceTextsPhase2IntegrationTest`** (end to end, MockMvc): a tenant offering `nl, en, fr,
  de` with a large property, an inverse-able predicate, a map viewer template, a distribution rule,
  the hierarchy enabled, a licence and two layout rules, so every localised block renders;
  byte-identical default pins on the exact byte sequences of every block (plain page, list page,
  concept scheme page, hash-URI documents, both layouts); `?lang=fr` and `?lang=de` translate each
  text; `Accept-Language: fr-BE, nl;q=0.5` negotiates French with `Vary: Accept-Language`;
  `?lang=es`/`?lang=en` fall back to the current words; the visible title keeps the tenant-priority
  label on a translated page; RDF responses carry no `Content-Language` and no interface texts.
  Response bodies are decoded as UTF-8 in the tests: the HTML answers are written as UTF-8 bytes
  while the content type carries no charset parameter, so the mock response's default decoding
  would mojibake non-ASCII translations.
- **The pre-existing REST adapter suite stays green** (402 tests with the new ones), among them the
  byte-sequence pins of features 060/068/072 (`<p>Status: <span><span>yes</span></span></p>`,
  `; Successor: <a href="…"`, `<h2>Hierarchy</h2>`, `<h2>Fragments</h2>`, the `View on map` counts)
  that guard the template edits; the byte-identity of the edits was additionally verified by
  rendering both templates before and after the change and diffing the default-language output.

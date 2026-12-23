# Feature 084: Interface texts phase 3 — the remaining templates follow the negotiated page language (FR-HTML-12, ADR 0112)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/084-remaining-templates` (feature 084)

---

## Problem Statement

FR-HTML-12 wants a visitor to read HTML pages in one of the languages a domain offers, and the
choice applies both to the data (which label is chosen first, FR-HTML-10) and to the interface
texts — block titles, buttons, messages — which must live in translation files, not in templates.
Feature 072 ([ADR 0100](../../adr/0100-multilingual-interface-texts.md)) was the first phase of the
interface texts: the `boolean` renderer's `yes`/`no` and the status banner's `Status:`/`Successor:`
labels follow the negotiated page language from module-local resource bundles. Feature 074 ([ADR
0102](../../adr/0102-interface-texts-phase2.md)) was the second phase: the eleven remaining fixed
labels of the description templates follow the same language through the same bundles, carried on
the view as the `texts` map that `HtmlView` builds. Feature 078 ([ADR
0106](../../adr/0106-dutch-interface-texts.md)) shipped the `nl` bundle, so the default language
renders Dutch on purpose.

Both ADRs named the fixed texts of the other templates as later phases over the same mechanism and
the same fallback, "each wiring its handler's model the way this feature wired `HtmlView`" — phases
feature 074 could not reach because those handlers were outside its owned files. This feature is
that next phase: the fixed texts of the **collection, front page, portal, search, editor and error
templates** become interface texts of the negotiated page language, resolved by each of those
handlers from `InterfaceTexts.of(pageLang)` and rendered through inline `th:block` edits, exactly as
feature 074 did for the description templates.

## Goals

- **The fixed texts of the six template families follow the negotiated page language** of ADR 0039 —
  `?lang=`, then `Accept-Language` with quality values and prefix matching, then the tenant's
  default — instead of being fixed in the templates and the handlers: the collection page's members
  heading, empty note and licence label; the front page's failed-block note, licence label and link
  labels; the portal page's discovery-failure note; the search page's form label, button, title
  word, results heading and unavailable/failed/no-results notes; the editor page's title and heading
  words, query label, run button, example-queries/sources/results headings and notes; the error
  page's request-id label and licence label.
- **The texts come from the same module-local resource bundles** as features 072/074/078
  (`interface-texts.properties`, `interface-texts_fr.properties`, `interface-texts_de.properties`,
  `interface-texts_nl.properties`), resolved per request by the existing `InterfaceTexts` class —
  **not from new tenant configuration**: the shared configuration records, `application.yml` and the
  bootstrap are untouched.
- **The fallback rules are unchanged**: a language without a bundle falls back to the base bundle as
  a whole; a key missing from a language bundle falls back to the base bundle's value per key; a
  regional tag falls back through its base language (`fr-BE` → `fr`); the JVM's default locale never
  takes part; a key missing everywhere fails fast as a packaging error.
- **A page in a language without its own bundle renders byte-identical to before** — not one byte
  added or changed. The base bundle holds the words the pages showed before this feature. The
  default language `nl` is the deliberate exception, as feature 078 decided: it renders Dutch on
  purpose, and the pre-existing pins that pinned the old English words under `nl` are updated
  deliberately.
- **Every public signature stays unchanged**: the constructors and `serve`/`handle` methods that
  `EndpointRouteRegistrar` wires, and `HtmlErrorPages.render`'s exact signature, so no caller
  changes. Negotiation, the cache key, the entity tags and the `Content-Language`/`Vary` behaviour
  are unchanged.
- **The data labels are untouched**: they keep following the tenant's language priority (ADR 0039);
  only the interface texts follow the page language. The RDF answers are untouched.

## Non-Goals

- **The event and SPARQL templates**: their handlers (`EventsEndpointHandler`,
  `SparqlEndpointHandler`) belong to features 083 and 081 and keep their fixed words until those
  features wire the texts through — later phases over the same bundles and the same fallback. The
  description templates were localised in feature 074.
- **The editor's multi-line introduction paragraph, its sources-list item and its client-side script
  strings**: the paragraph is prose with an embedded link and version whose whitespace a properties
  value cannot reproduce; the sources-list item's word holds an apostrophe, which `th:text` escapes
  as `&#39;` (so it cannot render byte-identical through `th:block`); the script strings are not
  server-rendered labels. They stay fixed until a later phase rewords them or introduces an
  escaping-safe mechanism.
- **Localising the problem titles and details of the error page** (`Not Found`, `No endpoint matches
  this request`, …): they are the RFC 9457 problem data the callers pass, shared with the
  `application/problem+json` answer, not interface texts.
- **Tenant-configurable interface texts**: no new tenant setting.
- **Changes to negotiation**: which language is negotiated (`?lang=`, then `Accept-Language`, then
  the tenant's default) is unchanged; the error page newly *uses* that existing negotiation (its
  template hardcoded `lang="nl"` before), which ADR 0112 decision 5 records.
- **Localising punctuation separators** (the em-dashes, the quotes around the searched keyword, the
  commas between values): they stay in the templates.
- **A language switcher in the page** and **literal-language negotiation in RDF responses**:
  front-end work and a separate concern, as in spec 012.
- **Changes to the shared configuration records, the bootstrap, `application.yml`, the navigation
  files or any handler other than the owned ones.**

## User Stories

### Story 1: Read the page chrome in your language

**As a** visitor who reads French, German or Dutch
**I want** the labels of the collection, front, portal, search, editor and error pages in my
language when I ask for those pages
**So that** I can read the domain without knowing the fixed words

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant offering `nl, en, fr, de`, when `GET /collection/…?lang=fr` with
  `Accept: text/html`, then `200` with `Content-Language: fr`, `lang="fr"`, `<h2>Membres</h2>` and
  the footer `Licence:` (the same word in French); `?lang=de` gives `<h2>Mitglieder</h2>` and
  `Lizenz:`; the default language gives `<h2>Leden</h2>` and `Licentie:` on purpose (feature 078)
- [ ] **AC-1.2** Given the same tenant, when the front page is negotiated in `fr`, `de` or `nl`,
  then its link labels follow (`Description du jeu de données`, `Datasetbeschreibung`,
  `Datasetbeschrijving`; `Point d’accès SPARQL`, `SPARQL-Endpunkt`, `SPARQL-endpoint`; `Exemple:`,
  `Beispiel:`, `Voorbeeld:` before the example's own name, which is tenant data and stays), the
  failed-block note follows (`N’a pas pu être chargé.`, `Konnte nicht geladen werden.`, `Kon niet
  worden geladen.`) and the footer licence label follows
- [ ] **AC-1.3** Given the same tenant, when the portal page's catalogue discovery fails and the
  page is negotiated in `fr`, `de` or `nl`, then the note reads `Le catalogue de domaines n’a pas pu
  être chargé ; …`, `Der Domänenkatalog konnte nicht geladen werden; …`, `De domeincatalogus kon
  niet worden geladen; …`
- [ ] **AC-1.4** Given the same tenant, when the search page is negotiated in `fr`, `de` or `nl`,
  then the title word, the form's label and button, the results heading (`Résultats pour "…"`,
  `Ergebnisse für "…"`, `Resultaten voor "…"`) and the unavailable, failed and no-results notes
  follow the page language
- [ ] **AC-1.5** Given the same tenant with the query editor enabled, when `/editor` is negotiated
  in `fr`, `de` or `nl`, then the title and heading words, the query label, the run button, the
  example-queries, sources and results headings and their notes follow the page language, while the
  introduction paragraph, the sources-list item and the script strings stay fixed (Non-Goals)
- [ ] **AC-1.6** Given the same tenant, when an error page (404, 405) is negotiated in `fr`, `de` or
  `nl`, then the request-id label and the licence label follow the page language and the `lang`
  attribute follows the negotiated language, while the problem title and detail stay as the callers
  pass them
- [ ] **AC-1.7** Given any negotiated language, then the data labels keep following the tenant's
  language priority (ADR 0039) — only the interface texts follow the page language — and
  `Accept-Language: fr-BE, nl;q=0.5` negotiates French with `Vary: Accept-Language`, as in ADR 0039

### Story 2: Keep every unbundled-language page byte-identical, and change the default language on purpose

**As a** operator of an existing domain
**I want** the pages in a language without its own bundle to render exactly as before the feature,
and the default-language pages to change only where the product owner decided
**So that** no visitor sees a change they did not ask for

**Acceptance criteria:**

- [ ] **AC-2.1** Given a page negotiated in a language without a bundle (`?lang=es`, or `?lang=en`
  which ships no bundle), then the page falls back to the base bundle and carries the current words,
  byte-identical to before feature 084 — pinned on the exact byte sequences of every localised block
  (`<h2>Members</h2>`, `This collection has no members.`, `Could not be loaded.`,
  `>Dataset description</a>`, `>Example: Count by type</a>`, `Results for "…"`,
  `Search could not be completed.`, `No results.`, `Search is unavailable for this domain.`,
  `<h2>Example queries</h2>`, `No query run yet.`, `Request id:`, `Licence: <a href="…">`)
- [ ] **AC-2.2** Given the default language `nl`, then the pages render the Dutch words on purpose
  (feature 078's decision extended to these templates), and the pre-existing pins that pinned the
  old English words under `nl` are updated deliberately: positive pins move to the Dutch words,
  negative pins assert the absence of both the Dutch and the English word
- [ ] **AC-2.3** Given an error page negotiated in a language without a bundle, then its words are
  byte-identical to before; its `lang` attribute follows the negotiated language (it hardcoded `nl`
  before), as ADR 0112 decision 5 records
- [ ] **AC-2.4** Given an RDF request, then no `Content-Language` header and no interface texts in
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
- [ ] **AC-3.4** Given a translation that needs an apostrophe, then the bundle writes the
  typographic apostrophe `’` (U+2019), which renders as clean UTF-8; the base bundle holds no
  apostrophe, so the base fallback renders byte-identical to the raw template text

## Technical Design

- **`InterfaceTexts`** (extended, `…adapter.in.rest.endpoint`): twenty-four new key constants —
  `MEMBERS_LABEL` (`members.label`), `COLLECTION_EMPTY` (`collection.empty`), `BLOCK_FAILED`
  (`block.failed`), `DATASET_DESCRIPTION_LABEL` (`datasetDescription.label`), `SPARQL_ENDPOINT_LABEL`
  (`sparqlEndpoint.label`), `DOCUMENTS_LABEL` (`documents.label`), `IDENTIFIER_REDIRECTS_LABEL`
  (`identifierRedirects.label`), `EXAMPLE_QUERY_LABEL` (`exampleQuery.label`),
  `PORTAL_DISCOVERY_FAILED` (`portal.discoveryFailed`), `SEARCH_UNAVAILABLE` (`search.unavailable`),
  `SEARCH_RESULTS_FOR` (`search.resultsFor`), `SEARCH_FAILED` (`search.failed`), `SEARCH_NO_RESULTS`
  (`search.noResults`), `EDITOR_TITLE` (`editor.title`), `EDITOR_HEADING` (`editor.heading`),
  `QUERY_LABEL` (`query.label`), `RUN_LABEL` (`run.label`), `EXAMPLE_QUERIES_LABEL`
  (`exampleQueries.label`), `EDITOR_CHOOSE_EXAMPLE` (`editor.chooseExample`), `SOURCES_LABEL`
  (`sources.label`), `EDITOR_SOURCES_NOTE` (`editor.sourcesNote`), `RESULTS_LABEL` (`results.label`),
  `EDITOR_NO_QUERY_RUN` (`editor.noQueryRun`), `REQUEST_ID_LABEL` (`requestId.label`). The
  resolution mechanism and fallback of ADR 0100 are unchanged; the search page reuses
  `SEARCH_LABEL` and the footers reuse `LICENCE_LABEL`. Bundles: the base bundle gains the
  twenty-four current words; `fr`, `de` and `nl` gain their translations.
- **The handlers** (extended, each in `…adapter.in.rest.endpoint` except the error renderer):
  `CollectionEndpointHandler.collectionView`, `PageEndpointHandler.frontPageModel` (with `linksOf`
  taking the resolved texts for the link labels), `PortalEndpointHandler.portalModel`,
  `SearchEndpointHandler.searchModel` and `QueryEditorHandler.editorModel` each resolve
  `InterfaceTexts.of(pageLang)` once per page and put the words their template needs on the model as
  one `texts` map (every key always present: SpEL map access fails on absent keys).
  `HtmlErrorPages.render` (`…adapter.in.rest.model.exception`) keeps its exact signature, resolves
  the page language itself (the tenant's negotiation when the request matched a tenant; `?lang=`
  else the platform default `nl` otherwise) and puts `pageLang` and the `texts` map on the model.
  No public signature changes; `EndpointRouteRegistrar`, the bootstrap and every caller are
  untouched. `HtmlView` and `DataDrivenRendering` need no change.
- **Templates**: each fixed word in `collection.html`, `frontpage.html`, `portal.html`,
  `search.html`, `editor.html` and `error.html` becomes `<th:block th:text="${texts…}">word</th:block>`
  inline on the same line — Thymeleaf strips `th:block` without a trace and no line is added or
  removed (an added line would keep its whitespace in the output), so the base-bundle words
  reproduce the previous bytes exactly and the surrounding whitespace stays in the template. Words
  inside `th:text` expressions (the search title's `Search`, the results heading's `Results for`,
  the editor title's and heading's words) move into the expression as `${texts…}` concatenations,
  keeping the punctuation literals in the template. `error.html`'s hardcoded `lang="nl"` becomes
  `th:attr="lang=${pageLang}"`, as every other template already does.
- **Apostrophe convention**: `th:text` escapes the ASCII apostrophe as `&#39;`; a base-bundle word
  holding one therefore cannot render byte-identical, so the base bundle holds no apostrophe and the
  translated bundles write the typographic apostrophe `’` (U+2019), which renders as clean UTF-8
  like the existing non-ASCII words. The one current word that holds an apostrophe (the editor's
  sources-list item) stays fixed in this phase (Non-Goals).
- **Fallback summary** (unchanged from ADR 0100): language without a bundle → base bundle; key
  missing in a language bundle → base bundle's value; regional tag → base language; JVM default
  locale → never; key missing everywhere → `MissingResourceException` (packaging error).
- **Scope boundary**: the event and SPARQL templates keep their fixed words until features 083 and
  081 wire their handlers (later phases, ADR 0112 decision 6).

## Test Strategy

- **`InterfaceTextsRemainingTemplatesTest`** (unit level): the base bundle holds the current words
  for every new key; `nl` (the default language) resolves to the Dutch bundle; the `fr` and `de`
  bundles translate every key; a language without a bundle (`es`, `en`, `it`) falls back as a whole;
  a key missing from a language bundle falls back per key (the test-only
  `interface-texts_qaa.properties` for the private-use tag `qaa`); a regional tag falls back through
  its base language (including `nl-BE` → the test-only `nl-BE` bundle → per key into `nl`);
  case-insensitive and trimmed tags; `null`, blank and ill-formed tags resolve to the base bundle;
  and the base bundle holds no apostrophe or other `th:text`-escaped character.
- **`InterfaceTextsRemainingTemplatesIntegrationTest`** (end to end, MockMvc): a tenant offering
  `nl, en, fr, de` with every owned endpoint kind (page, portal, collection, search, document,
  SPARQL), the query editor enabled, a licence, an example query and a failing front-page block,
  plus a second tenant without a data source for the unavailable-search note; per page and per
  language (`nl` default, `fr`, `de`, `es` base fallback) the translated words are pinned present
  and the other languages' words absent; the base-fallback pins assert the exact byte sequences of
  every localised block; the editor's fixed prose, sources-list item and script strings are pinned
  unchanged in every language; the error page is pinned per language including its `lang` attribute;
  `Accept-Language: fr-BE, nl;q=0.5` negotiates French with `Vary: Accept-Language`; RDF responses
  carry no `Content-Language` and no interface texts. Response bodies are decoded as UTF-8
  explicitly: the HTML answers are written as UTF-8 bytes while the content type carries no charset
  parameter, so the mock response's default decoding would mojibake the non-ASCII translations
  (`Hiérarchie`-style words, `é`, `ü`, the typographic apostrophe).
- **Byte-identity verification**: every owned page was rendered before and after the change (a
  temporary capture harness, since removed) and the outputs diffed — byte-identical for the base
  fallback on every page except the error page's `lang` attribute (ADR 0112 decision 5), and exactly
  the intended word substitutions for `nl`, `fr` and `de`.
- **Deliberate pin updates** in the pre-existing suite (ADR 0106's pattern): the pins that pinned
  the old English words on default-language pages move to the Dutch words, and negative pins assert
  the absence of both languages — `FrontPageBlocksIntegrationTest` (the failed-block note),
  `SparqlEditorIntegrationTest` (the front-page example link), `PortalDiscoveryIntegrationTest` (the
  portal note), `SearchIntegrationTest` (the results heading, the failed and unavailable notes),
  `CrossSourceSearchIntegrationTest` (the failed note) and `QueryEditorIntegrationTest` (the
  example-queries heading, decoded as UTF-8 explicitly for the typographic apostrophe).
- **The full pre-existing REST adapter suite stays green** after those deliberate updates: 449 tests
  (427 pre-existing + 22 new), among them the byte-sequence pins of features 060/068/072/074 that
  guard the description templates, which this feature does not touch.

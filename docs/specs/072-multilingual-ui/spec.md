# Feature 072: Multilingual interface texts — the boolean yes/no and the status banner labels follow the negotiated page language (FR-HTML-12, phase 2)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/072-multilingual-ui` (feature 072)

---

## Problem Statement

FR-HTML-12 wants a visitor to read HTML pages in one of the languages a domain offers, and the choice applies both to the data (which label is chosen first, FR-HTML-10) and to the interface texts — block titles, buttons, messages — which must live in translation files, not in templates. Phase 1 (feature 012, ADR 0039) negotiated the page language per request (`?lang=`, then `Accept-Language`, then the tenant's default) and applied it to the `<html lang>` attribute and `Content-Language`, but left the interface texts fixed; its spec named translated UI strings a non-goal. ADR 0058 named the localisation of the `boolean` renderer's fixed `yes`/`no` as a later phase of FR-HTML-12. This feature is that phase, starting with the two groups of fixed texts that exist today: the `boolean` renderer's `yes`/`no` and the status banner's `Status:`/`Successor:` labels (feature 060's document-level banner and feature 068's per-term banner in hash-URI documents, in both description templates).

## Goals

- **The interface texts follow the negotiated page language** of ADR 0039 — `?lang=`, then `Accept-Language` with quality values and prefix matching, then the tenant's default — instead of being fixed in code and templates. Phase 2 starts with the `boolean` renderer's yes/no and the status/successor banner labels, on the document-level banner and the per-term banner, in `description.html` and `description-compact.html`.
- **The texts come from module-local resource bundles** of the REST adapter (`interface-texts.properties` and `interface-texts_<lang>.properties`), resolved per request by a new `InterfaceTexts` class — **not from new tenant configuration**: the shared configuration records, `application.yml` and the bootstrap are untouched.
- **A documented fallback when a translation is missing**: a language without a bundle falls back to the base bundle as a whole; a key missing from a language bundle falls back to the base bundle's value per key; the JVM's default locale never takes part, so the words depend only on the negotiated language and the shipped files; a regional tag falls back through its base language (`fr-BE` → `fr`).
- **The current language stays the unchanged default**: the base bundle holds the words the pages showed before this feature, and no bundle ships for the default language in this phase, so **a page negotiated in the default language renders byte-identical to before** — not one byte added or changed. The first translations ship for `fr` and `de`; `en` is served by the base bundle today.
- **The data labels are untouched**: they keep following the tenant's language priority (ADR 0039); only the interface texts follow the page language. The RDF answers, the cache key, the entity tags and the `Content-Language`/`Vary` behaviour are unchanged.

## Non-Goals

- **The remaining fixed interface texts** (`Type:`, `View on map`, `Collection`, `Search`, `Lists`, `Incoming relations`, `Hierarchy`, `Also available as`, `Fragments`, `Licence:`, and the texts of the collection, search, portal, events, editor, SPARQL and error templates): later phases over the same mechanism and bundles.
- **Translating the default language** (`nl`): no `interface-texts_nl.properties` ships in this phase, because translating it would change the default-language pages on purpose — that is a later phase, not this one.
- **Tenant-configurable interface texts**: no new tenant setting; should tenant-overridable texts prove indispensable, they are described for a later configuration feature that appends to the shared records.
- **Language negotiation on the pages that do not negotiate today** (the dataset description and the SPARQL result pages hardcode `pageLang` `"nl"`): they keep the current words; wiring negotiation there is a separate concern.
- **A language switcher in the page** and **literal-language negotiation in RDF responses**: front-end work and a separate concern, as in spec 012.
- **Changes to the shared configuration records, the bootstrap, `application.yml` or the navigation files.**

## User Stories

### Story 1: Read the page chrome in your language

**As a** visitor who reads French
**I want** the interface texts of a page in French when I ask for the French page
**So that** I can read the domain without knowing the fixed words

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant offering `nl, en, fr, de` and a resource with an `xsd:boolean` value, a status triple and a successor, when `GET /doc/…?lang=fr` with `Accept: text/html`, then `200` with `Content-Language: fr`, `lang="fr"`, the boolean value rendered as `oui`, the banner reading `Statut: …` and `Successeur: <link>`
- [ ] **AC-1.2** Given the same tenant, when `GET /doc/…?lang=de`, then the boolean value renders as `Ja`/`Nein` and the banner reads `Status: …` (the same word in German, from the `de` bundle) and `Nachfolger: <link>`
- [ ] **AC-1.3** Given the same tenant, when `Accept-Language: fr-BE, nl;q=0.5` decides the language, then the interface texts are French and the response carries `Vary: Accept-Language`, as in ADR 0039
- [ ] **AC-1.4** Given a hash-URI document with a withdrawn term, when the page is negotiated in `fr`, then the per-term banner reads `(Statut: …; Successeur: <link>)` in both description templates
- [ ] **AC-1.5** Given any negotiated language, then the data labels keep following the tenant's language priority (ADR 0039) — only the interface texts follow the page language

### Story 2: Keep every existing page byte-identical

**As a** operator of an existing domain
**I want** the pages in the default language to render exactly as before the feature
**So that** no visitor sees a change they did not ask for

**Acceptance criteria:**

- [ ] **AC-2.1** Given a tenant whose default language is `nl`, when `GET /doc/…` with no language hints, then the page carries the current words — `<span>yes</span>`, `<p>Status: <span><span>yes</span></span></p>`, `<p>Successor: <a href="…">…</a></p>` — byte-identical to before feature 072 (the exact byte sequences are pinned)
- [ ] **AC-2.2** Given a language without a bundle (`?lang=es`, or `?lang=en` which ships no bundle), then the page falls back to the base bundle and carries the current words, byte-identical to the default language's page
- [ ] **AC-2.3** Given a page or a term without a status triple, then it renders byte-identical to before, as in features 060/068 — the label mechanism adds nothing where no banner stands
- [ ] **AC-2.4** Given an RDF request, then no `Content-Language` header and no interface texts in the answer: the lexical forms and all language tags are served as before

### Story 3: Add a language without touching code

**As a** maintainer of SPieGeL
**I want** a new language to be one properties file
**So that** translations grow without a release of the rendering code

**Acceptance criteria:**

- [ ] **AC-3.1** Given a new `interface-texts_<lang>.properties` on the module's classpath, when a page is negotiated in `<lang>`, then its keys are used and every key the file does not carry falls back to the base bundle's value
- [ ] **AC-3.2** Given a regional tag (`fr-BE`), then the base language's bundle applies (`fr`), the same prefix matching the negotiation uses
- [ ] **AC-3.3** Given a key missing from the base bundle too, then the lookup fails fast with `MissingResourceException` — a packaging error, not a silent gap

## Technical Design

- **`InterfaceTexts`** (new, `…adapter.in.rest.endpoint`): wraps a `ResourceBundle` for the base name `interface-texts`; `of(pageLang)` resolves the bundle of the negotiated language with `ResourceBundle.Control.getNoFallbackControl(FORMAT_PROPERTIES)` (no JVM-default-locale fallback), `defaults()` is the base bundle, `text(key)` reads a key with the parent-chain fallback. Key constants: `boolean.yes`, `boolean.no`, `status.label`, `successor.label`. Bundles: `src/main/resources/interface-texts.properties` (the current words), `interface-texts_fr.properties`, `interface-texts_de.properties`.
- **`DataDrivenRendering.render`** gains a trailing `InterfaceTexts` overload; the `boolean` renderer's words come from `texts.text(BOOLEAN_YES/NO)`. The previous four-argument signature delegates with `InterfaceTexts.defaults()`, so existing call sites render exactly as before.
- **`HtmlView`** derives `InterfaceTexts.of(pageLang)` in its full `of` overload (every overload chains there) and threads the texts through `propertyRows`/`valueViews` into the literal rendering and into `statusBanner`. **`HtmlView.statusBanner`** gains a trailing `texts` overload (the previous signature delegates with the defaults) and puts the resolved labels on the banner model as `statusLabel`/`successorLabel`. **`DocumentEndpointHandler.fragmentsOf`** takes the page language and resolves the same texts for the per-term banners. New parameters are appended at the end of each signature (insertion-position rule); no configuration record changes.
- **Templates**: the fixed words `Status:`/`Successor:` in `description.html` and `description-compact.html` (banner and per-term span) become `<th:block th:text="${…statusLabel}">Status:</th:block>` — Thymeleaf strips `th:block` without a trace, so the base-bundle words reproduce the previous bytes exactly and the surrounding whitespace stays in the template.
- **Fallback summary** (documented in ADR 0100): language without a bundle → base bundle; key missing in a language bundle → base bundle's value; regional tag → base language; JVM default locale → never; key missing everywhere → `MissingResourceException` (packaging error).

## Test Strategy

- **`InterfaceTextsTest`** (unit): the base bundle holds the current words; `nl` (the default language) resolves to the base bundle; the `fr` and `de` bundles translate every key; a language without a bundle (`es`, `en`) falls back as a whole; a key missing from a language bundle falls back per key (test-only `interface-texts_qaa.properties` for the private-use tag `qaa`, carrying only `boolean.yes`); a regional tag falls back through its base language; case-insensitive and trimmed tags; `null`, blank and ill-formed tags resolve to the base bundle.
- **`MultilingualInterfaceTextsIntegrationTest`** (end to end, MockMvc): default language byte-identical pins (`<span>yes</span>`, `<p>Status: <span><span>yes</span></span></p>`, `<p>Successor: <a href="…">…</a></p>`, the per-term ` (Status: …` and `; Successor: <a href="…">` sequences, the plain term's exact `<li>` bytes); `?lang=fr` and `?lang=de` translate the boolean word and the banner labels in both templates and on the per-term banner; `Accept-Language: fr-BE, nl;q=0.5` negotiates French with `Vary: Accept-Language`; `?lang=es`/`?lang=en` fall back to the current words; the visible title keeps the tenant-priority label on a translated page; RDF responses carry no `Content-Language` and no interface texts.
- **The pre-existing REST adapter suite stays green** (379 tests), among them the byte-sequence pins of features 060/068 (`; Successor: <a href="…"`, `<main>\n      <table>`, the plain-term `<li>` bytes) that guard the template edits.

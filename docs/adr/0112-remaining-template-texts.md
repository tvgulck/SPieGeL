# 0112. The fixed texts of the remaining templates follow the negotiated page language too, through the same bundles and the same fallback

- **Status:** Accepted (implemented in feature 084, branch `feature/084-remaining-templates`)
- **Date:** 2026-12-23

## Context

[ADR 0100](0100-multilingual-interface-texts.md) (feature 072) decided that the interface texts of
the HTML pages follow the negotiated page language, resolved per request from module-local resource
bundles with the current words as the base-bundle fallback, and its decision 6 named the remaining
fixed texts — among them the texts of the collection, search, portal, events, editor, SPARQL and
error templates — as later phases over the same mechanism and the same bundles. [ADR
0102](0102-interface-texts-phase2.md) (feature 074) localised the description templates and repeated
the boundary in its decision 5: the other templates "keep their fixed words until their own handlers
pass the texts through — later phases over the same bundles and the same fallback, each wiring its
handler's model the way this feature wired `HtmlView`." [ADR 0106](0106-dutch-interface-texts.md)
(feature 078) then shipped the `nl` bundle, so the default language renders Dutch on purpose.

This ADR decides the next of those phases: the fixed texts of the collection, front page, portal,
search, editor and error templates. Five forces shape the decision:

- **Byte-identical rendering for every language without its own bundle** — the standing constraint
  of this codebase. A page negotiated in a language that resolves to the base bundle must render
  exactly as before, not one byte added or changed. Since feature 078 the default language `nl` is
  the deliberate exception: it renders Dutch on purpose.
- **No new tenant configuration and no new mechanism** — the bundles, the `InterfaceTexts`
  resolution and the fallback rules of ADR 0100 are reused as they are; the shared configuration
  records, `application.yml` and the bootstrap stay untouched.
- **Each handler builds its own model** — unlike the description templates, which one shared view
  builder (`HtmlView`) serves, these templates are rendered by handlers that build their own models
  (`CollectionEndpointHandler`, `PageEndpointHandler`, `PortalEndpointHandler`,
  `SearchEndpointHandler`, `QueryEditorHandler`) or by a shared renderer (`HtmlErrorPages`). The
  texts must therefore be wired per handler, exactly as ADR 0102's decision 5 prescribed.
- **The error page never negotiated a language** — its template hardcoded `lang="nl"` and its words
  were fixed. Wiring the texts through requires resolving a page language there.
- **`th:text` escapes the ASCII apostrophe** — found while implementing: a word rendered through
  `th:text` comes out with `&#39;` where the raw template text held `'`. A base-bundle word holding
  an apostrophe therefore cannot render byte-identical through `th:block th:text`.

## Decision

1. **The fixed texts of the six template families become interface texts in the same module-local
   bundles.** Twenty-four new keys join the existing ones, grouped per page: the collection page
   (`members.label` — `Members`, `collection.empty` — `This collection has no members.`); the front
   page (`block.failed` — `Could not be loaded.`, and the link labels `datasetDescription.label`,
   `sparqlEndpoint.label`, `documents.label`, `identifierRedirects.label`, `exampleQuery.label` —
   `Example:`); the portal page (`portal.discoveryFailed`); the search page (`search.unavailable`,
   `search.resultsFor`, `search.failed`, `search.noResults`, reusing `search.label` for the form's
   label, button and title word); the editor page (`editor.title`, `editor.heading`, `query.label`,
   `run.label`, `exampleQueries.label`, `editor.chooseExample`, `sources.label`,
   `editor.sourcesNote`, `results.label`, `editor.noQueryRun`); and the error page
   (`requestId.label`, reusing `licence.label` for the footer, as the collection and front page
   do). The base bundle holds the words the templates showed before this feature; `fr` and `de`
   translate them; `nl` renders Dutch on purpose, extending the product owner's decision of ADR
   0106 to these pages. Words that are identical in a language keep the same word (`Documents` and
   `Sources` in French, `Query` in Dutch, as `Status:` and `Type:` are).
2. **The fallback rules are exactly ADR 0100's, unchanged**: a language without its own bundle falls
   back to the base bundle as a whole; a key missing from a language bundle falls back to the base
   bundle's value for that key; a regional tag falls back through its base language (`fr-BE` finds
   the `fr` bundle); the JVM's default locale never takes part; a key missing from the base bundle
   too is a packaging error and fails fast with `MissingResourceException`.
3. **The wiring lives in each handler's own model builder.** Every owned handler resolves
   `InterfaceTexts.of(pageLang)` once per page and carries the words its template needs on the model
   as a single `texts` map (`membersLabel`, `collectionEmpty`, `blockFailed`, `searchLabel`,
   `editorTitle`, `requestIdLabel`, `licenceLabel`, … — every key always present, as SpEL map
   access fails on absent keys): `CollectionEndpointHandler.collectionView`,
   `PageEndpointHandler.frontPageModel` (which also resolves the link labels of `linksOf` from the
   same texts — they are fixed interface words built in the handler, not tenant data),
   `PortalEndpointHandler.portalModel`, `SearchEndpointHandler.searchModel`,
   `QueryEditorHandler.editorModel` and `HtmlErrorPages.render`. No public signature changes: the
   constructors and the `serve`/`handle` methods `EndpointRouteRegistrar` wires are untouched, and
   `HtmlErrorPages.render` keeps its exact signature, so every caller (the document and collection
   handlers, the problem advices, the fallback handler) receives the texts with no change.
4. **The templates render each word through `<th:block th:text="${texts…}">`, inline where the fixed
   word stood** — the same edit as feature 074: Thymeleaf strips `th:block` without a trace and no
   line is added or removed, so the base-bundle words reproduce the previous bytes exactly.
   Punctuation separators (the em-dashes, the quotes around the searched keyword, the space before
   the request id) stay in the templates. Three editor texts stay fixed in this phase: the
   multi-line introduction paragraph (prose with an embedded link and version, whose whitespace a
   properties value cannot reproduce), the sources-list item (its word `this domain's` holds an
   apostrophe, which `th:text` escapes as `&#39;` — see the consequence below), and the client-side
   script strings (not server-rendered labels). **Apostrophe convention:** a translated bundle
   writes the typographic apostrophe `’` (U+2019), which renders as clean UTF-8 like the existing
   non-ASCII words (`Hiérarchie`); the base bundle holds no apostrophe at all, so the base fallback
   renders byte-identical to the raw template text.
5. **The error page newly negotiates the page language.** `HtmlErrorPages.render` resolves the page
   language like any HTML page (`?lang=`, then `Accept-Language` against the tenant's offered
   languages, then the tenant's default) when the request matched a tenant; a request that matched
   no tenant honours `?lang=` and otherwise resolves to the platform's default language — the
   language the template hardcoded before. The template's `lang` attribute follows the negotiated
   language (`th:attr="lang=${pageLang}"`, as every other template); its words render byte-identical
   for a language without a bundle. The problem's own title and detail stay as the callers pass
   them — they are the RFC 9457 problem data, shared with the `application/problem+json` answer, not
   interface texts — and the error response's headers are unchanged.
6. **The event and SPARQL templates are explicitly out of scope.** Their handlers
   (`EventsEndpointHandler`, `SparqlEndpointHandler`) belong to other features (083 and 081) and
   keep their fixed words until those features wire the texts through — later phases over the same
   bundles and the same fallback. The description templates were localised in feature 074.

## Consequences

- A visitor reading a collection, front, portal, search, editor or error page in `fr`, `de` or `nl`
  gets the page chrome — headings, form labels, buttons, notes, the front-page link labels, the
  footer — in that language, while the data labels keep following the tenant's language priority
  (ADR 0039) and the RDF answers are untouched.
- Every page negotiated in a language without its own bundle renders byte-identical to before this
  feature — pinned by new tests on the exact byte sequences of every localised block and verified
  directly by rendering every owned page before and after the change and diffing the output. The
  one deliberate exception inside the base fallback is the error page's `lang` attribute, which now
  truthfully follows the negotiated language instead of the hardcoded `nl`; its words are
  byte-identical.
- The default-language pages change visibly on these templates — Dutch words where English words
  stood — the product owner's decision of ADR 0106 extended to these pages, pinned by deliberate
  updates of the pre-existing pins (positive pins moved to the Dutch words, negative pins assert the
  absence of both the Dutch and the English word so they cannot pass vacuously).
- Adding or correcting a translation means editing one properties file; a partial translation
  degrades per key to the base bundle's value, so an incomplete bundle never breaks a page.
- No shared configuration record, no `application.yml`, no navigation file and no public signature
  changed; a domain gets translations because the platform ships bundles, not because it configures
  them.
- **Drawbacks accepted:** the editor's introduction paragraph, sources-list item and client-side
  script strings remain English in every language until a later phase rewords them or introduces an
  escaping-safe mechanism for apostrophe-holding words; the error page's `lang` attribute changes
  for non-default languages (a correction, not a regression); and the event and SPARQL pages remain
  untranslated until their own features wire the texts through.

*Extends the interface-texts decisions of [ADR 0100](0100-multilingual-interface-texts.md),
[ADR 0102](0102-interface-texts-phase2.md) and [ADR 0106](0106-dutch-interface-texts.md) to the
remaining templates, on the page-language negotiation of
[ADR 0039](0039-page-language-negotiation.md), and keeps the byte-identical rendering constraint of
[ADR 0088](0088-withdrawn-resources.md) and [ADR 0096](0096-withdrawn-resources-phase3.md) for
every language without its own bundle.*

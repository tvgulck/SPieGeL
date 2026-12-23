# 0102. The remaining fixed labels of the description templates are interface texts of the negotiated page language too, through the same bundles and the same fallback

- **Status:** Accepted (implemented in feature 074, branch `feature/074-interface-texts-phase2`)
- **Date:** 2026-12-23

## Context

[ADR 0100](0100-multilingual-interface-texts.md) (feature 072, FR-HTML-12 phase 2) decided that the
interface texts of the HTML pages follow the negotiated page language, resolved per request from
module-local resource bundles with the current words as the base-bundle fallback. It localised the
two groups of fixed texts that existed then — the `boolean` renderer's `yes`/`no` and the status
banner's `Status:`/`Successor:` labels — and its decision 6 named the remaining fixed texts
(`Type:`, `View on map`, `Collection`, `Search`, `Lists`, `Incoming relations`, `Hierarchy`, `Also
available as`, `Fragments`, `Licence:`, and the texts of the collection, search, portal, events,
editor, SPARQL and error templates) as later phases over the same mechanism and the same bundles.
This ADR decides the next of those phases: the remaining fixed labels of the two description
templates, `description.html` and `description-compact.html` — feature 072 being the first phase of
the interface texts, this feature the second.

Four forces shape the decision, all of them already weighed in ADR 0100 and unchanged:

- **Byte-identical rendering for the default language** — the standing constraint of this codebase.
  A page negotiated in a language that resolves to the base bundle must render exactly as before,
  not one byte added or changed; features 060, 068 and 072 pinned exact byte sequences to guard it.
- **No new tenant configuration and no new mechanism** — the bundles, the `InterfaceTexts`
  resolution and the fallback rules of ADR 0100 are reused as they are; the shared configuration
  records, `application.yml` and the bootstrap stay untouched.
- **One shared view builder for the description templates** — `description.html` and
  `description-compact.html` are rendered by three handlers, all through `HtmlView.of`: the document
  endpoint (which negotiates the page language per request, ADR 0039), the dataset description and
  the SPARQL result pages (which hardcode `pageLang` `"nl"` and do not negotiate). Localising the
  labels in that one view builder covers all three without touching any handler.
- **A scope boundary the shared-file discipline draws** — the other templates (collection, front
  page, portal, search, events, editor, SPARQL, error) are rendered by handlers that build their own
  models, outside this feature's owned files. Their fixed texts need those handlers to pass the
  texts through, which is a later phase per template family, not this one.

## Decision

1. **The remaining fixed labels of the two description templates become interface texts in the same
   module-local bundles.** Eleven new keys join `boolean.yes`/`boolean.no`/`status.label`/
   `successor.label`: `type.label` (`Type:`), `viewOnMap.label` (`View on map`), `collection.label`
   (`Collection`), `listSearch.label` (`Search this list:`), `search.label` (`Search`), `lists.label`
   (`Lists`), `inverseRelations.label` (`Incoming relations`), `hierarchy.label` (`Hierarchy`),
   `distributions.label` (`Also available as`), `fragments.label` (`Fragments`) and `licence.label`
   (`Licence:`). The base bundle holds the words the templates showed before this feature; `fr` and
   `de` translate them. No `nl` bundle ships and the default language does not change: translating
   it would change the default-language pages on purpose, which remains a separate product decision.
   *(Update (feature 078, [ADR 0106](0106-dutch-interface-texts.md)): the product owner took that
   decision — `interface-texts_nl.properties` ships and the default-language pages render Dutch on
   purpose.)*
2. **The fallback rules are exactly ADR 0100's, unchanged**: a language without its own bundle falls
   back to the base bundle as a whole; a key missing from a language bundle falls back to the base
   bundle's value for that key; a regional tag falls back through its base language (`fr-BE` finds
   the `fr` bundle); the JVM's default locale never takes part; a key missing from the base bundle
   too is a packaging error and fails fast with `MissingResourceException`.
3. **The wiring lives in the one shared view builder.** The full `HtmlView.of` overload resolves the
   eleven labels once per page from `InterfaceTexts.of(pageLang)` and carries them on the view as a
   single `texts` map (`typeLabel`, `viewOnMapLabel`, `collectionLabel`, `listSearchLabel`,
   `searchLabel`, `listsLabel`, `inverseRelationsLabel`, `hierarchyLabel`, `distributionsLabel`,
   `fragmentsLabel`, `licenceLabel` — every key always present, as SpEL map access fails on absent
   keys). Every `of` overload chains to the full one, so all three handlers that render the
   description templates receive the map with no handler change: the document endpoint serves the
   negotiated language, and the dataset description and SPARQL result pages — hardcoding `"nl"` —
   resolve to the base bundle and keep the current words. No public signature changes, no
   configuration record changes; `DocumentEndpointHandler` and `DataDrivenRendering` are untouched.
   *(Update (feature 078, [ADR 0106](0106-dutch-interface-texts.md)): with the `nl` bundle shipped,
   those hardcoded `"nl"` pages resolve the `nl` bundle and render Dutch on purpose.)*
4. **The templates render each label through `<th:block th:text="${texts…}">`, inline where the fixed
   word stood.** Thymeleaf strips `th:block` without a trace, and the edits add or remove no line —
   an added line would keep its indentation and newline in the rendered output, prototype-only
   comment or not — so the base-bundle words reproduce the previous bytes exactly and the whitespace
   around the words stays in the template. Punctuation separators (the colons after nested
   predicates and inverse-relation links, the commas between values, the brackets around a per-term
   banner) stay in the templates: they are punctuation, not words.
5. **The fixed texts of the other templates are explicitly out of scope.** The collection, front
   page, portal, search, events, editor, SPARQL and error templates keep their fixed words until
   their own handlers pass the texts through — later phases over the same bundles and the same
   fallback, each wiring its handler's model the way this feature wired `HtmlView`.

## Consequences

- A visitor reading a description page in `fr` or `de` gets the page chrome — block titles, the map
  link, the list search form, the footer — in that language, while the data labels keep following
  the tenant's language priority (ADR 0039) and the RDF answers are untouched.
- Every existing page renders byte-identical while its negotiated language resolves to the base
  bundle — the default language among them — pinned by new tests on the exact byte sequences of
  every localised block (both layouts, the list page, the hash-URI documents) and by the
  pre-existing suite staying green; the byte-identity of the template edits was also verified
  directly by rendering the templates before and after the change and diffing the output. *(Update
  (feature 078, [ADR 0106](0106-dutch-interface-texts.md)): the default language no longer resolves
  to the base bundle — it renders Dutch on purpose; every other language without a bundle still
  does, byte-identical.)*
- The dataset description and the SPARQL result pages carry the new labels automatically and keep
  the current words, because their hardcoded `"nl"` resolves to the base bundle. *(Update (feature
  078, [ADR 0106](0106-dutch-interface-texts.md)): they now resolve the `nl` bundle and render the
  Dutch words on purpose.)*
- Adding a language means dropping in one properties file; a partial translation degrades per key to
  the current words, so an incomplete bundle never breaks a page. Translations may hold non-ASCII
  words (é, ä): the bundles are UTF-8 and the pages declare `<meta charset="utf-8">`, so browsers
  render them correctly.
- No shared configuration record, no `application.yml`, no navigation file and no other handler
  changed; a domain gets translations because the platform ships bundles, not because it configures
  them.
- **Drawbacks accepted:** the fixed texts of the other templates remain untranslated until their
  handlers are wired in later phases, and the default language keeps the current (English) words,
  as in ADR 0100 — the byte-identical constraint forbids changing those pages in this phase.
  *(Update (feature 078, [ADR 0106](0106-dutch-interface-texts.md)): the second drawback is lifted
  by the product owner's decision — the default language renders Dutch on purpose.)*

*Extends the interface-texts decision of [ADR 0100](0100-multilingual-interface-texts.md) to the
remaining labels of the description templates, on the page-language negotiation of
[ADR 0039](0039-page-language-negotiation.md), and keeps the byte-identical rendering constraint of
[ADR 0088](0088-withdrawn-resources.md) and [ADR 0096](0096-withdrawn-resources-phase3.md).*

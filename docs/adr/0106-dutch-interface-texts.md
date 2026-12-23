# 0106. The default language renders Dutch: the nl bundle of the interface texts ships, and the pages negotiated in nl show Dutch words on purpose

- **Status:** Accepted (implemented in feature 078, branch `feature/078-dutch-interface-texts`)
- **Date:** 2026-12-23

## Context

[ADR 0100](0100-multilingual-interface-texts.md) (feature 072) decided that the interface texts of
the HTML pages follow the negotiated page language, resolved per request from module-local resource
bundles with the current words as the base-bundle fallback. Its decision 3 deliberately shipped no
bundle for the default language: the standing byte-identical constraint forbade changing the
default-language pages in that phase, and translating the default language was named "a later phase
that intentionally changes those pages". [ADR 0102](0102-interface-texts-phase2.md) (feature 074)
repeated the boundary for the eleven remaining labels of the description templates: "No `nl` bundle
ships and the default language does not change: translating it would change the default-language
pages on purpose, which remains a separate product decision."

The product owner has now taken that decision: **the `nl` bundle ships.** The default page language
is `nl` ([ADR 0039](0039-page-language-negotiation.md), `LanguageNegotiator.DEFAULT_LANGUAGE`), so
the pages negotiated in Dutch — the large majority of page views on a Flemish domain — intentionally
render Dutch interface texts instead of the current English words. This visible change is the point
of the feature, not a side effect to avoid. Four forces shape the decision:

- **The product owner's decision lifts the byte-identical constraint for the default language, and
  only for it.** ADR 0100 and ADR 0102 pinned the default-language pages byte-identical because no
  one had asked for a change. The owner has now asked: Dutch pages render Dutch. A page in a
  language without its own bundle still renders the base bundle's words byte-identical to before.
- **The mechanism needs no change.** `InterfaceTexts.of(pageLang)` resolves any language whose
  bundle ships on the module's classpath; dropping in `interface-texts_nl.properties` is the whole
  implementation. No public signature, no fallback rule, no template and no negotiation changes —
  which language is negotiated stays exactly as ADR 0039 decided.
- **The pages that hardcode `pageLang` `"nl"` resolve the same bundles.** The dataset description
  and the SPARQL result pages do not negotiate a language; they hardcode `"nl"` and therefore
  rendered the base bundle's words while `nl` had no bundle. With the `nl` bundle shipped they
  render Dutch too — a consequence of the same decision, recorded here rather than treated as a bug.
- **The fallback rules and the other bundles are untouched.** The base bundle remains the fallback
  for every unbundled language (`en`, `es`, …) and for every key a language bundle does not carry;
  the `fr` and `de` bundles are unchanged; a regional tag still falls back through its base language
  (`nl-BE` now finds the `nl` bundle).

## Decision

1. **`interface-texts_nl.properties` ships with a careful Dutch translation of every key** — the
   yes/no and status/successor labels of feature 072 and the eleven labels of feature 074: `ja` /
   `nee`, `Status:` / `Opvolger:`, `Type:`, `Bekijk op kaart`, `Collectie`, `Doorzoek deze lijst:`,
   `Zoeken`, `Lijsten`, `Inkomende relaties`, `Hiërarchie`, `Ook beschikbaar als`, `Fragmenten`,
   `Licentie:`. `Status:` and `Type:` are identical words in Dutch and deliberately keep the same
   word, as the German bundle does for `Status:`; the other thirteen keys change visibly. The file
   is UTF-8 like the other bundles (`Hiërarchie` is non-ASCII), and a value carries no leading or
   trailing space, as the templates keep the whitespace around the words.
2. **No code change.** The existing `InterfaceTexts` resolution picks the bundle up like any other
   language's; the `ResourceBundle` parent chain gives the per-key fallback, and a regional tag falls
   back through its base language (`nl-BE` → `nl`). Only the class documentation of `InterfaceTexts`
   and `HtmlView` and the comment of the base bundle are updated, because their "the default
   language resolves to the base bundle" notes are no longer true; no signature changes.
3. **The visible change is intentional and scoped to the default language.** Every page negotiated
   in `nl` — the default language, including the dataset description and the SPARQL result pages
   that hardcode `"nl"` — renders the Dutch words. The byte-identical constraint of ADR 0100/0102 is
   lifted for the default language by this decision and only for it: a page negotiated in a language
   without its own bundle still renders the base bundle's words, byte-identical to before, and the
   `fr` and `de` pages render exactly what they rendered before.
4. **The base bundle stays the fallback, and nothing about negotiation changes.** Unbundled
   languages (`en`, `es`, …) fall back to the base bundle as a whole; a key missing from a language
   bundle falls back to the base bundle's value per key; the JVM's default locale never takes part; a
   key missing everywhere fails fast. Which language is negotiated (`?lang=`, then
   `Accept-Language`, then the tenant's default) is unchanged, and so are `Content-Language`, `Vary`
   and the cache key. `ContentNegotiator` is untouched; the pre-existing observation stands that the
   HTML bodies are UTF-8 while the content type carries no charset parameter.
5. **The byte-pin tests are updated deliberately, and only where they pinned the old English words
   under `nl`.** Positive pins on default-language pages move to the Dutch words (the exact byte
   sequences around them are pinned like the base-bundle words were); negative pins on
   default-language pages assert the absence of both the Dutch and the English word, so they cannot
   pass vacuously now that the word changed. Tests for `fr`, `de`, `en`, `es` and the RDF answers
   are unchanged. New pins cover every key in `nl`, the per-key fallback into the `nl` bundle (a
   test-only `nl-BE` bundle carrying only `boolean.yes`, next to the test-only `qaa` bundle that
   pins the fall-back to the base bundle), and an explicit `?lang=nl`. Dutch assertions decode the
   HTML bodies as UTF-8 explicitly — the pattern feature 074 introduced for non-ASCII translations,
   needed here for `Hiërarchie`.

## Consequences

- A visitor reading a page in the default language gets the page chrome in Dutch — block titles, the
  map link, the list search form, the status banner, the footer — while the data labels keep
  following the tenant's language priority ([ADR 0039](0039-page-language-negotiation.md)) and the
  RDF answers are untouched. `Status:` and `Type:` show no visible change, being identical words in
  Dutch.
- The dataset description and the SPARQL result pages render Dutch as well, because they hardcode
  `pageLang` `"nl"` and resolve the same bundles; wiring language negotiation on those pages remains
  a separate concern, as ADR 0100/0102 noted.
- `en` is still served by the base bundle, its words being the current English ones — a dedicated
  `en` bundle can be added when the base bundle ever diverges, as ADR 0100 already allowed.
- Adding or correcting a translation means editing one properties file; a partial translation
  degrades per key to the base bundle's value, so an incomplete bundle never breaks a page.
- No shared configuration record, no `application.yml`, no navigation file and no handler changed; a
  domain gets translations because the platform ships bundles, not because it configures them.
- **Drawback accepted:** the default-language pages change visibly — that is the product owner's
  decision and the point of this feature. Operators of `nl` domains see Dutch words where English
  words stood; the change is pinned by the updated tests, and the notes of ADR 0100 (decision 3 and
  its drawback) and ADR 0102 (decision 1, decision 3 and its consequences) that named this phase are
  annotated to point here.
- **Drawback accepted:** the pre-existing mismatch between the UTF-8 HTML bodies and the
  charset-less content type is unchanged (`ContentNegotiator` is out of this feature's scope);
  browsers rely on the templates' `<meta charset="utf-8">`, and the tests decode explicitly.

*Extends the interface-texts decisions of [ADR 0100](0100-multilingual-interface-texts.md) and
[ADR 0102](0102-interface-texts-phase2.md) to the default language, on the page-language negotiation
of [ADR 0039](0039-page-language-negotiation.md), and lifts the byte-identical rendering constraint
of [ADR 0088](0088-withdrawn-resources.md) and [ADR 0096](0096-withdrawn-resources-phase3.md) for
the default language only, by the product owner's decision.*

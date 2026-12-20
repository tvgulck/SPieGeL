# 0039. The HTML page language is negotiated per request and labels follow the tenant's language priority; the language is not part of the cache

- **Status:** Accepted (implemented in feature 012, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

FR-HTML-12 (request flow step 7a) asks for a page language chosen by `?lang=`, then `Accept-Language`, then the tenant's default, affecting rendering only; FR-HTML-10 asks that labels follow a per-tenant language priority list (for example `nl`, then `en`, then an untagged label, then any other).

## Decision

- `LanguageNegotiator` chooses the page language per request: `?lang=` parameter, then `Accept-Language` with quality values and prefix matching (`en-GB` matches `en`) against the tenant's configured `languages`, then the first configured language (`nl` when none). Every HTML response carries `Content-Language`; a header-negotiated language adds `Vary: Accept-Language`.
- `HtmlView` chooses each label (`rdfs:label`, `skos:prefLabel`, `dct:title`) by the priority list: prioritised language tag first, untagged next, any other after that, the URI when there is no label. The `<html lang>` attribute follows the page language.
- The language is **not** part of the description cache key or the entity tag (step 7a): the cached RDF graph is shared by all languages, only the HTML rendering differs. RDF responses carry no `Content-Language`.

## Consequences

- One cached description serves every language of a page; no cache duplication per language.
- Visitors get the page in their language with labels to match, without a second request per language.
- Translating the page chrome and literal-language negotiation in RDF responses remain separate concerns.

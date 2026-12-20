# Feature 012: Page language negotiation and language-priority labels (FR-HTML-12/10)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 012)

---

## Problem Statement

HTML pages need a language: chosen per request by `?lang=`, then `Accept-Language`, then the tenant's default (FR-HTML-12, request flow step 7a), and labels on the page follow the tenant's language priority list (FR-HTML-10). Until now the page language was hardcoded `nl` and the first label found was used. The language affects rendering only — never the queries or the cache (step 7a).

## Goals

- The page language is negotiated per request: **`?lang=` parameter, then `Accept-Language`** (quality values, language tags matched by prefix, e.g. `en-GB` matches `en`) against the languages the tenant offers, then the **tenant's default** (its first configured `languages` entry, `nl` when none). The tenant declares `languages: [nl, en]` in the YAML.
- Every HTML response carries **`Content-Language`**; a language negotiated from the header also carries **`Vary: Accept-Language`** (FR-CN-06). A `?lang=` URL needs no `Vary`. RDF responses carry no `Content-Language`.
- Labels (`rdfs:label`, `skos:prefLabel`, `dct:title`) on the page are chosen by the tenant's language priority: a prioritised language tag wins, an untagged label comes after all prioritised ones, any other label after that, the URI when there is none. The `<html lang>` attribute follows the page language.
- The language is **not** part of the description cache key or the entity tag: the cached graph is shared, only the HTML rendering differs.

## Non-Goals

- Translated UI strings of the page chrome (the Flux components handle those): only the data labels follow the priority list.
- Language negotiation for RDF responses (content negotiation by language of literals): not in scope.
- A language switcher in the page (`vl-functional-header` links): front-end work.

## User Stories

### Story 1: Read a page in your language

**As a** visitor
**I want** the page in my language, with labels in that language
**So that** I can read the domain without knowing Dutch

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `languages: [nl, en]` When `GET /doc/…` with no hints Then the HTML page is `nl`, `Content-Language: nl`, labels in Dutch
- [ ] **AC-1.2** Given the same tenant When `GET /doc/…?lang=en` Then the page is `en`, labels in English, `Content-Language: en`
- [ ] **AC-1.3** Given the same tenant When `Accept-Language: en-GB,en;q=0.9,nl;q=0.1` Then `en` wins, with `Vary: Accept-Language`
- [ ] **AC-1.4** Given an RDF request Then no `Content-Language` header, and the language plays no role

## Technical Design

- `LanguageNegotiator` (web adapter) implements step 7a; the tenant's `languages` list maps from `TenantProperties` to `TenantConfiguration`.
- `HtmlView` picks labels by the priority list and adds `pageLang` to the template model; `description.html` renders `<html th:attr="lang=${pageLang}">`.
- The document, dataset-description and `/sparql` HTML responses negotiate the language, set `Content-Language`, and `Vary: Accept-Language` when the header decided. The cache key and ETag are untouched.

## Test Strategy

- `LanguageNegotiationIntegrationTest`: default `nl`, `?lang=en`, `Accept-Language` with q-values and a regional tag, `Content-Language`/`Vary` behaviour, and RDF responses without `Content-Language`.

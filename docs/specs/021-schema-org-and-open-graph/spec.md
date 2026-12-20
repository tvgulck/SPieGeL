# Feature 021: schema.org and Open Graph blocks on HTML pages (FR-HTML-17)

**Status:** Draft
**Created:** 2026-12-20
**Branch:** `feature/021-schema-org-og` (feature 021)

---

## Problem Statement

FR-HTML-17: besides the domain's own JSON-LD (FR-HTML-04, feature 017), each page has a separate schema.org block and Open Graph tags, so search engines, dataset search services and link previews understand the page ([ADR 0019](../../adr/0019-findability.md), decisions 6 and 7). Search engines ignore terms they do not know — they understand schema.org. Dataset search services such as Google Dataset Search read `schema:Dataset`. Link previews in chat tools and social media read Open Graph tags, and subject pages are the landing pages for links from elsewhere. Until now the HTML pages carried only the domain's own vocabulary.

## Goals

- Every HTML page that renders a description — document pages (`/doc/…` and paged lists), the dataset description page (`/.well-known/void`), the front page (`/`) and the portal page — carries in `<head>`:
  - **Open Graph tags**: `og:title` (the page title), `og:description` (the description; the title when there is none, so the tag is always present), `og:url` (the canonical URL) and `og:type` (`website` on the front, portal and dataset description pages and on list pages, `article` on single-resource document pages);
  - a **separate schema.org JSON-LD block**: a second `<script type="application/ld+json">` with `id="schema-org"`, next to the domain's own embed, which stays untouched. The block is translated from the described resource's types, following the fixed table of ADR 0019 decision 6:
    - `dcat:Dataset` → `schema:Dataset` and `dcat:Catalog` → `schema:DataCatalog` (name, description, url, identifier, `license` from `dct:license`);
    - `skos:Concept` → `schema:DefinedTerm` (with `inDefinedTermSet` from its `skos:inScheme`) and `skos:ConceptScheme` → `schema:DefinedTermSet`;
    - any other resource → a generic block with `name`, `description`, `url` and `identifier` (its own URI).
  - `name` comes from the page title (the template view) or the resource's label (`rdfs:label`, then `skos:prefLabel`, then `dct:title`); `description` from the view or `dct:description`; `url` is the canonical URL; `identifier` is the described resource's URI.
  - `</` is escaped in the JSON strings so a literal can never close the script element early.
- The domain JSON-LD embed of feature 017 is unchanged; the two blocks are separate script elements. RDF responses are unchanged.

## Non-Goals

- The `/sparql` editor page and its CONSTRUCT/DESCRIBE result pages: they are tool pages, not resource pages, and keep only the feature 017 embed.
- A configurable translation table: the DCAT/SKOS → schema.org mapping is fixed in SPieGeL (ADR 0019, decision 6); when schema.org or the DCAT mapping changes, SPieGeL follows.
- schema.org and Open Graph blocks on the error pages.

## User Stories

### Story 1: Preview a shared link without opening it

**As a** chat tool or social medium
**I want** Open Graph tags on every HTML page
**So that** a shared URI previews with its title, description, URL and type

**Acceptance criteria:**

- [ ] **AC-1.1** When `GET /doc/…` with `Accept: text/html` Then the `<head>` has `<meta property="og:title" …>`, `og:description`, `og:url` and `og:type`
- [ ] **AC-1.2** When the front page, the portal page or the dataset description page is rendered Then `og:type` is `website`; when a single-resource document page is rendered Then `og:type` is `article`
- [ ] **AC-1.3** When any page is rendered Then `og:url` is the page's canonical URL

### Story 2: Understand a page without knowing the domain's vocabulary

**As a** search engine or dataset search service
**I want** a schema.org block next to the domain's own JSON-LD
**So that** I can index datasets, catalogues and code lists without configuration per tenant

**Acceptance criteria:**

- [ ] **AC-2.1** When the dataset description page or the front page is rendered Then the schema.org block is a `schema:Dataset` translated from the DCAT facts (name, description, url, identifier, license)
- [ ] **AC-2.2** When a page describes a `skos:Concept` Then the block is a `schema:DefinedTerm` with `inDefinedTermSet`; when it describes a `skos:ConceptScheme` Then a `schema:DefinedTermSet`
- [ ] **AC-2.3** When any other page is rendered Then the block is generic, with `name`, `description`, `url` and `identifier`
- [ ] **AC-2.4** When any page is rendered Then the schema.org block is a separate `<script type="application/ld+json" id="schema-org">` and the domain embed of FR-HTML-04 is unchanged
- [ ] **AC-2.5** When a literal contains `</script>` Then the schema.org block cannot break out of the script element

## Technical Design

- New `HtmlEmbed.enrichFindability(view, model, request, subjectUri, tenant, ogType)` (web adapter), next to the untouched `enrich`: puts `ogTags` (a map with the four `og:` keys) and `schemaOrgJson` (the schema.org block as a JSON string, written with Jackson, `</` escaped to `<\/`) into the template view. The block's `@type` follows from the subject's `rdf:type` in the model; `license` comes from `dct:license` on datasets and catalogues, `inDefinedTermSet` from `skos:inScheme` on concepts.
- Wired in `DocumentEndpointHandler.htmlResponse` (`article`, or `website` for a list page), the HTML branch of `DatasetDescriptionHandler.describe` (`website`), `PageEndpointHandler.serve` (`website`, the subject being the dataset URI of the embedded dataset description) and `PortalEndpointHandler.serve` (`website`, the subject being the portal URI; the portal view gains a `description` from the dataset metadata).
- `description.html`, `frontpage.html` and `portal.html` render the `ogTags` map as `<meta property="…" content="…">` tags and `schemaOrgJson` as `<script id="schema-org" type="application/ld+json">` in `<head>`, both guarded with `th:if` so pages that do not carry the new model attributes (the `/sparql` result pages) render unchanged.

## Test Strategy

- `SchemaOrgAndOpenGraphIntegrationTest`: a document page describing a `skos:Concept` has the four `og:` tags with `og:type` `article` and a `DefinedTerm` block with `inDefinedTermSet`; a document page of any other resource has a generic block without `@type` and the title as `og:description`; the front page has `og:type` `website` and a `Dataset` block with `license`; the well-known page has a `Dataset` block; the portal page has a `DataCatalog` block.

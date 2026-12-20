# 0048. Every HTML page carries Open Graph tags and a separate schema.org JSON-LD block

- **Status:** Accepted (implemented in feature 021, branch `feature/021-schema-org-og`)
- **Date:** 2026-12-20

## Context

FR-HTML-17 requires every HTML page to be understood by search engines, dataset search services and link previews, besides carrying the domain's own JSON-LD (FR-HTML-04, ADR 0044). [ADR 0019](0019-findability.md) already fixed the what (decisions 6 and 7): schema.org in a separate JSON-LD block next to the domain's own description, which stays unchanged, translated with a fixed table — `dcat:Dataset` and `dcat:Catalog` become `schema:Dataset` and `schema:DataCatalog`, `skos:Concept` and `skos:ConceptScheme` become `schema:DefinedTerm` and `schema:DefinedTermSet`, every other page gets `name`, `description`, `url` and `identifier` — and Open Graph tags (`og:title`, `og:description`, `og:url`, `og:type`) on every page. Search engines ignore terms they do not know; they understand schema.org. Feature 017 created the shared embed point (`HtmlEmbed`) this decision builds on.

## Decision

- A new `HtmlEmbed.enrichFindability(…)` adds to the same template view as the domain embed: **`ogTags`** (a map with `og:title`, `og:description`, `og:url` and `og:type`) and **`schemaOrgJson`**, rendered as a second `<script type="application/ld+json">` with `id="schema-org"`. The domain JSON-LD embed of ADR 0044 stays untouched; the two blocks are separate script elements.
- The schema.org block follows the **fixed translation table of ADR 0019 decision 6**, driven by the described resource's `rdf:type` in the rendered model: `dcat:Dataset` → `schema:Dataset` and `dcat:Catalog` → `schema:DataCatalog` (with `license` from `dct:license`, following the DCAT 3 mapping); `skos:Concept` → `schema:DefinedTerm` (with `inDefinedTermSet` from `skos:inScheme`) and `skos:ConceptScheme` → `schema:DefinedTermSet`; every other resource gets a generic block with `name`, `description`, `url` and `identifier` (its own URI). The table is SPieGeL's responsibility, not configuration.
- `og:title` and the schema.org `name` come from the page title (the template view) or the resource's label (`rdfs:label`, `skos:prefLabel`, `dct:title`); `og:description` and `description` from the view or `dct:description` — `og:description` is always present, falling back to the title. `og:url` and `url` are the canonical URL; `identifier` is the described resource's URI.
- **`og:type`** is `website` on the front page, the portal page, the dataset description page and list pages, and `article` on single-resource document pages.
- Wired in the four HTML page handlers: `DocumentEndpointHandler.htmlResponse`, `DatasetDescriptionHandler`, `PageEndpointHandler` (subject the dataset URI of the embedded dataset description) and `PortalEndpointHandler` (subject the portal URI, a `dcat:Catalog`). The `/sparql` editor and its CONSTRUCT/DESCRIBE result pages are tool pages and stay without these blocks. `</` is escaped in the JSON strings so a literal cannot close the script element early.

## Consequences

- Shared URIs preview well in chat tools and social media, and datasets, catalogues and code lists become findable in search engines and dataset search services, without configuration per tenant.
- The schema.org block is a lossy summary for search engines; the domain's own JSON-LD, the RDF formats and the dataset description stay the full sources (ADR 0019).
- Pages now carry two JSON-LD script blocks — the domain's and schema.org's — both covered by the existing Content-Security-Policy `script-src 'unsafe-inline'` of ADR 0044.
- When schema.org or the DCAT mapping changes, SPieGeL follows: the translation table lives in `HtmlEmbed`, not in the tenant configuration.

# 0045. Every tenant serves a sitemap and a robots.txt; the sitemap lists entry-point document URIs discovered once per boot, and a production flag decides whether robots.txt allows indexing

- **Status:** Accepted (implemented in feature 018, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

FR-HTML-16 (ADR 0019) requires per domain a `/sitemap.xml` with the `doc` URIs of its entry points (front page, catalogues, datasets, concept schemes, collections, vocabulary pages; configurable), cached, with the release date as `lastmod`, and a `robots.txt` that in production names the sitemap and excludes `/sparql` and the paged lists but never the format variants, while outside production everything is excluded. Every page must name its canonical URL. Non-public responses already carry `X-Robots-Tag: noindex` (feature 010).

## Decision

- **`SitemapHandler`** at `/sitemap.xml` per tenant: the front page plus every subject of the tenant's sitemap queries (default: DCAT catalogues/datasets, SKOS concept schemes/collections, RDFS/OWL classes), mapped from resource URI to document URI with the first `document` endpoint's templates (`ResourceToDocumentMapper`). Queries run once per boot at the public access level, policy-checked and bounded, and are cached; a failed query is skipped. Each `<url>` carries `<lastmod>`.
- **`RobotsTxtHandler`** at `/robots.txt` per tenant: with `spiegel.production: true`, `Disallow: /sparql` and `Disallow: /*?_*` plus the `Sitemap:` line; otherwise `Disallow: /`.
- Every HTML page gets `<link rel="canonical">` via `HtmlEmbed`.

## Consequences

- Search engines discover the entry points per domain without crawling; staging deployments are not indexed by default.
- The sitemap is flat (one urlset per tenant, no sitemap index); per-data-version `lastmod` follows when the data-version feature lands.

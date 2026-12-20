# Feature 018: sitemap.xml, robots.txt and canonical URLs (FR-HTML-16)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 018)

---

## Problem Statement

FR-HTML-16 (ADR 0019): search engines must find the entry points — each domain has a `/sitemap.xml` with the `doc` URIs of its front page, catalogues, datasets, concept schemes, collections and vocabulary pages (which types are entry points is configurable), cached per data version with the release date as `lastmod`; `robots.txt` names the sitemap and excludes `/sparql` and the paged lists but never the format variants, and outside production excludes everything; every page names its canonical URL; responses to authenticated callers carry `X-Robots-Tag: noindex` (already done in feature 010).

## Goals

- Every tenant serves **`/sitemap.xml`** (`application/xml`): a `urlset` whose first entry is the front page, followed by the subjects of the tenant's sitemap queries mapped from resource URI to **document URI** (via the first `document` endpoint's `resource`/`path` templates). The sitemap queries are tenant configuration (`sitemap-queries: [{name, query, limit}]`, default limit 1000); the shared defaults select DCAT catalogues, DCAT datasets, SKOS concept schemes, SKOS collections and `rdfs:Class`/`owl:Class`. They run **once per boot at the public access level**, policy-checked, bounded, cached (NFR-OPS-03); a failed query is skipped. Every entry carries `<lastmod>` (the date the sitemap was computed).
- Every tenant serves **`/robots.txt`** (`text/plain`): with `spiegel.production: true` it is `User-agent: *`, `Disallow: /sparql`, `Disallow: /*?_*` (the paged lists and query parameters, never the format suffixes), and `Sitemap: {base}/sitemap.xml`; otherwise `User-agent: *` + `Disallow: /`.
- Every HTML page names its **canonical URL** (`<link rel="canonical" href="{base}{requestURI}">`).

## Non-Goals

- `lastmod` from the actual data version/release date (FR-HTML-16's full form): the data-version concept is a later feature; `lastmod` is the sitemap's compute date.
- Vocabulary (`ns`) pages as sitemap entries: they follow from the classes query in a later phase.

## User Stories

### Story 1: Let search engines find the entry points

**As a** search engine
**I want** a sitemap per domain and a robots.txt that points to it in production
**So that** the domain's pages are indexed, and staging is not

**Acceptance criteria:**

- [ ] **AC-1.1** When `GET /sitemap.xml` Then `200 application/xml` with the front page and every entry-point subject as a `doc` URI, each with `lastmod`
- [ ] **AC-1.2** When `GET /robots.txt` in production Then it names `Sitemap: {base}/sitemap.xml` and disallows `/sparql` and `/*?_*`; outside production Then `Disallow: /`
- [ ] **AC-1.3** When `GET /doc/…` as HTML Then the page has `<link rel="canonical">` with the document URI
- [ ] **AC-1.4** Given a failing sitemap query When `GET /sitemap.xml` Then the other entries still serve

## Technical Design

- `TenantProperties.sitemapQueries` / `TenantConfiguration.sitemapQueries` (`Block` reused, default `DEFAULT_SITEMAP_QUERIES`), validator checks name/query; `SpiegelProperties.production` (default false) flows into `WebAdapterConfiguration.production`.
- `ResourceToDocumentMapper`: builds a resource-URI → doc-URI function from the first `document` endpoint's templates.
- `SitemapHandler` (per tenant, `/sitemap.xml`) and `RobotsTxtHandler` (`/robots.txt`), registered for every tenant in `EndpointRouteRegistrar`; sitemap entries cached per boot in a `ConcurrentHashMap`.
- `HtmlEmbed.enrich` adds `canonicalUri`; `description.html`/`frontpage.html` render `<link rel="canonical">`.

## Test Strategy

- `SitemapAndRobotsIntegrationTest`: sitemap contains the front page and `/doc/catalogus/1` with `lastmod`; robots.txt outside production disallows all; front page has the canonical link. Production robots behaviour is covered by a second context or by the handler unit level.

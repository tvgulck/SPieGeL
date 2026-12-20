# Feature 017: Machine-readable HTML pages (FR-HTML-04)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 017)

---

## Problem Statement

FR-HTML-04: every HTML page also carries its data in machine-readable form — the subject IRI in the markup, links to the RDF representations, and the description embedded as JSON-LD — so scripts, browser extensions and search engines can use the data without reading the visible text. Until now the HTML pages (feature 005) were human-readable only; the RDF was available only as a separate representation.

## Goals

- Every HTML page that renders a description — document pages (`/doc/…` and paged lists), the dataset description page (`/.well-known/void`), the front page (`/`), and CONSTRUCT/DESCRIBE result pages of `/sparql` — carries:
  - the **subject IRI in the markup**: `<body about="{subjectUri}">` (the described resource, the dataset URI, or the page URI for the front page);
  - a **`<link rel="alternate">` per offered format** in `<head>`: each RDF format at the request URI plus its suffix (`text/turtle` → `.ttl`, …), and the HTML page itself at `.html`;
  - the **description embedded as JSON-LD**: `<script type="application/ld+json">` with the model serialised as JSON-LD, with `</` escaped so a literal can never close the script element early. The front page embeds the dataset description (with the derived statistics of feature 016).
- The Content-Security-Policy of these pages becomes `default-src 'self'; script-src 'unsafe-inline'` to allow the inline JSON-LD block; the `/sparql` editor page keeps `default-src 'self'`.
- RDF responses are unchanged; the `Link` headers of feature 001 remain.

## Non-Goals

- schema.org and Open Graph blocks (FR-HTML-17): a separate feature.
- Embedding JSON-LD in the `/sparql` editor page: it is a tool page, not a resource page.

## User Stories

### Story 1: Read a page's data without parsing the text

**As a** browser extension or search engine
**I want** the description embedded as JSON-LD and alternate links on every HTML page
**So that** I can use the data without scraping the visible text

**Acceptance criteria:**

- [ ] **AC-1.1** When `GET /doc/…` with `Accept: text/html` Then the page has `<body about="{resourceUri}">`, `<link rel="alternate" type="text/turtle" href="….ttl">` (and the other formats), and `<script type="application/ld+json">` containing the description
- [ ] **AC-1.2** When `GET /.well-known/void` as HTML Then the dataset description is embedded as JSON-LD, subject the dataset URI
- [ ] **AC-1.3** When `GET /` as HTML Then the dataset description (with statistics) is embedded as JSON-LD
- [ ] **AC-1.4** When a literal contains `</script>` Then the embedded JSON-LD cannot break out of the script element

## Technical Design

- New `HtmlEmbed.enrich(view, model, request, subjectUri, tenant)` (web adapter): puts `subjectUri`, `alternates` (`{type, href}` per `RdfFormat` plus the `.html` variant, built from `base + requestURI + suffix`) and `jsonld` (the model written as JSON-LD, `</` escaped to `<\/`) into the template view.
- `DocumentEndpointHandler.htmlResponse`, the HTML branch of `DatasetDescriptionHandler.describe`, the HTML branch of `PageEndpointHandler.serve`, and the CONSTRUCT/DESCRIBE HTML branch of `SparqlEndpointHandler` call `HtmlEmbed.enrich` before rendering.
- `description.html` and `frontpage.html` render the alternates and the JSON-LD script in `<head>` and set `about` on `<body>`; CSP widened to allow the inline script.

## Test Strategy

- `MachineReadableHtmlIntegrationTest`: document page has `about`, `rel="alternate"` with `.ttl`/`.jsonld` links, the JSON-LD block with the resource and its label, and the widened CSP; front page embeds the dataset description as JSON-LD; well-known page embeds it too.

# 0044. Every HTML page carries its data in machine-readable form: the subject IRI in the markup, `link rel="alternate"` per RDF format, and the description embedded as JSON-LD

- **Status:** Accepted (implemented in feature 017, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

FR-HTML-04 requires every HTML page to carry its data in machine-readable form — subject IRI in the markup, links to the RDF representations, and the description embedded as JSON-LD — so scripts, browser extensions and search engines can use the data without reading the visible text. Feature 005 introduced the server-rendered HTML pages; feature 001 already sends the RDF variants as `Link` headers, but the HTML itself carried nothing machine-readable.

## Decision

- A shared `HtmlEmbed.enrich(…)` adds to every description page's template view: the **subject IRI** (`<body about="…">`), one **`<link rel="alternate">` per offered format** (request URI + suffix, HTML included at `.html`), and the **description as JSON-LD** in a `<script type="application/ld+json">` block, with `</` escaped so a literal cannot close the script early.
- It applies to document pages, paged lists, the dataset description page, the front page (embedding the dataset description with its derived statistics), and CONSTRUCT/DESCRIBE HTML result pages of `/sparql`.
- The Content-Security-Policy of these pages allows the inline JSON-LD block (`script-src 'unsafe-inline'`); the `/sparql` editor keeps the strict policy.

## Consequences

- One URL serves humans and machines: the HTML page and its JSON-LD embed are the same description, so they can never disagree.
- Search engines and extensions can read the data without scraping; FR-HTML-17 (schema.org/Open Graph) builds on the same embed point later.

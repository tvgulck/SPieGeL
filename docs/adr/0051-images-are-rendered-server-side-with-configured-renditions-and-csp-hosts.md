# 0051. Images are rendered server-side with configured renditions and CSP hosts

- **Status:** Accepted (implemented in feature 024, branch `feature/024-images`)
- **Date:** 2026-12-21

## Context

FR-HTML-14 requires that a value that is a picture — `foaf:depiction`, `schema:image`, `foaf:img` — is shown as an image on the HTML page, not only as a link, with the `<img>` element, its source and its alternative text written on the server so the image shows without JavaScript (NFR-UI-04). Which rendition is shown (for example a thumbnail that links to the full image) is configured per tenant as a URL template on the image's URI, and the hosts that serve images are part of the tenant configuration and must be allowed in the page's Content Security Policy (NFR-UI-03). Feature 005 rendered every IRI value as a link with its label as text, and the CSP of the description pages was `default-src 'self'; script-src 'unsafe-inline'` — without an `img-src` directive the browser falls back to `default-src 'self'`, so images from another host would be blocked.

## Decision

1. **A tenant declares its image properties.** A new tenant setting `image-properties` (prefixed names, validated like `large-properties`, default `foaf:depiction`, `schema:image`, `foaf:img` applied by the bootstrap when the tenant configures none) declares which predicates carry pictures. The prefixed names are expanded with the tenant's prefix map; a property whose prefix is not configured matches nothing — a misconfiguration the page must not fail on, as with the inverse properties of [ADR 0050](0050-inverse-relations-are-paged-lists-like-large-properties.md).
2. **The `<img>` is written on the server.** `HtmlView` marks a URI value whose predicate is an image property with an `image` (the src) and an `alt` next to its `link`, and `description.html` renders `<a href="{image URI}"><img src="{src}" alt="{alt}"></a>`. The image remains a resource with its own URI, linked like any other value (FR-HTML-10); a thumbnail rendition therefore links to the full image. The alt text is the image's label by the tenant's language priority, then its description (`dct:description`, `rdfs:comment`), else the image URI. RDF responses are unchanged.
3. **The rendition is a URL template on the image URI.** A new tenant setting `image-url-template` with a `{uri}` placeholder builds the src; the placeholder is replaced by the **URL-encoded** image URI, so a thumbnail service can take the image URI as a query parameter. Without a template, the src is the image URI itself.
4. **The image hosts join the CSP.** A new tenant setting `image-hosts` (host names) is added to the page's Content-Security-Policy as `img-src 'self'` plus the configured hosts, next to the unchanged `default-src 'self'` and `script-src 'unsafe-inline'`. A shared `ContentSecurityPolicy.of(tenant)` keeps the three handlers that render the `description` template (document pages, the dataset description page, CONSTRUCT/DESCRIBE result pages) consistent.
5. **The new settings are appended to the configuration records.** `imageProperties`, `imageUrlTemplate` and `imageHosts` go **after `sitemapQueries`** in both `TenantProperties` and `TenantConfiguration`, not among the earlier components: this record grew by appending, and inserting a component in the middle is what caused the semantic merge conflict of features 021/022/023 — appended components keep every existing positional argument meaningful and make parallel-branch conflicts textual instead of silent.

## Consequences

- A subject page shows its pictures without JavaScript, and a thumbnail links to the full image; the alt text gives screen readers and search engines the image's label or description.
- A tenant controls which predicates are pictures, which rendition is shown and which hosts may serve images; images from unconfigured hosts stay blocked by the CSP.
- Tenants whose prefix map lacks `foaf` or `schema` must add those prefixes for the default image properties to match; the page never fails on an unexpandable prefix.
- Every description page now carries `img-src 'self'` in its CSP, even without configured hosts; clients that asserted the exact header must accept the new directive.

*Amends [ADR 0027](0027-html-rendered-on-the-server.md) (the HTML rendering) and extends the CSP decision of [ADR 0044](0044-html-pages-carry-their-data-as-json-ld-and-alternate-links.md).*

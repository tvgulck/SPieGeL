# 0059. Geometry values get a configured map viewer link

- **Status:** Accepted (implemented in feature 032, branch `feature/032-maps`)
- **Date:** 2026-12-22

## Context

FR-HTML-07 requires that resources with a location or geometry show it on a map, whatever the geometry type (point, line, polygon) and coordinate reference system: WKT literals with their CRS, and WGS84 or Belgian Lambert coordinate pairs. Feature 005 rendered every literal value as plain text — a reader saw the WKT string instead of a map. Embedding a JavaScript map would add a script dependency and a Content-Security-Policy change to every page; a server-written link to a viewer the tenant chooses is the smallest step that puts a geometry on a map without JavaScript on the SPieGeL page (NFR-UI-04).

## Decision

1. **A tenant declares its map viewer as a URL template.** A new tenant setting `map-settings.viewer-url-template` with two placeholders builds the link: `{uri}` replaced by the subject URI of the described resource **as-is**, so the template may use it in a path as well as in a query parameter, and `{wkt}` replaced by the **URL-encoded** lexical form of the geometry literal, because WKT holds spaces and parentheses. Without a template no link is added and the pages render exactly as before.
2. **A value is a geometry by predicate or by datatype.** A new tenant setting `map-settings.geometry-predicates` (prefixed names, expanded with the tenant's prefix map, default empty) declares the predicates whose literal values count as geometries; a literal also counts as a geometry when its datatype is the GeoSPARQL `wktLiteral`, whatever its predicate. A predicate whose prefix is not configured matches nothing — a misconfiguration the page must not fail on, as with the image properties of [ADR 0051](0051-images-are-rendered-server-side-with-configured-renditions-and-csp-hosts.md).
3. **The link is written on the server.** `HtmlView` marks a geometry literal with a `map` next to its `text`, and `description.html` renders `<a href="{viewer URL}">View on map</a>` next to the value. The URL is built on the literal's **lexical form**, not on the text rendered by the data-dependent rules of [ADR 0058](0058-rendering-rules-match-on-datatype-or-predicate-with-shipped-defaults.md), so a rendering rule never changes the geometry the viewer receives. The geometry value itself still renders as text like any other literal; RDF responses are unchanged; no CSP change is needed because following a link is not restricted by `default-src 'self'`. The three handlers that render the `description` template (document pages, the dataset description page, CONSTRUCT/DESCRIBE result pages) are wired consistently, as in ADR 0051.
4. **Phase 1 is deliberately small.** No JavaScript map is embedded; the viewer is a separate application the tenant chooses. The CRS is not interpreted — that is the viewer's job — coordinate pairs are not yet recognised as geometries, nested blank-node rows carry no link (their subject has no URI), and the compact layout of [ADR 0055](0055-page-layouts-are-selected-by-type-or-uri-pattern-from-configuration.md) renders no link, like it renders no images.
5. **The new settings are appended to the configuration records.** `mapSettings` goes **after `renderRules`** in both `TenantProperties` and `TenantConfiguration`, as ONE group record (`MapSettingsProperties` / `MapSettings`), not among the earlier components: this record grew by appending, and inserting a component in the middle is what caused the semantic merge conflict of features 021/022/023 — appended components keep every existing positional argument meaningful and make parallel-branch conflicts textual instead of silent (cf. ADR 0051, decision 5).

## Consequences

- A reader sees a 'View on map' link next to a geometry value and opens the location in the tenant's viewer, without JavaScript on the SPieGeL page.
- A tenant controls whether geometry values link to a map at all (no template → no link) and which viewer is used; a geometry predicate whose prefix is missing simply matches nothing, and the page never fails.
- A later phase may embed a JavaScript map, interpret the CRS, recognise WGS84 or Belgian Lambert coordinate pairs, and cover nested rows and the compact layout.

*Extends [ADR 0027](0027-html-rendered-on-the-server.md) (the HTML rendering), like [ADR 0051](0051-images-are-rendered-server-side-with-configured-renditions-and-csp-hosts.md) did for images.*

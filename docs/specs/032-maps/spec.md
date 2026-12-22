# Feature 032: Maps for geometry values (FR-HTML-07, phase 1)

**Status:** Draft
**Created:** 2026-12-22
**Branch:** `feature/032-maps` (feature 032)

---

## Problem Statement

FR-HTML-07: resources with a location or geometry show it on a map, whatever the geometry type (point, line, polygon) and coordinate reference system: WKT literals with their CRS, and WGS84 or Belgian Lambert coordinate pairs. Until now the HTML pages (feature 005) rendered every literal value as plain text — a reader saw "asWKT: POINT(1 2)" instead of a map. Embedding a JavaScript map would add a script dependency and a Content-Security-Policy change to every page. Phase 1 delivers the smallest server-written step: a 'View on map' link next to a geometry value, built from a tenant-configured URL template, so the geometry reaches a map without JavaScript on the SPieGeL page (NFR-UI-04).

## Goals

- A literal value that is a **geometry** — its predicate is one of the tenant's **`geometry-predicates`** (new tenant setting, prefixed names, default empty), or its datatype is the GeoSPARQL **`wktLiteral`** (`<http://www.opengis.net/ont/geosparql#wktLiteral>`), whatever its predicate — gets a **'View on map' link written on the server** next to its text.
- The link's URL is built from the tenant-configured **`viewer-url-template`** with two placeholders: `{uri}` replaced by the **subject URI** of the described resource (as-is, so the template may use it in a path as well as in a query parameter) and `{wkt}` replaced by the **URL-encoded** lexical form of the geometry literal, because WKT holds spaces and parentheses.
- **Without a configured template no link is added** and the page renders exactly as before; the geometry value itself still renders as text like any other literal.
- The config is wired through `TenantProperties` → `ApplicationConfig` → `TenantConfiguration` as ONE new group record (`mapSettings`), **appended at the end** of both records, so every existing positional argument keeps its meaning.

## Non-Goals

- No embedded JavaScript map (Leaflet, OpenLayers): the viewer is a separate application the tenant chooses; a later phase may embed a map.
- No CRS handling: the WKT is passed to the viewer as-is; interpreting the coordinate reference system (WGS84, Belgian Lambert) is the viewer's job. Coordinate pairs are not recognised as geometries yet — only `wktLiteral` datatypes and configured predicates.
- Geometries inside nested blank-node rows: the subject of a nested row is a blank node without a URI, so only a row of the described resource itself carries the link in phase 1.
- The compact page layout (`description-compact`, feature 028) renders no map link, like it renders no images (feature 024).
- The link text is fixed ('View on map'), not configured or translated.

## User Stories

### Story 1: Open a geometry on the map

**As a** reader of a document page
**I want** a 'View on map' link next to a geometry value
**So that** I see the location on a map

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `viewer-url-template: https://viewer.example.org/map?uri={uri}&wkt={wkt}` and a description whose resource has a literal "POINT(1 2)" typed `<http://www.opengis.net/ont/geosparql#wktLiteral>`, When a client requests `GET /doc/organisatie/42` with `Accept: text/html`, Then the page shows the value's text next to a 'View on map' link whose href is `https://viewer.example.org/map?uri=<subject URI>&wkt=POINT%281+2%29` — the `{uri}` placeholder replaced by the subject URI as-is, the `{wkt}` placeholder by the URL-encoded literal
- [ ] **AC-1.2** Given the tenant declares `geometry-predicates: [ex:geometry]` (with the `ex` prefix configured) and the resource has a plain literal "POINT(3 4)" as value of `ex:geometry`, Then that value also carries the link with `wkt=POINT%283+4%29`
- [ ] **AC-1.3** When a literal is not a geometry — another predicate and another datatype, such as the resource's label — Then it carries no link

### Story 2: Keep the pages unchanged without a template

**As a** tenant that configures no map viewer
**I want** my pages to render exactly as before
**So that** nothing changes until I opt in

**Acceptance criteria:**

- [ ] **AC-2.1** Given a tenant without `viewer-url-template`, When a page renders a geometry value, Then no 'View on map' link appears and the value still renders as text, exactly as before

## Technical Design

- `TenantProperties` (bootstrap) gains `mapSettings` — a `MapSettingsProperties(viewerUrlTemplate, geometryPredicates)` group record **appended after `renderRules`**; `TenantConfiguration` gains `MapSettings(viewerUrlTemplate, geometryPredicates)` **appended after `renderRules`**, with `MapSettings.EMPTY` when the tenant configures none. ONE component per record, so every existing positional argument keeps its meaning (the lesson of the 021/022/023 semantic merge conflict). `ApplicationConfig.mapSettingsOf` maps the properties to the web adapter's type.
- `HtmlView.of(…)` gains an overload taking `mapViewerUrlTemplate` and `geometryPredicates` after the rendering rules of feature 031. The prefixed names are expanded with the tenant's prefix map; a predicate whose prefix is not configured matches nothing — a misconfiguration the page must not fail on, as with the image properties of FR-HTML-14. A literal value whose predicate matches, or whose datatype is the `wktLiteral`, gets `map` next to its `text`; `mapUrl` replaces `{uri}` with the subject URI as-is and `{wkt}` with the URL-encoded **lexical form** of the literal — not the text rendered by the feature 031 rules, so a rendering rule never changes the geometry the viewer receives. Every view key is always present (SpEL map access fails on absent keys).
- `description.html` renders `<a th:if="${value.map != null}" th:href="${value.map}">View on map</a>` next to the value. The map settings are wired through the three handlers that render the `description` template: `DocumentEndpointHandler`, `DatasetDescriptionHandler` and the CONSTRUCT/DESCRIBE HTML branch of `SparqlEndpointHandler` — consistent with the image settings of feature 024.
- RDF responses are unchanged: the geometry triple stays a plain triple in every format. No Content-Security-Policy change is needed: following a link is not restricted by `default-src 'self'`.

## Test Strategy

- `MapsIntegrationTest` (two tenants, matched by host, one with and one without a viewer template): a `wktLiteral` value shows the link with the URL-encoded WKT in the href and the subject URI in `{uri}`; a configured geometry predicate with a plain literal also shows it; exactly the two geometry values carry the link (not the label, not an ordinary literal); without a template no link appears and the geometry values still render as text.

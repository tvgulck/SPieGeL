# Feature 053: An interactive map island on the HTML document page (FR-HTML-06, phase 1)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/053-interactive-maps` (feature 053)

---

## Problem Statement

FR-HTML-06 wants what a page shows to adapt to the data — a map for a geometry — and FR-HTML-07 wants resources with a location or geometry to show it on a map. [ADR 0059](../../adr/0059-geometry-values-get-a-configured-map-viewer-link.md) (feature 032, phase 1) put a server-written link to a tenant-chosen map viewer next to a geometry value, deliberately without JavaScript on the SPieGeL page (NFR-UI-04): a reader sees the WKT string and can open the location in the viewer. The next step is the map itself, on the page.

Phase 1 (minimal) adds the **interactive map as an island next to the existing link**, disabled by default: the HTML document page of a resource that carries a geometry value embeds the geometry as **GeoJSON derived from its WKT literal** and renders it in the visitor's browser with a map library loaded from a **pinned, configurable URL** — following the pinned-CDN precedent of feature 052 / [ADR 0079](../../adr/0079-comunica-editor.md), including its documented offline limitation. The page stays fully readable without JavaScript (NFR-UI-04): the geometry text and the map viewer link remain — the island is an addition, not a replacement.

## Goals

- The existing **`map-settings`** group is extended, not replaced: `tile-host`, `library-url` and `interactive-enabled` are **appended at the END** of the `MapSettings`/`MapSettingsProperties` records (after `geometry-predicates`), and every canonical-constructor call site repo-wide is swept. **Disabled by default**, which preserves today's output exactly: no island, no GeoJSON, no CSP change.
- When `interactive-enabled` is true, the HTML **document page** of a resource that carries a geometry value shows **one map island next to the 'View on map' link** of the first geometry value whose WKT parses to a supported form.
- The geometry is **embedded in the page as GeoJSON**, derived on the server from the WKT literal: `POINT` and `POLYGON` in phase 1 (any letter case, any number of polygon rings, optional GeoSPARQL CRS prefix stripped without being interpreted); every other form degrades to the existing link only.
- The map renders with a **browser library loaded from a pinned, configurable URL** (`library-url`, default the pinned Leaflet build `https://unpkg.com/leaflet@1.9.4/dist/leaflet.js`); an unpinned or non-https URL (e.g. `latest`) **fails the boot** at the mapping in the bootstrap. Phase 1 loads the build from a third-party host, so **the map needs network access to that host and does not work offline** — the page still renders, fully readable.
- The **tile host** (`tile-host`) and the **library host** join the page's **Content-Security-Policy only on pages that carry the island** (`img-src` resp. `script-src`); every other page keeps its policy exactly as before.
- **Server-side tests only**: a resource with a `POINT` geometry gets the map markup, the embedded GeoJSON and the CSP hosts; a resource without geometry gets nothing; disabled config changes nothing; an unsupported WKT form degrades to the link only. **No browser test** — client-side rendering is verified manually (see Test Strategy).
- Every existing test stays green.

## Non-Goals

- **Multiple geometries of one resource on the map**: phase 1 shows the first supported geometry value; the embedded feature collection has one feature, so a later phase adds the others without changing the shape.
- **The other description pages and the compact layout**: the dataset description page, the CONSTRUCT/DESCRIBE result pages and the compact layout of ADR 0055 are deliberately not wired in phase 1 (ADR 0059 wired the link on all three handlers; the island follows in a later phase).
- **Collection maps** (a map on a list page showing all members), **WMS layers**, and other tile schemes than `{z}/{x}/{y}.png` under the configured host.
- **CRS interpretation and coordinate-pair geometries** (WGS84 or Belgian Lambert pairs, FR-HTML-07's full scope): the CRS prefix is stripped and the coordinates pass through as-is, like the viewer link of ADR 0059.
- **Other WKT forms**: `LINESTRING`, `MULTIPOINT`, `MULTILINESTRING`, `MULTIPOLYGON`, `GEOMETRYCOLLECTION`, the dimensional modifiers `Z`/`M`/`ZM`, `EMPTY` — all degrade to the link only in phase 1.
- **Self-hosting the pinned library** (serving the file from SPieGeL's own host, which also removes the offline limitation): a later phase, as in ADR 0079.
- **The library's stylesheet**: no external CSS is loaded in phase 1; the island's size is set from the wiring script. A configurable stylesheet URL with its CSP host is a later phase.
- Changes to the map viewer link of feature 032, to RDF responses, or to the CSP of pages that carry no island.

## User Stories

### Story 1: A reader sees the location on a map, on the page

**As a** reader of a domain that enables the interactive map
**I want** the resource's geometry shown on a map on its document page, next to the map viewer link
**So that** I see the location without leaving the page

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `map-settings.interactive-enabled: true` and a `tile-host`, when a visitor opens the HTML document page of a resource with a `POINT` wktLiteral, then the page carries a map island next to the 'View on map' link, a GeoJSON data block with the geometry (`{"type":"Point","coordinates":[…]}` inside a one-feature feature collection whose `id` is the subject URI), the pinned library `<script src>`, and a tile URL template `<tile-host>/{z}/{x}/{y}.png`
- [ ] **AC-1.2** The page's Content-Security-Policy adds the library host to `script-src` and the tile host to `img-src` — on that page only
- [ ] **AC-1.3** A `POLYGON` wktLiteral (with inner rings) embeds as a GeoJSON `Polygon` with all its rings
- [ ] **AC-1.4** Without JavaScript — or offline, when the library does not load — the page still shows the geometry text and the 'View on map' link, and nothing breaks (NFR-UI-04)

### Story 2: A tenant that configures nothing changes nothing

**As an** operator of a deployment without the interactive map
**I want** every page to render exactly as before feature 053
**So that** my domains are unaffected by the feature

**Acceptance criteria:**

- [ ] **AC-2.1** When a tenant does not configure `interactive-enabled`, then no page carries an island, a GeoJSON block or a library script, and every Content-Security-Policy is byte-identical to before — even when the tenant configures a `tile-host`
- [ ] **AC-2.2** When a tenant enables the interactive map but omits `library-url`, then the pinned default `https://unpkg.com/leaflet@1.9.4/dist/leaflet.js` applies
- [ ] **AC-2.3** When `library-url` is not a pinned https URL (e.g. it contains `latest`, or is plain http), then the boot fails at the mapping in the bootstrap, like an invalid layout rule

### Story 3: An unsupported geometry degrades gracefully

**As a** reader of a page whose geometry is a WKT form phase 1 does not support
**I want** the page to keep working with the map viewer link only
**So that** no geometry ever breaks the page

**Acceptance criteria:**

- [ ] **AC-3.1** When the resource's geometry values are all unsupported forms (`LINESTRING`, `MULTIPOINT`, `Z`/`M` modifiers, `EMPTY`, malformed WKT), then the page carries no island and no GeoJSON, the values keep their 'View on map' link (when a viewer template is configured), and the CSP is unchanged
- [ ] **AC-3.2** When the resource carries no geometry at all, then the page gets nothing: no island, no GeoJSON, no CSP hosts, no link

## Technical Design

- **`TenantConfiguration.MapSettings(viewerUrlTemplate, geometryPredicates, tileHost, libraryUrl, interactiveEnabled)`** — the existing group record extended by **appending three components at the END**; `MapSettings.EMPTY` (disabled), a compact constructor that normalizes a blank `tileHost` to `null`, defaults a blank `libraryUrl` to `DEFAULT_LIBRARY_URL` (`https://unpkg.com/leaflet@1.9.4/dist/leaflet.js`) and rejects an unpinned or non-https URL with `IllegalArgumentException`; `TenantProperties.MapSettingsProperties(…, Boolean interactiveEnabled)` likewise, a plain carrier. All canonical-constructor call sites repo-wide swept (the bootstrap mapping, the `EMPTY` constants, the `TenantProperties` default, the web-adapter tests).
- **`ApplicationConfig.mapSettingsOf(tenant)`**: maps all five components (`Boolean.TRUE.equals(interactiveEnabled)`); an invalid library URL fails the boot here, at the mapping. A commented `application.yml` example ships the tenant settings.
- **`WktGeoJson`** (web adapter, `endpoint` package): a small tokenizer + recursive-descent parser, `toGeoJson(String wkt)` → a GeoJSON geometry object or `null`. Strips the optional `<…>` CRS prefix (not interpreted), accepts `POINT`/`POLYGON` in any letter case, emits numbers verbatim when they are valid JSON numbers, and returns `null` for every other form — the caller degrades to the link only.
- **`HtmlView`**: a new most-complete `of(…, renderRules, mapSettings)` overload takes the whole `MapSettings` group; the previous overload (two separate map arguments) delegates with the interactive map disabled, so the dataset description and CONSTRUCT/DESCRIBE handlers are unchanged. A pre-pass over the described resource's statements finds the first geometry value whose WKT parses; that value's view carries `mapIsland`, and the page-level keys `mapGeoJson` (a one-feature GeoJSON feature collection, the subject URI JSON-escaped so the data block cannot break out of its `<script>` element), `mapLibraryUrl` and `mapTileUrl` (`<tile-host>/{z}/{x}/{y}.png`) are `null` when the page carries no island.
- **`description.html`**: the island `<div id="map" class="map-island" data-tiles="…">` renders next to the map viewer link (only when the value carries the island); before `</body>`, a block guarded by `mapGeoJson != null` holds the `<script type="application/json" id="map-geojson">` data block, the pinned library `<script src>` and a small inline wiring script (Leaflet: reads the data block, sets the island's size, adds the tile layer when `data-tiles` is present, adds the GeoJSON layer and fits the bounds; returns silently when `L` is undefined — offline). The explanatory template comment is prototype-only, so it never reaches the rendered page.
- **`ContentSecurityPolicy.of(tenant, interactiveMap)`**: a new overload; when the page carries an island, the host of `library-url` (scheme + host + port) is appended to `script-src` and `tile-host` to `img-src`; without an island the policy is byte-identical to `of(tenant)`. `DocumentEndpointHandler` passes `view.get("mapGeoJson") != null`; the other handlers keep the single-argument call.

## Test Strategy

- `InteractiveMapsIntegrationTest` (web adapter, MockMvc, two tenants — interactive map enabled resp. disabled, both with a viewer template and a tile host): a resource with a `POINT` wktLiteral gets the island markup, the embedded GeoJSON feature collection (subject URI as `id`, `"type":"Point"`, `"coordinates":[1,2]`), the pinned library URL, the tile URL template, and the CSP `default-src 'self'; script-src 'unsafe-inline' https://unpkg.com; img-src 'self' https://tile.openstreetmap.org`; a `POLYGON` resource embeds a GeoJSON `Polygon` with all rings; a resource without geometry gets nothing, with the CSP byte-identical to before; a `LINESTRING` resource degrades to the 'View on map' link only, CSP unchanged; the disabled tenant changes nothing, CSP included.
- `WktGeoJsonTest` (web adapter, plain unit test): `POINT`/`POLYGON` (whitespace, lower case, JSON numbers, inner rings, CRS prefix stripped) parse; every unsupported or malformed form returns `null`.
- `ApplicationConfigMapSettingsTest` (bootstrap): the mapping is disabled with the pinned default library URL when absent, maps the configured values, applies the default pin when the URL is omitted, and fails the boot on an unpinned (`latest`) or non-https URL.
- `MapSettingsBindingTest` (bootstrap): the YAML keys `map-settings.viewer-url-template`, `geometry-predicates`, `tile-host`, `library-url`, `interactive-enabled` bind; absent keys default to the disabled interactive map.
- **No browser test.** Client-side rendering (the inline script driving Leaflet over the embedded GeoJSON) is **verified manually**: enable `map-settings.interactive-enabled` with a `tile-host` on a tenant whose data carries a wktLiteral `POINT`, open the resource's document page in a browser with network access to the library host and the tile host, and check that the map shows the geometry on the tiles next to the 'View on map' link. Offline, the page still renders — geometry text and link included — but the map does not appear: the documented limitation of phase 1.
- **Later phases (not phase 1):** multiple geometries of one resource on the map; islands on the dataset description page, the CONSTRUCT/DESCRIBE pages and the compact layout; collection maps; WMS layers and other tile schemes; CRS interpretation and coordinate-pair geometries (FR-HTML-07); the library's stylesheet with its CSP host; self-hosting the pinned library (which removes the offline limitation).

---

## Amendment 2026-12-24: the marker-stylesheet/CSP phase

Phase 1 deliberately loaded no external stylesheet ("The library's stylesheet" in Non-Goals above). The manual browser verification of feature 091 (spec 091, limit (a)) recorded the consequence: without the Leaflet CSS the tiles lose their absolute positioning and the default marker pin does not render, because Leaflet detects its marker-image path from the stylesheet — `Icon.Default._detectIconPath()` returns `""` and the marker images are requested relative to the page URL. This amendment adds the stylesheet as a pinned, configurable URL with its CSP hosts, on island pages only. It is additive to phase 1; the phase-1 text above is unchanged history, and the later-phases item "the library's stylesheet with its CSP host" is closed by this amendment.

- **A new `stylesheetUrl` component is appended at the END of both group records**, after `interactiveEnabled`, in `TenantConfiguration.MapSettings` and `TenantProperties.MapSettingsProperties`; every canonical-constructor call site repo-wide is swept. The YAML key is `map-settings.stylesheet-url`. The default is the pinned Leaflet CSS `https://unpkg.com/leaflet@1.9.4/dist/leaflet.css`, and the same pinned-https validation as `libraryUrl` applies: an unpinned (`latest`), plain-http or malformed URL fails the boot at the mapping in the bootstrap.
- **`HtmlView` carries a new page-level key `mapStylesheetUrl`**, non-null only when `mapGeoJson` is present (the page carries the island); `description.html` renders a `<link rel="stylesheet">` in the head only for an island, placed flush against the canonical link so a page without an island gains not one byte.
- **`ContentSecurityPolicy` adds the stylesheet host to `style-src` AND `img-src` on island pages only** — `img-src` because Leaflet resolves its marker images relative to the CSS URL. The library host stays in `script-src` and the tile host in `img-src`; no host source appears twice within one directive (a stylesheet host that is also an image host or the tile host is not duplicated); every no-island, disabled or unsupported-geometry policy and body stays byte-identical.
- **The island wiring script is unchanged** — the `ResizeObserver`/load re-measurement callbacks and their strengthened regex tests are preserved; only the obsolete "no external stylesheet in phase 1" comment is updated (the stylesheet does not size the island, so the script still sets its size).
- **Not in this phase:** self-hosting the pinned library or stylesheet, multiple geometries of one resource on the map, islands on the other description pages and the compact layout, and every other later phase named above.

**Test strategy:** `ApplicationConfigMapSettingsTest` (default and custom stylesheet URLs; boot failure on `latest`, plain http and malformed URLs), `MapSettingsBindingTest` (the `stylesheet-url` YAML key), `ContentSecurityPolicyTest` (exact directives, custom hosts, no duplicate host sources, byte-identical no-island policies), `MapStylesheetIntegrationTest` (link presence in the head on island pages with the default and a custom URL; link and policy absence on no-geometry, degraded and disabled pages) and the updated island-policy assertions of `InteractiveMapsIntegrationTest`. Client-side rendering is verified manually with the real application on Java 21, real Fuseki, real headless Chrome and the real unpkg Leaflet JS/CSS/images plus real OSM tiles, following the phase-1 pattern.

---

## Amendment 2026-12-25: allow-list island templates and the operational pin contract

Two product-owner decisions of 2026-12-25, recorded narrowly; the phase-1 text and the 2026-12-24 amendment above are unchanged history — where their "unpinned fails the boot" phrasing is read today, this amendment's pin contract governs.

- **Only the ordinary document template `description` carries the island (allow-list, fail-closed).** The map model (`mapGeoJson`, `mapLibraryUrl`, `mapTileUrl`, `mapStylesheetUrl`), the rendered island and the island-only CSP hosts belong exclusively to pages rendered with `PageLayouts.DEFAULT_TEMPLATE`. List pages, `description-compact`, every other shipped template and every tenant custom template get no map model and no island CSP; unknown/custom templates fail closed. `HtmlView` independently enforces the non-list invariant (`!HydraListPage.isListPage(model)`). A future explicit capability contract may add templates later; it is not built now. **Consequence/migration:** custom templates that rendered an island from the map keys lose it (geometry text and map viewer link unaffected); no shipped template other than `description` rendered the island, so their bodies are unchanged and now keep the plain policy too; `description` pages are unchanged.
- **The operational pin contract is the approved meaning of "pinned".** A deliberately configured absolute `https` URL with a host — excluding moving `latest`, non-https and malformed URLs, which still fail the boot at the mapping — is the approved pin for `library-url` and `stylesheet-url`; the operator chooses the immutable or version-fixed artifact, and an unversioned URL such as `https://unpkg.com/leaflet/dist/leaflet.js` is allowed. No version grammar (semver, `@version`, query pin, host rule) is imposed. **Consequence/migration:** existing unversioned https configurations remain valid; the default pins are unchanged; `latest`/http/malformed still fail the boot.
- **Regression fixes within the accepted behaviour:** the `ContentSecurityPolicy` no-duplicate-host guard applies on the island path only (first-seen order across image hosts, tile host, stylesheet host); the no-island policy branch is byte-identical to before, legacy duplicate/whitespace handling included.

**Test strategy:** `MapIslandPageEligibilityIntegrationTest` (default `description` keeps the island, also when a layout rule explicitly selects it; compact byte-for-byte equal to a disabled tenant; list request with supported root geometry gets no island; custom template fails closed to `PLAIN_CSP` with no island bytes; another shipped template (`portal`) selected through a layout rule gets `PLAIN_CSP` and no island bytes), `MapIslandPageEligibilityTest` (non-list invariant against legacy callers; model-level byte-for-byte controls: denied ≡ disabled), `ContentSecurityPolicyTest` (island-path dedup incl. image=tile=stylesheet; no-island legacy duplicate/whitespace control), `ApplicationConfigMapSettingsTest` (unversioned https library/stylesheet URLs accepted under the operator pin contract, alongside the existing `latest`/http/malformed refusals) and the updated eligibility assertions of `InteractiveMapsIntegrationTest`.

**Actual verification (parent run, 2026-12-25):** focused Maven map tests **56/56 green, zero failures/errors** — `InteractiveMapsIntegrationTest` 23, `ContentSecurityPolicyTest` 12, `MapIslandPageEligibilityTest` 5, `MapIslandPageEligibilityIntegrationTest` 6, `ApplicationConfigMapSettingsTest` 10; full offline reactor at 2026-12-25T15:04:50+01:00 **BUILD SUCCESS** — 1,780 tests, 0 failures, 0 errors, 16 skipped across 12 modules; strict MkDocs build succeeded in a fresh temporary site directory; independent map reviewer turn 3 **NO BLOCKERS**, followed only by the prototype-comment cleanup in the test-only `description-custom.html`, now also covered by the reactor. (Supplementary, not parent proof: worker direct javac/JUnit 121/121.) **Remaining limits:** exact-token dedup only — textually different host sources naming one host are not merged — and no live-browser test; client-side rendering stays manually verified.

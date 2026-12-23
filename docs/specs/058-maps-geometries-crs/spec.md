# Feature 058: All geometry types and coordinate reference systems for the map island (FR-HTML-07, phase 2)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/058-maps-geometries-crs` (feature 058)

---

## Problem Statement

FR-HTML-07 requires that resources with a location or geometry show it on a map, **whatever the geometry type (point, line, polygon) and coordinate reference system**: WKT literals with their CRS, and WGS84 or Belgian Lambert coordinate pairs. [ADR 0059](../../adr/0059-geometry-values-get-a-configured-map-viewer-link.md) (feature 032, phase 1) put a server-written link to a tenant-chosen map viewer next to a geometry value; [ADR 0081](../../adr/0081-interactive-maps.md) (feature 053, phase 1) added the interactive map island, but only for `POINT` and `POLYGON`, with the GeoSPARQL CRS prefix **stripped without being interpreted**. That left two holes in FR-HTML-07's scope:

- **Geometry types.** A `LINESTRING`, `MULTIPOINT`, `MULTILINESTRING` or `MULTIPOLYGON` literal got no island at all — the page degraded to the viewer link only.
- **Coordinate reference systems.** A Belgian Lambert 1972 literal (`<http://www.opengis.net/def/crs/EPSG/0/31370> POINT(148799 170699)`) had its prefix stripped and its coordinates embedded **as if they were WGS84** — a wrong map (or a broken one: the latitude is invalid), roughly 100 km off for Belgian data. Phase 1 deliberately deferred CRS interpretation; phase 2 must not ship a wrong map.

Phase 2 closes both holes on the existing island: every WKT geometry type except `GEOMETRYCOLLECTION` parses to a valid GeoJSON geometry object, and the CRS is interpreted — WGS84 passes through untouched, Belgian Lambert 1972 is converted to WGS84 with a documented transformation and a stated accuracy, and any other CRS degrades to the existing map viewer link only, **never a wrong map**.

## Goals

- **`WktGeoJson` supports all common WKT geometry types**: `POINT`, `LINESTRING`, `POLYGON`, `MULTIPOINT` (both WKT forms, with and without the parentheses around each position), `MULTILINESTRING` and `MULTIPOLYGON`, in any letter case, each emitting a valid GeoJSON geometry object (`Point`, `LineString`, `Polygon`, `MultiPoint`, `MultiLineString`, `MultiPolygon`).
- **The CRS prefix is interpreted**, recognised by the last segment of its IRI (after the last `/` or `:`):
  - no prefix (the GeoSPARQL default), `CRS84` or `EPSG/0/4326`: WGS84 longitude/latitude — coordinates pass through **verbatim**, byte-identical to phase 1 — **finite coordinates only** *(amended by the ADR 0119 follow-up, branch `fix/wkt-nonfinite-guard`: a valid JSON number that overflows to a non-finite double, e.g. `1e999`, degrades to `null`)*;
  - `EPSG/0/31370`: Belgian Lambert 1972 — **every position** is converted to WGS84 by the new `BelgianLambert72` class;
  - **any other CRS**: `null` — the page degrades to the map viewer link of feature 032 only, never a wrong map.
- **The Lambert 72 → WGS84 conversion is documented and honest about its accuracy**: it implements the EPSG-registry pipeline PROJ uses (exact inverse Belgian Lambert 72 + the EPSG:15929 "BD72 to WGS 84 (3)" Helmert datum transformation, **stated accuracy 1 m** for Belgium onshore); the implementation is verified against PROJ 9.8.1 reference points within 0.000001° (≈ 0.1 mm) in the tests, and reproduces PROJ's pipeline to 5.3·10⁻⁸ m over a Belgium-wide reference grid. The 1 m datum-transformation accuracy dominates the end-to-end error; outside Belgium onshore the 1 m statement does not hold.
- **Every degradation of phase 1 is preserved**: `GEOMETRYCOLLECTION`, the dimensional modifiers `Z`/`M`/`ZM`, `EMPTY`, malformed input, a number that is not a valid JSON number — and now also a Lambert position that does not convert to a finite coordinate, plus (amended by the ADR 0119 follow-up, branch `fix/wkt-nonfinite-guard`) a WGS84 number that is not a finite double — all return `null`, so the page falls back to the link only.
- **No configuration or record changes**: no new tenant settings, no canonical-constructor sweeps; a tenant that configures nothing sees byte-identical output, and WGS84 geometries embed exactly as in phase 1.
- **Coordinate-pair geometry literals are inspected and documented as a later phase** (see Non-Goals): the codebase has no coordinate-pair literal form — a literal counts as a geometry only through the `wktLiteral` datatype or a configured geometry predicate, and its value is parsed as WKT only.
- **Every existing test stays green**, except the phase-1 tests that asserted the old degradations for forms phase 2 now supports (`LINESTRING` & co.); those are updated to the new behaviour, and the degradation tests keep their intent with still-unsupported forms.

## Non-Goals

- **Coordinate-pair geometry literals** (WGS84 or Belgian Lambert pairs *not* in WKT, FR-HTML-07's second half): **inspected and absent from the codebase** — `HtmlView.isGeometry` recognises a literal as a geometry only via the GeoSPARQL `wktLiteral` datatype or the tenant's configured geometry predicates, and the island pre-pass parses every geometry value as WKT; no pair datatype, pair syntax or pair parsing exists anywhere. Supporting pairs needs a recognised convention (datatype or predicate + lexical form) and is documented as a **later phase**, not smuggled into phase 2.
- **`GEOMETRYCOLLECTION`**: still degrades to the link only (a later phase can emit a GeoJSON `GeometryCollection`).
- **The dimensional modifiers `Z`/`M`/`ZM` and `EMPTY`**: documented degradation — they return `null` and the page falls back to the link only. (A later phase can drop a `Z` value and map the 2D position.)
- **Other coordinate reference systems** (Belgian Lambert 2008 `EPSG:3812`, UTM, …): they degrade to the link only. Adding one means adding another documented conversion with its own accuracy statement — not a silent pass-through.
- **Axis-order purism for `EPSG:4326` prefixes**: positions are taken as longitude/latitude **as written** (CRS84/GeoSPARQL practice), also for `EPSG/0/4326`-prefixed literals, whose formal EPSG axis order is lat,lon. This is a documented assumption, consistent with phase 1's pass-through.
- **Multiple geometries of one resource on one map** (still the first supported one), islands on the other description pages and the compact layout, collection maps, WMS layers, self-hosting the pinned library: unchanged from phase 1's later-phases list.
- **No new Maven dependencies**: the conversion uses only JDK math (`java.lang.Math`, `java.math.BigDecimal`); a projection library would add weight and risk the enforcer's dependency-convergence rule for one transformation.
- Changes to the map viewer link of feature 032, to RDF responses, or to the CSP of pages that carry no island.

## User Stories

### Story 1: A reader sees a line or a multi-geometry on the map

**As a** reader of a domain that enables the interactive map
**I want** a resource's `LINESTRING`, `MULTIPOINT`, `MULTILINESTRING` or `MULTIPOLYGON` geometry shown on the map island
**So that** I see the full shape of the location, not just points and polygons

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `map-settings.interactive-enabled: true`, when a resource carries a `LINESTRING` wktLiteral, then the page carries the map island with the geometry embedded as a GeoJSON `LineString` (`{"type":"LineString","coordinates":[[x,y],…]}`) inside the one-feature feature collection, and the CSP carries the library and tile hosts
- [ ] **AC-1.2** A `MULTIPOLYGON` (with inner rings) embeds as a GeoJSON `MultiPolygon` with every polygon and every ring; `MULTIPOINT` (both WKT forms) as a `MultiPoint`; `MULTILINESTRING` as a `MultiLineString`
- [ ] **AC-1.3** The geometry text and the 'View on map' link remain next to the island (NFR-UI-04)

### Story 2: A reader with Belgian Lambert 1972 data sees it at the right place

**As a** reader of a domain whose data carries Lambert 72 geometries
**I want** the island to show the geometry at its true WGS84 location
**So that** the map is right, not 100 km off

**Acceptance criteria:**

- [ ] **AC-2.1** When a wktLiteral carries the prefix `<http://www.opengis.net/def/crs/EPSG/0/31370>`, then every position of the geometry is converted to WGS84 before embedding — points, and every position of lines, rings and multi-geometries
- [ ] **AC-2.2** The conversion matches the PROJ 9.8.1 reference within **0.000001° (≈ 0.1 mm)** at the documented reference points (Grand Place and the Atomium in Brussels, Arlon in the south-east) — well inside the **stated 1 m accuracy** of the EPSG:15929 datum transformation, which dominates the end-to-end error for Belgium onshore
- [ ] **AC-2.3** WGS84 literals (no prefix, `CRS84`, `EPSG/0/4326`) embed **byte-identical** to phase 1 — coordinates verbatim — for finite coordinates (amended by the ADR 0119 follow-up, branch `fix/wkt-nonfinite-guard`: a number that overflows to a non-finite double, e.g. `1e999`, degrades to the link only)

### Story 3: An unsupported CRS or a malformed geometry never produces a wrong map

**As a** reader of a page whose geometry is in a CRS phase 2 does not convert, or is malformed
**I want** the page to keep working with the map viewer link only
**So that** no geometry ever breaks the page or shows a wrong location

**Acceptance criteria:**

- [ ] **AC-3.1** When the literal's CRS is any other than WGS84/CRS84/EPSG:4326/EPSG:31370 (e.g. Lambert 2008 `EPSG:3812`, UTM `EPSG:32631`, any other IRI), then the page carries no island and no GeoJSON, the value keeps its 'View on map' link, and the CSP is unchanged
- [ ] **AC-3.2** When the WKT is malformed, unsupported (`GEOMETRYCOLLECTION`, `Z`/`M`/`ZM`, `EMPTY`), a Lambert position does not convert to a finite coordinate, or a WGS84 number is not a finite double (both e.g. `1e999`; the WGS84 case amended by the ADR 0119 follow-up, branch `fix/wkt-nonfinite-guard`), then the same degradation applies: link only, no island, CSP unchanged
- [ ] **AC-3.3** A tenant that does not enable the interactive map changes nothing, and no new configuration exists

## Technical Design

- **`WktGeoJson`** (web adapter, `endpoint` package) — the phase-1 tokenizer + recursive-descent parser, extended:
  - **Grammar**: `geometry()` dispatches `POINT`, `LINESTRING`, `POLYGON`, `MULTIPOINT`, `MULTILINESTRING`, `MULTIPOLYGON`; a shared `parenthesisedList(element)` helper parses `( element, … )` into a JSON array, so `positionList` (a line or ring), `polygonBody` (rings), the multi-geometries and `MULTIPOINT` items (a position with or without its own parentheses) are each one method. `GEOMETRYCOLLECTION`, `Z`/`M`/`ZM` and `EMPTY` still fail the grammar and return `null`.
  - **CRS**: `toGeoJson` extracts the optional `<…>` prefix and classifies it by `crsCode` — the last IRI segment after the last `/` or `:` — so `…/OGC/1.3/CRS84`, `…/EPSG/0/4326`, `…/EPSG/0/31370` and `urn:ogc:def:crs:EPSG::31370` are all recognised. No prefix, `CRS84`, `4326` → pass-through; `31370` → the parser runs in Lambert mode; anything else (including a blank `<>`) → `null`.
  - **Positions**: `position()` emits `[x,y]` verbatim in WGS84 mode (valid JSON numbers only, as in phase 1, and only while both parse to finite doubles — amended by the ADR 0119 follow-up, branch `fix/wkt-nonfinite-guard`: a valid JSON number can overflow, e.g. `1e999`, and then degrades to `null`); in Lambert mode it converts via `BelgianLambert72.toWgs84LonLat` and emits the result with `number(double)` — `BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()`, a plain JSON number without scientific notation. A non-finite input or result returns `null`.
- **`BelgianLambert72`** (new, package-private, `endpoint` package) — `static double[] toWgs84LonLat(double easting, double northing)` → `{lon, lat}` in degrees or `null`. Three steps, exactly the EPSG-registry pipeline PROJ uses for EPSG:31370 → EPSG:4326: (1) the exact inverse of Belgian Lambert 72 — Lambert Conic Conformal (2SP, EPSG:9802) with the Belgian variant's latitude of false origin 90° (so `r0 = 0`), standard parallels 51.1666672333333°/49.8333339°, false origin 4.36748666666667°/150000.013/5400088.438, on the International 1924 ellipsoid (a = 6378388, 1/f = 297); (2) the 7-parameter Helmert transformation **EPSG:15929 "BD72 to WGS 84 (3)"** (tx −106.8686 m, ty 52.2978 m, tz −103.7239 m, rx −0.3366″, ry 0.457″, rz −1.8422″, scale −1.2747 ppm) between the geocentric coordinates, with the matrix PROJ applies (`Xt = tx + M·(X + rz·Y − ry·Z)`, `Yt = ty + M·(−rz·X + Y + rx·Z)`, `Zt = tz + M·(ry·X − rx·Y + Z)`); (3) back to geographic on WGS84 (a = 6378137, 1/f = 298.257223563). The class javadoc states the accuracy honestly: **1 m** (EPSG:15929, Belgium onshore) dominates; the arithmetic reproduces PROJ 9.8.1 to 5.3·10⁻⁸ m over a Belgium-wide grid; outside Belgium onshore the 1 m statement does not hold. EPSG defines several BD72→WGS84 transformations; this follows PROJ's default pick (EPSG:15929, 1 m).
- **`HtmlView`** — no signature or behaviour change: the island pre-pass already asks `WktGeoJson.toGeoJson` per geometry value, so the new forms and the conversion apply automatically; only the javadoc is updated. The template is unchanged: the wiring script uses `L.geoJSON(geoJson)` + `fitBounds`, and Leaflet renders every GeoJSON geometry type natively.
- **No configuration changes** — no record components, no bootstrap mapping, no CSP changes beyond phase 1's island rule.

## Test Strategy

- **`WktGeoJsonTest`** (web adapter, plain unit test, 19 tests): exact-string assertions for every new geometry form (`LINESTRING` incl. lower case/whitespace, `MULTIPOINT` in both WKT forms, `MULTILINESTRING`, `MULTIPOLYGON` with inner rings); CRS pass-through (`CRS84`, `EPSG/0/4326` verbatim); **Lambert reference points** — Grand Place `POINT(148799.082 170699.688)`, the Atomium and Arlon `POINT(254729.735 42285.201)` — asserted within **0.000001°** of their PROJ 9.8.1 (pyproj 3.8) EPSG:31370→EPSG:4326 outputs, plus per-position conversion of a Lambert `LINESTRING` and `MULTIPOLYGON`; unsupported CRSs (`EPSG:3812`, `EPSG:32631`, a `urn:` IRI, any other IRI) → `null`; malformed Lambert input (non-numeric, `1e999` overflow, `Z`, `EMPTY`, blank `<>`) → `null`; the updated degradation list (`GEOMETRYCOLLECTION`, `Z`/`M`/`ZM`, `EMPTY`) and the extended malformed-input list.
- **`InteractiveMapsIntegrationTest`** (web adapter, MockMvc, 10 tests): a `LINESTRING` resource gets the island with a GeoJSON `LineString`; a `MULTIPOLYGON` resource gets a `MultiPolygon`; a Lambert 72 `POINT` resource gets the island with the converted WGS84 coordinates (asserted numerically within 0.000001° of the PROJ reference, CSP hosts present); an unsupported-CRS resource (Lambert 2008) and a malformed-WKT resource degrade to the 'View on map' link only with the plain CSP; the phase-1 degradation test keeps its intent with a `GEOMETRYCOLLECTION` literal; the phase-1 tests (point, polygon, no geometry, disabled tenant) are unchanged and stay green.
- **Conversion verification outside the repo tests**: the implementation was compared against PROJ 9.8.1 (pyproj 3.8.0) over a Belgium-wide grid of Lambert 72 positions — maximum deviation **5.3·10⁻⁸ m** (floating-point noise) — and the test reference points are PROJ outputs. This is a development-time verification, not a repo test: no projection dependency is added.
- **No browser test** (as phase 1). Manual verification: enable `map-settings.interactive-enabled` with a `tile-host` on a tenant whose data carries a Lambert 72 wktLiteral, open the resource's document page, and check the geometry sits at its true location on the tiles; a `LINESTRING` resource draws its line; an `EPSG:3812` resource shows the link only.
- **Later phases (not phase 2):** coordinate-pair geometry literals (WGS84/Lambert pairs — needs a recognised convention; inspected and absent today); `GEOMETRYCOLLECTION`; `Z`/`M` support; more CRSs with their own documented conversions (e.g. Lambert 2008 `EPSG:3812`); multiple geometries of one resource on the map; islands on the other pages and the compact layout; collection maps; WMS layers; self-hosting the pinned library.

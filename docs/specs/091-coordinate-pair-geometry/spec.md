# Feature 091: Coordinate-pair geometry literals on the map island — an explicit CRS-tagged pair form on the existing geometry paths (FR-HTML-07, second half; ADR 0119)

**Status:** Implemented and verified on 2026-12-23; see the implementation note at the end
**Created:** 2026-12-23
**Branch:** `feature/091-coordinate-pair-implementation` (implementation); central integration on `integration/091`

---

## Problem Statement

FR-HTML-07 requires that resources with a location or geometry show it on a map, **whatever the geometry type (point, line, polygon) and coordinate reference system**: WKT literals with their CRS, and WGS84 or Belgian Lambert coordinate pairs. Three phases have closed the WKT half: [ADR 0059](../../adr/0059-geometry-values-get-a-configured-map-viewer-link.md) (feature 032) put the server-written map viewer link next to every geometry value; [ADR 0081](../../adr/0081-interactive-maps.md) (feature 053) added the interactive map island; [ADR 0086](../../adr/0086-maps-geometries-crs.md) and [spec 058](../058-maps-geometries-crs/spec.md) (feature 058, phase 2) made every common WKT type parse to GeoJSON and the CRS prefix interpreted — WGS84 verbatim, Belgian Lambert 1972 converted with a stated 1 m accuracy, any other CRS degrading to the link only, **never a wrong map**.

The second half of FR-HTML-07 — **coordinate pairs that are not WKT** — was still open when this feature started. ADR 0086 decision 4 and spec 058's Non-Goals inspected and deferred it: `HtmlView.isGeometry` recognised a literal as a geometry only via the GeoSPARQL `wktLiteral` datatype or the tenant's configured `map-settings.geometry-predicates`, and the island pre-pass parsed every geometry value with `WktGeoJson.toGeoJson`, whose grammar requires a WKT geometry keyword. No pair datatype, pair syntax or pair parsing existed anywhere at that time. A bare pair such as `"148799 170699"` on a geometry predicate therefore returned `null` and the page showed the map viewer link only (the link itself was added for every geometry literal, whether or not it parsed).

The difficulty is **ambiguity, not parsing**. A bare pair declares no CRS and no axis order: `"50.85 4.35"` may be lat,lon (the schema.org habit) or lon,lat; `"148799 170699"` is Belgian Lambert by magnitude, but a magnitude heuristic is a guess, and a swapped-axis pair still renders — Leaflet draws `[50.85, 4.35]` without error, in the ocean off Somalia. Guessing produces a silent wrong map, exactly what ADR 0086 refused. This feature therefore designed an **explicit, recognisable convention** (ADR 0119): a pair is mapped only when its lexical form declares its CRS, and everything ambiguous or invalid degrades to the existing link only.

## Goals

- **A pair literal with an explicit CRS prefix maps to a Point on the island**, recognised on the existing geometry paths (the `wktLiteral` datatype or the tenant's `geometry-predicates`) — no new datatype, no new predicate setting, no new tenant configuration. The pair form is: a **mandatory** GeoSPARQL-style CRS prefix `<IRI>`, then exactly two whitespace-separated JSON numbers and nothing else, e.g. `<http://www.opengis.net/def/crs/EPSG/0/31370> 148799 170699`.
- **The CRS is interpreted exactly as in ADR 0086**, reusing the same last-segment recognition (`crsCode`) and the same conversion: no prefix is *not* allowed (see below); `CRS84`/`EPSG/0/4326` pass **finite** coordinates through **verbatim** as longitude/latitude as written, while a non-finite parsed value returns `null`; `EPSG/0/31370` converts easting/northing with `BelgianLambert72.toWgs84LonLat` (EPSG:15929, stated accuracy 1 m, Belgium onshore); **any other CRS returns `null`** — link only, never a wrong map.
- **A bare pair (no CRS prefix) is ambiguous and degrades** to the map viewer link only. SPieGeL does not guess — no magnitude heuristics, no axis-order coin flip, no appeal to the GeoSPARQL default CRS (the pair form is not valid WKT, and real-world bare pairs frequently use lat,lon order).
- **Every invalid pair degrades totally and safely**: a missing or blank `<>` prefix, an unsupported CRS, one or three numbers, non-numeric or non-finite tokens, `EMPTY`, or a position that does not convert to a finite coordinate — all return `null`, so the value keeps its link, no island is emitted, the CSP is unchanged and the page never fails.
- **Existing WKT-only behaviour is byte-identical**: the pair form and the WKT grammar are disjoint lexical shapes (WKT requires a geometry keyword), and all pre-existing tests stay green. A resource containing both parseable pair and WKT values can select a different map target because the first parseable value wins and statement iteration order is unspecified; this is intentional new behaviour, not a claim of byte-identical output for pair-containing resources. No new configuration exists.
- **The alternatives and product choices are documented** (ADR 0119, decision 5 and Consequences) and settled for this implementation using the recommended defaults — see the implementation note below.

## Non-Goals

- **Interpreting bare pairs** — by magnitude heuristic, by axis-order guess, or as WGS84 under the GeoSPARQL default-CRS reading. The implementation keeps degrading them: bare pairs are ambiguous, and heuristics are rejected outright because a silent wrong map is worse than no map.
- **`schema:GeoCoordinates` nodes** (`schema:geo` with `schema:latitude`/`schema:longitude`): a structured, WGS84-only form with a different recognition path (node traversal, not literal parsing) — a follow-up phase, not mixed into this feature.
- **Pair lists** (lines or polygons written as lists of pairs): this feature covers **Point pairs only**.
- **A dedicated pair datatype IRI** for publishers: a follow-up option (ADR 0119, decision 5), not part of this feature.
- **A comma-separated pair form** `"lon, lat"`: rejected for this implementation in favour of whitespace-only syntax mirroring WKT position syntax; tolerating commas remains a possible ADR amendment, not silent behaviour.
- Unchanged from phase 2's later-phases list: `GEOMETRYCOLLECTION`, the dimensional modifiers `Z`/`M`/`ZM` and `EMPTY` in WKT, other CRSs with their own documented conversions (e.g. Lambert 2008 `EPSG:3812`), multiple geometries of one resource on one map, islands on the other description pages and the compact layout, collection maps, WMS layers, self-hosting the pinned library.
- **No new Maven dependencies**; changes to the map viewer link of feature 032 (a pair literal's `{wkt}` placeholder keeps receiving its URL-encoded lexical form, as today), to RDF responses, or to the CSP of pages that carry no island.

## User Stories

### Story 1: A reader with a CRS-tagged WGS84 pair sees it on the map

**As a** reader of a domain that enables the interactive map
**I want** a resource's CRS-tagged WGS84 coordinate pair shown as a point on the map island
**So that** I see the location without opening the external viewer

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `map-settings.interactive-enabled: true`, when a resource carries a literal `<http://www.opengis.net/def/crs/OGC/1.3/CRS84> 4.3517 50.8503` with datatype `geo:wktLiteral` (or on a configured geometry predicate), then the page carries the map island with the pair embedded as a GeoJSON `Point` (`{"type":"Point","coordinates":[4.3517,50.8503]}`, coordinates **verbatim**) inside the one-feature feature collection, and the CSP carries the library and tile hosts
- [ ] **AC-1.2** The same holds for an `EPSG/0/4326` prefix and for the `urn:ogc:def:crs:OGC:1.3:CRS84` form — the CRS is recognised by the last IRI segment, exactly as in `WktGeoJson`
- [ ] **AC-1.3** The pair text and the 'View on map' link remain next to the island (NFR-UI-04); the link's `{wkt}` placeholder receives the pair's URL-encoded lexical form, unchanged from today

### Story 2: A reader with a Belgian Lambert pair sees it at the right place

**As a** reader of a domain whose data carries Lambert 72 coordinate pairs
**I want** the island to show the pair at its true WGS84 location
**So that** the map is right, not 100 km off

**Acceptance criteria:**

- [ ] **AC-2.1** When a pair literal carries the prefix `<http://www.opengis.net/def/crs/EPSG/0/31370>` (or `urn:ogc:def:crs:EPSG::31370`), then the position is converted to WGS84 with `BelgianLambert72` before embedding — the Grand Place reference pair `148799.082 170699.688` lands within **0.000001° (≈ 0.1 mm)** of its PROJ 9.8.1 EPSG:31370→EPSG:4326 output, well inside the stated **1 m accuracy** of EPSG:15929
- [ ] **AC-2.2** No new geodetic math is introduced: the conversion is the existing, tested `BelgianLambert72.toWgs84LonLat`, with its documented accuracy statement

### Story 3: An ambiguous or invalid pair never produces a wrong map

**As a** reader of a page whose pair literal carries no CRS, an unsupported CRS, or a malformed value
**I want** the page to keep working with the map viewer link only
**So that** no geometry ever breaks the page or shows a wrong location

**Acceptance criteria:**

- [ ] **AC-3.1** When a pair literal has **no CRS prefix** (e.g. a bare `"4.3517 50.8503"` or `"148799 170699"` on the `wktLiteral` datatype or a geometry predicate), then the page carries no island and no GeoJSON for it, the value keeps its 'View on map' link, and the CSP is unchanged — no heuristic is applied
- [ ] **AC-3.2** When the prefix is blank (`<>`) or names any other CRS (e.g. Lambert 2008 `EPSG:3812`, UTM `EPSG:32631`, any other IRI), the same degradation applies
- [ ] **AC-3.3** When the pair form is malformed — one number, three numbers, non-numeric or non-finite tokens, `EMPTY`, a comma instead of whitespace, or a WGS84/Lambert position that does not produce finite coordinates (e.g. `1e999`) — the same degradation applies and the page never fails
- [ ] **AC-3.4** A tenant that does not enable the interactive map changes nothing, and no new configuration exists

### Story 4: Existing WKT behaviour is untouched

**As a** maintainer of the map phases 1–2
**I want** every existing geometry behaviour to stay byte-identical
**So that** the pair convention adds capability without regressions

**Acceptance criteria:**

- [ ] **AC-4.1** All 19 pre-existing `WktGeoJsonTest` tests and all 10 pre-existing `InteractiveMapsIntegrationTest` tests stay green unchanged; additive tests bring the respective totals to 20 and 18
- [ ] **AC-4.2** A valid WKT literal never takes the pair path (the shapes are disjoint: WKT requires a geometry keyword), and a pair literal never parses as WKT
- [ ] **AC-4.3** A pair literal on a predicate that is **not** a geometry predicate and does **not** carry the `wktLiteral` datatype is not mapped — recognition stays gated by `isGeometry`

## Technical Design

- **`CoordinatePairGeoJson`** (new, package-private, `endpoint` package, next to `WktGeoJson`) — `static String toGeoJson(String lexicalForm)` returns a GeoJSON `Point` geometry object or `null`:
  - **Prefix**: the lexical form must start with `<`; the IRI up to the first `>` is the CRS. No `<`, no closing `>`, or a blank IRI → `null`. The CRS is classified by the **same last-segment rule as `WktGeoJson.crsCode`** (after the last `/` or `:`): `CRS84`/`4326` → WGS84 pass-through; `31370` → Lambert conversion; anything else → `null`.
  - **Body**: after the prefix, exactly **two** whitespace-separated tokens, both valid JSON numbers (the same `JSON_NUMBER` pattern as `WktGeoJson`), and nothing else → the pair. Any other arity or token → `null`. In WGS84 mode finite numbers are emitted **verbatim** as `[x,y]` and a token that parses to a non-finite double returns `null`; in Lambert mode they are converted via `BelgianLambert72.toWgs84LonLat` and emitted with the same plain-JSON-number rendering (`number(double)`), with a non-finite input or result returning `null`.
  - **Output**: `{"type":"Point","coordinates":[x,y]}` — a plain GeoJSON `Point`, so the island's feature collection, the template's `L.geoJSON` + `fitBounds` and the CSP rule are unchanged.
  - The small shared pieces (the JSON-number pattern, the last-segment CRS rule, the number rendering) are either made package-private in `WktGeoJson` for reuse or duplicated with a comment pointing at each other — no new dependency, no behaviour change in `WktGeoJson`.
- **`HtmlView`** — one small change in the island pre-pass: when `WktGeoJson.toGeoJson` returns `null` for a geometry literal, fall back to `CoordinatePairGeoJson.toGeoJson`; the first geometry value that parses — WKT **or** pair — becomes the map target. Recognition stays gated by `isGeometry` (AC-4.3). Only the pre-pass and its javadoc change; the row pass, the map-link construction and the template are untouched.
- **Alternative implementation shape considered**: a pair branch *inside* `WktGeoJson.toGeoJson` (smaller diff, but blurs that class's WKT contract and its test class). The separate class is recommended; the choice is recorded here so the implementing feature does not re-litigate it silently.
- **No configuration changes** — no record components, no bootstrap mapping, no CSP changes beyond phase 1's island rule.

## File Ownership

Files **owned** by the later implementation feature (changed during its implementation):

| File | Change |
|---|---|
| `spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest/src/main/java/be/vlaanderen/omgeving/spiegel/adapter/in/rest/endpoint/CoordinatePairGeoJson.java` (new) | the pair-form parser (ADR 0119, decisions 1–4) |
| `.../endpoint/HtmlView.java` | island pre-pass fallback to the pair parser + javadoc; no other behaviour change |
| `.../endpoint/WktGeoJson.java` | at most package-private visibility for the shared JSON-number pattern / CRS rule / number rendering; **no behaviour change** |
| `.../endpoint/BelgianLambert72.java` | **unchanged** — reused as-is (listed for clarity) |
| `.../src/test/java/.../endpoint/CoordinatePairGeoJsonTest.java` (new) | unit tests for the pair form and every degradation |
| `.../src/test/java/.../endpoint/InteractiveMapsIntegrationTest.java` | integration cases for stories 1–4 |
| `.../src/test/java/.../endpoint/WktGeoJsonTest.java` | one additive test proving that pair literals never parse as WKT; all 19 pre-existing tests unchanged and green (AC-4.1) |

Files **explicitly not touched** by the implementation feature: `mkdocs.yml`, `docs/adr/README.md` (navigation entries are a separate docs commit per repository convention), all existing ADRs and specs, `docs/analysis/03-requirements/traceability.md` (updated only when the feature lands), all pom files, `spiegel-bootstrap`, `application.yml`, `TenantConfiguration.java` and the other configuration records (no new settings in this design), all templates, and the CSP code.

## Test Strategy

- **`CoordinatePairGeoJsonTest`** (new, plain unit test, web adapter; 20 tests): exact-string assertions for the finite WGS84 pass-through (`CRS84`, `EPSG/0/4326`, `urn:` forms — coordinates verbatim); **Lambert reference points** — Grand Place `148799.082 170699.688`, the Atomium and Arlon — asserted within **0.000001°** of their PROJ 9.8.1 (pyproj 3.8) outputs, as in `WktGeoJsonTest`; last-segment CRS recognition (`urn:ogc:def:crs:EPSG::31370`); and every degradation: no prefix, blank `<>`, unsupported CRSs (`EPSG:3812`, `EPSG:32631`, any other IRI), one number, three numbers, non-numeric tokens, `EMPTY`, a rejected comma-separated form, and non-finite WGS84 or Lambert input (`1e999`). Finite boundary values, including `Double.MAX_VALUE` and underflow to zero, remain verbatim.
- **`InteractiveMapsIntegrationTest`** (web adapter, MockMvc; 18 tests): a `CRS84` pair resource gets the island with a GeoJSON `Point` and the CSP hosts; a Lambert 72 pair resource gets the island with the converted WGS84 coordinates (asserted numerically within 0.000001° of the PROJ reference); a bare-pair resource and an unsupported-CRS pair resource degrade to the 'View on map' link only with the plain CSP; a pair on a non-geometry predicate gets no island; mixed valid/invalid resources pin deterministic fallback; all 10 pre-existing tests are unchanged and green, with 8 additive tests.
- **Red-first**: wire the new integration tests before writing the parser and demonstrate the current link-only behaviour, as in the earlier phases.
- **No browser test** (as phases 1–2). Manual verification: enable `map-settings.interactive-enabled` with a `tile-host` on a tenant whose data carries a CRS-tagged pair, open the resource's document page, and check the point sits at its true location on the tiles; a bare pair shows the link only.

## Risks

- **Adoption depends on data publishers.** Bare pairs keep degrading until publishers add a CRS prefix; the convention must be documented in the domains' publication guidelines, and the dedicated-datatype follow-up (ADR 0119) gives publishers an unambiguous target.
- **Scope creep toward heuristics** ("just guess WGS84 for bare pairs") under delivery pressure. ADR 0119 records why that is refused; any change requires an ADR amendment, not a quiet parser branch.
- **Swapped-axis data under a `CRS84` prefix** (a publisher who wrote lat,lon) still maps wrong. This residual risk is accepted and documented, exactly as ADR 0086 accepted it for WKT positions: the prefix declares the publisher's intent, and the as-written axis order is a stated assumption, not a guess.

## Implementation Note

- **Implemented** on `feature/091-coordinate-pair-implementation` and centrally integrated on `integration/091`. The implementation uses a separate package-private `CoordinatePairGeoJson`, reuses the WKT number/CRS helpers without changing WKT parsing, and adds the `HtmlView` fallback only after WKT parsing returns `null`.
- **Product choices settled:** bare pairs degrade rather than being guessed as WGS84; comma-separated pairs are rejected in favour of whitespace-only syntax; `schema:GeoCoordinates` nodes and a dedicated pair datatype remain follow-ups. ADR 0119 records the alternatives and trade-offs; changing these choices requires an ADR amendment.
- **Review hardening:** a valid JSON number such as `1e999` can overflow to a non-finite double. The WGS84 pair path now rejects non-finite coordinates before emitting them verbatim; finite boundary values still pass through. The pre-existing WKT parser is deliberately unchanged by this feature; its own non-finite guard is the follow-up recorded below, now completed.
- **Target-selection caveat:** the first parseable WKT or pair value wins. A resource containing multiple parseable geometries therefore retains the existing unspecified Jena statement-iteration order; this feature does not define a deterministic winner or render multiple geometries.
- **Feature-worktree verification:** the independent hardening reactor passed with **1,233 tests, 0 failures, 0 errors and 12 skipped**. Focused suites passed 20/20 `CoordinatePairGeoJsonTest`, 18/18 `InteractiveMapsIntegrationTest` and 20/20 `WktGeoJsonTest`; independent review reported no findings. Central reactor and strict documentation results are recorded in the integration commit message.
- **WKT non-finite follow-up — completed** (branch `fix/wkt-nonfinite-guard`, based on `ec22930`): the pre-existing WKT parser could still emit a non-finite WGS84 number — a valid JSON number such as `1e999` overflows to a non-finite double and was emitted verbatim into the GeoJSON, so Infinity could reach Leaflet. `WktGeoJson.Parser.position()` now rejects a WGS84 number that is not a finite double before verbatim emission, covering every geometry path through `position()` (point, line string, polygon, multi-point in both WKT forms, multi-line string, multi-polygon), every WGS84 prefix form (no prefix, `CRS84`, `EPSG/0/4326`, `urn:`) and either coordinate; finite boundary values (`Double.MAX_VALUE`, underflow to 0.0) still pass through verbatim, and the JSON-number grammar still admits no literal NaN/Infinity tokens. `CoordinatePairGeoJson` and the already guarded Lambert conversion are unchanged. **Red-first evidence:** on the unmodified parser the new unit test failed with `expected: null but was: {"type":"Point","coordinates":[1e999,2]}`, the MockMvc degradation case showed the island CSP hosts instead of the plain policy, and the mixed-resource case emitted `"coordinates":[1e999,2]` into the island's GeoJSON. **Verified green:** `WktGeoJsonTest` 23/23 (20 pre-existing + 3 additive), `InteractiveMapsIntegrationTest` 20/20 (18 pre-existing + 2 additive), `CoordinatePairGeoJsonTest` 20/20 unchanged; full Java 21 reactor **1,341 tests, 0 failures, 0 errors, 16 skipped** (`mvn verify`, Java 21.0.13.1); strict MkDocs build green. ADR 0086 and spec 058 received a minimal finite-only clarification of their WGS84 "verbatim" wording.
- **Remaining follow-ups:** no browser test or manual tile verification was performed; the MockMvc tests verify the emitted island, GeoJSON and CSP. (The WKT non-finite guard recorded here as a follow-up is completed — see the bullet above.)
